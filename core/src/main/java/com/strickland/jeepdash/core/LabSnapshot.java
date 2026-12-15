package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * A frozen set of readings with the owner's note ("brake pressed", "A/C on"): the watch list's latest values, or a full F4 sweep
 * ({@link ValueScan#singlePass}). Two snapshots are compared with {@link #diff}, which is how a switch bit or a counter gets
 * decoded: change one thing, take another snapshot, see which byte moved.
 */
public final class LabSnapshot {
    public static final int KEEP = 30;

    public final long wallMs;
    public final String note, origin;
    private final LinkedHashMap<String, String> values = new LinkedHashMap<>();    // source key -> data hex ("3e" or "3e 1a")

    public LabSnapshot(long wallMs, String note, String origin) {
        this.wallMs = wallMs;
        this.note = note == null ? "" : note.trim().replace('\n', ' ');
        this.origin = origin == null ? "" : origin;
    }

    public void put(LabSource s, byte[] data) { if (data != null && data.length > 0) values.put(s.key(), Hex.str(data)); }

    public Map<String, String> values() { return java.util.Collections.unmodifiableMap(values); }

    public int size() { return values.size(); }

    /** The watch list's latest readings. */
    public static LabSnapshot fromWatch(LabWatch w, long wallMs, String note) {
        LabSnapshot s = new LabSnapshot(wallMs, note, "watch");
        for (LabWatch.Entry e : w.entries()) s.put(e.source, e.lastData);
        return s;
    }

    /** A finished (or stopped) sweep: every F4 id that answered, from the given pass (0 = the first). */
    public static LabSnapshot fromScan(ValueScan scan, int pass, long wallMs, String note) {
        LabSnapshot s = new LabSnapshot(wallMs, note, "sweep");
        for (int id = ValueScan.FIRST_ID; id <= Protocols.LAST_F4_ID; id++) {
            String hex = scan.answerHex(id, pass);
            if (hex == null) continue;
            LabSource src = LabSource.of(LabSource.Kind.F4, id);
            s.put(src, LabDecode.data(src, Hex.bytes(hex)));
        }
        return s;
    }

    /** One value that differs between two snapshots; a or b is null when the other has it alone. */
    public static final class Change {
        public final String key, a, b;
        Change(String key, String a, String b) { this.key = key; this.a = a; this.b = b; }

        /** Which bytes differ (for a one-sided change, all of them). */
        public boolean[] changedBytes() {
            String[] x = a == null ? new String[0] : a.split(" "), y = b == null ? new String[0] : b.split(" ");
            boolean[] out = new boolean[Math.max(x.length, y.length)];
            for (int i = 0; i < out.length; i++) out[i] = i >= x.length || i >= y.length || !x[i].equals(y[i]);
            return out;
        }

        /** Bits that flipped in the first changed byte of a one-byte value, "bit 6, bit 0", or "". */
        public String bitsText() {
            if (a == null || b == null || a.length() != 2 || b.length() != 2) return "";
            int x = Integer.parseInt(a, 16) ^ Integer.parseInt(b, 16);
            StringBuilder sb = new StringBuilder();
            for (int bit = 7; bit >= 0; bit--) if ((x & (1 << bit)) != 0) sb.append(sb.length() > 0 ? ", " : "").append("bit ").append(bit);
            return sb.toString();
        }

        /** "F4:3E  1A -> [5A]  bit 6": changed bytes in square brackets. */
        public String text() {
            boolean[] ch = changedBytes();
            String bits = bitsText();
            return String.format(Locale.US, "%-9s %s -> %s%s", key, mark(a, ch), mark(b, ch), bits.isEmpty() ? "" : "  " + bits);
        }

        private static String mark(String hex, boolean[] ch) {
            if (hex == null) return "(none)";
            String[] p = hex.split(" ");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < p.length; i++) sb.append(i > 0 ? " " : "").append(i < ch.length && ch[i] ? "[" + p[i].toUpperCase(Locale.US) + "]" : p[i].toUpperCase(Locale.US));
            return sb.toString();
        }
    }

    /** Everything that differs between {@code a} and {@code b}, by key (F4 first, then 14, 1A, 22, RAM, flash; each in address order). */
    public static List<Change> diff(LabSnapshot a, LabSnapshot b) {
        TreeSet<String> keys = new TreeSet<>(LabSnapshot::compareKeys);
        keys.addAll(a.values.keySet());
        keys.addAll(b.values.keySet());
        List<Change> out = new ArrayList<>();
        for (String k : keys) {
            String x = a.values.get(k), y = b.values.get(k);
            if (x == null || y == null || !x.equals(y)) out.add(new Change(k, x, y));
        }
        return out;
    }

    private static int compareKeys(String p, String q) {
        LabSource a = LabSource.parse(p), b = LabSource.parse(q);
        if (a == null || b == null) return p.compareTo(q);
        int c = Integer.compare(a.kind.ordinal(), b.kind.ordinal());
        return c != 0 ? c : Integer.compare(a.addr, b.addr);
    }

    /** One line for a list: "12:30:05  brake pressed  (watch, 6 values)". */
    public String line(java.util.TimeZone tz) {
        return LogNames.when(wallMs, tz) + "  " + (note.isEmpty() ? "(no note)" : note) + "  (" + origin + ", " + values.size() + " values)";
    }

    // ---------------- saved form ----------------

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time_ms", wallMs);
        m.put("note", note);
        m.put("origin", origin);
        m.put("values", new LinkedHashMap<String, Object>(values));
        return m;
    }

    public static String saveAll(List<LabSnapshot> l) {
        List<Object> out = new ArrayList<>();
        for (LabSnapshot s : l.subList(Math.max(0, l.size() - KEEP), l.size())) out.add(s.toMap());
        return Json.write(out);
    }

    public static List<LabSnapshot> loadAll(String text) {
        List<LabSnapshot> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        try {
            Object o = Json.parse(text);
            if (!(o instanceof List)) return out;
            for (Object x : (List<?>) o) {
                if (!(x instanceof Map)) continue;
                Map<?, ?> m = (Map<?, ?>) x;
                Object t = m.get("time_ms"), vals = m.get("values");
                LabSnapshot s = new LabSnapshot(t instanceof Number ? ((Number) t).longValue() : 0, String.valueOf(m.get("note") == null ? "" : m.get("note")),
                        String.valueOf(m.get("origin") == null ? "" : m.get("origin")));
                if (vals instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) vals).entrySet())
                    if (LabSource.parse(String.valueOf(e.getKey())) != null) s.values.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                out.add(s);
            }
        } catch (RuntimeException ignored) {
            // damaged preference: what was read stays
        }
        return out;
    }
}
