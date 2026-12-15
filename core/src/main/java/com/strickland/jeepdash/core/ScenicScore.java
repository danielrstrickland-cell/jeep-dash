package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Judges a routed candidate drive from real route statistics ({@link ScenicStats}) and the route line. A drive with a dead end, a private
 * road, a closed gate, or dirt when dirt is off is rejected outright, whatever else it has. The rest is a plain weighted sum with the
 * numbers named below, so the order Dan sees can be explained: more road by the water and under trees, fewer traffic lights per mile,
 * little retracing, near the time asked for, few drawbridges when asked, no motorway, and a nudge from his thumbs.
 */
public final class ScenicScore {
    private ScenicScore() { }

    public static final double W_WATER = 55, W_FOREST = 35, W_TOWN = 18, W_LIGHTS = 12, W_REPEAT = 60, W_TIME = 60, W_FAST = 25,
            BRIDGE_NORMAL = 2, BRIDGE_FEWER = 12, DEST_PER_100M = 8, DEST_CAP = 60;

    public static final class Options {
        public boolean dirtOk, fewerDrawbridges;
        public Options(boolean dirtOk, boolean fewerDrawbridges) { this.dirtOk = dirtOk; this.fewerDrawbridges = fewerDrawbridges; }
    }

    public static final class Result {
        public final boolean rejected;
        /** Why it was thrown out ("a dead end", "a private road", ...), or "". */
        public final String rejectReason;
        public final double score, minutes, miles, repeatShare;
        /** "64% by the water · 5 lights · 1 drawbridge". */
        public final String reason;

        Result(boolean rejected, String rejectReason, double score, double minutes, double miles, double repeatShare, String reason) {
            this.rejected = rejected; this.rejectReason = rejectReason; this.score = score; this.minutes = minutes; this.miles = miles;
            this.repeatShare = repeatShare; this.reason = reason;
        }

        /** The same result with the score moved by d (the thumbs for the roads, known only after the street names are). */
        public Result plus(double d) { return new Result(rejected, rejectReason, score + d, minutes, miles, repeatShare, reason); }
    }

    /** The reasons a drive may not be offered at all; empty when it is fine. */
    public static List<String> rejects(ScenicStats st, boolean dirtOk) {
        List<String> r = new ArrayList<>();
        if (st.noexitM > 0 || st.noexitNodes > 0) r.add("a dead end");
        if (st.privateM > 0) r.add("a private road");
        if (st.gateNodes > 0) r.add("a gate");
        if (!dirtOk && st.unpavedM > 0) r.add("dirt road");
        return r;
    }

    /**
     * route may be null (the repeat check is then skipped, honestly 0). durationS is the router's time, or NaN to estimate from the length.
     * driveIds and roadNames feed the feedback nudge (either may be null).
     */
    public static Result score(ScenicStats st, NavRoute route, double durationS, int targetMinutes, Options o, ScenicFeedback fb,
                               Collection<String> driveIds, Collection<String> roadNames, String note) {
        double miles = st.totalM / 1609.344;
        double secs = Double.isNaN(durationS) || durationS <= 0 ? st.totalM / ScenicLoop.AVG_MPS : durationS;
        double minutes = secs / 60;
        List<String> bad = rejects(st, o.dirtOk);
        if (!bad.isEmpty()) return new Result(true, String.join(", ", bad), -1000, minutes, miles, 0, "rejected: " + String.join(", ", bad));
        double repeat = route == null ? 0 : repeatShare(route);
        double timeErr = targetMinutes <= 0 ? 0 : Math.abs(minutes - targetMinutes) / targetMinutes;
        double s = W_WATER * st.waterShare() + W_FOREST * st.forestShare() - W_TOWN * st.townShare() - W_LIGHTS * st.lightsPerMile()
                - W_REPEAT * repeat - W_TIME * Math.min(1, timeErr) - W_FAST * st.fastRoadShare()
                - st.movableBridges * (o.fewerDrawbridges ? BRIDGE_FEWER : BRIDGE_NORMAL)
                - Math.min(DEST_CAP, st.destinationM / 100 * DEST_PER_100M);
        if (fb != null) s += fb.nudge(driveIds, roadNames);
        return new Result(false, "", s, minutes, miles, repeat, reason(st, o, note));
    }

    /** The one line under a card: scenery share, lights, drawbridges, dirt, and the saved drive it uses. */
    public static String reason(ScenicStats st, Options o, String note) {
        List<String> p = new ArrayList<>();
        int water = pct(st.waterShare()), trees = pct(st.forestShare()), any = pct(st.scenicShare());
        if (water >= 15 && water >= trees) p.add(water + "% by the water");
        else if (trees >= 15) p.add(trees + "% trees and parks");
        else p.add(any + "% scenic");
        if (st.lights == 0) p.add("no lights");
        else p.add(st.lights + (st.lights == 1 ? " light" : " lights"));
        if (st.movableBridges > 0) p.add(st.movableBridges + (st.movableBridges == 1 ? " drawbridge" : " drawbridges"));
        if (o.dirtOk && st.unpavedM >= 160) p.add(String.format(Locale.US, "%.1f mi dirt", st.unpavedM / 1609.344));
        if (st.lights <= 2 && st.lightsPerMile() < 0.15 && st.totalM > 3000) p.add("fewest stops");
        if (note != null && !note.isEmpty()) p.add(note);
        return String.join(" · ", p);
    }

    private static int pct(double share) { return (int) Math.round(share * 100); }

    /**
     * The share of the route that goes over road it already used: sampled every 30 m into 35 m cells, a sample counts when its cell or a
     * neighbour was visited more than 300 m of driving earlier (a loop that crosses itself at a junction hardly counts; an out-and-back counts half).
     */
    public static double repeatShare(NavRoute r) {
        double total = r.totalM();
        if (total < 600) return 0;
        double cell = 35, step = 30;
        double mLat = 111194.9, mLon = 111194.9 * Math.cos(Math.toRadians(r.lat[0]));
        Map<Long, Double> seen = new HashMap<>();
        int samples = 0, repeats = 0;
        for (double m = 0; m <= total; m += step) {
            double[] p = r.pointAt(m);
            long cx = (long) Math.floor(p[1] * mLon / cell), cy = (long) Math.floor(p[0] * mLat / cell);
            samples++;
            boolean again = false;
            for (long dx = -1; dx <= 1 && !again; dx++)
                for (long dy = -1; dy <= 1; dy++) {
                    Double at = seen.get(key(cx + dx, cy + dy));
                    if (at != null && m - at > 300) { again = true; break; }
                }
            if (again) repeats++;
            seen.putIfAbsent(key(cx, cy), m);
        }
        return samples == 0 ? 0 : (double) repeats / samples;
    }

    private static long key(long x, long y) { return x * 4_000_003L + y; }

    /** The named roads of a route and the metres on each, in order of first use (a step's street runs until the next step). Empty when the map named none. */
    public static Map<String, Double> roadMetres(NavRoute r) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (int i = 0; i < r.steps.size(); i++) {
            NavRoute.Step s = r.steps.get(i);
            if (s.street == null || s.street.isEmpty()) continue;
            double end = i + 1 < r.steps.size() ? r.steps.get(i + 1).atM : r.totalM();
            out.merge(s.street, Math.max(0, end - s.atM), Double::sum);
        }
        return out;
    }
}
