package com.strickland.jeepdash.core;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Overheat guard (Jeep only, reads only). Watches the coolant and warns once per event when it passes
 * {@link #HOT_F}, or when it climbs faster than {@link #CLIMB_F_PER_MIN} once above {@link #CLIMB_FROM_F} while the
 * Jeep idles or is stopped (the sign of a fan that is not running: the fan fuse blew once and the engine reached
 * 253F rising about 12F a minute at idle). Also warns when the transmission temperature passes
 * {@link #TRANS_F}; that reading's scaling is unverified (see {@link Catalog#TRANS_TEMP}).
 * Each warning is raised once and is armed again only after the reading has dropped well clear of it, so it does
 * not nag. The link service's ticker calls {@link #sample}; the dash shows {@link #line} while a warning stands.
 */
public final class OverheatGuard {
    public static final double HOT_F = 225, CLIMB_FROM_F = 200, CLIMB_F_PER_MIN = 6, TRANS_F = 240;
    /** A warning is armed again once the reading is this far below its mark. */
    public static final double REARM_BELOW_F = 10;
    /** A reading must hold over its mark this long before it counts (one odd byte is not an overheat). */
    public static final long HOLD_MS = 3000;
    /** The rise is measured over up to this long, and needs at least {@link #MIN_SPAN_MS} of readings. */
    public static final long WINDOW_MS = 60_000, MIN_SPAN_MS = 30_000;
    /** At or under this road speed (mph) and under {@link #IDLE_RPM} the Jeep counts as idling or stopped. */
    public static final double STOPPED_MPH = 3, IDLE_RPM = 1500;

    public enum Kind { HOT, CLIMBING, TRANS }

    public static final class Alert {
        public final Kind kind;
        public final String message;
        Alert(Kind kind, String message) { this.kind = kind; this.message = message; }
    }

    private static final class S {
        final long t; final double f;
        S(long t, double f) { this.t = t; this.f = f; }
    }

    private final ArrayDeque<S> hist = new ArrayDeque<>();
    private long lastCoolantAt = Long.MIN_VALUE;
    private long hotSince = -1, transSince = -1;
    private boolean hotRaised, climbRaised, transRaised;
    private String line = "";

    /** What to read: the coolant, and road speed and engine speed to tell idling (trans temp only if it is shown). */
    public static Set<String> withInputs(Set<String> ids) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("coolant");
        out.add("speed");
        out.add("rpm");
        return out;
    }

    /** The warning that stands right now ("" when none): the dash shows it as its notice line. */
    public synchronized String line() { return line; }

    /** Call about once a second with the latest readings; returns a warning when a new one just began. */
    public synchronized Alert sample(LiveValues v, long now) {
        Alert out = null;
        StringBuilder standing = new StringBuilder();
        Double coolant = v.get("coolant", now);
        Long at = v.timeOf("coolant");
        if (coolant == null || at == null) {
            hist.clear();
            hotSince = -1;
            lastCoolantAt = Long.MIN_VALUE;
        } else {
            if (at != lastCoolantAt) {
                lastCoolantAt = at;
                hist.addLast(new S(at, coolant));
                while (hist.size() > 1 && at - hist.peekFirst().t > WINDOW_MS) hist.removeFirst();
            }
            Double mph = v.get("speed", now), rpm = v.get("rpm", now);
            boolean idling = rpm != null && rpm < IDLE_RPM && (mph == null || mph <= STOPPED_MPH);

            if (coolant >= HOT_F) {
                if (hotSince < 0) hotSince = now;
                if (!hotRaised && now - hotSince >= HOLD_MS) {
                    hotRaised = true;
                    out = new Alert(Kind.HOT, String.format(Locale.US,
                            "ENGINE HOT: coolant %.0fF. Pull over and let it cool; check the fan.", coolant));
                }
            } else {
                hotSince = -1;
                if (coolant < HOT_F - REARM_BELOW_F) hotRaised = false;
            }
            if (hotRaised) standing.append(String.format(Locale.US, "Engine hot: coolant %.0fF", coolant));

            double rate = climbRate();
            boolean climbing = idling && coolant > CLIMB_FROM_F && rate > CLIMB_F_PER_MIN;
            if (climbing && !climbRaised) {
                climbRaised = true;
                if (out == null) out = new Alert(Kind.CLIMBING, String.format(Locale.US,
                        "Coolant climbing fast (%.0fF a minute at %.0fF): is the fan running?", rate, coolant));
            } else if (!idling || coolant <= CLIMB_FROM_F - 5 || (!Double.isNaN(rate) && rate < CLIMB_F_PER_MIN / 2)) {
                climbRaised = false;
            }
            if (climbRaised && standing.length() == 0)
                standing.append(String.format(Locale.US, "Coolant climbing fast: is the fan running? (%.0fF)", coolant));
        }

        Double trans = v.get(Catalog.TRANS_TEMP, now);
        if (trans != null && trans >= TRANS_F) {
            if (transSince < 0) transSince = now;
            if (!transRaised && now - transSince >= HOLD_MS) {
                transRaised = true;
                if (out == null) out = new Alert(Kind.TRANS, String.format(Locale.US,
                        "Transmission hot: %.0fF. Ease off or stop and let it cool.", trans));
            }
        } else {
            transSince = -1;
            if (trans == null || trans < TRANS_F - REARM_BELOW_F) transRaised = false;
        }
        if (transRaised && trans != null && standing.length() == 0)
            standing.append(String.format(Locale.US, "Transmission hot: %.0fF", trans));

        line = standing.toString();
        return out;
    }

    /** Degrees F a minute over the readings kept; NaN until they span {@link #MIN_SPAN_MS}, or if the window began cool. */
    private double climbRate() {
        if (hist.size() < 2) return Double.NaN;
        S first = hist.peekFirst(), last = hist.peekLast();
        long span = last.t - first.t;
        if (span < MIN_SPAN_MS) return Double.NaN;
        if (first.f < CLIMB_FROM_F - 5) return Double.NaN;      // still warming up, not a fan failure
        return (last.f - first.f) * 60_000.0 / span;
    }
}
