package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Get cross-check data" (Cayenne only, reads only): one guided recording made right after the Durametric capture,
 * so the dash's raw measured-value groups can be matched against what Durametric showed. The owner follows the
 * on-screen steps (idle, blips, hold 2000, hold 3000, idle) while the link thread reads: first one sweep of every
 * group 01 to ff (during the first idle), then only the groups that answered, round and round, each row stamped
 * with the step it was read in. Same read live data uses (KwpBlocks.request through KwpRunner.scanRead), nothing
 * else is sent. Fed by the link thread and read by the screen, so every method is synchronized.
 */
public final class CrossCheck {
    /** One step the owner follows. */
    public static final class Step {
        public final String name, text;
        public final int seconds;

        Step(String name, int seconds, String text) {
            this.name = name;
            this.seconds = seconds;
            this.text = text;
        }
    }

    private static final Step[] STEPS = {
            new Step("1 Idle", 120, "Let it idle. Do not touch the pedal."),
            new Step("2 Blips", 45, "Blip the throttle to about 3000 rpm, 3 times, about 8 seconds apart. Let it fall back to idle between."),
            new Step("3 Hold 2000", 40, "Hold the throttle steady at about 2000 rpm."),
            new Step("4 Hold 3000", 25, "Hold steady at about 3000 rpm. Skip it if the engine is not happy."),
            new Step("5 Idle again", 45, "Let go and let it idle.")};
    static final int FIRST_GROUP = 1, LAST_GROUP = 0xff;
    /** This many reads in a row with no answer: the key went off or the line dropped. */
    static final int SILENT_IN_A_ROW = 24;

    public static List<Step> steps() {
        List<Step> l = new ArrayList<>();
        for (Step s : STEPS) l.add(s);
        return l;
    }

    public static int totalSeconds() {
        int t = 0;
        for (Step s : STEPS) t += s.seconds;
        return t;
    }

    private final StringBuilder rows = new StringBuilder();
    private final List<Integer> responders = new ArrayList<>();
    private long startMs = -1;
    private int sweepAt = FIRST_GROUP, cycleAt, reads, silent;
    private boolean cancelled, stoppedSilent, timeUp;
    private int lastGroup = -1;

    /** The step at this many milliseconds into the run (the last one once past the end). */
    public static Step stepAt(long elapsedMs) {
        long t = 0;
        for (Step s : STEPS) {
            t += s.seconds * 1000L;
            if (elapsedMs < t) return s;
        }
        return STEPS[STEPS.length - 1];
    }

    /** The group to read now, or -1 when the run is over. The clock starts at the first call. */
    public synchronized int next(long nowMs) {
        if (startMs < 0) startMs = nowMs;
        if (finished(nowMs)) return -1;
        if (sweepAt <= LAST_GROUP) return lastGroup = sweepAt;
        if (responders.isEmpty()) {
            timeUp = true;                              // nothing answered: nothing to follow
            return -1;
        }
        return lastGroup = responders.get(cycleAt % responders.size());
    }

    /** The answer to the group last given by {@link #next}: the raw bytes, or null when nothing came back. */
    public synchronized void record(int group, byte[] answer, long nowMs) {
        if (startMs < 0 || group != lastGroup) return;
        long t = nowMs - startMs;
        rows.append(String.format(Locale.US, "%.1f,%s,0x%02x,", t / 1000.0, stepAt(t).name, group))
                .append(answer == null ? "no answer" : Hex.str(answer)).append('\n');
        reads++;
        silent = answer == null ? silent + 1 : 0;
        if (silent >= SILENT_IN_A_ROW) stoppedSilent = true;
        if (sweepAt <= LAST_GROUP) {
            if (answer != null && KwpBlocks.parse(group, answer) != null) responders.add(group);
            sweepAt++;
        } else {
            cycleAt++;
        }
    }

    public synchronized void cancel() { if (!finished(System.currentTimeMillis())) cancelled = true; }

    public synchronized boolean cancelled() { return cancelled; }

    public synchronized boolean stoppedSilent() { return stoppedSilent; }

    public synchronized boolean finished(long nowMs) {
        if (cancelled || stoppedSilent || timeUp) return true;
        if (startMs >= 0 && nowMs - startMs >= totalSeconds() * 1000L && sweepAt > LAST_GROUP) {
            timeUp = true;
            return true;
        }
        // the sweep may run a little past the last step on a slow line, but not past two extra minutes
        if (startMs >= 0 && nowMs - startMs >= (totalSeconds() + 120) * 1000L) timeUp = true;
        return timeUp;
    }

    public synchronized int reads() { return reads; }

    public synchronized int responders() { return responders.size(); }

    /** The step the owner is in now, "Starting" before the first read. */
    public synchronized String stepName(long nowMs) { return startMs < 0 ? "Starting" : stepAt(nowMs - startMs).name; }

    public synchronized String instruction(long nowMs) { return startMs < 0 ? "Get ready." : stepAt(nowMs - startMs).text; }

    /** Seconds left in the whole run. */
    public synchronized int secondsLeft(long nowMs) {
        if (startMs < 0) return totalSeconds();
        return (int) Math.max(0, totalSeconds() - (nowMs - startMs) / 1000);
    }

    /** One line for the screen: what it is doing or how it ended. */
    public synchronized String progress(long nowMs) {
        if (cancelled) return "Cancelled after " + reads + " reads";
        if (stoppedSilent) return "Stopped: the engine computer stopped answering (" + reads + " reads made)";
        if (timeUp) return "Done: " + reads + " reads, " + responders.size() + " groups answered";
        if (sweepAt <= LAST_GROUP) return String.format(Locale.US, "Reading every group: %02x of ff", sweepAt);
        return reads + " reads, cycling " + responders.size() + " groups";
    }

    /**
     * The run as CSV: comment lines naming the steps, then one row per read: seconds into the run, the step, the
     * group, the raw answer. The group's known name (what the dash already reads from it) is listed in comments.
     */
    public synchronized String csv(Map<Integer, String> knownAs, Vehicle vehicle) {
        StringBuilder sb = new StringBuilder("# cross-check for Durametric, vehicle=").append(vehicle.logTag()).append('\n');
        long t = 0;
        for (Step s : STEPS) {
            sb.append(String.format(Locale.US, "# step %s: %d-%d s: %s%n", s.name, t, t + s.seconds, s.text));
            t += s.seconds;
        }
        for (Map.Entry<Integer, String> e : knownAs.entrySet())
            sb.append(String.format(Locale.US, "# group 0x%02x = %s%n", e.getKey(), e.getValue()));
        sb.append("t_s,step,group,raw\n").append(rows);
        return sb.toString();
    }
}
