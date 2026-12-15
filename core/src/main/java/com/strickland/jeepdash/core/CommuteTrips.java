package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trips out of the drive logs, for Commute learning. A drive log is one CSV; its GPS rows (gps_lat, gps_lon) are cut into trips
 * where the fixes stop for more than 5 minutes, or the Jeep sat still for more than 10 minutes with the engine off (no rpm).
 * Only logged positions are used; a log without them gives no trips.
 */
public final class CommuteTrips {
    private CommuteTrips() { }

    public static final long GAP_MS = 5 * 60000L, STOP_MS = 10 * 60000L;
    /** Within this many metres of where it stopped counts as sitting still. */
    public static final double STILL_M = 60;
    public static final double MIN_TRIP_M = 800;
    public static final long MIN_TRIP_MS = 90000L;

    /** One trip: its fixes with wall-clock times. */
    public static final class Trip {
        public final String id;
        public final double[] lat, lon;
        public final long[] wallMs;
        public final double[] cumM;

        public Trip(String id, double[] lat, double[] lon, long[] wallMs) {
            this.id = id;
            this.lat = lat;
            this.lon = lon;
            this.wallMs = wallMs;
            cumM = new double[lat.length];
            for (int i = 1; i < lat.length; i++) cumM[i] = cumM[i - 1] + TrailLog.metres(lat[i - 1], lon[i - 1], lat[i], lon[i]);
        }

        public int size() { return lat.length; }
        public long startMs() { return wallMs[0]; }
        public long endMs() { return wallMs[wallMs.length - 1]; }
        public double durationMin() { return (endMs() - startMs()) / 60000.0; }
        public double distM() { return cumM[cumM.length - 1]; }
        public double startLat() { return lat[0]; }
        public double startLon() { return lon[0]; }
        public double endLat() { return lat[lat.length - 1]; }
        public double endLon() { return lon[lon.length - 1]; }

        /** Seconds from the start at a distance along the trip (linear between fixes). */
        public double timeAtM(double m) {
            if (m <= 0) return 0;
            int n = size();
            if (m >= cumM[n - 1]) return (wallMs[n - 1] - wallMs[0]) / 1000.0;
            int lo = 0, hi = n - 1;
            while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (cumM[mid] <= m) lo = mid; else hi = mid; }
            double span = cumM[hi] - cumM[lo], f = span <= 0 ? 0 : (m - cumM[lo]) / span;
            return (wallMs[lo] - wallMs[0] + f * (wallMs[hi] - wallMs[lo])) / 1000.0;
        }

        /** Minutes after local midnight when the trip began. */
        public int startMinuteOfDay(TimeZone tz) {
            Calendar c = Calendar.getInstance(tz, Locale.US);
            c.setTimeInMillis(startMs());
            return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        }

        public boolean weekday(TimeZone tz) {
            Calendar c = Calendar.getInstance(tz, Locale.US);
            c.setTimeInMillis(startMs());
            int d = c.get(Calendar.DAY_OF_WEEK);
            return d != Calendar.SATURDAY && d != Calendar.SUNDAY;
        }
    }

    /**
     * Cuts one log's positions into trips. logStartMs is the wall-clock time of the log's time_ms zero; rpm is the recorded engine
     * speed per fix (NaN where blank) or null when the log has none. Trips shorter than half a mile or 90 s are dropped.
     */
    public static List<Trip> extract(String source, long logStartMs, DrivePositions.Track t, double[] rpm) {
        List<Trip> out = new ArrayList<>();
        int n = t.size();
        if (n < 2) return out;
        boolean anyRpm = false;
        if (rpm != null) for (double r : rpm) if (!Double.isNaN(r) && r > 0) { anyRpm = true; break; }
        List<Integer> cur = new ArrayList<>();
        int anchor = -1;               // first fix of the current sitting-still run
        long lastEngineMs = Long.MIN_VALUE;    // the last fix with the engine running
        boolean parked = false;
        double pLat = 0, pLon = 0;
        for (int i = 0; i < n; i++) {
            long ti = (long) t.timeMs(i);
            if (parked) {
                if (TrailLog.metres(pLat, pLon, t.lat(i), t.lon(i)) <= STILL_M) continue;
                parked = false;
            }
            if (!cur.isEmpty()) {
                int last = cur.get(cur.size() - 1);
                if (ti - (long) t.timeMs(last) > GAP_MS) {
                    close(out, source, logStartMs, t, cur);
                    cur = new ArrayList<>();
                    anchor = -1;
                }
            }
            cur.add(i);
            // sitting still
            if (anchor < 0 || TrailLog.metres(t.lat(anchor), t.lon(anchor), t.lat(i), t.lon(i)) > STILL_M) {
                anchor = i;
            }
            if (anyRpm && rpm[i] > 0) lastEngineMs = ti;
            boolean engineOff = !anyRpm || lastEngineMs == Long.MIN_VALUE || ti - lastEngineMs > STOP_MS;
            if (engineOff && ti - (long) t.timeMs(anchor) > STOP_MS) {
                // stopped for good: the trip ended where it stopped
                List<Integer> keep = new ArrayList<>();
                for (int k : cur) if (k <= anchor) keep.add(k);
                close(out, source, logStartMs, t, keep);
                cur = new ArrayList<>();
                parked = true;
                pLat = t.lat(anchor);
                pLon = t.lon(anchor);
                anchor = -1;
            }
        }
        close(out, source, logStartMs, t, cur);
        return out;
    }

    private static void close(List<Trip> out, String source, long logStartMs, DrivePositions.Track t, List<Integer> idx) {
        if (idx.size() < 2) return;
        List<Integer> k = new ArrayList<>();
        long prev = Long.MIN_VALUE;
        for (int i : idx) {                       // times must go forward
            long ti = (long) t.timeMs(i);
            if (ti > prev) { k.add(i); prev = ti; }
        }
        if (k.size() < 2) return;
        double[] la = new double[k.size()], lo = new double[k.size()];
        long[] w = new long[k.size()];
        for (int j = 0; j < la.length; j++) { la[j] = t.lat(k.get(j)); lo[j] = t.lon(k.get(j)); w[j] = logStartMs + (long) t.timeMs(k.get(j)); }
        Trip trip = new Trip(source + "#" + out.size(), la, lo, w);
        if (trip.distM() < MIN_TRIP_M || trip.endMs() - trip.startMs() < MIN_TRIP_MS) return;
        out.add(trip);
    }

    // ---------------- when a log started ----------------

    private static final Pattern OLD = Pattern.compile("drive-(\\d{4})(\\d{2})(\\d{2})-(\\d{2})(\\d{2})");
    private static final Pattern READABLE = Pattern.compile("(Sun|Mon|Tue|Wed|Thu|Fri|Sat) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) (\\d{1,2}) (\\d{1,2})\\.(\\d{2})(am|pm)");
    private static final String[] DAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    private static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    /**
     * The wall-clock start of a drive log: from its name ("Jeep Fri Dec 11 5.26pm, 20 min drive.csv" or "drive-20261121-0815.csv";
     * the readable name has no year, so the year is the one whose weekday fits and that lands nearest the file's time), else the
     * file's last-modified time minus the log's length.
     */
    public static long logStart(String name, long fileTimeMs, long durationMs, TimeZone tz) {
        long fallback = fileTimeMs - durationMs;
        if (name == null) return fallback;
        Matcher m = OLD.matcher(name);
        if (m.find()) {
            Calendar c = Calendar.getInstance(tz, Locale.US);
            c.clear();
            c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)));
            return c.getTimeInMillis();
        }
        m = READABLE.matcher(name);
        if (m.find()) {
            int dow = java.util.Arrays.asList(DAYS).indexOf(m.group(1)) + 1, mon = java.util.Arrays.asList(MONTHS).indexOf(m.group(2));
            int h = Integer.parseInt(m.group(4)) % 12 + (m.group(6).equals("pm") ? 12 : 0);
            Calendar ref = Calendar.getInstance(tz, Locale.US);
            ref.setTimeInMillis(fileTimeMs);
            long best = fallback, bestD = Long.MAX_VALUE;
            for (int y = ref.get(Calendar.YEAR) - 1; y <= ref.get(Calendar.YEAR) + 1; y++) {
                Calendar c = Calendar.getInstance(tz, Locale.US);
                c.clear();
                c.set(y, mon, Integer.parseInt(m.group(3)), h, Integer.parseInt(m.group(5)));
                if (c.get(Calendar.DAY_OF_WEEK) != dow || c.get(Calendar.MONTH) != mon) continue;
                long d = Math.abs(c.getTimeInMillis() - fallback);
                if (d < bestD) { bestD = d; best = c.getTimeInMillis(); }
            }
            return best;
        }
        return fallback;
    }

    // ---------------- saved form (the cache of trips already read) ----------------

    /** One line per trip header and per fix; thinned to a fix every 2 s and 5 m so the cache stays small. */
    public static String encode(List<Trip> trips) {
        StringBuilder sb = new StringBuilder();
        for (Trip t : trips) {
            List<Integer> keep = new ArrayList<>();
            keep.add(0);
            for (int i = 1; i < t.size() - 1; i++) {
                int last = keep.get(keep.size() - 1);
                if (t.wallMs[i] - t.wallMs[last] >= 2000 && t.cumM[i] - t.cumM[last] >= 5) keep.add(i);
            }
            keep.add(t.size() - 1);
            sb.append("T ").append(t.id.replace(' ', '_')).append(' ').append(keep.size()).append('\n');
            for (int i : keep) sb.append(String.format(Locale.US, "%.6f,%.6f,%d\n", t.lat[i], t.lon[i], t.wallMs[i]));
        }
        return sb.toString();
    }

    public static List<Trip> decode(String s) {
        List<Trip> out = new ArrayList<>();
        String[] lines = s.split("\n");
        int i = 0;
        while (i < lines.length) {
            if (!lines[i].startsWith("T ")) { i++; continue; }
            String[] h = lines[i].split(" ");
            int n;
            try { n = Integer.parseInt(h[2]); } catch (RuntimeException e) { break; }
            if (i + n >= lines.length) break;
            double[] la = new double[n], lo = new double[n];
            long[] w = new long[n];
            try {
                for (int k = 0; k < n; k++) {
                    String[] f = lines[i + 1 + k].split(",");
                    la[k] = Double.parseDouble(f[0]);
                    lo[k] = Double.parseDouble(f[1]);
                    w[k] = Long.parseLong(f[2]);
                }
            } catch (RuntimeException e) { break; }
            out.add(new Trip(h[1], la, lo, w));
            i += n + 1;
        }
        return out;
    }
}
