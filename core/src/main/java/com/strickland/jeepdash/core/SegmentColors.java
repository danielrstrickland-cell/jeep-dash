package com.strickland.jeepdash.core;

/** What a colored drive line can be colored by, the value ranges, and the color buckets (so each metric has one legend). */
public final class SegmentColors {
    private SegmentColors() { }

    public static final int BUCKETS = 16;
    public static final String NO_DATA = "#6b7280";

    public enum Metric {
        SPEED("Speed", "speed", "mph", 0, 70, false),
        COOLANT("Coolant", "coolant", "F", 180, 220, false),
        FUEL_TRIM("Fuel trim", "stft", "%", -15, 15, true),
        MISFIRES("Misfires", "misfire_cyls", "cyl", 0, 4, false),
        GRADE("Grade", null, "%", -15, 15, true),
        RPM("RPM", "rpm", "rpm", 800, 4000, false);

        public final String label, column, unit;
        public final double lo, hi;
        /** Centered on zero (a trim or a grade): the middle bucket is the green one. */
        public final boolean centered;

        Metric(String label, String column, String unit, double lo, double hi, boolean centered) {
            this.label = label; this.column = column; this.unit = unit; this.lo = lo; this.hi = hi; this.centered = centered;
        }

        /** Three labels under the legend gradient: low, middle and high end. */
        public String[] legend() {
            double mid = (lo + hi) / 2;
            return new String[]{fmt(lo), fmt(mid), fmt(hi) + (this == MISFIRES ? "+" : "")};
        }

        private String fmt(double v) {
            String s = v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.US, "%.1f", v);
            return (centered && v > 0 ? "+" : "") + s + (unit.equals("%") || unit.equals("F") ? unit : "");
        }
    }

    /** 0 .. BUCKETS-1 for a value, or -1 for no reading. */
    public static int bucket(Metric m, double v) {
        if (Double.isNaN(v)) return -1;
        double f = (v - m.lo) / (m.hi - m.lo);
        int b = (int) Math.floor(Math.max(0, Math.min(1, f)) * BUCKETS);
        return Math.min(BUCKETS - 1, b);
    }

    private static final int[][] STOPS = {{58, 160, 255}, {61, 220, 132}, {242, 208, 59}, {255, 138, 30}, {255, 59, 48}};

    /** Blue, green, yellow, orange, red; misfires go from green only (0 is fine). */
    public static String color(Metric m, int bucket) {
        if (bucket < 0) return NO_DATA;
        double f = (bucket + 0.5) / BUCKETS;
        if (m == Metric.MISFIRES) f = 0.25 + 0.75 * f;               // no blue: nothing is "cold" about a misfire count
        return rgb(f);
    }

    /** The colour at a position along the legend (0..1), for drawing the gradient bar. */
    public static String rgb(double f) {
        f = Math.max(0, Math.min(1, f)) * (STOPS.length - 1);
        int i = Math.min(STOPS.length - 2, (int) f);
        double t = f - i;
        int[] a = STOPS[i], b = STOPS[i + 1];
        return String.format("#%02x%02x%02x", Math.round(a[0] + (b[0] - a[0]) * t), Math.round(a[1] + (b[1] - a[1]) * t), Math.round(a[2] + (b[2] - a[2]) * t));
    }

    /** Colour for one value; the gray for no reading. */
    public static String colorFor(Metric m, double v) { return color(m, bucket(m, v)); }
}
