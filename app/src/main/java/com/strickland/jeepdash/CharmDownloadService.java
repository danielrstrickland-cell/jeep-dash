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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Downloads the offline charm.li copy: one request at a time, at most one a second, Wi-Fi (unmetered) only, only the
 * planned pages and the images they hold. Runs as a foreground service so it keeps going with the screen off. The
 * place is kept after every page (done.txt), so a pause, a restart or Android's time limit loses nothing.
 */
public final class CharmDownloadService extends Service {
    static final String ACTION_START = "com.strickland.jeepdash.charm.START", ACTION_PAUSE = "com.strickland.jeepdash.charm.PAUSE";
    private static final String CHANNEL = "offline_manual";
    private static final int NOTIFICATION_ID = 41;

    enum State { IDLE, RUNNING, WAITING_WIFI, BACKOFF, PAUSED, LOW_STORAGE, TIMED_OUT, DONE, ERROR }

    // read by the Manual tab
    static volatile State state = State.IDLE;
    static volatile int doneCount, totalCount;
    static volatile long savedBytes;
    static volatile String message = "";
    static volatile long backoffUntil;

    static boolean active() { return state == State.RUNNING || state == State.WAITING_WIFI || state == State.BACKOFF; }

    static void start(Context c) {
        Intent i = new Intent(c, CharmDownloadService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void pause(Context c) { c.startService(new Intent(c, CharmDownloadService.class).setAction(ACTION_PAUSE)); }

    private final Object lock = new Object();
    private volatile boolean stop;
    private Thread worker;
    private OfflineStore store;
    private ManualStore manuals;
    private volatile Network net;                      // an unmetered network, or null
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback callback;
    private long lastRequest, lastNotify;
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
        watchNetwork();
        worker = new Thread(this::run, "charm-offline");
        worker.start();
        return START_NOT_STICKY;
    }

    /** Android 15 stops a data-sync service after about 6 hours a day: the place is already saved, so just stop cleanly. */
    public void onTimeout(int startId, int fgsType) {
        state = State.TIMED_OUT;
        message = "Android's daily limit for background downloads was reached. Tap Resume later.";
        stop = true;
        synchronized (lock) { lock.notifyAll(); }
        endForeground(true);
        stopSelf();
    }

    public void onTimeout(int startId) { onTimeout(startId, 0); }

    @Override
    public void onDestroy() {
        stop = true;
        synchronized (lock) { lock.notifyAll(); }
        unwatchNetwork();
        if (active()) { state = State.PAUSED; message = "Paused"; }
        super.onDestroy();
    }

    private void requestStop(State s, String msg) {
        stop = true;
        state = s;
        message = msg;
        synchronized (lock) { lock.notifyAll(); }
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
                .setContentTitle("Offline service manual")
                .setContentText(statusLine())
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(active());
        if (active()) {
            b.setProgress(Math.max(1, totalCount), Math.min(doneCount, Math.max(1, totalCount)), false);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Pause", pause).build());
        }
        return b.build();
    }

    static String statusLine() {
        String of = String.format(Locale.US, "%,d of %,d", doneCount, totalCount), mb = size(savedBytes);
        switch (state) {
            case WAITING_WIFI: return "Waiting for Wi-Fi \u00b7 " + of + " found so far \u00b7 " + mb;
            case BACKOFF: return "Site is busy, waiting to retry \u00b7 " + of + " found so far \u00b7 " + mb;
            case DONE: return "Downloaded " + of + " pages \u00b7 " + mb;
            case LOW_STORAGE: case TIMED_OUT: case ERROR: return message;
            case PAUSED: return "Paused \u00b7 " + of + " found so far \u00b7 " + mb;
            default: return "Downloading: " + of + " found so far \u00b7 " + mb;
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

    private void sleep(long ms) throws Stop {
        long end = System.currentTimeMillis() + ms;
        synchronized (lock) {
            while (!stop) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return;
                try { lock.wait(Math.min(left, 5000)); } catch (InterruptedException e) { stop = true; }
                notifyProgress(false);
            }
        }
        throw new Stop();
    }

    private void waitForWifi() throws Stop {
        while (net == null) {
            if (stop) throw new Stop();
            state = State.WAITING_WIFI;
            notifyProgress(true);
            synchronized (lock) { try { lock.wait(5000); } catch (InterruptedException e) { stop = true; } }
        }
        if (stop) throw new Stop();
        if (state == State.WAITING_WIFI || state == State.BACKOFF) { state = State.RUNNING; notifyProgress(true); }
    }

    // ---------------- requests ----------------

    /** One GET of an allowed address; the body, or null when the page is not there. Waits and retries on 429/5xx. */
    private byte[] get(String url, int maxBytes) throws Stop {
        String cur = url;
        while (!stop) {
            waitForWifi();
            if (store.root().getUsableSpace() < CharmCrawl.MIN_FREE_BYTES) {
                state = State.LOW_STORAGE;
                message = "Stopped: less than 1 GB free on this tablet. Free some space, then tap Resume.";
                throw new Stop();
            }
            sleep(CharmCrawl.waitMs(lastRequest, System.currentTimeMillis()));
            lastRequest = System.currentTimeMillis();
            Network n = net;
            if (n == null) continue;
            HttpURLConnection c = null;
            try {
                for (int hop = 0; hop < 4; hop++) {
                    if (!CharmCrawl.isAllowed(cur)) return null;
                    c = (HttpURLConnection) n.openConnection(new URL(cur));
                    c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("User-Agent", CharmCrawl.USER_AGENT);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = c.getHeaderField("Location");
                        c.disconnect();
                        if (loc == null) return null;
                        cur = CharmCrawl.normalize(new URL(new URL(cur), loc).toString());
                        if (hop == 3) return null;
                        sleep(CharmCrawl.waitMs(lastRequest, System.currentTimeMillis()));
                        lastRequest = System.currentTimeMillis();
                        continue;
                    }
                    if (code == 200) {
                        ByteArrayOutputStream b = new ByteArrayOutputStream();
                        try (InputStream in = c.getInputStream()) {
                            byte[] buf = new byte[16384];
                            int k;
                            while ((k = in.read(buf)) > 0) {
                                if (stop) throw new Stop();
                                b.write(buf, 0, k);
                                if (b.size() > maxBytes) return null;
                            }
                        }
                        backoff.reset();
                        return b.toByteArray();
                    }
                    if (CharmCrawl.shouldBackOff(code)) {
                        long w = backoff.next();
                        state = State.BACKOFF;
                        backoffUntil = System.currentTimeMillis() + w;
                        notifyProgress(true);
                        c.disconnect();
                        c = null;
                        sleep(w);
                        state = State.RUNNING;
                        break;                          // same page again, same place
                    }
                    return null;                        // gone or refused: skip it
                }
            } catch (IOException | RuntimeException e) {
                if (stop) throw new Stop();
                if (net == null) continue;              // Wi-Fi went away: wait for it
                long w = backoff.next();
                state = State.BACKOFF;
                backoffUntil = System.currentTimeMillis() + w;
                notifyProgress(true);
                sleep(w);
                state = State.RUNNING;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new Stop();
    }

    // ---------------- the download ----------------

    private void run() {
        try {
            ensureLists();
            // the queue: every planned topic, then the sub-pages found earlier (kept in found.txt), then sub-pages
            // hiding in pages saved before the download looked for them
            List<String> plan = CharmCrawl.plan(manuals.topics());
            Set<String> known = new HashSet<>(plan);
            ArrayDeque<String> queue = new ArrayDeque<>(plan);
            for (CharmTopics.Topic t : store.found()) {
                String u = CharmCrawl.normalize(t.url);
                if (CharmCrawl.inScope(u) && known.add(u)) queue.add(u);
            }
            Set<String> done = store.done();
            rescanSaved(done, known, queue);
            store.savePlan(new ArrayList<>(known));
            totalCount = known.size();
            int d = 0;
            for (String u : known) if (done.contains(u)) d++;
            doneCount = d;
            savedBytes = store.bytes();
            notifyProgress(true);
            int sinceSave = 0;
            while (!queue.isEmpty()) {
                if (stop) throw new Stop();
                String url = queue.poll();
                if (done.contains(url)) continue;
                List<CharmTopics.Topic> sub = fetchPage(url);
                done.add(url);
                doneCount++;
                for (CharmTopics.Topic t : sub) {
                    String u = CharmCrawl.normalize(t.url);
                    if (known.add(u)) { queue.add(u); totalCount++; sinceSave++; }
                }
                if (sinceSave >= 50) { store.savePlan(new ArrayList<>(known)); sinceSave = 0; }
                notifyProgress(false);
            }
            store.savePlan(new ArrayList<>(known));
            state = State.DONE;
            message = "Done";
            endForeground(false);
            notifyProgress(true);
        } catch (Stop s) {
            if (state == State.RUNNING || state == State.WAITING_WIFI || state == State.BACKOFF) { state = State.PAUSED; message = "Paused"; }
            endForeground(state == State.PAUSED);
            if (state != State.PAUSED) notifyProgress(true);
        } catch (IOException | RuntimeException e) {
            state = State.ERROR;
            message = "Stopped: " + e.getMessage();
            endForeground(false);
            notifyProgress(true);
        }
        stopSelf();
    }

    /** Looks for sub-page links in pages saved by an earlier version, once each, from the local copy (no requests). */
    private void rescanSaved(Set<String> done, Set<String> known, ArrayDeque<String> queue) throws Stop, IOException {
        Set<String> scanned = store.scanned();
        for (String u : store.savedUrls()) {
            if (stop) throw new Stop();
            if (scanned.contains(u) || !CharmCrawl.inScope(u)) continue;
            String html = store.savedHtml(u);
            if (html != null) {
                for (CharmTopics.Topic t : store.addFound(CharmCrawl.subPages(html, u))) {
                    String n = CharmCrawl.normalize(t.url);
                    if (known.add(n)) queue.add(n);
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

    /** Downloads one page and its images; returns the sub-pages it links to that are in scope (already kept in found.txt). */
    private List<CharmTopics.Topic> fetchPage(String url) throws Stop, IOException {
        byte[] b = get(url, 6_000_000);
        if (b == null) { store.markDone(url); return new ArrayList<>(); }
        String html = new String(b, StandardCharsets.UTF_8);
        if (!html.toLowerCase(Locale.ROOT).contains("<html") && !html.toLowerCase(Locale.ROOT).contains("<body")) { store.markDone(url); return new ArrayList<>(); }
        List<CharmTopics.Topic> sub = CharmCrawl.subPages(html, url);
        store.addFound(sub);
        CharmCrawl.Page page = CharmCrawl.localize(html, url);
        for (String img : page.images) {
            File f = store.imageFile(img);
            if (f.exists()) continue;
            byte[] data = get(img, 8_000_000);
            if (data == null) continue;
            File tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(data); }
            if (!tmp.renameTo(f)) tmp.delete();
            savedBytes += data.length;
        }
        Matcher m = TITLE.matcher(html);
        String title = m.find() ? CharmTopics.text(m.group(1)) : "";
        if (title.isEmpty()) title = CharmTopics.pathOf(java.net.URI.create(url).getRawPath());
        store.savePage(url, title, page.html, CharmTopics.pageText(html));
        savedBytes += page.html.length();
        store.markScanned(url);
        return sub;
    }
}
