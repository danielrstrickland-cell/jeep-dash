package com.strickland.jeepdash;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.audiofx.Visualizer;

import com.strickland.jeepdash.core.Spectrum;

/**
 * The Music EQ gauge: a segmented equalizer strip a dash face can place like any other gauge (the Cayenne's
 * 80s and Roma faces). It listens to what the head unit is playing on its own little thread, which starts the
 * first time the strip is drawn and stops two seconds after it stops being drawn, so it costs nothing when it
 * is not on screen. Needs the microphone permission the visualizer asks for (Android uses it to allow tapping
 * the sound output); without it the strip shows unlit segments.
 */
final class VizStrip {
    /** Styles: the 80s digital dash (green, amber, red segments), the Roma face (rosso and silver), plain. */
    static final int RETRO = 0, ROMA = 1, PLAIN = 2;
    private static final int BANDS = 24;
    private static final float[] levels = new float[BANDS], peaks = new float[BANDS];
    private static final float[] shownLv = new float[BANDS], shownPk = new float[BANDS];
    private static final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static volatile long drawnMs;
    private static volatile boolean tapping;
    private static Thread thread;

    private VizStrip() { }

    private static synchronized void ensure() {
        if (thread != null) return;
        thread = new Thread(VizStrip::listen, "viz-strip");
        thread.setDaemon(true);
        thread.start();
    }

    private static void listen() {
        Visualizer tap = null;
        try {
            while (System.currentTimeMillis() - drawnMs < 2000) {
                if (tap == null) {
                    tap = open();
                    tapping = tap != null;
                    if (tap == null) {
                        Thread.sleep(3000);                              // no permission yet: try again later
                        continue;
                    }
                }
                int size = tap.getCaptureSize();
                byte[] wave = new byte[size];
                short[] pcm = new short[size];
                Spectrum spectrum = new Spectrum(tap.getSamplingRate() / 1000, size, BANDS);
                long last = System.nanoTime();
                while (System.currentTimeMillis() - drawnMs < 2000) {
                    if (tap.getWaveForm(wave) == Visualizer.SUCCESS) {
                        for (int i = 0; i < size; i++) pcm[i] = (short) (((wave[i] & 0xff) - 128) << 8);
                        long now = System.nanoTime();
                        spectrum.feed(pcm, Math.min(0.1f, (now - last) / 1e9f));
                        last = now;
                        synchronized (levels) {
                            spectrum.copy(levels, peaks);
                        }
                    }
                    Thread.sleep(33);
                }
            }
        } catch (InterruptedException ignored) {
            // stopping
        } catch (RuntimeException e) {
            Diag.warn(com.strickland.jeepdash.core.DiagLog.GFX, "music strip: " + e.getMessage());
        } finally {
            if (tap != null) tap.release();
            tapping = false;
            synchronized (VizStrip.class) {
                thread = null;
            }
        }
    }

    private static Visualizer open() {
        Visualizer v = null;
        try {
            v = new Visualizer(0);
            int size = Visualizer.getCaptureSizeRange()[1];
            if (Integer.bitCount(size) != 1) size = Integer.highestOneBit(size);
            v.setCaptureSize(Math.min(size, 1024));
            v.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
            v.setEnabled(true);
            return v;
        } catch (RuntimeException e) {
            if (v != null) v.release();
            return null;
        }
    }

    /** Draws the strip into a gauge's box (dp), in the face's style. The caller redraws about 30 times a second. */
    static void draw(Canvas c, float x, float y, float w, float h, int style, boolean editing) {
        drawnMs = System.currentTimeMillis();
        ensure();
        synchronized (levels) {
            for (int i = 0; i < BANDS; i++) {
                shownLv[i] = levels[i];
                shownPk[i] = peaks[i];
            }
        }
        int cols = Math.max(8, Math.min(BANDS, (int) (w / 14)));
        int rows = Math.max(6, Math.min(16, (int) (h / 9)));
        float gap = Math.max(1.5f, w / cols * 0.22f), cw = (w - gap * (cols - 1)) / cols;
        float rgap = Math.max(1.2f, h / rows * 0.28f), rh = (h - rgap * (rows - 1)) / rows;
        for (int col = 0; col < cols; col++) {
            int band = col * BANDS / cols;
            int lit = Math.round(shownLv[band] * rows), peak = Math.round(shownPk[band] * rows);
            float cx = x + col * (cw + gap);
            for (int r = 0; r < rows; r++) {
                float t = (r + 0.5f) / rows, top = y + h - (r + 1) * rh - r * rgap;
                boolean on = r < lit || (r == peak - 1 && peak > 0);
                paint.setColor(color(style, t, on));
                if (style == ROMA) c.drawRoundRect(cx, top, cx + cw, top + rh, rh * 0.5f, rh * 0.5f, paint);
                else c.drawRect(cx, top, cx + cw, top + rh, paint);
            }
        }
        if (editing || !tapping) {
            paint.setColor(0x99FFFFFF);
            paint.setTextSize(Math.max(9, Math.min(14, h * 0.14f)));
            paint.setTextAlign(Paint.Align.LEFT);
            c.drawText(tapping ? "MUSIC EQ" : "MUSIC EQ: open the visualizer once to allow sound", x + 2, y + paint.getTextSize(), paint);
        }
    }

    private static int color(int style, float t, boolean on) {
        int c;
        if (style == RETRO) c = t < 0.6f ? 0xFF19E05A : t < 0.85f ? 0xFFFFB000 : 0xFFFF2A1A;   // green, amber, red
        else if (style == ROMA) c = t < 0.7f ? 0xFFD3142B : 0xFFC9CED6;                         // rosso, then silver
        else c = t < 0.7f ? 0xFF2FB5C4 : 0xFFFFFFFF;
        return on ? c : (c & 0x00FFFFFF) | 0x24000000;                                           // unlit: a faint ghost
    }
}
