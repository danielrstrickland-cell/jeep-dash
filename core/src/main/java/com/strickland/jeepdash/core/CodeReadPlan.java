package com.strickland.jeepdash.core;

/**
 * When the dash reads the Jeep's stored codes by itself during a drive (reads only). A read takes the dongle off live
 * data for a moment, so it is only ever asked for at a standstill: once near the start of each drive log (so a code
 * that sets during the drive shows as new against it), then again at a stop when the last read is
 * {@link #REPEAT_MS} old. Never while moving and never while the engine is cranking. A read from anywhere else (the
 * key-on check, the Codes screen) counts too, through {@link #done}.
 */
public final class CodeReadPlan {
    /** The first read waits this long after the drive log starts. */
    public static final long FIRST_WAIT_MS = 10_000;
    /** A later read needs the last one to be this old. */
    public static final long REPEAT_MS = 10 * 60_000;
    /** Stopped this long before a read is asked for. */
    public static final long STOPPED_MS = 5_000;
    /** After a read that got no answer, the next try waits this long. */
    public static final long RETRY_MS = 60_000;
    /** Between these the engine is cranking or dying: leave it alone. */
    public static final double CRANK_LO_RPM = KeyOnCheck.STOPPED_RPM, CRANK_HI_RPM = 400;

    private long driveStartMs = Long.MIN_VALUE, lastReadMs = Long.MIN_VALUE, lastTryMs = Long.MIN_VALUE, stoppedSince = Long.MIN_VALUE;
    private boolean readThisDrive, asked;

    /** A new drive log started. */
    public synchronized void driveStarted(long nowMs) {
        driveStartMs = nowMs;
        readThisDrive = false;
        asked = false;
        lastTryMs = Long.MIN_VALUE;
        stoppedSince = Long.MIN_VALUE;
    }

    /** The drive log closed: nothing is asked for until the next one. */
    public synchronized void driveEnded() { driveStartMs = Long.MIN_VALUE; asked = false; }

    /** A read of the codes finished (from here or anywhere else); answered is false when the computer gave no list. */
    public synchronized void done(long nowMs, boolean answered) {
        asked = false;
        lastTryMs = nowMs;
        if (answered) {
            lastReadMs = nowMs;
            if (driveStartMs != Long.MIN_VALUE) readThisDrive = true;
        }
    }

    /**
     * Called about once a second with the fresh engine speed and road speed (null = no fresh reading). True when a
     * read should be asked for now; it stays false after that until {@link #done} is called.
     */
    public synchronized boolean want(long nowMs, Double rpm, Double speed) {
        boolean still = speed != null && speed < 0.5 && rpm != null && !(rpm > CRANK_LO_RPM && rpm < CRANK_HI_RPM);
        if (!still) { stoppedSince = Long.MIN_VALUE; return false; }
        if (stoppedSince == Long.MIN_VALUE) stoppedSince = nowMs;
        if (driveStartMs == Long.MIN_VALUE || asked) return false;
        if (nowMs - stoppedSince < STOPPED_MS) return false;
        if (lastTryMs != Long.MIN_VALUE && nowMs - lastTryMs < RETRY_MS) return false;
        boolean due = !readThisDrive ? nowMs - driveStartMs >= FIRST_WAIT_MS
                : lastReadMs != Long.MIN_VALUE && nowMs - lastReadMs >= REPEAT_MS;
        if (due) asked = true;
        return due;
    }
}
