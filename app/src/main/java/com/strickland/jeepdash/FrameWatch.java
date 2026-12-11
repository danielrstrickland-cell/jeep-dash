package com.strickland.jeepdash;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.FrameMetrics;
import android.view.Window;

import com.strickland.jeepdash.core.DiagLog;

import java.util.Locale;

/**
 * Whole-window frame timing from Android's own FrameMetrics, one line per 10 s in the graphics log: where each
 * frame's time went (main thread layout and drawing, hand-over to the render thread, GPU command issue, buffer
 * swap, GPU itself), how many frames were late, and the tablet's heat. Separates "the main thread is slow" from
 * "the GPU is slow" from "the buffer swap waits on the screen", which the 3D dash's own timing cannot.
 */
final class FrameWatch implements Window.OnFrameMetricsAvailableListener {
    private final Activity a;
    private final HandlerThread thread = new HandlerThread("frame-watch");
    private final Handler handler;
    private int frames, janky;
    private double total, totalMax, main, mainMax, draw, drawMax, sync, issue, swap, swapMax, gpu, gpuMax, wait;
    private long windowStart;
    private String context = "";

    FrameWatch(Activity a) {
        this.a = a;
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    /** What to print on each line besides the numbers: look, quality in force, size. */
    void context(String c) { context = c; }

    void start() {
        if (Build.VERSION.SDK_INT < 24) return;
        try { a.getWindow().addOnFrameMetricsAvailableListener(this, handler); } catch (RuntimeException ignored) { }
    }

    void stop() {
        if (Build.VERSION.SDK_INT < 24) return;
        try { a.getWindow().removeOnFrameMetricsAvailableListener(this); } catch (RuntimeException ignored) { }
    }

    private static double ms(FrameMetrics m, int id) { return m.getMetric(id) / 1e6; }

    @Override
    public void onFrameMetricsAvailable(Window w, FrameMetrics m, int dropped) {
        if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (windowStart == 0) windowStart = now;
        double t = ms(m, FrameMetrics.TOTAL_DURATION);
        double mn = ms(m, FrameMetrics.INPUT_HANDLING_DURATION) + ms(m, FrameMetrics.ANIMATION_DURATION)
                + ms(m, FrameMetrics.LAYOUT_MEASURE_DURATION) + ms(m, FrameMetrics.DRAW_DURATION);
        double dr = ms(m, FrameMetrics.DRAW_DURATION);
        double g = Build.VERSION.SDK_INT >= 31 ? ms(m, FrameMetrics.GPU_DURATION) : 0;
        double sw = ms(m, FrameMetrics.SWAP_BUFFERS_DURATION);
        frames++;
        if (ms(m, FrameMetrics.DEADLINE) > 0 && t > ms(m, FrameMetrics.DEADLINE)) janky++;
        total += t; totalMax = Math.max(totalMax, t);
        main += mn; mainMax = Math.max(mainMax, mn);
        draw += dr; drawMax = Math.max(drawMax, dr);
        sync += ms(m, FrameMetrics.SYNC_DURATION);
        issue += ms(m, FrameMetrics.COMMAND_ISSUE_DURATION);
        swap += sw; swapMax = Math.max(swapMax, sw);
        gpu += g; gpuMax = Math.max(gpuMax, g);
        wait += ms(m, FrameMetrics.UNKNOWN_DELAY_DURATION);
        if (now - windowStart >= 10000 && frames > 0) report(now);
    }

    private double lastFps;

    private void report(long now) {
        lastFps = frames * 1000.0 / Math.max(1, now - windowStart);
        Diag.info(DiagLog.GFX, String.format(Locale.US,
                "window %s: %d frames (%.0f/s), late %d, total avg %.1f max %.0f | main thread avg %.1f max %.0f (draw avg %.1f max %.0f)"
                        + " | sync %.1f, gpu cmds %.1f, swap avg %.1f max %.0f | gpu avg %.1f max %.0f | other delay %.1f ms | %s",
                context, frames, frames * 1000.0 / Math.max(1, now - windowStart), janky, total / frames, totalMax, main / frames,
                mainMax, draw / frames, drawMax, sync / frames, issue / frames, swap / frames, swapMax, gpu / frames,
                gpuMax, wait / frames, heat()));
        clear();
    }

    private void clear() {
        frames = janky = 0;
        total = totalMax = main = mainMax = draw = drawMax = sync = issue = swap = swapMax = gpu = gpuMax = wait = 0;
        windowStart = 0;
    }

    /** Starts a fresh measurement under this label (used by the layer profile). */
    void begin(String label) { handler.post(() -> { clear(); context = label; }); }

    /** Logs what was measured since begin. */
    void end() { end(null); }

    /** The same, then tells the callback the window's frames a second (0 when no frame came). */
    void end(java.util.function.DoubleConsumer then) {
        handler.post(() -> {
            lastFps = 0;
            if (frames > 0) report(android.os.SystemClock.elapsedRealtime());
            if (then != null) then.accept(lastFps);
        });
    }

    private String heat() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 29)
                return "thermal " + com.strickland.jeepdash.core.HeatGuard.name(Math.max(0, Math.min(4, pm.getCurrentThermalStatus() >= 4 ? 4 : pm.getCurrentThermalStatus())));
        } catch (RuntimeException ignored) { }
        return "thermal ?";
    }

    void release() { stop(); thread.quitSafely(); }
}
