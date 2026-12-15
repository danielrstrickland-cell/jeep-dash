package com.strickland.jeepdash.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the Lab tab wants read, and when. The link thread asks {@link #next} between two live-data reads; it answers with at most one
 * source about every {@link #WATCH_GAP_MS} (a watch list is read round-robin, 1 to 2 Hz in all, however long the list), a one-off
 * read a bit sooner ({@link #ONCE_GAP_MS}), and nothing at all once the screen has stopped renewing its lease ({@link #LEASE_MS}):
 * the Lab reads only while it is on screen, even if the screen dies without saying so. Reads only: the frames are {@link LabSource#frame}.
 * Fed by the link thread, read by the screen: every method is synchronized.
 */
public final class LabQueue {
    public static final long WATCH_GAP_MS = 600, ONCE_GAP_MS = 250, LEASE_MS = 3000;

    /** One answer: reply null when none came back. */
    public static final class Result {
        public final LabSource source;
        public final byte[] reply, data;
        public final long atMs;
        Result(LabSource source, byte[] reply, long atMs) {
            this.source = source; this.reply = reply; this.atMs = atMs; this.data = LabDecode.data(source, reply);
        }
    }

    private List<LabSource> watch = new ArrayList<>();
    private final ArrayDeque<LabSource> once = new ArrayDeque<>();
    private final Map<String, Result> latest = new LinkedHashMap<>();
    private final List<Result> fresh = new ArrayList<>();
    private long leaseUntil = Long.MIN_VALUE, nextAt = Long.MIN_VALUE;
    private int turn;

    /** The screen is up: renews the lease and sets the watch list (replacing the old one). */
    public synchronized void show(List<LabSource> sources, long now) {
        watch = new ArrayList<>(sources);
        leaseUntil = now + LEASE_MS;
    }

    /** Renews the lease without changing anything. */
    public synchronized void touch(long now) { leaseUntil = now + LEASE_MS; }

    /** The screen was left: nothing more is read. */
    public synchronized void hide() { watch = new ArrayList<>(); once.clear(); leaseUntil = Long.MIN_VALUE; }

    public synchronized void readOnce(LabSource s, long now) {
        if (now < leaseUntil && !once.contains(s) && once.size() < 8) once.addLast(s);
    }

    /** The source to read now, or null. {@code onSci} false = live data is on the generic line: only one-off reads then (they set the Jeep line up). */
    public synchronized LabSource next(long now, boolean onSci) {
        if (now >= leaseUntil) { once.clear(); return null; }
        if (now < nextAt) return null;
        if (!once.isEmpty()) { nextAt = now + ONCE_GAP_MS; return once.pollFirst(); }
        if (watch.isEmpty() || !onSci) return null;
        nextAt = now + WATCH_GAP_MS;
        return watch.get(turn++ % watch.size());
    }

    public synchronized void record(LabSource s, byte[] reply, long now) {
        Result r = new Result(s, reply, now);
        latest.put(s.key(), r);
        fresh.add(r);
        if (fresh.size() > 200) fresh.remove(0);
    }

    public synchronized Result latest(LabSource s) { return latest.get(s.key()); }

    /** Answers that came in since the last call, oldest first. */
    public synchronized List<Result> drain() {
        List<Result> out = new ArrayList<>(fresh);
        fresh.clear();
        return out;
    }

    public synchronized boolean idle() { return watch.isEmpty() && once.isEmpty(); }
}
