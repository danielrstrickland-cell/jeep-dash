package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.GeoPoly;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapParts;
import com.strickland.jeepdash.core.MapStyle;
import com.strickland.jeepdash.core.SegmentColors;
import com.strickland.jeepdash.core.TrailLog;

import org.maplibre.android.geometry.LatLng;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Jeep Center, Map tab (approved mockups map-tab.png and map-download.png). A full-screen offline-capable map that follows the Jeep
 * (heading up from the GPS bearing, or north up), the current drive's way back dots, the drive logs that have positions drawn in
 * a color per segment, and the download area flow. Only what the GPS and the logs recorded is shown; with no fix everything says "--".
 * Search, saved spots, routing, satellite, public land and the turn banner are later releases and are not here.
 */
final class MapPanel extends FrameLayout implements MapSurface.Events {
    interface Host {
        LinkService service();
        Activity activity();
    }

    private static final int PANEL = 0xe6101826, EDGE = 0xff263450, CHIP = 0xff1b2740, CHIP_ON = 0xff1f4e8c, ON_EDGE = 0xff5aa0ff, TEXT = 0xfff0f3fa,
            DIM = 0xff8d98ad, AMBER = 0xfff5a623, GOOD = 0xff3ddc84, BAD = 0xffff6b5e;
    private static final String P_THEME = "map_topo", P_TRAILS = "map_trails", P_METRIC = "map_metric", P_UP = "map_headingup", P_BACK = "map_wayback",
            P_LAT = "map_last_lat", P_LON = "map_last_lon", P_WIFI = "map_wifi_only";
    private static final double DEFAULT_FOLLOW_ZOOM = 16;

    private final Host host;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final float dp;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final MapSurface surface;
    private final LassoView lasso;
    private final OfflineAreas offline;

    private LinearLayout left, rightCol, viewCard, dlCard, savedCard, bar;
    private ScrollView rightScroll;
    private TextView followBtn, wayBtn, banner, recenter, attribution;
    private final TextView[] readVal = new TextView[6];

    private boolean topo, trails = true, headingUp = true, follow = true, showBack = true, downloadMode;
    private SegmentColors.Metric metric = SegmentColors.Metric.SPEED;
    private DrivePositions.Track drive;
    private String driveName = "", driveNote = "";
    private double lastLat = Double.NaN, lastLon = Double.NaN, lastBearing = Double.NaN, followZoom = DEFAULT_FOLLOW_ZOOM;
    private boolean rebuildPosted;
    private boolean haveFix, started, ticking, askedPermission, positionOn, haveCentered;
    private int backCount = -1;
    private long lastBackPush, lastOfflineTick, lastSavedPos;

    // download session
    private GeoPoly shape;
    private boolean rectangleMode;
    private MapParts.Plan plan;
    private boolean planning;
    private String areaId, areaName = "";
    private TextView dlStatus;
    private String dlMessage = "";

    MapPanel(Host host) {
        super(host.activity());
        this.host = host;
        ctx = host.activity();
        dp = ctx.getResources().getDisplayMetrics().density;
        prefs = ctx.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        topo = prefs.getBoolean(P_THEME, false);
        trails = prefs.getBoolean(P_TRAILS, true);
        headingUp = prefs.getBoolean(P_UP, true);
        showBack = prefs.getBoolean(P_BACK, true);
        try {
            metric = SegmentColors.Metric.valueOf(prefs.getString(P_METRIC, "SPEED"));
        } catch (IllegalArgumentException e) {
            metric = SegmentColors.Metric.SPEED;
        }
        setBackgroundColor(0xff0e1320);
        double lat = prefs.contains(P_LAT) ? prefs.getFloat(P_LAT, 0) : 39.5, lon = prefs.contains(P_LON) ? prefs.getFloat(P_LON, 0) : -98.35;
        surface = new MapSurface(ctx, false, lat, lon, prefs.contains(P_LAT) ? 13 : 3.5);
        surface.setEvents(this);
        addView(surface, new LayoutParams(-1, -1));
        lasso = new LassoView(ctx);
        addView(lasso, new LayoutParams(-1, -1));
        offline = new OfflineAreas(ctx);
        offline.setWifiOnly(prefs.getBoolean(P_WIFI, true));
        offline.setListener(new OfflineAreas.Listener() {
            @Override public void onChanged() {
                if (!downloadMode || rebuildPosted) return;
                rebuildPosted = true;                       // progress arrives many times a second: redraw the card twice a second
                main.postDelayed(() -> { rebuildPosted = false; if (downloadMode) rebuildDownload(); }, 500);
            }
            @Override public void onMessage(String text) { dlMessage = text; if (downloadMode) rebuildDownload(); else Toast.makeText(ctx, text, Toast.LENGTH_LONG).show(); }
        });
        buildLeft();
        buildRight();
        buildBottom();
        buildBanners();
        refreshButtons();
        applyView();
    }

    // ---------------- life ----------------

    void start() {
        if (started) return;
        started = true;
        surface.start();
        offline.refresh();
        if (!ticking) {
            ticking = true;
            main.post(this::loop);
        }
    }

    void stop() {
        if (!started) return;
        started = false;
        ticking = false;
        main.removeCallbacksAndMessages(null);
        savePosition();
        LinkService s = host.service();
        if (s != null && positionOn) s.wantPosition("map", false);
        positionOn = false;
        surface.stop();
    }

    void destroy() {
        stop();
        surface.destroy();
    }

    @Override public void onReady() {
        applyView();
        surface.setDrive(drive == null ? MapGeoJson.EMPTY : MapGeoJson.segments(drive, MapDrives.values(drive, metric), metric));
    }

    @Override public void onDrag() {
        if (follow && !downloadMode) {
            follow = false;
            refreshButtons();
        }
    }

    @Override public void onTap() {
        if (follow && !downloadMode && lasso.getVisibility() != VISIBLE) {      // a tap while following turns the map: heading up, north up
            headingUp = !headingUp;
            prefs.edit().putBoolean(P_UP, headingUp).apply();
            refreshButtons();
            update(true);
        }
    }

    private void loop() {
        if (!started) return;
        update(false);
        main.postDelayed(this::loop, 500);
    }

    private void savePosition() {
        if (!Double.isNaN(lastLat)) prefs.edit().putFloat(P_LAT, (float) lastLat).putFloat(P_LON, (float) lastLon).apply();
    }

    // ---------------- the 2 Hz update ----------------

    private void update(boolean force) {
        LinkService s = host.service();
        if (s == null) return;
        if (!positionOn && GpsFeed.usable(ctx)) positionOn = s.wantPosition("map", true);
        LiveValues v = s.values();
        long now = LinkService.now();
        Double lat = v.get(DrivePositions.LAT, now), lon = v.get(DrivePositions.LON, now), brg = v.get(DrivePositions.BEARING, now);
        haveFix = lat != null && lon != null;
        if (haveFix) {
            lastLat = lat;
            lastLon = lon;
            if (brg != null) lastBearing = brg;
            surface.setMe(lat, lon, Double.isNaN(lastBearing) ? 0 : lastBearing);
            if (follow && surface.ready()) {
                if (haveCentered) followZoom = surface.zoom();
                surface.center(lat, lon, headingUp ? lastBearing : Double.NaN, followZoom, haveCentered);
                haveCentered = true;
            }
            if (now - lastSavedPos > 30000) { lastSavedPos = now; savePosition(); }
        } else {
            surface.clearMe();
        }

        // the way back dots
        TrailLog wb = s.wayBack();
        int n = wb.size();
        if (showBack && (n != backCount || force) && now - lastBackPush > 1500) {
            lastBackPush = now;
            backCount = n;
            List<TrailLog.Point> pts = wb.points();
            double[] la = new double[pts.size()], lo = new double[pts.size()];
            for (int i = 0; i < la.length; i++) { la[i] = pts.get(i).lat; lo[i] = pts.get(i).lon; }
            surface.setWayBack(MapGeoJson.line(la, lo, la.length));
        } else if (!showBack && backCount != -2) {
            backCount = -2;
            surface.setWayBack(MapGeoJson.EMPTY);
        }

        // the readout bar: only real readings, "--" otherwise
        Double mph = v.get("speed", now);
        if (mph == null) mph = v.get("gps_mph", now);
        double ft = wb.altitudeFt();
        Double alt = v.get(DrivePositions.ALT, now);
        if (Double.isNaN(ft) && alt != null) ft = alt * 3.28084;
        double grade = wb.grade();
        Double cool = v.get("coolant", now);
        readVal[0].setText(mph == null ? "--" : String.valueOf(Math.round(mph)));
        readVal[1].setText(brg == null ? "--" : MapGeoJson.compass(brg));       // fresh bearings only: a standing GPS has none
        readVal[2].setText(Double.isNaN(ft) ? "--" : String.valueOf(Math.round(ft)));
        readVal[3].setText(Double.isNaN(grade) ? "--" : String.format(Locale.US, "%+.0f%%", grade));
        readVal[4].setText(n < 2 ? "--" : MapGeoJson.miles(wb.distanceM()));
        readVal[5].setText(cool == null ? "--" : Math.round(cool) + "F");
        readVal[5].setTextColor(cool != null && cool >= 225 ? BAD : cool != null && cool >= 210 ? AMBER : TEXT);

        // what is wrong, in words
        if (!GpsFeed.usable(ctx)) {
            banner.setText("Location is off for Jeep Dash: tap here to allow it (the arrow, heading and way back need the GPS).");
            banner.setVisibility(VISIBLE);
            if (!askedPermission) { askedPermission = true; askLocation(); }
        } else if (!haveFix) {
            banner.setText("Waiting for a GPS fix (needs a clear view of the sky). Elevation, grade and way back start with the first fix.");
            banner.setVisibility(VISIBLE);
        } else {
            banner.setVisibility(GONE);
        }
        if (downloadMode && now - lastOfflineTick > 2000) {
            lastOfflineTick = now;
            offline.tick();
        }
    }

    private void askLocation() {
        Activity a = host.activity();
        if (a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            a.requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 21);
    }

    // ---------------- building the screen ----------------

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(14 * dp);
        bg.setStroke(Math.round(dp), EDGE);
        c.setBackground(bg);
        c.setPadding(px(14), px(12), px(14), px(12));
        return c;
    }

    private TextView label(String s) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(DIM);
        t.setTextSize(12);
        t.setLetterSpacing(0.15f);
        t.setPadding(0, px(8), 0, px(6));
        return t;
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView chip(String s, boolean on, Runnable click) {
        TextView t = text(s, 15, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(14), px(8), px(14), px(8));
        styleChip(t, on);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private void styleChip(TextView t, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(on ? CHIP_ON : CHIP);
        bg.setCornerRadius(20 * dp);
        bg.setStroke(Math.round(dp * (on ? 1.5f : 1)), on ? ON_EDGE : EDGE);
        t.setBackground(bg);
    }

    private TextView button(String s, Runnable click) {
        TextView t = text(s, 16, TEXT, false);
        t.setPadding(px(14), px(12), px(14), px(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CHIP);
        bg.setCornerRadius(10 * dp);
        bg.setStroke(Math.round(dp), EDGE);
        t.setBackground(bg);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(top);
        return lp;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private int px(float v) { return Math.round(v * dp); }

    private void buildLeft() {
        left = card();
        left.addView(label("MAP"));
        followBtn = button("", () -> {
            if (!follow) { follow = true; haveCentered = false; }
            else { headingUp = !headingUp; prefs.edit().putBoolean(P_UP, headingUp).apply(); }
            refreshButtons();
            update(true);
        });
        left.addView(followBtn, gap(0));
        left.addView(button("↓  Download area", this::toggleDownload), gap(8));
        wayBtn = button("", () -> {
            showBack = !showBack;
            prefs.edit().putBoolean(P_BACK, showBack).apply();
            backCount = -1;
            refreshButtons();
            update(true);
        });
        left.addView(wayBtn, gap(8));
        left.addView(button("☰  Drives", this::showDrives), gap(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(210), -2, Gravity.TOP | Gravity.START);
        lp.setMargins(px(12), px(12), 0, 0);
        addView(left, lp);
        refreshButtons();
    }

    private void refreshButtons() {
        followBtn.setText(!follow ? "◎  Follow (tap to re-center)" : headingUp ? "◎  Follow · heading up" : "◎  Follow · north up");
        followBtn.setTextColor(follow ? TEXT : AMBER);
        wayBtn.setText("↺  Way back " + (showBack ? "on" : "off"));
        recenter.setVisibility(!follow && !downloadMode ? VISIBLE : GONE);
    }

    private void buildRight() {
        rightScroll = new ScrollView(ctx);
        rightScroll.setVerticalScrollBarEnabled(false);
        rightCol = new LinearLayout(ctx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightScroll.addView(rightCol);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(350), -2, Gravity.TOP | Gravity.END);
        lp.setMargins(0, px(12), px(12), px(70));
        addView(rightScroll, lp);
        rebuildView();
    }

    /** VIEW, OVERLAYS and COLOR DRIVE BY (the normal right panel). */
    private void rebuildView() {
        rightCol.removeAllViews();
        viewCard = card();
        viewCard.addView(label("VIEW"));
        LinearLayout r1 = row();
        final TextView[] ch = new TextView[2];
        ch[0] = chip("Theme", !topo, () -> setTopo(false));
        ch[1] = chip("Topo + terrain", topo, () -> setTopo(true));
        r1.addView(ch[0]);
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(-2, -2);
        g.leftMargin = px(8);
        r1.addView(ch[1], g);
        viewCard.addView(r1);
        viewCard.addView(label("OVERLAYS"));
        LinearLayout r2 = row();
        r2.addView(chip("Trails & dirt", trails, () -> {
            trails = !trails;
            prefs.edit().putBoolean(P_TRAILS, trails).apply();
            surface.setHighlight(trails);
            rebuildView();
        }));
        viewCard.addView(r2);
        viewCard.addView(label("COLOR DRIVE BY"));
        LinearLayout r3 = row(), r4 = row();
        SegmentColors.Metric[] all = SegmentColors.Metric.values();
        for (int i = 0; i < all.length; i++) {
            final SegmentColors.Metric m = all[i];
            TextView c = chip(m.label, m == metric, () -> {
                metric = m;
                prefs.edit().putString(P_METRIC, m.name()).apply();
                showDrive();
                rebuildView();
            });
            LinearLayout.LayoutParams cg = new LinearLayout.LayoutParams(-2, -2);
            cg.leftMargin = i % 3 == 0 ? 0 : px(8);
            (i < 3 ? r3 : r4).addView(c, cg);
        }
        viewCard.addView(r3);
        LinearLayout.LayoutParams r4g = new LinearLayout.LayoutParams(-2, -2);
        r4g.topMargin = px(8);
        viewCard.addView(r4, r4g);
        View grad = new View(ctx);
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, gradientColors());
        gd.setCornerRadius(5 * dp);
        grad.setBackground(gd);
        LinearLayout.LayoutParams gradLp = new LinearLayout.LayoutParams(-1, px(10));
        gradLp.topMargin = px(14);
        viewCard.addView(grad, gradLp);
        LinearLayout labels = row();
        String[] lg = metric.legend();
        for (int i = 0; i < 3; i++) {
            TextView t = text(lg[i], 13, DIM, false);
            t.setGravity(i == 0 ? Gravity.START : i == 1 ? Gravity.CENTER : Gravity.END);
            labels.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        viewCard.addView(labels, gap(4));
        if (drive != null) {
            viewCard.addView(text(driveName, 13, TEXT, false), gap(8));
            if (!driveNote.isEmpty()) viewCard.addView(text(driveNote, 12, AMBER, false), gap(2));
            viewCard.addView(button("Clear drive", () -> {
                drive = null;
                driveName = "";
                driveNote = "";
                surface.setDrive(MapGeoJson.EMPTY);
                rebuildView();
            }), gap(8));
        } else {
            viewCard.addView(text("Drives: pick a logged drive to color it by this reading.", 12, DIM, false), gap(8));
        }
        rightCol.addView(viewCard, gap(0));
    }

    private int[] gradientColors() {
        int[] c = new int[8];
        for (int i = 0; i < c.length; i++) {
            double f = i / (double) (c.length - 1);
            if (metric == SegmentColors.Metric.MISFIRES) f = 0.25 + 0.75 * f;
            c[i] = Color.parseColor(SegmentColors.rgb(f));
        }
        return c;
    }

    private void buildBottom() {
        bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(14 * dp);
        bg.setStroke(Math.round(dp), EDGE);
        bar.setBackground(bg);
        bar.setPadding(px(18), px(10), px(18), px(8));
        String[] names = {"MPH", "HEADING", "ELEV FT", "GRADE", "WAY BACK", "COOLANT"};
        for (int i = 0; i < names.length; i++) {
            LinearLayout cell = new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);
            readVal[i] = text("--", 30, TEXT, true);
            cell.addView(readVal[i]);
            cell.addView(text(names[i], 12, DIM, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = i == 0 ? 0 : px(30);
            bar.addView(cell, lp);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(26);
        addView(bar, lp);
    }

    private void buildBanners() {
        banner = text("", 14, TEXT, false);
        banner.setPadding(px(14), px(8), px(14), px(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xe6402a10);
        bg.setCornerRadius(10 * dp);
        banner.setBackground(bg);
        banner.setOnClickListener(v -> askLocation());
        banner.setVisibility(GONE);
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(px(560), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bl.topMargin = px(12);
        addView(banner, bl);

        attribution = text(MapLimits.ATTRIBUTION + " · " + MapLimits.DEM_ATTRIBUTION, 11, 0xffd7deec, false);     // always on screen
        attribution.setPadding(px(8), px(3), px(8), px(3));
        attribution.setBackgroundColor(0x99000000);
        addView(attribution, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));

        recenter = button("◎  Re-center", () -> {
            follow = true;
            haveCentered = false;
            refreshButtons();
            update(true);
        });
        recenter.setVisibility(GONE);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        rl.setMargins(px(12), 0, 0, px(40));
        addView(recenter, rl);
    }

    private void setTopo(boolean on) {
        topo = on;
        prefs.edit().putBoolean(P_THEME, on).apply();
        applyView();
        rebuildView();
    }

    private void applyView() {
        surface.setTheme(topo ? MapStyle.Theme.TOPO : MapStyle.Theme.DARK);
        surface.setHighlight(trails);
    }

    // ---------------- drives ----------------

    private void showDrives() {
        Toast.makeText(ctx, "Looking for drives with positions...", Toast.LENGTH_SHORT).show();
        MapDrives.list(ctx, items -> {
            if (!started) return;
            if (items.isEmpty()) {
                new AlertDialog.Builder(ctx).setTitle("Drives").setMessage("No drive logs yet. A log starts by itself when the engine computer answers; "
                        + "from this release it also records the GPS position, altitude and bearing, so a drive can be drawn here.").setPositiveButton("Close", null).show();
                return;
            }
            LinearLayout list = new LinearLayout(ctx);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(px(12), px(4), px(12), px(4));
            final AlertDialog[] dlg = new AlertDialog[1];
            java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT);
            for (MapDrives.Item it : items) {
                boolean ok = it.gps == MapDrives.Gps.OK;
                TextView t = text(it.entry.name, 15, ok ? Color.BLACK : Color.GRAY, false);
                t.setPadding(px(8), px(10), px(8), px(2));
                list.addView(t);
                TextView sub = text(df.format(new java.util.Date(it.entry.timeMs)) + "  ·  " + Math.max(1, it.entry.size / 1024) + " KB"
                        + (ok ? "" : it.gps == MapDrives.Gps.NO_FIX ? "  ·  no GPS fix was recorded" : "  ·  no GPS in this log"), 12, Color.GRAY, false);
                sub.setPadding(px(8), 0, px(8), px(8));
                list.addView(sub);
                if (ok) {
                    View.OnClickListener open = v -> { dlg[0].dismiss(); openDrive(it); };
                    t.setOnClickListener(open);
                    sub.setOnClickListener(open);
                }
            }
            ScrollView sv = new ScrollView(ctx);
            sv.addView(list);
            dlg[0] = new AlertDialog.Builder(ctx).setTitle("Drives (drawn from the positions each log recorded)").setView(sv).setNegativeButton("Close", null).show();
        });
    }

    private void openDrive(MapDrives.Item it) {
        Toast.makeText(ctx, "Reading " + it.entry.name + "...", Toast.LENGTH_SHORT).show();
        MapDrives.load(ctx, it.entry.where, (track, error) -> {
            if (!started) return;
            if (error != null) {
                Toast.makeText(ctx, error, Toast.LENGTH_LONG).show();
                return;
            }
            drive = track;
            driveName = it.entry.name;
            follow = false;
            showDrive();
            double minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
            for (int i = 0; i < track.size(); i++) {
                minLa = Math.min(minLa, track.lat(i)); maxLa = Math.max(maxLa, track.lat(i));
                minLo = Math.min(minLo, track.lon(i)); maxLo = Math.max(maxLo, track.lon(i));
            }
            surface.fit(minLa, minLo, maxLa, maxLo, px(90));
            refreshButtons();
            rebuildView();
        });
    }

    private void showDrive() {
        if (drive == null) return;
        driveNote = MapDrives.has(drive, metric) ? "" : "This log recorded no " + metric.label.toLowerCase(Locale.US) + " readings: shown gray.";
        surface.setDrive(MapGeoJson.segments(drive, MapDrives.values(drive, metric), metric));
    }

    // ---------------- download ----------------

    private void toggleDownload() {
        if (downloadMode) { leaveDownload(); return; }
        downloadMode = true;
        follow = false;
        shape = null;
        plan = null;
        dlMessage = "";
        surface.setArea(MapGeoJson.EMPTY);
        refreshButtons();
        beginDraw();
        rebuildDownload();
    }

    private void leaveDownload() {
        downloadMode = false;
        lasso.end();
        surface.setArea(MapGeoJson.EMPTY);
        rebuildView();
        refreshButtons();
    }

    private void beginDraw() {
        shape = null;
        plan = null;
        planning = false;
        surface.setArea(MapGeoJson.EMPTY);
        lasso.begin(rectangleMode, this::shapeDrawn);
    }

    private void shapeDrawn(List<PointF> pts) {
        double[] la = new double[pts.size()], lo = new double[pts.size()];
        for (int i = 0; i < la.length; i++) {
            LatLng ll = surface.fromScreen(pts.get(i).x, pts.get(i).y);
            if (ll == null) return;
            la[i] = ll.getLatitude();
            lo[i] = ll.getLongitude();
        }
        GeoPoly raw = new GeoPoly(la, lo);
        shape = rectangleMode ? raw : raw.simplify(Math.max(15, surface.metersPerPixel() * 5));
        lasso.end();
        planning = true;
        final GeoPoly mine = shape;
        List<GeoPoly> one = new ArrayList<>();
        one.add(mine);
        surface.setArea(MapGeoJson.polygons(one, 0));
        rebuildDownload();
        new Thread(() -> {
            final MapParts.Plan p = MapParts.plan(mine);
            main.post(() -> {
                if (shape != mine) return;
                plan = p;
                planning = false;
                areaId = "a" + System.currentTimeMillis();
                if (areaName.isEmpty()) areaName = "Area " + (offline.areas().size() + 1);
                List<GeoPoly> parts = new ArrayList<>();
                for (MapParts.Part q : p.parts) parts.add(q.poly);
                surface.setArea(MapGeoJson.polygons(parts, 0));
                rebuildDownload();
            });
        }, "map-plan").start();
    }

    /** The right column while downloading: this area, then what is already on the tablet. */
    private void rebuildDownload() {
        rightCol.removeAllViews();
        dlCard = card();
        dlCard.addView(label("DOWNLOAD THIS AREA"));
        LinearLayout modes = row();
        modes.addView(chip("Lasso", !rectangleMode, () -> { rectangleMode = false; beginDraw(); rebuildDownload(); }));
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(-2, -2);
        g.leftMargin = px(8);
        modes.addView(chip("Rectangle", rectangleMode, () -> { rectangleMode = true; beginDraw(); rebuildDownload(); }), g);
        dlCard.addView(modes);

        if (shape == null) {
            dlCard.addView(text("Drag a finger on the map to circle the area you want, or switch to Rectangle.", 14, TEXT, false), gap(10));
        } else if (planning || plan == null) {
            dlCard.addView(text(String.format(Locale.US, "Circled: %.0f sq mi. Counting tiles...", shape.areaSqMi()), 15, TEXT, false), gap(10));
        } else {
            dlCard.addView(text(String.format(Locale.US, "Circled: %.0f sq mi · zoom to street level", plan.areaSqMi), 15, TEXT, false), gap(10));
            if (plan.tooBig) {
                dlCard.addView(text("That is too big for the free map server (more than " + MapLimits.MAX_PARTS + " parts). Draw a smaller area.", 14, BAD, false), gap(8));
            } else {
                long vt = plan.vectorTiles();
                double vecMb = vt * MapLimits.VECTOR_TILE_KB / 1024.0, demMb = plan.estMb() - vecMb;
                dlCard.addView(sizeLine("✓ Roads, trails, buildings, names", String.format(Locale.US, "about %.0f MB", vecMb)), gap(8));
                dlCard.addView(sizeLine("✓ Terrain shading", String.format(Locale.US, "about %.0f MB", demMb)), gap(2));
                dlCard.addView(text(String.format(Locale.US, "%,d map tiles (z%d to z%d). Sizes are estimates; the real size shows when each part is done.",
                        vt, MapLimits.VECTOR_MIN_ZOOM, MapLimits.VECTOR_MAX_ZOOM), 12, DIM, false), gap(6));
                dlCard.addView(text("The free map server allows " + MapLimits.SERVER_MAX_TILES + " tiles and " + Math.round(MapLimits.SERVER_MAX_MB)
                        + " MB per download, so big areas split into parts" + (plan.parts.size() > 1 ? " (" + plan.parts.size() + " here)" : "")
                        + ". Tap Start for each part; Wi-Fi only, pausable.", 12, DIM, false), gap(6));
                EditText name = new EditText(ctx);
                name.setText(areaName);
                name.setHint("Name");
                name.setTextColor(TEXT);
                name.setHintTextColor(DIM);
                name.setInputType(InputType.TYPE_CLASS_TEXT);
                name.setSingleLine(true);
                name.addTextChangedListener(new android.text.TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                    @Override public void onTextChanged(CharSequence s, int a, int b, int c) { areaName = s.toString().trim(); }
                    @Override public void afterTextChanged(android.text.Editable s) { }
                });
                dlCard.addView(name, gap(8));
                CheckBox wifi = new CheckBox(ctx);
                wifi.setText("Wi-Fi only");
                wifi.setTextColor(TEXT);
                wifi.setChecked(prefs.getBoolean(P_WIFI, true));
                wifi.setOnCheckedChangeListener((b, on) -> { prefs.edit().putBoolean(P_WIFI, on).apply(); offline.setWifiOnly(on); });
                dlCard.addView(wifi, gap(2));
                dlCard.addView(startButton(), gap(8));
            }
            dlCard.addView(button("Draw again", this::beginDraw), gap(8));
        }
        if (!dlMessage.isEmpty()) dlCard.addView(text(dlMessage, 13, AMBER, false), gap(8));
        dlCard.addView(button("Done", this::leaveDownload), gap(8));
        rightCol.addView(dlCard, gap(0));

        savedCard = card();
        savedCard.addView(label(String.format(Locale.US, "ON THE TABLET · %.1f GB FREE", MapKit.freeBytes(ctx) / (double) (1L << 30))));
        List<OfflineAreas.Area> areas = offline.areas();
        if (areas.isEmpty()) savedCard.addView(text("Nothing downloaded yet.", 14, DIM, false));
        for (OfflineAreas.Area a : areas) savedCard.addView(areaRow(a), gap(6));
        if (!areas.isEmpty()) savedCard.addView(text("Tap one to view, update or delete.", 12, DIM, false), gap(8));
        rightCol.addView(savedCard, gap(10));
    }

    private View sizeLine(String left, String right) {
        LinearLayout r = row();
        r.addView(text(left, 14, TEXT, false), new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(text(right, 14, TEXT, false));
        return r;
    }

    /** The button that starts the next part (one at a time), or shows the one running. */
    private View startButton() {
        List<OfflineAreas.Row> mine = new ArrayList<>();
        for (OfflineAreas.Area a : offline.areas()) if (a.id.equals(areaId)) mine.addAll(a.parts);
        int startedParts = mine.size(), total = plan.parts.size();
        boolean running = false;
        double pct = 0;
        int complete = 0;
        for (OfflineAreas.Row r : mine) {
            if (r.complete) complete++;
            else { running = true; pct = r.percent(); }
        }
        final int next = startedParts;
        if (startedParts >= total && complete >= total) return text("✓ All " + total + " part" + (total > 1 ? "s" : "") + " downloaded", 16, GOOD, true);
        if (running) {
            final OfflineAreas.Row cur = mine.get(mine.size() - 1);
            return button(cur.active ? String.format(Locale.US, "Part %d of %d: %.0f%%  (tap to pause)", startedParts, total, pct)
                    : String.format(Locale.US, "Part %d of %d paused at %.0f%%  (tap to resume)", startedParts, total, pct), () -> {
                if (cur.active) offline.pause(cur);
                else offline.resume(cur);
            });
        }
        TextView b = button("Start part " + (next + 1) + " of " + total, () -> {
            dlMessage = "";
            offline.startPart(areaId, areaName.isEmpty() ? "Area" : areaName, next + 1, total, plan.parts.get(next));
        });
        b.setGravity(Gravity.CENTER);
        b.setTextColor(TEXT);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff17325c);
        bg.setCornerRadius(10 * dp);
        bg.setStroke(Math.round(dp * 1.5f), ON_EDGE);
        b.setBackground(bg);
        return b;
    }

    private View areaRow(final OfflineAreas.Area a) {
        LinearLayout r = row();
        TextView name = text(a.name + (a.expectedParts() > 1 ? " · " + a.completeParts() + " of " + a.expectedParts() + " parts" : ""), 14, TEXT, false);
        r.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        String st;
        int col;
        if (a.anyError()) { st = "error"; col = BAD; }
        else if (a.anyActive()) {
            double pct = 0;
            for (OfflineAreas.Row p : a.parts) if (p.active) pct = p.percent();
            st = String.format(Locale.US, "%.0f%%", pct);
            col = AMBER;
        } else if (a.completeParts() >= a.expectedParts()) { st = "ready · " + OfflineAreas.sizeText(a.bytes()); col = GOOD; }
        else { st = "paused · " + OfflineAreas.sizeText(a.bytes()); col = AMBER; }
        r.addView(text(st, 14, col, false));
        r.setOnClickListener(v -> areaMenu(a));
        return r;
    }

    private void areaMenu(final OfflineAreas.Area a) {
        List<String> items = new ArrayList<>();
        items.add("View on the map");
        items.add("Update (re-check for newer map data)");
        for (OfflineAreas.Row r : a.parts) if (!r.complete) items.add(r.active ? "Pause part " + r.part : "Resume part " + r.part);
        items.add("Delete");
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(ctx).setTitle(a.name + " · " + OfflineAreas.sizeText(a.bytes())).setItems(arr, (d, which) -> {
            String s = arr[which];
            if (s.startsWith("View")) {
                double[] b = OfflineAreas.bounds(a);
                if (b != null) { leaveDownload(); follow = false; refreshButtons(); surface.fit(b[1], b[0], b[3], b[2], px(60)); }
            } else if (s.startsWith("Update")) {
                for (OfflineAreas.Row r : a.parts) offline.update(r);
            } else if (s.startsWith("Pause")) {
                for (OfflineAreas.Row r : a.parts) if (r.active) offline.pause(r);
            } else if (s.startsWith("Resume")) {
                for (OfflineAreas.Row r : a.parts) if (!r.complete && !r.active) { offline.resume(r); break; }
            } else {
                new AlertDialog.Builder(ctx).setTitle("Delete " + a.name + "?").setMessage("Frees " + OfflineAreas.sizeText(a.bytes()) + ". The map still works online.")
                        .setPositiveButton("Delete", (dd, w) -> offline.delete(a)).setNegativeButton("Keep", null).show();
            }
        }).setNegativeButton("Close", null).show();
    }
}
