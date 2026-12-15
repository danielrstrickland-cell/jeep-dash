package com.strickland.jeepdash.core;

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
}
