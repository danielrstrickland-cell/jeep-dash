package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The persisted job list of the shared download service and its scheduling rules. Pure text in, text out: the app keeps the text
 * in one file (filesDir/downloads/queue.txt).
 *
 * Lanes: every job belongs to a lane by what it talks to ({@link #laneOf}): the charm.li manual, the map areas (OpenFreeMap tiles,
 * USGS and county imagery, public land, FWC, wetlands and water, the search index), the BRouter routing data, the Butler voice
 * model. Inside a lane jobs run one at a time in queue order; the lanes run side by side, so a long manual download never holds up
 * a map. A job that is paused, failed or waiting for a network does not hold up the other lanes (and {@link #next} prefers a job
 * that can run now over one that would only wait). Each lane keeps its own politeness limits inside its jobs (charm.li 2 at a time
 * and 2 requests a second, OpenFreeMap 4, USGS 3, county 2).
 *
 * "Paused all" is the {@code want} flag (want = false): nothing is eligible until it is switched on again. A job can also be paused
 * on its own, or carry a failure reason (stays in the list until retried or cancelled). Finished and cancelled jobs go to a short
 * "recent" list. A job's own place is kept by the job; this list says which jobs exist, in what order, and what the owner asked.
 *
 * File form: first line "v2 want=0|1", then lines "E" TAB kind TAB id TAB wifiOnly TAB paused TAB title TAB failure TAB done TAB total
 * TAB bytes TAB bytesTotal (an entry) and "H" TAB id TAB title TAB endedMs TAB result TAB detail (a recent one); strings are escaped.
 * The older form (v1: kind TAB id TAB wifiOnly TAB title) still reads.
 */
public final class DownloadQueue {
    public static final String LANE_MANUAL = "manual", LANE_MAPS = "maps", LANE_ROUTING = "routing", LANE_VOICE = "voice", LANE_ADDRESS = "address", LANE_OTHER = "other";
    /** Jobs at least this big (bytes) ask "Cancel this download?" before they go. */
    public static final long BIG_JOB_BYTES = 50L * 1024 * 1024;
    private static final int RECENT_MAX = 12;

    /** Which lane a job runs in: by its kind, and for map jobs by its id ("map:routing" is the BRouter data). */
    public static String laneOf(String kind, String id) {
        if (kind == null) return LANE_OTHER;
        switch (kind) {
            case "charm": return LANE_MANUAL;
            case "butler": return LANE_VOICE;
            case "addr": return LANE_ADDRESS;
            case "map": return "map:routing".equals(id) ? LANE_ROUTING : LANE_MAPS;
            default: return LANE_OTHER;
        }
    }

    /** Plain words for a lane ("Manual (charm.li)"). */
    public static String laneLabel(String lane) {
        switch (lane == null ? "" : lane) {
            case LANE_MANUAL: return "Manual (charm.li)";
            case LANE_MAPS: return "Maps";
            case LANE_ROUTING: return "Routing data";
            case LANE_VOICE: return "Butler voice";
            case LANE_ADDRESS: return "Address data";
            default: return "Other";
        }
    }

    /** What is needed to rebuild a job (kind picks the factory, id is its identity), plus what the owner and the job last said. */
    public static final class Entry {
        public final String kind, id, title, lane;
        public final boolean wifiOnly;
        /** Paused on its own by the owner. */
        public boolean paused;
        /** Why it stopped (null while fine): shown with Retry. */
        public String failure;
        /** Last known progress (the job's own units), and bytes stored / expected (-1 unknown). */
        public long done, total, bytes = -1, bytesTotal = -1;

        public Entry(String kind, String id, String title, boolean wifiOnly) {
            this.kind = kind; this.id = id; this.title = title; this.wifiOnly = wifiOnly; this.lane = laneOf(kind, id);
        }

        Entry copy() {
            Entry e = new Entry(kind, id, title, wifiOnly);
            e.paused = paused; e.failure = failure; e.done = done; e.total = total; e.bytes = bytes; e.bytesTotal = bytesTotal;
            return e;
        }

        @Override public String toString() { return kind + ":" + id; }
    }

    /** A finished or cancelled job, kept for a while so the Downloads screen can say what happened. */
    public static final class Recent {
        public final String id, title, result, detail;
        public final long endedMs;

        public Recent(String id, String title, long endedMs, String result, String detail) {
            this.id = id; this.title = title; this.endedMs = endedMs; this.result = result; this.detail = detail == null ? "" : detail;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final List<Recent> recent = new ArrayList<>();
    private boolean want;

    /** False = "paused all". */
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

    /** The first entry (the oldest), or null. */
    public synchronized Entry current() { return entries.isEmpty() ? null : entries.get(0).copy(); }

    /** The jobs behind the first one, in order. */
    public synchronized List<Entry> waiting() {
        List<Entry> out = new ArrayList<>();
        for (int i = 1; i < entries.size(); i++) out.add(entries.get(i).copy());
        return out;
    }

    /** Every job in queue order (copies: changing one changes nothing in the queue). */
    public synchronized List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) out.add(e.copy());
        return out;
    }

    public synchronized Entry get(String id) {
        int i = indexOf(id);
        return i < 0 ? null : entries.get(i).copy();
    }

    /** The jobs of one lane, in queue order. */
    public synchronized List<Entry> inLane(String lane) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (e.lane.equals(lane)) out.add(e.copy());
        return out;
    }

    /** A job is finished or cancelled: drops it; true when it was queued. */
    public synchronized boolean remove(String id) {
        int i = indexOf(id);
        if (i < 0) return false;
        entries.remove(i);
        return true;
    }

    public synchronized void clear() { entries.clear(); }

    // ---------------- what the owner can do to a job ----------------

    /** Pauses or resumes one job. Resuming also clears a failure (that is Retry). False when there is no such job. */
    public synchronized boolean setPaused(String id, boolean paused) {
        int i = indexOf(id);
        if (i < 0) return false;
        Entry e = entries.get(i);
        e.paused = paused;
        if (!paused) e.failure = null;
        return true;
    }

    /** Marks a job failed with a plain reason (it stays in the list, not eligible) or clears the failure with null. */
    public synchronized boolean setFailure(String id, String reason) {
        int i = indexOf(id);
        if (i < 0) return false;
        entries.get(i).failure = reason == null || reason.isEmpty() ? null : reason;
        return true;
    }

    /** Retry: clears a failure and a single pause so the job is eligible again. */
    public synchronized boolean retry(String id) { return setPaused(id, false); }

    /** Records the job's last known progress (for the list after a restart). */
    public synchronized void setProgress(String id, long done, long total, long bytes, long bytesTotal) {
        int i = indexOf(id);
        if (i < 0) return;
        Entry e = entries.get(i);
        e.done = done; e.total = total; e.bytes = bytes; e.bytesTotal = bytesTotal;
    }

    /** "Move to top": the job goes ahead of every other job of its lane (other lanes keep their places). False when it is already first in its lane or unknown. */
    public synchronized boolean moveToTop(String id) {
        int i = indexOf(id);
        if (i < 0) return false;
        Entry e = entries.get(i);
        int first = -1;
        for (int k = 0; k < entries.size(); k++) if (entries.get(k).lane.equals(e.lane)) { first = k; break; }
        if (first < 0 || first == i) return false;
        entries.remove(i);
        entries.add(first, e);
        return true;
    }

    /** Pauses or resumes every job at once (the Pause all toggle and the notification's Pause). */
    public synchronized void pauseAll(boolean paused) { want = !paused; }

    // ---------------- scheduling ----------------

    /** True when the owner wants downloads running and this job is neither paused nor failed. */
    public synchronized boolean eligible(String id) {
        int i = indexOf(id);
        return i >= 0 && want && entries.get(i).failure == null && !entries.get(i).paused;
    }

    private boolean ok(Entry e) { return want && !e.paused && e.failure == null; }

    /**
     * The next job a lane should start: the first eligible one in queue order that is not running; among those the first that
     * {@code ready} says could make progress now (e.g. its network is there), else the first eligible one (it will wait for its
     * network, which holds up only this lane). Null when the lane has nothing to do.
     */
    public synchronized Entry next(String lane, Set<String> running, Predicate<Entry> ready) {
        Entry firstEligible = null;
        for (Entry e : entries) {
            if (!e.lane.equals(lane) || !ok(e) || (running != null && running.contains(e.id))) continue;
            if (firstEligible == null) firstEligible = e;
            if (ready == null || ready.test(e)) return e.copy();
        }
        return firstEligible == null ? null : firstEligible.copy();
    }

    /** Lanes that have an eligible job that is not running, in the order of their first job in the queue. */
    public synchronized Set<String> lanesWithWork(Set<String> running) {
        Set<String> out = new LinkedHashSet<>();
        for (Entry e : entries) if (ok(e) && (running == null || !running.contains(e.id))) out.add(e.lane);
        return out;
    }

    /** True when the owner wants downloads running, some job is eligible and nothing is running: start the service. */
    public synchronized boolean shouldRestart(boolean serviceRunning) {
        if (!want || serviceRunning) return false;
        for (Entry e : entries) if (ok(e)) return true;
        return false;
    }

    // ---------------- recent ----------------

    /** Notes how a job ended ("Done", "Cancelled") for the list of recent ones; newest first, a repeat of the same id replaces the older line. */
    public synchronized void recordEnded(String id, String title, long atMs, String result, String detail) {
        for (int i = 0; i < recent.size(); i++) if (recent.get(i).id.equals(id)) { recent.remove(i); break; }
        recent.add(0, new Recent(id, title, atMs, result, detail));
        while (recent.size() > RECENT_MAX) recent.remove(recent.size() - 1);
    }

    public synchronized List<Recent> recent() { return new ArrayList<>(recent); }

    public synchronized void forgetRecent(String id) {
        for (int i = 0; i < recent.size(); i++) if (recent.get(i).id.equals(id)) { recent.remove(i); return; }
    }

    // ---------------- text form ----------------

    private static String esc(String s) { return s == null ? "" : s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", ""); }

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
        StringBuilder b = new StringBuilder("v2 want=").append(want ? 1 : 0).append('\n');
        for (Entry e : entries)
            b.append("E\t").append(esc(e.kind)).append('\t').append(esc(e.id)).append('\t').append(e.wifiOnly ? 1 : 0).append('\t').append(e.paused ? 1 : 0)
                    .append('\t').append(esc(e.title)).append('\t').append(esc(e.failure)).append('\t').append(e.done).append('\t').append(e.total)
                    .append('\t').append(e.bytes).append('\t').append(e.bytesTotal).append('\n');
        for (Recent r : recent)
            b.append("H\t").append(esc(r.id)).append('\t').append(esc(r.title)).append('\t').append(r.endedMs).append('\t').append(esc(r.result)).append('\t').append(esc(r.detail)).append('\n');
        return b.toString();
    }

    private static long num(String s, long dflt) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return dflt; }
    }

    /** Reads the text form (v1 or v2); an empty, missing or damaged text gives an empty list, a damaged line is skipped. */
    public static DownloadQueue parse(String text) {
        DownloadQueue q = new DownloadQueue();
        if (text == null) return q;
        String[] lines = text.split("\n");
        if (lines.length == 0 || !(lines[0].startsWith("v1 ") || lines[0].startsWith("v2 "))) return q;
        q.want = lines[0].contains("want=1");
        for (int i = 1; i < lines.length; i++) {
            String[] p = lines[i].split("\t", -1);
            if (p.length == 11 && p[0].equals("E")) {
                if (p[1].isEmpty() || p[2].isEmpty()) continue;
                Entry e = new Entry(unesc(p[1]), unesc(p[2]), unesc(p[5]), !"0".equals(p[3]));
                e.paused = "1".equals(p[4]);
                String f = unesc(p[6]);
                e.failure = f.isEmpty() ? null : f;
                e.done = num(p[7], 0); e.total = num(p[8], 0); e.bytes = num(p[9], -1); e.bytesTotal = num(p[10], -1);
                q.add(e);
            } else if (p.length == 6 && p[0].equals("H")) {
                if (p[1].isEmpty()) continue;
                q.recent.add(new Recent(unesc(p[1]), unesc(p[2]), num(p[3], 0), unesc(p[4]), unesc(p[5])));
            } else if (p.length == 4 && !p[0].equals("E") && !p[0].equals("H")) {
                if (p[0].isEmpty() || p[1].isEmpty()) continue;
                q.add(new Entry(unesc(p[0]), unesc(p[1]), unesc(p[3]), !"0".equals(p[2])));
            }
        }
        return q;
    }
}
