package com.strickland.jeepdash.core;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Hot stall watch. Only reads: while it is on the dash asks the engine computer for just {@link #IDS} (so each
 * updates faster than in the full log), waits until the engine is warm, and reports an {@link Event} with the likely
 * cause when the engine nearly dies and catches itself, the volts drop or the fuel trim jumps. LinkService keeps a
 * 30 s capture around it. A full stop is left to {@link EngineStop}, which can tell a stall from a key-off; this only
 * hands it the likely cause ({@link #causeOfStop}).
 * <p>
 * A big RPM drop alone means nothing: every upshift, converter lockup and lifted pedal drops 300 or more in a second
 * (nearly all of the 119 captures saved Dec 17 to 27 2026 were those). They all land at or above idle speed, and a
 * dying engine goes below it, so that is what is watched for.
 */
public final class StallWatch {
    public static final List<String> IDS = Collections.unmodifiableList(Arrays.asList(
            "rpm", "batt_v", "map_kpa", "throttle", "spark", "stft", "ltft", "coolant", "iat", "iac", "speed"));

    public enum Cause {
        CRANK("Crank sensor", "RPM fell while the battery volts and fuel readings stayed steady"),
        BATTERY("Battery cables", "battery volts dipped first"),
        FUEL("Fuel", "fuel trim or manifold pressure moved before RPM fell"),
        UNCLEAR("Unclear", "no one reading stands out");
        public final String label, why;
        Cause(String label, String why) { this.label = label; this.why = why; }
    }

    public static final class Event {
        public final long atMs;
        public final String trigger;
        public final Cause cause;
        public final String detail;
        Event(long atMs, String trigger, Cause cause, String detail) {
            this.atMs = atMs; this.trigger = trigger; this.cause = cause; this.detail = detail;
        }
        /** "Likely Crank sensor: RPM fell while ...", for messages. */
        public String likely() { return (cause == Cause.UNCLEAR ? "Cause unclear: " : "Likely " + cause.label + ": ") + cause.why + "."; }
        /** For the capture file name: stallwatch-crank etc. */
        public String reason() { return "stallwatch-" + cause.name().toLowerCase(Locale.US); }
    }

    public static final double WARM_F = 170, RPM_DROP = 300, RPM_LOW = 200, RUN_RPM = 400, LOW_VOLTS = 12.0;
    /** Warm idle is 670 to 750 and dips to about 555 coming to a stop: under NEAR_RPM the engine is nearly dead. */
    public static final double NEAR_RPM = 500;
    /** A fall of RPM_DROP inside FALL_MS counts a little higher up, as long as it ends below idle. */
    public static final double BELOW_IDLE_RPM = 550;
    public static final long FALL_MS = 2500;
    /** Low this long without stopping or catching itself is reported anyway. */
    public static final long STRUGGLE_MS = 3000;
    /** The starter pulls the volts and RPM down: nothing counts until the engine has run this long. */
    public static final long SETTLE_MS = 5000;
    public static final double DIP_VOLTS = 0.8, TRIM_JUMP = 15, MAP_DRIFT = 8;
    public static final long WINDOW_MS = 6000, COOLDOWN_MS = 60000;

    private static final class S {
        final long t; final double rpm, batt, map, stft;
        S(long t, double rpm, double batt, double map, double stft) { this.t = t; this.rpm = rpm; this.batt = batt; this.map = map; this.stft = stft; }
    }

    private final ArrayDeque<S> hist = new ArrayDeque<>();
    private boolean armed;
    private long runSince = -1;             // running without a stop since then, -1 = not running
    private Event low;                      // a fall below idle whose ending is not known yet
    private double lowRpm;
    private Event stop;                     // the last fall that ended in a stop
    private long lastRpmAt = Long.MIN_VALUE / 2, lastEventMs = Long.MIN_VALUE / 2;
    private Event last;

    public static Set<String> idSet() { return new LinkedHashSet<>(IDS); }

    /** Armed once the coolant is warm and the engine has been running. */
    public boolean armed() { return armed; }
    public boolean warm() { return armed; }
    public Event last() { return last; }

    /** Call about ten times a second with the latest readings; returns an Event when something just happened. */
    public synchronized Event sample(LiveValues v, long now) {
        Long rpmAt = v.timeOf("rpm");
        Double rpm = v.get("rpm", now);
        if (rpm == null || rpmAt == null) return null;
        if (rpmAt == lastRpmAt) return null;            // no new engine speed reading yet
        if (rpmAt - lastRpmAt > LiveValues.STALE_MS) { low = null; runSince = -1; hist.clear(); }     // the computer went quiet: start over
        lastRpmAt = rpmAt;
        Double coolant = v.get("coolant", now);
        if (coolant != null && coolant >= WARM_F) armed = true;
        else if (coolant != null && coolant < WARM_F - 10) armed = false;
        Double batt = v.get("batt_v", now), map = v.get("map_kpa", now), stft = v.get("stft", now);
        S s = new S(rpmAt, rpm, batt == null ? Double.NaN : batt, map == null ? Double.NaN : map,
                stft == null ? Double.NaN : stft);
        hist.addLast(s);
        while (hist.size() > 1 && s.t - hist.peekFirst().t > WINDOW_MS) hist.removeFirst();
        if (rpm < RPM_LOW) {                            // stopped, or one bad read: EngineStop's to judge
            if (armed && settled(s.t)) stop = low != null ? low : classify(s, "engine stopped");
            low = null;
            runSince = -1;
            return null;
        }
        if (runSince < 0 && rpm >= RUN_RPM) runSince = s.t;
        if (!armed || !settled(s.t)) return null;

        if (low != null) {
            lowRpm = Math.min(lowRpm, rpm);
            if (rpm < BELOW_IDLE_RPM && s.t - low.atMs < STRUGGLE_MS) return null;
            Event e = new Event(low.atMs, "nearly stalled: RPM fell to " + Math.round(lowRpm), low.cause, low.detail);
            low = null;
            return report(e, s.t);
        }
        double peak = 0;
        for (S h : hist) if (s.t - h.t <= FALL_MS) peak = Math.max(peak, h.rpm);
        if (rpm < NEAR_RPM || rpm < BELOW_IDLE_RPM && rpm <= peak - RPM_DROP) {
            low = classify(s, "RPM fell");
            lowRpm = rpm;
            return null;                                // a stop looks the same so far: wait for the next readings
        }
        if (!Double.isNaN(s.batt) && s.batt < LOW_VOLTS)
            return report(classify(s, String.format(Locale.US, "volts %.1f", s.batt)), s.t);
        if (trimJump(s) >= TRIM_JUMP) return report(classify(s, "fuel trim jumped"), s.t);
        return null;
    }

    private boolean settled(long t) { return runSince >= 0 && t - runSince >= SETTLE_MS; }

    private Event report(Event e, long t) {
        if (t - lastEventMs < COOLDOWN_MS) return null;
        lastEventMs = t;
        last = e;
        return e;
    }

    /** The likely cause of an engine stop EngineStop called a stall, or null when this watch did not see it (off, or cold). */
    public synchronized Event causeOfStop(long stopMs) {
        if (stop == null || Math.abs(stopMs - stop.atMs) > STRUGGLE_MS + FALL_MS) return null;
        last = stop;
        return stop;
    }

    private double trimJump(S s) {
        if (Double.isNaN(s.stft)) return 0;
        double worst = 0;
        for (S h : hist) if (s.t - h.t <= 3000 && !Double.isNaN(h.stft)) worst = Math.max(worst, Math.abs(s.stft - h.stft));
        return worst;
    }

    private Event classify(S now, String trigger) {
        // find the moment RPM started to fall: the last sample still within 300 of the window's peak
        double peak = 0;
        for (S h : hist) peak = Math.max(peak, h.rpm);
        long fallAt = now.t;
        for (S h : hist) if (h.rpm >= peak - 100) fallAt = h.t;     // last near-peak sample
        double battBase = Double.NaN, mapBase = Double.NaN, stftBase = Double.NaN;
        double battMin = Double.NaN, trimSwing = 0, mapSwing = 0;
        for (S h : hist) {
            if (h.t > fallAt - 500 && h.t <= fallAt + 500 || h.t <= fallAt) {   // up to the start of the fall
                if (Double.isNaN(battBase) && !Double.isNaN(h.batt)) battBase = h.batt;
                if (Double.isNaN(mapBase) && !Double.isNaN(h.map)) mapBase = h.map;
                if (Double.isNaN(stftBase) && !Double.isNaN(h.stft)) stftBase = h.stft;
            }
        }
        double battPeak = Double.NaN;
        for (S h : hist) {
            if (!Double.isNaN(h.batt) && h.t <= now.t) {
                battPeak = Double.isNaN(battPeak) ? h.batt : Math.max(battPeak, h.batt);
                if (h.t >= fallAt - 1500) battMin = Double.isNaN(battMin) ? h.batt : Math.min(battMin, h.batt);
            }
            if (h.t <= fallAt + 300) {
                if (!Double.isNaN(h.stft) && !Double.isNaN(stftBase)) trimSwing = Math.max(trimSwing, Math.abs(h.stft - stftBase));
                if (!Double.isNaN(h.map) && !Double.isNaN(mapBase)) mapSwing = Math.max(mapSwing, Math.abs(h.map - mapBase));
            }
        }
        double dip = Double.isNaN(battPeak) || Double.isNaN(battMin) ? 0 : battPeak - battMin;
        boolean lowVolts = !Double.isNaN(now.batt) && now.batt < LOW_VOLTS && now.rpm >= RUN_RPM;
        boolean rpmFell = peak - now.rpm >= RPM_DROP;
        Cause c;
        String detail;
        if (dip >= DIP_VOLTS || lowVolts) {
            c = Cause.BATTERY;
            detail = String.format(Locale.US, "volts dipped %.1f V", dip);
        } else if (trimSwing >= TRIM_JUMP || mapSwing >= MAP_DRIFT) {
            c = Cause.FUEL;
            detail = String.format(Locale.US, "short trim moved %.0f, manifold moved %.0f kPa first", trimSwing, mapSwing);
        } else if (rpmFell) {
            c = Cause.CRANK;
            detail = String.format(Locale.US, "RPM %.0f to %.0f, volts steady (dip %.1f V)", peak, now.rpm, dip);
        } else {
            c = Cause.UNCLEAR;
            detail = "";
        }
        return new Event(now.t, trigger, c, detail);
    }
}
