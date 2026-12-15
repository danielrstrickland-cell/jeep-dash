package com.strickland.jeepdash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.IBinder;

import com.strickland.jeepdash.core.CharmCrawl;
import com.strickland.jeepdash.core.CharmTopics;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads the offline charm.li copy, text first: pages only (their images are recorded, not fetched; the viewer fetches
 * a page's missing images when it opens, and Get all diagrams fetches the rest). At most 2 requests in flight and 2 starts
 * a second overall (CharmNet), one at a time for the rest of a run after any 429, Wi-Fi (unmetered) only, planned pages in
 * priority order (CharmCrawl.Queue). Runs as a foreground service so it keeps going with the screen off. The place is kept
 * after every page (done.txt, plan.txt), so a pause, a restart or Android's time limit loses nothing.
 */
public final class CharmDownloadService extends Service {
    static final String ACTION_START = "com.strickland.jeepdash.charm.START", ACTION_PAUSE = "com.strickland.jeepdash.charm.PAUSE",
            ACTION_IMAGES = "com.strickland.jeepdash.charm.IMAGES";
    private static final String CHANNEL = "offline_manual";
    private static final int NOTIFICATION_ID = 41;

    enum State { IDLE, RUNNING, WAITING_WIFI, BACKOFF, PAUSED, LOW_STORAGE, TIMED_OUT, DONE, ERROR }

    enum Mode { PAGES, IMAGES }

    // read by the Manual tab
    static volatile State state = State.IDLE;
    static volatile Mode mode = Mode.PAGES;
    static volatile int doneCount, totalCount, imgDone, imgTotal, band = -1;
    static volatile long savedBytes, imgBytes;
    static volatile String message = "";
    static volatile long backoffUntil;

    static boolean active() { return state == State.RUNNING || state == State.WAITING_WIFI || state == State.BACKOFF; }

    static void start(Context c) { start(c, Mode.PAGES); }

    static void start(Context c, Mode m) {
        Intent i = new Intent(c, CharmDownloadService.class).setAction(m == Mode.IMAGES ? ACTION_IMAGES : ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void pause(Context c) { c.startService(new Intent(c, CharmDownloadService.class).setAction(ACTION_PAUSE)); }

    private final Object lock = new Object();
    private volatile boolean stop;
    private Thread worker;
    private final Object stat = new Object();          // guards the shared counters
    private volatile CharmCrawl.Queue queue;
    private OfflineStore store;
    private ManualStore manuals;
    private volatile Network net;                      // an unmetered network, or null
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback callback;
    private volatile long lastNotify;
    private final CharmCrawl.Backoff backoff = new CharmCrawl.Backoff();

    private static final class Stop extends Exception { }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_PAUSE.equals(a)) {
            requestStop(State.PAUSED, "Paused");
            return START_NOT_STICKY;
        }
        goForeground();
        if (worker != null && worker.isAlive()) return START_NOT_STICKY;
        store = OfflineStore.get(this);
        manuals = ManualStore.get(this);
        stop = false;
        state = State.RUNNING;
        message = "";
        mode = ACTION_IMAGES.equals(a) ? Mode.IMAGES : Mode.PAGES;
        CharmNet.resetLimit();
        watchNetwork();
        worker = new Thread(mode == Mode.IMAGES ? this::runImages : this::run, "charm-offline");
        worker.start();
        return START_NOT_STICKY;
    }

    /** Android 15 stops a data-sync service after about 6 hours a day: the place is already saved, so just stop cleanly. */
    public void onTimeout(int startId, int fgsType) {
        state = State.TIMED_OUT;
        message = "Android's daily limit for background downloads was reached. Tap Resume later.";
        halt();
        endForeground(true);
        stopSelf();
    }

    public void onTimeout(int startId) { onTimeout(startId, 0); }

    /** Stops every worker: the flag, the shared request gate and the queue are all woken. */
    private void halt() {
        stop = true;
        CharmCrawl.Queue q = queue;
        if (q != null) q.close();
        CharmNet.wake();
        synchronized (lock) { lock.notifyAll(); }
    }

    @Override
    public void onDestroy() {
        halt();
        unwatchNetwork();
        if (active()) { state = State.PAUSED; message = "Paused"; }
        super.onDestroy();
    }

    private void requestStop(State s, String msg) {
        state = s;
        message = msg;
        halt();
        endForeground(true);
        stopSelf();
    }

    // ---------------- foreground and notification ----------------

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Offline manual download", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIFICATION_ID, notification());
        } catch (RuntimeException e) {
            // not allowed right now; the download runs while the app is open
        }
    }

    private void endForeground(boolean remove) {
        try {
            if (remove) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(STOP_FOREGROUND_DETACH);
        } catch (RuntimeException e) { /* not in the foreground */ }
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MaintenanceActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getService(this, 2,
                new Intent(this, CharmDownloadService.class).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(mode == Mode.IMAGES ? "Offline service manual diagrams" : "Offline service manual")
                .setContentText(statusLine())
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(active());
        if (active()) {
            int tot = mode == Mode.IMAGES ? imgTotal : totalCount, dn = mode == Mode.IMAGES ? imgDone : doneCount;
            b.setProgress(Math.max(1, tot), Math.min(dn, Math.max(1, tot)), false);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Pause", pause).build());
        }
        return b.build();
    }

    static String statusLine() {
        if (mode == Mode.IMAGES) return imagesLine();
        String of = String.format(Locale.US, "%,d of %,d", doneCount, totalCount), mb = size(savedBytes);
        String bandNow = CharmCrawl.bandStatus(band);
        String tail = bandNow.isEmpty() ? "" : "\n" + bandNow;
        switch (state) {
            case WAITING_WIFI: return "Waiting for Wi-Fi \u00b7 " + of + " found so far \u00b7 " + mb + tail;
            case BACKOFF: return "Site is busy, waiting to retry \u00b7 " + of + " found so far \u00b7 " + mb + tail;
            case DONE: return "Downloaded " + of + " pages \u00b7 " + mb;
            case LOW_STORAGE: case TIMED_OUT: case ERROR: return message;
            case PAUSED: return "Paused \u00b7 " + of + " found so far \u00b7 " + mb + tail;
            default: return "Downloading: " + of + " found so far \u00b7 " + mb + tail;
        }
    }

    static String imagesLine() {
        String d = String.format(Locale.US, "Diagrams: %,d of %,d \u00b7 %s", imgDone, imgTotal, size(imgBytes));
        switch (state) {
            case WAITING_WIFI: return "Waiting for Wi-Fi \u00b7 " + d;
            case BACKOFF: return "Site is busy, waiting to retry \u00b7 " + d;
            case LOW_STORAGE: case TIMED_OUT: case ERROR: return message;
            case PAUSED: return "Paused \u00b7 " + d;
            default: return d;
        }
    }

    static String size(long b) {
        return b >= 1_000_000_000L ? String.format(Locale.US, "%.2f GB", b / 1e9) : String.format(Locale.US, "%,d MB", b / 1_000_000L);
    }

    private void notifyProgress(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 4000) return;
        lastNotify = now;
        NotificationManager nm = getSystemService(NotificationManager.class);
        try { if (nm != null) nm.notify(NOTIFICATION_ID, notification()); } catch (RuntimeException e) { /* skipped */ }
    }

    // ---------------- Wi-Fi ----------------

    private void watchNetwork() {
        if (callback != null) return;
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        callback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { net = n; synchronized (lock) { lock.notifyAll(); } }
            @Override public void onLost(Network n) { if (n.equals(net)) net = null; synchronized (lock) { lock.notifyAll(); } }
        };
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).build(), callback);
        } catch (RuntimeException e) {
            callback = null;
            net = null;
        }
    }

    private void unwatchNetwork() {
        if (callback != null && cm != null) try { cm.unregisterNetworkCallback(callback); } catch (RuntimeException e) { /* gone */ }
        callback = null;
    }

    private void waitForWifi() throws Stop {
        while (net == null) {
            if (stop) throw new Stop();
            state = State.WAITING_WIFI;
            notifyProgress(true);
            synchronized (lock) { try { lock.wait(5000); } catch (InterruptedException e) { stop = true; } }
        }
        if (stop) throw new Stop();
        if (state == State.WAITING_WIFI || (state == State.BACKOFF && CharmNet.pausedFor() == 0)) { state = State.RUNNING; notifyProgress(true); }
    }

    // ---------------- requests ----------------

    private void checkSpace() throws Stop {
        if (store.root().getUsableSpace() < CharmCrawl.MIN_FREE_BYTES) {
            state = State.LOW_STORAGE;
            message = "Stopped: less than 1 GB free on this tablet. Free some space, then tap Resume.";
            throw new Stop();
        }
    }

    /** Slows every worker down: 60 s, doubling up to 10 minutes; after a 429 the rest of the run is one request at a time. */
    private void backOff(boolean tooMany) {
        synchronized (backoff) {
            if (CharmNet.pausedFor() == 0) {            // a pause already running covers every worker
                long w = backoff.next();
                CharmNet.pauseAll(w);
                backoffUntil = System.currentTimeMillis() + w;
            }
        }
        if (tooMany) CharmNet.dropToOne();
        if (state == State.RUNNING) state = State.BACKOFF;
        notifyProgress(true);
    }

    /** One GET of an allowed address; the answer, or null when the page is not there. Waits and retries on 429/5xx. */
    private CharmNet.Res getRes(String url, int maxBytes) throws Stop {
        while (!stop) {
            waitForWifi();
            checkSpace();
            Network n = net;
            if (n == null) continue;
            CharmNet.Res r;
            try {
                r = CharmNet.fetch(n, url, maxBytes, () -> stop);
            } catch (InterruptedIOException e) {
                throw new Stop();
            } catch (IOException | RuntimeException e) {
                if (stop) throw new Stop();
                if (net == null) continue;              // Wi-Fi went away: wait for it
                backOff(false);
                continue;
            }
            if (r.code == 200) {
                synchronized (backoff) { backoff.reset(); }
                if (state == State.BACKOFF && CharmNet.pausedFor() == 0) { state = State.RUNNING; notifyProgress(true); }
                return r;
            }
            if (CharmCrawl.shouldBackOff(r.code)) { backOff(r.code == 429); continue; }   // same page again, same place
            return null;                                // gone or refused: skip it
        }
        throw new Stop();
    }

    private byte[] get(String url, int maxBytes) throws Stop {
        CharmNet.Res r = getRes(url, maxBytes);
        return r == null ? null : r.data;
    }

    // ---------------- the download ----------------

    private void run() {
        CharmCrawl.Queue q = new CharmCrawl.Queue();
        queue = q;
        try {
            ensureLists();
            // the queue, in priority order: the saved plan (so a restart keeps its order), then every planned topic, then
            // the sub-pages found earlier (found.txt), then sub-pages hiding in pages saved before the download looked
            Set<String> done = java.util.concurrent.ConcurrentHashMap.newKeySet();
            done.addAll(store.done());
            List<String> all = new ArrayList<>();
            for (String u : store.plan()) if (CharmCrawl.inScope(u)) all.add(CharmCrawl.normalize(u));
            all.addAll(CharmCrawl.plan(manuals.topics()));
            for (CharmTopics.Topic t : store.found()) {
                String u = CharmCrawl.normalize(t.url);
                if (CharmCrawl.inScope(u)) all.add(u);
            }
            for (String u : all) seed(q, done, u);
            rescanSaved(done, q);
            store.savePlan(q.snapshot());
            int d = 0;
            for (String u : q.snapshot()) if (done.contains(u)) d++;
            synchronized (stat) { totalCount = q.known(); doneCount = d; band = q.currentBand(); }
            savedBytes = store.bytes();
            notifyProgress(true);
            Thread[] ws = new Thread[CharmCrawl.MAX_IN_FLIGHT];
            for (int i = 0; i < ws.length; i++) {
                ws[i] = new Thread(() -> pageWorker(q, done), "charm-page-" + i);
                ws[i].start();
            }
            for (Thread t : ws) {
                try { t.join(); } catch (InterruptedException e) { halt(); }
            }
            store.savePlan(q.snapshot());
            if (stop) throw new Stop();
            band = -1;
            state = State.DONE;
            message = "Done";
            endForeground(false);
            notifyProgress(true);
        } catch (Stop s) {
            finishStopped();
        } catch (IOException | RuntimeException e) {
            state = State.ERROR;
            message = "Stopped: " + e.getMessage();
            endForeground(false);
            notifyProgress(true);
        }
        stopSelf();
    }

    private void finishStopped() {
        try { if (queue != null) store.savePlan(queue.snapshot()); } catch (IOException | RuntimeException e) { /* saved at the next run */ }
        if (state == State.RUNNING || state == State.WAITING_WIFI || state == State.BACKOFF) { state = State.PAUSED; message = "Paused"; }
        endForeground(state == State.PAUSED);
        if (state != State.PAUSED) notifyProgress(true);
    }

    private static void seed(CharmCrawl.Queue q, Set<String> done, String u) {
        if (done.contains(u)) q.addDone(u); else q.add(u);
    }

    /** One of two threads: takes the next page in priority order, fetches it, queues the sub-pages it found at its front. */
    private void pageWorker(CharmCrawl.Queue q, Set<String> done) {
        try {
            for (String url = q.take(); url != null; url = q.take()) {
                try {
                    if (stop) throw new Stop();
                    List<CharmTopics.Topic> sub = fetchPage(url);
                    done.add(url);
                    int added = 0;
                    for (CharmTopics.Topic t : sub) if (q.addChild(CharmCrawl.normalize(t.url), url)) added++;
                    boolean save;
                    synchronized (stat) {
                        doneCount++;
                        totalCount += added;
                        sinceSave += 1;
                        save = sinceSave >= 50;
                        if (save) sinceSave = 0;
                        band = q.currentBand();
                    }
                    if (save) store.savePlan(q.snapshot());
                    notifyProgress(false);
                } finally {
                    q.finish(url);
                }
            }
        } catch (Stop e) {
            halt();
        } catch (InterruptedException e) {
            halt();
        } catch (IOException | RuntimeException e) {
            state = State.ERROR;
            message = "Stopped: " + e.getMessage();
            halt();
        }
    }

    private int sinceSave;

    /** Get all diagrams: every image the saved pages point at that is not on the tablet yet, two at a time, in page order. */
    private void runImages() {
        try {
            List<String> missing = store.missingImages();
            int total = store.imageCount();
            synchronized (stat) { imgTotal = total; imgDone = total - missing.size(); }
            imgBytes = store.imageBytes();
            notifyProgress(true);
            final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
            Thread[] ws = new Thread[CharmCrawl.MAX_IN_FLIGHT];
            for (int i = 0; i < ws.length; i++) {
                ws[i] = new Thread(() -> {
                    try {
                        for (int k = next.getAndIncrement(); k < missing.size() && !stop; k = next.getAndIncrement()) fetchImage(missing.get(k));
                    } catch (Stop e) {
                        halt();
                    } catch (IOException | RuntimeException e) {
                        state = State.ERROR;
                        message = "Stopped: " + e.getMessage();
                        halt();
                    }
                }, "charm-img-" + i);
                ws[i].start();
            }
            for (Thread t : ws) {
                try { t.join(); } catch (InterruptedException e) { halt(); }
            }
            if (stop) throw new Stop();
            state = State.DONE;
            message = "Done";
            endForeground(false);
            notifyProgress(true);
        } catch (Stop s) {
            finishStopped();
        } catch (RuntimeException e) {
            state = State.ERROR;
            message = "Stopped: " + e.getMessage();
            endForeground(false);
            notifyProgress(true);
        }
        stopSelf();
    }

    private void fetchImage(String img) throws Stop, IOException {
        if (store.imageFile(img).exists()) {
            synchronized (stat) { imgDone++; }
            return;
        }
        CharmNet.Res r = getRes(img, 8_000_000);
        if (r != null && r.data != null && (r.type.isEmpty() || r.type.startsWith("image/"))) {
            long n = store.saveImage(img, r.data);
            synchronized (stat) { imgBytes += n; savedBytes += n; }
        } else {
            store.markGone(img);                        // not there at charm.li: do not ask again
        }
        synchronized (stat) { imgDone++; }
        notifyProgress(false);
    }

    /** Looks for sub-page links in pages saved by an earlier version, once each, from the local copy (no requests). */
    private void rescanSaved(Set<String> done, CharmCrawl.Queue q) throws Stop, IOException {
        Set<String> scanned = store.scanned();
        for (String u : store.savedUrls()) {
            if (stop) throw new Stop();
            if (scanned.contains(u) || !CharmCrawl.inScope(u)) continue;
            String html = store.savedHtml(u);
            if (html != null) {
                for (CharmTopics.Topic t : store.addFound(CharmCrawl.subPages(html, u))) {
                    seed(q, done, CharmCrawl.normalize(t.url));
                }
            }
            store.markScanned(u);
        }
    }

    /** The three topic lists, unless the store already holds them (imported saved pages or an earlier run). */
    private void ensureLists() throws Stop {
        for (String list : CharmCrawl.LISTS) {
            if (manuals.topicLists().contains(CharmCrawl.normalize(list))) continue;
            byte[] b = get(list, 12_000_000);
            if (b == null) {
                state = State.ERROR;
                message = "Could not get a topic list from charm.li. Check the connection, then tap Resume.";
                throw new Stop();
            }
            List<CharmTopics.Topic> found = CharmTopics.parse(new String(b, StandardCharsets.UTF_8), list);
            if (found.isEmpty()) continue;
            manuals.saveTopics(CharmTopics.merge(manuals.topics(), found));
            manuals.noteTopicList(list);
        }
    }

    private static final Pattern TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");

    /** Downloads one page (its images are only recorded); returns the sub-pages it links to that are in scope (already kept in found.txt). */
    private List<CharmTopics.Topic> fetchPage(String url) throws Stop, IOException {
        byte[] b = get(url, 6_000_000);
        if (b == null) { store.markDone(url); return new ArrayList<>(); }
        String html = new String(b, StandardCharsets.UTF_8);
        if (!html.toLowerCase(Locale.ROOT).contains("<html") && !html.toLowerCase(Locale.ROOT).contains("<body")) { store.markDone(url); return new ArrayList<>(); }
        List<CharmTopics.Topic> sub = CharmCrawl.subPages(html, url);
        store.addFound(sub);
        CharmCrawl.Page page = CharmCrawl.localize(html, url);
        store.addImages(page.images);                   // remembered, not fetched: the viewer or Get all diagrams does that
        Matcher m = TITLE.matcher(html);
        String title = m.find() ? CharmTopics.text(m.group(1)) : "";
        if (title.isEmpty()) title = CharmTopics.pathOf(java.net.URI.create(url).getRawPath());
        store.savePage(url, title, page.html, CharmTopics.pageText(html));
        synchronized (stat) { savedBytes += page.html.length(); }
        store.markScanned(url);
        return sub;
    }
}
