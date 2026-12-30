package com.strickland.jeepdash.core;

/**
 * The scale of the 5.9's fuel trims. Its program multiplies fuel by 1 + count/384 (docs/ram-live.md), so a count is 100/384 = 0.26 %.
 * Up to dash-403 the dash showed 0.196 % a count, about 25 % too small. Readings are right from here on; what was saved before is put
 * right when it is read back:
 * <ul>
 * <li>Single readings (drive logs, captures): {@link #reading}. An old one is a whole number of 0.196 steps, which no right one is
 * (checked for every count), so the number itself says whether it needs putting right. The files are never changed.</li>
 * <li>Averages (drive reports, trim map, normals, code snapshots): each store marks its text with the new scale when it is written; text
 * without the mark is converted as it is read. {@link #oldText} tells the two apart, so the original can be kept first.</li>
 * </ul>
 * Either way, converting something twice changes nothing the second time.
 */
public final class TrimScale {
    private TrimScale() { }

    /** Percent of fuel per count, and what the dash used to show. */
    public static final double PCT = 100 / 384.0, OLD_PCT = 0.196;
    /** An old figure times this is the right one. */
    public static final double FIX = PCT / OLD_PCT;
    /** The closest a right reading comes to an old step is 0.0007 (other than zero, the same in both). */
    private static final double NEAR = 0.0002;
    /** The right-scale mark in the stores. */
    static final String CELLS_MARK = "scale 2", REPORT_MARK = "j2";
    /** Where the originals stay: the same setting name with this on the end. */
    public static final String KEPT = "_before_trim_fix";

    /** A signed count as percent. */
    public static double pct(int count) { return (byte) count * PCT; }

    /** The ids whose logged readings can be on the old scale. */
    public static boolean is(String id) { return "stft".equals(id) || "ltft".equals(id); }

    /** A logged trim on the right scale: an old one converted, any other as it is. */
    public static double reading(double x) {
        long n = Math.round(x / OLD_PCT);
        return n != 0 && Math.abs(n) <= 128 && Math.abs(x - n * OLD_PCT) < NEAR ? n * PCT : x;
    }

    /** An average kept on the old scale, on the right one (NaN stays NaN). */
    static double average(double x) { return x * FIX; }

    /** True for stored text (any of the four stores) that holds trims on the old scale. */
    public static boolean oldText(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.startsWith("j,") || s.contains("\nj,") || s.startsWith("normal-readings 1 " + Vehicle.JEEP.id + "\n")
                || s.startsWith("code-snapshots 1") || Character.isDigit(s.charAt(0));
    }
}
