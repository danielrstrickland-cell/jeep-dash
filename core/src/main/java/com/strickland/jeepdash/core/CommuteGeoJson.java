package com.strickland.jeepdash.core;

import java.util.Locale;

/** The commute lines for the map: his usual way colored stretch by stretch, a router way dashed, and short labels. */
public final class CommuteGeoJson {
    private CommuteGeoJson() { }

    private static void pt(StringBuilder sb, double lat, double lon) { sb.append(String.format(Locale.US, "[%.6f,%.6f]", lon, lat)); }

    /**
     * One of his trips, each stretch in its pace color (green, yellow, red against that stretch's best; gray where there are
     * fewer than 3 timings or the stretch is the untimed start or end). Each piece is thinned to tolM metres.
     */
    public static String colored(CommuteStats.Analysis a, CommuteStats.TripRun run, int bucket, double tolM) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        CommuteTrips.Trip t = run.trip;
        boolean first = true;
        for (int k = 0; k < run.stretches.size(); k++) {
            CommuteStretches.Stretch s = run.stretches.get(k);
            CommuteStats.Pace p = run.ids[k] < 0 ? CommuteStats.Pace.UNKNOWN : CommuteStats.paceOf(a, run.ids[k], bucket);
            if (s.endIdx <= s.startIdx) continue;
            boolean[] keep = LineSimplify.keep(t.lat, t.lon, s.startIdx, s.endIdx, tolM);
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"type\":\"Feature\",\"properties\":{\"c\":\"").append(p.color).append("\"},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
            boolean any = false;
            for (int i = s.startIdx; i <= s.endIdx; i++) {
                if (!keep[i - s.startIdx]) continue;
                if (any) sb.append(',');
                any = true;
                pt(sb, t.lat[i], t.lon[i]);
            }
            sb.append("]}}");
        }
        return sb.append("]}").toString();
    }

    /** A plain line (the router's way), thinned to tolM metres. */
    public static String line(CommuteStretches.Path p, double tolM) {
        boolean[] keep = LineSimplify.keep(p.lat, p.lon, 0, p.size() - 1, tolM);
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        boolean any = false;
        for (int i = 0; i < p.size(); i++) {
            if (!keep[i]) continue;
            if (any) sb.append(',');
            any = true;
            pt(sb, p.lat[i], p.lon[i]);
        }
        return sb.append("]}}]}").toString();
    }

    /** Labels as points with a "t" text. */
    public static String labels(double[] lat, double[] lon, String[] text) {
        StringBuilder sb = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        for (int i = 0; i < lat.length; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"type\":\"Feature\",\"properties\":{\"t\":\"").append(text[i].replace("\\", "\\\\").replace("\"", "\\\"")).append("\"},\"geometry\":{\"type\":\"Point\",\"coordinates\":");
            pt(sb, lat[i], lon[i]);
            sb.append("}}");
        }
        return sb.append("]}").toString();
    }
}
