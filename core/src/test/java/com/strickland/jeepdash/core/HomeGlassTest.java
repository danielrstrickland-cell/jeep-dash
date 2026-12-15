package com.strickland.jeepdash.core;

/** Home's glass colours, trip meter, ten-minute series and widget layout. */
public class HomeGlassTest {

    public static void engineStates() {
        T.eq(HomeGlass.OFF, HomeGlass.engineState(null, null), "no rpm is off");
        T.eq(HomeGlass.IDLE, HomeGlass.engineState(702.0, 0.0), "idling");
        T.eq(HomeGlass.CRUISE, HomeGlass.engineState(1800.0, 45.0), "cruising");
        T.eq(HomeGlass.HIGH, HomeGlass.engineState(4000.0, 30.0), "high rpm");
    }

    public static void driftStaysInTheOwnersColours() {
        for (long t = 0; t < HomeGlass.DRIFT_MS * 2; t += 1700)
            for (int i = 0; i < 6; i++) {
                float h = HomeGlass.driftHue(t, i);
                T.ok(h >= HomeGlass.LOW_HUE - 0.01 && h <= HomeGlass.HIGH_HUE + 0.01, "drift in range " + h);
            }
        T.ok(Math.abs(HomeGlass.driftHue(0, 0) - HomeGlass.driftHue(HomeGlass.DRIFT_MS, 0)) < 0.01, "drift loops without a seam");
        T.ok(Math.abs(HomeGlass.driftHue(1000, 0) - HomeGlass.driftHue(1000, 2)) > 1, "widgets are offset");
    }

    public static void codesTurnTheEngineWidgetAmberAndFixedColoursWin() {
        float[] fixed = {Float.NaN, 10f, Float.NaN};
        float[] t = HomeGlass.targets(HomeGlass.Mode.AUTO, 3, 5000, 22, true, HomeGlass.CRUISE, true, 0, fixed);
        T.eq(HomeGlass.AMBER_HUE, t[0], "engine widget amber with codes");
        T.eq(10f, t[1], "fixed hue kept");
        T.ok(t[2] >= HomeGlass.LOW_HUE && t[2] <= HomeGlass.HIGH_HUE, "auto in range");
        float[] e = HomeGlass.targets(HomeGlass.Mode.ENGINE, 1, 0, 12, true, HomeGlass.IDLE, false, 0, null);
        T.ok(e[0] < 180, "idle is green");
        float[] hi = HomeGlass.targets(HomeGlass.Mode.ENGINE, 1, 0, 12, true, HomeGlass.HIGH, false, 0, null);
        T.ok(hi[0] > 260, "high rpm is purple");
        T.eq(HomeGlass.DUSK, HomeGlass.timeHue(19, true), "dusk");
        T.eq(HomeGlass.LATE, HomeGlass.timeHue(3, true), "late night green");
    }

    public static void easingMovesAQuarterTheShortWayRound() {
        HomeGlass g = new HomeGlass();
        T.eq(200f, g.step(new float[]{200})[0], "first jumps");
        float h = g.step(new float[]{240})[0];
        T.ok(Math.abs(h - 210) < 0.01, "a quarter of the way: " + h);
        HomeGlass w = new HomeGlass();
        w.step(new float[]{350});
        float r = w.step(new float[]{10})[0];
        T.ok(Math.abs(r - 355) < 0.01, "wraps the short way: " + r);
    }

    public static void hsvMakesTheRightColours() {
        T.eq(0xFFFF0000, HomeGlass.hsv(0, 1, 1), "red");
        T.eq(0xFF0000FF, HomeGlass.hsv(240, 1, 1), "blue");
        T.eq(HomeGlass.Mode.AUTO, HomeGlass.mode("nonsense"), "unknown mode is auto");
    }

    public static void tripCountsRealMilesAndIdle() {
        TripMeter m = new TripMeter();
        long t = 0;
        for (int i = 0; i <= 3600; i++, t += 1000) m.add(1800.0, 60.0, t);   // an hour at 60
        T.ok(Math.abs(m.miles() - 60) < 0.1, "60 miles: " + m.miles());
        T.ok(Math.abs(m.avgMph() - 60) < 0.5, "avg 60");
        for (int i = 0; i < 120; i++, t += 1000) m.add(700.0, 0.0, t);
        T.ok(Math.abs(m.idleMinutes() - 2) < 0.05, "2 min idle: " + m.idleMinutes());
        for (int i = 0; i < 60; i++, t += 1000) m.add(null, null, t);            // key off, link quiet
        t += TripMeter.NEW_TRIP_AFTER_MS + 1000;
        m.add(700.0, 0.0, t);
        T.ok(m.miles() < 0.01, "new trip after ten minutes off");
        T.ok(m.avgMph() == null, "no average before moving");
    }

    public static void tripGapCountsAtMostFiveSeconds() {
        TripMeter m = new TripMeter();
        m.add(1800.0, 60.0, 0);
        m.add(1800.0, 60.0, 60_000);
        T.ok(Math.abs(m.miles() - 60 * 5 / 3600.0) < 1e-6, "gap capped");
    }

    public static void seriesKeepsTenMinutesEveryTwoSeconds() {
        HomeSeries s = new HomeSeries();
        for (long t = 0; t < 20 * 60_000; t += 500) s.add((double) t, t);
        double[] r = s.recent(20 * 60_000);
        T.ok(r.length >= 299 && r.length <= 301, "about 300 points: " + r.length);
        T.ok(r[0] >= 10 * 60_000 - 2000, "oldest within ten minutes");
        s.add(null, 30 * 60_000);
        T.eq(0, s.recent(40 * 60_000).length, "old points drop out");
    }

    public static void layoutParsesSavesAndKeepsApps() {
        HomeLayout d = HomeLayout.parse(null);
        T.eq(HomeLayout.DEFAULT, d.format(), "default round trip");
        T.eq(5, d.all().size(), "five default widgets");
        HomeLayout l = HomeLayout.parse("engine@200|map|trip");
        T.ok(l.find(HomeLayout.APPS) != null, "apps put back");
        T.eq(200f, l.find(HomeLayout.ENGINE).hue, "hue kept");
        T.ok(!l.remove(l.find(HomeLayout.APPS)), "apps cannot be removed");
        T.ok(l.remove(l.find(HomeLayout.MAP)), "map removed");
        l.add(new HomeLayout.Widget(HomeLayout.VALUE, "coolant", Float.NaN));
        T.eq("value:coolant", l.cols.get(1).get(0).key(), "added to the emptiest column");
        T.eq("engine@200|value:coolant|trip,apps", l.format(), "saved");
        HomeLayout b = HomeLayout.parse("bogus,value|value:rpm@x|");
        T.eq("|value:rpm|apps", b.format(), "bad parts skipped");
        HomeLayout m = HomeLayout.parse("engine|map,music|trip,apps");
        m.move(m.find(HomeLayout.MUSIC), -1);
        T.eq("engine|music,map|trip,apps", m.format(), "moved up");
    }
}
