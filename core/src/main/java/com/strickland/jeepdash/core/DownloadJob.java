package com.strickland.jeepdash.core;

/**
 * One piece of work for the shared download service (app/DownloadService): the charm.li manual pages, Get all diagrams, and
 * whatever other feature adds a job (map areas, "Download everything"). The service runs jobs in lanes (see
 * {@link DownloadQueue#laneOf}): one job at a time per lane in the order queued, the lanes side by side, so a long manual download
 * never holds up a map. For each running job it calls {@link #runStep} again and again until a step says it is finished. A step is one short batch (about 20 seconds at
 * most), so the service can hold its wake lock per batch, publish progress and honour Pause between batches.
 *
 * A job keeps its own place on disk (the charm jobs: plan.txt and done.txt), so after a pause, a stop, Android's time limit or
 * process death the same job, recreated from its {@link DownloadQueue.Entry}, carries on where it was.
 */
public interface DownloadJob {
    /** Unique and stable, e.g. "charm.pages"; the queue ignores a second job with the same id. */
    String id();

    /** Short name for the notification, e.g. "Manual" or "Manual diagrams". */
    String title();

    /** True (the default for a job) when the job may only run on an unmetered network such as Wi-Fi. */
    boolean wifiOnly();

    /**
     * Does one bounded batch of work and says how far it got. Must return soon after {@code c.cancelled()} turns true.
     * Throws {@link Stopped} when it saw cancelled, {@link Failed} when the job cannot go on (its message is shown), any other
     * exception counts as a failure too.
     */
    Step runStep(Control c) throws Exception;

    /** Writes the place down (called on pause, stop, Android's time limit and after the last step). Must be quick. */
    void save();

    /**
     * Called by the service on the job's own lane thread after its last step when the job did not finish (Pause, Stop, Cancel,
     * Android's time limit, a failure): stop anything that keeps working on its own, e.g. set the MapLibre offline regions
     * inactive. Must be quick and safe to call twice. Default: nothing to stop.
     */
    default void onHalt() { }

    /** Bytes stored so far for the Downloads screen, or -1 when the job does not count bytes. */
    default long bytesDone() { return -1; }

    /** Bytes expected in all, or -1 when not known. */
    default long bytesTotal() { return -1; }

    /** The notification's line for a step; null (the default) uses the usual "Title: 1 of 9 · detail" text. */
    default String statusLine(Step st) { return null; }

    /** What the service gives a job: the stop flag. */
    interface Control {
        boolean cancelled();
    }

    /** The job saw the stop flag and left cleanly. */
    final class Stopped extends Exception {
        public Stopped() { super("stopped"); }
    }

    /** The job cannot go on: the message is shown to the owner ("Stopped: less than 1 GB free ..."), the job stays queued. */
    final class Failed extends Exception {
        public final boolean lowStorage;

        public Failed(String message) { this(message, false); }

        /** lowStorage: the stop is because the tablet is nearly full (the service shows it as such). */
        public Failed(String message, boolean lowStorage) { super(message); this.lowStorage = lowStorage; }
    }

    /** Progress after one batch. */
    final class Step {
        public final int done, total;
        public final String detail;       // shown after the counts, "" or e.g. "engine and fuel ready"
        public final boolean finished;

        private Step(int done, int total, String detail, boolean finished) {
            this.done = done; this.total = total; this.detail = detail == null ? "" : detail; this.finished = finished;
        }

        public static Step progress(int done, int total, String detail) { return new Step(done, total, detail, false); }

        public static Step finished(int done, int total) { return new Step(done, total, "", true); }
    }
}
