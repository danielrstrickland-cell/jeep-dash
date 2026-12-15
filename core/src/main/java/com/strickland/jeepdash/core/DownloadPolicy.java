package com.strickland.jeepdash.core;

import java.util.List;
import java.util.Locale;

/** The rules and wording of the shared download service that need no Android: when to run, how long to hold locks, what to say. */
public final class DownloadPolicy {
    private DownloadPolicy() { }

    /** A job's batch should end by about this long after it starts (the wake lock is held per batch). */
    public static final long BATCH_MS = 20_000;
    /** The wake lock's own timeout: a safety net if a batch hangs (a few batches' worth). */
    public static final long WAKE_TIMEOUT_MS = 3 * 60_000;

    /** True when the job may use this connection: Wi-Fi-only jobs need an unmetered one, others take any. */
    public static boolean mayRun(boolean wifiOnly, boolean unmetered, boolean anyNetwork) {
        return wifiOnly ? unmetered : (unmetered || anyNetwork);
    }

    /**
     * How long to wait after a request fails with a plain network error (not a 429 or 5xx answer) while the connection still
     * looks fine, e.g. Wi-Fi in power save: 5 s, 15 s, 45 s; after that -1 (treat it as the site being busy, back off for all).
     */
    public static long ioRetryDelayMs(int consecutiveFailures) {
        switch (consecutiveFailures) {
            case 1: return 5_000;
            case 2: return 15_000;
            case 3: return 45_000;
            default: return -1;
        }
    }

    /** "Manual: 2,345 of 9,870 · engine and fuel ready" (the detail is optional). */
    public static String line(String title, int done, int total, String detail) {
        StringBuilder b = new StringBuilder(title).append(": ").append(String.format(Locale.US, "%,d of %,d", done, total));
        if (detail != null && !detail.isEmpty()) b.append(" \u00b7 ").append(detail);
        return b.toString();
    }

    /** "" for none, else "1 more waiting", "2 more waiting". */
    public static String waitingNote(int waiting) { return waiting <= 0 ? "" : waiting + " more waiting"; }

    public static String waitingForWifi(String line) { return "Waiting for Wi-Fi \u00b7 " + line; }

    public static String busy(String line) { return "Site is busy, waiting to retry \u00b7 " + line; }

    public static String paused(String line) { return "Paused \u00b7 " + line; }

    /** What the notification says when Android's daily limit for background downloads ended the service. */
    public static final String TIMEOUT_NOTE = "Manual download paused (Android's 6-hour daily limit). Tap to continue.";

    /** The same for any other job (the map): its title and what to do. */
    public static String timeoutNote(String title) { return title + " download paused (Android's 6-hour daily limit). Tap to continue."; }

    /** The charm box prompt for the battery setting. */
    public static final String BATTERY_TIP = "For downloads with the screen off, allow Jeep Dash to run in the background.";

    // ---------------- the Downloads screen's wording ----------------

    /** Diagnostics log tag for every queue action (pause, resume, cancel, move, retry). */
    public static final String LOG_TAG = "DLQ";

    /** "pause | charm.pages | from the Downloads screen": one line for the diagnostics log. */
    public static String logLine(String action, String id, String detail) {
        return action + " | " + (id == null || id.isEmpty() ? "all" : id) + (detail == null || detail.isEmpty() ? "" : " | " + detail);
    }

    /** "2.4 MB/s", "340 KB/s", "" when too slow to say. */
    public static String speedText(double bps) {
        if (bps < 1024) return "";
        if (bps >= 1_000_000) return String.format(Locale.US, "%.1f MB/s", bps / 1_000_000.0);
        return String.format(Locale.US, "%d KB/s", Math.round(bps / 1000.0));
    }

    /** "5 min left", "1 h 12 min left", "" when unknown (negative). */
    public static String etaText(long seconds) {
        if (seconds < 0) return "";
        if (seconds < 60) return Math.max(1, seconds) + " s left";
        long m = Math.round(seconds / 60.0);
        if (m < 60) return m + " min left";
        long h = m / 60;
        return h + " h " + (m % 60) + " min left";
    }

    /** "120 MB of 340 MB", "120 MB" when the total is not known, "" when nothing is counted. */
    public static String sizeText(long done, long total) {
        if (done < 0) return "";
        if (total > 0) return mb(done) + " of " + mb(total);
        return done == 0 ? "" : mb(done);
    }

    private static String mb(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.1f GB", bytes / (double) (1L << 30));
        double m = bytes / 1048576.0;
        if (m < 10 && bytes > 0) return String.format(Locale.US, "%.1f MB", Math.max(0.1, m));
        return String.format(Locale.US, "%d MB", Math.round(m));
    }

    /** Fraction done 0..1 from bytes when the total is known, else from the job's own counts, else -1 (unknown). */
    public static double fraction(long bytes, long bytesTotal, long done, long total) {
        if (bytesTotal > 0 && bytes >= 0) return Math.max(0, Math.min(1, bytes / (double) bytesTotal));
        if (total > 0) return Math.max(0, Math.min(1, done / (double) total));
        return -1;
    }

    /** True when cancelling should ask first: the job holds or expects a lot of data. */
    public static boolean needsCancelConfirm(long bytes, long bytesTotal) {
        return Math.max(bytes, bytesTotal) >= DownloadQueue.BIG_JOB_BYTES;
    }

    /** The notification's Paused text and the one for a job the owner paused. */
    public static final String PAUSED_ALL = "Paused";

    /** Why a waiting job waits, in plain words. */
    public static String waitReason(boolean pausedAll, boolean pausedOwn, String failure, boolean waitingWifi, boolean backoff, String laneBusyWith) {
        if (failure != null && !failure.isEmpty()) return "Failed: " + failure;
        if (pausedAll) return "Paused (all downloads)";
        if (pausedOwn) return "Paused";
        if (waitingWifi) return "Waiting for Wi-Fi";
        if (backoff) return "Site is busy, waiting to retry";
        if (laneBusyWith != null && !laneBusyWith.isEmpty()) return "Waiting for " + laneBusyWith + " to finish";
        return "Waiting";
    }

    /** Wording for the notification: one line for several jobs running side by side. */
    public static String combinedLine(List<String> lines) {
        if (lines == null || lines.isEmpty()) return "";
        StringBuilder b = new StringBuilder(lines.get(0));
        for (int i = 1; i < lines.size(); i++) b.append("  \u00b7  ").append(lines.get(i));
        return b.toString();
    }
}
