package com.strickland.jeepdash.routing;

import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.ScenicStats;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import btools.router.OsmNodeNamed;
import btools.router.OsmPathElement;
import btools.router.OsmTrack;
import btools.router.RoutingContext;
import btools.router.RoutingEngine;
import btools.router.TrackReader;

/**
 * Offline routing: one call into BRouter's routing core (third_party/brouter, MIT) that turns two positions into a
 * {@link NavRoute}. It reads only files on the tablet: the routing segments (*.rd5) in one folder and a profile (*.brf) with
 * the tag table (lookups.dat) beside it. No network. One route at a time (BRouter keeps the parsed profile in a shared cache).
 */
public final class BRouterEngine {
    private BRouterEngine() { }

    public static final class Result {
        /** The route, or null when none was found. */
        public final NavRoute route;
        /** With no route: what went wrong, in plain words. */
        public final String error;
        /** BRouter's own message (for the diagnostics log), or null. */
        public final String raw;
        public final long tookMs;
        /** Share of the route's length on each kind of road ("track", "residential", ...), metres; from the way tags. */
        public final java.util.Map<String, Double> highwayM;
        /** Metres of the route on unpaved ground (a surface tag that is not paved, or a track with no surface tag). */
        public final double unpavedM;
        /** What the route is made of by the way and node tags (water, trees, lights, drawbridges, dead ends...); empty counts when no route. */
        public final ScenicStats stats;
        /** Posted limits per route node from the way tags (maxspeed buckets), or null when none known. */
        public com.strickland.jeepdash.core.SpeedLimit.Track limits;

        Result(NavRoute route, String error, String raw, long tookMs, java.util.Map<String, Double> highwayM, double unpavedM) {
            this(route, error, raw, tookMs, highwayM, unpavedM, new ScenicStats());
        }

        Result(NavRoute route, String error, String raw, long tookMs, java.util.Map<String, Double> highwayM, double unpavedM, ScenicStats stats) {
            this.route = route;
            this.error = error;
            this.raw = raw;
            this.tookMs = tookMs;
            this.highwayM = highwayM;
            this.unpavedM = unpavedM;
            this.stats = stats;
        }
    }

    private static final Object LOCK = new Object();

    /**
     * Finds a route. profile is the .brf file (lookups.dat must be in the same folder); startBearing is the Jeep's heading in
     * degrees or NaN (given while moving so a new route does not start with a U-turn); maxMs is the most time to spend.
     * memoryMb is BRouter's memory class (64 to 256).
     */
    public static Result route(File segmentDir, File profile, NavRoute.Kind kind, double fromLat, double fromLon, double toLat, double toLon,
                               double startBearing, String destName, long maxMs, int memoryMb) {
        return route(segmentDir, profile, kind, fromLat, fromLon, toLat, toLon, startBearing, destName, maxMs, memoryMb, null, null);
    }

    /**
     * The same with profile switches set for this route only (RoutingContext.keyValues: they replace the profile's own "assign" lines of
     * that name, with numbers: allow_dirt=1, avoid_toll=0, avoid_drawbridges=1; null or empty keeps the profile as it is), and places
     * to avoid: each {lat, lon, radiusM, weight}; weight NaN = the route never goes through, else a cost added for going through it.
     */
    public static Result route(File segmentDir, File profile, NavRoute.Kind kind, double fromLat, double fromLon, double toLat, double toLon,
                               double startBearing, String destName, long maxMs, int memoryMb, java.util.Map<String, String> switches, List<double[]> avoid) {
        long t0 = System.nanoTime();
        synchronized (LOCK) {
            try {
                if (!profile.isFile()) return fail("The routing profile is missing from the tablet (" + profile.getName() + ").", null, t0);
                if (!new File(profile.getParentFile(), "lookups.dat").isFile()) return fail("The routing tag table (lookups.dat) is missing from the tablet.", null, t0);
                RoutingContext rc = new RoutingContext();
                rc.localFunction = profile.getAbsolutePath();
                rc.memoryclass = memoryMb;
                rc.turnInstructionMode = 2;
                if (switches != null && !switches.isEmpty()) rc.keyValues = new java.util.HashMap<>(switches);
                if (!Double.isNaN(startBearing)) {
                    rc.startDirection = (int) Math.round(((startBearing % 360) + 360) % 360);
                    rc.forceUseStartDirection = true;
                }
                List<OsmNodeNamed> wp = new ArrayList<>();
                wp.add(node("from", fromLat, fromLon));
                wp.add(node("to", toLat, toLon));
                if (avoid != null && !avoid.isEmpty()) {
                    rc.nogopoints = new ArrayList<>();
                    int k = 0;
                    for (double[] a : avoid) {
                        OsmNodeNamed ng = node("avoid" + (k++), a[0], a[1]);
                        ng.radius = a[2];
                        ng.nogoWeight = a[3];
                        ng.isNogo = true;
                        rc.nogopoints.add(ng);
                    }
                }
                RoutingEngine re = new RoutingEngine(null, null, segmentDir, wp, rc);
                re.quite = true;
                re.doRun(maxMs);
                String err = re.getErrorMessage();
                OsmTrack track = re.getFoundTrack();
                if (err != null || track == null || track.nodes == null || track.nodes.size() < 2)
                    return fail(explain(err == null ? "no track found" : err), err, t0);
                return ok(kind, track, destName, t0);
            } catch (RuntimeException | Error e) {
                if (e instanceof OutOfMemoryError) return fail("The route is too long for the tablet's memory. Pick a nearer place, or route in two legs.", String.valueOf(e), t0);
                if (e instanceof Error && !(e instanceof StackOverflowError)) throw (Error) e;
                return fail(explain(String.valueOf(e.getMessage())), String.valueOf(e), t0);
            }
        }
    }

    /**
     * A route that passes through waypoints (each a {lat, lon}), worked out as one leg after another and joined. The first leg
     * that fails gives the failure. With no waypoints this is {@link #route}.
     */
    public static Result routeVia(File segmentDir, File profile, NavRoute.Kind kind, double fromLat, double fromLon, double[][] via,
                                  double toLat, double toLon, double startBearing, String destName, long maxMs, int memoryMb) {
        return routeVia(segmentDir, profile, kind, fromLat, fromLon, via, toLat, toLon, startBearing, destName, maxMs, memoryMb, null, null);
    }

    /** {@link #routeVia} with profile switches and places to avoid (see the full {@link #route}). */
    public static Result routeVia(File segmentDir, File profile, NavRoute.Kind kind, double fromLat, double fromLon, double[][] via,
                                  double toLat, double toLon, double startBearing, String destName, long maxMs, int memoryMb,
                                  java.util.Map<String, String> switches, List<double[]> avoid) {
        if (via == null || via.length == 0) return route(segmentDir, profile, kind, fromLat, fromLon, toLat, toLon, startBearing, destName, maxMs, memoryMb, switches, avoid);
        long t0 = System.nanoTime();
        NavRoute acc = null;
        java.util.Map<String, Double> hw = new java.util.TreeMap<>();
        double unpaved = 0, curLat = fromLat, curLon = fromLon;
        ScenicStats stats = new ScenicStats();
        com.strickland.jeepdash.core.SpeedLimit.Track lim = null;
        boolean limOk = true;
        for (int i = 0; i <= via.length; i++) {
            double la = i < via.length ? via[i][0] : toLat, lo = i < via.length ? via[i][1] : toLon;
            Result r = route(segmentDir, profile, kind, curLat, curLon, la, lo, i == 0 ? startBearing : Double.NaN, destName, maxMs, memoryMb, switches, avoid);
            if (r.route == null) return r;
            acc = acc == null ? r.route : NavRoute.join(acc, r.route, destName);
            for (java.util.Map.Entry<String, Double> e : r.highwayM.entrySet()) hw.merge(e.getKey(), e.getValue(), Double::sum);
            unpaved += r.unpavedM;
            stats.merge(r.stats);
            limOk &= r.limits != null;
            lim = lim == null ? r.limits : com.strickland.jeepdash.core.SpeedLimit.Track.join(lim, r.limits);
            curLat = la;
            curLon = lo;
        }
        Result res = new Result(acc, null, null, (System.nanoTime() - t0) / 1000000, hw, unpaved, stats);
        res.limits = limOk ? lim : null;
        return res;
    }

    private static OsmNodeNamed node(String name, double lat, double lon) {
        OsmNodeNamed n = new OsmNodeNamed();
        n.name = name;
        n.ilon = 180000000 + (int) Math.round(lon * 1000000);
        n.ilat = 90000000 + (int) Math.round(lat * 1000000);
        return n;
    }

    private static Result fail(String msg, String raw, long t0) {
        return new Result(null, msg, raw, (System.nanoTime() - t0) / 1000000, new java.util.TreeMap<>(), 0);
    }

    private static Result ok(NavRoute.Kind kind, OsmTrack track, String destName, long t0) {
        int n = track.nodes.size();
        double[] lat = new double[n], lon = new double[n], time = new double[n];
        boolean times = true;
        java.util.Map<String, Double> byHighway = new java.util.TreeMap<>();
        double unpaved = 0;
        ScenicStats stats = new ScenicStats();
        double[] limLo = new double[n], limHi = new double[n];
        java.util.Arrays.fill(limLo, Double.NaN);
        java.util.Arrays.fill(limHi, Double.NaN);
        boolean anyLimit = false;
        for (int i = 0; i < n; i++) {
            OsmPathElement e = track.nodes.get(i);
            lat[i] = (e.getILat() - 90000000) / 1e6;
            lon[i] = (e.getILon() - 180000000) / 1e6;
            time[i] = e.getTime();
            if (i > 0 && time[i] < time[i - 1]) times = false;
            if (i > 0) {
                String tags = TrackReader.wayTags(e);
                double d = com.strickland.jeepdash.core.TrailLog.metres(lat[i - 1], lon[i - 1], lat[i], lon[i]);
                String hw = tag(tags, "highway");
                if (hw != null) byHighway.merge(hw, d, Double::sum);
                boolean dirt = isUnpaved(tags);
                if (dirt) unpaved += d;
                stats.addSegment(tags, d, dirt);
                stats.addNode(TrackReader.nodeTags(e));       // the first point's node belongs to the leg before it, so it is not counted twice
                double[] lim = com.strickland.jeepdash.core.SpeedLimit.parse(tag(tags, "maxspeed"));
                if (lim != null) { limLo[i] = lim[0]; limHi[i] = lim[1]; anyLimit = true; }
            }
        }
        if (time[n - 1] <= 0) times = false;
        if (times) { double z = time[0]; for (int i = 0; i < n; i++) time[i] -= z; }
        int[][] h = TrackReader.hints(track);
        int[] idx = new int[h.length], cmd = new int[h.length], exit = new int[h.length];
        for (int i = 0; i < h.length; i++) { idx[i] = h[i][0]; cmd[i] = h[i][1]; exit[i] = h[i][2]; }
        NavRoute r = NavRoute.fromHints(kind, lat, lon, times ? time : null, idx, cmd, exit, destName);
        if (r == null) return fail("The router gave no usable route.", null, t0);
        Result res = new Result(r, null, track.message, (System.nanoTime() - t0) / 1000000, byHighway, unpaved, stats);
        res.limits = new com.strickland.jeepdash.core.SpeedLimit.Track(limLo, limHi);
        return res;
    }

    /** One tag's value out of BRouter's "key=value key=value" text, or null. */
    public static String tag(String tags, String key) {
        if (tags == null) return null;
        for (String kv : tags.split(" ")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && kv.substring(0, eq).equals(key)) return kv.substring(eq + 1);
        }
        return null;
    }

    /** True for a way the tags call unpaved: an unpaved surface, or a track or path with no surface given that is not grade1. */
    public static boolean isUnpaved(String tags) {
        String s = tag(tags, "surface"), hw = tag(tags, "highway"), tt = tag(tags, "tracktype");
        if (s != null) return !(s.equals("paved") || s.equals("asphalt") || s.equals("concrete") || s.equals("paving_stones") || s.equals("sett") || s.equals("cobblestone"));
        return ("track".equals(hw) || "path".equals(hw)) && !"grade1".equals(tt);
    }

    /** BRouter's message in plain words. */
    public static String explain(String raw) {
        String r = raw == null ? "" : raw;
        String l = r.toLowerCase(java.util.Locale.US);
        if (l.contains("lookup version mismatch"))
            return "The routing data on the tablet and its tag table do not match. In Download area, tap Routing data to fetch both again.";
        if (l.contains("datafile") && l.contains("not found") || l.contains("rd5") && l.contains("not found"))
            return "Routing data for this area is not on the tablet. In Download area, tap Routing data.";
        if (l.contains("from-position not mapped")) return "There is no road the router can use near where the Jeep is (within about 250 m), or the routing data for here is not on the tablet.";
        if (l.contains("to-position not mapped")) return "There is no road the router can use near that place (within about 250 m), or the routing data for there is not on the tablet.";
        if (l.contains("island")) return "That place cannot be reached by road from here with this profile (it is cut off: a private or gated road, or water).";
        if (l.contains("timeout")) return "The router ran out of time on this route. Try a nearer place.";
        if (l.contains("no track found")) return "No route was found with this profile.";
        if (l.contains("profile") || l.contains("parse") || l.contains("lookup")) return "The routing profile could not be read: " + r;
        return "Routing failed: " + (r.isEmpty() ? "no reason given" : r);
    }
}
