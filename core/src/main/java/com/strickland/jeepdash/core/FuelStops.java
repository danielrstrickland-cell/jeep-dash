package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Gas stations along a route, from the offline map's own points of interest (OpenMapTiles poi class "fuel", kept in the search index): the ones
 * within a few hundred metres of the route line, in the order they come up ahead. Range is NOT worked out here: it would need the tank level in
 * gallons, which no reading of this car gives (only the sender's volts), so the list shows distances only.
 */
public final class FuelStops {
    private FuelStops() { }

    public static final double DEFAULT_OFF_M = 600;

    public static final class Stop {
        public final String name;
        public final double lat, lon, alongM, offM;
        Stop(String name, double lat, double lon, double alongM, double offM) { this.name = name; this.lat = lat; this.lon = lon; this.alongM = alongM; this.offM = offM; }
    }

    /**
     * Stops (each {lat, lon} with a name) that lie within maxOffM of the route line and are not behind fromAlongM, nearest ahead first. The route is
     * its points and running distances (as in {@link NavRoute}).
     */
    public static List<Stop> along(double[] rLat, double[] rLon, double[] rDist, double fromAlongM, List<String> names, List<double[]> pts, double maxOffM) {
        List<Stop> out = new ArrayList<>();
        for (int k = 0; k < pts.size(); k++) {
            double la = pts.get(k)[0], lo = pts.get(k)[1];
            double best = Double.MAX_VALUE, bestAlong = 0;
            for (int i = 0; i + 1 < rLat.length; i++) {
                if (rDist[i + 1] < fromAlongM - 50) continue;
                double[] n = LineSimplify.nearest(la, lo, rLat[i], rLon[i], rLat[i + 1], rLon[i + 1]);
                if (n[0] < best) { best = n[0]; bestAlong = rDist[i] + n[1] * (rDist[i + 1] - rDist[i]); }
            }
            if (best <= maxOffM && bestAlong >= fromAlongM) out.add(new Stop(names.get(k), la, lo, bestAlong, best));
        }
        out.sort((a, b) -> Double.compare(a.alongM, b.alongM));
        // the same name twice within 150 m is one station (a tile edge repeat)
        List<Stop> dedup = new ArrayList<>();
        for (Stop s : out) {
            boolean dup = false;
            for (Stop t : dedup) if (t.name.equalsIgnoreCase(s.name) && TrailLog.metres(t.lat, t.lon, s.lat, s.lon) < 150) dup = true;
            if (!dup) dedup.add(s);
        }
        return dedup;
    }

    /** "Shell · 3.2 mi ahead · 150 ft off the route". */
    public static String text(Stop s, double fromAlongM) {
        return (s.name.isEmpty() ? "Gas station" : s.name) + " · " + MapSearch.distanceText(Math.max(0, s.alongM - fromAlongM)) + " ahead · "
                + (s.offM < 30 ? "on the route" : MapSearch.distanceText(s.offM) + " off the route");
    }
}
