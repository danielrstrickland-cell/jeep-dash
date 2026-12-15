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
}
