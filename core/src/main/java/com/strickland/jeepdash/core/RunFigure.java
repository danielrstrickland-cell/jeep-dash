package com.strickland.jeepdash.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The big result of one saved power run or brake test, read from the "# power run: ..." / "# brake test: ..." first line the
 * app writes at the top of those CSV files (PowerRun.Result.csv, BrakeTest.Result.csv), or from the distance and duration in a trail log's GPX metadata. Null when the line is not there or
 * has no figure, so the Reports screen then shows only the file's date and size.
 */
public final class RunFigure {
    /** {@code big} is the headline ("9.80 s", "168 ft"), {@code small} the line under it. */
    public final String big, small;
    /** What the run was, when the file says: "20-60 mph" for a power run, "from 61 mph" for a brake test, else null. */
    public final String label;
    private RunFigure(String big, String small, String label) { this.big = big; this.small = small; this.label = label; }

    private static final Pattern RANGE = Pattern.compile("range ([0-9.]+)-([0-9.]+) mph");
    private static final Pattern TRAIL = Pattern.compile("distance_m=([0-9.]+); duration_s=([0-9]+)");
    private static final double M_PER_MI = 1609.344;

    private static final Pattern POWER = Pattern.compile("^#\\s*power run:.*?peak ([0-9.]+) whp at ([0-9.]+) mph.*?,\\s*([0-9.]+) s\\b");
    private static final Pattern BRAKE = Pattern.compile("^#\\s*brake test:\\s*from ([0-9.]+) mph, peak ([0-9.]+) g.*?,\\s*([0-9.]+) ft, ([0-9.]+) s\\b");

    /** "1:05 h" style length: "42 min", "1 h 05 min", "50 s". */
    static String span(long secs) {
        if (secs < 60) return secs + " s";
        long m = Math.round(secs / 60.0);
        return m >= 60 ? (m / 60) + " h " + String.format(Locale.US, "%02d", m % 60) + " min" : m + " min";
    }

    /**
     * The figure for a file of this kind from the start of the file (its first line for a power run or brake test; the first
     * few hundred characters for a trail log's GPX metadata), or null.
     */
    public static RunFigure parse(CenterLogs.Kind kind, String head) {
        if (head == null) return null;
        String l = head.trim();
        int nl = l.indexOf('\n');
        if (kind != CenterLogs.Kind.TRAIL && nl >= 0) l = l.substring(0, nl).trim();
        try {
            if (kind == CenterLogs.Kind.TRAIL) {
                Matcher m = TRAIL.matcher(l);
                if (!m.find()) return null;
                double mi = Double.parseDouble(m.group(1)) / M_PER_MI;
                return new RunFigure(String.format(Locale.US, mi < 10 ? "%.1f mi" : "%.0f mi", mi), span(Long.parseLong(m.group(2))), null);
            }
            if (kind == CenterLogs.Kind.POWER) {
                Matcher m = POWER.matcher(l);
                if (!m.find()) return null;
                Matcher r = RANGE.matcher(l);
                String range = r.find() ? String.format(Locale.US, "%.0f-%.0f mph", Double.parseDouble(r.group(1)), Double.parseDouble(r.group(2))) : null;
                return new RunFigure(String.format(Locale.US, "%.1f s", Double.parseDouble(m.group(3))),
                        String.format(Locale.US, "peak %.0f whp at %.0f mph", Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))), range);
            }
            if (kind == CenterLogs.Kind.BRAKE) {
                Matcher m = BRAKE.matcher(l);
                if (!m.find()) return null;
                return new RunFigure(String.format(Locale.US, "%.0f ft", Double.parseDouble(m.group(3))),
                        String.format(Locale.US, "%.2f g peak from %.0f mph", Double.parseDouble(m.group(2)), Double.parseDouble(m.group(1))),
                        String.format(Locale.US, "from %.0f mph", Double.parseDouble(m.group(1))));
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }
}
