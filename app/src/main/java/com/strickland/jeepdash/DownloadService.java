package com.strickland.jeepdash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.DownloadPolicy;
import com.strickland.jeepdash.core.DownloadQueue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * The shared download service: a true foreground service (dataSync) that runs queued {@link DownloadJob}s one at a time, in the
 * order queued, whatever the screens do. No activity starts, binds to or stops it except through the static calls below (Pause
 * and Stop are explicit owner actions). To add work: register a job factory once ({@link #register}, from DashApp.onCreate) and
 * call {@link #enqueue}; see docs/CODEMAP.md.
 *
 * Staying alive with the screen off: a partial wake lock held per batch of work (with a timeout as a safety net, dropped while
 * waiting for Wi-Fi or backing off), a Wi-Fi lock while the service runs, START_STICKY plus a persisted queue with a
 * "wantRunning" flag (restarted from a null intent, and by {@link #resumeIfWanted} when the app is next in front, because
 * Android 12+ will not start a data-sync service from the background), and the owner's battery-optimization exemption (offered
 * once in the charm box). A Wi-Fi-only job waits for an unmetered network with a NetworkCallback and shows "Waiting for Wi-Fi".
 * Android 15's six-hour daily limit ends in onTimeout: the place is saved and a normal notification asks to tap to continue.
 */
public final class DownloadService extends Service {
    static final String ACTION_START = "com.strickland.jeepdash.download.START", ACTION_PAUSE = "com.strickland.jeepdash.download.PAUSE",
            ACTION_STOP = "com.strickland.jeepdash.download.STOP";
    /** Extra on the Maintenance screen's intent: restart the downloads (the "tap to continue" notification). */
    static final String EXTRA_RESUME = "resume_downloads";
    private static final String CHANNEL = "offline_manual", CHANNEL_ALERT = "offline_manual_alert";
    private static final int NOTIFICATION_ID = 41, ALERT_ID = 42;
    private static final String BATTERY_TIP_KEY = "dl_battery_tip_done";

    enum State { IDLE, QUEUED, RUNNING, WAITING_WIFI, BACKOFF, PAUSED, LOW_STORAGE, TIMED_OUT, DONE, ERROR }

    /** Builds the job for a queued entry (after a restart too); null when the entry is no longer valid. */
    interface Factory { DownloadJob create(Context c, DownloadQueue.Entry e); }

    // ---------------- what the screens read ----------------

    static volatile State state = State.IDLE;      // of the current job
    static volatile String currentId;              // the job the state belongs to (the last one, once all are done)
    static volatile String message = "";
    static volatile String line = "";              // "Manual: 2,345 of 9,870 · engine and fuel ready"
    static volatile int doneNow, totalNow;
    static volatile boolean running;               // the worker is alive

    private static final Map<String, Factory> FACTORIES = new ConcurrentHashMap<>();
    private static final Map<String, State> ENDED = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile DownloadService instance;
    private static DownloadQueue queue;            // guarded by DownloadService.class
    private static volatile boolean posted;
    private static volatile long lastPublish;

    static boolean active() { return state == State.QUEUED || state == State.RUNNING || state == State.WAITING_WIFI || state == State.BACKOFF; }

    // ---------------- the API other features use ----------------

    /** Teaches the service to rebuild jobs of this kind from the saved queue. Call once from Application.onCreate. */
    static void register(String kind, Factory f) { FACTORIES.put(kind, f); }

    /** Loads the saved queue (a small file); call from Application.onCreate. */
    static void init(Context c) {
        Context a = c.getApplicationContext();
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            DownloadQueue.Entry e = q.current();
            if (e != null && currentId == null) {
                currentId = e.id;
                state = q.wantRunning() ? State.QUEUED : State.PAUSED;
            }
        }
    }

    /**
     * Adds a job at the back of the queue (nothing happens if it is queued already), says the owner wants downloads running and
     * starts the service. Call from a foreground screen. wifiOnly: wait for an unmetered network (the default for jobs).
     */
    static void enqueue(Context c, String kind, String id, String title, boolean wifiOnly) {
        Context a = c.getApplicationContext();
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            q.add(new DownloadQueue.Entry(kind, id, title, wifiOnly));
            q.setWantRunning(true);
            persist(a);
            ENDED.remove(id);
            if (!running) { currentId = q.current().id; state = State.QUEUED; message = ""; }
        }
        changed();
        start(a);
    }

    /** Restarts a paused or stopped-by-Android queue (the Resume button, the "tap to continue" notification). */
    static void resume(Context c) {
        Context a = c.getApplicationContext();
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            if (q.isEmpty()) return;
            q.setWantRunning(true);
            persist(a);
            if (!running) { currentId = q.current().id; state = State.QUEUED; message = ""; }
        }
        changed();
        start(a);
    }

    /** Called when a screen is in front: restarts the service if the owner wanted it running and it is not (process death, Android's limit). */
    static void resumeIfWanted(Context c) {
        Context a = c.getApplicationContext();
        boolean go;
        synchronized (DownloadService.class) { go = queue(a).shouldRestart(running); }
        if (go && DashApp.inFront()) {
            synchronized (DownloadService.class) { if (!running) { DownloadQueue.Entry e = queue(a).current(); currentId = e.id; state = State.QUEUED; } }
            changed();
            start(a);
        }
    }

    /** Pause: keeps the queue and every job's place, stops the work. Works from any screen. */
    static void pause(Context c) { end(c, false); }

    /** Stop: drops every queued job (each keeps its own place on disk, so enqueueing it again carries on). */
    static void stop(Context c) { end(c, true); }

    private static void end(Context c, boolean clear) {
        Context a = c.getApplicationContext();
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            q.setWantRunning(false);
            if (clear) q.clear();
            persist(a);
        }
        DownloadService s = instance;
        if (s != null && running) {
            s.requestEnd(clear);
        } else {
            state = clear ? State.IDLE : (state == State.DONE ? State.DONE : State.PAUSED);
            if (clear) currentId = null;
            NotificationManager nm = a.getSystemService(NotificationManager.class);
            if (nm != null && clear) nm.cancel(NOTIFICATION_ID);
            changed();
        }
    }

    static boolean isQueued(String id) { synchronized (DownloadService.class) { return queue != null && queue.has(id); } }

    static boolean wantRunning() { synchronized (DownloadService.class) { return queue != null && queue.wantRunning(); } }

    /** How the job with this id ended (DONE and so on) after it left the queue, or IDLE. */
    static State endedState(String id) { State s = ENDED.get(id); return s == null ? State.IDLE : s; }

    /** Forgets every state (Delete offline copy). */
    static void reset(Context c) {
        stop(c);
        ENDED.clear();
        state = State.IDLE;
        currentId = null;
        line = "";
        doneNow = totalNow = 0;
        changed();
    }

    /** Listeners run on the main thread, shortly after anything changes (at most about twice a second). */
    static void addListener(Runnable r) { if (!LISTENERS.contains(r)) LISTENERS.add(r); }

    static void removeListener(Runnable r) { LISTENERS.remove(r); }

    /** Jobs call this as they go: sets the notification line and counts and tells the listeners. */
    static void progress(String text, int done, int total) {
        line = text;
        doneNow = done;
        totalNow = total;
        DownloadService s = instance;
        if (s != null && s.inBatch) s.syncLocks();      // pushes the wake lock's safety timeout out again
        changed();
    }

    private static void changed() {
        long now = System.currentTimeMillis();
        DownloadService s = instance;
        if (s != null) s.notifyProgress(false);
        if (posted) return;
        posted = true;
        MAIN.postDelayed(() -> {
            posted = false;
            lastPublish = System.currentTimeMillis();
            for (Runnable r : LISTENERS) { try { r.run(); } catch (RuntimeException e) { /* a screen went away */ } }
        }, Math.max(0, 500 - (now - lastPublish)));
    }

    /** Moves the shown state only when it is the expected one (workers racing to say "backing off" or "running again"). */
    static boolean moveState(State from, State to) {
        synchronized (DownloadService.class) {
            if (state != from) return false;
            state = to;
        }
        DownloadService s = instance;
        if (s != null) { s.syncLocks(); s.notifyProgress(true); }
        changed();
        return true;
    }

    // ---------------- what a running job asks of the service ----------------

    /**
     * An allowed network for this job, waiting for one if there is none (the state shows "Waiting for Wi-Fi", the wake lock is
     * dropped meanwhile). Throws Stopped when the service stops or cancelled turns true.
     */
    static Network awaitNetwork(boolean wifiOnly, BooleanSupplier cancelled) throws DownloadJob.Stopped {
        DownloadService s = instance;
        if (s == null) throw new DownloadJob.Stopped();
        return s.await(wifiOnly, cancelled);
    }

    /** True when a network this job may use is there now. */
    static boolean networkOk(boolean wifiOnly) {
        DownloadService s = instance;
        return s != null && s.pick(wifiOnly) != null;
    }

    /** Sleeps up to ms, in short slices, ending early when the service stops. */
    static void sleep(long ms, BooleanSupplier cancelled) throws DownloadJob.Stopped {
        DownloadService s = instance;
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (s == null || s.stop || cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
            synchronized (s.lock) { try { s.lock.wait(Math.min(1000, Math.max(1, end - System.currentTimeMillis()))); } catch (InterruptedException e) { throw new DownloadJob.Stopped(); } }
        }
    }

    // ---------------- battery optimization tip (shown once, in the charm box) ----------------

    /** True when the one-time "allow background" tip should show: not exempt yet and not dismissed before. */
    static boolean batteryTipDue(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm == null || pm.isIgnoringBatteryOptimizations(c.getPackageName())) return false;
            return !c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getBoolean(BATTERY_TIP_KEY, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static void dismissBatteryTip(Context c) {
        c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).edit().putBoolean(BATTERY_TIP_KEY, true).apply();
    }

    /** Opens Android's "let this app ignore battery optimization" question for Jeep Dash (and counts the tip as seen). */
    static void askBatteryExemption(Context c) {
        dismissBatteryTip(c);
        try {
            c.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.getPackageName())));
        } catch (RuntimeException e) {
            try { c.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (RuntimeException e2) { /* no such screen */ }
        }
    }

    // ---------------- queue file ----------------

    private static File queueFile(Context c) { return new File(new File(c.getFilesDir(), "downloads"), "queue.txt"); }

    private static DownloadQueue queue(Context c) {
        synchronized (DownloadService.class) {
            if (queue == null) {
                File f = queueFile(c);
                String text = null;
                try { if (f.exists()) text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); } catch (IOException | RuntimeException e) { /* start empty */ }
                queue = DownloadQueue.parse(text);
            }
            return queue;
        }
    }

    private static void persist(Context c) {
        synchronized (DownloadService.class) {
            if (queue == null) return;
            File f = queueFile(c), tmp = new File(f.getParentFile(), "queue.tmp");
            try {
                f.getParentFile().mkdirs();
                Files.write(tmp.toPath(), queue.serialize().getBytes(StandardCharsets.UTF_8));
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                Diag.warn("DOWNLOAD", "could not save the queue: " + e);
            }
        }
    }

    private static void start(Context c) {
        Intent i = new Intent(c, DownloadService.class).setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (RuntimeException e) {
            // Android will not start a data-sync service from the background: the queue is kept and restarts when the app is in front
            state = State.PAUSED;
            message = "Open Jeep Dash to continue the download.";
            Diag.warn("DOWNLOAD", "could not start the service now: " + e);
            changed();
        }
    }

    // ---------------- the service ----------------

    private final Object lock = new Object();           // wakes waits (network, sleep)
    private final Object locks = new Object();          // guards the two locks below
    private volatile boolean stop, ending, clearOnEnd, inBatch;
    private Thread worker;
    private volatile DownloadJob job;
    private volatile Network unmetered, anyNet;
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback unmeteredCb, defaultCb;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private volatile long lastNotify;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        init(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        // started with startForegroundService, so it must be in the foreground within a few seconds, whatever the action
        boolean fg = goForeground();
        if (ACTION_PAUSE.equals(a)) { pause(this); if (!running) stopSelf(); return START_STICKY; }
        if (ACTION_STOP.equals(a)) { stop(this); if (!running) stopSelf(); return START_NOT_STICKY; }
        boolean wanted;
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(this);
            if (a != null && !q.isEmpty() && !q.wantRunning()) { q.setWantRunning(true); persist(this); }
            wanted = q.wantRunning() && !q.isEmpty();
        }
        if (!wanted) { endForeground(!ending); stopSelf(); return START_NOT_STICKY; }
        if (!fg) {                                       // not allowed to run in the foreground right now: leave the queue for the next time the app is in front
            if (!running) { state = State.PAUSED; message = "Open Jeep Dash to continue the download."; changed(); }
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null && worker.isAlive()) {
            if (!stop) { notifyProgress(true); return START_STICKY; }
            try { worker.join(3000); } catch (InterruptedException e) { /* go on */ }
        }
        stop = false;
        ending = false;
        clearOnEnd = false;
        running = true;
        worker = new Thread(this::loop, "download");
        worker.start();
        return START_STICKY;
    }

    /** Android 15 stops a data-sync service after about 6 hours a day: keep the place, say so in a normal notification, stop. */
    public void onTimeout(int startId, int fgsType) {
        state = State.TIMED_OUT;
        DownloadJob cur = job;
        String note = cur == null || "Manual".equals(cur.title()) || cur.title().startsWith("Manual") ? DownloadPolicy.TIMEOUT_NOTE : DownloadPolicy.timeoutNote(cur.title());
        message = note;
        halt();
        saveJob();
        releaseLocks();
        endForeground(true);
        postAlert(note);
        changed();
        stopSelf();
    }

    public void onTimeout(int startId) { onTimeout(startId, 0); }

    @Override
    public void onDestroy() {
        halt();
        unwatchNetwork();
        releaseLocks();
        if (active()) { state = State.PAUSED; message = "Paused"; }
        running = false;
        if (instance == this) instance = null;
        changed();
        super.onDestroy();
    }

    private void halt() {
        stop = true;
        CharmNet.wake();
        synchronized (lock) { lock.notifyAll(); }
    }

    private void requestEnd(boolean clear) {
        ending = true;
        clearOnEnd = clear;
        halt();
    }

    private void saveJob() {
        DownloadJob j = job;
        if (j != null) try { j.save(); } catch (RuntimeException e) { /* saved at the next step */ }
    }

    // ---------------- the work loop ----------------

    private void loop() {
        try {
            holdWifi();
            watchNetwork();
            while (!stop) {
                DownloadQueue.Entry e;
                synchronized (DownloadService.class) { e = queue(this).current(); }
                if (e == null) break;
                Factory f = FACTORIES.get(e.kind);
                DownloadJob j = null;
                try { if (f != null) j = f.create(getApplicationContext(), e); } catch (RuntimeException x) { Diag.warn("DOWNLOAD", "could not build " + e + ": " + x); }
                if (j == null) { dropEntry(e.id, State.ERROR); continue; }
                job = j;
                currentId = e.id;
                line = e.title + ": starting";
                doneNow = totalNow = 0;
                message = "";
                synchronized (DownloadService.class) { state = State.RUNNING; }
                changed();
                notifyProgress(true);
                try {
                    runJob(j);
                    j.save();
                    dropEntry(e.id, State.DONE);
                } catch (DownloadJob.Stopped s) {
                    j.save();
                    if (!stop) { state = State.ERROR; message = "Stopped: the download ended early. Tap Resume."; }
                    break;
                } catch (DownloadJob.Failed x) {
                    j.save();
                    state = x.lowStorage ? State.LOW_STORAGE : State.ERROR;
                    message = x.getMessage();
                    break;
                } catch (Exception x) {
                    j.save();
                    state = State.ERROR;
                    message = "Stopped: " + x.getMessage();
                    Diag.warn("DOWNLOAD", e + " failed: " + x);
                    break;
                }
            }
        } finally {
            finishRun();
        }
    }

    private void dropEntry(String id, State result) {
        synchronized (DownloadService.class) { queue(this).remove(id); persist(this); }
        ENDED.put(id, result);
    }

    private void runJob(DownloadJob j) throws Exception {
        DownloadJob.Control control = () -> stop;
        while (true) {
            if (stop) throw new DownloadJob.Stopped();
            await(j.wifiOnly(), control::cancelled);
            beginBatch(true);
            DownloadJob.Step st;
            try { st = j.runStep(control); } finally { beginBatch(false); }
            String custom = j.statusLine(st);
            progress(custom != null ? custom : DownloadPolicy.line(j.title(), st.done, st.total, st.detail), st.done, st.total);
            if (st.finished) return;
        }
    }

    /** One run of the worker is over: say where it ended and let the service go. */
    private void finishRun() {
        releaseLocks();
        unwatchNetwork();
        job = null;
        State s = state;
        boolean wasEnding = ending, clear = clearOnEnd;
        if (s == State.TIMED_OUT) {
            // onTimeout already posted the notice and stopped the foreground
        } else if (wasEnding) {
            if (clear) { state = State.IDLE; currentId = null; endForeground(true); }
            else { state = State.PAUSED; message = "Paused"; endForeground(false); notifyProgress(true); }
        } else if (s == State.ERROR || s == State.LOW_STORAGE) {
            synchronized (DownloadService.class) { queue(this).setWantRunning(false); persist(this); }
            endForeground(false);
            notifyProgress(true);
        } else if (!stop && lateJob()) {
            return;                                     // a job was queued just as the last one ended: carry on
        } else if (!stop) {
            state = State.DONE;                         // the queue is empty
            message = "Done";
            synchronized (DownloadService.class) { queue(this).setWantRunning(false); persist(this); }
            endForeground(false);
            notifyProgress(true);
        } else {
            endForeground(false);
        }
        running = false;
        changed();
        stopSelf();
    }

    private boolean lateJob() {
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(this);
            if (q.isEmpty() || !q.wantRunning()) return false;
        }
        worker = new Thread(this::loop, "download");
        worker.start();
        return true;
    }

    // ---------------- locks ----------------

    private void beginBatch(boolean on) {
        inBatch = on;
        syncLocks();
    }

    /** The wake lock is held only while a batch runs and the state is plain RUNNING (not waiting for Wi-Fi, not backing off). */
    private void syncLocks() {
        synchronized (locks) {
            boolean want = inBatch && !stop && state == State.RUNNING;
            try {
                if (want) {
                    if (wake == null) {
                        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jeepdash:download");
                        wake.setReferenceCounted(false);
                    }
                    wake.acquire(DownloadPolicy.WAKE_TIMEOUT_MS);   // re-acquiring pushes the timeout out again
                } else if (wake != null && wake.isHeld()) {
                    wake.release();
                }
            } catch (RuntimeException e) {
                Diag.warn("DOWNLOAD", "wake lock: " + e);
            }
        }
    }

    private void holdWifi() {
        synchronized (locks) {
            try {
                if (wifi == null) {
                    WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (wm == null) return;
                    int mode = Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                    wifi = wm.createWifiLock(mode, "jeepdash:download");
                    wifi.setReferenceCounted(false);
                }
                if (!wifi.isHeld()) wifi.acquire();
            } catch (RuntimeException e) {
                Diag.warn("DOWNLOAD", "wifi lock: " + e);
            }
        }
    }

    private void releaseLocks() {
        synchronized (locks) {
            inBatch = false;
            try { if (wake != null && wake.isHeld()) wake.release(); } catch (RuntimeException e) { /* released */ }
            try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (RuntimeException e) { /* released */ }
        }
    }

    // ---------------- network ----------------

    private void watchNetwork() {
        if (cm != null) return;
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        unmeteredCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { unmetered = n; wakeWaiters(); }
            @Override public void onLost(Network n) { if (n.equals(unmetered)) unmetered = null; wakeWaiters(); }
        };
        defaultCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { anyNet = n; wakeWaiters(); }
            @Override public void onLost(Network n) { if (n.equals(anyNet)) anyNet = null; wakeWaiters(); }
        };
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).build(), unmeteredCb);
            cm.registerDefaultNetworkCallback(defaultCb);
        } catch (RuntimeException e) {
            Diag.warn("DOWNLOAD", "network callback: " + e);
        }
    }

    private void unwatchNetwork() {
        if (cm == null) return;
        try { if (unmeteredCb != null) cm.unregisterNetworkCallback(unmeteredCb); } catch (RuntimeException e) { /* gone */ }
        try { if (defaultCb != null) cm.unregisterNetworkCallback(defaultCb); } catch (RuntimeException e) { /* gone */ }
        unmeteredCb = defaultCb = null;
        cm = null;
        unmetered = anyNet = null;
    }

    private void wakeWaiters() { synchronized (lock) { lock.notifyAll(); } }

    private Network pick(boolean wifiOnly) {
        Network u = unmetered, any = anyNet;
        return DownloadPolicy.mayRun(wifiOnly, u != null, any != null) ? (u != null ? u : any) : null;
    }

    private Network await(boolean wifiOnly, BooleanSupplier cancelled) throws DownloadJob.Stopped {
        Network n;
        while ((n = pick(wifiOnly)) == null) {
            if (stop || cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
            if (state == State.RUNNING || state == State.BACKOFF) { synchronized (DownloadService.class) { if (state == State.RUNNING || state == State.BACKOFF) state = State.WAITING_WIFI; } syncLocks(); notifyProgress(true); changed(); }
            synchronized (lock) { try { lock.wait(5000); } catch (InterruptedException e) { throw new DownloadJob.Stopped(); } }
        }
        if (stop || cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
        if (state == State.WAITING_WIFI) moveState(State.WAITING_WIFI, State.RUNNING);
        return n;
    }

    // ---------------- foreground and notification ----------------

    private void makeChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null || Build.VERSION.SDK_INT < 26) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        NotificationChannel al = new NotificationChannel(CHANNEL_ALERT, "Download paused", NotificationManager.IMPORTANCE_DEFAULT);
        al.setShowBadge(false);
        nm.createNotificationChannel(al);
    }

    /** startForeground right away; false when Android will not allow it from here (the service then stops itself). */
    private boolean goForeground() {
        makeChannels();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIFICATION_ID, notification());
            return true;
        } catch (RuntimeException e) {
            Diag.warn("DOWNLOAD", "could not go foreground: " + e);
            return false;
        }
    }

    private void endForeground(boolean remove) {
        try {
            if (remove) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(STOP_FOREGROUND_DETACH);
        } catch (RuntimeException e) { /* not in the foreground */ }
    }

    private PendingIntent action(int code, String action) {
        Intent i = new Intent(this, DownloadService.class).setAction(action);
        return Build.VERSION.SDK_INT >= 26 ? PendingIntent.getForegroundService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
                : PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The screen a tap on the notification opens: the Map tab for a map job, otherwise the Maintenance manual box (which restarts on resume). */
    private Intent openIntent(boolean resume) {
        String id = currentId;
        if (id != null && id.startsWith("map:")) return new Intent(this, JeepCenterActivity.class).putExtra(HomeNav.EXTRA_TAB, "MAP");
        Intent i = new Intent(this, MaintenanceActivity.class).putExtra("tab", 3);
        return resume ? i.putExtra(EXTRA_RESUME, true) : i;
    }

    private Notification notification() {
        State s = state;
        boolean act = s == State.QUEUED || s == State.RUNNING || s == State.WAITING_WIFI || s == State.BACKOFF;
        String l = line.isEmpty() ? "Starting" : line, title;
        switch (s) {
            case WAITING_WIFI: title = DownloadPolicy.waitingForWifi(l); break;
            case BACKOFF: title = DownloadPolicy.busy(l); break;
            case PAUSED: title = DownloadPolicy.paused(l); break;
            case LOW_STORAGE: case ERROR: case TIMED_OUT: title = message; break;
            case DONE: title = l.isEmpty() ? "Downloads finished" : l; break;
            default: title = l;
        }
        int waiting;
        synchronized (DownloadService.class) { waiting = queue(this).waiting().size(); }
        PendingIntent open = PendingIntent.getActivity(this, 0, openIntent(false), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(act);
        String note = DownloadPolicy.waitingNote(waiting);
        if (!note.isEmpty()) b.setContentText(note);
        if (act) {
            int tot = Math.max(1, totalNow);
            b.setProgress(tot, Math.min(doneNow, tot), false);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Pause", action(2, ACTION_PAUSE)).build());
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", action(3, ACTION_STOP)).build());
        } else if (s == State.PAUSED || s == State.ERROR || s == State.LOW_STORAGE) {
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Resume", action(4, ACTION_START)).build());
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", action(3, ACTION_STOP)).build());
        } else {
            b.setAutoCancel(true);
        }
        return b.build();
    }

    private void notifyProgress(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 4000) return;
        lastNotify = now;
        NotificationManager nm = getSystemService(NotificationManager.class);
        try { if (nm != null) nm.notify(NOTIFICATION_ID, notification()); } catch (RuntimeException e) { /* skipped */ }
    }

    /** A normal (not ongoing) notification that opens the Maintenance screen, which restarts the downloads. */
    private void postAlert(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        PendingIntent open = PendingIntent.getActivity(this, 1, openIntent(true), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        try { nm.notify(ALERT_ID, n); } catch (RuntimeException e) { /* skipped */ }
    }
}
