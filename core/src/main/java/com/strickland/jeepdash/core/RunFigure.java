package com.strickland.jeepdash.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The big result of one saved power run or brake test, read from the "# power run: ..." / "# brake test: ..." first line the
 * app writes at the top of those CSV files (PowerRun.Result.csv, BrakeTest.Result.csv). Null when the line is not there or
 * has no figure, so the Reports screen then shows only the file's date and size.
 */
public final class RunFigure {
    /** {@code big} is the headline ("9.80 s", "168 ft"), {@code small} the line under it. */
    public final String big, small;
    private RunFigure(String big, String small) { this.big = big; this.small = small; }

    private static final Pattern POWER = Pattern.compile("^#\\s*power run:.*?peak ([0-9.]+) whp at ([0-9.]+) mph.*?,\\s*([0-9.]+) s\\b");
    private static final Pattern BRAKE = Pattern.compile("^#\\s*brake test:\\s*from ([0-9.]+) mph, peak ([0-9.]+) g.*?,\\s*([0-9.]+) ft, ([0-9.]+) s\\b");

    /** The figure for a file of this kind from its first line, or null. */
    public static RunFigure parse(CenterLogs.Kind kind, String firstLine) {
        if (firstLine == null) return null;
        String l = firstLine.trim();
        try {
            if (kind == CenterLogs.Kind.POWER) {
                Matcher m = POWER.matcher(l);
                if (!m.find()) return null;
                return new RunFigure(String.format(Locale.US, "%.1f s", Double.parseDouble(m.group(3))),
                        String.format(Locale.US, "peak %.0f whp at %.0f mph", Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))));
            }
            if (kind == CenterLogs.Kind.BRAKE) {
                Matcher m = BRAKE.matcher(l);
                if (!m.find()) return null;
                return new RunFigure(String.format(Locale.US, "%.0f ft", Double.parseDouble(m.group(3))),
                        String.format(Locale.US, "%.2f g peak from %.0f mph", Double.parseDouble(m.group(2)), Double.parseDouble(m.group(1))));
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }
}
