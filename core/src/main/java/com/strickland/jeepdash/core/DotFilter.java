package com.strickland.jeepdash.core;

/**
 * Where the Map draws the Jeep's dot: the raw GPS fix, lightly smoothed (a small Kalman filter that moves the last position
 * along the GPS speed and heading, then blends in the new fix by its accuracy), and while a route is followed, snapped onto
 * the route line when the fix is close to it. Display only: the drive logs, the way back line and the route tracker keep
 * the raw fixes.
 */
public final class DotFilter {
    /** A fix this close to the followed route is drawn on the route. */
    public static final double SNAP_M = 25;
    /** The smoothed dot never trails the fix by more than its accuracy, or this, whichever is larger. */
    public static final double MAX_LAG_M = 8;
    /** After this long without a fix the filter starts over at the next one. */
    public static final long RESET_MS = 5000;

    private static final double M_PER_DEG = 111_320;

    private boolean has;
    private long lastMs;
    private double sLat, sLon, var, sBrg = Double.NaN;
    private double outLat, outLon, outBrg;
    private boolean snapped;

    public void reset() { has = false; snapped = false; }

    /**
     * One raw fix. accuracyM, speedMps and bearingDeg may be NaN. Returns true when the dot moved.
     */
    public boolean fix(long nowMs, double lat, double lon, double accuracyM, double speedMps, double bearingDeg) {
        if (Double.isNaN(lat) || Double.isNaN(lon)) return false;
        double acc = Double.isNaN(accuracyM) ? 10 : Math.max(3, accuracyM);
        long dtMs = nowMs - lastMs;
        if (!has || dtMs < 0 || dtMs > RESET_MS) {
            sLat = lat;
            sLon = lon;
            var = acc * acc;
        } else {
            double dt = dtMs / 1000.0;
            double kx = M_PER_DEG * Math.cos(Math.toRadians(sLat)), ky = M_PER_DEG;
            double pLat = sLat, pLon = sLon;
            double v = Double.isNaN(speedMps) ? 0 : speedMps;
            if (v >= 1 && !Double.isNaN(bearingDeg)) {          // dead-reckon along the GPS's own speed and heading
                double b = Math.toRadians(bearingDeg);
                pLat += v * dt * Math.cos(b) / ky;
                pLon += v * dt * Math.sin(b) / kx;
            }
            var += Math.pow(1.5 * dt, 2) + Math.pow(0.3 * v * dt, 2);
            double r = acc * acc, k = var / (var + r);
            sLat = pLat + k * (lat - pLat);
            sLon = pLon + k * (lon - pLon);
            var = (1 - k) * var;
            // never let the dot hang back from the real fix
            double dx = (sLon - lon) * kx, dy = (sLat - lat) * ky, d = Math.hypot(dx, dy), lim = Math.max(MAX_LAG_M, acc);
            if (d > lim) {
                sLat = lat + (sLat - lat) * lim / d;
                sLon = lon + (sLon - lon) * lim / d;
            }
        }
        if (!Double.isNaN(bearingDeg)) sBrg = bearingDeg;
        has = true;
        lastMs = nowMs;
        outLat = sLat;
        outLon = sLon;
        outBrg = sBrg;
        snapped = false;
        return true;
    }

    /**
     * Puts the dot on the route when the tracker (fed with the raw fixes) has it on route within {@link #SNAP_M}.
     * Call after {@link #fix}; a null tracker leaves the smoothed dot.
     */
    public void snap(NavTracker t) {
        snapped = false;
        if (!has || t == null || !t.matched() || t.offRoute() || t.offM() > SNAP_M) return;
        NavRoute r = t.route();
        int i = t.segment();
        if (i < 0 || i + 1 >= r.size()) return;
        double[] p = r.pointAt(t.alongM());
        if (p == null || Double.isNaN(p[0])) return;
        outLat = p[0];
        outLon = p[1];
        outBrg = LineSimplify.bearing(r.lat[i], r.lon[i], r.lat[i + 1], r.lon[i + 1]);
        snapped = true;
    }

    public boolean has() { return has; }
    public double lat() { return outLat; }
    public double lon() { return outLon; }
    /** NaN when no heading is known yet. */
    public double bearing() { return outBrg; }
    public boolean snapped() { return snapped; }
}
