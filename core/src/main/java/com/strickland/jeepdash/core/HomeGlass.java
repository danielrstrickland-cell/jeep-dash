package com.strickland.jeepdash.core;

/**
 * The colour inside each Home widget's glass. The background stays plain; only the widgets carry colour, and it moves
 * slowly between the owner's colours (blue, galaxy purple, deep green), worked out a couple of times a second.
 *
 * Modes: DRIFT (each widget slowly cycles, offset from the others), ENGINE (green at idle, blue cruising, purple at high
 * rpm), TIME (purple at dusk, blue at night, green late at night) and AUTO, the three together. Trouble codes turn the
 * engine widget amber in every mode. A widget the owner gave a fixed colour (the per-widget slider) keeps it.
 * Hues are degrees on the colour wheel; step() eases each widget toward its target so nothing jumps.
 */
public final class HomeGlass {
    public enum Mode { AUTO, DRIFT, ENGINE, TIME }

    /** The owner's colour range: deep green .. blue .. galaxy purple .. magenta. */
    public static final float LOW_HUE = 150, HIGH_HUE = 292, AMBER_HUE = 34;
    static final float DUSK = 268, NIGHT = 228, LATE = 158, DAY = 232;
    public static final long DRIFT_MS = 120_000;
    /** Engine states. */
    public static final int OFF = 0, IDLE = 1, CRUISE = 2, HIGH = 3;
    public static final double HIGH_RPM = 3500;

    private float[] eased = new float[0];

    /** Engine state from live values (nulls are unknown). */
    public static int engineState(Double rpm, Double mph) {
        if (rpm == null || rpm < 300) return OFF;
        if (rpm >= HIGH_RPM) return HIGH;
        return mph != null && mph >= 3 ? CRUISE : IDLE;
    }

    /** The time-of-day hue for a dark screen at this local hour (dusk 17-20, night 21-0, late 1-5, else night). */
    public static float timeHue(int hour, boolean dark) {
        if (!dark) return DAY;
        if (hour >= 17 && hour <= 20) return DUSK;
        if (hour >= 1 && hour <= 5) return LATE;
        return NIGHT;
    }

    static float engineShift(int state) {
        switch (state) {
            case IDLE: return -55;
            case HIGH: return 45;
            case OFF: return -10;
            default: return 0;
        }
    }

    static float engineHue(int state) {
        switch (state) {
            case IDLE: return 158;
            case HIGH: return 278;
            case OFF: return 236;
            default: return 226;
        }
    }

    /** Where widget {@code i} sits in the drift cycle at nowMs, as a hue between LOW_HUE and HIGH_HUE. */
    public static float driftHue(long nowMs, int i) {
        double phase = (double) Math.floorMod(nowMs, DRIFT_MS) / DRIFT_MS + i * 0.12;
        double s = 0.5 - 0.5 * Math.cos(2 * Math.PI * phase);          // smooth there and back, no seam
        return (float) (LOW_HUE + (HIGH_HUE - LOW_HUE) * s);
    }

    /**
     * The hue each of {@code n} widgets should head for. {@code fixed[i]} is a hue the owner picked for that widget, or NaN
     * for the moving colour. {@code engineAt} is the index of the engine widget (amber with codes), -1 when there is none.
     */
    public static float[] targets(Mode mode, int n, long nowMs, int hour, boolean dark, int engine, boolean codes, int engineAt, float[] fixed) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float h;
            switch (mode) {
                case DRIFT: h = driftHue(nowMs, i); break;
                case ENGINE: h = engineHue(engine) + (i % 2 == 0 ? 0 : 14); break;
                case TIME: h = timeHue(hour, dark) + (i % 3 - 1) * 16; break;
                default: {
                    float wobble = (float) (24 * Math.sin(2 * Math.PI * ((double) Math.floorMod(nowMs, DRIFT_MS) / DRIFT_MS + i * 0.17)));
                    h = clamp(timeHue(hour, dark) + engineShift(engine) + wobble);
                }
            }
            if (codes && i == engineAt) h = AMBER_HUE;
            if (fixed != null && i < fixed.length && !Float.isNaN(fixed[i])) h = fixed[i];
            out[i] = h;
        }
        return out;
    }

    static float clamp(float h) { return Math.max(LOW_HUE, Math.min(HIGH_HUE, h)); }

    /** Eases the shown hues toward the targets (a quarter of the way per step, the short way round). The first call jumps. */
    public float[] step(float[] target) {
        if (eased.length != target.length) {
            eased = target.clone();
            return eased.clone();
        }
        for (int i = 0; i < target.length; i++) {
            float d = ((target[i] - eased[i]) % 360 + 540) % 360 - 180;
            eased[i] = Math.abs(d) < 0.5f ? target[i] : (eased[i] + d * 0.25f + 360) % 360;
        }
        return eased.clone();
    }

    /** A bright, fairly saturated colour for a hue (ARGB, opaque); the app lays it in the glass at low alpha. */
    public static int color(float hue) { return hsv(hue, 0.72f, 1f); }

    public static int hsv(float h, float s, float v) {
        h = ((h % 360) + 360) % 360;
        float c = v * s, x = c * (1 - Math.abs((h / 60f) % 2 - 1)), m = v - c, r, g, b;
        if (h < 60) { r = c; g = x; b = 0; } else if (h < 120) { r = x; g = c; b = 0; } else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; } else if (h < 300) { r = x; g = 0; b = c; } else { r = c; g = 0; b = x; }
        return 0xFF000000 | Math.round((r + m) * 255) << 16 | Math.round((g + m) * 255) << 8 | Math.round((b + m) * 255);
    }

    public static Mode mode(String s) {
        try { return s == null ? Mode.AUTO : Mode.valueOf(s); } catch (IllegalArgumentException e) { return Mode.AUTO; }
    }

    public static String label(Mode m) {
        switch (m) {
            case DRIFT: return "Slow drift";
            case ENGINE: return "Engine state";
            case TIME: return "Time of day";
            default: return "All three";
        }
    }
}
