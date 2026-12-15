package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * The Jeep's trouble-code history: each time the codes are read, every code on the list gets its first-seen and
 * last-seen time and a count of the reads it appeared in. Clearing codes does not touch it. Times are wall-clock
 * milliseconds. Saved as plain text ({@link #toText}, {@link #parse}) so the app keeps it in its preferences.
 */
public final class CodeHistory {
    private static final String HEADER = "code-history 1";
    /** The newest codes kept; older ones (by last seen) are dropped beyond this. */
    static final int MAX_CODES = 200;

    public static final class Entry {
        public final int code;
        public final long firstMs;
        public long lastMs;
        public int reads;
        Entry(int code, long firstMs, long lastMs, int reads) { this.code = code; this.firstMs = firstMs; this.lastMs = lastMs; this.reads = reads; }
    }

    private final Map<Integer, Entry> byCode = new LinkedHashMap<>();

    /** One read of the stored codes (a code listed twice counts once). Null or empty changes nothing. */
    public synchronized void record(Collection<Integer> codes, long wallMs) {
        if (codes == null) return;
        for (int code : new java.util.LinkedHashSet<>(codes)) {
            Entry e = byCode.get(code);
            if (e == null) byCode.put(code, new Entry(code, wallMs, wallMs, 1));
            else { e.lastMs = Math.max(e.lastMs, wallMs); e.reads++; }
        }
        if (byCode.size() > MAX_CODES) {
            List<Entry> all = entries();
            for (int i = MAX_CODES; i < all.size(); i++) byCode.remove(all.get(i).code);
        }
    }

    /** Most recently seen first. */
    public synchronized List<Entry> entries() {
        List<Entry> l = new ArrayList<>();
        for (Entry e : byCode.values()) l.add(new Entry(e.code, e.firstMs, e.lastMs, e.reads));
        l.sort((a, b) -> Long.compare(b.lastMs, a.lastMs));
        return l;
    }

    /** How many different codes were seen in a read at or after this wall-clock time. */
    public synchronized int seenSince(long sinceMs) {
        int n = 0;
        for (Entry e : byCode.values()) if (e.lastMs >= sinceMs) n++;
        return n;
    }

    public synchronized boolean isEmpty() { return byCode.isEmpty(); }

    /** The History section's lines: the code, first and last seen, and how many reads it was in. */
    public synchronized List<String> lines(TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("EEE MMM d h:mma", Locale.US);
        f.setTimeZone(tz);
        List<String> out = new ArrayList<>();
        for (Entry e : entries()) {
            out.add(CodeText.listing(java.util.Collections.singletonList(e.code)) + "\n   first " + f.format(new Date(e.firstMs))
                    + ", last " + f.format(new Date(e.lastMs)) + ", in " + e.reads + (e.reads == 1 ? " read" : " reads"));
        }
        return out;
    }

    public synchronized String toText() {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (Entry e : byCode.values())
            sb.append(e.code).append(' ').append(e.firstMs).append(' ').append(e.lastMs).append(' ').append(e.reads).append('\n');
        return sb.toString();
    }

    /** Reads what {@link #toText} wrote; anything unreadable gives an empty history rather than an error. */
    public static CodeHistory parse(String text) {
        CodeHistory h = new CodeHistory();
        if (text == null) return h;
        String[] lines = text.split("\n");
        if (lines.length == 0 || !lines[0].trim().equals(HEADER)) return h;
        for (int i = 1; i < lines.length; i++) {
            String[] p = lines[i].trim().split(" ");
            if (p.length != 4) continue;
            try {
                int code = Integer.parseInt(p[0]);
                h.byCode.put(code, new Entry(code, Long.parseLong(p[1]), Long.parseLong(p[2]), Integer.parseInt(p[3])));
            } catch (NumberFormatException ignored) {
                // skip a damaged line
            }
        }
        return h;
    }
}
