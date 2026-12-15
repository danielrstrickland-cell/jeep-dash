package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * Posted speed limits from the routing data's own way tags (OpenStreetMap "maxspeed", ODbL; the OpenMapTiles vector tiles carry none). A limit
 * is only known on a computed route and only where a mapper tagged it; elsewhere nothing is shown, never a guess.
 *
 * BRouter stores maxspeed in buckets (its lookups.dat lists them: "60 65 35_mph 35mph 40_mph 40mph" is one value) and hands back the bucket's first
 * name, so a way posted 35 mph and one posted 40 mph both read "60". Where a bucket holds two posted values it is shown as a range ("35-40") and the
 * over-limit warning uses the higher one, so it never warns against a limit that might be too low.
 */
public final class SpeedLimit {
    private SpeedLimit() { }

    public static final long OVER_MS = 4000;

    /** The buckets exactly as lookups.dat lists them: aliases, then the {low, high} mph they stand for. */
    private static final String[][] ALIASES = {
            {"50", "55", "56", "30_mph", "30mph"}, {"30", "35", "20_mph", "20mph"}, {"10", "15", "5", "6", "8", "5_mph", "6_mph"},
            {"20", "25", "10_mph", "10mph", "15_mph", "15mph"}, {"40", "45", "25_mph", "25mph"}, {"60", "65", "35_mph", "35mph", "40_mph", "40mph"},
            {"70", "75", "45_mph", "45mph"}, {"80", "85", "50_mph", "50mph"}, {"90", "95", "55_mph", "55mph"}, {"100", "60_mph", "60mph", "65_mph", "65mph"},
            {"110", "70_mph", "70mph"}, {"120", "75_mph", "75mph"}, {"130", "80_mph", "79_mph"}};
    private static final double[][] MPH = {{30, 30}, {20, 20}, {5, 8}, {10, 15}, {25, 25}, {35, 40}, {45, 45}, {50, 50}, {55, 55}, {60, 65}, {70, 70}, {75, 75}, {79, 80}};

    /** A maxspeed tag value as {lowMph, highMph}, or null for none, unknown, walk, signals, urban, rural. Plain numbers are km/h (OSM's rule), "NN mph" exact. */
    public static double[] parse(String v) {
        if (v == null) return null;
        String s = v.trim().toLowerCase(Locale.US).replace(' ', '_');
        if (s.isEmpty()) return null;
        for (int i = 0; i < ALIASES.length; i++) for (String a : ALIASES[i]) if (a.equals(s)) {
            // a named mph value is exact; a bucket's own first name stands for the whole bucket
            if (a.endsWith("mph")) { double m = Double.parseDouble(a.replace("_mph", "").replace("mph", "")); return new double[]{m, m}; }
            return MPH[i].clone();
        }
        if (s.endsWith("mph")) {
            try { double m = Double.parseDouble(s.replace("_mph", "").replace("mph", "")); if (m > 0 && m <= 100) return new double[]{m, m}; } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    /** "35-40", "45", or "" for none. */
    public static String text(double lo, double hi) {
        if (Double.isNaN(hi)) return "";
        return lo == hi ? String.valueOf(Math.round(hi)) : Math.round(lo) + "-" + Math.round(hi);
    }

    /** Per route node limits: lo[i], hi[i] belong to the way arriving at node i (NaN where no tag). */
    public static final class Track {
        public final double[] lo, hi;
        public Track(double[] lo, double[] hi) { this.lo = lo; this.hi = hi; }

        /** The limit for the segment the Jeep is on (seg = NavTracker.segment()): the way into the next node, else the last known one behind. {lo, hi} or null. */
        public double[] at(int seg) {
            if (lo == null || lo.length == 0) return null;
            for (int i = Math.min(Math.max(seg + 1, 0), lo.length - 1); i >= 0; i--) if (!Double.isNaN(hi[i])) return new double[]{lo[i], hi[i]};
            return null;
        }

        /** Two legs end to end (node 0 of the second leg is the last of the first). */
        public static Track join(Track a, Track b) {
            if (a == null || b == null) return null;
            double[] l = new double[a.lo.length + b.lo.length - 1], h = new double[l.length];
            System.arraycopy(a.lo, 0, l, 0, a.lo.length);
            System.arraycopy(b.lo, 1, l, a.lo.length, b.lo.length - 1);
            System.arraycopy(a.hi, 0, h, 0, a.hi.length);
            System.arraycopy(b.hi, 1, h, a.hi.length, b.hi.length - 1);
            return new Track(l, h);
        }
    }

    /** Over-limit state: true once the speed (mph) has been above the higher limit plus the margin for OVER_MS. NaN speed or limit resets it. */
    public static final class Watch {
        private long overSince = -1;
        public boolean update(long nowMs, double mph, double limitHigh, double marginMph) {
            if (Double.isNaN(mph) || Double.isNaN(limitHigh) || mph <= limitHigh + marginMph) { overSince = -1; return false; }
            if (overSince < 0) overSince = nowMs;
            return nowMs - overSince >= OVER_MS;
        }
    }
}
