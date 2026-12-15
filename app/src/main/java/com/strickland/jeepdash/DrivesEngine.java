package com.strickland.jeepdash;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.NavTracker;
import com.strickland.jeepdash.core.RouteSegments;
import com.strickland.jeepdash.core.ScenicDrives;
import com.strickland.jeepdash.core.ScenicFeedback;
import com.strickland.jeepdash.core.ScenicLoop;
import com.strickland.jeepdash.core.ScenicScore;
import com.strickland.jeepdash.core.ScenicStats;
import com.strickland.jeepdash.routing.BRouterEngine;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Drives panel's work on one low-priority background thread: asks core {@link ScenicLoop} for candidate loops, routes each one with the
 * Scenic profile (BRouter, offline), scores it from the real route tags ({@link ScenicScore}), and hands back the best three. One search at a time;
 * a new one cancels the old. A total time budget (about a minute) stops the search; whatever was routed by then is ranked.
 */
final class DrivesEngine {
    private DrivesEngine() { }

    static final long BUDGET_MS = 60000, LEG_MAX_MS = 15000;
    static final int[] MINUTES = {30, 60, 120, 240};
    static final String[] LENGTHS = {"30 min", "1 hour", "2 hours", "Half day"};

    /** One drive offered to Dan. */
    static final class Card {
        String title, reason;
        NavRoute route;
        ScenicScore.Result score;
        ScenicStats stats;
        ScenicLoop.Candidate cand;
        Map<String, String> switches;
        List<String> driveIds = new ArrayList<>();

        /** "58 min · 27 mi". */
        String numbers() { return NavTracker.durationText(score.minutes * 60) + " · " + String.format(Locale.US, "%.0f mi", score.miles); }
    }

    static final class Request {
        double lat, lon;
        int minutes = 60;
        ScenicLoop.Dir dir = ScenicLoop.Dir.ANY;
        boolean dirtOk, noTolls = true, fewerBridges;
    }

    interface Progress { void on(String text); }
    interface Done { void onDone(List<Card> best, String message); }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "scenic-drives");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile int seq;

    /** The profile switches for a request, as numbers (BRouter reads them as numbers). */
    static Map<String, String> switches(boolean dirtOk, boolean noTolls, boolean fewerBridges) {
        Map<String, String> m = new HashMap<>();
        m.put("allow_dirt", dirtOk ? "1" : "0");
        m.put("avoid_toll", noTolls ? "1" : "0");
        m.put("avoid_drawbridges", fewerBridges ? "1" : "0");
        return m;
    }

    static void cancel() { seq++; }

    static void find(Context c, Request rq, Progress progress, Done done) {
        final Context app = c.getApplicationContext();
        final int mine = ++seq;
        WORKER.execute(() -> {
            String msg = "";
            List<Card> best = new ArrayList<>();
            try {
                msg = work(app, rq, mine, progress, best);
            } catch (RuntimeException | OutOfMemoryError e) {
                Diag.warn("MAP", "scenic search failed: " + e);
                msg = "The search could not finish: " + e;
            }
            final String m = msg;
            MAIN.post(() -> { if (mine == seq) done.onDone(best, m); });
        });
    }

    private static void say(int mine, Progress p, String t) { MAIN.post(() -> { if (mine == seq) p.on(t); }); }

    private static String work(Context c, Request rq, int mine, Progress progress, List<Card> best) {
        long t0 = System.currentTimeMillis();
        if (RouteData.files(c).isEmpty() || !RouteData.has(c, RouteSegments.name(rq.lat, rq.lon)))
            return "Routing data for this area is not on the tablet yet. In Download area, tap Routing data (needs a connection once).";
        File profile;
        try {
            profile = RouteData.prepare(c, RouteData.SCENIC);
        } catch (java.io.IOException | RuntimeException e) {
            return "The scenic routing profile could not be set up: " + e.getMessage();
        }
        int mem = Nav.get(c).memoryMb();
        List<ScenicDrives.Drive> lib = ScenicStore.library(c);
        List<ScenicDrives.Anchor> anchors = ScenicDrives.anchors(lib);
        ScenicFeedback fb = ScenicStore.feedback(c);
        Map<String, String> sw = switches(rq.dirtOk, rq.noTolls, rq.fewerBridges);
        ScenicScore.Options opt = new ScenicScore.Options(rq.dirtOk, rq.fewerBridges);
        long seed = System.currentTimeMillis() / 600000L;       // the same answer for ten minutes, other loops after that
        List<ScenicLoop.Candidate> cands = ScenicLoop.generate(rq.lat, rq.lon, rq.minutes, rq.dir, anchors, seed);
        Diag.info("MAP", String.format(Locale.US, "scenic search: %d min, %s, dirt %s, tolls %s, fewer drawbridges %s, %d candidates, memory %d MB",
                rq.minutes, rq.dir.label, rq.dirtOk ? "ok" : "off", rq.noTolls ? "avoided" : "ok", rq.fewerBridges, cands.size(), mem));
        List<Card> scored = new ArrayList<>();
        Map<String, Integer> rejects = new HashMap<>();
        String lastError = "";
        int tried = 0;
        for (ScenicLoop.Candidate cand : cands) {
            if (mine != seq) return "";
            long spent = System.currentTimeMillis() - t0;
            if (spent > BUDGET_MS - 8000 && !scored.isEmpty() || spent > BUDGET_MS) {
                Diag.info("MAP", "scenic search: time budget used up after " + tried + " of " + cands.size() + " candidates");
                break;
            }
            tried++;
            say(mine, progress, "Trying " + tried + " of " + cands.size() + " (" + (spent / 1000) + " s)...");
            long leg = Math.max(4000, Math.min(LEG_MAX_MS, BUDGET_MS - spent));
            long c0 = System.currentTimeMillis();
            BRouterEngine.Result res = BRouterEngine.routeVia(RouteData.segmentDir(c), profile, NavRoute.Kind.CAR, rq.lat, rq.lon, cand.via, rq.lat, rq.lon,
                    Double.NaN, "Back where you started", leg, mem, sw, null);
            long took = System.currentTimeMillis() - c0;
            if (res.route == null) {
                lastError = res.error == null ? "" : res.error;
                Diag.warn("MAP", "scenic candidate " + cand.label + " not routed in " + took + " ms: " + (res.raw == null ? lastError : res.raw));
                continue;
            }
            ScenicScore.Result sr = ScenicScore.score(res.stats, res.route, res.route.totalS(), rq.minutes, opt, fb, cand.driveIds, null, cand.note);
            if (sr.rejected) {
                for (String r : sr.rejectReason.split(", ")) rejects.merge(r, 1, Integer::sum);
                Diag.info("MAP", String.format(Locale.US, "scenic candidate %s: REJECTED (%s), %.1f mi, routed in %d ms", cand.label, sr.rejectReason, sr.miles, took));
                continue;
            }
            Card card = new Card();
            card.route = res.route;
            card.score = sr;
            card.stats = res.stats;
            card.cand = cand;
            card.switches = sw;
            card.driveIds = cand.driveIds;
            card.reason = sr.reason;
            card.title = cand.label;
            scored.add(card);
            Diag.info("MAP", String.format(Locale.US, "scenic candidate %s: %.1f mi, %.0f min, score %.1f, water %.0f%% forest %.0f%% town %.0f%%, %d lights, %d drawbridges, retrace %.0f%%, %s, routed in %d ms",
                    cand.label, sr.miles, sr.minutes, sr.score, res.stats.waterShare() * 100, res.stats.forestShare() * 100, res.stats.townShare() * 100,
                    res.stats.lights, res.stats.movableBridges, sr.repeatShare * 100, cand.note.isEmpty() ? "no saved drive" : cand.note, took));
        }
        if (mine != seq) return "";
        scored.sort((a, b) -> Double.compare(b.score.score, a.score.score));
        for (int i = 0; i < scored.size() && i < 3; i++) best.add(scored.get(i));
        // road names for the winners only (they cost a tile read each), then the titles and the thumbs' nudge by road
        for (Card card : best) {
            int named = TileNames.fill(c, card.route);
            Map<String, Double> roads = ScenicScore.roadMetres(card.route);
            card.title = title(card, roads);
            double nudge = fb.nudge(null, roads.keySet());
            if (nudge != 0) card.score = card.score.plus(nudge);
            Diag.info("MAP", "scenic pick: \"" + card.title + "\" " + card.numbers() + " (" + named + " street names): " + card.reason + (nudge != 0 ? String.format(Locale.US, " [thumbs %+.0f]", nudge) : ""));
        }
        best.sort((a, b) -> Double.compare(b.score.score, a.score.score));
        Diag.info("MAP", String.format(Locale.US, "scenic search done in %d ms: %d tried, %d scored, %d offered, rejected %s", System.currentTimeMillis() - t0, tried, scored.size(), best.size(), rejects));
        if (!best.isEmpty()) return "";
        if (scored.isEmpty() && rejects.isEmpty()) return lastError.isEmpty() ? "No drive could be routed from here." : lastError;
        return "Every drive tried had " + joinKeys(rejects) + ". None is offered. Try a different length or direction" + (rq.dirtOk ? "." : ", or turn Dirt OK on.");
    }

    private static String joinKeys(Map<String, Integer> m) {
        StringBuilder sb = new StringBuilder();
        for (String k : m.keySet()) sb.append(sb.length() == 0 ? "" : ", ").append(k);
        return sb.length() == 0 ? "a problem" : sb.toString();
    }

    private static String title(Card card, Map<String, Double> roads) {
        String top = null;
        double bm = 0;
        for (Map.Entry<String, Double> e : roads.entrySet()) if (e.getValue() > bm && !e.getKey().equals("Back where you started")) { bm = e.getValue(); top = e.getKey(); }
        String kind = card.stats.waterShare() >= 0.3 && card.stats.waterShare() >= card.stats.forestShare() ? "Waterside loop" : card.stats.forestShare() >= 0.3 ? "Tree-lined loop" : "Back-roads loop";
        return top == null ? kind + " (" + card.cand.label.split(" ")[0] + ")" : kind + " via " + top;
    }
}
