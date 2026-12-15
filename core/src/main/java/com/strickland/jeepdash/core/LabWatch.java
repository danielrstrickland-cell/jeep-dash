package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Lab tab's watch list: up to {@link #MAX} sources, each with the owner's free-text guess at what it is, its last reading, a short
 * history for a sparkline, and a log of every reading for the export. The sources and labels are saved ({@link #save}); the
 * readings are not. Used from the screen thread only.
 */
public final class LabWatch {
    public static final int MAX = 16, POINTS = 40, LOG_MAX = 5000;
    private static final String BLOCKS = "▁▂▃▄▅▆▇█";

    public static final class Entry {
        public final LabSource source;
        public String label = "";
        public byte[] lastData;
        public long lastAtMs;
        final ArrayList<Double> history = new ArrayList<>();
        Entry(LabSource s) { source = s; }
    }

    /** One reading in the log. */
    public static final class Sample {
        public final long wallMs;
        public final String key, hex;
        Sample(long wallMs, String key, String hex) { this.wallMs = wallMs; this.key = key; this.hex = hex; }
    }

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    private final ArrayList<Sample> log = new ArrayList<>();

    public List<Entry> entries() { return new ArrayList<>(entries.values()); }

    public List<LabSource> sources() {
        List<LabSource> out = new ArrayList<>();
        for (Entry e : entries.values()) out.add(e.source);
        return out;
    }

    public boolean contains(LabSource s) { return entries.containsKey(s.key()); }

    /** False when the list is full or the source is already on it. */
    public boolean add(LabSource s) {
        if (entries.size() >= MAX || entries.containsKey(s.key())) return false;
        entries.put(s.key(), new Entry(s));
        return true;
    }

    public void remove(LabSource s) { entries.remove(s.key()); }

    public void setLabel(LabSource s, String text) {
        Entry e = entries.get(s.key());
        if (e != null) e.label = text == null ? "" : text.trim().replace('\n', ' ');
    }

    public Entry entry(LabSource s) { return entries.get(s.key()); }

    /** Takes an answer from {@link LabQueue#drain}; ignored when the source is no longer watched or nothing usable came back. */
    public void record(LabQueue.Result r, long wallMs) {
        Entry e = entries.get(r.source.key());
        if (e == null || r.data == null) return;
        e.lastData = r.data;
        e.lastAtMs = r.atMs;
        e.history.add(LabDecode.number(r.data));
        while (e.history.size() > POINTS) e.history.remove(0);
        log.add(new Sample(wallMs, r.source.key(), LabDecode.hex(r.data)));
        while (log.size() > LOG_MAX) log.remove(0);
    }

    public List<Sample> log() { return new ArrayList<>(log); }

    public void clearLog() { log.clear(); }

    /** The last readings as block characters scaled to their own range: "▁▁▃▇▇▃". Flat history draws the middle line. */
    public String sparkline(LabSource s, int width) {
        Entry e = entries.get(s.key());
        if (e == null || e.history.isEmpty()) return "";
        List<Double> h = e.history.subList(Math.max(0, e.history.size() - width), e.history.size());
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double d : h) { lo = Math.min(lo, d); hi = Math.max(hi, d); }
        StringBuilder sb = new StringBuilder();
        for (double d : h) sb.append(hi - lo < 1e-9 ? BLOCKS.charAt(3) : BLOCKS.charAt((int) Math.round((d - lo) / (hi - lo) * (BLOCKS.length() - 1))));
        return sb.toString();
    }

    /** Sources and labels as JSON text, for a preference. */
    public String save() {
        List<Object> l = new ArrayList<>();
        for (Entry e : entries.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", e.source.key());
            m.put("label", e.label);
            l.add(m);
        }
        return Json.write(l);
    }

    /** What {@link #save} wrote; an empty list for nothing or text that cannot be read. */
    public static LabWatch load(String text) {
        LabWatch w = new LabWatch();
        if (text == null || text.isEmpty()) return w;
        try {
            Object o = Json.parse(text);
            if (!(o instanceof List)) return w;
            for (Object x : (List<?>) o) {
                if (!(x instanceof Map)) continue;
                LabSource s = LabSource.parse(String.valueOf(((Map<?, ?>) x).get("key")));
                if (s == null || !w.add(s)) continue;
                Object lab = ((Map<?, ?>) x).get("label");
                w.setLabel(s, lab == null ? "" : String.valueOf(lab));
            }
        } catch (RuntimeException ignored) {
            // a damaged preference gives an empty list
        }
        return w;
    }
}
