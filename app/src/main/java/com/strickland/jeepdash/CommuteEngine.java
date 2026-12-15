package com.strickland.jeepdash;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.Commute;
import com.strickland.jeepdash.core.CommuteAlt;
import com.strickland.jeepdash.core.CommutePlaces;
import com.strickland.jeepdash.core.CommuteStats;
import com.strickland.jeepdash.core.CommuteStretches;
import com.strickland.jeepdash.core.CommuteTips;
import com.strickland.jeepdash.core.CommuteTrips;
import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.RoadMap;
import com.strickland.jeepdash.core.RouteSegments;
import com.strickland.jeepdash.core.StreetName;
import com.strickland.jeepdash.routing.BRouterEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Commute learning's work, all on one background thread at low priority (the tablet's graphics chip is weak and the CPU is shared
 * with the link): reads the drive logs that have GPS (each log once, the trips kept in files/map/commute), finds Home and Work,
 * cuts the trips into named stretches with the stored map tiles, works out the numbers, and afterwards asks BRouter (Car, offline)
 * for a few other ways. The answer comes in two steps on the main thread: the numbers first, then the same with the router's ways.
 * Cached: trips per log on disk; the cut trips and the router's ways in memory until the logs, the places or the direction change.
 */
final class CommuteEngine {
    private CommuteEngine() { }

    static final String P_SETUP = "commute_setup";

    /** What the panel shows. */
    static final class Result {
        String status = "";                          // why there is nothing to show, or ""
        String altNote = "";                         // about the router's ways ("Looking for other ways...", why none)
        boolean working;                             // the router's ways are still being looked for
        CommutePlaces.Resolved places;
        boolean forward = true;                      // Home to Work
        boolean weekday = true;
        int logs, logsWithGps, trips;
        Commute.Cut cut;
        CommuteStats.Analysis analysis;
        List<CommuteAlt.Way> ways = new ArrayList<>();
        List<CommuteTips.Tip> tips = new ArrayList<>();
        RoadMap map;
        int weekdayTrips, weekendTrips;
    }

    interface Done { void onResult(Result r); }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "commute");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile int seq;

    // memory caches (cleared when the inputs change)
    private static String cutSig = "";
    private static Commute.Cut cutCache;
    private static RoadMap mapCache;
    private static String altSig = "";
    private static List<CommuteAlt.Alt> altCache;
    private static String altNoteCache = "";

    /** Asks for an analysis; a newer ask makes the older one stop at its next step. Weekday null = the panel's default. */
    static void run(Context c, CommutePlaces.Setup setup, boolean forward, Boolean weekday, Done done) {
        final Context app = c.getApplicationContext();
        final int mine = ++seq;
        final CommutePlaces.Setup su = CommutePlaces.Setup.decode(setup.encode());
        WORKER.execute(() -> {
            try {
                work(app, su, forward, weekday, mine, done);
            } catch (RuntimeException | OutOfMemoryError e) {
                Diag.warn("MAP", "commute failed: " + e);
                Result r = new Result();
                r.status = "Commute learning could not finish: " + e;
                post(mine, r, done);
            }
        });
    }

    private static void post(int mine, Result r, Done done) {
        MAIN.post(() -> { if (mine == seq) done.onResult(r); });
    }

    private static void work(Context c, CommutePlaces.Setup setup, boolean forward, Boolean weekdayAsked, int mine, Done done) {
        TimeZone tz = TimeZone.getDefault();
        long t0 = System.currentTimeMillis();
        Result r = new Result();
        r.forward = forward;
        // 1. the trips, a log at a time
        List<CommuteTrips.Trip> all = new ArrayList<>();
        String open = DriveLogStore.openName();
        File dir = MapKit.dir(c, "commute");
        for (CenterLogs.Entry e : DriveLogStore.listAll(c)) {
            if (mine != seq) return;
            if (e.kind != CenterLogs.Kind.DRIVE || e.name.equals(open)) continue;
            r.logs++;
            List<CommuteTrips.Trip> t = tripsOf(c, dir, e, tz);
            if (t == null) continue;
            if (!t.isEmpty()) r.logsWithGps++;
            all.addAll(t);
        }
        r.trips = all.size();
        // 2. Home and Work
        CommutePlaces.Resolved pl = CommutePlaces.resolve(setup, all, tz);
        r.places = pl;
        if (!pl.ready()) {
            r.status = r.logs == 0 ? "No drive logs yet. A drive log is made each time the Jeep runs with the link on; this learns from the ones with GPS positions."
                    : r.logsWithGps == 0 ? "None of the " + r.logs + " drive logs has GPS positions (older logs have none), so there is nothing to learn from yet."
                    : "Not enough weekday drives between two places yet to tell Home and Work (" + r.trips + " trips in " + r.logsWithGps + " logs). Set them by hand with Places.";
            post(mine, r, done);
            return;
        }
        CommutePlaces.Place from = forward ? pl.home : pl.work, to = forward ? pl.work : pl.home;
        List<CommuteTrips.Trip> fwd = CommutePlaces.between(all, from, to);
        if (fwd.isEmpty()) {
            r.status = "No logged trips from " + from.name + " to " + to.name + " yet.";
            post(mine, r, done);
            return;
        }
        // 3. map matching (cached)
        String sig = setup.encode() + "|" + forward + "|" + fwd.size() + "|" + fwd.get(0).id + "|" + fwd.get(fwd.size() - 1).id + "|" + (long) (pl.home.lat * 1e5) + "," + (long) (pl.work.lat * 1e5);
        if (!sig.equals(cutSig) || cutCache == null) {
            Set<Long> keys = new HashSet<>();
            for (CommuteTrips.Trip t : fwd)
                for (int i = 0; i < t.size(); i += 4)
                    keys.add(((long) StreetName.tileX(t.lon[i], StreetName.ZOOM) << 24) | StreetName.tileY(t.lat[i], StreetName.ZOOM));
            RoadMap map = TileNames.roads(c, keys);
            if (map == null || map.size() == 0) {
                r.status = "The map tiles on this tablet have no named roads for these trips. Download the area in Download area first, so the roads can be named.";
                post(mine, r, done);
                return;
            }
            if (mine != seq) return;
            cutCache = Commute.cut(fwd, map);
            mapCache = map;
            cutSig = sig;
            altSig = "";
            Diag.info("MAP", "commute: " + fwd.size() + " trips cut into stretches in " + (System.currentTimeMillis() - t0) + " ms, " + map.size() + " road lines");
        }
        r.cut = cutCache;
        r.map = mapCache;
        for (CommuteStats.TripRun tr : r.cut.runs) if (tr.trip.weekday(tz)) r.weekdayTrips++; else r.weekendTrips++;
        r.weekday = weekdayAsked != null ? weekdayAsked : Commute.defaultWeekday(r.cut, tz);
        r.analysis = Commute.analyze(r.cut, r.weekday, tz);
        if (r.analysis.tripCount() == 0) {
            r.status = "No " + (r.weekday ? "weekday" : "weekend") + " trips from " + from.name + " to " + to.name + " yet.";
            post(mine, r, done);
            return;
        }
        String asig = sig + "|" + r.weekday;
        boolean enough = r.analysis.tripCount() >= CommuteTips.MIN_TRIPS;
        List<CommuteAlt.Alt> alts = asig.equals(altSig) ? altCache : null;
        r.ways = Commute.ways(r.analysis, alts);
        r.tips = CommuteTips.tips(r.analysis, r.ways);
        r.altNote = alts != null ? altNoteCache : "";
        r.working = alts == null && enough;
        if (r.working) r.altNote = "Looking for other ways...";
        post(mine, r, done);
        if (!r.working) return;
        // 4. the router's ways
        if (mine != seq) return;
        Result r2 = new Result();
        r2.forward = forward; r2.places = pl; r2.logs = r.logs; r2.logsWithGps = r.logsWithGps; r2.trips = r.trips; r2.cut = r.cut; r2.map = r.map;
        r2.weekday = r.weekday; r2.analysis = r.analysis; r2.weekdayTrips = r.weekdayTrips; r2.weekendTrips = r.weekendTrips;
        List<CommuteAlt.Alt> found = new ArrayList<>();
        String note = alternatives(c, r.analysis, r.map, from, to, found, mine);
        if (mine != seq) return;
        altSig = asig;
        altCache = found;
        altNoteCache = note;
        r2.ways = Commute.ways(r.analysis, found);
        r2.tips = CommuteTips.tips(r.analysis, r2.ways);
        r2.altNote = note;
        Diag.info("MAP", "commute: " + found.size() + " router ways, " + r2.ways.size() + " listed, done in " + (System.currentTimeMillis() - t0) + " ms");
        post(mine, r2, done);
    }

    // ---------------- reading the logs ----------------

    /** The trips of one log, from the saved copy when there is one. Null when the log could not be read. */
    private static List<CommuteTrips.Trip> tripsOf(Context c, File dir, CenterLogs.Entry e, TimeZone tz) {
        File f = new File(dir, Integer.toHexString((e.name + "|" + e.size).hashCode()) + ".trips");
        try {
            if (f.isFile()) {
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                String s = new String(b, StandardCharsets.UTF_8);
                if (s.startsWith("#ok\n")) return CommuteTrips.decode(s.substring(4));
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            // read it again below
        }
        DrivePositions.Parser p = new DrivePositions.Parser(Arrays.asList("rpm"));
        try (InputStream in = c.getContentResolver().openInputStream(Uri.parse(e.where))) {
            if (in == null) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) p.line(line);
        } catch (java.io.IOException | RuntimeException ex) {
            return null;
        }
        DrivePositions.Track t = p.track();
        List<CommuteTrips.Trip> trips = new ArrayList<>();
        if (t.size() >= 2) {
            long start = CommuteTrips.logStart(e.name, e.timeMs, (long) t.timeMs(t.size() - 1), tz);
            trips = CommuteTrips.extract(e.name, start, t, t.column("rpm"));
        }
        try {
            java.nio.file.Files.write(f.toPath(), ("#ok\n" + CommuteTrips.encode(trips)).getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException | RuntimeException ignored) {
            // not cached: read again next time
        }
        return trips;
    }

    // ---------------- the router's ways ----------------

    private static final long ROUTE_MS = 45000;

    /** Up to three other ways with BRouter (Car): its own best, and ways round the slowest stretch through a waypoint on each side. Returns a note for the panel. */
    private static String alternatives(Context c, CommuteStats.Analysis a, RoadMap map, CommutePlaces.Place from, CommutePlaces.Place to,
                                       List<CommuteAlt.Alt> out, int mine) {
        if (RouteData.files(c).isEmpty() || !RouteData.has(c, RouteSegments.name(from.lat, from.lon)) || !RouteData.has(c, RouteSegments.name(to.lat, to.lon)))
            return "Other ways need routing data on the tablet (Download area > Routing data).";
        File profile;
        try {
            profile = RouteData.prepare(c, RouteData.CAR);
        } catch (java.io.IOException | RuntimeException e) {
            return "The routing profile could not be read.";
        }
        int mem = Nav.get(c).memoryMb();
        CommuteStats.TripRun typ = a.usual.typical();
        CommuteStats.StretchStat worst = null;
        for (int id : a.usual.ids) {
            CommuteStats.StretchStat s = a.stat(id);
            if (s != null && s.n() >= CommuteStats.MIN_N && (worst == null || s.delayS() > worst.delayS())) worst = s;
        }
        List<double[][]> plans = new ArrayList<>();             // waypoints for each try; empty = the router's own best
        plans.add(new double[0][]);
        double slowLat = Double.NaN, slowLon = Double.NaN;
        if (worst != null && worst.delayS() >= CommuteTips.MIN_SLOW_DELAY_S) {
            slowLat = (worst.canon.sLat + worst.canon.eLat) / 2;
            slowLon = (worst.canon.sLon + worst.canon.eLon) / 2;
            for (double[] v : CommuteAlt.viaPoints(map, typ.trip.lat, typ.trip.lon, slowLat, slowLon, worst.canon.name)) plans.add(new double[][]{v});
        }
        Set<String> usualNames = new HashSet<>();
        for (CommuteStretches.Stretch s : typ.stretches) usualNames.add(s.name);
        int fails = 0;
        String err = "";
        for (double[][] via : plans) {
            if (mine != seq || out.size() >= 3) break;
            BRouterEngine.Result res = BRouterEngine.routeVia(RouteData.segmentDir(c), profile, NavRoute.Kind.CAR, from.lat, from.lon, via, to.lat, to.lon,
                    Double.NaN, to.name, ROUTE_MS, mem);
            if (res.route == null) { fails++; err = res.error == null ? "" : res.error; continue; }
            CommuteStretches.Path p = CommuteStretches.Path.of(res.route);
            if (p == null) continue;
            if (via.length > 0 && !Double.isNaN(slowLat) && !CommuteAlt.avoids(p, slowLat, slowLon, 150)) continue;     // it came back through the slow stretch
            CommuteAlt.Alt alt = new CommuteAlt.Alt("", p, map);
            String label = label(alt, usualNames);
            boolean dup = false;
            for (CommuteAlt.Alt o : out) if (o.label.equals(label) && Math.abs(o.lengthM() - alt.lengthM()) < 0.05 * alt.lengthM()) dup = true;
            if (dup) continue;
            out.add(new CommuteAlt.Alt(label, p, map));
        }
        if (out.isEmpty()) return fails == plans.size() ? err : "The router found no other way worth showing.";
        return "";
    }

    /** "Via X": the longest road the router's way uses that his usual way does not; "Router's best way" when there is none. */
    private static String label(CommuteAlt.Alt alt, Set<String> usualNames) {
        java.util.Map<String, Double> m = new java.util.LinkedHashMap<>();
        for (CommuteStretches.Stretch s : alt.stretches) if (!usualNames.contains(s.name) && !CommuteStretches.UNMAPPED.equals(s.name)) m.merge(s.name, s.lengthM(), Double::sum);
        String top = null;
        double best = -1;
        for (java.util.Map.Entry<String, Double> e : m.entrySet()) if (e.getValue() > best) { best = e.getValue(); top = e.getKey(); }
        return top == null ? "Via router's best way" : "Via " + top;
    }
}
