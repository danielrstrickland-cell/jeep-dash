package com.strickland.jeepdash;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapSearch;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.NavTracker;
import com.strickland.jeepdash.core.ButlerPhrases;
import com.strickland.jeepdash.core.ButlerVoice;
import com.strickland.jeepdash.core.NavVoice;
import com.strickland.jeepdash.core.AlertPins;
import com.strickland.jeepdash.core.SpeedLimit;
import com.strickland.jeepdash.core.RouteSegments;
import com.strickland.jeepdash.core.ScenicScore;
import com.strickland.jeepdash.core.TrailLog;
import com.strickland.jeepdash.routing.BRouterEngine;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The navigation in progress, one for the whole app so the Map tab and the dash's map gauge show the same route and the voice
 * keeps talking when the screen changes. A destination is routed offline by BRouter on a background thread (Car or Jeep 4WD
 * profile) or, for "Route back the way I came", read straight from this drive's recorded path with no routing engine. Twice a
 * second while a route is active it matches the GPS position to the route (core NavTracker), speaks what is due (core NavVoice),
 * and when the Jeep has been more than 40 m off the route for 5 s it routes again from where the Jeep is. Main thread, except the
 * routing itself.
 */
final class Nav {
    private static final String P_MUTE = "nav_mute", P_AVOID = "nav_avoid_alerts";
    private static final long TICK_MS = 500, REROUTE_MIN_GAP_MS = 8000, ROUTE_MAX_MS = 60000;
    /** BRouter's memory class (MB for its road tables): half of what Android allows this app's heap, between 32 and 128. */
    private final int memoryMb;

    private static Nav instance;

    static synchronized Nav get(Context c) {
        if (instance == null) instance = new Nav(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final NavSpeaker speaker;
    private final NavVoice voice = new NavVoice();
    private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nav-route");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private NavRoute route;
    private NavTracker tracker;
    private NavRoute.Kind kind;
    private double destLat, destLon;
    private String destName = "";
    private double[][] vias = new double[0][];        // waypoints of the way picked in the Commute panel (first route only)
    private boolean busy, ticking, positionOn, arrivedSaid, offTrailSaid, muted;
    private String status = "", routeInfo = "";
    private ScenicRun scenic;                          // set while a scenic drive (Drives panel) is the route: its profile switches and what to ask afterwards
    private ScenicRun feedbackDue;
    private boolean feedbackAsked;
    private SpeedLimit.Track limits;                 // posted limits along the active route (null: none known)
    private boolean avoidAlerts;
    private int version, job;
    private long lastRerouteMs, arrivedAtMs;

    private Nav(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        muted = prefs.getBoolean(P_MUTE, false);
        avoidAlerts = prefs.getBoolean(P_AVOID, false);
        speaker = new NavSpeaker(c);
        int cls = 64;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) cls = am.getMemoryClass();
        } catch (RuntimeException ignored) {
            // keep the default
        }
        memoryMb = Math.max(32, Math.min(128, cls / 2));
    }

    /** A scenic drive in progress: its name, the saved drives it uses, the roads it follows (for the thumbs), and the profile switches a re-route keeps. */
    static final class ScenicRun {
        final String name;
        final List<String> driveIds;
        final Map<String, String> switches;
        List<String> roads = new ArrayList<>();
        ScenicRun(String name, List<String> driveIds, Map<String, String> switches) {
            this.name = name;
            this.driveIds = driveIds == null ? new ArrayList<>() : new ArrayList<>(driveIds);
            this.switches = switches;
        }
    }

    // ---------------- what the screens read ----------------

    /** Goes up whenever the route (or its absence) changes: the screens redraw the line when it differs from what they drew. */
    int version() { return version; }
    boolean active() { return route != null; }
    boolean busy() { return busy; }
    NavRoute route() { return route; }
    NavTracker tracker() { return tracker; }
    /** What is going on, in words: "Finding a route...", why none was found, "Off route: finding a new way". "" when there is nothing to say. */
    String status() { return status; }
    /** "Car · 4.2 mi · 11 min · 0.6 mi unpaved": said about the route when it was found. */
    String routeInfo() { return routeInfo; }
    boolean muted() { return muted; }
    boolean avoidAlerts() { return avoidAlerts; }
    void setAvoidAlerts(boolean on) { avoidAlerts = on; prefs.edit().putBoolean(P_AVOID, on).apply(); }

    /** The posted limit {lowMph, highMph} on the road the Jeep is on, from the route's way tags; null with no route, no match or no tagged limit. */
    double[] limitNow() {
        SpeedLimit.Track l = limits;
        NavTracker t = tracker;
        if (l == null || t == null || !t.matched() || t.offRoute()) return null;
        return l.at(t.segment());
    }

    /** Says a sentence aloud in whichever voice is picked (unless muted): the alert pins and the over-limit warning. */
    void speak(String text) { if (!muted) speaker.say(text); }
    /** BRouter's memory class, for the Commute panel's own router calls. */
    int memoryMb() { return memoryMb; }
    String voiceNote() { return speaker.note(); }

    /** The sentence for a stage, in the Butler's words when that voice is on and ready, else the standard ones. */
    private String phrase(int stage, NavRoute.Step s, double toNextM, NavRoute.Step after, double gapM) {
        return speaker.butler() ? ButlerPhrases.phrase(stage, s, toNextM, after, gapM) : NavVoice.phrase(stage, s, toNextM, after, gapM);
    }

    /** A warning said aloud, only in Butler mode (Standard mode keeps its warnings silent, as before). */
    void alert(String butlerText) {
        if (!muted && speaker.butler()) speaker.say(butlerText);
    }

    /** The voice settings' Test button: a sample direction in the voice now picked (ignores the mute switch). */
    void testVoice() {
        boolean b = speaker.butler();
        speaker.say(b ? ButlerVoice.SAMPLE_TEXT : "In five hundred feet, turn right onto Okeechobee Boulevard.");
    }

    void setMuted(boolean on) {
        muted = on;
        prefs.edit().putBoolean(P_MUTE, on).apply();
        if (on) speaker.hush();
    }

    /** The banner's first line: "↰ 500 ft" (arrow and distance to the next step); "" with no route or before the first fix. */
    String bannerHead() {
        if (route == null || tracker == null) return "";
        if (tracker.arrived()) return NavRoute.Turn.ARRIVE.arrow + "  Arrived";
        NavRoute.Step s = tracker.next();
        if (!tracker.matched()) return s.turn.arrow;
        return s.turn.arrow + "  " + MapSearch.distanceText(tracker.toNextM());
    }

    /** The banner's second line: "Turn left onto Okeechobee Boulevard". */
    String bannerText() {
        if (route == null || tracker == null) return "";
        if (tracker.arrived()) return route.destName.isEmpty() ? "You have arrived" : route.destName;
        if (tracker.offRoute() || tracker.matched() && tracker.offM() > NavTracker.OFF_ROUTE_M)
            return route.kind == NavRoute.Kind.BACK ? "Off the way back: " + MapSearch.distanceText(tracker.offM()) + " from it" : "Off route: " + (busy ? "finding a new way" : MapSearch.distanceText(tracker.offM()) + " from it");
        return tracker.next().text();
    }

    /** "3.1 mi · 9 min · arrive 3:42 PM" for what is left ("" with no route). */
    String remainingText() {
        if (route == null || tracker == null) return "";
        double left = tracker.matched() ? tracker.remainingM() : route.totalM();
        double secs = tracker.matched() ? tracker.remainingS() : route.totalS();
        String t = MapSearch.distanceText(left);
        if (!Double.isNaN(secs)) t += " · " + NavTracker.durationText(secs) + " · arrive " + NavTracker.arrivalText(System.currentTimeMillis(), secs, java.util.TimeZone.getDefault());
        return t;
    }

    // ---------------- starting and stopping ----------------

    /** Routes from where the Jeep is to a place with the Car or Jeep 4WD profile. fromLat/fromLon is the last GPS fix. */
    void routeTo(double fromLat, double fromLon, double bearing, double toLat, double toLon, String name, NavRoute.Kind k) {
        routeThrough(fromLat, fromLon, bearing, new double[0][], toLat, toLon, name, k);
    }

    /** The same, passing through waypoints ({lat, lon} each) in order: a way picked in the Commute panel. A re-route afterwards goes straight to the destination. */
    void routeThrough(double fromLat, double fromLon, double bearing, double[][] via, double toLat, double toLon, String name, NavRoute.Kind k) {
        scenic = null;
        routeThrough0(fromLat, fromLon, bearing, via, toLat, toLon, name, k);
    }

    /** A saved scenic drive: from where the Jeep is through its waypoints, routed with the Scenic profile (switches: allow_dirt, avoid_toll, avoid_drawbridges as 1 or 0). */
    void routeScenic(double fromLat, double fromLon, double bearing, double[][] via, double toLat, double toLon, String name, List<String> driveIds, Map<String, String> switches) {
        scenic = new ScenicRun(name, driveIds, switches);
        feedbackAsked = false;
        feedbackDue = null;
        routeThrough0(fromLat, fromLon, bearing, via, toLat, toLon, name, NavRoute.Kind.CAR);
    }

    /** A drive the Drives panel already routed and picked: turn-by-turn starts on it at once (a re-route afterwards uses the Scenic profile with the same switches). */
    void startScenic(NavRoute r, String name, List<String> driveIds, Map<String, String> switches) {
        job++;
        busy = false;
        kind = NavRoute.Kind.CAR;
        vias = new double[0][];
        destLat = r.destLat;
        destLon = r.destLon;
        destName = r.destName == null ? "" : r.destName;
        arrivedSaid = false;
        offTrailSaid = false;
        scenic = new ScenicRun(name, driveIds, switches);
        feedbackAsked = false;
        feedbackDue = null;
        routeInfo = "Scenic · " + MapSearch.distanceText(r.totalM()) + (Double.isNaN(r.totalS()) ? "" : " · " + NavTracker.durationText(r.totalS()));
        notedRoads(r);
        Diag.info("MAP", String.format(java.util.Locale.US, "scenic drive started: \"%s\", %.1f mi, %d steps, roads %s", name, r.totalM() / 1609.344, r.steps.size(), scenic.roads));
        adopt(r, true);
        status = "";
        version++;
        ensureTicking();
    }

    /** The scenic drive that just ended and has not been asked about yet (arrived, or ended by the driver); null otherwise. Once only. */
    ScenicRun takeFeedbackRun() {
        ScenicRun r = feedbackDue;
        feedbackDue = null;
        return r;
    }

    private void notedRoads(NavRoute r) {
        if (scenic == null) return;
        List<Map.Entry<String, Double>> es = new ArrayList<>(ScenicScore.roadMetres(r).entrySet());
        es.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        scenic.roads = new ArrayList<>();
        for (int i = 0; i < es.size() && i < 6; i++) if (es.get(i).getValue() >= 400) scenic.roads.add(es.get(i).getKey());
    }

    private void askAboutScenic() {
        if (scenic != null && !feedbackAsked) {
            feedbackAsked = true;
            feedbackDue = scenic;
        }
    }

    private void routeThrough0(double fromLat, double fromLon, double bearing, double[][] via, double toLat, double toLon, String name, NavRoute.Kind k) {
        kind = k;
        vias = via == null ? new double[0][] : via;
        destLat = toLat;
        destLon = toLon;
        destName = name == null ? "" : name;
        arrivedSaid = false;
        route = null;                       // a new destination: the old route is over
        tracker = null;
        routeInfo = "";
        speaker.hush();
        find(fromLat, fromLon, bearing, false);
    }

    private void find(final double fromLat, final double fromLon, final double bearing, final boolean again) {
        final int mine = ++job;
        final NavRoute.Kind k = kind;
        final double tLat = destLat, tLon = destLon;
        final String name = destName;
        final double[][] via = again ? new double[0][] : vias;
        final ScenicRun sc = scenic;
        if (again) vias = new double[0][];
        busy = true;
        status = again ? "Off route: finding a new way..." : "Finding a route (" + k.label + ")...";
        version++;
        worker.execute(() -> {
            BRouterEngine.Result res;
            int named = 0;
            try {
                // no routing file at all, or none for the square the Jeep is in: say so plainly instead of asking the router
                if (RouteData.files(ctx).isEmpty() || !RouteData.has(ctx, RouteSegments.name(fromLat, fromLon))) {
                    res = null;
                } else {
                    File profile = RouteData.prepare(ctx, sc != null ? RouteData.SCENIC : k == NavRoute.Kind.JEEP ? RouteData.JEEP : RouteData.CAR);
                    java.util.List<double[]> avoid = avoidAlerts ? AlertPins.nogos(new OffRoadStore(ctx).alerts(), System.currentTimeMillis(), java.util.TimeZone.getDefault()) : null;
                    res = BRouterEngine.routeVia(RouteData.segmentDir(ctx), profile, k, fromLat, fromLon, via, tLat, tLon, bearing, name, ROUTE_MAX_MS, memoryMb,
                            sc == null ? null : sc.switches, avoid);
                    if (res.route != null) named = TileNames.fill(ctx, res.route);
                }
            } catch (java.io.IOException | RuntimeException e) {
                Diag.warn("MAP", "routing failed: " + e);
                final String msg = "Routing could not start: " + e.getMessage();
                main.post(() -> { if (mine == job) { busy = false; status = msg; version++; } });
                return;
            }
            final BRouterEngine.Result r = res;
            final int streets = named;
            main.post(() -> {
                if (mine != job) return;
                busy = false;
                if (r == null) {
                    status = "Routing data for this area is not on the tablet yet. In Download area, tap Routing data (needs a connection once).";
                } else if (r.route == null) {
                    status = r.error;
                    Diag.warn("MAP", "no route (" + k.label + "): " + r.raw + " in " + r.tookMs + " ms");
                } else {
                    Diag.info("MAP", String.format(java.util.Locale.US, "route (%s): %.1f mi, %d steps, %d street names, %d points, %.1f mi unpaved, found in %d ms%s",
                            k.label, r.route.totalM() / 1609.344, r.route.steps.size(), streets, r.route.size(), r.unpavedM / 1609.344, r.tookMs, again ? " (re-route)" : ""));
                    String info = k.label + " · " + MapSearch.distanceText(r.route.totalM());
                    if (!Double.isNaN(r.route.totalS())) info += " · " + NavTracker.durationText(r.route.totalS());
                    if (r.unpavedM >= 100) info += " · " + MapSearch.distanceText(r.unpavedM) + " unpaved";
                    if (sc != null) info = "Scenic · " + info.substring(k.label.length() + 3);
                    routeInfo = info;
                    if (sc != null && !again) notedRoads(r.route);
                    limits = r.limits;
                    adopt(r.route, !again);
                    status = "";
                }
                version++;
            });
        });
        ensureTicking();
    }

    /** "Route back the way I came": this drive's recorded path, turned around. False (with status set) when there is no path yet. */
    boolean routeBack() {
        LinkService s = LinkService.running();
        TrailLog wb = s == null ? null : s.wayBack();
        List<TrailLog.Point> pts = wb == null ? null : wb.points();
        NavRoute r = null;
        if (pts != null && pts.size() >= 2) {
            double[] la = new double[pts.size()], lo = new double[pts.size()];
            long[] t = new long[pts.size()];
            for (int i = 0; i < la.length; i++) { la[i] = pts.get(i).lat; lo[i] = pts.get(i).lon; t[i] = pts.get(i).wallMs; }
            r = NavRoute.fromBreadcrumb(la, lo, t, "where this drive began");
        }
        if (r == null) {
            status = "There is no recorded path to follow back yet: the way back starts with this drive's first GPS fixes.";
            version++;
            return false;
        }
        scenic = null;
        job++;
        busy = false;
        limits = null;
        kind = NavRoute.Kind.BACK;
        destLat = r.destLat;
        destLon = r.destLon;
        destName = r.destName;
        arrivedSaid = false;
        offTrailSaid = false;
        routeInfo = "Way back · " + MapSearch.distanceText(r.totalM()) + (Double.isNaN(r.totalS()) ? "" : " · " + NavTracker.durationText(r.totalS()));
        Diag.info("MAP", String.format(java.util.Locale.US, "way back: %.1f mi from %d recorded points, %d steps", r.totalM() / 1609.344, pts.size(), r.steps.size()));
        adopt(r, true);
        status = "";
        version++;
        ensureTicking();
        return true;
    }

    private void adopt(NavRoute r, boolean announce) {
        route = r;
        tracker = new NavTracker(r);
        voice.reset();
        arrivedAtMs = 0;
        speaker.start();
        if (announce && !muted) speaker.say(speaker.butler() ? ButlerPhrases.start(r) : NavVoice.startPhrase(r));
    }

    /** Ends the navigation (the End route button, or a while after arriving). */
    void stop() {
        if (route != null && tracker != null && tracker.matched() && tracker.remainingM() < route.totalM() * 0.7) askAboutScenic();
        scenic = null;
        job++;
        busy = false;
        route = null;
        tracker = null;
        limits = null;
        status = "";
        routeInfo = "";
        speaker.hush();
        version++;
    }

    /** Clears a "no route" message once it has been read. */
    void clearStatus() { if (!busy && route == null) { status = ""; version++; } }

    // ---------------- the tick ----------------

    private void ensureTicking() {
        if (ticking) return;
        ticking = true;
        main.post(this::tick);
    }

    private void tick() {
        if (route == null && !busy) {            // nothing to follow: let go of the GPS and stop
            ticking = false;
            LinkService s = LinkService.running();
            if (s != null && positionOn) s.wantPosition("nav", false);
            positionOn = false;
            return;
        }
        long t0 = PerfWatch.begin();
        try {
            step();
        } catch (RuntimeException e) {
            Diag.warn("MAP", "navigation step failed: " + e);
        }
        PerfWatch.end("Navigation step", t0);
        main.postDelayed(this::tick, TICK_MS);
    }

    private void step() {
        LinkService s = LinkService.running();
        if (s == null) return;
        if (!positionOn && GpsFeed.usable(ctx)) positionOn = s.wantPosition("nav", true);
        if (route == null || tracker == null) return;
        LiveValues v = s.values();
        long now = LinkService.now();
        Double lat = v.get(DrivePositions.LAT, now), lon = v.get(DrivePositions.LON, now), brg = v.get(DrivePositions.BEARING, now);
        Double mph = v.get("gps_mph", now), acc = v.get("gps_accuracy_m", now);
        if (lat == null || lon == null) return;
        double mps = mph == null ? Double.NaN : mph / 2.23694;
        boolean left = tracker.update(now, lat, lon, mps, acc == null ? Double.NaN : acc);

        if (tracker.arrived()) {
            if (!arrivedSaid) {
                arrivedSaid = true;
                arrivedAtMs = now;
                askAboutScenic();
                if (!muted) speaker.say(phrase(NavVoice.NOW, route.steps.get(route.steps.size() - 1), 0, null, 0));
                Diag.info("MAP", "navigation: arrived");
                version++;
            } else if (now - arrivedAtMs > 60000) {
                stop();                             // a minute after arriving the banner goes away by itself
            }
            return;
        }
        if (left) {
            Diag.info("MAP", String.format(java.util.Locale.US, "navigation: off route by %.0f m", tracker.offM()));
            if (route.kind == NavRoute.Kind.BACK) {
                if (!offTrailSaid && !muted) speaker.say(speaker.butler() ? ButlerPhrases.OFF_TRAIL : NavVoice.OFF_TRAIL);
                offTrailSaid = true;
            } else if (!busy && now - lastRerouteMs > REROUTE_MIN_GAP_MS) {
                lastRerouteMs = now;
                if (!muted) speaker.say(speaker.butler() ? ButlerPhrases.OFF_ROUTE : NavVoice.OFF_ROUTE);
                find(lat, lon, brg == null ? Double.NaN : brg, true);
            }
            version++;
            return;
        }
        if (tracker.offRoute()) {
            // still off: a route that failed or came out wrong is tried again, not more often than every REROUTE_MIN_GAP_MS
            if (route.kind != NavRoute.Kind.BACK && !busy && now - lastRerouteMs > REROUTE_MIN_GAP_MS * 2) {
                lastRerouteMs = now;
                find(lat, lon, brg == null ? Double.NaN : brg, true);
            }
            return;
        }
        offTrailSaid = false;
        int stage = voice.due(tracker.nextIndex(), tracker.toNextM(), mps);
        if (stage != NavVoice.NONE && !muted) {
            NavRoute.Step next = tracker.next(), after = tracker.after();
            speaker.say(phrase(stage, next, tracker.toNextM(), after, after == null ? 0 : after.atM - next.atM));
        }
    }
}
