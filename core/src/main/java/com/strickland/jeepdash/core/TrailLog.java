package com.strickland.jeepdash.core;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Trail log (reads only): the GPS track with altitude, the grade worked out from the altitude change over distance
 * (smoothed, because GPS altitude is noisy), and the body roll and pitch the dash already works out ("roll" and "pitch" in
 * the live values; blank when the dash is not producing them). Written as GPX 1.1 with the extra values in an extensions
 * block, for the trail-mapping apps that read GPX. A point is kept only after the Jeep has moved {@link #MIN_STEP_M}, so a
 * long stop does not fill the file.
 */
public final class TrailLog {
    public static final String GRADE = "grade_pct", ALTITUDE = "altitude_ft";
    static final double MIN_STEP_M = 4, M_TO_FT = 3.28084, MPS_TO_MPH = 2.23694;
    /** The altitude is low-passed with this time constant (s); the grade is the smoothed altitude change over at least this far. */
    static final double ALT_TAU_S = 6, GRADE_SPAN_M = 40, MAX_GRADE_PCT = 60;
    /** A fix worse than this many metres is ignored. */
    public static final double MAX_ACCURACY_M = 30;

    public static final class Point {
        public final double lat, lon, altM, smoothAltM, grade, speedMph, roll, pitch;   // NaN when unknown
        public final long wallMs;
        public final double distM;
        Point(double lat, double lon, double altM, double smoothAltM, double grade, double speedMph, double roll, double pitch, long wallMs, double distM) {
            this.lat = lat; this.lon = lon; this.altM = altM; this.smoothAltM = smoothAltM; this.grade = grade; this.speedMph = speedMph;
            this.roll = roll; this.pitch = pitch; this.wallMs = wallMs; this.distM = distM;
        }
    }

    private final List<Point> points = new ArrayList<>();
    private double dist, smooth = Double.NaN, lastGrade = Double.NaN;
    private long lastFixWall = Long.MIN_VALUE;
    private double lastLat = Double.NaN, lastLon = Double.NaN;

    public synchronized int size() { return points.size(); }
    public synchronized List<Point> points() { return new ArrayList<>(points); }
    public synchronized double distanceM() { return dist; }

    /** The smoothed grade in percent now, NaN until the Jeep has gone {@link #GRADE_SPAN_M}. */
    public synchronized double grade() { return lastGrade; }

    /** The smoothed altitude in feet, NaN with no altitude yet. */
    public synchronized double altitudeFt() { return Double.isNaN(smooth) ? Double.NaN : smooth * M_TO_FT; }

    /** Metres between two points (haversine). */
    public static double metres(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371000, p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /**
     * One GPS fix. altM and accuracyM may be NaN (no altitude, unknown accuracy), speedMps NaN without speed; roll and
     * pitch are the dash's own readings in degrees or NaN. Returns true when the fix made a new point.
     */
    public synchronized boolean fix(long wallMs, double lat, double lon, double altM, double accuracyM, double speedMps, double roll, double pitch) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return false;
        if (!Double.isNaN(accuracyM) && accuracyM > MAX_ACCURACY_M) return false;
        if (!Double.isNaN(altM)) {
            if (Double.isNaN(smooth) || lastFixWall == Long.MIN_VALUE) smooth = altM;
            else {
                double dt = Math.max(0, (wallMs - lastFixWall) / 1000.0);
                smooth += (altM - smooth) * (1 - Math.exp(-dt / ALT_TAU_S));
            }
        }
        lastFixWall = wallMs;
        double step = Double.isNaN(lastLat) ? 0 : metres(lastLat, lastLon, lat, lon);
        if (!Double.isNaN(lastLat) && step < MIN_STEP_M) return false;
        dist += step;
        lastLat = lat;
        lastLon = lon;
        double grade = Double.NaN;
        if (!Double.isNaN(smooth)) {
            // the smoothed altitude change over the last GRADE_SPAN_M of track
            for (int i = points.size() - 1; i >= 0; i--) {
                Point q = points.get(i);
                if (Double.isNaN(q.smoothAltM)) continue;
                if (dist - q.distM >= GRADE_SPAN_M) {
                    grade = (smooth - q.smoothAltM) / (dist - q.distM) * 100;
                    grade = Math.max(-MAX_GRADE_PCT, Math.min(MAX_GRADE_PCT, grade));
                    break;
                }
            }
        }
        if (!Double.isNaN(grade)) lastGrade = grade;
        points.add(new Point(lat, lon, altM, smooth, grade, Double.isNaN(speedMps) ? Double.NaN : speedMps * MPS_TO_MPH, roll, pitch, wallMs, dist));
        return true;
    }

    /** Gauge values now: grade and altitude, written into the live values by the link service. */
    public synchronized void publish(LiveValues v, long now) {
        if (!Double.isNaN(lastGrade)) v.put(GRADE, lastGrade, now);
        double ft = altitudeFt();
        if (!Double.isNaN(ft)) v.put(ALTITUDE, ft, now);
    }

    /** The track as GPX 1.1 with roll, pitch, grade and speed in extensions ("jd" namespace); null with no points. */
    public synchronized String gpx(Vehicle vehicle, String name) {
        if (points.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"Jeep Dash\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:jd=\"https://jeepdash.invalid/gpx/1\">\n");
        sb.append(" <metadata><name>").append(esc(name)).append("</name><desc>vehicle=").append(esc(vehicle.logTag()))
                .append("; distance_m=").append(String.format(Locale.US, "%.0f", dist))
                .append("; duration_s=").append(Math.max(0, (points.get(points.size() - 1).wallMs - points.get(0).wallMs) / 1000))
                .append("; grade is smoothed altitude change over distance; roll and pitch are the dash's own estimates when the dash produced them</desc><time>")
                .append(Instant.ofEpochMilli(points.get(0).wallMs)).append("</time></metadata>\n");
        sb.append(" <trk><name>").append(esc(name)).append("</name><type>").append(esc(vehicle.logTag())).append("</type><trkseg>\n");
        for (Point p : points) {
            sb.append("  <trkpt lat=\"").append(String.format(Locale.US, "%.7f", p.lat)).append("\" lon=\"").append(String.format(Locale.US, "%.7f", p.lon)).append("\">");
            if (!Double.isNaN(p.altM)) sb.append("<ele>").append(String.format(Locale.US, "%.1f", p.altM)).append("</ele>");
            sb.append("<time>").append(Instant.ofEpochMilli(p.wallMs)).append("</time><extensions>");
            ext(sb, "vehicle", vehicle.logTag());
            if (!Double.isNaN(p.grade)) ext(sb, "grade", String.format(Locale.US, "%.1f", p.grade));
            if (!Double.isNaN(p.roll)) ext(sb, "roll", String.format(Locale.US, "%.1f", p.roll));
            if (!Double.isNaN(p.pitch)) ext(sb, "pitch", String.format(Locale.US, "%.1f", p.pitch));
            if (!Double.isNaN(p.speedMph)) ext(sb, "speed_mph", String.format(Locale.US, "%.1f", p.speedMph));
            sb.append("</extensions></trkpt>\n");
        }
        sb.append(" </trkseg></trk>\n</gpx>\n");
        return sb.toString();
    }

    private static void ext(StringBuilder sb, String tag, String value) { sb.append("<jd:").append(tag).append('>').append(value).append("</jd:").append(tag).append('>'); }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }
}
