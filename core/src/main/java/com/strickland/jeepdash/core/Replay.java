package com.strickland.jeepdash.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A saved drive log or capture read back for Replay: each row is what the dash had at that moment. An empty cell stays
 * missing and a gap in the log stays a gap; nothing is carried over or filled in. Fuel trims logged on the old scale are put right
 * (see {@link TrimScale}). Also finds the moments worth jumping
 * to. The values go only into the LiveValues handed to {@link #fill}, which is Replay's own, never the link's.
 */
public final class Replay {
    /** A row is shown for at most this long; after that the log has a gap and every value reads as missing. */
    public static final long GAP_MS = LiveValues.STALE_MS;
    private static final long FOREVER = Long.MAX_VALUE / 4;
    public static final double RUN_RPM = StallWatch.RUN_RPM, STOP_RPM = StallWatch.RPM_LOW;

    /** Somewhere to jump to: ms from the start of the replay. */
    public static final class Moment {
        public final long atMs;
        public final String label;
        public Moment(long atMs, String label) { this.atMs = atMs; this.label = label; }
    }

    private final String[] ids;
    private final long[] times;
    private final double[][] rows;

    private Replay(String[] ids, long[] times, double[][] rows) {
        this.ids = ids;
        this.times = times;
        this.rows = rows;
    }

    /** Reads a drive log ("time_ms,vehicle,...") or a capture ("time_ms,rel_s,vehicle,..."). */
    public static Replay parse(Reader in) throws IOException {
        BufferedReader r = new BufferedReader(in);
        String line = r.readLine();
        while (line != null && line.startsWith("#")) line = r.readLine();
        if (line == null || !line.startsWith("time_ms,")) throw new IOException("not a drive log or capture");
        String[] head = line.split(",", -1);
        int first = 1;
        while (first < head.length && (head[first].equals("rel_s") || head[first].equals("vehicle"))) first++;
        List<Integer> cols = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = first; i < head.length; i++) {
            if (head[i].isEmpty()) continue;
            cols.add(i);
            ids.add(head[i]);
        }
        List<Long> times = new ArrayList<>();
        List<double[]> rows = new ArrayList<>();
        long start = 0, last = Long.MIN_VALUE;
        while ((line = r.readLine()) != null) {
            if (line.startsWith("#")) continue;
            String[] f = line.split(",", -1);
            if (f.length < first) continue;                       // a line cut short when the app was killed
            long t;
            try { t = Long.parseLong(f[0]); } catch (NumberFormatException e) { continue; }
            if (times.isEmpty()) start = t;
            if (t - start < last) continue;
            last = t - start;
            double[] row = new double[cols.size()];
            for (int i = 0; i < row.length; i++) {
                int c = cols.get(i);
                row[i] = Double.NaN;
                if (c >= f.length || f[c].isEmpty()) continue;
                try { row[i] = Double.parseDouble(f[c]); if (TrimScale.is(ids.get(i))) row[i] = TrimScale.reading(row[i]); } catch (NumberFormatException ignored) { }
            }
            times.add(last);
            rows.add(row);
        }
        if (rows.isEmpty()) throw new IOException("the log has no rows");
        long[] t = new long[times.size()];
        for (int i = 0; i < t.length; i++) t[i] = times.get(i);
        return new Replay(ids.toArray(new String[0]), t, rows.toArray(new double[0][]));
    }

    public long lengthMs() { return times[times.length - 1]; }

    public int size() { return times.length; }

    /** The row on screen at this moment, or -1 in a gap of the log. */
    public int rowAt(long ms) {
        int lo = 0, hi = times.length - 1;
        if (ms < times[0]) return -1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (times[mid] <= ms) lo = mid;
            else hi = mid - 1;
        }
        return ms - times[lo] > GAP_MS ? -1 : lo;
    }

    /** Replaces everything in v with this row's readings (row -1: nothing). They do not go stale while paused. */
    public void fill(LiveValues v, int row, long nowMs) {
        v.clear();
        if (row < 0) return;
        for (int i = 0; i < ids.length; i++) {
            if (Double.isNaN(rows[row][i])) continue;
            v.setStaleMs(ids[i], FOREVER);
            v.put(ids[i], rows[row][i], nowMs);
        }
    }

    /** Where engine speed fell from running to stopped (the stall catcher's rule): a stall or the key, the log cannot say. */
    public List<Moment> engineStops() {
        List<Moment> out = new ArrayList<>();
        int rpm = -1;
        for (int i = 0; i < ids.length; i++) if (ids[i].equals("rpm")) rpm = i;
        if (rpm < 0) return out;
        boolean running = false;
        for (int i = 0; i < rows.length; i++) {
            double v = rows[i][rpm];
            if (Double.isNaN(v)) continue;
            if (v >= RUN_RPM) running = true;
            else if (running && v < STOP_RPM) {
                running = false;
                out.add(new Moment(times[i], "Engine stopped"));
            }
        }
        return out;
    }

    // ---------------- the other files of the same drive ----------------

    private static final Pattern WHEN = Pattern.compile("(\\d{1,2})\\.(\\d\\d)(am|pm)");

    /** "Jeep Sun Dec 27 2.11pm" from a drive's or capture's file name; null when the name carries no start time. */
    public static String driveKey(String name) {
        int i = name == null ? -1 : name.indexOf(", ");
        return i < 0 || !WHEN.matcher(name.substring(0, i)).find() ? null : name.substring(0, i);
    }

    /** True when this is the codes file of the drive with this key ("Jeep codes-20261227-1411.csv"). */
    public static boolean isCodesFile(String name, String driveKey, TimeZone tz) {
        if (name == null || driveKey == null) return false;
        Matcher m = Pattern.compile("^(.*?)codes-(\\d{4})(\\d\\d)(\\d\\d)-(\\d\\d)(\\d\\d)\\.csv$").matcher(name);
        if (!m.matches()) return false;
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.clear();
        c.set(Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)) - 1, Integer.parseInt(m.group(4)),
                Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)));
        return (m.group(1) + LogNames.when(c.getTimeInMillis(), tz)).equals(driveKey);
    }

    /** The code reads of this drive (the codes file's rows): each at its time into the log. */
    public static List<Moment> codeReads(String csv) {
        List<Moment> out = new ArrayList<>();
        String[] lines = csv.split("\n");
        for (int i = 1; i < lines.length; i++) {
            String[] f = lines[i].split(",", -1);
            if (f.length < 8 || f[1].isEmpty()) continue;
            long at;
            try { at = Math.round(Double.parseDouble(f[1]) * 1000); } catch (NumberFormatException e) { continue; }
            String codes = f[6].trim(), added = f[7].trim();
            String label = codes.isEmpty() ? "No codes" : "Codes read: " + codes;
            if (!added.isEmpty()) label = "New code " + added + (added.equals(codes) ? "" : " (stored: " + codes + ")");
            out.add(new Moment(at, label));
        }
        return out;
    }

    /**
     * A capture of this drive as a moment, or null when the file is not one. Names carry the minute only, so the jump
     * goes to a minute before that and the label says "about".
     */
    public static Moment capture(String name, String driveKey) {
        if (driveKey == null || name == null || !name.startsWith(driveKey + ", ") || name.endsWith("drive.csv")) return null;
        String what = name.substring(driveKey.length() + 2).replaceAll("\\.csv$", "");
        Integer from = minutes(driveKey), to = minutes(what);
        if (from == null || to == null) return null;
        int after = (to - from + 24 * 60) % (24 * 60);
        what = what.replaceFirst("^end ", "").replaceFirst(" \\d{1,2}\\.\\d\\d[ap]m.*$", "");
        return new Moment(Math.max(0, after - 1) * 60000L, "Capture: " + what + " (about)");
    }

    private static Integer minutes(String s) {
        Matcher m = WHEN.matcher(s);
        Integer out = null;
        while (m.find()) out = ((Integer.parseInt(m.group(1)) % 12) + ("pm".equals(m.group(3)) ? 12 : 0)) * 60 + Integer.parseInt(m.group(2));
        return out;
    }

    public static List<Moment> sorted(List<Moment> in) {
        List<Moment> out = new ArrayList<>(in);
        Collections.sort(out, new Comparator<Moment>() {
            @Override public int compare(Moment a, Moment b) { return Long.compare(a.atMs, b.atMs); }
        });
        return out;
    }
}
