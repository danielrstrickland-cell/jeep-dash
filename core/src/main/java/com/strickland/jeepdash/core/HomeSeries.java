package com.strickland.jeepdash.core;

/** The last ten minutes of one value for Home's small graph: one point every two seconds, oldest first. */
public final class HomeSeries {
    public static final long SPAN_MS = 10 * 60_000L, EVERY_MS = 2000;
    private final double[] v = new double[(int) (SPAN_MS / EVERY_MS)];
    private final long[] t = new long[v.length];
    private int start, size;
    private long lastMs = Long.MIN_VALUE;

    /** A reading; kept when two seconds have passed since the last kept one. Null and NaN are skipped. */
    public synchronized void add(Double value, long nowMs) {
        if (value == null || value.isNaN()) return;
        if (lastMs != Long.MIN_VALUE && nowMs - lastMs < EVERY_MS) return;
        lastMs = nowMs;
        int i = (start + size) % v.length;
        if (size == v.length) start = (start + 1) % v.length; else size++;
        v[i] = value;
        t[i] = nowMs;
    }

    /** Values from the last ten minutes before nowMs, oldest first. */
    public synchronized double[] recent(long nowMs) {
        int from = 0;
        while (from < size && nowMs - t[(start + from) % v.length] > SPAN_MS) from++;
        double[] out = new double[size - from];
        for (int k = 0; k < out.length; k++) out[k] = v[(start + from + k) % v.length];
        return out;
    }
}
