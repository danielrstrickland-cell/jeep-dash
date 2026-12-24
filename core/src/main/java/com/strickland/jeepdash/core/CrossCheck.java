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
    private static final Step[] IDLE_ONLY = {
            new Step("1 Idle", 120, "Let it idle. Do not touch the pedal."),
            new Step("2 Idle, second look", 120, "Still idle. Nothing else to do.")};
    static final int FIRST_GROUP = 1, LAST_GROUP = 0xff;
    /** This many reads in a row with no answer: the key went off or the line dropped. */
    static final int SILENT_IN_A_ROW = 24;

    public static List<Step> steps() {
        List<Step> l = new ArrayList<>();
        for (Step s : STEPS) l.add(s);
        return l;
    }

    public static int totalSeconds() { return total(STEPS); }

    private static int total(Step[] steps) {
        int t = 0;
        for (Step s : steps) t += s.seconds;
        return t;
    }

    private final Step[] steps;
    private int idx;                    // the step the owner is in
    private long stepBeginMs;           // when it began
    private final StringBuilder notes = new StringBuilder();

    /** The full run (idle, blips, holds, idle) or, for an engine that cannot be revved, idle only. */
    public CrossCheck(boolean idleOnly) { steps = idleOnly ? IDLE_ONLY : STEPS; }

    public CrossCheck() { this(false); }

    public synchronized boolean idleOnly() { return steps == IDLE_ONLY; }

    /** Moves on when the current step's time is up. */
    private void advance(long nowMs) {
        if (startMs < 0) return;
        if (stepBeginMs == 0) stepBeginMs = startMs;
        while (idx < steps.length && nowMs - stepBeginMs >= steps[idx].seconds * 1000L) {
            stepBeginMs += steps[idx].seconds * 1000L;
            idx++;
        }
    }

    private Step cur() { return steps[Math.min(idx, steps.length - 1)]; }

    private int totalSecs() { return total(steps); }

    /** The owner cannot do this step: note it and go on to the next. Not the first (idle) step. */
    public synchronized boolean skip(long nowMs, String why) {
        advance(nowMs);
        if (startMs < 0 || idx == 0 || idx >= steps.length) return false;
        notes.append(String.format(Locale.US, "# note %.1f s: step %s skipped (%s)%n", (nowMs - startMs) / 1000.0, steps[idx].name, why));
        idx++;
        stepBeginMs = nowMs;
        return true;
    }

    /** The owner could not hold the rpm asked: the step goes on recording whatever it gets, and the CSV says so. */
    public synchronized void note(long nowMs, String text) {
        advance(nowMs);
        if (startMs < 0) return;
        notes.append(String.format(Locale.US, "# note %.1f s: step %s: %s%n", (nowMs - startMs) / 1000.0, cur().name, text));
    }

    /** True when there is a step after this one that can be skipped. */
    public synchronized boolean canSkip(long nowMs) {
        advance(nowMs);
        return startMs >= 0 && idx > 0 && idx < steps.length;
    }

    private final StringBuilder rows = new StringBuilder();
    private final List<Integer> responders = new ArrayList<>();
    private long startMs = -1;
    private int sweepAt = FIRST_GROUP, cycleAt, reads, silent;
    private boolean cancelled, stoppedSilent, timeUp;
    private int lastGroup = -1;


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
        advance(nowMs);
        rows.append(String.format(Locale.US, "%.1f,%s,0x%02x,", t / 1000.0, cur().name, group))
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
        advance(nowMs);
        if (startMs >= 0 && idx >= steps.length && sweepAt > LAST_GROUP) {
            timeUp = true;
            return true;
        }
        // the sweep may run a little past the last step on a slow line, but not past two extra minutes
        if (startMs >= 0 && nowMs - startMs >= (totalSecs() + 120) * 1000L) timeUp = true;
        return timeUp;
    }

    public synchronized int reads() { return reads; }

    public synchronized int responders() { return responders.size(); }

    /** The step the owner is in now, "Starting" before the first read. */
    public synchronized String stepName(long nowMs) { advance(nowMs); return startMs < 0 ? "Starting" : cur().name; }

    public synchronized String instruction(long nowMs) { advance(nowMs); return startMs < 0 ? "Get ready." : cur().text; }

    /** Seconds left in the whole run. */
    public synchronized int secondsLeft(long nowMs) {
        if (startMs < 0) return totalSecs();
        advance(nowMs);
        if (idx >= steps.length) return 0;
        int left = (int) Math.max(0, steps[idx].seconds - (nowMs - stepBeginMs) / 1000);
        for (int i = idx + 1; i < steps.length; i++) left += steps[i].seconds;
        return left;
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
        sb.append(idleOnly() ? "# mode: idle only (no blips, no holds)\n" : "# mode: full (idle, blips, hold 2000, hold 3000, idle)\n");
        for (Step s : steps) {
            sb.append(String.format(Locale.US, "# step %s: planned %d s: %s%n", s.name, s.seconds, s.text));
            t += s.seconds;
        }
        sb.append(notes);
        for (Map.Entry<Integer, String> e : knownAs.entrySet())
            sb.append(String.format(Locale.US, "# group 0x%02x = %s%n", e.getKey(), e.getValue()));
        sb.append("t_s,step,group,raw\n").append(rows);
        return sb.toString();
    }
}
