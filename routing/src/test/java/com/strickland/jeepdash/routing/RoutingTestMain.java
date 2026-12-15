package com.strickland.jeepdash.routing;

import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.NavTracker;
import com.strickland.jeepdash.core.RouteSegments;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;

/**
 * Routing tests on real data: BRouter's own test extract (a piece of Dreieich, Germany, OpenStreetMap), built into the two segment
 * files under src/test/data/segments, routed with the two profiles the app ships. Same harness as core: every public static
 * no-argument method here is a test.
 */
public class RoutingTestMain {
    private static File profiles() { return new File(System.getProperty("jeepdash.profiles", "app/src/main/assets/route")); }
    private static File data() { return new File(System.getProperty("jeepdash.testdata", "routing/src/test/data")); }
    private static File segments() { return new File(data(), "segments"); }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static BRouterEngine.Result go(String profile, NavRoute.Kind kind, double fLat, double fLon, double tLat, double tLon, double bearing) {
        return BRouterEngine.route(segments(), new File(profiles(), profile), kind, fLat, fLon, tLat, tLon, bearing, "Test", 60000, 64);
    }

    /** The route BRouter's own test uses: it crosses the line between the two segment files. */
    public static void carRouteAcrossTheSegmentBorder() {
        BRouterEngine.Result r = go("car.brf", NavRoute.Kind.CAR, 50.002515, 8.720897, 49.997510, 8.723658, Double.NaN);
        check(r.route != null, "no route: " + r.error + " / " + r.raw);
        check(r.route.totalM() > 600 && r.route.totalM() < 1000, "length " + r.route.totalM());
        check(!Double.isNaN(r.route.totalS()) && r.route.totalS() > 30 && r.route.totalS() < 600, "time " + r.route.totalS());
        check(r.route.lat[0] > 50 && r.route.lat[r.route.size() - 1] < 50, "it should cross latitude 50");
        NavRoute.Step last = r.route.steps.get(r.route.steps.size() - 1);
        check(last.turn == NavRoute.Turn.ARRIVE && last.index == r.route.size() - 1, "the last step is the arrival");
    }

    public static void carRouteHasRealTurnsAndRoundabouts() {
        BRouterEngine.Result r = go("car.brf", NavRoute.Kind.CAR, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN);
        check(r.route != null, "no route: " + r.error + " / " + r.raw);
        int turns = 0, rounds = 0;
        double lastAt = -1;
        for (NavRoute.Step s : r.route.steps) {
            check(s.atM >= lastAt, "steps in order");
            lastAt = s.atM;
            if (s.turn == NavRoute.Turn.ROUNDABOUT) { rounds++; check(s.exit >= 1 && s.exit <= 6, "exit " + s.exit); }
            else if (s.turn != NavRoute.Turn.ARRIVE) turns++;
        }
        check(turns >= 3, "turns " + turns);
        check(rounds >= 1, "roundabouts " + rounds);
        check(r.highwayM.containsKey("residential") && r.highwayM.containsKey("tertiary"), "way tags " + r.highwayM);
        check(!r.highwayM.containsKey("track"), "the car profile stays off tracks: " + r.highwayM);
        check(r.unpavedM == 0, "car on unpaved " + r.unpavedM);
    }

    /** Same two places: the Jeep 4WD profile takes the forest track the car profile will not. */
    public static void jeepProfileUsesTheTrack() {
        BRouterEngine.Result car = go("car.brf", NavRoute.Kind.CAR, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN);
        BRouterEngine.Result jeep = go("jeep4wd.brf", NavRoute.Kind.JEEP, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN);
        check(car.route != null && jeep.route != null, "no route: " + car.error + " / " + jeep.error);
        Double track = jeep.highwayM.get("track");
        check(track != null && track > 500, "the Jeep profile should use the track: " + jeep.highwayM);
        check(jeep.unpavedM > 500, "unpaved " + jeep.unpavedM);
        check(jeep.route.kind == NavRoute.Kind.JEEP, "kind");
        check(jeep.route.totalS() < car.route.totalS(), "the track is the quicker way for the Jeep: " + jeep.route.totalS() + " vs " + car.route.totalS());
    }

    /** A new route asked for while moving the other way still arrives (the heading is honoured, not fatal). */
    public static void rerouteWithAHeading() {
        BRouterEngine.Result a = go("car.brf", NavRoute.Kind.CAR, 50.000491, 8.723037, 50.002899, 8.712737, Double.NaN);
        check(a.route != null, "no route: " + a.error);
        for (double brg : new double[]{0, 90, 180, 270}) {
            BRouterEngine.Result b = go("car.brf", NavRoute.Kind.CAR, 50.000491, 8.723037, 50.002899, 8.712737, brg);
            check(b.route != null, "no route with heading " + brg + ": " + b.error + " / " + b.raw);
            check(b.route.totalM() >= a.route.totalM() - 1, "a forced heading cannot be shorter than the free route");
        }
    }

    /** Driving the found route: the tracker stays on it, counts the steps off and arrives. */
    public static void trackerFollowsARealRoute() {
        BRouterEngine.Result r = go("car.brf", NavRoute.Kind.CAR, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN);
        check(r.route != null, "no route");
        NavTracker t = new NavTracker(r.route);
        long now = 0;
        int lastStep = 0;
        for (double m = 0; m <= r.route.totalM(); m += 9) {
            double[] p = r.route.pointAt(m);
            check(!t.update(now += 1000, p[0], p[1], 9, 5), "never off route at " + m);
            check(t.offM() < 2, "on the line at " + m + ": " + t.offM());
            check(Math.abs(t.alongM() - m) < 3, "along " + t.alongM() + " at " + m);
            check(t.nextIndex() >= lastStep, "steps only go forward");
            lastStep = t.nextIndex();
        }
        double[] end = r.route.pointAt(r.route.totalM());
        t.update(now + 1000, end[0], end[1], 2, 5);
        check(t.arrived(), "arrived");
        check(t.next().turn == NavRoute.Turn.ARRIVE, "the last step is next at the end");
    }

    public static void aPlaceOffTheDataSaysSo() {
        BRouterEngine.Result r = go("car.brf", NavRoute.Kind.CAR, 50.002515, 8.720897, 26.7153, -80.0534, Double.NaN);
        check(r.route == null && r.error != null, "West Palm Beach is not in the test data");
        check(r.error.contains("Routing data") || r.error.contains("no road"), r.error + " / " + r.raw);
        BRouterEngine.Result m = BRouterEngine.route(segments(), new File(profiles(), "none.brf"), NavRoute.Kind.CAR, 50, 8.72, 50.001, 8.72, Double.NaN, "", 1000, 64);
        check(m.route == null && m.error.contains("profile"), m.error);
    }

    /** Both shipped profiles also read with the older tag table (version 10) that the server may still be using. */
    public static void profilesReadWithBothTagTables() throws Exception {
        File tmp = Files.createTempDirectory("jd-routing").toFile();
        try {
            for (String p : new String[]{"car.brf", "jeep4wd.brf"}) Files.copy(new File(profiles(), p).toPath(), new File(tmp, p).toPath());
            Files.copy(new File(data(), "lookups-10.dat").toPath(), new File(tmp, "lookups.dat").toPath());
            for (String p : new String[]{"car.brf", "jeep4wd.brf"}) {
                BRouterEngine.Result r = BRouterEngine.route(segments(), new File(tmp, p), NavRoute.Kind.CAR, 50.000491, 8.723037, 50.002899, 8.712737, Double.NaN, "", 20000, 64);
                // the test segments were built with table 11: with table 10 the profile must parse and the router must then refuse the segments by version
                check(r.route == null && r.error.contains("do not match"), p + " with table 10: " + r.error + " / " + r.raw);
            }
        } finally {
            File[] fs = tmp.listFiles();
            if (fs != null) for (File f : fs) f.delete();
            tmp.delete();
        }
    }

    public static void segmentFileVersionIsReadFromItsHead() throws Exception {
        byte[] all = Files.readAllBytes(new File(segments(), "E5_N50.rd5").toPath());
        byte[] head = java.util.Arrays.copyOf(all, 8);
        String table = new String(Files.readAllBytes(new File(profiles(), "lookups.dat").toPath()), java.nio.charset.StandardCharsets.UTF_8);
        check(RouteSegments.lookupVersion(head) == RouteSegments.tableVersion(table), RouteSegments.lookupVersion(head) + " vs " + RouteSegments.tableVersion(table));
        check(RouteSegments.tableVersion(table) == 11, "shipped table " + RouteSegments.tableVersion(table));
        String old = new String(Files.readAllBytes(new File(data(), "lookups-10.dat").toPath()), java.nio.charset.StandardCharsets.UTF_8);
        check(RouteSegments.tableVersion(old) == 10, "old table");
    }

    public static void messagesInPlainWords() {
        check(BRouterEngine.explain("datafile W85_N25.rd5 not found").contains("Routing data for this area"), "missing file");
        check(BRouterEngine.explain("to-position not mapped in existing datafile").contains("near that place"), "to");
        check(BRouterEngine.explain("from-position not mapped in existing datafile").contains("where the Jeep is"), "from");
        check(BRouterEngine.explain("target island detected for section 0").contains("cannot be reached"), "island");
        check(BRouterEngine.explain("lookup version mismatch (old rd5?) lookups.dat=11 W85_N25.rd5=10").contains("do not match"), "version");
        check(BRouterEngine.explain("track timeout after 60 seconds").contains("out of time"), "timeout");
        check("track".equals(BRouterEngine.tag("highway=track tracktype=grade3", "highway")), "tag");
        check(BRouterEngine.isUnpaved("highway=track tracktype=grade3") && !BRouterEngine.isUnpaved("highway=track tracktype=grade1")
                && BRouterEngine.isUnpaved("highway=residential surface=gravel") && !BRouterEngine.isUnpaved("highway=residential"), "unpaved");
    }

    /** The scenic profile reads with the tag table, routes over the Dreieich data, and fills in the route's statistics from the real tags. */
    public static void scenicProfileRoutesAndFillsStats() {
        BRouterEngine.Result r = go("scenic.brf", NavRoute.Kind.CAR, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN);
        check(r.route != null, "no scenic route: " + r.error + " / " + r.raw);
        check(r.stats != null && r.stats.totalM > 500, "stats total " + (r.stats == null ? -1 : r.stats.totalM));
        check(Math.abs(r.stats.totalM - r.route.totalM()) < r.route.totalM() * 0.02 + 5, "stats length " + r.stats.totalM + " vs route " + r.route.totalM());
        check(!r.stats.highwayM.isEmpty() && r.stats.highwayM.equals(r.highwayM), "metres by highway filled: " + r.stats.highwayM);
        check(!Double.isNaN(r.route.totalS()) && r.route.totalS() > 60, "the kinematic model gives a time " + r.route.totalS());
        check(r.stats.unpavedM == r.unpavedM, "unpaved metres agree");
        check(r.stats.riverM <= r.stats.totalM && r.stats.forestM <= r.stats.totalM && r.stats.scenicM >= Math.max(r.stats.riverM, r.stats.forestM) - 1e-6, "scenic shares are sane");
        System.out.println("  scenic: " + (int) r.stats.totalM + " m, lights " + r.stats.lights + ", river " + (int) r.stats.riverM + " m, forest " + (int) r.stats.forestM
                + " m, town " + (int) r.stats.townM + " m, unpaved " + (int) r.stats.unpavedM + " m, " + r.stats.highwayM);
    }

    /** The switches reach the profile (allow_dirt, avoid_toll, avoid_drawbridges) and a via route adds the legs' statistics up. */
    public static void scenicSwitchesAndViaRoute() {
        java.util.Map<String, String> sw = new java.util.HashMap<>();
        sw.put("allow_dirt", "1");
        sw.put("avoid_toll", "0");
        sw.put("avoid_drawbridges", "1");
        File p = new File(profiles(), "scenic.brf");
        BRouterEngine.Result dirt = BRouterEngine.route(segments(), p, NavRoute.Kind.CAR, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN, "Test", 60000, 64, sw, null);
        check(dirt.route != null, "route with switches: " + dirt.error + " / " + dirt.raw);
        BRouterEngine.Result def = go("scenic.brf", NavRoute.Kind.CAR, 49.9955, 8.7100, 50.0040, 8.7300, Double.NaN);
        check(def.stats.unpavedM <= dirt.stats.unpavedM + 1 || def.stats.unpavedM == 0, "dirt off never has more dirt than dirt on");
        BRouterEngine.Result via = BRouterEngine.routeVia(segments(), p, NavRoute.Kind.CAR, 49.9955, 8.7100, new double[][]{{50.0000, 8.7200}}, 50.0040, 8.7300,
                Double.NaN, "Test", 60000, 64, null, null);
        check(via.route != null, "via route: " + via.error + " / " + via.raw);
        check(Math.abs(via.stats.totalM - via.route.totalM()) < via.route.totalM() * 0.02 + 5, "via stats length " + via.stats.totalM + " vs " + via.route.totalM());
        check(via.stats.totalM >= def.stats.totalM - 5, "going through a waypoint is not shorter than the direct way");
    }

    /** With dirt off the scenic profile never takes an unpaved road; the car profile over the same pair may. */
    public static void scenicNeverUsesDirtUnlessAllowed() {
        double[][] pairs = {{49.9955, 8.7100, 50.0040, 8.7300}, {50.000491, 8.723037, 50.002899, 8.712737}, {50.002515, 8.720897, 49.997510, 8.723658}};
        for (double[] q : pairs) {
            BRouterEngine.Result r = go("scenic.brf", NavRoute.Kind.CAR, q[0], q[1], q[2], q[3], Double.NaN);
            if (r.route != null) check(r.stats.unpavedM == 0, "dirt on a scenic route with dirt off: " + r.stats.unpavedM + " m");
        }
    }

    /** The way tags' maxspeed comes back per node, as the router's own buckets (Germany's data: km/h). */
    public static void speedLimitsComeFromTheWayTags() {
        BRouterEngine.Result r = go("car.brf", NavRoute.Kind.CAR, 50.002515, 8.720897, 49.997510, 8.723658, Double.NaN);
        check(r.route != null && r.limits != null, "limits present");
        check(r.limits.lo.length == r.route.size() && r.limits.hi.length == r.route.size(), "one entry per route node");
        int known = 0;
        for (int i = 0; i < r.limits.hi.length; i++) if (!Double.isNaN(r.limits.hi[i])) { known++; check(r.limits.lo[i] <= r.limits.hi[i] && r.limits.hi[i] <= 80, "sane limit " + r.limits.hi[i]); }
        System.out.println("  limits: " + known + " of " + r.limits.hi.length + " nodes have a tagged limit");
    }

    /** A road-closed pin on the route (hard no-go) makes the router go another way or say it cannot; it never routes through. */
    public static void avoidSpotKeepsTheRouteOutOfIt() {
        BRouterEngine.Result r = go("car.brf", NavRoute.Kind.CAR, 50.002515, 8.720897, 49.997510, 8.723658, Double.NaN);
        check(r.route != null, "base route");
        int mid = r.route.size() / 2;
        java.util.List<double[]> avoid = new java.util.ArrayList<>();
        avoid.add(new double[]{r.route.lat[mid], r.route.lon[mid], 60, Double.NaN});
        BRouterEngine.Result a = BRouterEngine.route(segments(), new File(profiles(), "car.brf"), NavRoute.Kind.CAR, 50.002515, 8.720897, 49.997510, 8.723658, Double.NaN, "Test", 60000, 64, null, avoid);
        if (a.route != null) {
            for (int i = 0; i < a.route.size(); i++)
                check(com.strickland.jeepdash.core.TrailLog.metres(a.route.lat[i], a.route.lon[i], r.route.lat[mid], r.route.lon[mid]) >= 50, "route passes through the no-go at node " + i);
            System.out.println("  avoid: detour " + Math.round(a.route.totalM() - r.route.totalM()) + " m longer");
        } else System.out.println("  avoid: no way round: " + a.error);
        // a cost-only spot still finds a route
        avoid.set(0, new double[]{r.route.lat[mid], r.route.lon[mid], 60, 300});
        BRouterEngine.Result c = BRouterEngine.route(segments(), new File(profiles(), "car.brf"), NavRoute.Kind.CAR, 50.002515, 8.720897, 49.997510, 8.723658, Double.NaN, "Test", 60000, 64, null, avoid);
        check(c.route != null, "a cost-only spot never blocks the route: " + c.error);
    }

    public static void main(String[] args) {
        int passed = 0, failed = 0;
        for (Method m : RoutingTestMain.class.getDeclaredMethods()) {
            int mod = m.getModifiers();
            if (!Modifier.isStatic(mod) || !Modifier.isPublic(mod) || m.getParameterCount() != 0 || m.getReturnType() != void.class) continue;
            try {
                m.invoke(null);
                passed++;
            } catch (InvocationTargetException e) {
                failed++;
                System.out.println("FAIL " + m.getName() + ": " + e.getCause());
            } catch (IllegalAccessException e) {
                failed++;
                System.out.println("FAIL " + m.getName() + ": " + e);
            }
        }
        System.out.println("routing: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
