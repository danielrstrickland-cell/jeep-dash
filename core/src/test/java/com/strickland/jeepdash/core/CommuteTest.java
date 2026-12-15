package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/** Commute learning on synthetic drives: a small grid of roads, trips driven at chosen speeds. */
public final class CommuteTest {
    private CommuteTest() { }

    static final TimeZone TZ = TimeZone.getTimeZone("America/New_York");
    static final double LAT0 = 26.70, LON0 = -80.14;
    static final double M_LAT = 111194.9, M_LON = 111194.9 * Math.cos(Math.toRadians(LAT0));

    static double[] ll(double x, double y) { return new double[]{LAT0 + y / M_LAT, LON0 + x / M_LON}; }

    interface Speed { double at(double x, double y); }

    static RoadMap world() {
        RoadMap m = new RoadMap();
        road(m, "Military Trail", "primary", 0, -2000, 0, 4000);
        road(m, "Okeechobee Blvd", "primary", -3000, 3000, 9000, 3000);
        road(m, "Haverhill Rd", "primary", 4000, 0, 4000, 4500);
        road(m, "Sample Rd", "secondary", 0, 0, 4000, 0);
        road(m, "Lakeview Rd", "primary", 0, 1500, 6000, 1500);
        road(m, "Jog Rd", "primary", 6000, 1500, 6000, 3000);
        return m;
    }

    static void road(RoadMap m, String name, String cls, double x0, double y0, double x1, double y1) {
        double[] a = ll(x0, y0), b = ll(x1, y1);
        m.add(new RoadMap.Road(name, cls, new double[]{a[0], b[0]}, new double[]{a[1], b[1]}));
    }

    /** Drives the polyline (metres east/north of home) at the speed the function gives, one fix a second. */
    static CommuteTrips.Trip drive(String id, double[][] pts, Speed sp, long startMs) {
        List<double[]> out = new ArrayList<>();
        out.add(pts[0].clone());
        int leg = 0;
        double x = pts[0][0], y = pts[0][1];
        while (leg < pts.length - 1) {
            double v = sp.at(x, y);
            double remain = v;
            while (remain > 0 && leg < pts.length - 1) {
                double dx = pts[leg + 1][0] - x, dy = pts[leg + 1][1] - y, d = Math.hypot(dx, dy);
                if (d <= remain) { x = pts[leg + 1][0]; y = pts[leg + 1][1]; remain -= d; leg++; }
                else { x += dx / d * remain; y += dy / d * remain; remain = 0; }
            }
            out.add(new double[]{x, y});
        }
        double[] la = new double[out.size()], lo = new double[out.size()];
        long[] w = new long[out.size()];
        for (int i = 0; i < la.length; i++) { double[] p = ll(out.get(i)[0], out.get(i)[1]); la[i] = p[0]; lo[i] = p[1]; w[i] = startMs + i * 1000L; }
        return new CommuteTrips.Trip(id, la, lo, w);
    }

    static final double[][] ROUTE_A = {{0, 0}, {0, 3000}, {8000, 3000}};
    static final double[][] ROUTE_B = {{0, 0}, {4000, 0}, {4000, 3000}, {8000, 3000}};
    static final double[][] ROUTE_C = {{0, 0}, {0, 1500}, {6000, 1500}, {6000, 3000}, {8000, 3000}};

    static double[][] reverse(double[][] r) {
        double[][] o = new double[r.length][];
        for (int i = 0; i < r.length; i++) o[i] = r[r.length - 1 - i];
        return o;
    }

    static Speed usual(boolean slow) {
        return (x, y) -> {
            if (y > 2900 && x >= 1400 && x <= 2600) return slow ? 4 : 15;      // the slow stretch on Okeechobee
            if (y > 2900 && x > 4000) return 20;
            return 15;
        };
    }

    /** Local time on a weekday of the base week: dayIdx 0 = Monday 7 Dec 2026. */
    static long at(int dayIdx, int h, int m) {
        Calendar c = Calendar.getInstance(TZ);
        c.clear();
        c.set(2026, Calendar.DECEMBER, 7 + dayIdx, h, m, 0);
        return c.getTimeInMillis();
    }

    // ---------------- trips ----------------

    static String csv(double[][] pts, boolean rpm, int engineOffFromS, int idleS) {
        CommuteTrips.Trip t = drive("x", pts, (x, y) -> 15, 0);
        StringBuilder sb = new StringBuilder("time_ms,vehicle,rpm,gps_lat,gps_lon\n");
        long ms = 0;
        for (int i = 0; i < t.size(); i++) { sb.append(ms).append(",Jeep,").append(rpm ? "1500" : "").append(',').append(t.lat[i]).append(',').append(t.lon[i]).append('\n'); ms += 1000; }
        // sit at the end for idleS seconds, engine on or off, then a gap and a second trip
        for (int s = 0; s < idleS; s++) {
            sb.append(ms).append(",Jeep,").append(rpm && s < engineOffFromS ? "800" : "").append(',').append(t.lat[t.size() - 1]).append(',').append(t.lon[t.size() - 1]).append('\n');
            ms += 1000;
        }
        CommuteTrips.Trip u = drive("y", reverse(pts), (x, y) -> 15, 0);
        for (int i = 0; i < u.size(); i++) { sb.append(ms).append(",Jeep,").append(rpm ? "1500" : "").append(',').append(u.lat[i]).append(',').append(u.lon[i]).append('\n'); ms += 1000; }
        return sb.toString();
    }

    public static void aLongStopWithTheEngineOffSplitsTheLog() {
        DrivePositions.Track t = DrivePositions.parse(csv(ROUTE_A, true, 0, 900), Arrays.asList("rpm"));
        List<CommuteTrips.Trip> trips = CommuteTrips.extract("log", at(0, 7, 0), t, t.column("rpm"));
        T.eq(2, trips.size(), "two trips after a 15 minute stop, engine off");
        T.near(11000, trips.get(0).distM(), 60, "distance of the first trip");
        T.near(trips.get(0).endMs(), at(0, 7, 0) + (long) (trips.get(0).size() - 1) * 1000, 1, "wall time");
        T.near(0, TrailLog.metres(trips.get(1).startLat(), trips.get(1).startLon(), ll(8000, 3000)[0], ll(8000, 3000)[1]), 140, "the second starts where the first stopped");
    }

    public static void idlingWithTheEngineRunningDoesNotSplit() {
        DrivePositions.Track t = DrivePositions.parse(csv(ROUTE_A, true, 9999, 900), Arrays.asList("rpm"));
        List<CommuteTrips.Trip> trips = CommuteTrips.extract("log", 0, t, t.column("rpm"));
        T.eq(1, trips.size(), "engine running through the stop: one trip (a drive-thru wait is not a new trip)");
    }

    public static void aFiveMinuteGapInTheFixesSplitsAndNoRpmColumnStillSplitsOnALongStop() {
        String c = csv(ROUTE_A, false, 0, 30);
        DrivePositions.Track t = DrivePositions.parse(c, Arrays.asList("rpm"));
        T.eq(1, CommuteTrips.extract("log", 0, t, t.column("rpm")).size(), "a 30 s stop is nothing");
        t = DrivePositions.parse(csv(ROUTE_A, false, 0, 700), Arrays.asList("rpm"));
        T.eq(2, CommuteTrips.extract("log", 0, t, t.column("rpm")).size(), "no rpm column: a 10 minute stop splits");
        // a hole in the log of 6 minutes
        String gap = "time_ms,vehicle,gps_lat,gps_lon\n";
        CommuteTrips.Trip a = drive("a", ROUTE_B, (x, y) -> 15, 0);
        StringBuilder sb = new StringBuilder(gap);
        long ms = 0;
        for (int i = 0; i < a.size(); i++) { sb.append(ms).append(",Jeep,").append(a.lat[i]).append(',').append(a.lon[i]).append('\n'); ms += 1000; if (i == a.size() / 2) ms += 6 * 60000; }
        t = DrivePositions.parse(sb.toString(), new ArrayList<String>());
        List<CommuteTrips.Trip> two = CommuteTrips.extract("g", 0, t, null);
        T.eq(2, two.size(), "a 6 minute hole splits");
        T.ok(two.get(0).distM() > 800 && two.get(1).distM() > 800, "both halves are trips");
    }

    public static void shortHopsAreNotTrips() {
        CommuteTrips.Trip hop = drive("h", new double[][]{{0, 0}, {0, 400}}, (x, y) -> 10, 0);
        StringBuilder sb = new StringBuilder("time_ms,gps_lat,gps_lon\n");
        for (int i = 0; i < hop.size(); i++) sb.append(i * 1000).append(',').append(hop.lat[i]).append(',').append(hop.lon[i]).append('\n');
        T.eq(0, CommuteTrips.extract("s", 0, DrivePositions.parse(sb.toString(), new ArrayList<String>()), null).size(), "400 m is not a trip");
        T.eq(0, CommuteTrips.extract("s", 0, DrivePositions.parse("time_ms,vehicle,rpm\n0,Jeep,800\n", new ArrayList<String>()), null).size(), "a log with no positions gives no trips");
    }

    public static void logStartFromTheName() {
        long end = at(4, 17, 46);
        long s = CommuteTrips.logStart("Jeep Fri Dec 11 5.26pm, 20 min drive.csv", end, 20 * 60000L, TZ);
        T.eq(at(4, 17, 26), s, "readable name: the year comes from the weekday and the file time");
        s = CommuteTrips.logStart("drive-20261121-0815.csv", end, 0, TZ);
        Calendar c = Calendar.getInstance(TZ);
        c.setTimeInMillis(s);
        T.ok(c.get(Calendar.DAY_OF_MONTH) == 21 && c.get(Calendar.HOUR_OF_DAY) == 8 && c.get(Calendar.MINUTE) == 15, "old name");
        T.eq(end - 600000, CommuteTrips.logStart("weird.csv", end, 600000, TZ), "no readable name: file time minus the length");
        // 12.05am reads as hour 0
        long m = CommuteTrips.logStart("Jeep Fri Dec 11 12.05am, 5 min drive.csv", at(4, 0, 10), 300000, TZ);
        T.eq(at(4, 0, 5), m, "12.05am");
    }

    public static void savedTripsComeBack() {
        CommuteTrips.Trip a = drive("a b", ROUTE_A, (x, y) -> 15, at(0, 7, 0));
        List<CommuteTrips.Trip> back = CommuteTrips.decode(CommuteTrips.encode(Arrays.asList(a, drive("c", ROUTE_B, (x, y) -> 12, at(0, 8, 0)))));
        T.eq(2, back.size(), "two trips");
        T.near(a.distM(), back.get(0).distM(), 30, "distance kept");
        T.eq(a.startMs(), back.get(0).startMs(), "start kept");
        T.eq(a.endMs(), back.get(0).endMs(), "end kept");
        T.ok(back.get(0).size() < a.size(), "thinned");
        T.eq(0, CommuteTrips.decode("T x 5\n1,2,3\n").size(), "a cut-off cache is ignored");
    }

    // ---------------- places ----------------

    static List<CommuteTrips.Trip> twoWeeks() {
        List<CommuteTrips.Trip> l = new ArrayList<>();
        int k = 0;
        for (int d = 0; d < 5; d++) {
            l.add(drive("m" + k++, ROUTE_A, usual(false), at(d, 7, 30 + d)));
            l.add(drive("e" + k++, reverse(ROUTE_A), usual(false), at(d, 17, 10 + d)));
        }
        // a Saturday errand to the store (not work) and one from home
        l.add(drive("s" + k++, new double[][]{{0, 20}, {2500, 0}, {4000, 0}}, (x, y) -> 12, at(5, 10, 0)));
        l.add(drive("s" + k++, new double[][]{{4020, 0}, {2500, 0}, {0, 20}}, (x, y) -> 12, at(5, 10, 40)));
        return l;
    }

    public static void homeAndWorkFromTheBusiestWeekdayPair() {
        List<CommuteTrips.Trip> trips = twoWeeks();
        CommutePlaces.Resolved r = CommutePlaces.resolve(new CommutePlaces.Setup(), trips, TZ);
        T.ok(r.ready(), "found a pair");
        T.eq("Home", r.home.name, "named Home");
        T.eq("Work", r.work.name, "named Work");
        T.near(0, TrailLog.metres(r.home.lat, r.home.lon, ll(0, 0)[0], ll(0, 0)[1]), 40, "home is where mornings start");
        T.near(0, TrailLog.metres(r.work.lat, r.work.lon, ll(8000, 3000)[0], ll(8000, 3000)[1]), 40, "work is the other end");
        T.eq(10, r.tripsBetween, "ten weekday trips between them");
        List<CommuteTrips.Trip> there = CommutePlaces.between(trips, r.home, r.work), back = CommutePlaces.between(trips, r.work, r.home);
        T.eq(5, there.size(), "Home to Work");
        T.eq(5, back.size(), "Work to Home");
    }

    public static void theOwnerCanRenameMoveAndClear() {
        List<CommuteTrips.Trip> trips = twoWeeks();
        CommutePlaces.Setup s = new CommutePlaces.Setup();
        s.workName = "Shop";
        s.workLat = ll(8000, 3050)[0];
        s.workLon = ll(8000, 3050)[1];
        CommutePlaces.Resolved r = CommutePlaces.resolve(s, trips, TZ);
        T.eq("Shop", r.work.name, "renamed");
        T.eq("Home", r.home.name, "home still automatic");
        T.near(0, TrailLog.metres(r.home.lat, r.home.lon, ll(0, 0)[0], ll(0, 0)[1]), 40, "home found as the partner of the placed work");
        T.eq(5, CommutePlaces.between(trips, r.home, r.work).size(), "trips still found at the moved place (within 250 m)");
        CommutePlaces.Setup back = CommutePlaces.Setup.decode(s.encode());
        T.eq("Shop", back.workName, "saved and read back");
        T.near(s.workLat, back.workLat, 1e-9, "position kept");
        T.ok(!back.homeSet(), "home still not set by hand");
        s.clearWork();
        T.ok(!s.workSet() && s.workName.equals("Work"), "cleared");
        T.eq("Work", CommutePlaces.resolve(s, trips, TZ).work.name, "automatic again");
        T.ok(!CommutePlaces.resolve(new CommutePlaces.Setup(), new ArrayList<CommuteTrips.Trip>(), TZ).ready(), "no trips, no places");
    }

    public static void dbscanKeepsFarPointsApartAndDropsLoners() {
        double[] la = {26.7000, 26.7001, 26.7002, 26.8000, 26.8001, 26.9000};
        double[] lo = {-80.1, -80.1, -80.1, -80.1, -80.1, -80.1};
        int[] l = CommutePlaces.dbscan(la, lo, 150, 2);
        T.ok(l[0] == l[1] && l[1] == l[2] && l[3] == l[4] && l[0] != l[3], "two clusters");
        T.eq(-1, l[5], "a lone point is noise");
    }

    // ---------------- stretches and times ----------------

    public static void aTripIsCutIntoNamedStretchesWithTheirTimes() {
        RoadMap map = world();
        CommuteTrips.Trip t = drive("a", ROUTE_A, usual(true), at(0, 8, 0));
        List<CommuteStretches.Stretch> s = CommuteStretches.cut(CommuteStretches.Path.of(t), map);
        T.ok(s.size() >= 6, "several stretches: " + s.size());
        T.ok(s.get(0).partial && s.get(s.size() - 1).partial, "first and last are untimed");
        T.eq("Military Trail", s.get(0).name, "starts on Military Trail");
        T.eq("Okeechobee Blvd", s.get(s.size() - 1).name, "ends on Okeechobee");
        double len = 0;
        for (CommuteStretches.Stretch x : s) {
            T.ok(x.lengthM() >= 240 && x.lengthM() <= 1610, "each stretch is 0.2 to 1 mile: " + x.lengthM());
            len += x.lengthM();
        }
        T.near(t.distM(), len, 1, "stretches add up to the trip");
        double secs = 0;
        for (CommuteStretches.Stretch x : s) secs += x.seconds();
        T.near((t.endMs() - t.startMs()) / 1000.0, secs, 1, "times add up to the trip");
        // crossing roads cut it: Lakeview, Haverhill and Jog are all seen
        StringBuilder crosses = new StringBuilder();
        for (CommuteStretches.Stretch x : s) crosses.append(x.toCross).append('|');
        T.ok(crosses.toString().contains("Lakeview Rd") && crosses.toString().contains("Haverhill Rd") && crosses.toString().contains("Jog Rd"), "cut at the major roads: " + crosses);
        // the slow part is its own stretch and took 1200 m / 4 m/s
        double worst = 0;
        for (CommuteStretches.Stretch x : s) worst = Math.max(worst, x.seconds());
        T.ok(worst > 200, "the slow stretch shows: " + worst);
    }

    public static void aCrossingRoadIsNotATurn() {
        // driving straight along Okeechobee past Haverhill stays on Okeechobee
        RoadMap map = world();
        CommuteTrips.Trip t = drive("o", new double[][]{{-2500, 3000}, {8500, 3000}}, (x, y) -> 15, 0);
        List<CommuteStretches.Stretch> s = CommuteStretches.cut(CommuteStretches.Path.of(t), map);
        for (CommuteStretches.Stretch x : s) T.eq("Okeechobee Blvd", x.name, "all on Okeechobee");
        T.ok(s.size() >= 6, "cut at Military, Haverhill, Jog and every mile");
    }

    public static void aTripOffTheMapIsOneUnmappedStretch() {
        CommuteTrips.Trip t = drive("n", new double[][]{{20000, 20000}, {20000, 23000}}, (x, y) -> 15, 0);
        List<CommuteStretches.Stretch> s = CommuteStretches.cut(CommuteStretches.Path.of(t), world());
        T.ok(!s.isEmpty() && s.get(0).name.equals(CommuteStretches.UNMAPPED), "unmapped, not invented");
    }

    public static void tilesGiveRoads() throws Exception {
        // a z14 tile with one named road: two points 400 and 2000 tile units apart on y = 2048
        Mvt.Builder b = new Mvt.Builder();
        long[] g = {9, Mvt.Builder.zig(1000), Mvt.Builder.zig(2048), (2 << 3) | 2, 0, 0, Mvt.Builder.zig(2000)};
        // moveto 1000,2048 then lineto +0,+0?  use explicit geometry: MoveTo(1) LineTo(1)
        g = new long[]{(1 << 3) | 1, Mvt.Builder.zig(1000), Mvt.Builder.zig(2048), (1 << 3) | 2, Mvt.Builder.zig(2000), Mvt.Builder.zig(0)};
        b.layer("transportation_name", Arrays.asList("name", "class"), Arrays.<Object>asList("Okeechobee Blvd", "primary"),
                Arrays.asList(new Mvt.FeatureSpec(Mvt.LINE, new int[]{0, 0, 1, 1}, g)));
        List<Mvt.Layer> layers = Mvt.decode(b.build());
        RoadMap m = new RoadMap();
        m.addTile(layers, 14, 4500, 6900);
        T.eq(1, m.size(), "one road");
        RoadMap.Road r = m.roads().get(0);
        T.eq("Okeechobee Blvd", r.name, "name");
        T.ok(r.major(), "primary is major");
        RoadMap.Hit h = m.nearest((r.lat[0] + r.lat[1]) / 2, (r.lon[0] + r.lon[1]) / 2, 20);
        T.ok(h != null && h.distM < 1, "found on the line");
        T.ok(m.nearest(r.lat[0] + 0.01, r.lon[0], 50) == null, "nothing 1 km away");
    }

    // ---------------- the numbers ----------------

    static List<CommuteTrips.Trip> fourteenUsual() {
        List<CommuteTrips.Trip> l = new ArrayList<>();
        int[][] leave = {{7, 0}, {7, 5}, {7, 10}, {7, 15}, {7, 20}, {7, 25}, {7, 28}, {7, 30}, {7, 35}, {7, 40}, {7, 45}, {7, 50}, {8, 0}, {8, 10}};
        for (int i = 0; i < leave.length; i++) {
            boolean slow = leave[i][0] * 60 + leave[i][1] >= 7 * 60 + 30;
            l.add(drive("u" + i, ROUTE_A, usual(slow), at(i % 5, leave[i][0], leave[i][1])));
        }
        return l;
    }

    static Commute.Cut cutAll(List<CommuteTrips.Trip> trips) { return Commute.cut(trips, world()); }

    public static void statsMediansBucketsAndPace() {
        Commute.Cut cut = cutAll(fourteenUsual());
        CommuteStats.Analysis a = Commute.analyze(cut, true, TZ);
        T.eq(14, a.tripCount(), "fourteen weekday trips");
        T.eq(1, a.routes.size(), "one route");
        T.ok(a.usual.label.equals("Okeechobee Blvd") || a.usual.label.equals("Military Trail"), "labelled by its main road: " + a.usual.label);
        T.ok(a.minMin < a.medianMin && a.medianMin < a.maxMin, "range around the median");
        T.eq(7 * 60 + 30, a.leaveMinute, "usual leave time (median of the departures, to 5 min)");
        // the slow stretch: find the stretch with the biggest delay
        CommuteStats.StretchStat worst = null;
        for (CommuteStats.StretchStat s : a.stats.values()) if (worst == null || s.delayS() > worst.delayS()) worst = s;
        T.ok(worst.delayS() > 100 && worst.n() == 14, "slow stretch found: " + worst.delayS());
        T.near(89, worst.bestS(), 4, "its best is the free-flowing 1333 m at 15 m/s");
        T.eq(CommuteStats.Pace.BAD, CommuteStats.pace(300, 89, 14), "red when it takes far longer than its best");
        T.eq(CommuteStats.Pace.GOOD, CommuteStats.pace(93, 89, 14), "green near its best");
        T.eq(CommuteStats.Pace.SLOWER, CommuteStats.pace(120, 89, 14), "yellow between");
        T.eq(CommuteStats.Pace.UNKNOWN, CommuteStats.pace(300, 89, 2), "gray with under 3 timings");
        T.ok(worst.nIn(7 * 60 + 30) >= 1 && worst.medianIn(7 * 60 + 30) > worst.medianIn(7 * 60), "later bucket is slower");
        // bars: 15 minute buckets
        T.eq(0, a.bars.get(0).startMin % 15, "bars start on quarter hours");
        T.eq(14, sum(a.bars), "every trip is in a bar");
        T.ok(Commute.analyze(cut, false, TZ).tripCount() == 0, "no weekend trips");
        T.ok(Commute.defaultWeekday(cut, TZ), "weekday by default");
    }

    static int sum(List<CommuteStats.Bar> l) { int n = 0; for (CommuteStats.Bar b : l) n += b.n; return n; }

    public static void tipsWaitForTheData() {
        List<CommuteTrips.Trip> few = fourteenUsual().subList(0, 4);
        CommuteStats.Analysis a = Commute.analyze(cutAll(few), true, TZ);
        List<CommuteTips.Tip> t = CommuteTips.tips(a, new ArrayList<CommuteAlt.Way>());
        T.eq(1, t.size(), "one message");
        T.eq(CommuteTips.Kind.NEEDS_DATA, t.get(0).kind, "needs data");
        T.ok(t.get(0).text.startsWith("Needs about a week of drives"), t.get(0).text);
        T.ok(CommuteTips.tips(Commute.analyze(cutAll(new ArrayList<CommuteTrips.Trip>()), true, TZ), null).get(0).kind == CommuteTips.Kind.NEEDS_DATA, "none at all");
    }

    public static void leaveEarlierTipAndSlowestStretch() {
        CommuteStats.Analysis a = Commute.analyze(cutAll(fourteenUsual()), true, TZ);
        List<CommuteTips.Tip> tips = CommuteTips.tips(a, new ArrayList<CommuteAlt.Way>());
        CommuteTips.Tip dep = null, slow = null;
        for (CommuteTips.Tip t : tips) { if (t.kind == CommuteTips.Kind.DEPART) dep = t; if (t.kind == CommuteTips.Kind.SLOWEST) slow = t; }
        T.ok(dep != null, "a leave-by tip");
        T.ok(dep.text.startsWith("Leave by 7:30: your trips then took ") && dep.text.contains(" min less (7 vs 7 trips)."), dep.text);
        T.ok(dep.minutes > 2, "a real gain: " + dep.minutes);
        T.ok(slow != null, "a slowest stretch");
        T.ok(slow.text.contains("Okeechobee Blvd") && slow.text.contains("mi") && slow.text.contains("between 7:30 and 7:45"), slow.text);
    }

    public static void noDepartureTipWhenASideHasFewerThanThreeTrips() {
        // 8 trips: only two before 7:30 -> cannot say "leave by 7:30"
        List<CommuteTrips.Trip> l = new ArrayList<>();
        int[] mins = {0, 10, 30, 35, 40, 45, 50, 55};
        for (int i = 0; i < mins.length; i++) l.add(drive("t" + i, ROUTE_A, usual(mins[i] >= 30), at(i % 5, 7, mins[i])));
        CommuteStats.Analysis a = Commute.analyze(cutAll(l), true, TZ);
        for (CommuteTips.Tip t : CommuteTips.tips(a, new ArrayList<CommuteAlt.Way>())) T.ok(t.kind != CommuteTips.Kind.DEPART, "no departure tip on thin data: " + t.text);
        // and nothing when the times are all alike
        List<CommuteTrips.Trip> flat = new ArrayList<>();
        for (int i = 0; i < 10; i++) flat.add(drive("f" + i, ROUTE_A, usual(false), at(i % 5, 7, i * 6)));
        for (CommuteTips.Tip t : CommuteTips.tips(Commute.analyze(cutAll(flat), true, TZ), null)) T.ok(t.kind != CommuteTips.Kind.DEPART && t.kind != CommuteTips.Kind.SLOWEST, "no tip when nothing differs: " + t.text);
    }

    static List<CommuteTrips.Trip> withB(int bTrips) {
        List<CommuteTrips.Trip> l = fourteenUsual();
        for (int i = 0; i < bTrips; i++) l.add(drive("b" + i, ROUTE_B, (x, y) -> y > 2900 && x > 4000 ? 20 : 14, at(i, 7, 40 + i)));
        return l;
    }

    public static void aMeasuredFasterWayNeedsThreeTrips() {
        CommuteStats.Analysis a = Commute.analyze(cutAll(withB(3)), true, TZ);
        T.eq(2, a.routes.size(), "two distinct routes");
        T.eq(14, a.usual.n(), "usual is the one driven most");
        List<CommuteAlt.Way> ways = Commute.ways(a, null);
        T.eq(2, ways.size(), "usual and the other way");
        T.ok(ways.get(0).usual && ways.get(0).trips == 14 && !ways.get(0).estimate, "usual row");
        CommuteAlt.Way b = ways.get(1);
        T.ok(b.trips == 3 && !b.estimate && b.label.startsWith("Via "), "measured row: " + b.label);
        T.ok(b.label.contains("Haverhill") || b.label.contains("Sample"), "named by the road only it uses: " + b.label);
        T.ok(b.savingMin > 1, "faster than the usual median on his times: " + b.savingMin);
        T.eq(CommuteStats.min1(a.fastestMin), CommuteStats.min1(b.minutes), "fastest way is the measured one");
        boolean said = false;
        for (CommuteTips.Tip t : CommuteTips.tips(a, ways)) if (t.kind == CommuteTips.Kind.FASTER) {
            said = true;
            T.ok(t.text.startsWith("Take ") && t.text.contains(" min faster on your times (3 trips)") && t.text.contains(" past "), t.text);
        }
        T.ok(said, "tip said with 3 trips");
        // with 2 trips there is no tip
        a = Commute.analyze(cutAll(withB(2)), true, TZ);
        for (CommuteTips.Tip t : CommuteTips.tips(a, Commute.ways(a, null))) T.ok(t.kind != CommuteTips.Kind.FASTER, "not on two trips: " + t.text);
    }

    public static void aRouterWayIsAnEstimateAndSaysHowMuch() {
        CommuteStats.Analysis a = Commute.analyze(cutAll(fourteenUsual()), true, TZ);
        CommuteTrips.Trip c = drive("c", ROUTE_C, (x, y) -> 25, 0);     // the router's line at 25 m/s (speed limits)
        CommuteAlt.Alt alt = new CommuteAlt.Alt("Via Lakeview Rd", CommuteStretches.Path.of(c), world());
        CommuteAlt.Way w = CommuteAlt.evaluate(a, alt);
        T.ok(w != null, "compared");
        T.ok(w.estimate && w.estShare > 0 && w.estShare < 1, "flagged estimate with a share: " + w.estShare);
        T.eq(0, w.trips, "none of his trips");
        T.ok(w.minutes > 0 && w.minutes < 60, "minutes: " + w.minutes);
        // faster by the estimate: the tip says so and says it is an estimate
        List<CommuteAlt.Way> ways = Commute.ways(a, Arrays.asList(alt));
        T.eq(2, ways.size(), "usual and the router's way");
        List<CommuteTips.Tip> tips = CommuteTips.tips(a, ways);
        for (CommuteTips.Tip t : tips) if (t.kind == CommuteTips.Kind.FASTER) {
            T.ok(t.text.contains("estimate") && t.text.contains("% of it from speed limits"), t.text);
        }
        // the usual way itself, driven by the router, is not an alternative
        CommuteAlt.Alt same = new CommuteAlt.Alt("same", CommuteStretches.Path.of(drive("a2", ROUTE_A, (x, y) -> 20, 0)), world());
        T.ok(CommuteAlt.evaluate(a, same) == null, "the usual way again is dropped");
    }

    public static void waypointsAndAvoidance() {
        RoadMap map = world();
        CommuteTrips.Trip a = drive("a", ROUTE_A, (x, y) -> 15, 0);
        double[] slow = ll(2000, 3000);
        List<double[]> vias = CommuteAlt.viaPoints(map, a.lat, a.lon, slow[0], slow[1], "Okeechobee Blvd");
        T.ok(!vias.isEmpty() && vias.size() <= 2, "up to one per side: " + vias.size());
        for (double[] v : vias) {
            double d = TrailLog.metres(slow[0], slow[1], v[0], v[1]);
            T.ok(d >= 700 && d <= 3000, "1.5 km away: " + d);
            T.ok(CommuteAlt.distToPath(a.lat, a.lon, v[0], v[1]) >= 400, "off the usual path");
        }
        CommuteStretches.Path b = CommuteStretches.Path.of(drive("b", ROUTE_B, (x, y) -> 15, 0));
        T.ok(CommuteAlt.avoids(b, slow[0], slow[1], 150), "route B misses the slow place");
        T.ok(!CommuteAlt.avoids(CommuteStretches.Path.of(a), slow[0], slow[1], 150), "route A goes through it");
        CommuteStretches.Path j = CommuteAlt.join(Arrays.asList(CommuteStretches.Path.of(drive("l1", new double[][]{{0, 0}, {0, 1500}}, (x, y) -> 15, 0)),
                CommuteStretches.Path.of(drive("l2", new double[][]{{0, 1500}, {3000, 1500}}, (x, y) -> 30, 0))));
        T.near(4500, j.cumM[j.size() - 1], 5, "legs joined");
        T.near(100 + 100, j.tS[j.size() - 1], 2, "times carry on");
    }

    public static void mapLinesAndColors() {
        CommuteStats.Analysis a = Commute.analyze(cutAll(fourteenUsual()), true, TZ);
        String g = CommuteGeoJson.colored(a, a.usual.typical(), -1, 5);
        T.ok(g.contains("#ff4040") && g.contains("#3ddc6a") && g.contains("LineString"), "red where it loses time, green where it moves");
        T.ok(CommuteGeoJson.line(CommuteStretches.Path.of(drive("x", ROUTE_B, (x, y) -> 15, 0)), 5).contains("LineString"), "line");
        T.ok(CommuteGeoJson.labels(new double[]{1}, new double[]{2}, new String[]{"slow: \"3\""}).contains("\\\"3\\\""), "labels escaped");
        T.eq("7:05 AM", CommuteStats.clock(7 * 60 + 5), "clock");
        T.eq("12:00 PM", CommuteStats.clock(12 * 60), "noon");
        T.eq("12:15", CommuteStats.clockShort(15), "just after midnight");
    }

    public static void aRouteThroughAWaypointIsTwoLegsJoined() {
        double[] la1 = {26.70, 26.71, 26.72}, lo1 = {-80.1, -80.1, -80.1}, la2 = {26.72, 26.72, 26.72}, lo2 = {-80.1, -80.09, -80.08};
        NavRoute a = NavRoute.fromHints(NavRoute.Kind.CAR, la1, lo1, new double[]{0, 100, 200}, new int[]{1}, new int[]{2}, new int[]{0}, "via");
        NavRoute b = NavRoute.fromHints(NavRoute.Kind.CAR, la2, lo2, new double[]{0, 50, 100}, new int[]{1}, new int[]{5}, new int[]{0}, "Work");
        NavRoute j = NavRoute.join(a, b, "Work");
        T.eq(5, j.size(), "points joined, the waypoint once");
        T.near(300, j.totalS(), 0.01, "times carry on");
        T.eq(NavRoute.Turn.ARRIVE, j.steps.get(j.steps.size() - 1).turn, "ends with the arrival");
        T.eq(3, j.steps.size(), "left, right, arrive");
        T.near(a.totalM() + b.steps.get(0).atM, j.steps.get(1).atM, 0.5, "second leg's turn moved on");
        T.ok(NavRoute.join(null, b, "x") == null, "a missing leg gives none");
    }

    public static void waypointsFollowTheDistinctStretches() {
        CommuteStats.Analysis a = Commute.analyze(cutAll(withB(3)), true, TZ);
        CommuteStats.TripRun b = null;
        for (CommuteStats.Route r : a.routes) if (r != a.usual) b = r.typical();
        double[][] w = CommuteAlt.waypoints(CommuteStretches.Path.of(b.trip), b.stretches, a.usual.ids, a.book);
        T.ok(w.length >= 1 && w.length <= 2, "one or two waypoints: " + w.length);
        for (double[] p : w) {
            T.ok(CommuteAlt.distToPath(CommuteTrips_lats(a.usual.typical().trip), CommuteTrips_lons(a.usual.typical().trip), p[0], p[1]) > 100, "off the usual way");
            T.ok(CommuteAlt.distToPath(b.trip.lat, b.trip.lon, p[0], p[1]) < 10, "on its own way");
        }
        double[][] u = CommuteAlt.waypoints(CommuteStretches.Path.of(a.usual.typical().trip), a.usual.typical().stretches, null, a.book);
        T.eq(2, u.length, "two for the usual way");
    }

    static double[] CommuteTrips_lats(CommuteTrips.Trip t) { return t.lat; }
    static double[] CommuteTrips_lons(CommuteTrips.Trip t) { return t.lon; }

    /** Runs the extraction over any real drive CSVs kept in the repo's test folders. There are none with GPS today; this says so. */
    public static void realDriveLogsIfAny() throws Exception {
        int logs = 0, withGps = 0, trips = 0;
        for (String dir : new String[]{"core/src/test/resources", "core/src/test/data", "routing/src/test/data", "app/src/test"}) {
            java.io.File d = new java.io.File(dir);
            java.io.File[] fs = d.isDirectory() ? d.listFiles() : null;
            if (fs == null) continue;
            for (java.io.File f : fs) {
                if (!f.getName().endsWith(".csv")) continue;
                String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                logs++;
                DrivePositions.Track t = DrivePositions.parse(text, Arrays.asList("rpm"));
                if (t.size() < 2) continue;
                withGps++;
                trips += CommuteTrips.extract(f.getName(), 0, t, t.column("rpm")).size();
            }
        }
        System.out.println("  commute: real drive logs in the repo's test folders: " + logs + ", with GPS: " + withGps + ", trips found: " + trips);
    }
}
