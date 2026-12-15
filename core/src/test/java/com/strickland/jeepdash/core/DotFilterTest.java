package com.strickland.jeepdash.core;

import java.util.Random;

/** The Map dot's smoothing and snap to the route (display only). */
public class DotFilterTest {
    private static final double LA = 26.7153, LO = -80.0534, KY = 111_320, KX = 111_320 * Math.cos(Math.toRadians(LA));

    /** Heading north at 15 m/s with 6 m GPS scatter: the smoothed dot is closer to the true path than the raw fixes. */
    public static void smoothsScatter() {
        Random rnd = new Random(7);
        DotFilter f = new DotFilter();
        double rawErr = 0, dotErr = 0;
        int n = 0;
        for (int s = 0; s < 120; s++) {
            double trueLat = LA + 15.0 * s / KY;
            double lat = trueLat + rnd.nextGaussian() * 6 / KY, lon = LO + rnd.nextGaussian() * 6 / KX;
            f.fix(s * 1000L, lat, lon, 6, 15, 0);
            if (s < 10) continue;
            rawErr += Math.pow((lat - trueLat) * KY, 2) + Math.pow((lon - LO) * KX, 2);
            dotErr += Math.pow((f.lat() - trueLat) * KY, 2) + Math.pow((f.lon() - LO) * KX, 2);
            n++;
        }
        rawErr = Math.sqrt(rawErr / n);
        dotErr = Math.sqrt(dotErr / n);
        T.ok(dotErr < rawErr * 0.8, "smoothed " + Math.round(dotErr) + " m vs raw " + Math.round(rawErr) + " m");
    }

    /** It never hangs back more than the accuracy from a fix, and starts over after a gap. */
    public static void noLagAndReset() {
        DotFilter f = new DotFilter();
        f.fix(0, LA, LO, 5, 0, Double.NaN);
        f.fix(1000, LA + 100 / KY, LO, 5, 0, Double.NaN);       // jumped 100 m standing still (a real move the speed missed)
        double d = (LA + 100 / KY - f.lat()) * KY;
        T.ok(d <= DotFilter.MAX_LAG_M + 0.01, "lag " + d);
        f.fix(10_000, LA, LO, 5, 0, Double.NaN);
        T.near(LA, f.lat(), 1e-9, "reset after a gap");
    }

    /** Close to the route the dot sits on it with the road's heading; far from it, it does not. */
    public static void snapsToRoute() {
        double[] lat = new double[21], lon = new double[21];
        for (int i = 0; i <= 20; i++) { lat[i] = LA; lon[i] = LO + 20.0 * i / KX; }    // a road due east, 400 m
        NavRoute r = NavRoute.fromHints(NavRoute.Kind.CAR, lat, lon, null, null, null, null, "test");
        NavTracker t = new NavTracker(r);
        DotFilter f = new DotFilter();
        double fLat = LA + 12 / KY, fLon = LO + 150 / KX;          // 12 m north of the road
        t.update(0, fLat, fLon, 10, 8);
        f.fix(0, fLat, fLon, 8, 10, 85);
        f.snap(t);
        T.ok(f.snapped(), "snapped");
        T.near(LA, f.lat(), 1e-7, "on the road");
        T.near(90, f.bearing(), 0.5, "road heading");
        DotFilter g = new DotFilter();
        double far = LA + 35 / KY;
        NavTracker t2 = new NavTracker(r);
        t2.update(0, far, fLon, 10, 8);
        g.fix(0, far, fLon, 8, 10, 85);
        g.snap(t2);
        T.ok(!g.snapped(), "35 m off: not snapped");
        g.snap(null);
        T.ok(!g.snapped() && Math.abs(g.lat() - far) < 1e-9, "no route: the smoothed dot");
    }
}
