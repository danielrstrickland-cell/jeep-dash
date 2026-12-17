package com.strickland.jeepdash.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Jeep's stored codes drive by drive. Every read of the codes that happens while a drive log is open is kept under
 * that drive with its wall-clock time and its time into the log, so a code can be tied to the place in the log where it
 * was first read. Reads that return the same list as the one before are folded into one entry (first time, last time,
 * count). Nothing is worked out beyond what the reads say: a code is only known to have set somewhere between the last
 * read that did not have it and the first read that did ({@link #lastSet}). Kept as plain text for the app's
 * preferences ({@link #toText}, {@link #parse}); the newest {@link #MAX_DRIVES} drives stay.
 */
public final class CodeDrives {
    private static final String HEADER = "code-drives 1";
    public static final int MAX_DRIVES = 60;

    /** One or more reads in a row that returned the same list. Times are wall-clock; log times are ms into the drive log. */
    public static final class Read {
        public final long wallMs, logMs;
        public long lastWallMs, lastLogMs;
        public int count;
        public final List<Integer> codes;
        Read(long wallMs, long logMs, long lastWallMs, long lastLogMs, int count, List<Integer> codes) {
            this.wallMs = wallMs; this.logMs = logMs; this.lastWallMs = lastWallMs; this.lastLogMs = lastLogMs; this.count = count; this.codes = codes;
        }
    }

    /** One drive log's reads, oldest first. The name is the finished log's file name ("" while it is being written). */
    public static final class Drive {
        public final long startMs;
        public String logName;
        public final List<Read> reads = new ArrayList<>();
        Drive(long startMs, String logName) { this.startMs = startMs; this.logName = logName; }

        /** Every code read at any point in the drive, in the order first read. */
        public List<Integer> codes() {
            LinkedHashSet<Integer> s = new LinkedHashSet<>();
            for (Read r : reads) s.addAll(r.codes);
            return new ArrayList<>(s);
        }

        /** The first entry in this drive that has the code, or null. */
        public Read firstWith(int code) {
            for (Read r : reads) if (r.codes.contains(code)) return r;
            return null;
        }

        public int readCount() {
            int n = 0;
            for (Read r : reads) n += r.count;
            return n;
        }
    }

    /** Where a code set: the first read that had it, and the read before that one (null when there was none on record). */
    public static final class Moment {
        public final Drive drive;
        public final Read read;
        /** The last read without the code; null when the code was already there at the oldest read on record. */
        public final Read before;
        public final Drive beforeDrive;
        Moment(Drive drive, Read read, Drive beforeDrive, Read before) { this.drive = drive; this.read = read; this.beforeDrive = beforeDrive; this.before = before; }

        /** True when the read before it was in the same drive log, so the code set during this drive. */
        public boolean duringDrive() { return before != null && beforeDrive == drive; }
    }

    private final List<Drive> drives = new ArrayList<>();        // oldest first

    /** One read of the stored codes during the drive log that started at driveStartMs. A null list (no answer) is not kept. */
    public synchronized void record(long driveStartMs, long wallMs, long logMs, Collection<Integer> codes) {
        if (codes == null || driveStartMs <= 0) return;
        List<Integer> list = new ArrayList<>(new LinkedHashSet<>(codes));
        Drive d = drives.isEmpty() ? null : drives.get(drives.size() - 1);
        if (d == null || d.startMs != driveStartMs) {
            d = new Drive(driveStartMs, "");
            drives.add(d);
            while (drives.size() > MAX_DRIVES) drives.remove(0);
        }
        Read last = d.reads.isEmpty() ? null : d.reads.get(d.reads.size() - 1);
        if (last != null && same(last.codes, list)) {
            last.lastWallMs = wallMs;
            last.lastLogMs = logMs;
            last.count++;
        } else {
            d.reads.add(new Read(wallMs, logMs, wallMs, logMs, 1, list));
        }
    }

    private static boolean same(List<Integer> a, List<Integer> b) { return a.size() == b.size() && a.containsAll(b); }

    /** The drive log was closed and given its readable name. */
    public synchronized void named(long driveStartMs, String logName) {
        for (Drive d : drives) if (d.startMs == driveStartMs) d.logName = logName == null ? "" : logName.replace('\n', ' ');
    }

    /** Newest drive first. */
    public synchronized List<Drive> drives() {
        List<Drive> out = new ArrayList<>();
        for (int i = drives.size() - 1; i >= 0; i--) out.add(drives.get(i));
        return out;
    }

    public synchronized Drive drive(long startMs) {
        for (Drive d : drives) if (d.startMs == startMs) return d;
        return null;
    }

    /** The codes of the last read before this drive (the drive before it that has reads); null when there is none on record. */
    public synchronized List<Integer> beforeDrive(Drive d) {
        int i = drives.indexOf(d);
        for (int k = i - 1; k >= 0; k--) {
            List<Read> r = drives.get(k).reads;
            if (!r.isEmpty()) return r.get(r.size() - 1).codes;
        }
        return null;
    }

    /** Codes read in this drive that the last read before it did not have (empty when there is no earlier read to compare with). */
    public synchronized List<Integer> newIn(Drive d) {
        List<Integer> out = new ArrayList<>();
        List<Integer> prev = beforeDrive(d);
        if (prev == null) return out;
        for (int c : d.codes()) if (!prev.contains(c)) out.add(c);
        return out;
    }

    /** Codes that were stored before or during this drive and were not in its last read (cleared, or erased by the computer). */
    public synchronized List<Integer> goneIn(Drive d) {
        List<Integer> out = new ArrayList<>();
        if (d.reads.isEmpty()) return out;
        List<Integer> end = d.reads.get(d.reads.size() - 1).codes;
        LinkedHashSet<Integer> had = new LinkedHashSet<>();
        List<Integer> prev = beforeDrive(d);
        if (prev != null) had.addAll(prev);
        had.addAll(d.codes());
        for (int c : had) if (!end.contains(c)) out.add(c);
        return out;
    }

    /**
     * The newest time this code appeared: the first read that had it after a read that did not. When it was in every
     * read since the oldest one on record, that oldest read is returned with no read before it. Null when never read.
     */
    public synchronized Moment lastSet(int code) {
        Moment found = null;
        Drive pd = null;
        Read pr = null;
        boolean first = true;
        for (Drive d : drives) {
            for (Read r : d.reads) {
                boolean has = r.codes.contains(code);
                if (has && (first ? found == null : !pr.codes.contains(code))) found = new Moment(d, r, first ? null : pd, first ? null : pr);
                pd = d;
                pr = r;
                first = false;
            }
        }
        return found;
    }

    /** Drives in which this code was read, newest first. */
    public synchronized List<Drive> drivesWith(int code) {
        List<Drive> out = new ArrayList<>();
        for (int i = drives.size() - 1; i >= 0; i--) if (drives.get(i).firstWith(code) != null) out.add(drives.get(i));
        return out;
    }

    public synchronized boolean isEmpty() { return drives.isEmpty(); }

    // ---------------- words ----------------

    /** "32:37" (or "1:02:05") into the log; "" when the read had no log time. */
    public static String logClock(long logMs) {
        if (logMs < 0) return "";
        long s = logMs / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static String day(long ms, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("MMM d, h:mm a", Locale.US);
        f.setTimeZone(tz);
        return f.format(new Date(ms));
    }

    private static String clock(long ms, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("h:mm a", Locale.US);
        f.setTimeZone(tz);
        return f.format(new Date(ms));
    }

    /** "Dec 16, 5:22 PM drive". */
    public static String driveTitle(Drive d, TimeZone tz) { return day(d.startMs, tz) + " drive"; }

    /** The drive's one line: how many codes its reads had, which were new and which went away. */
    public synchronized String driveLine(Drive d) {
        int n = d.codes().size();
        StringBuilder sb = new StringBuilder(n == 0 ? "no codes" : n + (n == 1 ? " code" : " codes"));
        int fresh = newIn(d).size(), gone = goneIn(d).size();
        if (fresh > 0) sb.append(", ").append(fresh).append(" new");
        if (gone > 0) sb.append(", ").append(gone).append(" gone");
        return sb.toString();
    }

    /**
     * Where the code set, in words, from the reads alone. Examples: "First read 0:12 into the Dec 16, 5:22 PM drive
     * (5:22 PM). It was not stored at the read before, Dec 15, 8:05 AM, so it set between the two." Null when the code
     * was never read during a drive log.
     */
    public synchronized String setLine(int code, TimeZone tz) {
        Moment m = lastSet(code);
        if (m == null) return null;
        String at = logClock(m.read.logMs);
        String first = "First read " + (at.isEmpty() ? "in" : at + " into") + " the " + driveTitle(m.drive, tz) + " (" + clock(m.read.wallMs, tz) + ").";
        if (m.before == null) return first + " It was already stored at the oldest read on record, so when it set is not known.";
        if (m.duringDrive())
            return first + " The read before, at " + logClock(m.before.lastLogMs) + " (" + clock(m.before.lastWallMs, tz) + "), did not have it, so it set in that part of the drive log.";
        return first + " It was not stored at the read before (" + day(m.before.lastWallMs, tz) + "), so it set between the two.";
    }

    /** The drive's reads as a small CSV for Downloads/JeepDash: one row per change of the list. */
    public synchronized String csv(Drive d, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        f.setTimeZone(tz);
        StringBuilder sb = new StringBuilder("read_time,log_time_s,last_read_time,last_log_time_s,reads,count,codes,new_since_previous_read\n");
        List<Integer> prev = beforeDrive(d);
        for (Read r : d.reads) {
            sb.append(f.format(new Date(r.wallMs))).append(',').append(secs(r.logMs)).append(',')
                    .append(f.format(new Date(r.lastWallMs))).append(',').append(secs(r.lastLogMs)).append(',')
                    .append(r.count).append(',').append(r.codes.size()).append(',').append(labels(r.codes)).append(',');
            List<Integer> fresh = new ArrayList<>();
            if (prev != null) for (int c : r.codes) if (!prev.contains(c)) fresh.add(c);
            sb.append(prev == null ? "" : labels(fresh)).append('\n');
            prev = r.codes;
        }
        return sb.toString();
    }

    private static String secs(long ms) { return ms < 0 ? "" : String.format(Locale.US, "%.1f", ms / 1000.0); }

    /** "P0301 P0303" (the Chrysler number in hex, "hex 1A", where the P number is not confirmed). */
    public static String labels(List<Integer> codes) {
        StringBuilder sb = new StringBuilder();
        for (int c : codes) {
            SciCodes.Code k = SciCodes.describe(c);
            if (sb.length() > 0) sb.append(' ');
            sb.append(k.pcode != null ? k.pcode : String.format(Locale.US, "hex-%02X", c));
        }
        return sb.toString();
    }

    // ---------------- text ----------------

    public synchronized String toText() {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (Drive d : drives) {
            sb.append("D,").append(d.startMs).append(',').append(d.logName).append('\n');
            for (Read r : d.reads) {
                sb.append("R,").append(r.wallMs).append(',').append(r.logMs).append(',').append(r.lastWallMs).append(',').append(r.lastLogMs)
                        .append(',').append(r.count).append(',');
                for (int i = 0; i < r.codes.size(); i++) sb.append(i > 0 ? " " : "").append(r.codes.get(i));
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    /** Reads what {@link #toText} wrote; damaged lines are skipped and bad text gives an empty record. */
    public static CodeDrives parse(String text) {
        CodeDrives out = new CodeDrives();
        if (text == null) return out;
        String[] lines = text.split("\n");
        if (lines.length == 0 || !lines[0].trim().equals(HEADER)) return out;
        Drive d = null;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            try {
                if (line.startsWith("D,")) {
                    String[] f = line.split(",", 3);
                    d = new Drive(Long.parseLong(f[1].trim()), f.length > 2 ? f[2].trim() : "");
                    out.drives.add(d);
                } else if (line.startsWith("R,") && d != null) {
                    String[] f = line.trim().split(",", -1);
                    if (f.length != 7) continue;
                    List<Integer> codes = new ArrayList<>();
                    for (String c : f[6].trim().split(" ")) if (!c.isEmpty()) codes.add(Integer.parseInt(c));
                    d.reads.add(new Read(Long.parseLong(f[1]), Long.parseLong(f[2]), Long.parseLong(f[3]), Long.parseLong(f[4]), Integer.parseInt(f[5]), codes));
                }
            } catch (RuntimeException e) {
                // a damaged line is skipped
            }
        }
        return out;
    }
}
