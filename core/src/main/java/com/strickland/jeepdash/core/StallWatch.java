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
 * updates faster than in the full log), waits until the engine is warm, and when the engine cuts out, dips or the
 * fuel trim jumps it reports an {@link Event} with the likely cause. LinkService keeps a 30 s capture around it.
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
        /** Stopped (under 1 mph) when it happened: turning the key off looks the same, so say so. */
        public final boolean stopped;
        Event(long atMs, String trigger, Cause cause, String detail, boolean stopped) {
            this.atMs = atMs; this.trigger = trigger; this.cause = cause; this.detail = detail; this.stopped = stopped;
        }
        /** For the capture file name: stallwatch-crank etc. */
        public String reason() { return "stallwatch-" + cause.name().toLowerCase(Locale.US) + (stopped ? "-stopped" : ""); }
    }

    public static final double WARM_F = 170, RPM_DROP = 300, RPM_LOW = 200, RUN_RPM = 400, LOW_VOLTS = 12.0;
    public static final double DIP_VOLTS = 0.8, TRIM_JUMP = 15, MAP_DRIFT = 8;
    public static final long WINDOW_MS = 6000, DROP_WITHIN_MS = 1000, COOLDOWN_MS = 60000;

    private static final class S {
        final long t; final double rpm, batt, map, stft, speed;
        S(long t, double rpm, double batt, double map, double stft, double speed) { this.t = t; this.rpm = rpm; this.batt = batt; this.map = map; this.stft = stft; this.speed = speed; }
    }

    private final ArrayDeque<S> hist = new ArrayDeque<>();
    private boolean armed, ranSinceArmed;
    private long lastRpmAt = Long.MIN_VALUE, lastEventMs = Long.MIN_VALUE / 2;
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
        lastRpmAt = rpmAt;
        Double coolant = v.get("coolant", now);
        if (coolant != null && coolant >= WARM_F) armed = true;
        else if (coolant != null && coolant < WARM_F - 10) armed = false;
        Double batt = v.get("batt_v", now), map = v.get("map_kpa", now), stft = v.get("stft", now), spd = v.get("speed", now);
        S s = new S(rpmAt, rpm, batt == null ? Double.NaN : batt, map == null ? Double.NaN : map,
                stft == null ? Double.NaN : stft, spd == null ? Double.NaN : spd);
        hist.addLast(s);
        while (hist.size() > 1 && s.t - hist.peekFirst().t > WINDOW_MS) hist.removeFirst();
        if (rpm >= RUN_RPM) ranSinceArmed = true;
        if (!armed || !ranSinceArmed || s.t - lastEventMs < COOLDOWN_MS) return null;

        String trigger = null;
        double maxRpm1s = 0, maxRpmAll = 0;
        for (S h : hist) {
            maxRpmAll = Math.max(maxRpmAll, h.rpm);
            if (s.t - h.t <= DROP_WITHIN_MS) maxRpm1s = Math.max(maxRpm1s, h.rpm);
        }
        if (maxRpm1s >= RUN_RPM && rpm <= maxRpm1s - RPM_DROP) trigger = "rpm dropped " + Math.round(maxRpm1s - rpm);
        else if (rpm < RPM_LOW && maxRpmAll >= RUN_RPM) trigger = "engine stopped";
        else if (!Double.isNaN(s.batt) && s.batt < LOW_VOLTS && rpm >= RUN_RPM) trigger = String.format(Locale.US, "volts %.1f", s.batt);
        else if (trimJump(s) >= TRIM_JUMP) trigger = "fuel trim jumped";
        if (trigger == null) return null;
        lastEventMs = s.t;
        last = classify(s, trigger);
        return last;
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
        double maxSpeed = 0;
        for (S h : hist) if (!Double.isNaN(h.speed)) maxSpeed = Math.max(maxSpeed, h.speed);
        return new Event(now.t, trigger, c, detail, maxSpeed < 1);
    }
}
