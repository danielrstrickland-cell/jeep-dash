package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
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
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.Gpx;
import com.strickland.jeepdash.core.HoloFace;
import com.strickland.jeepdash.core.LogNames;
import com.strickland.jeepdash.core.MapPresets;
import com.strickland.jeepdash.core.MapSearch;
import com.strickland.jeepdash.core.MapTiles;
import com.strickland.jeepdash.core.PadUs;
import com.strickland.jeepdash.core.Spot;
import com.strickland.jeepdash.core.GeoPoly;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapParts;
import com.strickland.jeepdash.core.MapPerf;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.NavTracker;
import com.strickland.jeepdash.core.RouteSegments;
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
 * Release 2 adds home-area presets, a satellite view (USGS imagery with roads and names on top), the public land overlay (PAD-US),
 * saved spots (long-press) and an offline search over the downloaded areas. Release 3 adds offline routing (BRouter; Car and Jeep 4WD
 * profiles), the green turn banner with spoken directions, "Route back the way I came" along this drive's recorded path, the routing
 * data download, and the drawing budget of core MapPerf. The route itself lives in {@link Nav}, which outlives this screen.
 */
final class MapPanel extends FrameLayout implements MapSurface.Events {
    interface Host {
        LinkService service();
        Activity activity();
    }

    private static final int TURN_GREEN = 0xf01b7a3d, TURN_EDGE = 0xff3ddc84, ROUTE_PURPLE = 0xffa855f7;
    private static final int PANEL = 0xe6101826, EDGE = 0xff263450, CHIP = 0xff1b2740, CHIP_ON = 0xff1f4e8c, ON_EDGE = 0xff5aa0ff, TEXT = 0xfff0f3fa,
            DIM = 0xff8d98ad, AMBER = 0xfff5a623, GOOD = 0xff3ddc84, BAD = 0xffff6b5e;
    private static final String P_THEME = "map_topo", P_TRAILS = "map_trails", P_METRIC = "map_metric", P_UP = "map_headingup", P_BACK = "map_wayback",
            P_LAT = "map_last_lat", P_LON = "map_last_lon", P_WIFI = "map_wifi_only", P_VIEW = "map_view", P_PUBLIC = "map_public",
            P_INDEX = "map_index_sig";
    private static final int REQ_CAMERA = 4471, REQ_GALLERY = 4472;
    private enum ViewMode { THEME, TOPO, SATELLITE }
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

    private ViewMode viewMode = ViewMode.THEME;
    private boolean publicLand = true;
    private final SpotStore spots;
    private final SearchDb searchDb;
    private boolean searchMode, indexing, indexError;
    private String indexNote = "";
    private int searchSeq;
    private LinearLayout resultsBox;
    private TextView searchStatus;
    private EditText searchInput;
    private List<MapSearch.Hit> results = new ArrayList<>();
    private MapSearch.Hit pin;
    private SpotForm form;
    private Uri cameraUri;
    private boolean withSat;
    private long satTiles;

    // navigation (the route itself is in Nav)
    private final Nav nav;
    private LinearLayout turnBanner;
    private TextView turnHead, turnText, navLeft, navStatus;
    private int navVersion = -1, navFrom = -1;
    private double navPushedAlong = -1e9;
    private String routeMsg = "";
    private static boolean voiceNoteShown;

    private boolean trails = true, headingUp = true, follow = true, showBack = true, downloadMode;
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
        try {
            viewMode = ViewMode.valueOf(prefs.getString(P_VIEW, prefs.getBoolean(P_THEME, false) ? "TOPO" : "THEME"));
        } catch (IllegalArgumentException e) {
            viewMode = ViewMode.THEME;
        }
        publicLand = prefs.getBoolean(P_PUBLIC, true);
        spots = new SpotStore(ctx);
        searchDb = new SearchDb(ctx);
        nav = Nav.get(ctx);
        trails = prefs.getBoolean(P_TRAILS, true);
        headingUp = prefs.getBoolean(P_UP, true);
        showBack = prefs.getBoolean(P_BACK, true);
        try {
            metric = SegmentColors.Metric.valueOf(prefs.getString(P_METRIC, "SPEED"));
        } catch (IllegalArgumentException e) {
            metric = SegmentColors.Metric.SPEED;
        }
        setBackgroundColor(0xff0e1320);
        // no fix and no remembered position yet: open on home, West Palm Beach
        double lat = prefs.contains(P_LAT) ? prefs.getFloat(P_LAT, 0) : MapPresets.HOME_LAT, lon = prefs.contains(P_LON) ? prefs.getFloat(P_LON, 0) : MapPresets.HOME_LON;
        surface = new MapSurface(ctx, false, lat, lon, prefs.contains(P_LAT) ? 13 : MapPresets.HOME_ZOOM);
        surface.setEvents(this);
        addView(surface, new LayoutParams(-1, -1));
        lasso = new LassoView(ctx);
        addView(lasso, new LayoutParams(-1, -1));
        offline = new OfflineAreas(ctx);
        offline.setWifiOnly(prefs.getBoolean(P_WIFI, true));
        offline.setListener(new OfflineAreas.Listener() {
            @Override public void onChanged() {
                checkIndex();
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
        applyView();
        reloadPublic();
        surface.setSpots(spots.list());
        offline.refresh();
        navVersion = -1;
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
        surface.setSpots(spots.list());
        reloadPublic();
        surface.setDrive(drive == null ? MapGeoJson.EMPTY : MapGeoJson.segments(drive, MapDrives.values(drive, metric), metric, MapPerf.SIMPLIFY_DRIVE_M));
        navVersion = -1;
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
                surface.center(lat, lon, headingUp ? lastBearing : Double.NaN, followZoom, haveCentered, force || !haveCentered);
                haveCentered = true;
            }
            if (now - lastSavedPos > 30000) { lastSavedPos = now; savePosition(); }
        } else {
            surface.clearMe();
        }

        // the way back dots
        TrailLog wb = s.wayBack();
        int n = wb.size();
        if (showBack && n != backCount && (force || backCount < 0 || now - lastBackPush > MapPerf.BACK_PUSH_MS)) {
            lastBackPush = now;
            backCount = n;
            List<TrailLog.Point> pts = wb.points();
            double[] la = new double[pts.size()], lo = new double[pts.size()];
            for (int i = 0; i < la.length; i++) { la[i] = pts.get(i).lat; lo[i] = pts.get(i).lon; }
            surface.setWayBack(MapGeoJson.line(la, lo, la.length, MapPerf.SIMPLIFY_BACK_M));      // thinned on the CPU first
        } else if (!showBack && backCount != -2) {
            backCount = -2;
            surface.setWayBack(MapGeoJson.EMPTY);
        }

        // the readout bar: only real readings, "--" otherwise
        Double mph = v.get("speed", now);
        Double gpsMph = v.get("gps_mph", now);
        if (mph == null) mph = gpsMph;
        // frame budget: the full rate only while the Jeep moves (or a finger is on the map), the low rate standing still
        surface.setMoving(mph != null && mph > MapPerf.STILL_MPH || gpsMph != null && gpsMph > MapPerf.STILL_MPH);
        syncNav();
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
        banner.setTranslationY(turnBanner.getVisibility() == VISIBLE ? turnBanner.getHeight() + px(8) : 0);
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
        left.addView(button("⌕  Search", this::toggleSearch), gap(8));
        left.addView(button("★  Spots", this::showSpots), gap(8));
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
        left.addView(button("↩  Route back", this::routeBack), gap(8));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(210), -2, Gravity.TOP | Gravity.START);
        lp.setMargins(px(12), px(12), 0, 0);
        addView(left, lp);
        refreshButtons();
    }

    private void refreshButtons() {
        followBtn.setText(!follow ? "◎  Follow (tap to re-center)" : headingUp ? "◎  Follow · heading up" : "◎  Follow · north up");
        followBtn.setTextColor(follow ? TEXT : AMBER);
        wayBtn.setText("↺  Way back " + (showBack ? "on" : "off"));
        if (recenter != null) recenter.setVisibility(!follow && !downloadMode ? VISIBLE : GONE);   // built later, in buildBottom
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
        if (searchMode) { rebuildSearch(); return; }
        rightCol.removeAllViews();
        View nc = navCard();
        if (nc != null) rightCol.addView(nc, gap(0));
        View pc = pinCard();
        if (pc != null) rightCol.addView(pc, gap(nc == null ? 0 : 10));
        viewCard = card();
        viewCard.addView(label("VIEW"));
        LinearLayout r1 = row();
        r1.addView(chip("Theme", viewMode == ViewMode.THEME, () -> setView(ViewMode.THEME)));
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(-2, -2);
        g.leftMargin = px(8);
        r1.addView(chip("Topo", viewMode == ViewMode.TOPO, () -> setView(ViewMode.TOPO)), g);
        LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(-2, -2);
        g2.leftMargin = px(8);
        r1.addView(chip("Satellite", viewMode == ViewMode.SATELLITE, () -> setView(ViewMode.SATELLITE)), g2);
        viewCard.addView(r1);
        if (viewMode == ViewMode.SATELLITE)
            viewCard.addView(text("Satellite: USGS imagery, public domain, US only. Roads, names and trails are drawn on top. Offline needs the satellite box ticked when the area is downloaded.", 12, DIM, false), gap(8));
        viewCard.addView(label("OVERLAYS"));
        LinearLayout r2 = row();
        r2.addView(chip("Trails & dirt", trails, () -> {
            trails = !trails;
            prefs.edit().putBoolean(P_TRAILS, trails).apply();
            surface.setHighlight(trails);
            rebuildView();
        }));
        LinearLayout.LayoutParams g3 = new LinearLayout.LayoutParams(-2, -2);
        g3.leftMargin = px(8);
        r2.addView(chip("Public land", publicLand, () -> {
            publicLand = !publicLand;
            prefs.edit().putBoolean(P_PUBLIC, publicLand).apply();
            surface.setPublicLand(publicLand);
            updateAttribution();
            rebuildView();
        }), g3);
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
        rightCol.addView(viewCard, gap(nc == null && pc == null ? 0 : 10));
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

        // the turn banner (green, as in the approved mockup): the next maneuver and how far, then the street
        turnBanner = new LinearLayout(ctx);
        turnBanner.setOrientation(LinearLayout.VERTICAL);
        turnBanner.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable tb = new GradientDrawable();
        tb.setColor(TURN_GREEN);
        tb.setCornerRadius(16 * dp);
        tb.setStroke(Math.round(2 * dp), TURN_EDGE);
        turnBanner.setBackground(tb);
        turnBanner.setPadding(px(22), px(8), px(22), px(10));
        turnHead = text("", 34, Color.WHITE, true);
        turnHead.setGravity(Gravity.CENTER);
        turnText = text("", 19, Color.WHITE, false);
        turnText.setGravity(Gravity.CENTER);
        turnBanner.addView(turnHead);
        turnBanner.addView(turnText);
        turnBanner.setVisibility(GONE);
        turnBanner.setOnClickListener(v -> showSteps());
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(px(520), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tl.topMargin = px(12);
        addView(turnBanner, tl);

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

    private void setView(ViewMode m) {
        viewMode = m;
        prefs.edit().putString(P_VIEW, m.name()).apply();
        applyView();
        rebuildView();
    }

    /** The map look that goes with the dash's current look (Holo, XP, 80s, or the dark default). */
    private MapStyle.Theme lookTheme() {
        String[] looks = HoloFace.looks(Catalog.vehicle());
        return MapStyle.forLook(prefs.getString(Catalog.vehicle().key("look"), looks[0]));
    }

    private void applyView() {
        surface.setTheme(viewMode == ViewMode.SATELLITE ? MapStyle.Theme.SATELLITE : viewMode == ViewMode.TOPO ? MapStyle.Theme.TOPO : lookTheme());
        surface.setHighlight(trails);
        surface.setPublicLand(publicLand);
        updateAttribution();
    }

    private void updateAttribution() {
        String t = viewMode == ViewMode.SATELLITE ? MapLimits.SAT_ATTRIBUTION + " · " + MapLimits.ATTRIBUTION : MapLimits.ATTRIBUTION + " · " + MapLimits.DEM_ATTRIBUTION;
        if (publicLand) t += " · " + PadUs.ATTRIBUTION;
        if (nav.active() && nav.route().kind != NavRoute.Kind.BACK) t += " · Routing: BRouter";
        attribution.setText(t);
    }

    // ---------------- navigation ----------------

    /** Routes from the Jeep's position to a place. It needs a position to start from (the last fix will do). */
    private void startRoute(double lat, double lon, String name, NavRoute.Kind kind) {
        if (Double.isNaN(lastLat)) {
            Toast.makeText(ctx, "The route starts where the Jeep is: waiting for the first GPS fix.", Toast.LENGTH_LONG).show();
            return;
        }
        if (downloadMode) leaveDownload();
        nav.routeTo(lastLat, lastLon, haveFix ? lastBearing : Double.NaN, lat, lon, name, kind);
        follow = true;
        haveCentered = false;
        refreshButtons();
        update(true);
    }

    private void routeBack() {
        if (downloadMode) leaveDownload();
        if (nav.routeBack()) {
            follow = true;
            haveCentered = false;
            refreshButtons();
        }
        update(true);
    }

    /** Twice a second: the route line when the route changed or the Jeep got on, the banner, what is left. */
    private void syncNav() {
        boolean changed = nav.version() != navVersion;
        NavRoute r = nav.route();
        NavTracker t = nav.tracker();
        if (changed) {
            navVersion = nav.version();
            navFrom = -1;
            navPushedAlong = -1e9;
            if (r == null) surface.setRoute(MapGeoJson.EMPTY);
            updateAttribution();
            if (!downloadMode) rebuildView();
            String note = nav.voiceNote();
            if (r != null && !note.isEmpty() && !voiceNoteShown) {
                voiceNoteShown = true;                      // said once
                Toast.makeText(ctx, note, Toast.LENGTH_LONG).show();
            }
        }
        if (r == null) {
            turnBanner.setVisibility(GONE);
            if (navStatus != null) navStatus.setText(statusLine());
            return;
        }
        // the purple line: all of it at first, then from where the Jeep is, re-sent only every MapPerf.ROUTE_PUSH_M of progress
        int from = t != null && t.matched() ? t.segment() : 0;
        double along = t != null && t.matched() ? t.alongM() : 0;
        if (navFrom < 0 || along - navPushedAlong >= MapPerf.ROUTE_PUSH_M && from != navFrom) {
            navFrom = from;
            navPushedAlong = along;
            surface.setRoute(MapGeoJson.route(r, from, MapPerf.SIMPLIFY_ROUTE_M));
        }
        String head = nav.bannerHead(), body = nav.bannerText();
        if (!head.contentEquals(turnHead.getText())) turnHead.setText(head);
        if (!body.contentEquals(turnText.getText())) turnText.setText(body);
        turnBanner.setVisibility(VISIBLE);
        if (navLeft != null) {
            String left = nav.remainingText();
            if (!left.contentEquals(navLeft.getText())) navLeft.setText(left);
        }
        if (navStatus != null) {
            String st = statusLine();
            if (!st.contentEquals(navStatus.getText())) { navStatus.setText(st); navStatus.setVisibility(st.isEmpty() ? GONE : VISIBLE); }
        }
    }

    private String statusLine() {
        String s = nav.status();
        if (!routeMsg.isEmpty()) s = s.isEmpty() ? routeMsg : s + "\n" + routeMsg;
        return s;
    }

    /** The ROUTE card at the top of the right panel: where to, what is left, Steps, Mute, End. Null when there is nothing to show. */
    private View navCard() {
        navLeft = null;
        navStatus = null;
        final NavRoute r = nav.route();
        if (r == null && !nav.busy() && nav.status().isEmpty() && routeMsg.isEmpty()) return null;
        LinearLayout c = card();
        c.addView(label("ROUTE"));
        if (r != null) {
            TextView to = text(r.kind == NavRoute.Kind.BACK ? "Back the way I came" : r.destName.isEmpty() ? "To the pin" : "To " + r.destName, 16, TEXT, true);
            c.addView(to);
            TextView info = text(nav.routeInfo(), 13, ROUTE_PURPLE, false);
            c.addView(info, gap(2));
            navLeft = text(nav.remainingText(), 15, TEXT, false);
            c.addView(navLeft, gap(4));
        }
        navStatus = text(statusLine(), 13, AMBER, false);
        navStatus.setVisibility(statusLine().isEmpty() ? GONE : VISIBLE);
        c.addView(navStatus, gap(4));
        LinearLayout b = row();
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(-2, -2);
        g.leftMargin = px(8);
        if (r != null) {
            b.addView(button("Steps", this::showSteps));
            b.addView(button(nav.muted() ? "Voice off" : "Voice on", () -> { nav.setMuted(!nav.muted()); rebuildView(); }), g);
            LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(-2, -2);
            g2.leftMargin = px(8);
            b.addView(button("End", () -> { nav.stop(); syncNav(); }), g2);
        } else {
            final List<String> need = neededRouting();
            if (nav.status().contains("Routing data") && !RouteData.downloading() && !need.isEmpty())
                b.addView(button("Get routing data", () -> fetchRouting(need)));
            if (nav.busy()) b.addView(button("Cancel", () -> { nav.stop(); syncNav(); }));
            else b.addView(button("OK", () -> { routeMsg = ""; nav.clearStatus(); syncNav(); rebuildView(); }), b.getChildCount() == 0 ? new LinearLayout.LayoutParams(-2, -2) : g);
        }
        c.addView(b, gap(8));
        return c;
    }

    /** The routing files not on the tablet yet for: the drawn area (or, with none drawn, the home presets) and the square the Jeep is in. */
    private List<String> neededRouting() {
        List<String> need = new ArrayList<>();
        if (shape != null) need.addAll(RouteData.missing(ctx, shape.minLat(), shape.minLon(), shape.maxLat(), shape.maxLon()));
        else for (MapPresets.Preset pr : MapPresets.all()) for (String n : RouteData.missing(ctx, pr.south, pr.west, pr.north, pr.east)) if (!need.contains(n)) need.add(n);
        if (!Double.isNaN(lastLat)) {
            String here = RouteSegments.name(lastLat, lastLon);
            if (!RouteData.has(ctx, here) && !need.contains(here)) need.add(here);
        }
        return need;
    }

    /** Every step of the route, with the distance from its start. */
    private void showSteps() {
        NavRoute r = nav.route();
        if (r == null) return;
        NavTracker t = nav.tracker();
        int nextIdx = t == null ? 0 : t.nextIndex();
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(px(14), px(6), px(14), px(6));
        if (!nav.voiceNote().isEmpty()) list.addView(text(nav.voiceNote(), 12, Color.DKGRAY, false));
        for (int i = 0; i < r.steps.size(); i++) {
            NavRoute.Step st = r.steps.get(i);
            TextView row = text(st.turn.arrow + "  " + st.text(), 16, i < nextIdx ? Color.GRAY : Color.BLACK, i == nextIdx);
            row.setPadding(0, px(8), 0, 0);
            list.addView(row);
            list.addView(text("at " + MapSearch.distanceText(st.atM) + (i == nextIdx && t != null && t.matched() ? "  ·  in " + MapSearch.distanceText(t.toNextM()) : ""), 12, Color.GRAY, false));
        }
        ScrollView sv = new ScrollView(ctx);
        sv.addView(list);
        new AlertDialog.Builder(ctx).setTitle(nav.routeInfo()).setView(sv).setPositiveButton("Close", null).show();
    }

    // ---------------- routing data (BRouter segment files) ----------------

    /** The ROUTING DATA card of the download panel: what is on the tablet, what this area needs, and the button that fetches it. */
    private View routingCard() {
        LinearLayout c = card();
        c.addView(label("ROUTING DATA (FOR ROUTE HERE)"));
        java.util.List<java.io.File> have = RouteData.files(ctx);
        if (have.isEmpty()) c.addView(text("None on the tablet yet. Routes are worked out on the tablet from these files, with no connection.", 13, DIM, false));
        for (java.io.File f : have) c.addView(sizeLine("✓ " + f.getName().replace(RouteSegments.SUFFIX, ""), OfflineAreas.sizeText(f.length())), gap(2));
        final List<String> need = neededRouting();
        if (!routeMsg.isEmpty()) c.addView(text(routeMsg, 13, AMBER, false), gap(6));
        if (RouteData.downloading()) {
            c.addView(button("Stop the routing download", RouteData::cancel), gap(8));
        } else if (!need.isEmpty()) {
            c.addView(text((shape != null ? "This area" : "The home area (Delray Beach to Jupiter, Port St. Lucie)") + " needs " + android.text.TextUtils.join(", ", need)
                    + ". Each file is one 5 by 5 degree square of roads and trails (a few hundred MB), fetched once from brouter.de.", 12, DIM, false), gap(6));
            c.addView(button("Get routing data (" + need.size() + " file" + (need.size() > 1 ? "s" : "") + ")", () -> fetchRouting(need)), gap(8));
        } else if (!have.isEmpty()) {
            c.addView(text("Everything " + (shape != null ? "this area" : "the home area") + " needs is on the tablet.", 12, GOOD, false), gap(6));
        }
        if (!have.isEmpty() && !RouteData.downloading())
            c.addView(button("Delete routing data", () -> new AlertDialog.Builder(ctx).setTitle("Delete the routing data?")
                    .setMessage("Frees " + OfflineAreas.sizeText(RouteData.bytes(ctx)) + ". Route here stops working until it is fetched again; the map and the way back are not affected.")
                    .setPositiveButton("Delete", (d, w) -> { RouteData.deleteAll(ctx); routeMsg = ""; if (downloadMode) rebuildDownload(); }).setNegativeButton("Keep", null).show()), gap(8));
        c.addView(text(RouteSegments.ATTRIBUTION, 11, DIM, false), gap(8));
        return c;
    }

    private long lastRouteMsgAt;

    /** Fetches routing segment files on a background thread, with the Wi-Fi rule of the map downloads. */
    private void fetchRouting(final List<String> names) {
        if (names == null || names.isEmpty() || RouteData.downloading()) return;
        if (names.size() > RouteSegments.MAX_FILES) {
            routeMsg = "That area spans " + names.size() + " routing files: draw a smaller one.";
            if (downloadMode) rebuildDownload();
            return;
        }
        final boolean wifiOnly = prefs.getBoolean(P_WIFI, true);
        final List<String> mine = new ArrayList<>(names);
        routeMsg = "Routing data: starting...";
        if (downloadMode) rebuildDownload(); else rebuildView();
        new Thread(() -> {
            final String err = RouteData.download(ctx, mine, wifiOnly, (name, done, total) -> main.post(() -> {
                routeMsg = "Routing data " + name + ": " + OfflineAreas.sizeText(done) + (total > 0 ? " of " + OfflineAreas.sizeText(total) + String.format(Locale.US, " (%.0f%%)", done * 100.0 / total) : "");
                long now = android.os.SystemClock.elapsedRealtime();
                if (downloadMode && now - lastRouteMsgAt > 1000) { lastRouteMsgAt = now; rebuildDownload(); }
            }));
            main.post(() -> {
                routeMsg = err == null ? "Routing data saved: Route here now works with no connection." : err;
                if (!started) return;
                if (downloadMode) rebuildDownload(); else rebuildView();
            });
        }, "map-routing-data").start();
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
        surface.setDrive(MapGeoJson.segments(drive, MapDrives.values(drive, metric), metric, MapPerf.SIMPLIFY_DRIVE_M));
    }

    // ---------------- download ----------------

    private void toggleDownload() {
        if (downloadMode) { leaveDownload(); return; }
        searchMode = false;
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
        areaName = "";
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
        planShape(rectangleMode ? raw : raw.simplify(Math.max(15, surface.metersPerPixel() * 5)));
    }

    /** A preset box: the same part splitting as a drawn area. */
    private void usePreset(MapPresets.Preset pr) {
        lasso.end();
        areaName = pr.name;
        planShape(pr.poly());
        surface.fit(pr.south, pr.west, pr.north, pr.east, px(70));
    }

    private void planShape(GeoPoly poly) {
        shape = poly;
        lasso.end();
        planning = true;
        final GeoPoly mine = shape;
        List<GeoPoly> one = new ArrayList<>();
        one.add(mine);
        surface.setArea(MapGeoJson.polygons(one, 0));
        rebuildDownload();
        new Thread(() -> {
            final MapParts.Plan p = MapParts.plan(mine);
            long st = 0;
            if (!p.tooBig) for (MapParts.Part q : p.parts) st += MapTiles.tiles(q.poly, 0, MapLimits.SAT_MAX_ZOOM);
            final long satCount = st;
            main.post(() -> {
                if (shape != mine) return;
                plan = p;
                satTiles = satCount;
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
        dlCard.addView(label("PRESETS"));
        LinearLayout pres = row();
        for (final MapPresets.Preset pr : MapPresets.all()) {
            LinearLayout.LayoutParams pg = new LinearLayout.LayoutParams(-2, -2);
            pg.rightMargin = px(8);
            pg.bottomMargin = px(6);
            pres.addView(chip(pr.name, shape != null && pr.name.equals(areaName), () -> { usePreset(pr); rebuildDownload(); }), pg);
        }
        HorizontalScrollView presScroll = new HorizontalScrollView(ctx);
        presScroll.setHorizontalScrollBarEnabled(false);
        presScroll.addView(pres);
        dlCard.addView(presScroll);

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
                dlCard.addView(sizeLine("✓ Public land (USGS PAD-US)", "small"), gap(2));
                double satMb = satTiles * MapLimits.SAT_TILE_KB / 1024.0;
                CheckBox sat = new CheckBox(ctx);
                sat.setText(String.format(Locale.US, "Satellite imagery (USGS, US only): about %s", satMb >= 1024 ? String.format(Locale.US, "%.1f GB", satMb / 1024) : Math.round(satMb) + " MB"));
                sat.setTextColor(TEXT);
                sat.setTextSize(14);
                sat.setChecked(withSat);
                sat.setOnCheckedChangeListener((bv, on) -> withSat = on);
                dlCard.addView(sat, gap(2));
                dlCard.addView(text(String.format(Locale.US, "Imagery is off unless ticked. %,d tiles to zoom %d, fetched on Wi-Fi at a gentle pace (3 at a time) from a free government service.",
                        satTiles, MapLimits.SAT_MAX_ZOOM), 12, DIM, false), gap(2));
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
        rightCol.addView(routingCard(), gap(10));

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
            final List<OfflineAreas.Row> same = new ArrayList<>();
            for (OfflineAreas.Area a : offline.areas()) if (a.id.equals(areaId)) for (OfflineAreas.Row r : a.allRows()) if (r.part == cur.part && !r.complete) same.add(r);
            return button(cur.active ? String.format(Locale.US, "Part %d of %d: %.0f%%  (tap to pause)", startedParts, total, pct)
                    : String.format(Locale.US, "Part %d of %d paused at %.0f%%  (tap to resume)", startedParts, total, pct), () -> {
                for (OfflineAreas.Row r : same) {
                    if (cur.active) { if (r.active) offline.pause(r); }
                    else offline.resume(r);
                }
            });
        }
        TextView b = button("Start part " + (next + 1) + " of " + total, () -> {
            dlMessage = "";
            String why = offline.blocker();
            offline.startPart(areaId, areaName.isEmpty() ? "Area" : areaName, next + 1, total, plan.parts.get(next), withSat);
            if (why == null && next == 0) {
                fetchPublic(areaId, shape.minLat(), shape.minLon(), shape.maxLat(), shape.maxLon());
                // the routing data for the squares this area touches comes with the area's first part
                fetchRouting(RouteData.missing(ctx, shape.minLat(), shape.minLon(), shape.maxLat(), shape.maxLon()));
            }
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
        TextView name = text(a.name + (a.expectedParts() > 1 ? " · " + a.completeParts() + " of " + a.expectedParts() + " parts" : "")
                + (a.hasSat() ? " · satellite" + (a.completeSat() < a.sat.size() ? " " + a.completeSat() + "/" + a.sat.size() : "") : "")
                + (PublicLand.has(ctx, a.id) ? " · public land" : ""), 14, TEXT, false);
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
        for (OfflineAreas.Row r : a.allRows()) if (!r.complete) items.add((r.active ? "Pause " : "Resume ") + (r.sat() ? "satellite " : "") + "part " + r.part);
        items.add("Fetch public land again");
        items.add("Rebuild search index");
        items.add("Delete");
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(ctx).setTitle(a.name + " · " + OfflineAreas.sizeText(a.bytes())).setItems(arr, (d, which) -> {
            String s = arr[which];
            if (s.startsWith("View")) {
                double[] b = OfflineAreas.bounds(a);
                if (b != null) { leaveDownload(); follow = false; refreshButtons(); surface.fit(b[1], b[0], b[3], b[2], px(60)); }
            } else if (s.startsWith("Update")) {
                for (OfflineAreas.Row r : a.allRows()) offline.update(r);
                double[] bb = OfflineAreas.bounds(a);
                if (bb != null) fetchPublic(a.id, bb[1], bb[0], bb[3], bb[2]);
            } else if (s.startsWith("Fetch public")) {
                double[] bb = OfflineAreas.bounds(a);
                if (bb != null) fetchPublic(a.id, bb[1], bb[0], bb[3], bb[2]);
            } else if (s.startsWith("Rebuild search")) {
                prefs.edit().remove(P_INDEX).putString(P_INDEX, "x").apply();
                checkIndex();
            } else if (s.startsWith("Pause")) {
                String want = s.substring(6);
                for (OfflineAreas.Row r : a.allRows()) if (r.active && want.equals((r.sat() ? "satellite " : "") + "part " + r.part)) offline.pause(r);
            } else if (s.startsWith("Resume")) {
                String want = s.substring(7);
                for (OfflineAreas.Row r : a.allRows()) if (!r.complete && !r.active && want.equals((r.sat() ? "satellite " : "") + "part " + r.part)) { offline.resume(r); break; }
            } else {
                new AlertDialog.Builder(ctx).setTitle("Delete " + a.name + "?").setMessage("Frees " + OfflineAreas.sizeText(a.bytes()) + ". The map still works online.")
                        .setPositiveButton("Delete", (dd, w) -> { offline.delete(a); PublicLand.delete(ctx, a.id); reloadPublic(); }).setNegativeButton("Keep", null).show();
            }
        }).setNegativeButton("Close", null).show();
    }

    // ---------------- public land (PAD-US) ----------------

    /** Fetches this area's public land polygons on a background thread (needs a network once), stores them, and redraws the overlay. */
    private void fetchPublic(final String id, final double south, final double west, final double north, final double east) {
        dlMessage = "Fetching public land...";
        if (downloadMode) rebuildDownload();
        new Thread(() -> {
            final String err = PublicLand.fetch(ctx, id, south, west, north, east, t -> main.post(() -> { dlMessage = t; if (downloadMode) rebuildDownload(); }));
            main.post(() -> {
                dlMessage = err == null ? "Public land saved for offline use." : "Public land: " + err + ". The map itself is not affected; use Fetch public land again in the area's menu.";
                if (downloadMode) rebuildDownload();
                reloadPublic();
            });
        }, "map-public").start();
    }

    private void reloadPublic() {
        new Thread(() -> {
            final String g = PublicLand.merged(ctx);
            main.post(() -> surface.setPublicData(g));
        }, "map-public-load").start();
    }

    // ---------------- touches on the map ----------------

    @Override public void onLongPress(double lat, double lon) {
        if (downloadMode || lasso.getVisibility() == VISIBLE) return;
        final String[] items = {"Save a spot here", "Route here (Car)", "Route here (Jeep 4WD)"};
        new AlertDialog.Builder(ctx).setTitle(String.format(Locale.US, "%.5f, %.5f", lat, lon)).setItems(items, (d, which) -> {
            if (which == 0) spotForm(spots.create(lat, lon), true);
            else startRoute(lat, lon, "the dropped pin", which == 1 ? NavRoute.Kind.CAR : NavRoute.Kind.JEEP);
        }).setNegativeButton("Close", null).show();
    }

    @Override public void onMapTap(double lat, double lon, PointF screen) {
        if (downloadMode || lasso.getVisibility() == VISIBLE) return;
        java.util.Map<String, String> sp = surface.featureAt(screen, px(22), new String[]{"id"}, "spot-circle");
        if (sp != null && sp.get("id") != null) {
            Spot s = spots.find(sp.get("id"));
            if (s != null) { spotMenu(s); return; }
        }
        if (publicLand) {
            java.util.Map<String, String> pl = surface.featureAt(screen, 1, new String[]{"Unit_Nm", "Mang_Name", "Pub_Access", "Des_Tp"}, "pub-fill");
            if (pl != null) {
                String more = pl.get("Des_Tp") == null ? "" : "\nType: " + pl.get("Des_Tp");
                new AlertDialog.Builder(ctx).setTitle("Public land").setMessage(PadUs.describe(pl.get("Unit_Nm"), pl.get("Mang_Name"), pl.get("Pub_Access")) + more
                        + "\n\nSource: USGS PAD-US. Check posted signs and the manager's rules before you go.").setPositiveButton("Close", null).show();
            }
        }
    }

    // ---------------- search ----------------

    private void toggleSearch() {
        if (downloadMode) leaveDownload();
        searchMode = !searchMode;
        rebuildView();
        if (searchMode && searchInput != null) {
            searchInput.requestFocus();
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(searchInput, 0);
        }
    }

    private void rebuildSearch() {
        rightCol.removeAllViews();
        View nc = navCard();
        if (nc != null) rightCol.addView(nc, gap(0));
        View pc = pinCard();
        if (pc != null) rightCol.addView(pc, gap(nc == null ? 0 : 10));
        LinearLayout c = card();
        c.addView(label("SEARCH (WORKS OFFLINE)"));
        final EditText in = new EditText(ctx);
        in.setHint("Street, place, gas, address");
        in.setTextColor(TEXT);
        in.setHintTextColor(DIM);
        in.setSingleLine(true);
        in.setInputType(InputType.TYPE_CLASS_TEXT);
        in.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        if (searchInput != null) in.setText(searchInput.getText());
        searchInput = in;
        final Runnable[] pending = new Runnable[1];
        in.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence x, int a, int b, int d) {
                if (pending[0] != null) main.removeCallbacks(pending[0]);
                pending[0] = MapPanel.this::runSearch;
                main.postDelayed(pending[0], 250);
            }
            @Override public void afterTextChanged(android.text.Editable x) { }
        });
        c.addView(in, gap(4));
        searchStatus = text("", 12, DIM, false);
        c.addView(searchStatus, gap(4));
        resultsBox = new LinearLayout(ctx);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(resultsBox, gap(4));
        c.addView(button("Close search", this::toggleSearch), gap(8));
        rightCol.addView(c, gap(pc == null && nc == null ? 0 : 10));
        renderResults();
    }

    private void runSearch() {
        if (!searchMode || searchInput == null) return;
        final String typed = searchInput.getText().toString();
        final int mine = ++searchSeq;
        double la, lo;
        if (haveFix) { la = lastLat; lo = lastLon; }
        else {
            LatLng ll = surface.centerPoint();
            la = ll == null ? MapPresets.HOME_LAT : ll.getLatitude();
            lo = ll == null ? MapPresets.HOME_LON : ll.getLongitude();
        }
        final double fla = la, flo = lo;
        new Thread(() -> {
            final List<MapSearch.Hit> hits = searchDb.query(typed, fla, flo);
            main.post(() -> {
                if (mine != searchSeq) return;
                hits.addAll(MapSearch.spotHits(spots.list(), typed));
                results = MapSearch.rank(hits, fla, flo, 40);
                renderResults();
            });
        }, "map-search").start();
    }

    private void renderResults() {
        if (resultsBox == null || searchStatus == null) return;
        resultsBox.removeAllViews();
        String typed = searchInput == null ? "" : searchInput.getText().toString();
        boolean ready = searchDb.ready();
        if (indexing) searchStatus.setText(indexNote);
        else if (indexError) searchStatus.setText(indexNote);
        else if (!ready && spots.list().isEmpty()) searchStatus.setText("Nothing to search yet. Download an area (Download area) and the search is built from it.");
        else if (MapSearch.match(typed) == null) searchStatus.setText(ready ? "Type a street, a place, a store, \"gas\" or an address like 123 Main." : "Saved spots can be searched; download an area to search streets and places.");
        else searchStatus.setText(results.isEmpty() ? "No match in the downloaded areas or your saved spots." : results.size() + " found, nearest first");
        if (MapSearch.match(typed) == null) return;
        for (final MapSearch.Hit h : results) {
            LinearLayout r = new LinearLayout(ctx);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(0, px(6), 0, px(6));
            r.addView(text((h.saved ? "★ " : "") + h.name, 15, TEXT, false));
            r.addView(text(kindText(h) + " · " + MapSearch.distanceText(h.distM), 12, DIM, false));
            r.setOnClickListener(v -> pickResult(h));
            resultsBox.addView(r);
        }
    }

    private static String kindText(MapSearch.Hit h) {
        switch (h.kind) {
            case "street": return "street";
            case "address": return "address";
            case "poi": return h.cls == null ? "place of interest" : h.cls.replace('_', ' ');
            case "spot": return "saved spot";
            default: return h.kind;
        }
    }

    private void pickResult(MapSearch.Hit h) {
        follow = false;
        pin = h;
        surface.setPin(h.lat, h.lon, h.name);
        surface.goTo(h.lat, h.lon, h.kind.equals("street") || h.kind.equals("place") ? 15.5 : 17.5);
        refreshButtons();
        if (searchInput != null) {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        rebuildView();
    }

    /** The dropped pin with Save spot (or Edit, when it is a saved spot), or null when there is no pin. */
    private View pinCard() {
        if (pin == null) return null;
        LinearLayout c = card();
        c.addView(label("PIN"));
        c.addView(text(pin.name, 16, TEXT, true));
        c.addView(text(String.format(Locale.US, "%.5f, %.5f", pin.lat, pin.lon), 12, DIM, false), gap(2));
        LinearLayout r = row();
        final MapSearch.Hit h = pin;
        r.addView(button(h.saved ? "Edit spot" : "Save spot", () -> {
            if (h.saved && h.spotId != null && spots.find(h.spotId) != null) spotForm(spots.find(h.spotId), false);
            else {
                Spot s = spots.create(h.lat, h.lon);
                s.name = h.name;
                spotForm(s, true);
            }
        }));
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(-2, -2);
        g.leftMargin = px(8);
        r.addView(button("Clear pin", () -> { pin = null; surface.clearPin(); rebuildView(); }), g);
        c.addView(r, gap(8));
        LinearLayout r2 = row();
        r2.addView(button("Route: Car", () -> startRoute(h.lat, h.lon, h.name, NavRoute.Kind.CAR)));
        LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(-2, -2);
        g2.leftMargin = px(8);
        r2.addView(button("Route: Jeep 4WD", () -> startRoute(h.lat, h.lon, h.name, NavRoute.Kind.JEEP)), g2);
        c.addView(r2, gap(8));
        return c;
    }

    /** Rebuilds the search index when the set of finished downloads changed (from the tiles MapLibre stored; nothing is downloaded again). */
    private void checkIndex() {
        if (indexing) return;
        StringBuilder sb = new StringBuilder();
        for (OfflineAreas.Area a : offline.areas()) for (OfflineAreas.Row r : a.parts) if (r.complete) sb.append(r.region.getId()).append(',');
        final String sig = sb.toString();
        if (sig.equals(prefs.getString(P_INDEX, ""))) return;
        indexing = true;
        indexError = false;
        indexNote = "Building the search index from the downloaded map...";
        if (searchMode) renderResults();
        new Thread(() -> {
            final String err = searchDb.rebuild((done, total) -> main.post(() -> {
                indexNote = "Building the search index: " + done + " of " + total + " map tiles";
                if (searchMode) renderResults();
            }));
            main.post(() -> {
                indexing = false;
                if (err == null) {
                    prefs.edit().putString(P_INDEX, sig).apply();
                } else {
                    indexError = true;
                    indexNote = err + " (open the area's menu and pick Rebuild search index to try again)";
                    if (err.toLowerCase(Locale.US).contains("lock") && started) {
                        indexError = false;
                        main.postDelayed(this::checkIndex, 8000);     // MapLibre is still writing: try again shortly
                    } else {
                        prefs.edit().putString(P_INDEX, sig).apply();
                    }
                }
                if (searchMode) { renderResults(); runSearch(); }
                else if (started) checkIndex();
            });
        }, "map-index").start();
    }

    // ---------------- saved spots ----------------

    /** What the spot form edits, so a photo coming back from the camera or gallery can land in it. */
    private final class SpotForm {
        final Spot spot;
        final boolean isNew;
        String photo;
        Spot.Category cat;
        TextView photoText;
        ImageView thumb;
        SpotForm(Spot s, boolean isNew) { spot = s; this.isNew = isNew; photo = s.photo; cat = s.category; }

        void showPhoto() {
            photoText.setText(photo == null ? "No photo" : "Photo saved with this spot");
            if (photo == null) { thumb.setImageDrawable(null); return; }
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = 8;
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(spots.photoFile(photo).getPath(), o);
                thumb.setImageBitmap(b);
            } catch (RuntimeException e) {
                thumb.setImageDrawable(null);
            }
        }
    }

    private void spotForm(final Spot s, final boolean isNew) {
        final SpotForm f = new SpotForm(s, isNew);
        form = f;
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(18), px(8), px(18), px(4));
        TextView where = text(String.format(Locale.US, "%.5f, %.5f", s.lat, s.lon), 13, Color.GRAY, false);
        box.addView(where);
        final EditText name = new EditText(ctx);
        name.setHint("Name");
        name.setSingleLine(true);
        name.setText(s.name == null ? "" : s.name);
        box.addView(name);
        final EditText note = new EditText(ctx);
        note.setHint("Note (gate code, what is here...)");
        note.setMinLines(2);
        note.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        note.setText(s.note == null ? "" : s.note);
        box.addView(note);
        TextView catLabel = text("Category", 13, Color.GRAY, false);
        catLabel.setPadding(0, px(10), 0, px(4));
        box.addView(catLabel);
        final TextView[] chips = new TextView[Spot.Category.values().length];
        LinearLayout catRow = row();
        for (int i = 0; i < chips.length; i++) {
            final Spot.Category c = Spot.Category.values()[i];
            final int idx = i;
            chips[i] = text(c.label, 14, Color.BLACK, false);
            chips[i].setPadding(px(12), px(8), px(12), px(8));
            chips[i].setOnClickListener(v -> { f.cat = c; paintCats(chips, f.cat); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = px(6);
            catRow.addView(chips[idx], lp);
        }
        paintCats(chips, f.cat);
        HorizontalScrollView hs = new HorizontalScrollView(ctx);
        hs.addView(catRow);
        box.addView(hs);
        f.photoText = text("", 13, Color.GRAY, false);
        f.photoText.setPadding(0, px(10), 0, px(4));
        box.addView(f.photoText);
        f.thumb = new ImageView(ctx);
        f.thumb.setAdjustViewBounds(true);
        f.thumb.setMaxHeight(px(140));
        box.addView(f.thumb, new LinearLayout.LayoutParams(px(200), -2));
        LinearLayout pr = row();
        TextView cam = button("Camera", this::takePhoto), gal = button("Gallery", this::pickPhoto), none = button("Remove photo", () -> { f.photo = null; f.showPhoto(); });
        for (TextView b : new TextView[]{cam, gal, none}) {
            b.setTextColor(Color.BLACK);
            b.setBackgroundColor(0xffe6e8ee);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = px(6);
            pr.addView(b, lp);
        }
        box.addView(pr, gap(6));
        f.showPhoto();
        ScrollView sv = new ScrollView(ctx);
        sv.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(ctx).setTitle(isNew ? "Save spot" : "Edit spot").setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    s.name = name.getText().toString().trim();
                    s.note = note.getText().toString().trim();
                    s.category = f.cat;
                    if (s.photo != null && !s.photo.equals(f.photo)) //noinspection ResultOfMethodCallIgnored
                        spots.photoFile(s.photo).delete();
                    s.photo = f.photo;
                    if (!spots.put(s)) Toast.makeText(ctx, "Could not save the spot (is the tablet full?).", Toast.LENGTH_LONG).show();
                    surface.setSpots(spots.list());
                    if (pin != null && Math.abs(pin.lat - s.lat) < 1e-7 && Math.abs(pin.lon - s.lon) < 1e-7) { pin = null; surface.clearPin(); }
                    form = null;
                    rebuildView();
                })
                .setNegativeButton("Cancel", (d, w) -> {
                    if (f.photo != null && !f.photo.equals(s.photo)) //noinspection ResultOfMethodCallIgnored
                        spots.photoFile(f.photo).delete();       // a photo taken for a spot that was not saved
                    form = null;
                });
        if (!isNew) b.setNeutralButton("Delete", (d, w) -> confirmDelete(s));
        b.show();
    }

    private void paintCats(TextView[] chips, Spot.Category on) {
        for (int i = 0; i < chips.length; i++) {
            boolean sel = Spot.Category.values()[i] == on;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(sel ? Color.parseColor(on.color) : 0xffe6e8ee);
            bg.setCornerRadius(18 * dp);
            chips[i].setBackground(bg);
        }
    }

    private void confirmDelete(final Spot s) {
        new AlertDialog.Builder(ctx).setTitle("Delete " + s.title() + "?").setMessage("This removes the spot and its photo from the tablet.")
                .setPositiveButton("Delete", (d, w) -> {
                    spots.delete(s);
                    surface.setSpots(spots.list());
                    rebuildView();
                }).setNegativeButton("Keep", null).show();
    }

    private void spotMenu(final Spot s) {
        // (a dialog shows either a message or a list, so the note goes into the title line)
        final String[] items = {"Go to", "Route here (Car)", "Route here (Jeep 4WD)", "Edit", "Delete"};
        new AlertDialog.Builder(ctx).setTitle(s.title() + " · " + s.category.label + (s.note == null || s.note.isEmpty() ? "" : " · " + s.note))
                .setItems(items, (d, which) -> {
                    if (which == 0) goToSpot(s);
                    else if (which == 1) startRoute(s.lat, s.lon, s.title(), NavRoute.Kind.CAR);
                    else if (which == 2) startRoute(s.lat, s.lon, s.title(), NavRoute.Kind.JEEP);
                    else if (which == 3) spotForm(s, false);
                    else confirmDelete(s);
                }).setNegativeButton("Close", null).show();
    }

    private void goToSpot(Spot s) {
        follow = false;
        refreshButtons();
        surface.goTo(s.lat, s.lon, 17);
    }

    private void showSpots() {
        if (spots.list().isEmpty()) {
            new AlertDialog.Builder(ctx).setTitle("Saved spots").setMessage("No saved spots yet. Long-press the map where you want one, or search for a place and tap Save spot. "
                    + "Spots are kept on the tablet and work with no connection.").setPositiveButton("Close", null).show();
            return;
        }
        double la = haveFix ? lastLat : MapPresets.HOME_LAT, lo = haveFix ? lastLon : MapPresets.HOME_LON;
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(px(12), px(4), px(12), px(4));
        final AlertDialog[] dlg = new AlertDialog[1];
        List<Spot> sorted = new ArrayList<>(spots.list());
        final double fla = la, flo = lo;
        java.util.Collections.sort(sorted, (x, y) -> Double.compare(MapSearch.distanceM(fla, flo, x.lat, x.lon), MapSearch.distanceM(fla, flo, y.lat, y.lon)));
        for (final Spot s : sorted) {
            LinearLayout r = new LinearLayout(ctx);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(px(8), px(8), px(8), px(8));
            r.addView(text(s.title(), 16, Color.BLACK, true));
            r.addView(text(s.category.label + " · " + MapSearch.distanceText(MapSearch.distanceM(fla, flo, s.lat, s.lon)) + (s.photo != null ? " · photo" : ""), 12, Color.GRAY, false));
            if (s.note != null && !s.note.isEmpty()) r.addView(text(s.note, 13, Color.DKGRAY, false));
            r.setOnClickListener(v -> { dlg[0].dismiss(); spotMenu(s); });
            list.addView(r);
        }
        ScrollView sv = new ScrollView(ctx);
        sv.addView(list);
        dlg[0] = new AlertDialog.Builder(ctx).setTitle("Saved spots (" + spots.list().size() + "), nearest first").setView(sv)
                .setPositiveButton("Export GPX", (d, w) -> exportGpx()).setNegativeButton("Close", null).show();
    }

    private void exportGpx() {
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new java.util.Date());
        String name = LogNames.named(Catalog.vehicle(), "spots-" + ts + ".gpx");
        Uri u = DriveLogStore.saveText(ctx, name, Gpx.write(spots.list(), "Jeep Dash"), "application/gpx+xml");
        Toast.makeText(ctx, u == null ? "Could not write the GPX file (needs Android 10 or newer and free space)." : "Saved Downloads/JeepDash/" + name, Toast.LENGTH_LONG).show();
    }

    // ---------------- photos for a spot ----------------

    private void takePhoto() {
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "Jeep spot " + System.currentTimeMillis() + ".jpg");
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            if (android.os.Build.VERSION.SDK_INT >= 29) cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/JeepDash");
            cameraUri = ctx.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (cameraUri == null) throw new IllegalStateException("no place for the photo");
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            host.activity().startActivityForResult(i, REQ_CAMERA);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(ctx, "No camera app found. Use Gallery.", Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            Toast.makeText(ctx, "Could not start the camera: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void pickPhoto() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            host.activity().startActivityForResult(i, REQ_GALLERY);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(ctx, "No gallery app found.", Toast.LENGTH_LONG).show();
        }
    }

    /** The Jeep Center passes the camera and gallery answers here. */
    void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_CAMERA && req != REQ_GALLERY) return;
        final SpotForm f = form;
        final Uri from = req == REQ_CAMERA ? cameraUri : data == null ? null : data.getData();
        if (res != Activity.RESULT_OK || from == null || f == null) {
            if (req == REQ_CAMERA && cameraUri != null) {
                try { ctx.getContentResolver().delete(cameraUri, null, null); } catch (RuntimeException ignored) { }
            }
            return;
        }
        new Thread(() -> {
            final String name = spots.copyPhoto(from, f.spot.id);
            main.post(() -> {
                if (name == null) { Toast.makeText(ctx, "Could not read that photo.", Toast.LENGTH_LONG).show(); return; }
                if (f.photo != null && !f.photo.equals(f.spot.photo)) //noinspection ResultOfMethodCallIgnored
                    spots.photoFile(f.photo).delete();
                f.photo = name;
                if (f.photoText != null) f.showPhoto();
            });
        }, "map-photo").start();
    }
}
