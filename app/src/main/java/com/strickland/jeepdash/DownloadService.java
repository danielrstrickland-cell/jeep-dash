package com.strickland.jeepdash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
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
import android.os.SystemClock;
import android.provider.Settings;

import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.DownloadPolicy;
import com.strickland.jeepdash.core.DownloadQueue;
import com.strickland.jeepdash.core.MapDl;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * The shared download service: one foreground (dataSync) service that runs queued {@link DownloadJob}s in parallel lanes
 * ({@link DownloadQueue#laneOf}: the charm.li manual, the map areas, the routing data, the Butler voice), one job at a time per lane
 * in the order queued, whatever the screens do. A long manual download therefore never holds up a map, and a job waiting for Wi-Fi or
 * for a busy server holds up only its own lane. Each lane keeps the politeness limits of the host it talks to inside its jobs
 * (CharmNet for charm.li, MapKit for OpenFreeMap, USGS and the county). The scheduling rules live in core/DownloadQueue (tested).
 *
 * No activity starts, binds to or stops it except through the static calls below. To add work: register a job factory once
 * ({@link #register}, from DashApp.onCreate) and call {@link #enqueue}; see docs/CODEMAP.md. The owner's controls (also on the
 * Downloads screen): pause, resume, cancel, retry and move to top per job, and pause all. Each one is logged with the tag DLQ.
 *
 * Pause and Stop: both end every running step at its next check, then call {@link DownloadJob#onHalt} on the job (the map job sets its
 * MapLibre regions inactive there; before, only a Stopped thrown inside a step did that, so pausing between steps left the regions
 * downloading). Pause leaves a "Paused" notification with Resume; Stop removes the notification and stops the service. Neither drops
 * a job or its place: the queue keeps every job (paused) and the service is not started again until the owner resumes.
 *
 * Staying alive with the screen off: a partial wake lock held while a step runs (a timeout as a safety net, dropped while waiting for
 * Wi-Fi or backing off), a Wi-Fi lock while any lane runs, START_STICKY plus a persisted queue with a "wantRunning" flag (restarted
 * from a null intent, and by {@link #resumeIfWanted} when the app is next in front, because Android 12+ will not start a data-sync
 * service from the background), and the owner's battery-optimization exemption (offered once in the charm box). A Wi-Fi-only job waits
 * for an unmetered network with a NetworkCallback. Android 15's six-hour daily limit ends in onTimeout: places are saved, everything is
 * paused and a normal notification asks to tap to continue.
 */
public final class DownloadService extends Service {
    static final String ACTION_START = "com.strickland.jeepdash.download.START", ACTION_PAUSE = "com.strickland.jeepdash.download.PAUSE",
            ACTION_STOP = "com.strickland.jeepdash.download.STOP", ACTION_RESUME = "com.strickland.jeepdash.download.RESUME";
    /** Extra on the Downloads screen's intent: restart the downloads (the "tap to continue" notification). */
    static final String EXTRA_RESUME = "resume_downloads";
    private static final String CHANNEL = "offline_manual", CHANNEL_ALERT = "offline_manual_alert";
    private static final int NOTIFICATION_ID = 41, ALERT_ID = 42;
    /** One request code per PendingIntent (never shared, so Android never hands back a stale one); all are FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT. */
    private static final int RC_OPEN = 10, RC_PAUSE = 11, RC_RESUME = 12, RC_STOP = 13, RC_ALERT = 14;
    private static final String BATTERY_TIP_KEY = "dl_battery_tip_done";
    static final String LOG = DownloadPolicy.LOG_TAG;

    enum State { IDLE, QUEUED, RUNNING, WAITING_WIFI, BACKOFF, PAUSED, LOW_STORAGE, TIMED_OUT, DONE, ERROR }

    /** Builds the job for a queued entry (after a restart too); null when the entry is no longer valid. */
    interface Factory { DownloadJob create(Context c, DownloadQueue.Entry e); }

    /** What is known of a job that is running or ran last (the screens read it; the service writes it). */
    static final class Job {
        final String id, title, lane;
        final boolean wifiOnly;
        volatile State state = State.RUNNING;
        volatile String line = "";
        volatile long done, total, bytes = -1, bytesTotal = -1, eta = -1;
        volatile double bps;
        volatile boolean cancel, running, inBatch, lowStorage;
        volatile DownloadJob job;
        final MapDl.Speed speed = new MapDl.Speed(), unitSpeed = new MapDl.Speed();

        Job(DownloadQueue.Entry e) { id = e.id; title = e.title; lane = e.lane; wifiOnly = e.wifiOnly; }
    }

    /** One line of the Downloads screen. */
    static final class Row {
        String id, title, lane, laneLabel, reason = "", line = "";
        State state = State.QUEUED;
        double fraction = -1, bps;
        long bytes = -1, bytesTotal = -1, eta = -1;
        boolean pausedOwn, failed, big;
    }

    // ---------------- what the screens read ----------------

    private static final Map<String, Factory> FACTORIES = new ConcurrentHashMap<>();
    private static final Map<String, Job> JOBS = new ConcurrentHashMap<>();
    private static final Map<String, State> ENDED = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final InheritableThreadLocal<Job> CUR = new InheritableThreadLocal<>();     // the job a thread works for (worker threads a job starts inherit it)
    private static final Map<String, Thread> LANES = new HashMap<>();       // lane -> its thread; guarded by DownloadService.class
    private static final Set<String> RUNNING = new LinkedHashSet<>();       // ids of jobs being run now; guarded by DownloadService.class
    private static volatile DownloadService instance;
    private static DownloadQueue queue;            // guarded by DownloadService.class
    private static Context app;
    private static volatile boolean posted, timedOut, stopRequested;
    private static volatile String timeoutText = "", blockedNote = "", lastFinished = "";
    private static volatile long lastPublish, lastPersist;

    /** True when a job is running or waiting for its network or a server (not paused, not finished). */
    static boolean active() {
        synchronized (DownloadService.class) {
            if (queue == null || !queue.wantRunning()) return false;
            return !RUNNING.isEmpty() || !queue.lanesWithWork(RUNNING).isEmpty();
        }
    }

    /** True when a job whose id starts with prefix is running or eligible to run (the Map tab watches the map jobs only, a manual download beside them does not count). */
    static boolean activeMaps() { return activePrefix("map:"); }

    static boolean activePrefix(String prefix) {
        synchronized (DownloadService.class) {
            if (queue == null || !queue.wantRunning()) return false;
            for (DownloadQueue.Entry e : queue.all()) if (e.id.startsWith(prefix) && e.failure == null && !e.paused) return true;
            return false;
        }
    }

    private static boolean isRunning() { synchronized (DownloadService.class) { return !LANES.isEmpty(); } }

    // ---------------- the API other features use ----------------

    /** Teaches the service to rebuild jobs of this kind from the saved queue. Call once from Application.onCreate. */
    static void register(String kind, Factory f) { FACTORIES.put(kind, f); }

    /** Loads the saved queue (a small file); call from Application.onCreate. */
    static void init(Context c) {
        synchronized (DownloadService.class) { queue(c.getApplicationContext()); }
    }

    /**
     * Adds a job at the back of its lane (a job queued already is retried: a failure and a pause are cleared), says the owner wants
     * downloads running and starts the service. Call from a foreground screen. wifiOnly: wait for an unmetered network (the default).
     */
    static void enqueue(Context c, String kind, String id, String title, boolean wifiOnly) {
        Context a = c.getApplicationContext();
        boolean fresh;
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            fresh = q.add(new DownloadQueue.Entry(kind, id, title, wifiOnly));
            if (!fresh) q.retry(id);
            q.setWantRunning(true);
            timedOut = false;
            blockedNote = "";
            persist(a);
            ENDED.remove(id);
            q.forgetRecent(id);
        }
        Diag.info(LOG, DownloadPolicy.logLine(fresh ? "add" : "retry", id, title));
        changed();
        start(a);
    }

    /** Resume all: restarts a paused or stopped-by-Android queue (the Resume button, the "tap to continue" notification). */
    static void resume(Context c) {
        Context a = c.getApplicationContext();
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            if (q.isEmpty()) return;
            q.setWantRunning(true);
            timedOut = false;
            blockedNote = "";
            persist(a);
        }
        Diag.info(LOG, DownloadPolicy.logLine("resume", null, "all"));
        changed();
        start(a);
    }

    /** Called when a screen is in front: restarts the service if the owner wanted it running and it is not (process death, Android's limit). */
    static void resumeIfWanted(Context c) {
        Context a = c.getApplicationContext();
        boolean go;
        synchronized (DownloadService.class) { go = queue(a).shouldRestart(isRunning()); }
        if (go && DashApp.inFront()) {
            changed();
            start(a);
        }
    }

    /** Pause all: keeps the queue and every job's place, stops the work, leaves a "Paused" notification with Resume. Works from any screen. */
    static void pause(Context c) { pauseAll(c, false, "pause"); }

    /** Stop: the same, and the notification goes too (every job stays in the list, paused, with its place). */
    static void stop(Context c) { pauseAll(c, true, "stop"); }

    private static void pauseAll(Context c, boolean removeNotification, String what) {
        Context a = c.getApplicationContext();
        boolean busy;
        synchronized (DownloadService.class) {
            queue(a).pauseAll(true);
            if (removeNotification) stopRequested = true;
            for (String id : RUNNING) { Job j = JOBS.get(id); if (j != null) j.cancel = true; }
            busy = !RUNNING.isEmpty() || !LANES.isEmpty();
            persist(a);
        }
        Diag.info(LOG, DownloadPolicy.logLine(what, null, busy ? "all jobs" : "nothing was running"));
        DownloadService s = instance;
        if (s != null) s.wakeAll();
        if (!busy) {
            NotificationManager nm = a.getSystemService(NotificationManager.class);
            try { if (nm != null && removeNotification) nm.cancel(NOTIFICATION_ID); } catch (RuntimeException e) { /* gone */ }
        }
        changed();
    }

    /** The Pause all / Resume all toggle on the Downloads screen. */
    static void setPausedAll(Context c, boolean paused) { if (paused) pauseAll(c, false, "pause all"); else resume(c); }

    static boolean pausedAll() { synchronized (DownloadService.class) { return queue != null && !queue.wantRunning(); } }

    /** Pauses one job (its place stays on disk; the lane moves on to the next job). */
    static void pauseJob(Context c, String id) {
        Context a = c.getApplicationContext();
        boolean ok;
        synchronized (DownloadService.class) {
            ok = queue(a).setPaused(id, true);
            Job j = JOBS.get(id);
            if (ok && j != null && RUNNING.contains(id)) j.cancel = true;
            persist(a);
        }
        if (ok) Diag.info(LOG, DownloadPolicy.logLine("pause", id, "job"));
        DownloadService s = instance;
        if (s != null) s.wakeAll();
        changed();
    }

    /**
     * Resume (a paused job) or Retry (a failed one): clears the pause and the failure and starts the service. When "pause all" is on, this
     * job alone runs: every other job is paused on its own first, so nothing else starts by surprise.
     */
    static void resumeJob(Context c, String id, boolean retry) {
        Context a = c.getApplicationContext();
        boolean ok;
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            ok = q.has(id);
            if (ok) {
                if (!q.wantRunning()) {
                    for (DownloadQueue.Entry e : q.all()) if (!e.id.equals(id) && !e.paused) q.setPaused(e.id, true);
                    q.pauseAll(false);
                }
                q.setPaused(id, false);
                timedOut = false;
                blockedNote = "";
                persist(a);
            }
        }
        if (!ok) return;
        Diag.info(LOG, DownloadPolicy.logLine(retry ? "retry" : "resume", id, "job"));
        changed();
        start(a);
    }

    /** Cancel: takes the job out of the list (it stops at its next check). What it already stored stays, so queueing it again carries on. */
    static void cancelJob(Context c, String id) {
        Context a = c.getApplicationContext();
        DownloadQueue.Entry e;
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            e = q.get(id);
            if (e == null) return;
            q.remove(id);
            q.recordEnded(id, e.title, System.currentTimeMillis(), "Cancelled", "");
            Job j = JOBS.get(id);
            if (j != null && RUNNING.contains(id)) j.cancel = true;
            ENDED.remove(id);
            persist(a);
        }
        Diag.info(LOG, DownloadPolicy.logLine("cancel", id, e.title));
        DownloadService s = instance;
        if (s != null) s.wakeAll();
        changed();
    }

    /** Cancels every job whose id starts with this (Delete offline copy: "charm."). */
    static void cancelPrefix(Context c, String prefix) {
        Context a = c.getApplicationContext();
        List<String> ids = new ArrayList<>();
        synchronized (DownloadService.class) { for (DownloadQueue.Entry e : queue(a).all()) if (e.id.startsWith(prefix)) ids.add(e.id); }
        for (String id : ids) cancelJob(a, id);
        for (String id : new ArrayList<>(ENDED.keySet())) if (id.startsWith(prefix)) ENDED.remove(id);
    }

    /**
     * Move to top: the job goes ahead of the other jobs of its lane. When another job of the lane is running it is stopped at its next
     * check (it keeps its place and stays queued, next in line) so the moved job starts now.
     */
    static void moveToTop(Context c, String id) {
        Context a = c.getApplicationContext();
        boolean moved;
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(a);
            moved = q.moveToTop(id);
            DownloadQueue.Entry e = q.get(id);
            if (moved && e != null && !RUNNING.contains(id)) {
                for (String rid : RUNNING) {
                    Job j = JOBS.get(rid);
                    if (j != null && j.lane.equals(e.lane) && !rid.equals(id)) j.cancel = true;
                }
            }
            if (moved) persist(a);
        }
        Diag.info(LOG, DownloadPolicy.logLine("move to top", id, moved ? "" : "already first in its lane"));
        DownloadService s = instance;
        if (s != null) s.wakeAll();
        changed();
    }

    static boolean isQueued(String id) { synchronized (DownloadService.class) { return queue != null && queue.has(id); } }

    static boolean wantRunning() { synchronized (DownloadService.class) { return queue != null && queue.wantRunning(); } }

    /** How the job with this id ended (DONE and so on) after it left the queue, or IDLE. */
    static State endedState(String id) { State s = ENDED.get(id); return s == null ? State.IDLE : s; }

    /** The state of one job now: running states while a lane works on it, else what the queue says. */
    static State stateOf(String id) {
        synchronized (DownloadService.class) {
            DownloadQueue.Entry e = queue == null ? null : queue.get(id);
            if (e == null) return endedState(id);
            Job j = JOBS.get(id);
            if (j != null && j.running && RUNNING.contains(id)) return j.state;
            if (e.failure != null) return j != null && j.lowStorage ? State.LOW_STORAGE : State.ERROR;
            if (!queue.wantRunning()) return timedOut ? State.TIMED_OUT : State.PAUSED;
            return e.paused ? State.PAUSED : State.QUEUED;
        }
    }

    /** The job's own last status line ("Manual: 2,345 of 9,870 · engine and fuel ready"), "" before it has run. */
    static String lineOf(String id) { Job j = JOBS.get(id); return j == null ? "" : j.line; }

    /** Why a job stopped (failure text, or the Android time-limit note), "" otherwise. */
    static String messageOf(String id) {
        synchronized (DownloadService.class) {
            DownloadQueue.Entry e = queue == null ? null : queue.get(id);
            if (e != null && e.failure != null) return e.failure;
            return timedOut && queue != null && !queue.wantRunning() ? timeoutText : "";
        }
    }

    /** The job (id starting with prefix) a screen should show: a running one first, else the first queued. */
    static String firstId(String prefix) {
        synchronized (DownloadService.class) {
            for (String id : RUNNING) if (id.startsWith(prefix)) return id;
            if (queue != null) for (DownloadQueue.Entry e : queue.all()) if (e.id.startsWith(prefix)) return e.id;
        }
        return null;
    }

    /** Something to tell the owner on the Downloads screen ("Open Jeep Dash to continue", the Android time-limit note), or "". */
    static String note() {
        if (timedOut && pausedAll()) return timeoutText;
        return blockedNote;
    }

    /** Every job in queue order with what the Downloads screen shows. */
    static List<Row> rows() {
        List<Row> out = new ArrayList<>();
        synchronized (DownloadService.class) {
            if (queue == null) return out;
            boolean all = queue.wantRunning();
            for (DownloadQueue.Entry e : queue.all()) {
                Row r = new Row();
                r.id = e.id; r.title = e.title; r.lane = e.lane; r.laneLabel = DownloadQueue.laneLabel(e.lane);
                r.pausedOwn = e.paused;
                r.failed = e.failure != null;
                Job j = JOBS.get(e.id);
                boolean live = j != null && j.running && RUNNING.contains(e.id);
                r.state = stateOf(e.id);
                if (live) {
                    r.line = j.line; r.bytes = j.bytes; r.bytesTotal = j.bytesTotal; r.bps = j.bps; r.eta = j.eta;
                    r.fraction = DownloadPolicy.fraction(j.bytes, j.bytesTotal, j.done, j.total);
                } else {
                    r.line = j != null && !j.line.isEmpty() ? j.line : "";
                    r.bytes = e.bytes; r.bytesTotal = e.bytesTotal;
                    r.fraction = DownloadPolicy.fraction(e.bytes, e.bytesTotal, e.done, e.total);
                }
                String busyWith = null;
                for (String rid : RUNNING) { Job o = JOBS.get(rid); if (o != null && o.lane.equals(e.lane) && !rid.equals(e.id)) busyWith = o.title; }
                r.reason = DownloadPolicy.waitReason(!all, e.paused, e.failure, live && j.state == State.WAITING_WIFI, live && j.state == State.BACKOFF, live ? null : busyWith);
                r.big = DownloadPolicy.needsCancelConfirm(Math.max(0, r.bytes), r.bytesTotal);
                out.add(r);
            }
        }
        return out;
    }

    /** Finished and cancelled jobs, newest first. */
    static List<DownloadQueue.Recent> recent() { synchronized (DownloadService.class) { return queue == null ? new ArrayList<>() : queue.recent(); } }

    /** Clears the "done recently" list. */
    static void clearRecent(Context c) {
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(c.getApplicationContext());
            for (DownloadQueue.Recent r : q.recent()) q.forgetRecent(r.id);
            persist(c.getApplicationContext());
        }
        Diag.info(LOG, DownloadPolicy.logLine("clear list", null, ""));
        changed();
    }

    /** Listeners run on the main thread, shortly after anything changes (at most about twice a second). */
    static void addListener(Runnable r) { if (!LISTENERS.contains(r)) LISTENERS.add(r); }

    static void removeListener(Runnable r) { LISTENERS.remove(r); }

    /** Jobs call this as they go (from their lane thread or a worker thread it started): sets the status line and counts and tells the listeners. */
    static void progress(String text, int done, int total) {
        Job j = CUR.get();
        if (j == null) return;
        publish(j, text, done, total);
        DownloadService s = instance;
        if (s != null && j.inBatch) s.syncLocks();      // pushes the wake lock's safety timeout out again
        if (s != null) s.notifyProgress(false);
        changed();
    }

    private static void publish(Job j, String text, long done, long total) {
        j.line = text;
        j.done = done;
        j.total = total;
        long b = -1, bt = -1;
        DownloadJob dj = j.job;
        if (dj != null) {
            try { b = dj.bytesDone(); bt = dj.bytesTotal(); } catch (RuntimeException e) { /* not counted */ }
        }
        j.bytes = b;
        j.bytesTotal = bt;
        long now = SystemClock.elapsedRealtime();
        if (b >= 0) { j.speed.add(now, b); j.bps = j.speed.bps(); } else j.bps = 0;
        j.unitSpeed.add(now, done);
        double ups = j.unitSpeed.bps();
        if (bt > 0 && b >= 0) j.eta = MapDl.etaSeconds(bt - b, j.bps);
        else j.eta = total > done && ups > 0.02 ? Math.round((total - done) / ups) : -1;
        synchronized (DownloadService.class) {
            if (queue != null) {
                queue.setProgress(j.id, done, total, b, bt);
                if (now - lastPersist > 5000 && app != null) { lastPersist = now; persist(app); }
            }
        }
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

    /** Moves the shown state of the calling job only when it is the expected one (workers racing to say "backing off" or "running again"). */
    static boolean moveState(State from, State to) {
        Job j = CUR.get();
        if (j == null) return false;
        return moveState(j, from, to);
    }

    private static boolean moveState(Job j, State from, State to) {
        synchronized (DownloadService.class) {
            if (j.state != from) return false;
            j.state = to;
        }
        DownloadService s = instance;
        if (s != null) { s.syncLocks(); s.notifyProgress(true); }
        changed();
        return true;
    }

    // ---------------- what a running job asks of the service ----------------

    /**
     * An allowed network for this job, waiting for one if there is none (the job shows "Waiting for Wi-Fi", the wake lock is dropped
     * meanwhile, other lanes carry on). Throws Stopped when the job is paused or cancelled, or the service stops.
     */
    static Network awaitNetwork(boolean wifiOnly, BooleanSupplier cancelled) throws DownloadJob.Stopped {
        DownloadService s = instance;
        if (s == null) throw new DownloadJob.Stopped();
        return s.await(CUR.get(), wifiOnly, cancelled);
    }

    /** True when a network this job may use is there now. */
    static boolean networkOk(boolean wifiOnly) {
        DownloadService s = instance;
        return s != null && s.pick(wifiOnly) != null;
    }

    /** Sleeps up to ms, in short slices, ending early when the job is paused or cancelled or the service stops. */
    static void sleep(long ms, BooleanSupplier cancelled) throws DownloadJob.Stopped {
        DownloadService s = instance;
        Job j = CUR.get();
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (s == null || (j != null && j.cancel) || cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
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
            if (app == null) app = c.getApplicationContext();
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
            blockedNote = "Open Jeep Dash to continue the download.";
            Diag.warn("DOWNLOAD", "could not start the service now: " + e);
            changed();
        }
    }

    // ---------------- the service ----------------

    private final Object lock = new Object();           // wakes waits (network, sleep)
    private final Object locks = new Object();          // guards the two locks below
    private volatile int lastStartId;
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
        lastStartId = startId;
        String a = intent == null ? null : intent.getAction();
        // started with startForegroundService, so it must be in the foreground within a few seconds, whatever the action
        boolean fg = goForeground();
        if (ACTION_PAUSE.equals(a)) pauseAll(this, false, "pause (service)");
        else if (ACTION_STOP.equals(a)) pauseAll(this, true, "stop (service)");
        boolean work;
        synchronized (DownloadService.class) { work = !queue(this).lanesWithWork(RUNNING).isEmpty() || !LANES.isEmpty(); }
        if (!work || !fg) {
            if (work) { blockedNote = "Open Jeep Dash to continue the download."; changed(); }
            if (!isRunning()) finishRun();
            return START_NOT_STICKY;
        }
        ensureLanes();
        return START_STICKY;
    }

    /** Android 15 stops a data-sync service after about 6 hours a day: keep every place, pause everything, say so in a normal notification, stop. */
    public void onTimeout(int startId, int fgsType) {
        String note;
        synchronized (DownloadService.class) {
            Job first = null;
            for (String id : RUNNING) { first = JOBS.get(id); if (first != null) break; }
            note = first == null || first.title.startsWith("Manual") ? DownloadPolicy.TIMEOUT_NOTE : DownloadPolicy.timeoutNote(first.title);
            timedOut = true;
            timeoutText = note;
            queue(this).pauseAll(true);
            persist(this);
            for (String id : RUNNING) { Job j = JOBS.get(id); if (j != null) j.cancel = true; }
        }
        Diag.info(LOG, DownloadPolicy.logLine("android limit", null, note));
        wakeAll();
        releaseLocks();
        endForeground(true);
        postAlert(note);
        changed();
        stopSelf();
    }

    public void onTimeout(int startId) { onTimeout(startId, 0); }

    @Override
    public void onDestroy() {
        synchronized (DownloadService.class) {
            for (String id : RUNNING) { Job j = JOBS.get(id); if (j != null) j.cancel = true; }     // the lane threads end each job cleanly (onHalt), the queue keeps them
        }
        wakeAll();
        unwatchNetwork();
        releaseLocks();
        if (instance == this) instance = null;
        changed();
        super.onDestroy();
    }

    private void wakeAll() {
        CharmNet.wake();
        synchronized (lock) { lock.notifyAll(); }
    }

    // ---------------- the lanes ----------------

    /** Starts a thread for every lane that has work and none running. */
    private void ensureLanes() {
        List<Thread> fresh = new ArrayList<>();
        synchronized (DownloadService.class) {
            stopRequested = false;
            blockedNote = "";
            for (final String lane : queue(this).lanesWithWork(RUNNING)) {
                if (LANES.containsKey(lane)) continue;
                Thread t = new Thread(() -> laneLoop(lane), "download-" + lane);
                LANES.put(lane, t);
                fresh.add(t);
            }
        }
        holdWifi();
        watchNetwork();
        for (Thread t : fresh) t.start();
        changed();
        notifyProgress(true);
    }

    private void laneLoop(String lane) {
        try {
            while (true) {
                DownloadQueue.Entry e;
                synchronized (DownloadService.class) {
                    e = queue(this).next(lane, RUNNING, en -> pick(en.wifiOnly) != null);
                    if (e == null) { LANES.remove(lane); break; }
                    RUNNING.add(e.id);
                }
                runOne(e);
            }
        } catch (Throwable t) {
            Diag.warn("DOWNLOAD", "lane " + lane + " ended: " + t);
            synchronized (DownloadService.class) { LANES.remove(lane); }
        } finally {
            laneEnded();
        }
    }

    /** A lane thread is over: the last one out (when nothing new arrived meanwhile) says where the service ended and lets it go. */
    private void laneEnded() {
        boolean more = false, last;
        synchronized (DownloadService.class) {
            last = LANES.isEmpty();
            if (last && instance == this && !queue(this).lanesWithWork(RUNNING).isEmpty()) { more = true; last = false; }   // work arrived just as the last lane ended
        }
        if (more) { ensureLanes(); return; }
        if (last) finishRun();
    }

    private void finishRun() {
        releaseLocks();
        unwatchNetwork();
        boolean remove = stopRequested;
        endForeground(remove);
        if (remove) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            try { if (nm != null) nm.cancel(NOTIFICATION_ID); } catch (RuntimeException e) { /* gone */ }
        } else {
            notifyProgress(true);
        }
        changed();
        stopSelf(lastStartId);                  // only when no newer start arrived meanwhile
    }

    private void runOne(DownloadQueue.Entry e) {
        final Job j = new Job(e);
        j.done = e.done; j.total = e.total; j.bytes = e.bytes; j.bytesTotal = e.bytesTotal;
        j.line = e.title + ": starting";
        j.running = true;
        JOBS.put(e.id, j);
        CUR.set(j);
        DownloadJob dj = null;
        try {
            Factory f = FACTORIES.get(e.kind);
            try { if (f != null) dj = f.create(getApplicationContext(), e); } catch (RuntimeException x) { Diag.warn("DOWNLOAD", "could not build " + e + ": " + x); }
            if (dj == null) { fail(e.id, "This download is no longer available.", false); return; }
            j.job = dj;
            Diag.info(LOG, DownloadPolicy.logLine("start", e.id, DownloadQueue.laneLabel(e.lane)));
            changed();
            notifyProgress(true);
            try {
                runJob(j, dj);
                safeSave(dj);
                finished(e, j);
            } catch (DownloadJob.Stopped s) {
                safeSave(dj);
                safeHalt(dj);
                if (!j.cancel) fail(e.id, "The download ended early. Tap Retry.", false);
            } catch (DownloadJob.Failed x) {
                safeSave(dj);
                safeHalt(dj);
                fail(e.id, x.getMessage(), x.lowStorage);
            } catch (Exception x) {
                safeSave(dj);
                safeHalt(dj);
                Diag.warn("DOWNLOAD", e + " failed: " + x);
                fail(e.id, "Stopped: " + x.getMessage(), false);
            }
        } finally {
            j.running = false;
            j.inBatch = false;
            CUR.remove();
            synchronized (DownloadService.class) { RUNNING.remove(e.id); persist(this); }
            syncLocks();
            changed();
            notifyProgress(true);
        }
    }

    private static void safeSave(DownloadJob j) { try { j.save(); } catch (RuntimeException x) { /* saved at the next step */ } }

    private static void safeHalt(DownloadJob j) {
        try { j.onHalt(); } catch (RuntimeException x) { Diag.warn("DOWNLOAD", "halt: " + x); }
    }

    /** A job failed: it stays in the list with its reason until the owner taps Retry or Cancel. */
    private void fail(String id, String reason, boolean lowStorage) {
        synchronized (DownloadService.class) {
            Job j = JOBS.get(id);
            if (j != null) j.lowStorage = lowStorage;
            queue(this).setFailure(id, reason == null || reason.isEmpty() ? "stopped" : reason);
            persist(this);
        }
        Diag.warn(LOG, DownloadPolicy.logLine("failed", id, reason));
    }

    private void finished(DownloadQueue.Entry e, Job j) {
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(this);
            q.remove(e.id);
            q.recordEnded(e.id, e.title, System.currentTimeMillis(), "Done", j.line);
            ENDED.put(e.id, State.DONE);
            lastFinished = j.line;
            persist(this);
        }
        j.state = State.DONE;
        Diag.info(LOG, DownloadPolicy.logLine("done", e.id, j.line));
    }

    private void runJob(Job j, DownloadJob dj) throws Exception {
        DownloadJob.Control control = () -> j.cancel;
        while (true) {
            if (j.cancel) throw new DownloadJob.Stopped();
            await(j, dj.wifiOnly(), control::cancelled);
            j.inBatch = true;
            syncLocks();
            DownloadJob.Step st;
            try { st = dj.runStep(control); } finally { j.inBatch = false; syncLocks(); }
            String custom = dj.statusLine(st);
            publish(j, custom != null ? custom : DownloadPolicy.line(dj.title(), st.done, st.total, st.detail), st.done, st.total);
            changed();
            notifyProgress(false);
            if (st.finished) return;
        }
    }

    // ---------------- locks ----------------

    /** The wake lock is held only while a step runs and the job's state is plain RUNNING (not waiting for Wi-Fi, not backing off). */
    private void syncLocks() {
        synchronized (locks) {
            boolean want = false;
            for (Job j : JOBS.values()) if (j.running && j.inBatch && j.state == State.RUNNING && !j.cancel) { want = true; break; }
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

    private Network await(Job j, boolean wifiOnly, BooleanSupplier cancelled) throws DownloadJob.Stopped {
        Network n;
        while ((n = pick(wifiOnly)) == null) {
            if ((j != null && j.cancel) || cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
            if (j != null && (j.state == State.RUNNING || j.state == State.BACKOFF)) {
                synchronized (DownloadService.class) { if (j.state == State.RUNNING || j.state == State.BACKOFF) j.state = State.WAITING_WIFI; }
                syncLocks();
                notifyProgress(true);
                changed();
            }
            synchronized (lock) { try { lock.wait(5000); } catch (InterruptedException e) { throw new DownloadJob.Stopped(); } }
        }
        if ((j != null && j.cancel) || cancelled.getAsBoolean()) throw new DownloadJob.Stopped();
        if (j != null && j.state == State.WAITING_WIFI) moveState(j, State.WAITING_WIFI, State.RUNNING);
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

    /** startForeground right away (type dataSync, permission FOREGROUND_SERVICE_DATA_SYNC in the manifest); false when Android will not allow it from here. */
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

    /** The notification's Pause, Resume and Stop buttons go to a receiver, not the service: they work whether or not the service is alive, and never start it just to stop it. */
    private PendingIntent action(int requestCode, String action) {
        Intent i = new Intent(this, DownloadActionReceiver.class).setAction(action).setComponent(new ComponentName(this, DownloadActionReceiver.class));
        return PendingIntent.getBroadcast(this, requestCode, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The screen a tap on the notification opens: the Downloads screen (every job, whatever started it). */
    private PendingIntent open(int requestCode, boolean resume) {
        Intent i = new Intent(this, DownloadsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (resume) i.putExtra(EXTRA_RESUME, true);
        return PendingIntent.getActivity(this, requestCode, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private String lineFor(Job j) {
        String l = j.line.isEmpty() ? j.title + ": starting" : j.line;
        switch (j.state) {
            case WAITING_WIFI: return DownloadPolicy.waitingForWifi(l);
            case BACKOFF: return DownloadPolicy.busy(l);
            default: return l;
        }
    }

    private Notification notification() {
        List<Job> run = new ArrayList<>();
        boolean want;
        int waiting = 0, paused = 0;
        String failure = null;
        synchronized (DownloadService.class) {
            DownloadQueue q = queue(this);
            want = q.wantRunning();
            for (String id : RUNNING) { Job j = JOBS.get(id); if (j != null) run.add(j); }
            for (DownloadQueue.Entry e : q.all()) {
                if (RUNNING.contains(e.id)) continue;
                if (e.failure != null) { if (failure == null) failure = e.failure; }
                else if (e.paused || !want) paused++;
                else waiting++;
            }
        }
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(open(RC_OPEN, false))
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (!want) {
            b.setContentTitle(timedOut && !timeoutText.isEmpty() ? timeoutText : DownloadPolicy.PAUSED_ALL).setOngoing(false);
            String sub = run.isEmpty() ? "" : "Stopping at the next safe point";
            if (!sub.isEmpty()) b.setContentText(sub);
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Resume", action(RC_RESUME, ACTION_RESUME)).build());
            b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", action(RC_STOP, ACTION_STOP)).build());
            return b.build();
        }
        if (run.isEmpty()) {
            b.setContentTitle(failure != null ? "Stopped: " + failure : lastFinished.isEmpty() ? "Downloads finished" : lastFinished).setOngoing(false).setAutoCancel(true);
            if (paused > 0) b.setContentText(paused + " paused");
            return b.build();
        }
        StringBuilder all = new StringBuilder();
        for (Job j : run) { if (all.length() > 0) all.append('\n'); all.append(lineFor(j)); }
        Job first = run.get(0);
        b.setContentTitle(lineFor(first)).setOngoing(true);
        StringBuilder sub = new StringBuilder();
        for (int i = 1; i < run.size(); i++) { if (sub.length() > 0) sub.append("  ·  "); sub.append(lineFor(run.get(i))); }
        String note = DownloadPolicy.waitingNote(waiting);
        if (!note.isEmpty()) { if (sub.length() > 0) sub.append("  ·  "); sub.append(note); }
        if (sub.length() > 0) b.setContentText(sub.toString()).setStyle(new Notification.BigTextStyle().bigText(all + (note.isEmpty() ? "" : "\n" + note)));
        double f = DownloadPolicy.fraction(first.bytes, first.bytesTotal, first.done, first.total);
        if (f >= 0) b.setProgress(1000, (int) Math.round(f * 1000), false); else b.setProgress(0, 0, true);
        b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Pause", action(RC_PAUSE, ACTION_PAUSE)).build());
        b.addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop", action(RC_STOP, ACTION_STOP)).build());
        return b.build();
    }

    private void notifyProgress(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 4000) return;
        lastNotify = now;
        NotificationManager nm = getSystemService(NotificationManager.class);
        try { if (nm != null) nm.notify(NOTIFICATION_ID, notification()); } catch (RuntimeException e) { /* skipped */ }
    }

    /** A normal (not ongoing) notification that opens the Downloads screen, which restarts the downloads. */
    private void postAlert(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        Notification n = new Notification.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(text)
                .setContentIntent(open(RC_ALERT, true))
                .setAutoCancel(true)
                .build();
        try { nm.notify(ALERT_ID, n); } catch (RuntimeException e) { /* skipped */ }
    }
}
