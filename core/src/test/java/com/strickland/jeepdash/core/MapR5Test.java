package com.strickland.jeepdash.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;

/** Off-road tools, fuel stops, speed limits, trip summary and alert pins (batch map5). */
public class MapR5Test {
    private static final TimeZone ET = TimeZone.getTimeZone("America/New_York");
    // Corbett: trailhead near Everglades Acres entrance, and a spot south-west of it
    private static final double LA = 26.8856, LO = -80.4078;

    public static void bearingAndCompass() {
        T.near(0, OffRoad.bearing(0, 0, 1, 0), 0.01, "north");
        T.near(90, OffRoad.bearing(0, 0, 0, 1), 0.01, "east");
        T.near(221.7, OffRoad.bearing(LA, LO, LA - 0.001, LO - 0.001), 0.3, "south-west (longitude degrees are shorter)");
        T.eq("SW", OffRoad.compass16(225), "SW");
        T.eq("N", OffRoad.compass16(359), "N wraps");
        T.eq("NNE", OffRoad.compass16(20), "NNE");
        T.near(-90, OffRoad.relativeBearing(0, 90), 0.001, "pin left of heading");
        T.near(170, OffRoad.relativeBearing(350, 180), 0.001, "wraps");
        T.ok(Double.isNaN(OffRoad.relativeBearing(10, Double.NaN)), "no heading, no arrow");
        String t = OffRoad.toPinText(LA, LO, LA + 0.0010, LO);
        T.ok(t.startsWith("3") && t.contains("ft N"), t);
    }

    public static void truckPinRoundTrip() {
        OffRoad.Pin p = new OffRoad.Pin(LA, LO, 1700000000000L, "gate\tby the\ncanal");
        OffRoad.Pin q = OffRoad.decodePin(OffRoad.encodePin(p));
        T.near(LA, q.lat, 1e-7, "lat");
        T.near(LO, q.lon, 1e-7, "lon");
        T.eq(1700000000000L, q.timeMs, "time");
        T.eq("gate by the canal", q.note, "note cleaned");
        T.ok(OffRoad.decodePin("junk") == null, "junk");
        T.ok(OffRoad.decodePin("99\t0\t1\t") == null, "bad latitude");
        T.eq(2, OffRoad.decodePins(OffRoad.encodePin(p) + "\n\n" + OffRoad.encodePin(p) + "\nx").size(), "list");
        T.ok(OffRoad.parkedFor(120000, 90000), "parked");
    }

    public static void slopeNamesItsSource() {
        double[] g = OffRoad.slope(4.2, 10);
        T.eq((int) OffRoad.SlopeSource.GPS_ALTITUDE.ordinal(), (int) g[1], "GPS first");
        T.ok(OffRoad.slopeText(g).contains("GPS altitude"), OffRoad.slopeText(g));
        double[] p = OffRoad.slope(Double.NaN, 5.7106);
        T.near(10, p[0], 0.05, "5.7 degrees is 10 percent");
        T.ok(OffRoad.slopeText(p).contains("tilt"), "tilt named");
        T.eq("--", OffRoad.slopeText(OffRoad.slope(Double.NaN, Double.NaN)), "none");
    }

    public static void trailNotes() {
        List<TrailNotes.Note> l = new ArrayList<>();
        l.add(new TrailNotes.Note("a", LA, LO, TrailNotes.Level.HARD, "Route 4", "deep sand, \"air down\"", 5));
        l.add(new TrailNotes.Note("b", LA + 0.01, LO, TrailNotes.Level.EASY, "", "gravel", 6));
        List<TrailNotes.Note> back = TrailNotes.decodeAll(TrailNotes.encodeAll(l));
        T.eq(2, back.size(), "round trip");
        T.eq("Hard · Route 4", back.get(0).title(), "title");
        T.eq(TrailNotes.Level.EASY, back.get(1).level, "level");
        T.eq(1, TrailNotes.near(back, LA, LO, 200).size(), "near");
        T.eq("a", TrailNotes.near(back, LA, LO, 5000).get(0).id, "nearest first");
        String j = TrailNotes.geoJson(back);
        T.ok(j.contains("\"d\":\"HARD\"") && j.contains("[-80.407800,26.885600]"), j);
        T.eq(TrailNotes.Level.MODERATE, TrailNotes.Level.of("zzz"), "default level");
    }

    private static double[][] routeLine() {
        // a straight route going east along latitude LA for 3 km, running distances
        int n = 7;
        double[] la = new double[n], lo = new double[n], d = new double[n];
        for (int i = 0; i < n; i++) { la[i] = LA; lo[i] = LO + i * 0.005; d[i] = i == 0 ? 0 : d[i - 1] + TrailLog.metres(la[i - 1], lo[i - 1], la[i], lo[i]); }
        return new double[][]{la, lo, d};
    }

    public static void fuelStopsAlongRoute() {
        double[][] r = routeLine();
        List<String> names = Arrays.asList("Shell", "Circle K", "Far away", "Behind", "Shell");
        List<double[]> pts = Arrays.asList(
                new double[]{LA + 0.002, LO + 0.011},      // ~220 m north of the line
                new double[]{LA - 0.001, LO + 0.027},      // ~110 m south
                new double[]{LA + 0.05, LO + 0.011},       // 5 km off
                new double[]{LA, LO + 0.001},              // behind the Jeep
                new double[]{LA + 0.0021, LO + 0.0111});   // same Shell, tile repeat
        double from = TrailLog.metres(LA, LO, LA, LO + 0.004);
        List<FuelStops.Stop> s = FuelStops.along(r[0], r[1], r[2], from, names, pts, FuelStops.DEFAULT_OFF_M);
        T.eq(2, s.size(), "two stations ahead on the route: " + s.size());
        T.eq("Shell", s.get(0).name, "first");
        T.eq("Circle K", s.get(1).name, "second");
        T.ok(s.get(0).alongM < s.get(1).alongM, "order");
        T.near(220, s.get(0).offM, 15, "off the route");
        T.ok(FuelStops.text(s.get(0), from).contains("ahead"), FuelStops.text(s.get(0), from));
    }

    /** The router's own tag table (assets/route/lookups.dat): every bucket name it can hand back parses, and the ambiguous ones are ranges. */
    public static void speedLimitBucketsFromTheRealTagTable() throws IOException {
        File f = null;
        for (String b : new String[]{"app/src/main/assets/route/lookups.dat", "../app/src/main/assets/route/lookups.dat"}) if (new File(b).isFile()) f = new File(b);
        T.ok(f != null, "lookups.dat found");
        int lines = 0;
        for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
            if (!l.startsWith("maxspeed;")) continue;
            String[] w = l.substring(l.indexOf(' ') + 1).trim().split(" ");
            if (w[0].equals("urban") || w[0].equals("rural")) { T.ok(SpeedLimit.parse(w[0]) == null, "urban is no number"); continue; }
            lines++;
            double[] first = SpeedLimit.parse(w[0]);
            T.ok(first != null, "bucket name parses: " + w[0]);
            for (String a : w) {
                double[] x = SpeedLimit.parse(a);
                T.ok(x != null, "alias parses: " + a);
                if (a.endsWith("mph")) T.ok(x[0] == x[1], "named mph is exact: " + a);
            }
        }
        T.ok(lines >= 13, "13 numeric buckets: " + lines);
        T.eq("35-40", SpeedLimit.text(SpeedLimit.parse("60")[0], SpeedLimit.parse("60")[1]), "60 is 35 or 40 mph");
        T.eq("30", SpeedLimit.text(SpeedLimit.parse("50")[0], SpeedLimit.parse("50")[1]), "50 is 30 mph");
        T.eq("45", SpeedLimit.text(SpeedLimit.parse("45_mph")[0], SpeedLimit.parse("45_mph")[1]), "exact");
        T.ok(SpeedLimit.parse("none") == null && SpeedLimit.parse("signals") == null && SpeedLimit.parse(null) == null && SpeedLimit.parse("") == null, "non numbers");
    }

    public static void speedLimitAlongRouteAndWarning() {
        double nan = Double.NaN;
        SpeedLimit.Track a = new SpeedLimit.Track(new double[]{nan, 30, 30}, new double[]{nan, 30, 30});
        SpeedLimit.Track b = new SpeedLimit.Track(new double[]{nan, 35, nan}, new double[]{nan, 40, nan});
        SpeedLimit.Track j = SpeedLimit.Track.join(a, b);
        T.eq(5, j.lo.length, "joined length");
        T.ok(j.at(0)[1] == 30, "first segment: way into node 1");
        T.ok(j.at(2)[1] == 40, "after the join: 35-40");
        T.ok(j.at(3)[1] == 40, "carries the last known limit");
        T.ok(new SpeedLimit.Track(new double[]{nan, nan}, new double[]{nan, nan}).at(0) == null, "nothing known, nothing shown");
        SpeedLimit.Watch w = new SpeedLimit.Watch();
        T.ok(!w.update(0, 50, 40, 3), "just over");
        T.ok(!w.update(2000, 50, 40, 3), "not long enough");
        T.ok(w.update(4500, 50, 40, 3), "over for 4 s");
        T.ok(!w.update(5000, 41, 40, 3), "back under margin resets");
        T.ok(!w.update(5100, 50, Double.NaN, 3), "no limit, no warning");
    }

    /** A drive log in the shape the app writes (time_ms, vehicle, columns..., gps columns at the end). */
    private static String log(boolean fuelAtEnd) {
        StringBuilder sb = new StringBuilder("time_ms,vehicle,speed,fuel_used,gps_lat,gps_lon,gps_alt_m,gps_bearing\n");
        long t = 1_700_000_000_000L;
        double lat = LA, lon = LO, gal = 0;
        for (int i = 0; i < 600; i++) {                      // 10 minutes, 1 Hz
            boolean stopped = i >= 250 && i < 330;           // an 80 s stop in the middle
            double mph = stopped ? 0 : 30;
            if (!stopped) lon += 0.00001 * 1.0 * 3.0;        // about 30 m a second east: 67 mph ... scaled below
            double mps = mph / 2.23694;
            gal += mps * 1 / 1609.344 / 18.0;                // 18 mpg
            boolean fuelBlank = !fuelAtEnd && i >= 500;
            sb.append(t + i * 1000L).append(",Jeep,").append(mph).append(',').append(fuelBlank ? "" : String.valueOf(gal)).append(',').append(lat).append(',').append(lon).append(",3.1,90\n");
        }
        return sb.toString();
    }

    public static void tripSummaryFromARealShapedLog() {
        DrivePositions.Track t = DrivePositions.parse(log(true), TripSummary.columns());
        TripSummary s = TripSummary.of(t);
        T.ok(s != null, "trip");
        T.eq(1, s.stops, "one stop");
        T.near(84, s.stopPoints.get(0)[2], 10, "stop seconds");
        T.near(599000, s.durationMs, 1, "duration");
        T.ok(s.movingMs < s.durationMs - 70000, "moving time leaves the stop out");
        T.ok(!Double.isNaN(s.mpg), "mpg from the logged fuel: " + s.line());
        T.ok(s.miles > 0.9, "miles " + s.miles);
        T.near(s.miles / s.gallons, s.mpg, 1e-9, "mpg is miles over logged gallons");
        T.ok(s.line().contains("mpg") && s.line().contains("1 stop"), s.line());
    }

    public static void noMpgWithoutCompleteFuel() {
        TripSummary s = TripSummary.of(DrivePositions.parse(log(false), TripSummary.columns()));
        T.ok(Double.isNaN(s.mpg), "fuel counter went blank before the end: no mpg");
        T.ok(s.line().endsWith("mpg --"), s.line());
        String noFuel = "time_ms,vehicle,gps_lat,gps_lon,gps_alt_m,gps_bearing\n1000,Jeep,26.9,-80.4,3,0\n61000,Jeep,26.91,-80.4,3,0\n";
        TripSummary n = TripSummary.of(DrivePositions.parse(noFuel, TripSummary.columns()));
        T.ok(n != null && Double.isNaN(n.mpg), "older log, no fuel column: no mpg");
        T.ok(TripSummary.of(DrivePositions.parse("time_ms,vehicle,speed\n1,Jeep,3\n", TripSummary.columns())) == null, "no positions, no trip");
    }

    public static void tripReplayInterpolates() {
        DrivePositions.Track t = DrivePositions.parse(log(true), TripSummary.columns());
        double[] a = TripSummary.at(t, 0), z = TripSummary.at(t, 1), m = TripSummary.at(t, 0.5);
        T.near(LA, a[0], 1e-6, "start lat");
        T.ok(z[1] > a[1], "end is east of the start");
        T.ok(m[1] > a[1] && m[1] < z[1] + 1e-9, "middle between");
        T.near(90, a[2], 1, "heading east");
    }

    private static long at(int month, int day, int hour, int min) {
        java.util.Calendar c = java.util.Calendar.getInstance(ET);
        c.clear();
        c.set(2026, month - 1, day, hour, min);
        return c.getTimeInMillis();
    }

    public static void alertsLearnRepeatsByTimeAndWeekday() {
        List<AlertPins.Spot> all = new ArrayList<>();
        // three Tuesdays (2026-11-03, 10, 17) at about 8 AM on the same road
        AlertPins.report(all, AlertPins.Type.POLICE, LA, LO, at(11, 3, 8, 5), "p1");
        AlertPins.report(all, AlertPins.Type.POLICE, LA + 0.0005, LO, at(11, 10, 7, 55), "p2");
        T.eq(1, all.size(), "the two reports 55 m apart are one spot");
        T.eq(2, all.get(0).reports.size(), "two reports");
        AlertPins.report(all, AlertPins.Type.POLICE, LA, LO + 0.0003, at(11, 17, 8, 20), "p3");
        AlertPins.report(all, AlertPins.Type.CRASH, LA, LO, at(11, 17, 8, 20), "c1");
        T.eq(2, all.size(), "a crash is its own spot");
        AlertPins.Spot police = all.get(0);
        T.eq(AlertPins.Why.USUAL, AlertPins.why(police, at(11, 24, 8, 0), ET), "next Tuesday 8:00: usual");
        T.eq(AlertPins.Why.NONE, AlertPins.why(police, at(11, 24, 15, 0), ET), "Tuesday 3 PM: not usual");
        T.eq(AlertPins.Why.USUAL, AlertPins.why(police, at(11, 25, 8, 0), ET), "Wednesday 8:00: three reports at this hour on other days count");
        AlertPins.Spot two = new AlertPins.Spot("t", AlertPins.Type.SPEED_TRAP, LA, LO);
        two.reports.add(at(11, 3, 8, 0)); two.reports.add(at(11, 10, 8, 0));
        T.eq(AlertPins.Why.NONE, AlertPins.why(two, at(11, 25, 8, 0), ET), "two reports on other weekdays: not enough");
        T.eq(AlertPins.Why.USUAL, AlertPins.why(two, at(11, 24, 8, 0), ET), "two on this weekday: enough");
        T.eq(AlertPins.Why.FRESH, AlertPins.why(police, at(11, 17, 9, 0), ET), "an hour after a report: fresh");
        T.ok(AlertPins.learnedText(police, ET).contains("Tuesdays around 8:"), AlertPins.learnedText(police, ET));
        AlertPins.Spot crash = all.get(1);
        T.eq(AlertPins.Why.NONE, AlertPins.why(crash, at(11, 18, 9, 0), ET), "a crash from yesterday is over");
        // saved text round trip
        List<AlertPins.Spot> back = AlertPins.decode(AlertPins.encode(all));
        T.eq(2, back.size(), "decode");
        T.eq(3, back.get(0).reports.size(), "reports kept");
        T.ok(AlertPins.geoJson(back).contains("\"a\":\"POLICE\""), "geojson");
    }

    public static void alertWarningDistanceAndDirection() {
        T.near(250, AlertPins.warnDistanceM(10, false), 0.1, "slow: the floor");
        T.near(55 / 2.23694 * 12, AlertPins.warnDistanceM(55, false), 0.1, "55 mph: 12 s");
        T.ok(AlertPins.warnDistanceM(55, true) > 2 * AlertPins.warnDistanceM(55, false) - 1, "earlier is about twice as far");
        List<AlertPins.Spot> all = new ArrayList<>();
        long now = at(11, 17, 8, 30);
        AlertPins.Spot s = AlertPins.report(all, AlertPins.Type.HAZARD, LA, LO + 0.004, now - 600000, "h1");     // ~400 m east
        T.ok(AlertPins.approaching(all, LA, LO, 90, 40, false, now, ET) == null, "40 mph: 215 m floor 250 m, spot at 400 m: not yet");
        T.ok(AlertPins.approaching(all, LA, LO, 90, 40, true, now, ET) == s, "earlier warning catches it");
        T.ok(AlertPins.approaching(all, LA, LO, 270, 40, true, now, ET) == null, "heading away: no warning");
        T.ok(AlertPins.approaching(all, LA, LO, Double.NaN, 40, true, now, ET) == s, "no heading: any direction");
        T.ok(AlertPins.approaching(all, LA, LO, 90, 40, true, now + 30L * 3600000, ET) == null, "a day-old hazard is stale");
        T.ok(AlertPins.phrase(s, 400, AlertPins.Why.FRESH).contains("hazard ahead"), AlertPins.phrase(s, 400, AlertPins.Why.FRESH));
        AlertPins.Said said = new AlertPins.Said();
        T.ok(said.first(s) && !said.first(s), "said once");
        said.far(all, LA + 0.05, LO);
        T.ok(said.first(s), "said again after leaving");
    }

    public static void avoidSpotsBecomeRouterNogos() {
        List<AlertPins.Spot> all = new ArrayList<>();
        long now = at(11, 17, 8, 30);
        AlertPins.report(all, AlertPins.Type.CLOSED, LA, LO, now - 3600000, "x");
        AlertPins.report(all, AlertPins.Type.POLICE, LA + 0.01, LO, now - 3600000, "y");
        AlertPins.report(all, AlertPins.Type.POLICE, LA + 0.02, LO, now - 40L * 86400000, "z");     // old, never repeated
        List<double[]> n = AlertPins.nogos(all, now, ET);
        T.eq(2, n.size(), "the old police report is not avoided");
        T.ok(Double.isNaN(n.get(0)[3]), "road closed: never through");
        T.ok(n.get(1)[3] == AlertPins.AVOID_COST, "police: a cost");
    }

    public static void marksAreOneGeoJsonSource() {
        String j = new OffRoad.Marks().add(LA, LO, OffRoad.TRUCK_COLOR, "Truck").add(LA, LO + 0.01, OffRoad.alertColor(AlertPins.Type.POLICE), "Po\"lice").json();
        T.ok(j.startsWith("{\"type\":\"FeatureCollection\"") && j.endsWith("]}"), j);
        T.ok(j.contains("\"n\":\"Truck\"") && j.contains("Po\\\"lice") && j.contains("[-80.407800,26.885600]"), j);
        T.eq("{\"type\":\"FeatureCollection\",\"features\":[]}", new OffRoad.Marks().json(), "empty");
    }
}
