package com.strickland.jeepdash.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The scenic drives feature on South Florida coordinates: the library file, the loop generator, the scorer and the thumbs. */
public final class ScenicTest {
    private ScenicTest() { }

    static final double WPB_LAT = 26.7153, WPB_LON = -80.0534;

    static List<ScenicDrives.Drive> library() throws Exception {
        for (String p : new String[]{"app/src/main/assets/scenic/drives.json", "../app/src/main/assets/scenic/drives.json"}) {
            File f = new File(p);
            if (f.isFile()) return ScenicDrives.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        }
        throw new AssertionError("drives.json not found from " + new File(".").getAbsolutePath());
    }

    // ---------------- library ----------------

    public static void libraryReadsAllNineDrives() throws Exception {
        List<ScenicDrives.Drive> ds = library();
        T.eq(9, ds.size(), "nine drives");
        ScenicDrives.Drive a1a = ScenicDrives.byId(ds, "a1a-delray-pb");
        T.ok(a1a != null && a1a.via.length == 6 && !a1a.loop && a1a.hasTag("water"), "a1a");
        T.ok(Math.abs(a1a.via[0][0] - 26.45933) < 1e-9 && Math.abs(a1a.via[0][1] + 80.05868) < 1e-9, "coordinates kept as written");
        T.ok(ScenicDrives.byId(ds, "pb-island").loop, "island is a loop");
        ScenicDrives.Drive c = ScenicDrives.byId(ds, "corbett");
        T.ok(c.dirt && c.via.length == 0 && "J.W. Corbett".equals(c.fwcArea), "corbett is an area drive");
        for (ScenicDrives.Drive d : ds) {
            T.ok(!d.name.isEmpty() && !d.notes.isEmpty(), d.id + " has words");
            for (double[] p : d.via) T.ok(p[0] > 26 && p[0] < 28 && p[1] < -80 && p[1] > -81, d.id + " is in South Florida");
        }
        T.ok(ScenicDrives.byId(ds, "pb-island").straightMiles() > 3, "straight miles");
        T.eq(ds.size() - 1, countDrivesIn(ScenicDrives.anchors(ds)), "dirt drives give no anchors");
    }

    private static int countDrivesIn(List<ScenicDrives.Anchor> as) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (ScenicDrives.Anchor a : as) ids.add(a.drive.id);
        return ids.size();
    }

    public static void badLibraryFilesAreRefused() {
        try { ScenicDrives.parse("[1,2]"); throw new AssertionError("an array is not a library"); } catch (IllegalArgumentException expected) { /* good */ }
        T.eq(0, ScenicDrives.parse("{\"drives\":[{\"name\":\"no id\"}]}").size(), "a drive with no id is skipped");
    }

    public static void corbettEntrancesAreFoundInTheStoredFwcText() {
        String part = "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-80.3000,26.8700]},\"properties\":{\"_ds\":\"ent\",\"NAME_ENT\":\"Gate 1\",\"NAME_WMA\":\"J.W. Corbett WMA\"}},"
                + "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-80.1500,26.9000]},\"properties\":{\"_ds\":\"ent\",\"NAME_ENT\":\"Main entrance\",\"NAME_WMA\":\"J. W. Corbett WMA\"}},"
                + "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-80.5000,26.9500]},\"properties\":{\"_ds\":\"ent\",\"NAME_ENT\":\"North gate\",\"NAME_WMA\":\"Corbett\"}},"
                + "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[-81.0000,27.1000]},\"properties\":{\"_ds\":\"ent\",\"NAME_ENT\":\"Other\",\"NAME_WMA\":\"Dupuis\"}},"
                + "{\"type\":\"Feature\",\"geometry\":null,\"properties\":{\"NAME_WMA\":\"Corbett\"}}";
        List<ScenicDrives.Entrance> es = ScenicDrives.entrances(part, "Corbett");
        T.eq(3, es.size(), "three Corbett entrances (the Dupuis one and the one with no point are left out)");
        ScenicDrives.Entrance near = ScenicDrives.nearest(es, WPB_LAT, WPB_LON);
        T.eq("Main entrance", near.name, "nearest to West Palm Beach");
        T.near(26.9, near.lat, 1e-9, "lat from the second coordinate");
        T.near(-80.15, near.lon, 1e-9, "lon from the first");
        T.eq(0, ScenicDrives.entrances("not json", "Corbett").size(), "damaged text gives none");
        T.eq(0, ScenicDrives.entrances("", "Corbett").size(), "no text gives none");
        T.ok(ScenicDrives.nearest(new ArrayList<>(), 1, 1) == null, "none nearest");
    }

    // ---------------- stats ----------------

    static ScenicStats sample() {
        ScenicStats s = new ScenicStats();
        s.addSegment("highway=secondary estimated_river_class=5 estimated_forest_class=2 surface=asphalt", 3200, false);
        s.addSegment("highway=residential estimated_forest_class=4 estimated_town_class=3", 1600, false);
        s.addSegment("highway=tertiary bridge=movable estimated_river_class=6", 80, false);
        s.addSegment("highway=tertiary bridge=movable estimated_river_class=6", 40, false);
        s.addSegment("highway=residential estimated_town_class=6", 1100, false);
        for (int i = 0; i < 5; i++) s.addNode("highway=traffic_signals");
        s.addNode("crossing=zebra");
        return s;
    }

    public static void statsCountOnlyWhatTheTagsSay() {
        ScenicStats s = sample();
        T.eq("5", ScenicStats.tag("a=1 estimated_river_class=5 b=2", "estimated_river_class"), "tag read");
        T.ok(ScenicStats.tag("estimated_river_class=5", "river") == null && ScenicStats.tag(null, "x") == null, "no partial key");
        T.ok(Math.abs(s.totalM - 6020) < 1e-6, "total " + s.totalM);
        T.ok(Math.abs(s.riverM - 3320) < 1e-6 && Math.abs(s.forestM - 1600) < 1e-6 && Math.abs(s.scenicM - 4920) < 1e-6, "river/forest/union");
        T.ok(Math.abs(s.townM - 1100) < 1e-6, "dense town only class 5-6");
        T.eq(5, s.lights, "five lights, a zebra is not one");
        T.eq(1, s.movableBridges, "two stretches of one drawbridge are one drawbridge");
        T.ok(s.highwayM.get("residential") == 2700, "metres by highway");
    }

    public static void statsMergeAndFlagTheBadThings() {
        ScenicStats a = sample(), b = new ScenicStats();
        b.addSegment("highway=residential access=destination surface=gravel", 300, true);
        b.addSegment("highway=service access=private", 50, false);
        b.addNode("barrier=lift_gate");
        b.addNode("barrier=gate access=yes");
        b.addNode("noexit=yes");
        a.merge(b);
        T.ok(a.destinationM == 300 && a.privateM == 50 && a.unpavedM == 300, "destination/private/unpaved metres");
        T.eq(1, a.gateNodes, "a gate that says access=yes is open");
        T.eq(1, a.noexitNodes, "dead end node");
        T.eq(5, a.lights, "lights kept in a merge");
        T.ok(a.lightsPerMile() > 1 && a.lightsPerMile() < 1.6, "lights per mile " + a.lightsPerMile());
    }

    // ---------------- loop generator ----------------

    static double perimeterM(double lat, double lon, double[][] via) {
        double m = 0, la = lat, lo = lon;
        for (double[] p : via) { m += TrailLog.metres(la, lo, p[0], p[1]); la = p[0]; lo = p[1]; }
        return m + TrailLog.metres(la, lo, lat, lon);
    }

    public static void loopsAreDeterministicAndRightSized() throws Exception {
        List<ScenicDrives.Anchor> an = ScenicDrives.anchors(library());
        List<ScenicLoop.Candidate> a = ScenicLoop.generate(WPB_LAT, WPB_LON, 60, ScenicLoop.Dir.ANY, an, 7);
        List<ScenicLoop.Candidate> b = ScenicLoop.generate(WPB_LAT, WPB_LON, 60, ScenicLoop.Dir.ANY, an, 7);
        List<ScenicLoop.Candidate> c = ScenicLoop.generate(WPB_LAT, WPB_LON, 60, ScenicLoop.Dir.ANY, an, 8);
        T.ok(a.size() >= 4 && a.size() <= 6, "four to six candidates, got " + a.size());
        T.eq(a.size(), b.size(), "same seed, same count");
        for (int i = 0; i < a.size(); i++) T.ok(Arrays.deepEquals(a.get(i).via, b.get(i).via) && a.get(i).label.equals(b.get(i).label), "same seed, same loop " + i);
        boolean differs = a.size() != c.size();
        for (int i = 0; i < Math.min(a.size(), c.size()); i++) if (!Arrays.deepEquals(a.get(i).via, c.get(i).via)) differs = true;
        T.ok(differs, "another seed gives other loops");
        for (ScenicLoop.Candidate k : a) {
            double km = perimeterM(WPB_LAT, WPB_LON, k.via) / 1000;
            T.ok(km > 12 && km < 55, "an hour's loop is a plausible size: " + km + " km");
            T.ok(k.via.length >= 3, "helpers");
        }
        double short30 = perimeterM(WPB_LAT, WPB_LON, ScenicLoop.generate(WPB_LAT, WPB_LON, 30, ScenicLoop.Dir.ANY, null, 1).get(0).via);
        double half = perimeterM(WPB_LAT, WPB_LON, ScenicLoop.generate(WPB_LAT, WPB_LON, 240, ScenicLoop.Dir.ANY, null, 1).get(0).via);
        T.ok(half > short30 * 3, "half a day is much bigger than half an hour: " + short30 + " vs " + half);
    }

    public static void directionsPointTheRightWay() {
        double[][] want = {{1, 0}, {-1, 0}, {0, -1}};     // north, south, west: sign of lat and lon change of the loop's centroid
        ScenicLoop.Dir[] dirs = {ScenicLoop.Dir.NORTH, ScenicLoop.Dir.SOUTH, ScenicLoop.Dir.WEST};
        for (int d = 0; d < dirs.length; d++) {
            List<ScenicLoop.Candidate> cs = ScenicLoop.generate(26.64, -80.20, 120, dirs[d], null, 3);
            T.ok(cs.size() >= 4, "candidates");
            double dLat = 0, dLon = 0;
            for (ScenicLoop.Candidate k : cs) for (double[] p : k.via) { dLat += p[0] - 26.64; dLon += p[1] + 80.20; }
            if (want[d][0] != 0) T.ok(dLat * want[d][0] > 0 && Math.abs(dLat) > Math.abs(dLon) * 0.5, dirs[d] + " loops lean the right way: " + dLat + "," + dLon);
            else T.ok(dLon < 0 && Math.abs(dLon) > Math.abs(dLat) * 0.5, dirs[d] + " loops lean west: " + dLat + "," + dLon);
        }
    }

    public static void coastLoopsHeadEastAndStayOutOfTheSea() throws Exception {
        List<ScenicDrives.Anchor> an = ScenicDrives.anchors(library());
        List<ScenicLoop.Candidate> cs = ScenicLoop.generate(26.6, -80.12, 120, ScenicLoop.Dir.COAST, an, 5);
        T.ok(cs.size() >= 4, "candidates");
        double east = 0;
        for (ScenicLoop.Candidate k : cs) for (double[] p : k.via) {
            double cl = ScenicLoop.coastLon(p[0]);
            if (!Double.isNaN(cl)) T.ok(p[1] <= cl + 1e-9 || nearAnchor(an, p), "helper " + p[0] + "," + p[1] + " is not in the sea (coast " + cl + ")");
            east += p[1] + 80.12;
        }
        T.ok(east > 0, "coast loops lean east of the start");
        T.ok(Math.abs(ScenicLoop.coastLon(26.705) - (-80.033)) < 1e-9, "shoreline table at Palm Beach");
        T.ok(Double.isNaN(ScenicLoop.coastLon(40)), "no shoreline table far away");
    }

    private static boolean nearAnchor(List<ScenicDrives.Anchor> an, double[] p) {
        for (ScenicDrives.Anchor a : an) if (Math.abs(a.lat - p[0]) < 1e-5 && Math.abs(a.lon - p[1]) < 1e-5) return true;
        return false;
    }

    public static void loopsSnapToSavedDrivesNearby() throws Exception {
        List<ScenicDrives.Anchor> an = ScenicDrives.anchors(library());
        // from Juno Beach, with a short loop: the Juno A1A waypoints are right there
        List<ScenicLoop.Candidate> cs = ScenicLoop.generate(26.8700, -80.0600, 30, ScenicLoop.Dir.ANY, an, 11);
        boolean used = false;
        for (ScenicLoop.Candidate k : cs) if (!k.driveIds.isEmpty()) {
            used = true;
            T.ok(k.note.startsWith("uses saved drive \""), k.note);
            for (String id : k.driveIds) T.ok(ScenicDrives.byId(library(), id) != null, "a real drive id");
        }
        T.ok(used, "at least one loop near Juno uses a saved drive");
        for (ScenicLoop.Candidate k : ScenicLoop.generate(WPB_LAT, WPB_LON, 60, ScenicLoop.Dir.ANY, null, 2)) T.eq("", k.note, "no anchors, no note");
    }

    // ---------------- scoring ----------------

    static NavRoute line(double[][] pts) {
        double[] la = new double[pts.length], lo = new double[pts.length];
        for (int i = 0; i < pts.length; i++) { la[i] = pts[i][0]; lo[i] = pts[i][1]; }
        return NavRoute.fromHints(NavRoute.Kind.CAR, la, lo, null, new int[0], new int[0], new int[0], "Home");
    }

    /** A square loop about 8 km round, and the same road out and back. */
    static NavRoute loop() { return line(new double[][]{{26.70, -80.10}, {26.70, -80.06}, {26.74, -80.06}, {26.74, -80.10}, {26.70, -80.10}}); }
    static NavRoute outAndBack() { return line(new double[][]{{26.70, -80.10}, {26.70, -80.06}, {26.74, -80.06}, {26.70, -80.06}, {26.70, -80.10}}); }

    static ScenicScore.Options opts() { return new ScenicScore.Options(false, false); }

    public static void hardRejectsWhateverElseIsGood() {
        ScenicStats s = sample();
        s.addNode("noexit=yes");
        ScenicScore.Result r = ScenicScore.score(s, loop(), 3600, 60, opts(), null, null, null, "");
        T.ok(r.rejected && r.rejectReason.equals("a dead end"), "dead end: " + r.rejectReason);
        ScenicStats p = sample();
        p.addSegment("highway=service access=private", 30, false);
        T.ok(ScenicScore.score(p, null, 3600, 60, opts(), null, null, null, "").rejected, "private");
        ScenicStats g = sample();
        g.addNode("barrier=gate");
        T.ok(ScenicScore.score(g, null, 3600, 60, opts(), null, null, null, "").rejectReason.contains("gate"), "gate");
        ScenicStats d = sample();
        d.addSegment("highway=track tracktype=grade3", 400, true);
        T.ok(ScenicScore.score(d, null, 3600, 60, opts(), null, null, null, "").rejectReason.equals("dirt road"), "dirt when off");
        ScenicScore.Result ok = ScenicScore.score(d, null, 3600, 60, new ScenicScore.Options(true, false), null, null, null, "");
        T.ok(!ok.rejected && ok.reason.contains("0.2 mi dirt"), "dirt when on is fine and is said: " + ok.reason);
        T.ok(ScenicScore.score(sample(), null, 3600, 60, opts(), null, null, null, "").score > -100, "a clean drive scores");
    }

    public static void reasonLineSaysWhatItIs() {
        ScenicStats s = new ScenicStats();
        s.addSegment("highway=secondary estimated_river_class=5", 6400, false);
        s.addSegment("highway=secondary", 3600, false);
        for (int i = 0; i < 5; i++) s.addNode("highway=traffic_signals");
        s.addSegment("highway=tertiary bridge=movable", 50, false);
        T.eq("64% by the water · 5 lights · 1 drawbridge", ScenicScore.reason(s, opts(), ""), "the mockup's line");
        T.ok(ScenicScore.reason(s, opts(), "uses saved drive \"Juno A1A\"").endsWith(" · uses saved drive \"Juno A1A\""), "note on the end");
        ScenicStats t = new ScenicStats();
        t.addSegment("highway=secondary estimated_forest_class=5", 4800, false);
        t.addSegment("highway=secondary", 5200, false);
        t.addNode("highway=traffic_signals");
        T.eq("48% trees and parks · 1 light", ScenicScore.reason(t, opts(), ""), "trees");
        ScenicStats u = new ScenicStats();
        u.addSegment("highway=secondary estimated_forest_class=4", 1000, false);
        u.addSegment("highway=secondary", 9000, false);
        T.eq("10% scenic · no lights · fewest stops", ScenicScore.reason(u, opts(), ""), "plain");
    }

    public static void waterForestAndFewLightsScoreHigher() {
        ScenicStats wet = new ScenicStats(), dry = new ScenicStats(), lit = new ScenicStats();
        wet.addSegment("highway=secondary estimated_river_class=5", 16000, false);
        dry.addSegment("highway=secondary", 16000, false);
        lit.addSegment("highway=secondary estimated_river_class=5", 16000, false);
        for (int i = 0; i < 40; i++) lit.addNode("highway=traffic_signals");
        double w = ScenicScore.score(wet, null, 2400, 40, opts(), null, null, null, "").score;
        double d = ScenicScore.score(dry, null, 2400, 40, opts(), null, null, null, "").score;
        double l = ScenicScore.score(lit, null, 2400, 40, opts(), null, null, null, "").score;
        T.ok(w > d + 30, "water beats none: " + w + " vs " + d);
        T.ok(w > l + 20, "no lights beats 4 a mile: " + w + " vs " + l);
    }

    public static void timeErrorRepeatsAndDrawbridgesCost() {
        ScenicStats s = new ScenicStats();
        s.addSegment("highway=secondary estimated_river_class=5", 16000, false);
        double onTime = ScenicScore.score(s, null, 2400, 40, opts(), null, null, null, "").score;
        double late = ScenicScore.score(s, null, 3600, 40, opts(), null, null, null, "").score;
        T.ok(onTime > late + 20, "on time beats half an hour long");
        T.ok(Math.abs(ScenicScore.score(s, null, Double.NaN, 24, opts(), null, null, null, "").minutes - 16000 / ScenicLoop.AVG_MPS / 60) < 1e-6, "no router time: estimated from the length");
        ScenicStats b = new ScenicStats();
        b.addSegment("highway=secondary estimated_river_class=5 bridge=movable", 16000, false);
        double normal = ScenicScore.score(b, null, 2400, 40, opts(), null, null, null, "").score;
        double fewer = ScenicScore.score(b, null, 2400, 40, new ScenicScore.Options(false, true), null, null, null, "").score;
        T.ok(normal - fewer == ScenicScore.BRIDGE_FEWER - ScenicScore.BRIDGE_NORMAL, "Fewer drawbridges costs more per bridge");
        ScenicStats m = new ScenicStats();
        m.addSegment("highway=motorway", 8000, false);
        m.addSegment("highway=secondary", 8000, false);
        T.ok(ScenicScore.score(m, null, 2400, 40, opts(), null, null, null, "").score < ScenicScore.score(s, null, 2400, 40, opts(), null, null, null, "").score - 20, "motorway share costs");
        ScenicStats dest = new ScenicStats();
        dest.addSegment("highway=residential access=destination", 500, false);
        T.ok(ScenicScore.score(dest, null, 100, 2, opts(), null, null, null, "").score < 0, "destination-only road is penalised, not rejected");
    }

    public static void retracingIsFoundFromTheRouteLine() {
        double loopShare = ScenicScore.repeatShare(loop()), backShare = ScenicScore.repeatShare(outAndBack());
        T.ok(loopShare < 0.05, "a loop barely repeats: " + loopShare);
        T.ok(backShare > 0.35, "an out and back repeats about half: " + backShare);
        ScenicStats s = new ScenicStats();
        s.addSegment("highway=secondary", 14000, false);
        double a = ScenicScore.score(s, loop(), 3000, 50, opts(), null, null, null, "").score;
        double b = ScenicScore.score(s, outAndBack(), 3000, 50, opts(), null, null, null, "").score;
        T.ok(a > b + 15, "the loop beats the out and back: " + a + " vs " + b);
    }

    public static void roadNamesComeFromTheSteps() {
        NavRoute r = NavRoute.fromHints(NavRoute.Kind.CAR, new double[]{26.70, 26.71, 26.72, 26.73}, new double[]{-80.05, -80.05, -80.05, -80.05}, null,
                new int[]{1}, new int[]{2}, new int[]{0}, "Home");
        r.steps.get(0).street = "South Ocean Blvd";
        r.steps.get(1).street = "Home";
        java.util.Map<String, Double> m = ScenicScore.roadMetres(r);
        T.ok(m.containsKey("South Ocean Blvd") && m.get("South Ocean Blvd") > 1000, "named road metres: " + m);
    }

    // ---------------- feedback ----------------

    public static void thumbsAreKeptAsTextAndNudgeTheScore() {
        ScenicFeedback f = new ScenicFeedback();
        f.voteDrive("a1a-delray-pb", 1);
        f.voteRoad("South Ocean Blvd", -1);
        f.voteRoad("south ocean blvd", -1);
        f.voteRoad("Bad|Name\nRoad", 1);
        String text = f.serialize();
        ScenicFeedback g = ScenicFeedback.parse(text);
        T.eq(1, g.driveVote("a1a-delray-pb"), "drive vote kept");
        T.eq(-2, g.roadVote("SOUTH OCEAN BLVD"), "road votes add and ignore case");
        T.eq(1, g.roadVote("bad name road"), "separators in a name are made safe");
        T.eq(text, g.serialize(), "text round trip");
        T.ok(g.nudge(Arrays.asList("a1a-delray-pb"), Arrays.asList("South Ocean Blvd")) == ScenicFeedback.DRIVE_POINTS - 2 * ScenicFeedback.ROAD_POINTS, "nudge sums");
        for (int i = 0; i < 10; i++) g.voteDrive("x", -1);
        T.eq(-ScenicFeedback.LIMIT, g.driveVote("x"), "one key cannot sink below the limit");
        T.ok(ScenicFeedback.parse("garbage\nD|a|zz\nX|a|1\nD||1\nD|ok|9").driveVote("ok") == ScenicFeedback.LIMIT, "damaged lines skipped, big values clamped");
        T.ok(ScenicFeedback.parse(null).isEmpty(), "no text, no votes");
        // the nudge changes the order of two otherwise equal drives
        ScenicStats s = new ScenicStats();
        s.addSegment("highway=secondary estimated_river_class=5", 16000, false);
        double plain = ScenicScore.score(s, null, 2400, 40, opts(), g, null, null, "").score;
        double liked = ScenicScore.score(s, null, 2400, 40, opts(), g, Arrays.asList("a1a-delray-pb"), null, "").score;
        double disliked = ScenicScore.score(s, null, 2400, 40, opts(), g, null, Arrays.asList("South Ocean Blvd"), "").score;
        T.ok(liked > plain && disliked < plain, "thumbs move the score");
    }

    public static void feedbackNudgeIsCappedForRoads() {
        ScenicFeedback f = new ScenicFeedback();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 20; i++) { f.voteRoad("Road " + i, -1); names.add("Road " + i); }
        T.ok(f.nudge(null, names) == -ScenicFeedback.ROAD_CAP, "roads cannot bury a drive by themselves");
    }
}
