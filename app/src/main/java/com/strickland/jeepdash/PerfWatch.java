package com.strickland.jeepdash;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.view.FrameMetrics;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Where the app is slow and where it is fast on this tablet, kept cheap enough to leave on. Four things are measured:
 * how long each screen takes to show its first frame, Android's own frame timing for every screen (late frames, main
 * thread time), moments the main thread stood still for 300 ms or more (with the code it was in), and the time of the
 * functions wrapped in {@link #begin()}/{@link #end}. A sample every 10 s adds the tablet's CPU, memory and heat. When the
 * app leaves the screen the summary goes to the diagnostics log (tag PERF) and to a perf file in Downloads/JeepDash,
 * which the auto-share sends with the other logs. Settings > Logging and sharing > Performance shows it and switches it off.
 */
final class PerfWatch {
    private PerfWatch() { }

    static final String PREF = "perf_watch", TAG = "PERF";
    private static final long STALL_MS = 300, SAMPLE_MS = 10000, SAVE_EVERY_MS = 5 * 60 * 1000L;

    private static final class Screen {
        int opens, frames, late;
        long openSum, openMax;
        double totalMs, mainMs, maxMs;
        long fgMs;
    }

    private static final class Stat { int n; long sum, max; }

    private static final Object LOCK = new Object();
    private static final Map<String, Screen> SCREENS = new HashMap<>();
    private static final Map<String, Stat> FUNCS = new HashMap<>();
    private static final Map<String, Stat> STALLS = new HashMap<>();
    private static int samples;
    private static double cpuSum, cpuMax, memSum, memMax, freeMin = Double.MAX_VALUE;
    private static int thermalMax;
    private static long sinceMs = SystemClock.elapsedRealtime();
    private static long lastSaved;

    private static volatile boolean on = true;
    private static volatile int visible;
    private static Application app;
    private static HandlerThread thread;
    private static Handler worker;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static boolean enabled(Context c) { return c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).getBoolean(PREF, true); }

    static void setEnabled(Context c, boolean v) {
        c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREF, v).apply();
        on = v;
    }

    // ---------------- timed functions ----------------

    /** Start time for {@link #end}; costs one clock read. */
    static long begin() { return SystemClock.uptimeMillis(); }

    /** Adds one call of the named function to the summary. */
    static void end(String name, long t0) {
        if (!on) return;
        long d = SystemClock.uptimeMillis() - t0;
        synchronized (LOCK) { add(FUNCS, name, d); }
    }

    private static void add(Map<String, Stat> m, String k, long d) {
        Stat s = m.get(k);
        if (s == null) { s = new Stat(); m.put(k, s); }
        s.n++;
        s.sum += d;
        s.max = Math.max(s.max, d);
    }

    // ---------------- install ----------------

    static void install(Application a) {
        app = a;
        on = enabled(a);
        thread = new HandlerThread("perf-watch", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        worker = new Handler(thread.getLooper());
        a.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            private final Map<Activity, long[]> born = new HashMap<>();
            private final Map<Activity, Frames> frames = new HashMap<>();

            @Override public void onActivityPreCreated(Activity act, Bundle b) { born.put(act, new long[]{SystemClock.uptimeMillis()}); }

            @Override public void onActivityCreated(Activity act, Bundle b) {
                if (!on) return;
                final long[] t = born.remove(act);
                if (t == null) return;
                final String name = act.getClass().getSimpleName();
                final View decor = act.getWindow().getDecorView();
                decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                    boolean done;
                    @Override public void onDraw() {
                        if (done) return;
                        done = true;
                        final long ms = SystemClock.uptimeMillis() - t[0];
                        synchronized (LOCK) {
                            Screen s = screen(name);
                            s.opens++;
                            s.openSum += ms;
                            s.openMax = Math.max(s.openMax, ms);
                        }
                        decor.post(() -> { try { decor.getViewTreeObserver().removeOnDrawListener(this); } catch (RuntimeException ignored) { } });
                    }
                });
            }

            @Override public void onActivityStarted(Activity act) { if (visible++ == 0) startWatching(); }

            @Override public void onActivityResumed(Activity act) {
                if (!on || Build.VERSION.SDK_INT < 24) return;
                Frames f = new Frames(act.getClass().getSimpleName());
                frames.put(act, f);
                try { act.getWindow().addOnFrameMetricsAvailableListener(f, worker); } catch (RuntimeException ignored) { }
            }

            @Override public void onActivityPaused(Activity act) {
                Frames f = frames.remove(act);
                if (f == null) return;
                try { act.getWindow().removeOnFrameMetricsAvailableListener(f); } catch (RuntimeException ignored) { }
                f.close();
            }

            @Override public void onActivityStopped(Activity act) {
                visible = Math.max(0, visible - 1);
                if (visible == 0) { stopWatching(); flush(false); }
            }

            @Override public void onActivitySaveInstanceState(Activity act, Bundle b) { }
            @Override public void onActivityDestroyed(Activity act) { born.remove(act); frames.remove(act); }
        });
    }

    private static Screen screen(String n) {
        Screen s = SCREENS.get(n);
        if (s == null) { s = new Screen(); SCREENS.put(n, s); }
        return s;
    }

    /** Frame timing for one screen while it is in front. */
    private static final class Frames implements Window.OnFrameMetricsAvailableListener {
        private final String name;
        private final long start = SystemClock.elapsedRealtime();
        private int n, late;
        private double total, main, max;

        Frames(String name) { this.name = name; }

        @Override public void onFrameMetricsAvailable(Window w, FrameMetrics m, int dropped) {
            if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1) return;
            double t = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6;
            double mn = (m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION)
                    + m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION)) / 1e6;
            n++;
            total += t;
            main += mn;
            max = Math.max(max, t);
            if (t > m.getMetric(FrameMetrics.DEADLINE) / 1e6 && m.getMetric(FrameMetrics.DEADLINE) > 0) late++;
        }

        void close() {
            final long fg = SystemClock.elapsedRealtime() - start;
            worker.post(() -> { synchronized (LOCK) {
                Screen s = screen(name);
                s.frames += n;
                s.late += late;
                s.totalMs += total;
                s.mainMs += main;
                s.maxMs = Math.max(s.maxMs, max);
                s.fgMs += fg;
            } });
        }
    }

    // ---------------- the watcher: main-thread stalls and tablet samples ----------------

    private static volatile boolean watching;
    private static volatile long pendingAt;
    private static volatile String stallAt;
    private static long lastCpuMs, lastWall;

    private static void startWatching() {
        if (!on || watching || worker == null) return;
        watching = true;
        pendingAt = 0;
        lastCpuMs = Process.getElapsedCpuTime();
        lastWall = SystemClock.elapsedRealtime();
        worker.post(PerfWatch::tick);
    }

    private static void stopWatching() { watching = false; }

    private static long nextSample;

    private static void tick() {
        if (!watching || !on) return;
        long now = SystemClock.uptimeMillis();
        if (pendingAt == 0) {
            pendingAt = now;
            stallAt = null;
            MAIN.post(() -> {
                long d = SystemClock.uptimeMillis() - pendingAt;
                String where = stallAt;
                pendingAt = 0;
                if (d >= STALL_MS) { synchronized (LOCK) { add(STALLS, where == null ? "unknown" : where, d); } }
            });
        } else if (now - pendingAt >= STALL_MS && stallAt == null) {
            stallAt = where(Looper.getMainLooper().getThread().getStackTrace());
        }
        long wall = SystemClock.elapsedRealtime();
        if (wall >= nextSample) { nextSample = wall + SAMPLE_MS; sample(wall); }
        worker.postDelayed(PerfWatch::tick, 100);
    }

    private static String where(StackTraceElement[] st) {
        String top = null;
        for (StackTraceElement e : st) {
            String c = e.getClassName();
            if (top == null) top = shorten(c) + "." + e.getMethodName();
            if (c.startsWith("com.strickland.jeepdash")) return shorten(c) + "." + e.getMethodName() + ":" + e.getLineNumber();
        }
        return top == null ? "unknown" : top;
    }

    private static String shorten(String c) { return c.substring(c.lastIndexOf('.') + 1); }

    private static void sample(long wall) {
        Context c = app;
        if (c == null) return;
        long cpu = Process.getElapsedCpuTime();
        double pct = wall > lastWall ? (cpu - lastCpuMs) * 100.0 / (wall - lastWall) : 0;     // of one core: 800 = all eight busy
        lastCpuMs = cpu;
        lastWall = wall;
        Runtime rt = Runtime.getRuntime();
        double mb = (rt.totalMemory() - rt.freeMemory()) / 1048576.0 + android.os.Debug.getNativeHeapAllocatedSize() / 1048576.0;
        double free = 0;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); free = mi.availMem / 1048576.0; }
        } catch (RuntimeException ignored) { }
        int thermal = 0;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 29) thermal = pm.getCurrentThermalStatus();
        } catch (RuntimeException ignored) { }
        synchronized (LOCK) {
            samples++;
            cpuSum += pct;
            cpuMax = Math.max(cpuMax, pct);
            memSum += mb;
            memMax = Math.max(memMax, mb);
            if (free > 0) freeMin = Math.min(freeMin, free);
            thermalMax = Math.max(thermalMax, thermal);
        }
    }

    // ---------------- the summary ----------------

    private static final String[] THERMAL = {"none", "light", "moderate", "severe", "critical", "emergency", "shutdown"};

    static boolean any() { synchronized (LOCK) { return !SCREENS.isEmpty() || !FUNCS.isEmpty() || samples > 0; } }

    static void reset() {
        synchronized (LOCK) {
            SCREENS.clear(); FUNCS.clear(); STALLS.clear();
            samples = 0; cpuSum = cpuMax = memSum = memMax = 0; freeMin = Double.MAX_VALUE; thermalMax = 0;
            sinceMs = SystemClock.elapsedRealtime();
        }
    }

    /** The whole summary in plain words: slowest and fastest screens and functions, stalls and the tablet's load. */
    static String summary(Context c) {
        StringBuilder b = new StringBuilder();
        synchronized (LOCK) {
            int cores = Runtime.getRuntime().availableProcessors();
            long mins = (SystemClock.elapsedRealtime() - sinceMs) / 60000;
            b.append("Performance since ").append(mins).append(" min ago, build ").append(DashApp.build(c)).append("\n");
            if (samples > 0) {
                b.append(String.format(Locale.US, "Tablet: CPU avg %.0f%% of one core (peak %.0f%%, %d cores = %d%% max); app memory avg %.0f MB, peak %.0f MB; free RAM low %s; heat peak %s\n",
                        cpuSum / samples, cpuMax, cores, cores * 100, memSum / samples, memMax,
                        freeMin == Double.MAX_VALUE ? "?" : String.format(Locale.US, "%.0f MB", freeMin), THERMAL[Math.min(THERMAL.length - 1, thermalMax)]));
            }
            List<Map.Entry<String, Screen>> opened = new ArrayList<>();
            List<Map.Entry<String, Screen>> framed = new ArrayList<>();
            for (Map.Entry<String, Screen> e : SCREENS.entrySet()) {
                if (e.getValue().opens > 0) opened.add(e);
                if (e.getValue().frames >= 30) framed.add(e);
            }
            Collections.sort(opened, (x, y) -> Long.compare(y.getValue().openSum / y.getValue().opens, x.getValue().openSum / x.getValue().opens));
            Collections.sort(framed, (x, y) -> Double.compare(y.getValue().totalMs / y.getValue().frames, x.getValue().totalMs / x.getValue().frames));
            b.append("Slowest to open: ");
            for (int i = 0; i < Math.min(4, opened.size()); i++) {
                Screen s = opened.get(i).getValue();
                b.append(i > 0 ? ", " : "").append(opened.get(i).getKey()).append(' ').append(s.openSum / s.opens).append(" ms (max ").append(s.openMax).append(")");
            }
            b.append("\nFastest to open: ");
            for (int i = 0; i < Math.min(3, opened.size()); i++) {
                Map.Entry<String, Screen> e = opened.get(opened.size() - 1 - i);
                b.append(i > 0 ? ", " : "").append(e.getKey()).append(' ').append(e.getValue().openSum / e.getValue().opens).append(" ms");
            }
            b.append("\nFrame time per screen, worst first (avg ms, late frames, main-thread ms):\n");
            for (Map.Entry<String, Screen> e : framed) {
                Screen s = e.getValue();
                b.append(String.format(Locale.US, "  %s: %.1f avg, %.0f%% late, main %.1f, worst %.0f, %.0f s on screen\n", e.getKey(),
                        s.totalMs / s.frames, 100.0 * s.late / s.frames, s.mainMs / s.frames, s.maxMs, s.fgMs / 1000.0));
            }
            if (framed.isEmpty()) b.append("  (no screen has drawn 30 frames yet)\n");
            b.append(listStats("Main thread stood still 300 ms or more, where", STALLS, 6));
            b.append(listStats("Timed functions, slowest first (calls, avg, max)", FUNCS, 8));
        }
        return b.toString();
    }

    private static String listStats(String title, Map<String, Stat> m, int top) {
        if (m.isEmpty()) return title.startsWith("Main") ? "No main-thread stalls of 300 ms or more.\n" : "";
        List<Map.Entry<String, Stat>> l = new ArrayList<>(m.entrySet());
        if (title.startsWith("Main")) Collections.sort(l, (x, y) -> Long.compare(y.getValue().sum, x.getValue().sum));
        else Collections.sort(l, (x, y) -> Long.compare(y.getValue().sum / y.getValue().n, x.getValue().sum / x.getValue().n));
        StringBuilder b = new StringBuilder(title).append(":\n");
        for (int i = 0; i < Math.min(top, l.size()); i++) {
            Stat s = l.get(i).getValue();
            b.append("  ").append(l.get(i).getKey()).append(": ").append(s.n).append("x, avg ").append(s.sum / s.n).append(" ms, max ").append(s.max).append(" ms\n");
        }
        return b.toString();
    }

    // ---------------- saving ----------------

    /** Puts the summary in the diagnostics log and, at most every 5 minutes (or when asked), a perf file in Downloads/JeepDash for the auto-share. */
    static void flush(boolean force) {
        final Context c = app;
        if (c == null || !on || !any() || worker == null) return;
        final long now = SystemClock.elapsedRealtime();
        if (!force && lastSaved != 0 && now - lastSaved < SAVE_EVERY_MS) return;
        lastSaved = now;
        worker.post(() -> {
            String text = summary(c);
            for (String line : text.split("\n")) if (!line.trim().isEmpty()) Diag.info(TAG, line);
            try {
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                if (DriveLogStore.saveText(c, "jeepdash-perf-" + stamp + ".txt", text) != null) DriveShare.kick(c);
            } catch (RuntimeException ignored) { }
        });
    }
}
