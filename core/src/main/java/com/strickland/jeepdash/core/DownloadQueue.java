package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The persisted job list of the shared download service. Pure text in, text out: the app keeps the text in one file
 * (filesDir/downloads/queue.txt). Jobs run one at a time in the order added; the first entry is the current one. A job's own
 * place is kept by the job; this list only says which jobs are waiting and whether the owner wants them running (so the
 * service is started again after the process died, or after Android's daily limit, when the app is next opened).
 *
 * File form: first line "v1 want=0|1", then one line per entry: kind TAB id TAB wifiOnly(0|1) TAB title (tabs and newlines in
 * the title are escaped).
 */
public final class DownloadQueue {
    /** What is needed to rebuild a job: its kind picks the factory, the id is the job's identity. */
    public static final class Entry {
        public final String kind, id, title;
        public final boolean wifiOnly;

        public Entry(String kind, String id, String title, boolean wifiOnly) {
            this.kind = kind; this.id = id; this.title = title; this.wifiOnly = wifiOnly;
        }

        @Override public String toString() { return kind + ":" + id; }
    }

    private final List<Entry> entries = new ArrayList<>();
    private boolean want;

    public synchronized boolean wantRunning() { return want; }

    public synchronized void setWantRunning(boolean w) { want = w; }

    public synchronized int size() { return entries.size(); }

    public synchronized boolean isEmpty() { return entries.isEmpty(); }

    public synchronized boolean has(String id) { return indexOf(id) >= 0; }

    private int indexOf(String id) {
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).id.equals(id)) return i;
        return -1;
    }

    /** Adds a job at the back; false (nothing changes) when a job with that id is already queued. */
    public synchronized boolean add(Entry e) {
        if (e == null || e.id == null || e.id.isEmpty() || indexOf(e.id) >= 0) return false;
        entries.add(e);
        return true;
    }

    /** The job to run now (the oldest), or null. */
    public synchronized Entry current() { return entries.isEmpty() ? null : entries.get(0); }

    /** The jobs behind the current one, in order. */
    public synchronized List<Entry> waiting() {
        return entries.size() <= 1 ? new ArrayList<>() : new ArrayList<>(entries.subList(1, entries.size()));
    }

    public synchronized List<Entry> all() { return new ArrayList<>(entries); }

    /** A job is finished or cancelled: drops it; true when it was queued. */
    public synchronized boolean remove(String id) {
        int i = indexOf(id);
        if (i < 0) return false;
        entries.remove(i);
        return true;
    }

    public synchronized void clear() { entries.clear(); }

    /** True when the owner wants downloads running, jobs are waiting and nothing is running: start the service. */
    public synchronized boolean shouldRestart(boolean serviceRunning) { return want && !serviceRunning && !entries.isEmpty(); }

    // ---------------- text form ----------------

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", ""); }

    private static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else b.append(c);
        }
        return b.toString();
    }

    public synchronized String serialize() {
        StringBuilder b = new StringBuilder("v1 want=").append(want ? 1 : 0).append('\n');
        for (Entry e : entries)
            b.append(esc(e.kind)).append('\t').append(esc(e.id)).append('\t').append(e.wifiOnly ? 1 : 0).append('\t').append(esc(e.title)).append('\n');
        return b.toString();
    }

    /** Reads the text form; an empty, missing or damaged text gives an empty list, a damaged line is skipped. */
    public static DownloadQueue parse(String text) {
        DownloadQueue q = new DownloadQueue();
        if (text == null) return q;
        String[] lines = text.split("\n");
        if (lines.length == 0 || !lines[0].startsWith("v1 ")) return q;
        q.want = lines[0].contains("want=1");
        for (int i = 1; i < lines.length; i++) {
            String[] p = lines[i].split("\t", -1);
            if (p.length != 4 || p[0].isEmpty() || p[1].isEmpty()) continue;
            q.add(new Entry(unesc(p[0]), unesc(p[1]), unesc(p[3]), !"0".equals(p[2])));
        }
        return q;
    }
}
