package com.strickland.jeepdash.core;

public class StallWatchTest {
    private static LiveValues vals(double rpm, double batt, double map, double stft, double coolant, long t) {
        LiveValues v = new LiveValues();
        v.put("rpm", rpm, t); v.put("batt_v", batt, t); v.put("map_kpa", map, t);
        v.put("stft", stft, t); v.put("coolant", coolant, t);
        return v;
    }

    private static StallWatch.Event run(double coolant, double[][] steps) {
        // steps: rpm, batt, map, stft per 200 ms
        StallWatch w = new StallWatch();
        StallWatch.Event ev = null;
        long t = 1000;
        for (double[] s : steps) {
            StallWatch.Event e = w.sample(vals(s[0], s[1], s[2], s[3], coolant, t), t);
            if (e != null && ev == null) ev = e;
            t += 200;
        }
        return ev;
    }

    private static double[][] steady(int n) {
        double[][] a = new double[n][];
        for (int i = 0; i < n; i++) a[i] = new double[]{700, 13.9, 46, -4};
        return a;
    }

    private static double[][] cat(double[][] a, double[][] b) {
        double[][] r = new double[a.length + b.length][];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    public static void crankSensorCutout() {
        StallWatch.Event e = run(196, cat(steady(15), new double[][]{{300, 13.9, 46, -4}, {0, 13.9, 46, -4}}));
        T.ok(e != null, "caught");
        T.eq(StallWatch.Cause.CRANK, e.cause, "crank sensor");
    }

    public static void batteryDipFirst() {
        StallWatch.Event e = run(196, cat(steady(15), new double[][]{{690, 12.9, 46, -4}, {640, 12.3, 46, -4}, {300, 12.0, 46, -4}, {0, 12.0, 46, -4}}));
        T.eq(StallWatch.Cause.BATTERY, e.cause, "battery cables");
    }

    public static void fuelDriftFirst() {
        StallWatch.Event e = run(196, cat(steady(15), new double[][]{{700, 13.9, 52, -12}, {690, 13.9, 58, -22}, {600, 13.9, 60, -24}, {300, 13.9, 60, -24}, {0, 13.9, 60, -24}}));
        T.eq(StallWatch.Cause.FUEL, e.cause, "fuel");
    }

    public static void noSpeedReadingCountsAsStopped() {
        StallWatch.Event e = run(196, cat(steady(15), new double[][]{{300, 13.9, 46, -4}, {0, 13.9, 46, -4}}));
        T.ok(e.stopped, "no speed read: stopped, so it may be the key");
        T.ok(e.reason().endsWith("-stopped"), "capture name says so");
    }

    public static void coldEngineIsNotWatched() {
        StallWatch.Event e = run(120, cat(steady(15), new double[][]{{300, 13.9, 46, -4}, {0, 13.9, 46, -4}}));
        T.ok(e == null, "not armed below warm");
    }

    public static void steadyIdleIsQuiet() {
        T.ok(run(196, steady(60)) == null, "no event");
    }

    public static void onlyTheWatchedValues() {
        T.eq(11, StallWatch.IDS.size(), "eleven values");
        for (String id : StallWatch.IDS) T.ok(Catalog.byId(id) != null && Catalog.byId(id).sciIds != null, id + " on the Jeep line");
    }
}
