package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * "REC all values" on the Jeep Center's Live data tab: one CSV row a second with every value on the tab, named
 * "Jeep diag-yyyyMMdd-HHmmss.csv" (vehicle first, like every log, so auto-share picks it up). Columns: time_ms, time, vehicle,
 * mark (the text of a MARK pressed in that second, else empty), then one column per value id; spec flags are in "flags" at the end
 * (ids with a "!" in that second). A value with no current reading is an empty cell.
 */
public final class CenterRec {
    private final Vehicle vehicle;
    private final List<CenterRows.Row> rows;
    private final SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    private int written;

    public CenterRec(Vehicle vehicle, List<CenterRows.Row> rows, TimeZone tz) {
        this.vehicle = vehicle == null ? Vehicle.JEEP : vehicle;
        this.rows = new ArrayList<>(rows);
        time.setTimeZone(tz);
    }

    /** "Jeep diag-20261215-093000.csv". */
    public static String fileName(Vehicle v, long wallMs, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        f.setTimeZone(tz);
        return LogNames.named(v, "diag-" + f.format(new Date(wallMs)) + ".csv");
    }

    public String header() {
        StringBuilder sb = new StringBuilder("time_ms,time,vehicle,mark");
        for (CenterRows.Row r : rows) sb.append(',').append(csv(r.id));
        return sb.append(",flags\n").toString();
    }

    /** One row; {@code mark} is null when no MARK was pressed. */
    public String row(long wallMs, LiveValues v, long nowMs, String mark) {
        StringBuilder sb = new StringBuilder();
        sb.append(wallMs).append(',').append(time.format(new Date(wallMs))).append(',').append(vehicle.logTag()).append(',')
                .append(mark == null ? "" : csv(mark));
        StringBuilder flags = new StringBuilder();
        for (CenterRows.Row r : rows) {
            sb.append(',');
            String t = value(r, v, nowMs);
            if (t != null) sb.append(csv(t));
            String f = CenterRows.cell(r, v, nowMs).flag;
            if (Specs.CHECK.equals(f)) flags.append(flags.length() > 0 ? " " : "").append(r.id);
        }
        written++;
        return sb.append(',').append(csv(flags.toString())).append('\n').toString();
    }

    public int rowsWritten() { return written; }

    /** The cell text for a row, or null when there is no current reading. */
    static String value(CenterRows.Row r, LiveValues v, long now) {
        if (r.kind == CenterRows.Kind.MISFIRES) return CenterRows.misfires(v, now);
        Double x = v.get(r.id, now);
        if (x == null) return null;
        if (r.kind == CenterRows.Kind.BINARY) return String.valueOf(x.intValue());
        if (x == Math.rint(x) && Math.abs(x) < 1e12) return String.valueOf(x.longValue());
        return String.format(Locale.US, "%.4f", x);
    }

    static String csv(String s) {
        if (s.indexOf(',') < 0 && s.indexOf('"') < 0 && s.indexOf('\n') < 0) return s;
        return '"' + s.replace("\"", "\"\"") + '"';
    }
}
