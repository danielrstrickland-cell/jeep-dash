package com.strickland.jeepdash;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.Commute;
import com.strickland.jeepdash.core.CommuteAlt;
import com.strickland.jeepdash.core.CommuteGeoJson;
import com.strickland.jeepdash.core.CommutePlaces;
import com.strickland.jeepdash.core.CommuteStats;
import com.strickland.jeepdash.core.CommuteStretches;
import com.strickland.jeepdash.core.CommuteTips;
import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapPerf;

import java.util.List;
import java.util.Locale;

/**
 * The Commute panel of the Map tab (see the approved mockup): the usual, fastest and range times, "Ways you could go", "Ways to
 * save time", the trip-time-by-departure bars (one Canvas view), the route colored by stretch on the map and a router way dashed
 * purple. The work is in {@link CommuteEngine} on a background thread; this only draws what it hands back. Offline, his own logged
 * drives only; anything not measured says "estimate".
 */
final class CommuteView {
    interface Host {
        /** The Jeep's last position {lat, lon, bearing} or null. */
        double[] jeep();
        /** The middle of the map {lat, lon} or null. */
        double[] mapCenter();
        void fit(double minLat, double minLon, double maxLat, double maxLon);
        /** Hands a way to the navigation: routes from where the Jeep is, through the waypoints, to the place. */
        void routeThrough(double[][] via, double toLat, double toLon, String name);
        /** The panel was closed: the Map tab shows its own panels again. */
        void closed();
        /** Puts back the Map tab's own drive line when the commute lines go. */
        void restoreDrive();
    }

    private static final int PANEL = 0xe6101826, EDGE = 0xff263450, CHIP = 0xff1b2740, CHIP_ON = 0xff1f4e8c, ON_EDGE = 0xff5aa0ff, TEXT = 0xfff0f3fa,
            DIM = 0xff8d98ad, AMBER = 0xfff5a623, GOOD = 0xff3ddc84, PURPLE = 0xffa855f7, BAD = 0xffff4040, BLUE = 0xff4da3ff;

    private final Context ctx;
    private final MapSurface surface;
    private final Host host;
    private final android.content.SharedPreferences prefs;
    private final float dp;
    private final ScrollView leftScroll, rightScroll;
    private final LinearLayout leftCol, rightCol;
    private boolean active, forward = true, forwardSet;
    private Boolean weekday;                         // null = default
    private CommuteEngine.Result res;
    private int selected;
    private boolean loading;
    private CommutePlaces.Setup setup;

    CommuteView(Context ctx, MapSurface surface, Host host, android.content.SharedPreferences prefs) {
        this.ctx = ctx;
        this.surface = surface;
        this.host = host;
        this.prefs = prefs;
        dp = ctx.getResources().getDisplayMetrics().density;
        leftScroll = new ScrollView(ctx);
        leftScroll.setVerticalScrollBarEnabled(false);
        leftCol = new LinearLayout(ctx);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftScroll.addView(leftCol);
        rightScroll = new ScrollView(ctx);
        rightScroll.setVerticalScrollBarEnabled(false);
        rightCol = new LinearLayout(ctx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightScroll.addView(rightCol);
        leftScroll.setVisibility(View.GONE);
        rightScroll.setVisibility(View.GONE);
    }

    View leftView() { return leftScroll; }
    View rightView() { return rightScroll; }
    boolean active() { return active; }
    int leftWidthPx() { return px(470); }
    int rightWidthPx() { return px(350); }

    // ---------------- opening and closing ----------------

    void open() {
        active = true;
        setup = CommutePlaces.Setup.decode(prefs.getString(CommuteEngine.P_SETUP, ""));
        if (!forwardSet) forward = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) < 12;
        forwardSet = true;
        leftScroll.setVisibility(View.VISIBLE);
        rightScroll.setVisibility(View.VISIBLE);
        refresh();
    }

    void close() {
        if (!active) return;
        active = false;
        leftScroll.setVisibility(View.GONE);
        rightScroll.setVisibility(View.GONE);
        surface.setCommuteAlt(MapGeoJson.EMPTY);
        surface.setCommuteLabels(MapGeoJson.EMPTY);
        host.restoreDrive();
        host.closed();
    }

    /** The map was rebuilt (style reloaded): draw the lines again. */
    void onMapReady() { if (active && res != null) drawMap(false); }

    private void refresh() {
        loading = true;
        render();
        CommuteEngine.run(ctx, setup, forward, weekday, r -> {
            if (!active) return;
            boolean first = res == null || res.analysis == null || r.analysis == null || res.forward != r.forward || res.weekday != r.weekday;
            loading = false;
            res = r;
            if (selected >= r.ways.size()) selected = 0;
            if (first) selected = 0;
            render();
            drawMap(first);
        });
    }

    // ---------------- drawing the panel ----------------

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
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 12, DIM, false);
        t.setLetterSpacing(0.15f);
        t.setPadding(0, px(8), 0, px(6));
        return t;
    }

    private TextView chip(String s, boolean on, Runnable click) {
        TextView t = text(s, 14, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), px(7), px(12), px(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(on ? CHIP_ON : CHIP);
        bg.setCornerRadius(20 * dp);
        bg.setStroke(Math.round(dp * (on ? 1.5f : 1)), on ? ON_EDGE : EDGE);
        t.setBackground(bg);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int left, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = px(left);
        p.topMargin = px(top);
        return p;
    }

    private String fromName() { return res != null && res.places != null ? (forward ? res.places.home.name : res.places.work.name) : forward ? "Home" : "Work"; }
    private String toName() { return res != null && res.places != null ? (forward ? res.places.work.name : res.places.home.name) : forward ? "Work" : "Home"; }

    private void render() {
        leftCol.removeAllViews();
        rightCol.removeAllViews();
        // ---- header card
        LinearLayout head = card();
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("COMMUTE · " + fromName().toUpperCase(Locale.US) + " → " + toName().toUpperCase(Locale.US));
        title.setPadding(0, 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(chip("⇄ Reverse", false, () -> { forward = !forward; selected = 0; refresh(); }), lp(-2, -2, 6, 0));
        top.addView(chip("Places", false, this::placesDialog), lp(-2, -2, 6, 0));
        top.addView(chip("✕", false, this::close), lp(-2, -2, 6, 0));
        head.addView(top, new LinearLayout.LayoutParams(-1, -2));
        leftCol.addView(head, new LinearLayout.LayoutParams(-1, -2));

        if (loading && res == null) {
            head.addView(text("Reading your drive logs...", 15, DIM, false), lp(-1, -2, 0, 10));
            addNote();
            return;
        }
        if (res == null) { addNote(); return; }
        if (res.analysis == null || res.status != null && !res.status.isEmpty()) {
            head.addView(text(res.status.isEmpty() ? "Nothing to show yet." : res.status, 15, TEXT, false), lp(-1, -2, 0, 10));
            if (res.logs > 0) head.addView(text(res.logs + " drive logs read, " + res.logsWithGps + " with GPS, " + res.trips + " trips found.", 13, DIM, false), lp(-1, -2, 0, 6));
            addNote();
            return;
        }
        CommuteStats.Analysis a = res.analysis;
        String kind = res.weekday ? "weekdays" : "weekends";
        head.addView(text("Learned from " + a.tripCount() + " of your drives · " + kind + ", leave about " + CommuteStats.clock(a.leaveMinute), 15, TEXT, false), lp(-1, -2, 0, 8));
        // chips: weekdays / weekends when both have trips
        if (res.weekdayTrips > 0 && res.weekendTrips > 0) {
            LinearLayout dayRow = new LinearLayout(ctx);
            dayRow.setOrientation(LinearLayout.HORIZONTAL);
            dayRow.addView(chip("Weekdays (" + res.weekdayTrips + ")", res.weekday, () -> { weekday = true; selected = 0; refresh(); }));
            dayRow.addView(chip("Weekends (" + res.weekendTrips + ")", !res.weekday, () -> { weekday = false; selected = 0; refresh(); }), lp(-2, -2, 8, 0));
            head.addView(dayRow, lp(-2, -2, 0, 8));
        }
        // the three numbers
        LinearLayout nums = new LinearLayout(ctx);
        nums.setOrientation(LinearLayout.HORIZONTAL);
        nums.addView(bigNumber(CommuteStats.min1(a.usual.medianMin()), "MIN USUAL (MEDIAN)", TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        nums.addView(bigNumber(CommuteStats.min1(a.fastestMin), "MIN FASTEST WAY", GOOD), new LinearLayout.LayoutParams(0, -2, 1));
        String range = Math.round(a.minMin) + "–" + Math.round(a.maxMin);
        nums.addView(bigNumber(range, a.tripCount() >= 10 ? "MIN RANGE (USUAL SPREAD)" : "MIN RANGE", TEXT), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(nums, lp(-1, -2, 0, 10));
        // ---- ways you could go
        head.addView(label("WAYS YOU COULD GO"));
        boolean anyEstimate = false;
        for (int i = 0; i < res.ways.size(); i++) {
            CommuteAlt.Way w = res.ways.get(i);
            anyEstimate |= w.estimate;
            head.addView(wayRow(i, w), new LinearLayout.LayoutParams(-1, -2));
        }
        if (anyEstimate)
            head.addView(text("*No drives of yours on part of it yet: that part uses the router's speed limits, marked as an estimate (the % is how much of the time).", 12, DIM, false), lp(-1, -2, 0, 6));
        if (!res.altNote.isEmpty()) head.addView(text(res.altNote, 12, res.working ? AMBER : DIM, false), lp(-1, -2, 0, 6));
        if (!res.ways.isEmpty()) {
            TextView go = chip("Route this way", false, this::routeThisWay);
            go.setTextColor(0xffffffff);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xff6d2fb5);
            bg.setCornerRadius(20 * dp);
            bg.setStroke(Math.round(dp * 1.5f), PURPLE);
            go.setBackground(bg);
            head.addView(go, lp(-2, -2, 0, 10));
        }
        // ---- ways to save time
        LinearLayout tips = card();
        tips.addView(label("WAYS TO SAVE TIME"));
        if (res.tips.isEmpty()) tips.addView(text("Nothing stands out in your trips yet: no leave time, way or stretch clearly beats the rest on at least 3 drives.", 14, DIM, false));
        for (CommuteTips.Tip t : res.tips) tips.addView(tipRow(t), lp(-1, -2, 0, 6));
        leftCol.addView(tips, lp(-1, -2, 0, 10));
        // ---- right: the bars
        LinearLayout chart = card();
        chart.addView(label("TRIP TIME BY WHEN YOU LEAVE"));
        chart.addView(new BarChart(ctx, a), new LinearLayout.LayoutParams(-1, px(190)));
        chart.addView(text("Bars: median minutes of your trips leaving in each 15 min. Outlined bars have fewer than 3 trips.", 12, DIM, false), lp(-1, -2, 0, 4));
        chart.addView(label("ROUTE COLORS"));
        LinearLayout key = new LinearLayout(ctx);
        key.setOrientation(LinearLayout.HORIZONTAL);
        key.addView(text("▬ ", 15, GOOD, true));
        key.addView(text("moving well  ", 13, TEXT, false));
        key.addView(text("▬ ", 15, 0xfff2c230, true));
        key.addView(text("slower  ", 13, TEXT, false));
        key.addView(text("▬ ", 15, BAD, true));
        key.addView(text("where you lose time", 13, TEXT, false));
        chart.addView(key);
        rightCol.addView(chart, new LinearLayout.LayoutParams(-1, -2));
        addNote();
    }

    private void addNote() {
        LinearLayout n = card();
        n.addView(text("Offline: uses only your logged drives and the offline map. No live traffic. Home and Work are where your weekday drives start and end; tap Places to rename, move or clear them.", 13, TEXT, false));
        rightCol.addView(n, lp(-1, -2, 0, 10));
    }

    private View bigNumber(String value, String caption, int color) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(text(value, 30, color, true));
        l.addView(text(caption, 11, DIM, false));
        return l;
    }

    private View wayRow(int i, CommuteAlt.Way w) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(8), px(8), px(8), px(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(i == selected ? CHIP_ON : Color.TRANSPARENT);
        bg.setCornerRadius(8 * dp);
        r.setBackground(bg);
        r.addView(text(w.usual ? "▬ " : "┅ ", 15, w.usual ? AMBER : PURPLE, true));
        TextView name = text(w.label, 15, TEXT, false);
        r.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        boolean faster = !w.usual && w.savingMin >= CommuteTips.MIN_GAIN_MIN;
        TextView mins = text(CommuteStats.min1(w.minutes) + " min", 15, faster ? GOOD : TEXT, false);
        mins.setPadding(px(8), 0, px(8), 0);
        r.addView(mins);
        String right = w.estimate ? "estimate* " + Math.round(w.estShare * 100) + "%" : w.trips + (w.trips == 1 ? " trip" : " trips");
        TextView t = text(right, 14, w.estimate ? AMBER : DIM, false);
        t.setMinWidth(px(96));
        r.addView(t);
        final int idx = i;
        r.setOnClickListener(v -> { selected = idx; render(); drawMap(false); });
        return r;
    }

    private View tipRow(CommuteTips.Tip t) {
        String glyph = t.kind == CommuteTips.Kind.DEPART ? "⏱  " : t.kind == CommuteTips.Kind.FASTER ? "↗  " : t.kind == CommuteTips.Kind.SLOWEST ? "⚠  " : "ⓘ  ";
        TextView v = text(glyph + t.text, 14, t.kind == CommuteTips.Kind.NEEDS_DATA ? AMBER : TEXT, false);
        if (t.way != null) {
            final int idx = res.ways.indexOf(t.way);
            if (idx >= 0) v.setOnClickListener(x -> { selected = idx; render(); drawMap(false); });
        }
        return v;
    }

    // ---------------- the map ----------------

    private void drawMap(boolean fit) {
        if (res == null || res.analysis == null || res.ways.isEmpty()) {
            surface.setDrive(MapGeoJson.EMPTY);
            surface.setCommuteAlt(MapGeoJson.EMPTY);
            surface.setCommuteLabels(MapGeoJson.EMPTY);
            return;
        }
        CommuteStats.Analysis a = res.analysis;
        CommuteStats.TripRun usual = a.usual.typical();
        surface.setDrive(CommuteGeoJson.colored(a, usual, -1, MapPerf.SIMPLIFY_DRIVE_M));
        CommuteAlt.Way w = res.ways.get(Math.min(selected, res.ways.size() - 1));
        java.util.List<double[]> labs = new java.util.ArrayList<>();
        java.util.List<String> texts = new java.util.ArrayList<>();
        // the slowest stretch of the usual way
        CommuteStats.StretchStat worst = null;
        for (int id : a.usual.ids) {
            CommuteStats.StretchStat s = a.stat(id);
            if (s != null && s.n() >= CommuteStats.MIN_N && s.delayS() >= CommuteTips.MIN_SLOW_DELAY_S && (worst == null || s.delayS() > worst.delayS())) worst = s;
        }
        if (worst != null) {
            labs.add(new double[]{(worst.canon.sLat + worst.canon.eLat) / 2, (worst.canon.sLon + worst.canon.eLon) / 2});
            texts.add(String.format(Locale.US, "slow: %s min for %.1f mi", CommuteStats.min1(worst.medianS() / 60), worst.canon.lengthM / 1609.344));
        }
        CommuteStretches.Path alt = null;
        if (!w.usual) {
            alt = w.alt != null ? w.alt.path : CommuteStretches.Path.of(w.route.typical().trip);
            surface.setCommuteAlt(CommuteGeoJson.line(alt, MapPerf.SIMPLIFY_ROUTE_M));
            int mid = alt.size() / 2;
            labs.add(new double[]{alt.lat[mid], alt.lon[mid]});
            texts.add(w.estimate ? String.format(Locale.US, "%s: %s min (estimate)", w.label, CommuteStats.min1(w.minutes))
                    : w.savingMin >= CommuteTips.MIN_GAIN_MIN ? "faster way (your " + w.trips + " trips)" : w.label + " (your " + w.trips + " trips)");
        } else {
            surface.setCommuteAlt(MapGeoJson.EMPTY);
        }
        double[] la = new double[labs.size()], lo = new double[labs.size()];
        for (int i = 0; i < la.length; i++) { la[i] = labs.get(i)[0]; lo[i] = labs.get(i)[1]; }
        surface.setCommuteLabels(CommuteGeoJson.labels(la, lo, texts.toArray(new String[0])));
        if (fit) {
            double minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
            for (int i = 0; i < usual.trip.size(); i++) {
                minLa = Math.min(minLa, usual.trip.lat[i]); maxLa = Math.max(maxLa, usual.trip.lat[i]);
                minLo = Math.min(minLo, usual.trip.lon[i]); maxLo = Math.max(maxLo, usual.trip.lon[i]);
            }
            host.fit(minLa, minLo, maxLa, maxLo);
        }
    }

    // ---------------- Route this way ----------------

    private void routeThisWay() {
        if (res == null || res.analysis == null || res.ways.isEmpty()) return;
        CommuteAlt.Way w = res.ways.get(Math.min(selected, res.ways.size() - 1));
        CommuteStats.Analysis a = res.analysis;
        double[][] via;
        if (w.alt != null) via = CommuteAlt.waypoints(w.alt.path, w.alt.stretches, a.usual.ids, a.book);
        else {
            CommuteStats.TripRun t = w.route.typical();
            via = CommuteAlt.waypoints(CommuteStretches.Path.of(t.trip), t.stretches, w.usual ? null : a.usual.ids, a.book);
        }
        CommutePlaces.Place to = forward ? res.places.work : res.places.home;
        host.routeThrough(via, to.lat, to.lon, to.name);
        Toast.makeText(ctx, "Routing " + w.label + " to " + to.name + "...", Toast.LENGTH_SHORT).show();
    }

    // ---------------- Places ----------------

    private void placesDialog() {
        final CommutePlaces.Setup su = CommutePlaces.Setup.decode(setup.encode());
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(20), px(8), px(20), px(8));
        final EditText home = nameField(su.homeName), work = nameField(su.workName);
        box.addView(new TextView(ctx) {{ setText("Home"); setTextSize(16); setTypeface(Typeface.DEFAULT_BOLD); }});
        box.addView(home);
        box.addView(placeButtons(su, true, home));
        box.addView(new TextView(ctx) {{ setText("Work"); setTextSize(16); setTypeface(Typeface.DEFAULT_BOLD); setPadding(0, px(14), 0, 0); }});
        box.addView(work);
        box.addView(placeButtons(su, false, work));
        String found = res != null && res.places != null && res.places.ready()
                ? "Found from your drives: " + res.places.tripsBetween + " weekday trips between them." : "Not found yet.";
        TextView note = new TextView(ctx);
        note.setText(found + " \"Move here\" puts the place at the middle of the map. \"Find automatically\" clears your choice.");
        note.setTextSize(12);
        note.setPadding(0, px(12), 0, 0);
        box.addView(note);
        ScrollView sv = new ScrollView(ctx);
        sv.addView(box);
        new AlertDialog.Builder(ctx).setTitle("Home and Work").setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    String hn = home.getText().toString().trim(), wn = work.getText().toString().trim();
                    su.homeName = hn.isEmpty() ? "Home" : hn;
                    su.workName = wn.isEmpty() ? "Work" : wn;
                    setup = su;
                    prefs.edit().putString(CommuteEngine.P_SETUP, setup.encode()).apply();
                    selected = 0;
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private EditText nameField(String s) {
        EditText e = new EditText(ctx);
        e.setText(s);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        return e;
    }

    private View placeButtons(final CommutePlaces.Setup su, final boolean isHome, final EditText name) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        TextView move = new TextView(ctx);
        move.setText("Move here");
        move.setTextSize(15);
        move.setTextColor(0xff1f6fd0);
        move.setPadding(px(4), px(10), px(16), px(10));
        move.setOnClickListener(v -> {
            double[] c = host.mapCenter();
            if (c == null) { Toast.makeText(ctx, "The map has no position yet.", Toast.LENGTH_SHORT).show(); return; }
            if (isHome) { su.homeLat = c[0]; su.homeLon = c[1]; } else { su.workLat = c[0]; su.workLon = c[1]; }
            Toast.makeText(ctx, (isHome ? "Home" : "Work") + " set to the middle of the map. Save to keep it.", Toast.LENGTH_SHORT).show();
        });
        TextView clear = new TextView(ctx);
        clear.setText("Find automatically");
        clear.setTextSize(15);
        clear.setTextColor(0xff1f6fd0);
        clear.setPadding(px(4), px(10), px(4), px(10));
        clear.setOnClickListener(v -> {
            if (isHome) su.clearHome(); else su.clearWork();
            name.setText(isHome ? "Home" : "Work");
            Toast.makeText(ctx, "Cleared. Save to find it from your drives again.", Toast.LENGTH_SHORT).show();
        });
        r.addView(move);
        r.addView(clear);
        return r;
    }

    // ---------------- the bars ----------------

    /** Median trip minutes per 15-minute leave time, drawn straight on a Canvas (nothing GPU-heavy). */
    private static final class BarChart extends View {
        private final CommuteStats.Analysis a;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        BarChart(Context c, CommuteStats.Analysis a) {
            super(c);
            this.a = a;
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            List<CommuteStats.Bar> bars = a.bars;
            if (bars.isEmpty()) return;
            float d = getResources().getDisplayMetrics().density;
            int first = bars.get(0).startMin, last = bars.get(bars.size() - 1).startMin;
            int slots = Math.max(1, (last - first) / CommuteStats.BUCKET_MIN + 1);
            double lo = Double.MAX_VALUE, hi = 0;
            for (CommuteStats.Bar b : bars) { lo = Math.min(lo, b.medianMin); hi = Math.max(hi, b.medianMin); }
            double base = Math.max(0, Math.floor(lo * 0.7)), span = Math.max(1, hi - base);
            float w = getWidth(), h = getHeight(), labelH = 18 * d, topPad = 18 * d;
            float slotW = w / slots, barW = Math.min(slotW * 0.7f, 40 * d);
            for (CommuteStats.Bar b : bars) {
                int s = (b.startMin - first) / CommuteStats.BUCKET_MIN;
                float x = s * slotW + (slotW - barW) / 2;
                float bh = (float) ((b.medianMin - base) / span) * (h - labelH - topPad);
                bh = Math.max(bh, 4 * d);
                float y = h - labelH - bh;
                double rel = hi == lo ? 0 : (b.medianMin - lo) / (hi - lo);
                int color = rel >= 0.8 ? BAD : rel >= 0.4 ? AMBER : BLUE;
                boolean thin = b.n < CommuteStats.MIN_N;
                if (thin) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2 * d);
                } else {
                    p.setStyle(Paint.Style.FILL);
                }
                p.setColor(color);
                cv.drawRoundRect(new RectF(x, y, x + barW, h - labelH), 3 * d, 3 * d, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(TEXT);
                p.setTextSize(11 * d);
                p.setTextAlign(Paint.Align.CENTER);
                cv.drawText(String.format(Locale.US, "%.0f", b.medianMin) + (thin ? " (" + b.n + ")" : ""), x + barW / 2, y - 4 * d, p);
            }
            p.setColor(DIM);
            p.setTextSize(11 * d);
            p.setTextAlign(Paint.Align.CENTER);
            int every = slots > 8 ? 2 : 1;
            for (int s = 0; s < slots; s += every)
                cv.drawText(CommuteStats.clockShort(first + s * CommuteStats.BUCKET_MIN), s * slotW + slotW / 2, h - 3 * d, p);
        }
    }
}
