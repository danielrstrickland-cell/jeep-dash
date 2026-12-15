package com.strickland.jeepdash.core;

import java.util.Locale;

/** Compares the latest drive's figure with the average of the drives before it (real stored figures only). */
public final class DriveDelta {
    private DriveDelta() { }

    /** Drives averaged. */
    public static final int PREVIOUS = 5;
    /** Drives stored before a comparison is shown. */
    public static final int MIN_STORED = 2;

    /**
     * Minutes for the latest drive (index 0) against the mean of up to PREVIOUS earlier drives that have a figure
     * (newest first; NaN = no reading). Null when fewer than two drives are stored, the latest has no figure or none
     * of the earlier ones do. Else "faster by 0:20", "slower by 0:05" or "same as" with the count of drives used.
     */
    public static String warmUp(double[] newestFirst) {
        if (newestFirst == null || newestFirst.length < MIN_STORED || Double.isNaN(newestFirst[0])) return null;
        double sum = 0;
        int n = 0;
        for (int i = 1; i < newestFirst.length && i <= PREVIOUS; i++) {
            if (Double.isNaN(newestFirst[i])) continue;
            sum += newestFirst[i];
            n++;
        }
        if (n == 0) return null;
        int diff = (int) Math.round((newestFirst[0] - sum / n) * 60);
        String vs = " vs the last " + (n == 1 ? "drive" : n + " drives");
        if (Math.abs(diff) < 5) return "Warm-up about the same" + vs;
        int a = Math.abs(diff);
        return "Warm-up " + (diff < 0 ? "faster" : "slower") + " by " + (a / 60) + ":" + String.format(Locale.US, "%02d", a % 60) + vs;
    }

    /** Differences smaller than these read as "about the same": long-term trim points, idle MAP kPa, running volts V. */
    public static final double SAME_TRIM = 1.0, SAME_MAP = 2.0, SAME_VOLTS = 0.2;

    /**
     * The latest figure (index 0) minus the mean of up to PREVIOUS earlier ones that have a figure, with how many were used
     * in {@code used[0]}; NaN when fewer than MIN_STORED drives are stored, the latest has no figure or no earlier one does.
     */
    static double diff(double[] newestFirst, int[] used) {
        used[0] = 0;
        if (newestFirst == null || newestFirst.length < MIN_STORED || Double.isNaN(newestFirst[0])) return Double.NaN;
        double sum = 0;
        int n = 0;
        for (int i = 1; i < newestFirst.length && i <= PREVIOUS; i++) {
            if (Double.isNaN(newestFirst[i])) continue;
            sum += newestFirst[i];
            n++;
        }
        if (n == 0) return Double.NaN;
        used[0] = n;
        return newestFirst[0] - sum / n;
    }

    private static String compare(double[] series, double same, String fmt, String unit, String up, String down) {
        int[] n = new int[1];
        double d = diff(series, n);
        if (Double.isNaN(d)) return null;
        String vs = " vs the last " + (n[0] == 1 ? "drive" : n[0] + " drives");
        if (Math.abs(d) < same) return "about the same" + vs;
        return (d > 0 ? up : down) + " by " + String.format(Locale.US, fmt, Math.abs(d)) + unit + vs;
    }

    /** Long-term idle trim (% , signed, newest first, NaN = none): "about the same vs the last 3 drives", "higher by 1.8 points vs the last drive". Null like warmUp. */
    public static String trim(double[] ltftNewestFirst) { return compare(ltftNewestFirst, SAME_TRIM, "%.1f", " points", "higher", "lower"); }

    /** Warm idle MAP (kPa): "higher by 3 kPa vs the last 2 drives". Null like warmUp. */
    public static String idleMap(double[] kpaNewestFirst) { return compare(kpaNewestFirst, SAME_MAP, "%.0f", " kPa", "higher", "lower"); }

    /** Lowest running volts: "lower by 0.4 V vs the last 4 drives". Null like warmUp. */
    public static String volts(double[] voltsNewestFirst) { return compare(voltsNewestFirst, SAME_VOLTS, "%.1f", " V", "higher", "lower"); }
}
