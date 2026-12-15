package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Map release 3: route steps, following a route, the way back's turns, voice timing, line thinning, routing files, the drawing budget. */
public class NavTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static void near(double a, double b, double tol, String what) { if (!(Math.abs(a - b) <= tol)) throw new AssertionError(what + ": " + a + " vs " + b); }

    // West Palm Beach: one degree of latitude is 111,195 m on the sphere the app measures with
    private static final double LAT0 = 26.7153, LON0 = -80.0534, M_LAT = 1 / 111194.93, M_LON = 1 / (111194.93 * Math.cos(Math.toRadians(LAT0)));

    /** A path from metre offsets (east, north) around West Palm Beach, a point every stepM. */
    private static double[][] path(double stepM, double... en) {
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i + 3 < en.length; i += 2) {
            double e0 = en[i], n0 = en[i + 1], e1 = en[i + 2], n1 = en[i + 3];
            double len = Math.hypot(e1 - e0, n1 - n0);
            int k = Math.max(1, (int) Math.round(len / stepM));
            for (int j = i == 0 ? 0 : 1; j <= k; j++) pts.add(new double[]{LAT0 + (n0 + (n1 - n0) * j / k) * M_LAT, LON0 + (e0 + (e1 - e0) * j / k) * M_LON});
        }
        double[] la = new double[pts.size()], lo = new double[pts.size()];
        for (int i = 0; i < la.length; i++) { la[i] = pts.get(i)[0]; lo[i] = pts.get(i)[1]; }
        return new double[][]{la, lo};
    }

    /** North 400 m, east 600 m, north 300 m, with hints at the two corners. */
    private static NavRoute lRoute() {
        double[][] p = path(20, 0, 0, 0, 400, 600, 400, 600, 700);
        double[] t = new double[p[0].length];
        for (int i = 0; i < t.length; i++) t[i] = i * 2.0;                  // 20 m every 2 s = 10 m/s
        return NavRoute.fromHints(NavRoute.Kind.CAR, p[0], p[1], t, new int[]{20, 50}, new int[]{5, 2}, new int[]{0, 0}, "Publix");
    }

    public static void stepsFromVoiceHints() {
        NavRoute r = lRoute();
        check(r.steps.size() == 3, "two turns and the arrival: " + r.steps.size());
        check(r.steps.get(0).turn == NavRoute.Turn.RIGHT && r.steps.get(1).turn == NavRoute.Turn.LEFT && r.steps.get(2).turn == NavRoute.Turn.ARRIVE, "turns");
        near(r.steps.get(0).atM, 400, 1, "first turn at");
        near(r.steps.get(1).atM, 1000, 2, "second turn at");
        near(r.totalM(), 1300, 2, "total");
        near(r.totalS(), 130, 0.1, "time");
        check(r.steps.get(2).text().equals("Arrive at Publix"), r.steps.get(2).text());
        r.steps.get(0).street = "Okeechobee Boulevard";
        check(r.steps.get(0).text().equals("Turn right onto Okeechobee Boulevard"), r.steps.get(0).text());
    }

    public static void everyRouterCommandHasATurn() {
        NavRoute.Turn[] want = {null, NavRoute.Turn.CONTINUE, NavRoute.Turn.LEFT, NavRoute.Turn.SLIGHT_LEFT, NavRoute.Turn.SHARP_LEFT, NavRoute.Turn.RIGHT, NavRoute.Turn.SLIGHT_RIGHT,
                NavRoute.Turn.SHARP_RIGHT, NavRoute.Turn.KEEP_LEFT, NavRoute.Turn.KEEP_RIGHT, NavRoute.Turn.UTURN, NavRoute.Turn.UTURN, null, NavRoute.Turn.ROUNDABOUT, NavRoute.Turn.ROUNDABOUT,
                NavRoute.Turn.UTURN, null, NavRoute.Turn.EXIT_LEFT, NavRoute.Turn.EXIT_RIGHT};
        for (int c = 0; c < want.length; c++) check(NavRoute.turnOf(c) == want[c], "command " + c);
        check(NavRoute.turnOf(100) == null && NavRoute.turnOf(-1) == null, "unknown commands are dropped");
    }

    public static void badHintsAreDroppedAndRoundaboutKeepsItsExit() {
        double[][] p = path(20, 0, 0, 0, 400);
        NavRoute r = NavRoute.fromHints(NavRoute.Kind.JEEP, p[0], p[1], null, new int[]{5, 3, 99, -1, 10, 12, 20}, new int[]{13, 2, 2, 2, 12, 14, 5}, new int[]{2, 0, 0, 0, 0, -3, 0}, null);
        // index 3 is behind index 5, 99 and -1 are outside, command 12 says nothing, index 20 is the last point (the arrival)
        check(r.steps.size() == 3, "kept " + r.steps.size());
        check(r.steps.get(0).turn == NavRoute.Turn.ROUNDABOUT && r.steps.get(0).exit == 2, "exit 2");
        check(r.steps.get(0).text().equals("Roundabout: 2nd exit"), r.steps.get(0).text());
        check(r.steps.get(1).exit == 3, "a left-hand roundabout's exit count is positive");
        check(Double.isNaN(r.totalS()), "no times given");
        check(r.steps.get(2).text().equals("Arrive"), "no name: " + r.steps.get(2).text());
        check(NavRoute.fromHints(NavRoute.Kind.CAR, new double[]{1}, new double[]{1}, null, null, null, null, "") == null, "one point is no route");
        check(NavRoute.ordinal(1).equals("1st") && NavRoute.ordinal(2).equals("2nd") && NavRoute.ordinal(3).equals("3rd") && NavRoute.ordinal(4).equals("4th")
                && NavRoute.ordinal(11).equals("11th") && NavRoute.ordinal(22).equals("22nd"), "ordinals");
    }

    public static void followingARoute() {
        NavRoute r = lRoute();
        NavTracker t = new NavTracker(r);
        check(!t.update(0, LAT0 + 100 * M_LAT, LON0 + 3 * M_LON, 10, 5), "3 m beside the line is on route");
        near(t.alongM(), 100, 1, "along");
        near(t.offM(), 3, 0.5, "off");
        check(t.next().turn == NavRoute.Turn.RIGHT, "next");
        near(t.toNextM(), 300, 1, "to next");
        near(t.remainingM(), 1200, 2, "left");
        near(t.remainingS(), 120, 1, "time left from the router's times");
        // round the first corner
        t.update(1000, LAT0 + 400 * M_LAT, LON0 + 30 * M_LON, 10, 5);
        check(t.next().turn == NavRoute.Turn.LEFT, "past the first turn the second is next");
        near(t.toNextM(), 570, 2, "to the second");
        check(t.after().turn == NavRoute.Turn.ARRIVE, "then the arrival");
        // the end
        t.update(2000, LAT0 + 690 * M_LAT, LON0 + 600 * M_LON, 3, 5);
        check(t.arrived() && t.next().turn == NavRoute.Turn.ARRIVE && t.after() == null, "arrived within 30 m of the end");
    }

    public static void offRouteNeedsFortyMetresForFiveSeconds() {
        NavRoute r = lRoute();
        NavTracker t = new NavTracker(r);
        t.update(0, LAT0 + 100 * M_LAT, LON0, 10, 5);
        // 39 m off: never
        for (int s = 1; s <= 10; s++) check(!t.update(s * 1000, LAT0 + (100 + s * 10) * M_LAT, LON0 - 39 * M_LON, 10, 5), "39 m is on route");
        check(!t.offRoute(), "still on");
        // 60 m off for 4 s, then back: never
        for (int s = 11; s <= 15; s++) check(!t.update(s * 1000, LAT0 + 250 * M_LAT, LON0 - 60 * M_LON, 10, 5), "under 5 s");
        check(!t.update(16000, LAT0 + 260 * M_LAT, LON0, 10, 5) && !t.offRoute(), "came back in time");
        // 60 m off and staying: reported once, at 5 s
        boolean fired = false;
        for (int s = 17; s <= 30; s++) {
            boolean f = t.update(s * 1000, LAT0 + 280 * M_LAT, LON0 - 60 * M_LON, 10, 5);
            if (s < 22) check(!f, "not before 5 s (" + s + ")");
            if (s == 22) check(f, "at 5 s");
            if (s > 22) check(!f, "only once");
            fired |= f;
        }
        check(fired && t.offRoute(), "off route");
        near(t.offM(), 60, 1, "how far off");
        // back on the line clears it
        t.update(31000, LAT0 + 300 * M_LAT, LON0, 10, 5);
        check(!t.offRoute(), "back on route");
    }

    public static void aPoorFixDoesNotCallOffRoute() {
        NavTracker t = new NavTracker(lRoute());
        t.update(0, LAT0 + 100 * M_LAT, LON0, 10, 5);
        for (int s = 1; s <= 20; s++) check(!t.update(s * 1000, LAT0 + 100 * M_LAT, LON0 - 80 * M_LON, 10, 60), "a 60 m accuracy fix is not trusted");
        check(!t.offRoute(), "not off route on poor fixes");
    }

    public static void theMatchDoesNotJumpToARoadThatComesBack() {
        // out 500 m north, across 30 m east, back 500 m south: the two legs are 30 m apart
        double[][] p = path(10, 0, 0, 0, 500, 30, 500, 30, 0);
        NavRoute r = NavRoute.fromHints(NavRoute.Kind.CAR, p[0], p[1], null, null, null, null, "");
        NavTracker t = new NavTracker(r);
        t.update(0, LAT0, LON0, 10, 5);
        // drive the first leg 16 m to the east of it (nearer the return leg): the match must stay on the first leg
        for (int m = 10; m <= 60; m += 10) t.update(m * 100, LAT0 + m * M_LAT, LON0 + 16 * M_LON, 10, 5);
        near(t.alongM(), 60, 2, "still on the way out");
    }

    public static void etaWithoutRouterTimesComesFromRealSpeedOnly() {
        double[][] p = path(20, 0, 0, 0, 1000);
        NavRoute r = NavRoute.fromHints(NavRoute.Kind.CAR, p[0], p[1], null, null, null, null, "");
        NavTracker t = new NavTracker(r);
        t.update(0, LAT0, LON0, Double.NaN, 5);
        check(Double.isNaN(t.remainingS()), "no speed, no guess");
        for (int s = 1; s <= 40; s++) t.update(s * 1000, LAT0 + s * 10 * M_LAT, LON0, 10, 5);
        near(t.remainingS(), 60, 3, "600 m left at 10 m/s");
        check(NavTracker.durationText(Double.NaN).equals("--") && NavTracker.durationText(50).equals("1 min") && NavTracker.durationText(725).equals("12 min")
                && NavTracker.durationText(3900).equals("1 h 05 min"), "duration words");
        java.util.TimeZone ny = java.util.TimeZone.getTimeZone("America/New_York");
        check(NavTracker.arrivalText(1797350400000L, 600, ny).equals("11:10 AM"), NavTracker.arrivalText(1797350400000L, 600, ny));       // 2026-12-15 16:00 UTC + 10 min
        check(NavTracker.arrivalText(0, Double.NaN, ny).equals("--"), "unknown");
    }

    public static void wayBackTurnsComeFromTheBreadcrumb() {
        // recorded: north 300 m, right (east) 400 m, left (north) 200 m. Driven back: south, RIGHT onto the east-west leg (heading west), LEFT (south).
        double[][] p = path(4, 0, 0, 0, 300, 400, 300, 400, 500);
        long[] wall = new long[p[0].length];
        for (int i = 0; i < wall.length; i++) wall[i] = 1000000L + i * 400L;             // 4 m every 0.4 s = 10 m/s
        NavRoute r = NavRoute.fromBreadcrumb(p[0], p[1], wall, "Start of this drive");
        check(r != null && r.kind == NavRoute.Kind.BACK, "a way back");
        near(r.totalM(), 900, 3, "same length as the way out");
        near(r.lat[0], p[0][p[0].length - 1], 1e-9, "starts where the recording ended");
        near(r.destLat, LAT0, 1e-9, "ends where it began");
        check(r.steps.size() == 3, "two turns and the arrival: " + r.steps.size());
        check(r.steps.get(0).turn == NavRoute.Turn.RIGHT, "first " + r.steps.get(0).turn);
        check(r.steps.get(1).turn == NavRoute.Turn.LEFT, "second " + r.steps.get(1).turn);
        near(r.steps.get(0).atM, 200, 6, "first turn at");
        near(r.steps.get(1).atM, 600, 6, "second turn at");
        near(r.totalS(), 90, 3, "the time out, turned around");
        check(r.size() < 20, "the recorded points are thinned: " + r.size());
    }

    public static void wayBackIgnoresBendsAndWobbleAndStops() {
        // a gentle bend (20 degrees) and GPS wobble of a metre: no turn
        List<Double> en = new ArrayList<>();
        for (int i = 0; i <= 100; i++) { en.add(i % 2 == 0 ? 0.8 : -0.8); en.add(i * 5.0); }
        for (int i = 1; i <= 100; i++) { en.add(i * 5 * Math.sin(Math.toRadians(20))); en.add(500 + i * 5 * Math.cos(Math.toRadians(20))); }
        double[] flat = new double[en.size()];
        for (int i = 0; i < flat.length; i++) flat[i] = en.get(i);
        double[][] p = path(5, flat);
        long[] wall = new long[p[0].length];
        for (int i = 0; i < wall.length; i++) wall[i] = i * 500L + (i > 50 ? 600000L : 0);   // a ten minute stop half way
        NavRoute r = NavRoute.fromBreadcrumb(p[0], p[1], wall, "");
        check(r.steps.size() == 1 && r.steps.get(0).turn == NavRoute.Turn.ARRIVE, "no turns on a bend: " + r.steps.size());
        check(r.totalS() < 150, "the stop is not counted into the way back: " + r.totalS());
        check(NavRoute.fromBreadcrumb(new double[]{LAT0, LAT0 + 5 * M_LAT}, new double[]{LON0, LON0}, null, "") == null, "5 m is no way back");
        check(NavRoute.fromBreadcrumb(new double[]{LAT0}, new double[]{LON0}, null, "") == null, "one point");
    }

    public static void turnNamesFromAngles() {
        check(NavRoute.turnOfAngle(20) == null && NavRoute.turnOfAngle(-34) == null, "a bend");
        check(NavRoute.turnOfAngle(45) == NavRoute.Turn.SLIGHT_RIGHT && NavRoute.turnOfAngle(-45) == NavRoute.Turn.SLIGHT_LEFT, "slight");
        check(NavRoute.turnOfAngle(90) == NavRoute.Turn.RIGHT && NavRoute.turnOfAngle(-90) == NavRoute.Turn.LEFT, "turn");
        check(NavRoute.turnOfAngle(130) == NavRoute.Turn.SHARP_RIGHT && NavRoute.turnOfAngle(-130) == NavRoute.Turn.SHARP_LEFT, "sharp");
        check(NavRoute.turnOfAngle(175) == NavRoute.Turn.UTURN && NavRoute.turnOfAngle(-170) == NavRoute.Turn.UTURN, "u-turn");
        near(LineSimplify.turn(350, 10), 20, 1e-9, "across north");
        near(LineSimplify.turn(10, 350), -20, 1e-9, "across north, left");
        near(LineSimplify.bearing(LAT0, LON0, LAT0 + 0.01, LON0), 0, 0.01, "north");
        near(LineSimplify.bearing(LAT0, LON0, LAT0, LON0 + 0.01), 90, 0.01, "east");
    }

    public static void announcementsAtHalfMileFiveHundredFeetAndTheTurn() {
        // 35 mph (15.6 m/s), a turn 2 km ahead: three announcements
        NavVoice v = new NavVoice();
        double sp = 15.6;
        List<String> said = new ArrayList<>();
        for (double d = 2000; d >= 0; d -= sp) {
            int st = v.due(0, d, sp);
            if (st != NavVoice.NONE) said.add(st + "@" + Math.round(d));
        }
        check(said.size() == 3, "three stages: " + said);
        check(said.get(0).startsWith("1@") && said.get(1).startsWith("2@") && said.get(2).startsWith("3@"), said.toString());
        double far = Double.parseDouble(said.get(0).substring(2)), nearD = Double.parseDouble(said.get(1).substring(2)), now = Double.parseDouble(said.get(2).substring(2));
        check(far <= 805 && far > 805 - sp - 1, "about half a mile: " + far);
        check(nearD <= 187.2 && nearD > 187.2 - sp - 1, "500 ft grown to 12 s of warning at 35 mph: " + nearD);
        check(now <= 50 && now > 50 - sp - 1, "at the turn: " + now);
    }

    public static void announcementDistancesGrowWithSpeed() {
        near(NavVoice.threshold(NavVoice.FAR, 0), 804.7, 0.1, "half a mile standing");
        near(NavVoice.threshold(NavVoice.NEAR, 5), 152.4, 0.1, "500 ft in town");
        near(NavVoice.threshold(NavVoice.NOW, 5), 25, 0.1, "at the turn in town");
        near(NavVoice.threshold(NavVoice.NEAR, 31.3), 375.6, 0.1, "70 mph: about a quarter mile");
        near(NavVoice.threshold(NavVoice.FAR, 31.3), 1189.4, 0.1, "70 mph: three quarters of a mile");
        near(NavVoice.threshold(NavVoice.NOW, 31.3), 100.2, 0.1, "70 mph: 100 m before");
        near(NavVoice.threshold(NavVoice.NEAR, Double.NaN), 152.4, 0.1, "no speed");
        check(NavVoice.stageFor(900, 10) == NavVoice.NONE && NavVoice.stageFor(700, 10) == NavVoice.FAR && NavVoice.stageFor(150, 10) == NavVoice.NEAR
                && NavVoice.stageFor(20, 10) == NavVoice.NOW, "stages");
    }

    public static void aCloseStepIsAnnouncedOnceNotThreeTimes() {
        NavVoice v = new NavVoice();
        // the step becomes next 200 m out at 10 m/s: far is skipped (too close to the 500 ft call), near and now are said
        List<Integer> said = new ArrayList<>();
        for (double d = 200; d >= 0; d -= 10) { int s = v.due(3, d, 10); if (s != 0) said.add(s); }
        check(said.equals(Arrays.asList(NavVoice.NEAR, NavVoice.NOW)), said.toString());
        // a step first seen 40 m out: only "now"
        said.clear();
        for (double d = 40; d >= 0; d -= 10) { int s = v.due(4, d, 10); if (s != 0) said.add(s); }
        check(said.equals(Arrays.asList(NavVoice.NOW)), said.toString());
        // nothing is repeated while standing at the same distance
        check(v.due(5, 700, 0) == NavVoice.FAR && v.due(5, 700, 0) == NavVoice.NONE && v.due(5, 699, 0) == NavVoice.NONE, "once per stage");
        v.reset();
        check(v.due(5, 700, 0) == NavVoice.FAR, "a new route starts over");
    }

    public static void whatTheVoiceSays() {
        NavRoute r = lRoute();
        NavRoute.Step right = r.steps.get(0), left = r.steps.get(1), end = r.steps.get(2);
        right.street = "Okeechobee Boulevard";
        check(NavVoice.phrase(NavVoice.FAR, right, 805, left, 600).equals("In half a mile, turn right onto Okeechobee Boulevard."), NavVoice.phrase(NavVoice.FAR, right, 805, left, 600));
        check(NavVoice.phrase(NavVoice.NEAR, right, 152, left, 600).equals("In 500 feet, turn right onto Okeechobee Boulevard."), NavVoice.phrase(NavVoice.NEAR, right, 152, left, 600));
        check(NavVoice.phrase(NavVoice.NOW, right, 20, left, 600).equals("Turn right onto Okeechobee Boulevard."), "now");
        check(NavVoice.phrase(NavVoice.NOW, right, 20, left, 90).equals("Turn right onto Okeechobee Boulevard, then turn left."), "then");
        check(NavVoice.phrase(NavVoice.NOW, left, 20, end, 100).equals("Turn left, then you will arrive."), NavVoice.phrase(NavVoice.NOW, left, 20, end, 100));
        check(NavVoice.phrase(NavVoice.NEAR, end, 150, null, 0).equals("In 500 feet, you will arrive at Publix."), NavVoice.phrase(NavVoice.NEAR, end, 150, null, 0));
        check(NavVoice.phrase(NavVoice.NOW, end, 10, null, 0).equals("You have arrived at Publix."), "arrived");
        NavRoute.Step round = new NavRoute.Step(3, NavRoute.Turn.ROUNDABOUT, 2, 50);
        check(NavVoice.phrase(NavVoice.NEAR, round, 160, null, 0).equals("In 500 feet, at the roundabout, take the 2nd exit."), NavVoice.phrase(NavVoice.NEAR, round, 160, null, 0));
        check(NavVoice.startPhrase(r).equals("Route to Publix, three quarters of a mile, about 2 minutes."), NavVoice.startPhrase(r));
        check(NavVoice.spokenDistance(60).equals("200 feet") && NavVoice.spokenDistance(15).equals("50 feet") && NavVoice.spokenDistance(400).equals("a quarter mile")
                && NavVoice.spokenDistance(1609).equals("one mile") && NavVoice.spokenDistance(2400).equals("one and a half miles")
                && NavVoice.spokenDistance(4000).equals("2 and a half miles") && NavVoice.spokenDistance(4900).equals("3 miles")
                && NavVoice.spokenDistance(80000).equals("50 miles"), "distances: " + NavVoice.spokenDistance(60) + ", " + NavVoice.spokenDistance(4000));
    }

    public static void lineThinningKeepsCornersAndDropsTheRest() {
        // 1 km of straight road in 2 m points with a corner in the middle and a metre of noise
        double[][] p = path(2, 0, 0, 0, 500, 500, 500);
        int n = p[0].length;
        for (int i = 1; i < n - 1; i++) if (i != 250) p[1][i] += (i % 2 == 0 ? 0.3 : -0.3) * M_LON;
        int[] k = LineSimplify.indices(p[0], p[1], n, 2.0);
        check(k.length <= 5, "501 points become a handful: " + k.length);
        check(k[0] == 0 && k[k.length - 1] == n - 1, "the ends stay");
        boolean corner = false;
        for (int i : k) if (Math.abs(i - 250) <= 1) corner = true;
        check(corner, "the corner stays: " + Arrays.toString(k));
        // every dropped point is within the tolerance of the kept line
        for (int i = 0; i < n; i++) {
            double best = 1e9;
            for (int j = 0; j + 1 < k.length; j++) best = Math.min(best, LineSimplify.nearest(p[0][i], p[1][i], p[0][k[j]], p[1][k[j]], p[0][k[j + 1]], p[1][k[j + 1]])[0]);
            check(best <= 2.05, "point " + i + " is " + best + " m off the thinned line");
        }
        check(LineSimplify.indices(p[0], p[1], n, 0).length == n, "tolerance 0 keeps all");
        check(LineSimplify.indices(p[0], p[1], 2, 5).length == 2, "two points");
    }

    public static void thinnedGeoJsonIsSmallerAndStillALine() {
        double[][] p = path(4, 0, 0, 0, 2000, 1500, 2000);
        String full = MapGeoJson.line(p[0], p[1], p[0].length), thin = MapGeoJson.line(p[0], p[1], p[0].length, 2);
        check(thin.length() < full.length() / 50, "thinned: " + thin.length() + " of " + full.length());
        check(thin.contains("LineString") && thin.split("\\[-80").length - 1 == 3, "three points left: " + thin);
        check(MapGeoJson.line(p[0], p[1], 1, 2).equals(MapGeoJson.EMPTY), "one point is nothing");
        NavRoute r = lRoute();
        String all = MapGeoJson.route(r, 0, 1.5), rest = MapGeoJson.route(r, 30, 1.5);
        check(all.contains("\"LineString\"") && all.contains("\"Point\"") && all.contains("\"n\":\"Publix\""), all);
        check(all.split("\\[-80").length - 1 == 5, "start, two corners, end, and the destination point: " + all);
        check(rest.split("\\[-80").length - 1 == 4, "the driven part is left out: " + rest);
        check(MapGeoJson.route(null, 0, 1).equals(MapGeoJson.EMPTY), "no route");
    }

    public static void driveSegmentsCanBeThinnedPerColorRun() {
        StringBuilder csv = new StringBuilder("time_ms,speed,gps_lat,gps_lon,gps_alt_m,gps_bearing\n");
        for (int i = 0; i < 400; i++)
            csv.append(i * 1000).append(',').append(i < 200 ? 20 : 60).append(',').append(String.format(java.util.Locale.US, "%.7f", LAT0 + i * 5 * M_LAT)).append(',').append(LON0).append(",3,0\n");
        DrivePositions.Parser ps = new DrivePositions.Parser(Arrays.asList("speed"));
        for (String line : csv.toString().split("\n")) ps.line(line);
        DrivePositions.Track t = ps.track();
        double[] v = new double[t.size()];
        for (int i = 0; i < v.length; i++) v[i] = i < 200 ? 20 : 60;
        String full = MapGeoJson.segments(t, v, SegmentColors.Metric.SPEED), thin = MapGeoJson.segments(t, v, SegmentColors.Metric.SPEED, 2.5);
        check(thin.length() < full.length() / 20, "thinned drive: " + thin.length() + " of " + full.length());
        check(full.split("\"c\":").length == thin.split("\"c\":").length, "the same color runs");
    }

    public static void routingFilesForAnArea() {
        check(RouteSegments.name(26.7153, -80.0534).equals("W85_N25"), "West Palm Beach: " + RouteSegments.name(26.7153, -80.0534));
        check(RouteSegments.name(26.7, -79.99).equals("W80_N25"), "east of the 80th meridian");
        check(RouteSegments.name(50.0, 8.72).equals("E5_N50") && RouteSegments.name(49.99, 8.72).equals("E5_N45"), "Dreieich");
        check(RouteSegments.name(-33.9, 18.4).equals("E15_S35") && RouteSegments.name(-0.5, -0.5).equals("W5_S5"), "south and west of zero");
        for (MapPresets.Preset pr : MapPresets.all()) {
            List<String> n = RouteSegments.names(pr.south, pr.west, pr.north, pr.east);
            check(n.contains("W85_N25"), pr.name + ": " + n);
            check(n.size() <= 2, pr.name + " needs at most two files: " + n);
        }
        check(RouteSegments.names(26.4, -80.3, 27.0, -79.9).equals(Arrays.asList("W85_N25", "W80_N25")), "across the 80th meridian: " + RouteSegments.names(26.4, -80.3, 27.0, -79.9));
        check(RouteSegments.names(26.4, -80.3, 27.0, -80.0).equals(Arrays.asList("W85_N25")), "an edge on the line does not pull in the next file");
        check(RouteSegments.names(24.5, -81, 30.5, -80.5).equals(Arrays.asList("W85_N20", "W85_N25", "W85_N30")), "south to north");
        check(RouteSegments.names(27, -80, 26, -81).isEmpty(), "an upside-down box");
        check(RouteSegments.url("W85_N25").equals("https://brouter.de/brouter/segments4/W85_N25.rd5"), "address");
        check(RouteSegments.lookupVersion(new byte[]{0, 10, 0, 0, 0, 0, 0, (byte) 200}) == 10 && RouteSegments.lookupVersion(new byte[]{0, 11, 1, 2, 3, 4, 5, 6}) == 11, "version from the first bytes");
        check(RouteSegments.lookupVersion(new byte[]{'<', 'h', 't', 'm', 'l', '>', 0, 0}) == -1 && RouteSegments.lookupVersion(new byte[3]) == -1 && RouteSegments.lookupVersion(null) == -1, "not a segment file");
        check(RouteSegments.tableVersion("---lookupversion:10\n---minorversion:14\n") == 10 && RouteSegments.tableVersion("x") == -1 && RouteSegments.tableVersion(null) == -1, "table version");
    }

    // ---- street names from a vector tile ----
    private static Mvt.FeatureSpec line(int[] tags, int... xy) {
        long[] g = new long[3 + 1 + (xy.length / 2 - 1) * 2];
        int n = 0;
        g[n++] = (1 << 3) | 1;
        g[n++] = Mvt.Builder.zig(xy[0]);
        g[n++] = Mvt.Builder.zig(xy[1]);
        g[n++] = ((xy.length / 2 - 1) << 3) | 2;
        for (int i = 1; i < xy.length / 2; i++) {
            g[n++] = Mvt.Builder.zig(xy[2 * i] - xy[2 * i - 2]);
            g[n++] = Mvt.Builder.zig(xy[2 * i + 1] - xy[2 * i - 1]);
        }
        return new Mvt.FeatureSpec(Mvt.LINE, tags, g);
    }

    public static void streetNamesComeFromTheTilesOnTheTablet() throws Exception {
        int z = 14, tx = StreetName.tileX(LON0, z), ty = StreetName.tileY(LAT0, z);
        double n = Math.pow(2, z);
        // where the route's corner sits inside its tile, in tile units (0..4096)
        double wx = (LON0 + 180) / 360 * n, rr = Math.toRadians(LAT0 + 400 * M_LAT), wy = (1 - Math.log(Math.tan(rr) + 1 / Math.cos(rr)) / Math.PI) / 2 * n;
        int cx = (int) Math.round((wx - tx) * 4096), cy = (int) Math.round((wy - ty) * 4096);
        double mPerUnit = 40075016.686 * Math.cos(rr) / n / 4096;
        int e600 = (int) Math.round(600 / mPerUnit), n400 = (int) Math.round(400 / mPerUnit), n300 = (int) Math.round(300 / mPerUnit);
        // the east-west road the route turns onto, the north-south road it leaves, and a nameless service lane
        List<Mvt.FeatureSpec> feats = new ArrayList<>();
        feats.add(line(new int[]{0, 0}, cx - 200, cy, cx + e600 + 200, cy));                    // name = Okeechobee Boulevard
        feats.add(line(new int[]{0, 1}, cx, cy + n400, cx, cy - 200));                            // name = Parker Avenue
        feats.add(line(new int[]{2, 3}, cx + e600, cy, cx + e600, cy - n300));                    // ref = A1A (no name)
        byte[] tile = new Mvt.Builder().layer("transportation_name", Arrays.asList("name", "x", "ref"),
                Arrays.asList((Object) "Okeechobee Boulevard", "Parker Avenue", "x", "A1A"), feats).build();
        final List<Mvt.Layer> layers = Mvt.decode(tile);
        double[] d = new double[1];
        check("Okeechobee Boulevard".equals(StreetName.nearest(layers, z, tx, ty, LAT0 + 400 * M_LAT, LON0 + 100 * M_LON, d)), "on the boulevard");
        check(d[0] < 3, "metres to the line: " + d[0]);
        check("Parker Avenue".equals(StreetName.nearest(layers, z, tx, ty, LAT0 + 200 * M_LAT, LON0 + 5 * M_LON, null)), "5 m beside the avenue");
        check(StreetName.nearest(layers, z, tx, ty, LAT0 + 200 * M_LAT, LON0 + 300 * M_LON, null) == null, "300 m from any named road: no name");
        NavRoute r = lRoute();
        final int[] asked = {0};
        int named = StreetName.fill(r, (zz, x, y) -> { asked[0]++; return x == tx && y == ty ? layers : null; });
        check(named == 2 && asked[0] > 0, "named " + named);
        check("Okeechobee Boulevard".equals(r.steps.get(0).street), "the right turn leads onto " + r.steps.get(0).street);
        check("A1A".equals(r.steps.get(1).street), "a road with only a number: " + r.steps.get(1).street);
        check(r.steps.get(2).street.equals("Publix"), "the arrival keeps the destination");
        NavRoute bare = lRoute();
        check(StreetName.fill(bare, (zz, x, y) -> null) == 0 && bare.steps.get(0).street == null, "no tiles on the tablet: no names, never a guess");
    }

    public static void drawingBudgetForTheTablet() {
        check(MapPerf.TAB_FPS_MOVING == 30 && MapPerf.TAB_FPS_STILL == 10 && MapPerf.GAUGE_FPS <= 12, "frame caps");
        check(MapPerf.tabFps(true, false, false) == 30 && MapPerf.tabFps(false, true, false) == 30 && MapPerf.tabFps(false, false, true) == 30 && MapPerf.tabFps(false, false, false) == 10, "tab fps");
        check(MapPerf.gaugeFps(false) == MapPerf.GAUGE_FPS && MapPerf.gaugeFps(true) < MapPerf.GAUGE_FPS, "the gauge gives way to the Holo scene");
        check(MapPerf.GAUGE_RENDER_SCALE > 0.4f && MapPerf.GAUGE_RENDER_SCALE < 1f, "gauge render scale");
        // GPS jitter at a stop moves nothing
        check(!MapPerf.cameraShouldMove(LAT0, LON0, 90, 16, LAT0 + 0.3 * M_LAT, LON0, 90.4, 16), "30 cm and half a degree: no camera move");
        check(MapPerf.cameraShouldMove(LAT0, LON0, 90, 16, LAT0 + 1 * M_LAT, LON0, 90, 16), "a metre moves it");
        check(MapPerf.cameraShouldMove(LAT0, LON0, 90, 16, LAT0, LON0, 93, 16), "three degrees turn it");
        check(MapPerf.cameraShouldMove(LAT0, LON0, 90, 16, LAT0, LON0, 90, 16.5), "a zoom moves it");
        check(MapPerf.cameraShouldMove(Double.NaN, Double.NaN, Double.NaN, 16, LAT0, LON0, 90, 16), "the first fix moves it");
        check(MapPerf.cameraShouldMove(LAT0, LON0, 90, 16, LAT0, LON0, Double.NaN, 16), "heading up to north up moves it");
        check(!MapPerf.meShouldMove(LAT0, LON0, 90, LAT0 + 0.2 * M_LAT, LON0, 90.5) && MapPerf.meShouldMove(LAT0, LON0, 90, LAT0 + 0.5 * M_LAT, LON0, 90), "the arrow");
    }

    public static void theStyleDrawsTheRouteInEveryLook() {
        for (MapStyle.Theme t : MapStyle.Theme.values()) {
            String s = MapStyle.build(t, true, true);
            check(s.contains("\"route\":{\"type\":\"geojson\""), t + ": the route source");
            check(s.contains("\"id\":\"route\"") && s.contains("\"id\":\"route-casing\"") && s.contains("\"id\":\"route-end\""), t + ": the route layers");
            check(s.indexOf("\"id\":\"route\"") < s.indexOf("\"id\":\"wayback\"") && s.indexOf("\"id\":\"route\"") < s.indexOf("\"id\":\"me-arrow\""), t + ": under the way back dots and the arrow");
            check(s.contains(MapStyle.ROUTE_COLOR), t + ": purple");
        }
    }
}
