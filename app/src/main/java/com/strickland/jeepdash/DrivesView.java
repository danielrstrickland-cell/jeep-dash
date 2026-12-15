package com.strickland.jeepdash;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapPerf;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.ScenicDrives;
import com.strickland.jeepdash.core.ScenicLoop;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Drives panel of the Map tab (see the approved mockup): length, direction and toggle chips, "Find drives" (the work is in
 * {@link DrivesEngine}, a background thread), the best three drives as cards with the real numbers and reasons, "Start drive", and below
 * the hand-picked saved drives. The panel redraws only when something changes (no animation). Offline: the routing data on the tablet.
 */
final class DrivesView {
    interface Host {
        /** The Jeep's last position {lat, lon, bearing} or null. */
        double[] jeep();
        /** The middle of the map {lat, lon} or null. */
        double[] mapCenter();
        void fit(double minLat, double minLon, double maxLat, double maxLon);
        /** Starts turn-by-turn on a drive that is already routed. */
        void start(NavRoute route, String name, List<String> driveIds, Map<String, String> switches);
        /** Routes a saved drive from where the Jeep is: through the waypoints to the last one. */
        void routeSaved(double[][] via, double toLat, double toLon, String name, List<String> driveIds, Map<String, String> switches);
        /** The panel was closed: the Map tab shows its own panels again, and the preview line goes. */
        void closed();
    }

    private static final int PANEL = 0xe6101826, EDGE = 0xff263450, CHIP = 0xff1b2740, CHIP_ON = 0xff1f4e8c, ON_EDGE = 0xff5aa0ff, TEXT = 0xfff0f3fa,
            DIM = 0xff8d98ad, AMBER = 0xfff5a623, GOOD = 0xff3ddc84, GO = 0xff2f6df0, GOOD_BG = 0xff12261d;
    private static final String P_LEN = "scenic_len", P_DIR = "scenic_dir", P_DIRT = "scenic_dirt", P_TOLLS = "scenic_tolls", P_BRIDGES = "scenic_bridges";

    private final Context ctx;
    private final MapSurface surface;
    private final Host host;
    private final android.content.SharedPreferences prefs;
    private final float dp;
    private final ScrollView scroll;
    private final LinearLayout col;
    private boolean active, working;
    private int len = 1, picked;
    private ScenicLoop.Dir dir = ScenicLoop.Dir.ANY;
    private boolean dirtOk, noTolls = true, fewerBridges;
    private List<DrivesEngine.Card> cards = new ArrayList<>();
    private String progressText = "", message = "";

    DrivesView(Context ctx, MapSurface surface, Host host, android.content.SharedPreferences prefs) {
        this.ctx = ctx;
        this.surface = surface;
        this.host = host;
        this.prefs = prefs;
        dp = ctx.getResources().getDisplayMetrics().density;
        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        scroll.setVisibility(View.GONE);
        len = Math.max(0, Math.min(DrivesEngine.MINUTES.length - 1, prefs.getInt(P_LEN, 1)));
        try { dir = ScenicLoop.Dir.valueOf(prefs.getString(P_DIR, "ANY")); } catch (IllegalArgumentException e) { dir = ScenicLoop.Dir.ANY; }
        dirtOk = prefs.getBoolean(P_DIRT, false);
        noTolls = prefs.getBoolean(P_TOLLS, true);
        fewerBridges = prefs.getBoolean(P_BRIDGES, false);
    }

    View view() { return scroll; }
    boolean active() { return active; }
    int widthPx() { return px(490); }

    void open() {
        active = true;
        scroll.setVisibility(View.VISIBLE);
        render();
    }

    void close() {
        if (!active) return;
        active = false;
        DrivesEngine.cancel();
        working = false;
        scroll.setVisibility(View.GONE);
        host.closed();
    }

    /** The map was rebuilt: the surface keeps the preview line itself. */
    void onMapReady() { }

    private int px(float v) { return Math.round(v * dp); }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(14 * dp);
        bg.setStroke(Math.round(dp), EDGE);
        c.setBackground(bg);
        c.setPadding(px(16), px(12), px(16), px(12));
        return c;
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, DIM, false);
        t.setPadding(0, px(8), 0, px(8));
        return t;
    }

    private TextView chip(String s, boolean on, Runnable click) {
        TextView t = text(s, 13, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(px(8), px(8), px(8), px(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(on ? CHIP_ON : CHIP);
        bg.setCornerRadius(20 * dp);
        bg.setStroke(Math.round(dp * (on ? 1.5f : 1)), on ? ON_EDGE : EDGE);
        t.setBackground(bg);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int left, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = px(left);
        p.topMargin = px(top);
        return p;
    }

    private void save() {
        prefs.edit().putInt(P_LEN, len).putString(P_DIR, dir.name()).putBoolean(P_DIRT, dirtOk).putBoolean(P_TOLLS, noTolls).putBoolean(P_BRIDGES, fewerBridges).apply();
    }

    // ---------------- the panel ----------------

    private void render() {
        col.removeAllViews();
        LinearLayout make = card();
        LinearLayout top = row();
        top.addView(label("Make a drive"), new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = text("Close", 14, DIM, false);
        close.setPadding(px(10), px(4), 0, px(4));
        close.setOnClickListener(v -> close());
        top.addView(close);
        make.addView(top);
        LinearLayout r1 = row();
        for (int i = 0; i < DrivesEngine.LENGTHS.length; i++) {
            final int idx = i;
            r1.addView(chip(DrivesEngine.LENGTHS[i], len == i, () -> { len = idx; save(); render(); }), lp(-2, -2, i == 0 ? 0 : 6, 0));
        }
        make.addView(r1);
        LinearLayout r2 = row();
        ScenicLoop.Dir[] ds = ScenicLoop.Dir.values();
        for (int i = 0; i < ds.length; i++) {
            final ScenicLoop.Dir d = ds[i];
            r2.addView(chip(d.label, dir == d, () -> { dir = d; save(); render(); }), lp(-2, -2, i == 0 ? 0 : 6, 0));
        }
        make.addView(r2, lp(-2, -2, 0, 8));
        LinearLayout r3 = row();
        r3.addView(chip("Dirt OK", dirtOk, () -> { dirtOk = !dirtOk; save(); render(); }), lp(-2, -2, 0, 0));
        r3.addView(chip("No tolls", noTolls, () -> { noTolls = !noTolls; save(); render(); }), lp(-2, -2, 6, 0));
        r3.addView(chip("Fewer drawbridges", fewerBridges, () -> { fewerBridges = !fewerBridges; save(); render(); }), lp(-2, -2, 6, 0));
        make.addView(r3, lp(-2, -2, 0, 8));
        TextView find = text(working ? "Stop" : "Find drives", 16, TEXT, true);
        find.setGravity(Gravity.CENTER);
        find.setPadding(0, px(12), 0, px(12));
        find.setBackground(solid(working ? 0xff6b2a2a : GO));
        find.setOnClickListener(v -> { if (working) stopFinding(); else findDrives(); });
        make.addView(find, lp(-1, -2, 0, 12));
        if (working) {
            make.addView(text(progressText, 13, AMBER, false), lp(-2, -2, 0, 8));
        } else if (!message.isEmpty()) {
            make.addView(text(message, 13, AMBER, false), lp(-1, -2, 0, 8));
        }
        if (!cards.isEmpty() && !working) {
            make.addView(label("Best " + cards.size() + " · checked against the map's tags: no dead ends, gates" + (dirtOk ? "" : ", dirt") + " or private roads"));
            for (int i = 0; i < cards.size(); i++) make.addView(driveCard(i, cards.get(i)), lp(-1, -2, 0, i == 0 ? 0 : 8));
            TextView start = text("Start drive", 16, TEXT, true);
            start.setGravity(Gravity.CENTER);
            start.setPadding(0, px(12), 0, px(12));
            start.setBackground(solid(GO));
            start.setOnClickListener(v -> startPicked());
            make.addView(start, lp(-1, -2, 0, 10));
        }
        col.addView(make, lp(-1, -2, 0, 0));

        LinearLayout saved = card();
        saved.addView(label("Saved drives (hand-picked, offline)"));
        List<ScenicDrives.Drive> lib = ScenicStore.library(ctx);
        if (lib.isEmpty()) saved.addView(text("The saved drive list could not be read.", 14, AMBER, false));
        com.strickland.jeepdash.core.ScenicFeedback fb = ScenicStore.feedback(ctx);
        for (ScenicDrives.Drive d : lib) saved.addView(savedRow(d, fb.driveVote(d.id)), lp(-1, -2, 0, 4));
        saved.addView(text("Miles are the straight-line distance between the points, so the drive is longer. After a drive, a thumbs up or down teaches it what you like. Works offline: uses the routing data already on the tablet.", 12, DIM, false), lp(-1, -2, 0, 8));
        col.addView(saved, lp(-1, -2, 0, 10));
    }

    private GradientDrawable solid(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(10 * dp);
        return g;
    }

    private View driveCard(final int i, DrivesEngine.Card c) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(px(12), px(8), px(12), px(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(i == picked ? GOOD_BG : Color.TRANSPARENT);
        bg.setCornerRadius(10 * dp);
        bg.setStroke(Math.round(dp * (i == picked ? 1.5f : 1)), i == picked ? GOOD : EDGE);
        l.setBackground(bg);
        LinearLayout top = row();
        top.addView(text(c.title, 16, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(text(c.numbers(), 14, TEXT, false));
        l.addView(top);
        boolean scenic = c.stats.scenicShare() >= 0.15;
        l.addView(text(c.reason, 13, scenic ? GOOD : DIM, false), lp(-1, -2, 0, 3));
        l.setOnClickListener(v -> { picked = i; render(); preview(); });
        return l;
    }

    private View savedRow(final ScenicDrives.Drive d, int vote) {
        LinearLayout r = row();
        r.setPadding(0, px(8), 0, px(8));
        String name = d.name + (vote > 0 ? "  · liked" : vote < 0 ? "  · not for me" : "");
        r.addView(text(name, 15, TEXT, false), new LinearLayout.LayoutParams(0, -2, 1));
        String right = d.dirt ? "dirt · permit" : d.via.length == 0 ? "" : String.format(Locale.US, "%.0f+ mi", d.straightMiles());
        r.addView(text(right, 13, d.dirt ? AMBER : DIM, false));
        r.setOnClickListener(v -> askSaved(d));
        return r;
    }

    // ---------------- doing things ----------------

    private void findDrives() {
        double[] me = host.jeep();
        String from = "where the Jeep is";
        if (me == null) {
            me = host.mapCenter();
            from = "the middle of the map (no GPS yet)";
        }
        if (me == null) {
            Toast.makeText(ctx, "No position yet: wait for a GPS fix or move the map.", Toast.LENGTH_LONG).show();
            return;
        }
        DrivesEngine.Request rq = new DrivesEngine.Request();
        rq.lat = me[0];
        rq.lon = me[1];
        rq.minutes = DrivesEngine.MINUTES[len];
        rq.dir = dir;
        rq.dirtOk = dirtOk;
        rq.noTolls = noTolls;
        rq.fewerBridges = fewerBridges;
        working = true;
        message = "";
        cards = new ArrayList<>();
        progressText = "Looking for drives from " + from + "…";
        render();
        DrivesEngine.find(ctx, rq, t -> { if (active && working) { progressText = t; render(); } }, (best, msg) -> {
            working = false;
            cards = best;
            picked = 0;
            message = msg;
            if (!active) return;
            render();
            preview();
        });
    }

    private void stopFinding() {
        DrivesEngine.cancel();
        working = false;
        progressText = "";
        message = "Stopped.";
        render();
    }

    /** Draws the picked drive on the map and fits it. */
    private void preview() {
        if (cards.isEmpty() || picked >= cards.size()) return;
        NavRoute r = cards.get(picked).route;
        surface.setRoute(MapGeoJson.route(r, 0, MapPerf.SIMPLIFY_ROUTE_M));
        double minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
        for (int i = 0; i < r.size(); i++) {
            minLa = Math.min(minLa, r.lat[i]); maxLa = Math.max(maxLa, r.lat[i]);
            minLo = Math.min(minLo, r.lon[i]); maxLo = Math.max(maxLo, r.lon[i]);
        }
        host.fit(minLa, minLo, maxLa, maxLo);
    }

    private void startPicked() {
        if (cards.isEmpty() || picked >= cards.size()) return;
        DrivesEngine.Card c = cards.get(picked);
        host.start(c.route, c.title, c.driveIds, c.switches);
        close();
    }

    private void askSaved(final ScenicDrives.Drive d) {
        String msg = d.notes + (d.dirt ? "\n\nThis turns Dirt OK on for the route." : "");
        new AlertDialog.Builder(ctx).setTitle(d.name).setMessage(msg)
                .setPositiveButton("Route me there", (dlg, w) -> routeSaved(d))
                .setNegativeButton("Cancel", null).show();
    }

    private void routeSaved(ScenicDrives.Drive d) {
        List<String> ids = new ArrayList<>();
        ids.add(d.id);
        Map<String, String> sw = DrivesEngine.switches(dirtOk || d.dirt, noTolls, fewerBridges);
        double[][] via;
        double toLat, toLon;
        String name = d.name;
        if (d.via.length == 0) {
            if (d.fwcArea.isEmpty()) {
                Toast.makeText(ctx, d.name + " has no points to route through.", Toast.LENGTH_LONG).show();
                return;
            }
            double[] me = host.jeep();
            if (me == null) { Toast.makeText(ctx, "No GPS position yet: the route starts where the Jeep is.", Toast.LENGTH_LONG).show(); return; }
            List<ScenicDrives.Entrance> es = ScenicDrives.entrances(FwcStore.entranceText(ctx), d.fwcArea.replace("J.W. ", ""));
            ScenicDrives.Entrance e = ScenicDrives.nearest(es, me[0], me[1]);
            if (e == null) {
                Toast.makeText(ctx, "No " + d.fwcArea + " entrances are on the tablet. In Download area, get the Corbett area with its FWC layers (needs a connection once).", Toast.LENGTH_LONG).show();
                return;
            }
            via = new double[0][];
            toLat = e.lat;
            toLon = e.lon;
            name = e.name.isEmpty() ? d.name : d.fwcArea + ": " + e.name;
        } else {
            via = new double[d.via.length - 1][];
            for (int i = 0; i < via.length; i++) via[i] = d.via[i];
            toLat = d.via[d.via.length - 1][0];
            toLon = d.via[d.via.length - 1][1];
        }
        host.routeSaved(via, toLat, toLon, name, ids, sw);
        close();
    }
}
