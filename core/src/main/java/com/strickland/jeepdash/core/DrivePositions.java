package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the positions back out of a drive log CSV (columns gps_lat, gps_lon, gps_alt_m, gps_bearing, written next to every
 * other value since the Map release) together with any other recorded column. Old logs have no such columns: they are
 * reported as having no positions and nothing is made up for them.
 */
public final class DrivePositions {
    private DrivePositions() { }

    public static final String LAT = "gps_lat", LON = "gps_lon", ALT = "gps_alt_m", BEARING = "gps_bearing";
    /** The four position columns, in the order the drive log appends them. */
    public static final String[] IDS = {LAT, LON, ALT, BEARING};

    /** A fix farther than this from the one before it (metres) starts a new line instead of drawing a straight jump. */
    public static final double GAP_M = 400;

    /** True when a CSV header line has both position columns. */
    public static boolean hasPositions(String headerLine) {
        if (headerLine == null) return false;
        boolean la = false, lo = false;
        for (String c : headerLine.trim().split(",", -1)) {
            String t = c.trim();
            if (t.equals(LAT)) la = true;
            else if (t.equals(LON)) lo = true;
        }
        return la && lo;
    }

    /** The rows that had a position. Values are NaN where a column was empty. */
    public static final class Track {
        public final List<double[]> pts = new ArrayList<>();                 // {lat, lon, alt, bearing, timeMs}
        public final Map<String, List<Double>> cols = new LinkedHashMap<>();
        public int size() { return pts.size(); }
        public double lat(int i) { return pts.get(i)[0]; }
        public double lon(int i) { return pts.get(i)[1]; }
        public double alt(int i) { return pts.get(i)[2]; }
        public double bearing(int i) { return pts.get(i)[3]; }
        public double timeMs(int i) { return pts.get(i)[4]; }

        /** One recorded column as an array (NaN where blank); an all-NaN array when the log does not have it. */
        public double[] column(String id) {
            double[] a = new double[size()];
            List<Double> c = cols.get(id);
            for (int i = 0; i < a.length; i++) a[i] = c == null ? Double.NaN : c.get(i);
            return a;
        }

        public boolean has(String id) {
            List<Double> c = cols.get(id);
            if (c == null) return false;
            for (Double d : c) if (!d.isNaN()) return true;
            return false;
        }

        /** Distance along the track in metres, point by point. */
        public double[] distances() {
            double[] d = new double[size()];
            for (int i = 1; i < d.length; i++) d[i] = d[i - 1] + TrailLog.metres(lat(i - 1), lon(i - 1), lat(i), lon(i));
            return d;
        }
    }

    /** Feed it a log's lines one by one (a drive log can be long). */
    public static final class Parser {
        private final List<String> want;
        private int iLat = -1, iLon = -1, iAlt = -1, iBrg = -1, iTime = -1;
        private int[] iWant;
        private boolean header;
        private final Track track = new Track();

        public Parser(List<String> wantedColumns) {
            want = new ArrayList<>(wantedColumns);
            for (String w : want) track.cols.put(w, new ArrayList<Double>());
        }

        public boolean hasPositions() { return iLat >= 0 && iLon >= 0; }

        public Track track() { return track; }

        public void line(String s) {
            if (s == null) return;
            String t = s.trim();
            if (t.isEmpty() || t.startsWith("#")) return;
            String[] f = t.split(",", -1);
            if (!header) {
                header = true;
                iWant = new int[want.size()];
                java.util.Arrays.fill(iWant, -1);
                for (int i = 0; i < f.length; i++) {
                    String c = f[i].trim();
                    if (c.equals(LAT)) iLat = i;
                    else if (c.equals(LON)) iLon = i;
                    else if (c.equals(ALT)) iAlt = i;
                    else if (c.equals(BEARING)) iBrg = i;
                    else if (c.equals("time_ms")) iTime = i;
                    int w = want.indexOf(c);
                    if (w >= 0) iWant[w] = i;
                }
                return;
            }
            if (!hasPositions()) return;
            double la = num(f, iLat), lo = num(f, iLon);
            if (Double.isNaN(la) || Double.isNaN(lo) || Math.abs(la) > 90 || Math.abs(lo) > 180 || (la == 0 && lo == 0)) return;
            track.pts.add(new double[]{la, lo, num(f, iAlt), num(f, iBrg), num(f, iTime)});
            for (int w = 0; w < want.size(); w++) track.cols.get(want.get(w)).add(iWant[w] < 0 ? Double.NaN : TrimScale.is(want.get(w)) ? TrimScale.reading(num(f, iWant[w])) : num(f, iWant[w]));
        }

        private static double num(String[] f, int i) {
            if (i < 0 || i >= f.length || f[i].trim().isEmpty()) return Double.NaN;
            try {
                return Double.parseDouble(f[i].trim());
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }
    }

    /** Convenience for tests and small logs. */
    public static Track parse(String csv, List<String> wanted) {
        Parser p = new Parser(wanted);
        for (String l : csv.split("\n")) p.line(l);
        return p.track();
    }

    /**
     * Grade in percent for each point, worked out from the recorded GPS altitude only: the altitude is smoothed (6 s) and the
     * grade is its change over at least 40 m of track. NaN until the track is 40 m long or where altitude was not recorded.
     */
    public static double[] grade(Track t) {
        int n = t.size();
        double[] g = new double[n], dist = t.distances(), sm = new double[n];
        double s = Double.NaN;
        for (int i = 0; i < n; i++) {
            double a = t.alt(i);
            if (!Double.isNaN(a)) {
                if (Double.isNaN(s) || i == 0) s = a;
                else {
                    double dt = Math.max(0, (t.timeMs(i) - t.timeMs(i - 1)) / 1000.0);
                    s += (a - s) * (1 - Math.exp(-dt / 6.0));
                }
            }
            sm[i] = s;
            g[i] = Double.NaN;
            if (Double.isNaN(s)) continue;
            for (int j = i - 1; j >= 0; j--) {
                if (dist[i] - dist[j] >= 40) {
                    if (!Double.isNaN(sm[j])) g[i] = Math.max(-60, Math.min(60, (s - sm[j]) / (dist[i] - dist[j]) * 100));
                    break;
                }
            }
        }
        return g;
    }
}
