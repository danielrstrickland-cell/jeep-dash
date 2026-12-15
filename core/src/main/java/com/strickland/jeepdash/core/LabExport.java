package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * The Lab's export, to send for decoding: labels, snapshots and the watch log as one CSV ("Jeep lab-yyyyMMdd-HHmmss.csv", vehicle column,
 * kind = label, snapshot or watch) or as JSON with the same content. Named with the vehicle first like every log, so the Logs tab lists
 * it and auto-share picks it up.
 */
public final class LabExport {
    private LabExport() { }

    public static String fileName(Vehicle v, long wallMs, TimeZone tz, String ext) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
        f.setTimeZone(tz);
        return LogNames.named(v, "lab-" + f.format(new Date(wallMs)) + "." + ext);
    }

    public static String csv(Vehicle v, LabWatch watch, List<LabSnapshot> snaps, TimeZone tz) {
        String tag = (v == null ? Vehicle.JEEP : v).logTag();
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        f.setTimeZone(tz);
        StringBuilder sb = new StringBuilder("kind,vehicle,time_ms,time,snapshot,note,key,hex,dec,label\n");
        for (LabWatch.Entry e : watch.entries())
            row(sb, "label", tag, 0, "", "", "", e.source.key(), e.lastData == null ? "" : LabDecode.hex(e.lastData), e.lastData, e.label);
        int n = 0;
        for (LabSnapshot s : snaps) {
            n++;
            for (Map.Entry<String, String> e : s.values().entrySet())
                row(sb, "snapshot", tag, s.wallMs, f.format(new Date(s.wallMs)), "S" + n, s.note, e.getKey(), e.getValue(), Hex.bytes(e.getValue()), labelOf(watch, e.getKey()));
        }
        for (LabWatch.Sample s : watch.log())
            row(sb, "watch", tag, s.wallMs, f.format(new Date(s.wallMs)), "", "", s.key, s.hex, Hex.bytes(s.hex), labelOf(watch, s.key));
        return sb.toString();
    }

    private static String labelOf(LabWatch w, String key) {
        LabSource s = LabSource.parse(key);
        LabWatch.Entry e = s == null ? null : w.entry(s);
        return e == null ? "" : e.label;
    }

    private static void row(StringBuilder sb, String kind, String tag, long ms, String time, String snap, String note, String key, String hex, byte[] data, String label) {
        sb.append(kind).append(',').append(tag).append(',').append(ms).append(',').append(q(time)).append(',').append(snap).append(',').append(q(note))
                .append(',').append(key).append(',').append(hex).append(',').append(data == null || data.length == 0 ? "" : String.valueOf((long) LabDecode.number(data))).append(',').append(q(label)).append('\n');
    }

    /** CSV cell: quoted when it has a comma, quote or line break. */
    static String q(String s) {
        if (s == null) return "";
        return s.indexOf(',') < 0 && s.indexOf('"') < 0 && s.indexOf('\n') < 0 ? s : "\"" + s.replace("\"", "\"\"") + "\"";
    }

    public static String json(Vehicle v, LabWatch watch, List<LabSnapshot> snaps, long wallMs) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("vehicle", (v == null ? Vehicle.JEEP : v).logTag());
        root.put("exported_ms", wallMs);
        List<Object> labels = new ArrayList<>();
        for (LabWatch.Entry e : watch.entries()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", e.source.key());
            m.put("label", e.label);
            m.put("last", e.lastData == null ? "" : LabDecode.hex(e.lastData));
            labels.add(m);
        }
        root.put("labels", labels);
        List<Object> ss = new ArrayList<>();
        for (LabSnapshot s : snaps) ss.add(s.toMap());
        root.put("snapshots", ss);
        List<Object> log = new ArrayList<>();
        for (LabWatch.Sample s : watch.log()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time_ms", s.wallMs);
            m.put("key", s.key);
            m.put("hex", s.hex);
            log.add(m);
        }
        root.put("watch_log", log);
        return Json.write(root);
    }
}
