package com.strickland.jeepdash;

import android.content.Context;
import android.net.Network;

import com.strickland.jeepdash.core.CharmCrawl;
import com.strickland.jeepdash.core.CharmTopics;
import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.DownloadPolicy;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The charm.li offline manual as two jobs for {@link DownloadService}: {@link #PAGES_ID} (text first: pages only, their images are
 * recorded, not fetched; the viewer fetches a page's missing images when it opens) and {@link #IMAGES_ID} (Get all diagrams).
 * Politeness is unchanged: CharmNet allows at most 2 requests in flight and 2 starts a second, a 429 or 5xx pauses every worker
 * (60 s doubling to 10 minutes) and a 429 drops the rest of the run to one at a time, only descendant links are followed
 * (CharmCrawl.subPages), and the run stops when less than 1 GB is free. A job runs in batches of about 20 seconds
 * (DownloadPolicy.BATCH_MS); the place is kept after every page (done.txt, plan.txt), so any stop loses nothing.
 *
 * Also the screen-side facade the Manual tab, Home and OfflineAll read: counters, state(), statusLine() and start/pause.
 */
final class CharmJobs {
    private CharmJobs() { }

    static final String KIND = "charm", PAGES_ID = "charm.pages", IMAGES_ID = "charm.images";

    enum Mode { PAGES, IMAGES }

    // read by the Manual tab
    static volatile int doneCount, totalCount, imgDone, imgTotal, band = -1;
    static volatile long savedBytes, imgBytes;
    static volatile String lastId = PAGES_ID;
    private static final Object STAT = new Object();

    /** Teaches DownloadService to rebuild the charm jobs after a restart (call from Application.onCreate). */
    static void register() {
        DownloadService.register(KIND, (c, e) -> PAGES_ID.equals(e.id) ? new PagesJob(c) : IMAGES_ID.equals(e.id) ? new ImagesJob(c) : null);
    }

    static Mode mode() { return IMAGES_ID.equals(lastId) ? Mode.IMAGES : Mode.PAGES; }

    static void start(Context c) { start(c, Mode.PAGES); }

    static void start(Context c, Mode m) {
        lastId = m == Mode.IMAGES ? IMAGES_ID : PAGES_ID;
        if (m == Mode.IMAGES) DownloadService.enqueue(c, KIND, IMAGES_ID, "Manual diagrams", true);
        else DownloadService.enqueue(c, KIND, PAGES_ID, "Manual", true);
    }

    /** The Manual tab's Pause: the manual's own jobs only (a map download beside it carries on). */
    static void pause(Context c) {
        DownloadService.pauseJob(c, PAGES_ID);
        DownloadService.pauseJob(c, IMAGES_ID);
    }

    /** The Manual tab's Resume for the job it shows. */
    static void resume(Context c) { DownloadService.resumeJob(c, lastId, false); }

    /** The state of the job the Manual tab is showing (pages or diagrams). */
    static DownloadService.State state() { return DownloadService.stateOf(lastId); }

    static boolean active() {
        DownloadService.State s = state();
        return s == DownloadService.State.QUEUED || s == DownloadService.State.RUNNING || s == DownloadService.State.WAITING_WIFI || s == DownloadService.State.BACKOFF;
    }

    /** Delete offline copy: stop, forget the counts. */
    static void reset(Context c) {
        DownloadService.cancelPrefix(c, "charm.");
        doneCount = totalCount = imgDone = imgTotal = 0;
        band = -1;
        lastId = PAGES_ID;
    }

    static String statusLine() {
        if (mode() == Mode.IMAGES) return imagesLine();
        DownloadService.State st = state();
        String of = String.format(Locale.US, "%,d of %,d", doneCount, totalCount), mb = size(savedBytes);
        String bandNow = CharmCrawl.bandStatus(band);
        String tail = bandNow.isEmpty() ? "" : "\n" + bandNow;
        switch (st) {
            case QUEUED: return "Waiting for the download ahead of it · " + of + " found so far";
            case WAITING_WIFI: return "Waiting for Wi-Fi · " + of + " found so far · " + mb + tail;
            case BACKOFF: return "Site is busy, waiting to retry · " + of + " found so far · " + mb + tail;
            case DONE: return "Downloaded " + of + " pages · " + mb;
            case LOW_STORAGE: case TIMED_OUT: case ERROR: return DownloadService.messageOf(lastId);
            case PAUSED: return "Paused · " + of + " found so far · " + mb + tail;
            default: return "Downloading: " + of + " found so far · " + mb + tail;
        }
    }

    static String imagesLine() {
        DownloadService.State st = state();
        String d = String.format(Locale.US, "Diagrams: %,d of %,d · %s", imgDone, imgTotal, size(imgBytes));
        switch (st) {
            case QUEUED: return "Waiting for the download ahead of it · " + d;
            case WAITING_WIFI: return "Waiting for Wi-Fi · " + d;
            case BACKOFF: return "Site is busy, waiting to retry · " + d;
            case LOW_STORAGE: case TIMED_OUT: case ERROR: return DownloadService.messageOf(lastId);
            case PAUSED: return "Paused · " + d;
            default: return d;
        }
    }

    static String size(long b) {
        return b >= 1_000_000_000L ? String.format(Locale.US, "%.2f GB", b / 1e9) : String.format(Locale.US, "%,d MB", b / 1_000_000L);
    }

    private static String lowerFirst(String s) { return s.isEmpty() ? s : s.substring(0, 1).toLowerCase(Locale.ROOT) + s.substring(1); }

    // ---------------- shared by both jobs ----------------

    private abstract static class Base implements DownloadJob {
        final OfflineStore store;
        final ManualStore manuals;
        final CharmCrawl.Backoff backoff = new CharmCrawl.Backoff();
        final AtomicInteger ioFails = new AtomicInteger();
        volatile Control control;
        volatile boolean closing;
        volatile Exception failure;

        Base(Context c) {
            store = OfflineStore.get(c);
            manuals = ManualStore.get(c);
            CharmNet.resetLimit();                      // a new run starts with two at a time again
        }

        @Override public boolean wifiOnly() { return true; }

        @Override public long bytesTotal() { return -1; }

        boolean cancelled() { return closing || (control != null && control.cancelled()); }

        /** Wakes every worker (queue closed) so a step ends soon. */
        abstract void halt();

        void fail(Exception e) {
            if (failure == null) failure = e;
            closing = true;
            halt();
        }

        void checkSpace() throws Failed {
            if (store.root().getUsableSpace() < CharmCrawl.MIN_FREE_BYTES)
                throw new Failed("Stopped: less than 1 GB free on this tablet. Free some space, then tap Resume.", true);
        }

        /** Slows every worker down: 60 s, doubling up to 10 minutes; after a 429 the rest of the run is one request at a time. */
        void backOff(boolean tooMany) {
            synchronized (backoff) {
                if (CharmNet.pausedFor() == 0) {        // a pause already running covers every worker
                    CharmNet.pauseAll(backoff.next());
                }
            }
            if (tooMany) CharmNet.dropToOne();
            DownloadService.moveState(DownloadService.State.RUNNING, DownloadService.State.BACKOFF);
        }

        /** One GET of an allowed address; the answer, or null when the page is not there. Waits and retries on 429/5xx. */
        CharmNet.Res getRes(String url, int maxBytes) throws Stopped, Failed {
            while (!cancelled()) {
                Network n = DownloadService.awaitNetwork(true, this::cancelled);
                checkSpace();
                CharmNet.Res r;
                try {
                    r = CharmNet.fetch(n, url, maxBytes, this::cancelled);
                } catch (InterruptedIOException e) {
                    throw new Stopped();
                } catch (IOException | RuntimeException e) {
                    if (cancelled()) throw new Stopped();
                    if (!DownloadService.networkOk(true)) continue;      // Wi-Fi went away: wait for it
                    // a plain network error with Wi-Fi still up (power save, a blip): a short wait, a few times, before treating it as the site being busy
                    long d = DownloadPolicy.ioRetryDelayMs(ioFails.incrementAndGet());
                    if (d < 0) backOff(false); else DownloadService.sleep(d, this::cancelled);
                    continue;
                }
                if (r.code == 200) {
                    ioFails.set(0);
                    synchronized (backoff) { backoff.reset(); }
                    if (CharmNet.pausedFor() == 0) DownloadService.moveState(DownloadService.State.BACKOFF, DownloadService.State.RUNNING);
                    return r;
                }
                if (CharmCrawl.shouldBackOff(r.code)) { ioFails.set(0); backOff(r.code == 429); continue; }   // same page again, same place
                ioFails.set(0);
                return null;                            // gone or refused: skip it
            }
            throw new Stopped();
        }

        Step stepOrThrow(Control c, Step s) throws Exception {
            if (failure != null) throw failure;
            if (c.cancelled() || closing) throw new Stopped();
            return s;
        }

        void joinAll(Thread[] ws) {
            for (Thread t : ws) {
                try { t.join(); } catch (InterruptedException e) { closing = true; halt(); }
            }
        }

        void publish(String title, int done, int total, String detail) {
            DownloadService.progress(DownloadPolicy.line(title, done, total, detail), done, total);
        }
    }

    // ---------------- the pages ----------------

    private static final Pattern TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");

    static final class PagesJob extends Base {
        private volatile CharmCrawl.Queue queue;
        private Set<String> done;
        private int sinceSave;
        private final Object stat = new Object();

        PagesJob(Context c) { super(c); }

        @Override public String id() { return PAGES_ID; }

        @Override public String title() { return "Manual"; }

        @Override public long bytesDone() { return savedBytes; }

        @Override void halt() { CharmCrawl.Queue q = queue; if (q != null) q.close(); CharmNet.wake(); }

        @Override
        public void save() {
            try { if (queue != null) store.savePlan(queue.snapshot()); } catch (IOException | RuntimeException e) { /* saved at the next step */ }
        }

        @Override
        public Step runStep(Control c) throws Exception {
            control = c;
            lastId = PAGES_ID;
            if (queue == null) init();
            final CharmCrawl.Queue q = queue;
            final long deadline = System.currentTimeMillis() + DownloadPolicy.BATCH_MS;
            Thread[] ws = new Thread[CharmCrawl.MAX_IN_FLIGHT];
            for (int i = 0; i < ws.length; i++) {
                ws[i] = new Thread(() -> pageWorker(q, deadline), "charm-page-" + i);
                ws[i].start();
            }
            joinAll(ws);
            store.savePlan(q.snapshot());
            int d, t;
            synchronized (stat) { d = doneCount; t = totalCount; }
            if (failure == null && !c.cancelled() && q.pending() == 0) {
                band = -1;
                return Step.finished(d, t);
            }
            return stepOrThrow(c, Step.progress(d, t, lowerFirst(CharmCrawl.bandStatus(band))));
        }

        private void init() throws Exception {
            CharmCrawl.Queue q = new CharmCrawl.Queue();
            ensureLists();
            // the queue, in priority order: the saved plan (so a restart keeps its order), then every planned topic, then
            // the sub-pages found earlier (found.txt), then sub-pages hiding in pages saved before the download looked
            done = java.util.concurrent.ConcurrentHashMap.newKeySet();
            done.addAll(store.done());
            List<String> all = new ArrayList<>();
            for (String u : store.plan()) if (CharmCrawl.inScope(u)) all.add(CharmCrawl.normalize(u));
            all.addAll(CharmCrawl.plan(manuals.topics()));
            for (CharmTopics.Topic t : store.found()) {
                String u = CharmCrawl.normalize(t.url);
                if (CharmCrawl.inScope(u)) all.add(u);
            }
            for (String u : all) seed(q, u);
            rescanSaved(q);
            store.savePlan(q.snapshot());
            int d = 0;
            for (String u : q.snapshot()) if (done.contains(u)) d++;
            synchronized (STAT) { totalCount = q.known(); doneCount = d; band = q.currentBand(); }
            savedBytes = store.bytes();
            queue = q;
            publish(title(), d, q.known(), lowerFirst(CharmCrawl.bandStatus(band)));
        }

        private void seed(CharmCrawl.Queue q, String u) {
            if (done.contains(u)) q.addDone(u); else q.add(u);
        }

        /** One of two threads: takes the next page in priority order, fetches it, queues the sub-pages it found at its front. */
        private void pageWorker(CharmCrawl.Queue q, long deadline) {
            try {
                while (!cancelled() && System.currentTimeMillis() < deadline) {
                    String url = q.take();
                    if (url == null) break;
                    try {
                        if (cancelled()) throw new Stopped();
                        List<CharmTopics.Topic> sub = fetchPage(url);
                        done.add(url);
                        int added = 0;
                        for (CharmTopics.Topic t : sub) if (q.addChild(CharmCrawl.normalize(t.url), url)) added++;
                        boolean save;
                        int d, t;
                        synchronized (STAT) {
                            doneCount++;
                            totalCount += added;
                            sinceSave += 1;
                            save = sinceSave >= 50;
                            if (save) sinceSave = 0;
                            band = q.currentBand();
                            d = doneCount; t = totalCount;
                        }
                        if (save) store.savePlan(q.snapshot());
                        publish(title(), d, t, lowerFirst(CharmCrawl.bandStatus(band)));
                    } finally {
                        q.finish(url);
                    }
                }
            } catch (Stopped e) {
                closing = true;
                halt();
            } catch (InterruptedException e) {
                closing = true;
                halt();
            } catch (Failed e) {
                fail(e);
            } catch (IOException | RuntimeException e) {
                fail(new Failed("Stopped: " + e.getMessage()));
            }
        }

        /** Looks for sub-page links in pages saved by an earlier version, once each, from the local copy (no requests). */
        private void rescanSaved(CharmCrawl.Queue q) throws Stopped, IOException {
            Set<String> scanned = store.scanned();
            for (String u : store.savedUrls()) {
                if (cancelled()) throw new Stopped();
                if (scanned.contains(u) || !CharmCrawl.inScope(u)) continue;
                String html = store.savedHtml(u);
                if (html != null) {
                    for (CharmTopics.Topic t : store.addFound(CharmCrawl.subPages(html, u))) seed(q, CharmCrawl.normalize(t.url));
                }
                store.markScanned(u);
            }
        }

        /** The three topic lists, unless the store already holds them (imported saved pages or an earlier run). */
        private void ensureLists() throws Stopped, Failed {
            for (String list : CharmCrawl.LISTS) {
                if (manuals.topicLists().contains(CharmCrawl.normalize(list))) continue;
                byte[] b = get(list, 12_000_000);
                if (b == null) throw new Failed("Could not get a topic list from charm.li. Check the connection, then tap Resume.");
                List<CharmTopics.Topic> found = CharmTopics.parse(new String(b, StandardCharsets.UTF_8), list);
                if (found.isEmpty()) continue;
                manuals.saveTopics(CharmTopics.merge(manuals.topics(), found));
                manuals.noteTopicList(list);
            }
        }

        private byte[] get(String url, int maxBytes) throws Stopped, Failed {
            CharmNet.Res r = getRes(url, maxBytes);
            return r == null ? null : r.data;
        }

        /** Downloads one page (its images are only recorded); returns the sub-pages it links to that are in scope (already kept in found.txt). */
        private List<CharmTopics.Topic> fetchPage(String url) throws Stopped, Failed, IOException {
            byte[] b = get(url, 6_000_000);
            if (b == null) { store.markDone(url); return new ArrayList<>(); }
            String html = new String(b, StandardCharsets.UTF_8);
            if (!html.toLowerCase(Locale.ROOT).contains("<html") && !html.toLowerCase(Locale.ROOT).contains("<body")) { store.markDone(url); return new ArrayList<>(); }
            List<CharmTopics.Topic> sub = CharmCrawl.subPages(html, url);
            store.addFound(sub);
            CharmCrawl.Page page = CharmCrawl.localize(html, url);
            store.addImages(page.images);               // remembered, not fetched: the viewer or Get all diagrams does that
            Matcher m = TITLE.matcher(html);
            String title = m.find() ? CharmTopics.text(m.group(1)) : "";
            if (title.isEmpty()) title = CharmTopics.pathOf(java.net.URI.create(url).getRawPath());
            store.savePage(url, title, page.html, CharmTopics.pageText(html));
            synchronized (STAT) { savedBytes += page.html.length(); }
            store.markScanned(url);
            return sub;
        }
    }

    // ---------------- Get all diagrams ----------------

    /** Every image the saved pages point at that is not on the tablet yet, two at a time, in page order. */
    static final class ImagesJob extends Base {
        private List<String> missing;
        private final AtomicInteger next = new AtomicInteger();

        ImagesJob(Context c) { super(c); }

        @Override public String id() { return IMAGES_ID; }

        @Override public String title() { return "Manual diagrams"; }

        @Override public long bytesDone() { return imgBytes; }

        @Override void halt() { CharmNet.wake(); }

        @Override public void save() { /* every image is on disk (and marked gone) as it arrives */ }

        @Override
        public Step runStep(Control c) throws Exception {
            control = c;
            lastId = IMAGES_ID;
            if (missing == null) {
                List<String> m = store.missingImages();
                int total = store.imageCount();
                synchronized (STAT) { imgTotal = total; imgDone = total - m.size(); }
                imgBytes = store.imageBytes();
                missing = m;
                publish(title(), imgDone, imgTotal, "");
            }
            final long deadline = System.currentTimeMillis() + DownloadPolicy.BATCH_MS;
            Thread[] ws = new Thread[CharmCrawl.MAX_IN_FLIGHT];
            for (int i = 0; i < ws.length; i++) {
                ws[i] = new Thread(() -> {
                    try {
                        while (!cancelled() && System.currentTimeMillis() < deadline) {
                            int k = next.getAndIncrement();
                            if (k >= missing.size()) break;
                            fetchImage(missing.get(k));
                        }
                    } catch (Stopped e) {
                        closing = true;
                        halt();
                    } catch (Failed e) {
                        fail(e);
                    } catch (IOException | RuntimeException e) {
                        fail(new Failed("Stopped: " + e.getMessage()));
                    }
                }, "charm-img-" + i);
                ws[i].start();
            }
            joinAll(ws);
            if (failure == null && !c.cancelled() && !closing && next.get() >= missing.size()) return Step.finished(imgDone, imgTotal);
            return stepOrThrow(c, Step.progress(imgDone, imgTotal, ""));
        }

        private void fetchImage(String img) throws Stopped, Failed, IOException {
            if (store.imageFile(img).exists()) {
                synchronized (STAT) { imgDone++; }
                return;
            }
            CharmNet.Res r = getRes(img, 8_000_000);
            if (r != null && r.data != null && (r.type.isEmpty() || r.type.startsWith("image/"))) {
                long n = store.saveImage(img, r.data);
                synchronized (STAT) { imgBytes += n; savedBytes += n; }
            } else {
                store.markGone(img);                    // not there at charm.li: do not ask again
            }
            synchronized (STAT) { imgDone++; }
            publish(title(), imgDone, imgTotal, "");
        }
    }
}
