package com.strickland.jeepdash.core;

/**
 * Home's Trip card, from real road speed and rpm only: miles (speed over time), time with the engine running, average
 * moving speed and idle time. A new trip starts when the engine comes back after being off for more than ten minutes.
 */
public final class TripMeter {
    public static final long NEW_TRIP_AFTER_MS = 10 * 60_000L;
    public static final double RUNNING_RPM = 300, MOVING_MPH = 1;

    private double miles, runSec, moveSec, idleSec;
    private long lastRunMs = Long.MIN_VALUE, lastMs = Long.MIN_VALUE;

    /** One reading at nowMs (steady clock); nulls are unknown and count for nothing. */
    public synchronized void add(Double rpm, Double mph, long nowMs) {
        boolean running = rpm != null && rpm >= RUNNING_RPM;
        if (running && lastRunMs != Long.MIN_VALUE && nowMs - lastRunMs > NEW_TRIP_AFTER_MS) reset();
        if (lastMs != Long.MIN_VALUE && running) {
            double dt = Math.min(5, Math.max(0, (nowMs - lastMs) / 1000.0));        // a gap in readings counts as at most 5 s
            runSec += dt;
            if (mph != null && mph >= MOVING_MPH) { miles += mph * dt / 3600.0; moveSec += dt; }
            else if (mph != null) idleSec += dt;
        }
        if (running) lastRunMs = nowMs;
        lastMs = nowMs;
    }

    public synchronized void reset() { miles = runSec = moveSec = idleSec = 0; }

    public synchronized double miles() { return miles; }
    public synchronized double runMinutes() { return runSec / 60; }
    public synchronized double idleMinutes() { return idleSec / 60; }
    /** Average speed while moving, or null before any moving. */
    public synchronized Double avgMph() { return moveSec < 5 ? null : miles / (moveSec / 3600.0); }
}
