package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tells a stall from a key-off. Every time the engine speed falls from running to stopped it watches what happens
 * next and gives one {@link Event}: a stall (the engine computer stayed on and the engine was started again, or it
 * stopped while the Jeep was moving), a key-off (the engine computer went quiet and the engine stayed off), or
 * unclear (the computer went quiet and the engine was started again soon after: a stall followed by a key cycle and
 * a short deliberate stop look the same; or it stopped while still rolling slowly and was not restarted). Only reads the engine speed and road speed the dash already has.
 * Worked out from the Dec 16 2026 drive log (5:54 PM unclear, 6:00 PM stall, 6:01 PM key-off). Not thread safe.
 */
public final class EngineStop {
    public enum Kind {
        STALL("Stall"), KEY_OFF("Key off"), UNCLEAR("Unclear");
        public final String label;
        Kind(String label) { this.label = label; }
    }

    /** Running is at or over RUN_RPM; stopped is under STOP_RPM within FALL_MS of the last running reading. */
    public static final double RUN_RPM = 400, STOP_RPM = 200;
    public static final long FALL_MS = 3000;
    /** A lone low reading followed by running again inside this is a bad read, not a stop (a restart needs cranking). */
    public static final long GLITCH_MS = 1500;
    /** With no restart, the call is made this long after the stop (just inside the 30 s the capture keeps going). */
    public static final long JUDGE_MS = 28_000;
    /** Stopping at or over this road speed is never a key-off. */
    public static final double MOVING_MPH = 5;
    /** Stopping between this and MOVING_MPH with no restart could be either: stalled rolling to a stop, or the key turned early. */
    public static final double ROLLING_MPH = 1;
    /** How many stops are kept. */
    public static final int KEEP = 30;

    public static final class Event {
        /** When engine speed fell: the readings' clock, and the tablet's wall clock. */
        public final long atMs, wallMs;
        public final Kind kind;
        /** Engine speed just before and road speed at the stop (NaN = not read). */
        public final double rpmBefore, mph;
        /** Seconds from the stop to running again, NaN when it was not restarted before the call was made. */
        public final double restartS;
        /** The engine computer stopped answering after the stop. */
        public final boolean computerQuiet;
        /** The driver's own answer for an unclear stop (see {@link #answered}). */
        public final boolean byDriver;

        public Event(long atMs, long wallMs, Kind kind, double rpmBefore, double mph, double restartS, boolean computerQuiet, boolean byDriver) {
            this.atMs = atMs; this.wallMs = wallMs; this.kind = kind; this.rpmBefore = rpmBefore; this.mph = mph;
            this.restartS = restartS; this.computerQuiet = computerQuiet; this.byDriver = byDriver;
        }

        /** Why it was called that, in a few words. */
        public String why() {
            String re = Double.isNaN(restartS) ? "not restarted" : "restarted in " + Math.round(restartS) + " s";
            if (byDriver) return re + ", your answer";
            switch (kind) {
                case STALL:
                    if (!Double.isNaN(mph) && mph >= MOVING_MPH) return "stopped at " + Math.round(mph) + " mph, " + re;
                    return re + ", engine computer stayed on";
                case KEY_OFF: return "engine computer went quiet, " + re;
                default:
                    if (Double.isNaN(restartS) && !Double.isNaN(mph) && mph >= ROLLING_MPH) return "still rolling at " + Math.round(mph) + " mph, " + re;
                    return computerQuiet ? "key was cycled, " + re : "link lost before it was clear";
            }
        }

        /** "Stall: restarted in 4 s, engine computer stayed on". */
        public String words() { return kind.label + ": " + why(); }

        /** The capture's reason (its file name): stall, key-off, or engine-stopped when unclear. */
        public String reason() { return kind == Kind.STALL ? "stall" : kind == Kind.KEY_OFF ? "key-off" : "engine-stopped"; }

        /** The same stop with the driver's answer: it stalled, or the key was turned off. */
        public Event answered(boolean stalled) {
            return new Event(atMs, wallMs, stalled ? Kind.STALL : Kind.KEY_OFF, rpmBefore, mph, restartS, computerQuiet, true);
        }

        private static String n(double v) { return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.1f", v); }
        private static double d(String s) { return "-".equals(s) ? Double.NaN : Double.parseDouble(s); }

        public String line() {
            return "s," + wallMs + "," + kind.name() + "," + n(rpmBefore) + "," + n(mph) + "," + n(restartS) + "," + (computerQuiet ? 1 : 0) + "," + (byDriver ? 1 : 0);
        }

        /** A stored line back, or null when it is not one. */
        public static Event parse(String line) {
            try {
                String[] f = line.trim().split(",");
                if (f.length != 8 || !f[0].equals("s")) return null;
                return new Event(0, Long.parseLong(f[1]), Kind.valueOf(f[2]), d(f[3]), d(f[4]), d(f[5]), f[6].equals("1"), f[7].equals("1"));
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    // ---------------- storage: one stop per line, newest first ----------------

    public static List<Event> parseAll(String text) {
        List<Event> out = new ArrayList<>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            Event e = Event.parse(l);
            if (e != null) out.add(e);
        }
        return out;
    }

    private static String text(List<Event> all) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(KEEP, all.size()); i++) sb.append(all.get(i).line()).append('\n');
        return sb.toString();
    }

    /** The stored text after adding a stop: newest first, trimmed to {@link #KEEP}. */
    public static String add(String stored, Event e) {
        List<Event> all = parseAll(stored);
        all.add(0, e);
        return text(all);
    }

    /** The stored text after the driver answers the stop that happened at wallMs. */
    public static String answer(String stored, long wallMs, boolean stalled) {
        List<Event> all = parseAll(stored);
        for (int i = 0; i < all.size(); i++) if (all.get(i).wallMs == wallMs) all.set(i, all.get(i).answered(stalled));
        return text(all);
    }

    /** The stops between two wall-clock times, newest first. */
    public static List<Event> between(List<Event> all, long fromWallMs, long toWallMs) {
        List<Event> out = new ArrayList<>();
        for (Event e : all) if (e.wallMs >= fromWallMs && e.wallMs <= toWallMs) out.add(e);
        return out;
    }

    public static int count(List<Event> all, Kind k) {
        int n = 0;
        for (Event e : all) if (e.kind == k) n++;
        return n;
    }

    // ---------------- watching ----------------

    private long lastRpmAt = Long.MIN_VALUE, ranAt = -1;
    private double ranRpm = Double.NaN, ranMph = Double.NaN;
    // a stop being watched
    private boolean stopped, quiet;
    private long stopAt, stopWall;
    private double stopRpm, stopMph;
    private int lowReads;

    /** A stop is being watched and has no call yet. */
    public boolean pending() { return stopped; }

    /** True on the call that first sees the engine stop (the moment to start a capture). */
    public boolean justStopped() { return justStopped; }
    private boolean justStopped;

    /** Feed with the live readings a few times a second or more. */
    public Event step(LiveValues v, long nowMs, long wallMs) {
        Double rpm = v.get("rpm", nowMs);
        Long at = v.timeOf("rpm");
        boolean fresh = rpm != null && at != null && at != lastRpmAt;
        if (fresh) lastRpmAt = at;
        return step(nowMs, wallMs, fresh ? rpm : null, rpm == null, v.get("speed", nowMs));
    }

    /**
     * One look. rpm is a new engine speed reading or null when there is none this time; silent is true when the
     * engine computer has not given an engine speed lately (its reading went stale); mph may be null.
     */
    public Event step(long nowMs, long wallMs, Double rpm, boolean silent, Double mph) {
        justStopped = false;
        if (!stopped) {
            if (rpm == null) return null;
            if (rpm >= RUN_RPM) {
                ranAt = nowMs;
                ranRpm = rpm;
                ranMph = mph == null ? Double.NaN : mph;
            } else if (rpm < STOP_RPM && ranAt >= 0 && nowMs - ranAt <= FALL_MS) {
                stopped = true;
                justStopped = true;
                quiet = false;
                stopAt = nowMs;
                stopWall = wallMs;
                stopRpm = ranRpm;
                stopMph = ranMph;
                lowReads = 1;
                ranAt = -1;
            }
            return null;
        }
        if (silent) quiet = true;
        if (rpm != null && rpm >= RUN_RPM) {
            stopped = false;
            ranAt = nowMs;
            ranRpm = rpm;
            ranMph = mph == null ? Double.NaN : mph;
            if (lowReads <= 1 && !quiet && nowMs - stopAt <= GLITCH_MS) return null;       // one bad read
            return call((nowMs - stopAt) / 1000.0);
        }
        if (rpm != null) lowReads++;
        if (nowMs - stopAt >= JUDGE_MS) {
            stopped = false;
            return call(Double.NaN);
        }
        return null;
    }

    /** The link went away or the drive ended: makes the call now for a stop still being watched, else null. */
    public Event finish() {
        if (!stopped) return null;
        stopped = false;
        return call(Double.NaN);
    }

    private Event call(double restartS) {
        Kind k;
        if (!Double.isNaN(stopMph) && stopMph >= MOVING_MPH) k = Kind.STALL;
        else if (!quiet) k = Double.isNaN(restartS) ? Kind.UNCLEAR : Kind.STALL;
        else k = Double.isNaN(restartS) ? Kind.KEY_OFF : Kind.UNCLEAR;
        // not restarted and the computer still answering: a stall left sitting with the key on, if it was watched long enough
        if (k == Kind.UNCLEAR && !quiet && Double.isNaN(restartS) && lowReads >= 10) k = Kind.STALL;
        if (k == Kind.KEY_OFF && !Double.isNaN(stopMph) && stopMph >= ROLLING_MPH) k = Kind.UNCLEAR;
        return new Event(stopAt, stopWall, k, stopRpm, stopMph, restartS, quiet, false);
    }

    /** How long a stall stays on the Kindle board. */
    public static final long ALERT_MS = 12L * 3600_000L;

    /**
     * The newest stall or unclear stop in the last {@link #ALERT_MS} for the Kindle board, as board lines; null when
     * there is none (a key-off, or one the driver corrected to a key-off, never shows). {@code at} formats a time of day.
     */
    public static List<String> boardAlert(List<Event> newestFirst, long nowMs, java.util.function.LongFunction<String> at) {
        for (Event e : newestFirst) {
            if (nowMs - e.wallMs > ALERT_MS) break;
            if (e.kind == Kind.KEY_OFF) continue;
            List<String> l = new ArrayList<>();
            l.add((e.kind == Kind.STALL ? "Stalled at " : "Engine stopped at ") + at.apply(e.wallMs));
            l.add(e.why());
            return l;
        }
        return null;
    }

    /**
     * The saved capture for a stop: a file whose name is a capture of that call ("end stall", "end key off" or "end engine
     * stopped") written within two and a half minutes after the stop (the capture keeps 30 s after it), the one closest to
     * 32 s after. Null when none is found.
     */
    public static CenterLogs.Entry captureFor(List<CenterLogs.Entry> files, Event e) {
        String key = "end " + LogNames.reasonWords(e.reason());
        CenterLogs.Entry best = null;
        long bestGap = Long.MAX_VALUE;
        for (CenterLogs.Entry f : files) {
            if (!f.name.toLowerCase(Locale.US).contains(key)) continue;
            long d = f.timeMs - e.wallMs;
            if (d < -5000 || d > 150_000) continue;
            long gap = Math.abs(d - 32_000);
            if (gap < bestGap) { bestGap = gap; best = f; }
        }
        return best;
    }
}
