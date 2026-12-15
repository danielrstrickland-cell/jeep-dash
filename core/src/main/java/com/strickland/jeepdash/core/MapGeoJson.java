package com.strickland.jeepdash.core;

import java.util.Locale;

/** GeoJSON text for the map's moving layers: the colored drive, the way back line, the Jeep arrow. */
public final class MapGeoJson {
    private MapGeoJson() { }

    public static final String EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}";

    private static void pt(StringBuilder sb, double lat, double lon) { sb.append(String.format(Locale.US, "[%.6f,%.6f]", lon, lat)); }

    /**
     * The drive as LineStrings, each run of the same colour one feature with a "c" property (the colour), from the recorded
     * values of the chosen metric (one per point, NaN for none). A segment's value is the mean of its two ends; a
     * segment with a missing end is gray. A jump of more than {@link DrivePositions#GAP_M} metres is not drawn.
     */
    public static String segments(DrivePositions.Track t, double[] values, SegmentColors.Metric m) { return segments(t, values, m, 0); }

    /** The same, with each run thinned to tolM metres (Douglas-Peucker on the CPU; 0 keeps every point). Run ends always stay, so colors meet. */
    public static String segments(DrivePositions.Track t, double[] values, SegmentColors.Metric m, double tolM) {
        double[] la = null, lo = null;
        if (tolM > 0) {
            la = new double[t.size()];
            lo = new double[t.size()];
            for (int i = 0; i < la.length; i++) { la[i] = t.lat(i); lo[i] = t.lon(i); }
        }
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        int n = t.size();
        boolean first = true;
        int runStart = -1;
        String runColor = null;
        for (int i = 1; i <= n; i++) {
            String col = null;
            if (i < n) {
                double d = TrailLog.metres(t.lat(i - 1), t.lon(i - 1), t.lat(i), t.lon(i));
                if (d <= DrivePositions.GAP_M) {
                    double a = values[i - 1], b = values[i];
                    col = SegmentColors.colorFor(m, Double.isNaN(a) || Double.isNaN(b) ? Double.NaN : (a + b) / 2);
                }
            }
            if (runColor != null && !runColor.equals(col)) {                 // close the run that ended at point i-1
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"type\":\"Feature\",\"properties\":{\"c\":\"").append(runColor).append("\"},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
                boolean[] keep = la == null ? null : LineSimplify.keep(la, lo, runStart, i - 1, tolM);
                boolean any = false;
                for (int k = runStart; k < i; k++) {
                    if (keep != null && !keep[k - runStart]) continue;
                    if (any) sb.append(',');
                    any = true;
                    pt(sb, t.lat(k), t.lon(k));
                }
                sb.append("]}}");
                runColor = null;
            }
            if (col != null && runColor == null) {
                runColor = col;
                runStart = i - 1;
            }
        }
        return sb.append("]}").toString();
    }

    /** One LineString through the points (nothing under two points). */
    public static String line(double[] lat, double[] lon, int count) {
        if (count < 2) return EMPTY;
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append(',');
            pt(sb, lat[i], lon[i]);
        }
        return sb.append("]}}]}").toString();
    }

    /** One LineString through the points, thinned to tolM metres first (Douglas-Peucker on the CPU). */
    public static String line(double[] lat, double[] lon, int count, double tolM) {
        if (count < 2) return EMPTY;
        if (tolM <= 0) return line(lat, lon, count);
        int[] k = LineSimplify.indices(lat, lon, count, tolM);
        double[] a = new double[k.length], b = new double[k.length];
        for (int i = 0; i < k.length; i++) { a[i] = lat[k[i]]; b[i] = lon[k[i]]; }
        return line(a, b, k.length);
    }

    /**
     * The route still to drive: one LineString from point fromIndex to the end (thinned to tolM metres) and a Point at the destination.
     * The part already driven is left out, so the purple line ends at the Jeep.
     */
    public static String route(NavRoute r, int fromIndex, double tolM) {
        if (r == null) return EMPTY;
        int from = Math.max(0, Math.min(r.size() - 2, fromIndex));
        boolean[] keep = LineSimplify.keep(r.lat, r.lon, from, r.size() - 1, tolM);
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        boolean any = false;
        for (int i = from; i < r.size(); i++) {
            if (!keep[i - from]) continue;
            if (any) sb.append(',');
            any = true;
            pt(sb, r.lat[i], r.lon[i]);
        }
        sb.append("]}},{\"type\":\"Feature\",\"properties\":{\"n\":").append(jstr(r.destName)).append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":");
        pt(sb, r.destLat, r.destLon);
        return sb.append("}}]}").toString();
    }

    /** The Jeep's point with its heading ("b", degrees) for the arrow's rotation. */
    public static String me(double lat, double lon, double bearing) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{\"b\":");
        sb.append(String.format(Locale.US, "%.1f", Double.isNaN(bearing) ? 0 : bearing)).append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":");
        pt(sb, lat, lon);
        return sb.append("}}]}").toString();
    }

    /** Polygons (the download area and its parts) with a "n" label property. */
    public static String polygons(java.util.List<GeoPoly> polys, int highlight) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        for (int i = 0; i < polys.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"type\":\"Feature\",\"properties\":{\"n\":").append(i + 1).append(",\"on\":").append(i == highlight)
                    .append("},\"geometry\":").append(polys.get(i).geoJsonGeometry()).append('}');
        }
        return sb.append("]}").toString();
    }

    /** Heading as "NE 58" style text pieces. */
    public static String compass(double deg) {
        if (Double.isNaN(deg)) return "--";
        String[] n = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        double d = ((deg % 360) + 360) % 360;
        return n[(int) Math.floor((d + 22.5) / 45) % 8] + " " + (Math.round(d) % 360) + "°";
    }

    /** Miles from metres, one decimal, for "Way back: 2.2 mi". */
    public static String miles(double metres) { return String.format(Locale.US, "%.1f mi", metres / 1609.344); }

    private static String jstr(String v) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else if (c < 0x20) sb.append(' ');
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    /** The saved spots as points: "n" is the name, "c" the category color, "id" the spot id. */
    public static String spots(java.util.List<Spot> spots) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"type\":\"Feature\",\"properties\":{\"n\":").append(jstr(s.title())).append(",\"c\":").append(jstr(s.category.color))
                    .append(",\"id\":").append(jstr(s.id)).append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":");
            pt(sb, s.lat, s.lon);
            sb.append("}}");
        }
        return sb.append("]}").toString();
    }

    /** One pin (the search result or a long-pressed spot) with a label. */
    public static String pin(double lat, double lon, String label) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{\"n\":")
                .append(jstr(label == null ? "" : label)).append("},\"geometry\":{\"type\":\"Point\",\"coordinates\":");
        pt(sb, lat, lon);
        return sb.append("}}]}").toString();
    }
}
