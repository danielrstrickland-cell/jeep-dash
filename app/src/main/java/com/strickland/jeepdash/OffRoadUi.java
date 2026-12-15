package com.strickland.jeepdash;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.AlertPins;
import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.FuelStops;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapSearch;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.NavTracker;
import com.strickland.jeepdash.core.OffRoad;
import com.strickland.jeepdash.core.SpeedLimit;
import com.strickland.jeepdash.core.TrailLog;
import com.strickland.jeepdash.core.TrailNotes;
import com.strickland.jeepdash.core.TripSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The Map tab's off-road tools, folded into its right-hand panel (no screen of its own): compass with GPS altitude, slope and the truck pin, trail
 * difficulty notes, alert pins (police, speed trap, crash, hazard, road closed) with learned repeats and warnings, fuel stops on the route, the
 * posted speed limit with an over-limit warning, and the trip replay. The logic is in core (OffRoad, TrailNotes, AlertPins, FuelStops, SpeedLimit,
 * TripSummary, all tested); this class only draws and wires it. Everything is redrawn when something changes (the map source is pushed only when its
 * text differs), nothing animates by itself. Main thread.
 */
final class OffRoadUi {
    private static final int PANEL = 0xe6101826, EDGE = 0xff263450, CHIP = 0xff1b2740, CHIP_ON = 0xff1f4e8c, ON_EDGE = 0xff5aa0ff, TEXT = 0xfff0f3fa,
            DIM = 0xff8d98ad, AMBER = 0xfff5a623, BAD = 0xffff6b5e, GOOD = 0xff3ddc84;
    private static final String P_EARLY = "alert_early", P_LIMIT_WARN = "limit_warn", P_MARGIN = "limit_margin_mph", P_ALERT_VOICE = "alert_voice";
    private static final long PARK_MS = 90_000, WARN_SHOW_MS = 9000;

    private final Context ctx;
    private final MapSurface surface;
    private final Nav nav;
    private final OffRoadStore store;
    private final SearchDb db;
    private final Runnable rebuild, stopFollow;
    private final SharedPreferences prefs;
    private final float dp;
    private final Handler main = new Handler(Looper.getMainLooper());

    private OffRoad.Pin truck;
    private List<TrailNotes.Note> notes;
    private List<AlertPins.Spot> alerts;
    private List<FuelStops.Stop> fuel = new ArrayList<>();
    private TrailNotes.Level noteLevel = TrailNotes.Level.MODERATE;
    private final AlertPins.Said said = new AlertPins.Said();
    private final SpeedLimit.Watch watch = new SpeedLimit.Watch();
    private boolean overSaid, marksDirty = true, fuelBusy;
    private long standingSince = -1, lastWarnMs;
    private double lastLat = Double.NaN, lastLon = Double.NaN, lastHeading = Double.NaN, lastAltFt = Double.NaN, lastSlope[] = {Double.NaN, 2};
    private double lastMph = Double.NaN;
    private boolean parkOffered;
    private double[] limit;                    // the limit now {low, high} or null

    // views
    private final TextView warnView;
    private final CompassView compass;
    private TextView headingText, altText, slopeText, truckText;

    // replay
    private DrivePositions.Track trip;
    private TripSummary tripSum;
    private boolean playing;
    private double replayFrac = -1;
    private SeekBar seek;
    private TextView playBtn;

    OffRoadUi(Context c, MapSurface surface, Nav nav, SearchDb db, Runnable rebuild, Runnable stopFollow) {
        ctx = c;
        this.surface = surface;
        this.nav = nav;
        this.db = db;
        this.rebuild = rebuild;
        this.stopFollow = stopFollow;
        prefs = c.getSharedPreferences(DashApp.PREFS, Context.MODE_PRIVATE);
        dp = c.getResources().getDisplayMetrics().density;
        store = new OffRoadStore(c);
        truck = store.truck();
        notes = store.notes();
        alerts = store.alerts();
        warnView = text("", 16, Color.WHITE, true);
        warnView.setPadding(px(16), px(10), px(16), px(10));
        warnView.setGravity(Gravity.CENTER);
        warnView.setVisibility(View.GONE);
        compass = new CompassView(c);
    }

    View warnView() { return warnView; }

    // ---------------- small widgets ----------------

    private int px(float v) { return Math.round(v * dp); }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView chip(String s, boolean on, Runnable click) {
        TextView t = text(s, 14, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), px(8), px(12), px(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(on ? CHIP_ON : CHIP);
        bg.setCornerRadius(20 * dp);
        bg.setStroke(Math.round(dp * (on ? 1.5f : 1)), on ? ON_EDGE : EDGE);
        t.setBackground(bg);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private TextView button(String s, Runnable click) {
        TextView t = text(s, 14, TEXT, false);
        t.setPadding(px(12), px(9), px(12), px(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CHIP);
        bg.setCornerRadius(10 * dp);
        bg.setStroke(Math.round(dp), EDGE);
        t.setBackground(bg);
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = px(top);
        return lp;
    }

    private LinearLayout.LayoutParams side() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = px(6);
        return lp;
    }

    private TextView label(String s) {
        TextView t = text(s, 12, DIM, false);
        t.setLetterSpacing(0.15f);
        t.setPadding(0, px(10), 0, px(4));
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    // ---------------- the card ----------------

    /** The OFF-ROAD card for the right-hand panel. */
    View card(Double lat, Double lon) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(14 * dp);
        bg.setStroke(Math.round(dp), EDGE);
        c.setBackground(bg);
        c.setPadding(px(14), px(10), px(14), px(12));

        c.addView(label("COMPASS"));
        LinearLayout cr = row();
        cr.addView(compass, new LinearLayout.LayoutParams(px(96), px(96)));
        LinearLayout ct = new LinearLayout(ctx);
        ct.setOrientation(LinearLayout.VERTICAL);
        headingText = text("", 15, TEXT, true);
        altText = text("", 13, TEXT, false);
        slopeText = text("", 12, DIM, false);
        truckText = text("", 13, AMBER, false);
        ct.addView(headingText);
        ct.addView(altText);
        ct.addView(slopeText);
        ct.addView(truckText, gap(4));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.leftMargin = px(10);
        cr.addView(ct, tl);
        c.addView(cr);
        refreshReadouts();

        LinearLayout tb = row();
        tb.addView(button(truck == null ? "Drop truck pin here" : "Move truck pin here", () -> dropTruck()));
        if (truck != null) {
            tb.addView(button("Show", () -> { stopFollow.run(); surface.goTo(truck.lat, truck.lon, 16); }), side());
            tb.addView(button("Clear", () -> { truck = null; store.setTruck(null); marksDirty = true; rebuild.run(); }), side());
        }
        c.addView(tb, gap(6));

        // trail difficulty notes
        c.addView(label("TRAIL NOTES"));
        LinearLayout lv = row();
        for (TrailNotes.Level l : TrailNotes.Level.values())
            lv.addView(chip(l.label, noteLevel == l, () -> { noteLevel = l; rebuild.run(); }), lv.getChildCount() == 0 ? new LinearLayout.LayoutParams(-2, -2) : side());
        c.addView(lv);
        c.addView(button("Add note here (" + noteLevel.label + ")", () -> noteForm(null)), gap(6));
        if (lat != null && lon != null) {
            List<TrailNotes.Note> near = TrailNotes.near(notes, lat, lon, 800);
            for (int i = 0; i < Math.min(3, near.size()); i++) {
                final TrailNotes.Note n = near.get(i);
                TextView t = text(n.title() + " · " + MapSearch.distanceText(TrailLog.metres(lat, lon, n.lat, n.lon)) + (n.text.isEmpty() ? "" : "\n" + n.text), 12, TEXT, false);
                t.setPadding(0, px(6), 0, 0);
                t.setOnClickListener(v -> noteForm(n));
                c.addView(t);
            }
        }
        if (notes.isEmpty()) c.addView(text("Notes you save stay on the tablet and show on the map as coloured dots.", 11, DIM, false), gap(4));

        // alert pins
        c.addView(label("ALERT PINS (your own reports)"));
        LinearLayout ar = row();
        LinearLayout ar2 = row();
        AlertPins.Type[] ts = AlertPins.Type.values();
        for (int i = 0; i < ts.length; i++) {
            final AlertPins.Type t = ts[i];
            LinearLayout target = i < 3 ? ar : ar2;
            target.addView(chip(t.label, false, () -> dropAlert(t)), target.getChildCount() == 0 ? new LinearLayout.LayoutParams(-2, -2) : side());
        }
        c.addView(ar);
        c.addView(ar2, gap(6));
        LinearLayout ao = row();
        ao.addView(chip("Avoid alert spots", nav.avoidAlerts(), () -> { nav.setAvoidAlerts(!nav.avoidAlerts()); rebuild.run(); }));
        ao.addView(chip("Warn earlier", prefs.getBoolean(P_EARLY, false), () -> { prefs.edit().putBoolean(P_EARLY, !prefs.getBoolean(P_EARLY, false)).apply(); rebuild.run(); }), side());
        c.addView(ao, gap(6));
        c.addView(text("Avoid alert spots keeps the next route away from road-closed and crash pins and prefers a way round police and speed-trap spots that matter right now. "
                + "Warnings are spoken and shown; spots you report again at the same time of day are learned.", 11, DIM, false), gap(4));
        if (lat != null && lon != null) {
            int shown = 0;
            for (final AlertPins.Spot s : alerts) {
                double d = TrailLog.metres(lat, lon, s.lat, s.lon);
                if (d > 3000 || shown >= 3) continue;
                shown++;
                String learned = AlertPins.learnedText(s, TimeZone.getDefault());
                TextView t = text(s.type.label + " · " + MapSearch.distanceText(d) + (learned.isEmpty() ? "" : "\n" + learned) + "  (tap to remove)", 12, TEXT, false);
                t.setPadding(0, px(6), 0, 0);
                t.setOnClickListener(v -> new AlertDialog.Builder(ctx).setTitle("Remove this " + s.type.label.toLowerCase(Locale.US) + " pin?")
                        .setPositiveButton("Remove", (dd, w) -> { alerts.remove(s); store.saveAlerts(alerts); marksDirty = true; rebuild.run(); }).setNegativeButton("Keep", null).show());
                c.addView(t);
            }
        }

        // fuel and limits
        c.addView(label("FUEL AND SPEED LIMIT"));
        LinearLayout fr = row();
        fr.addView(button(fuelBusy ? "Looking..." : "Fuel stops on route", this::findFuel));
        if (!fuel.isEmpty()) fr.addView(button("Hide", () -> { fuel = new ArrayList<>(); marksDirty = true; rebuild.run(); }), side());
        c.addView(fr);
        for (int i = 0; i < Math.min(4, fuel.size()); i++) {
            final FuelStops.Stop s = fuel.get(i);
            NavTracker t = nav.tracker();
            double along = t != null && t.matched() ? t.alongM() : 0;
            TextView tv = text(FuelStops.text(s, along), 12, TEXT, false);
            tv.setPadding(0, px(6), 0, 0);
            tv.setOnClickListener(v -> { stopFollow.run(); surface.goTo(s.lat, s.lon, 15.5); });
            c.addView(tv);
        }
        c.addView(text("Range is not shown: nothing the car reports gives the fuel left in gallons, and a range from a guessed tank would be made up.", 11, DIM, false), gap(4));
        LinearLayout lr = row();
        boolean lw = prefs.getBoolean(P_LIMIT_WARN, true);
        lr.addView(chip("Over-limit warning", lw, () -> { prefs.edit().putBoolean(P_LIMIT_WARN, !lw).apply(); rebuild.run(); }));
        int margin = prefs.getInt(P_MARGIN, 5);
        lr.addView(chip("Margin " + margin + " mph", false, () -> { prefs.edit().putInt(P_MARGIN, margin >= 10 ? 0 : margin + 5).apply(); rebuild.run(); }), side());
        c.addView(lr, gap(6));
        c.addView(text("Limits come from OpenStreetMap tags in the routing data and show only while a route is active, where a mapper tagged one. Where the data holds two limits in one value it shows a range (35-40) and warns only above the higher.", 11, DIM, false), gap(4));

        // trip replay
        if (trip != null) {
            c.addView(label("TRIP"));
            c.addView(text(tripSum == null ? "Not enough GPS data in this log for a trip card." : tripSum.line(), 13, TEXT, false));
            if (tripSum != null) {
                LinearLayout pr = row();
                playBtn = button(playing ? "Pause" : "Replay", () -> { playing = !playing; if (playing) { if (replayFrac < 0 || replayFrac >= 1) replayFrac = 0; stopFollow.run(); main.post(this::replayStep); } rebuild.run(); });
                pr.addView(playBtn);
                pr.addView(button("Close", () -> { closeTrip(); rebuild.run(); }), side());
                c.addView(pr, gap(6));
                seek = new SeekBar(ctx);
                seek.setMax(1000);
                seek.setProgress((int) (Math.max(0, replayFrac) * 1000));
                seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) { replayFrac = p / 1000.0; showReplay(); } }
                    @Override public void onStartTrackingTouch(SeekBar s) { playing = false; }
                    @Override public void onStopTrackingTouch(SeekBar s) { }
                });
                c.addView(seek, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        return c;
    }

    // ---------------- actions ----------------

    private double[] here() {
        LinkService s = LinkService.running();
        if (s == null) return null;
        long now = LinkService.now();
        Double la = s.values().get(DrivePositions.LAT, now), lo = s.values().get(DrivePositions.LON, now);
        return la == null || lo == null ? null : new double[]{la, lo};
    }

    private void dropTruck() {
        double[] h = here();
        if (h == null) { Toast.makeText(ctx, "No GPS fix yet: the truck pin needs one.", Toast.LENGTH_SHORT).show(); return; }
        truck = new OffRoad.Pin(h[0], h[1], System.currentTimeMillis(), "");
        store.setTruck(truck);
        parkOffered = true;
        marksDirty = true;
        rebuild.run();
    }

    private void dropAlert(AlertPins.Type t) {
        double[] h = here();
        if (h == null) { Toast.makeText(ctx, "No GPS fix yet: an alert pin needs one.", Toast.LENGTH_SHORT).show(); return; }
        AlertPins.Spot s = AlertPins.report(alerts, t, h[0], h[1], System.currentTimeMillis(), OffRoadStore.newId());
        store.saveAlerts(alerts);
        said.first(s);                    // the one just dropped is not announced back
        marksDirty = true;
        Toast.makeText(ctx, t.label + " pin saved" + (s.reports.size() > 1 ? " (" + s.reports.size() + " reports here)" : ""), Toast.LENGTH_SHORT).show();
        rebuild.run();
    }

    private void noteForm(final TrailNotes.Note existing) {
        double[] h = here();
        if (existing == null && h == null) { Toast.makeText(ctx, "No GPS fix yet: a note needs one.", Toast.LENGTH_SHORT).show(); return; }
        final EditText in = new EditText(ctx);
        in.setHint("What to know: deep sand, gate, air down...");
        if (existing != null) in.setText(existing.text);
        final EditText route = new EditText(ctx);
        route.setHint("Route or trail name (optional), e.g. Route 4");
        if (existing != null) route.setText(existing.route);
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(px(20), px(8), px(20), 0);
        l.addView(in);
        l.addView(route);
        final TrailNotes.Level lv = existing != null ? existing.level : noteLevel;
        AlertDialog.Builder b = new AlertDialog.Builder(ctx).setTitle((existing == null ? "New " : "Edit ") + lv.label + " note").setView(l)
                .setPositiveButton("Save", (d, w) -> {
                    TrailNotes.Note n = new TrailNotes.Note(existing != null ? existing.id : OffRoadStore.newId(), existing != null ? existing.lat : h[0], existing != null ? existing.lon : h[1],
                            lv, route.getText().toString().trim(), in.getText().toString().trim(), System.currentTimeMillis());
                    if (existing != null) notes.remove(existing);
                    notes.add(n);
                    store.saveNotes(notes);
                    marksDirty = true;
                    rebuild.run();
                }).setNegativeButton("Cancel", null);
        if (existing != null) b.setNeutralButton("Delete", (d, w) -> { notes.remove(existing); store.saveNotes(notes); marksDirty = true; rebuild.run(); });
        b.show();
    }

    private void findFuel() {
        final NavRoute r = nav.route();
        if (r == null) { Toast.makeText(ctx, "Start a route first: fuel stops are the ones along it.", Toast.LENGTH_LONG).show(); return; }
        if (fuelBusy) return;
        fuelBusy = true;
        NavTracker t = nav.tracker();
        final double along = t != null && t.matched() ? t.alongM() : 0;
        rebuild.run();
        new Thread(() -> {
            double s = 90, w = 180, n = -90, e = -180;
            for (int i = 0; i < r.lat.length; i++) { s = Math.min(s, r.lat[i]); n = Math.max(n, r.lat[i]); w = Math.min(w, r.lon[i]); e = Math.max(e, r.lon[i]); }
            List<MapSearch.Hit> hits = db.fuelIn(s - 0.01, w - 0.01, n + 0.01, e + 0.01);
            List<String> names = new ArrayList<>();
            List<double[]> pts = new ArrayList<>();
            for (MapSearch.Hit h : hits) { names.add(h.name); pts.add(new double[]{h.lat, h.lon}); }
            final List<FuelStops.Stop> found = FuelStops.along(r.lat, r.lon, r.distM, along, names, pts, FuelStops.DEFAULT_OFF_M);
            final int total = hits.size();
            main.post(() -> {
                fuelBusy = false;
                fuel = found;
                marksDirty = true;
                if (found.isEmpty()) Toast.makeText(ctx, total == 0 ? "No gas stations in the offline search index here (download the map area and let it index)." : "No gas stations within 600 m of the rest of the route.", Toast.LENGTH_LONG).show();
                rebuild.run();
            });
        }, "map-fuel").start();
    }

    // ---------------- trip ----------------

    void openTrip(DrivePositions.Track t) {
        trip = t;
        tripSum = TripSummary.of(t);
        playing = false;
        replayFrac = -1;
        marksDirty = true;
    }

    String tripLine() { return tripSum == null ? null : tripSum.line(); }

    boolean hasTrip() { return trip != null; }

    void closeTrip() {
        trip = null;
        tripSum = null;
        playing = false;
        replayFrac = -1;
        marksDirty = true;
    }

    private void replayStep() {
        if (!playing || trip == null) return;
        replayFrac += 0.5 / Math.max(20, Math.min(90, (trip.timeMs(trip.size() - 1) - trip.timeMs(0)) / 1000.0 / 8));      // about 8x real time, 20 to 90 s long
        if (replayFrac >= 1) { replayFrac = 1; playing = false; rebuild.run(); }
        showReplay();
        if (playing) main.postDelayed(this::replayStep, 500);
    }

    private void showReplay() {
        marksDirty = true;
        if (seek != null) seek.setProgress((int) (Math.max(0, replayFrac) * 1000));
        pushMarks();
    }

    // ---------------- the 2 Hz tick ----------------

    /** Called by the Map tab each tick with what is known; nulls for missing readings. */
    void tick(LiveValues v, long now, Double lat, Double lon, Double brg, Double mph, TrailLog wayBack) {
        lastMph = mph == null ? Double.NaN : mph;
        lastHeading = brg == null ? Double.NaN : brg;
        if (lat != null && lon != null) {
            lastLat = lat;
            lastLon = lon;
            Double alt = v.get(DrivePositions.ALT, now);
            double ft = wayBack.altitudeFt();
            lastAltFt = !Double.isNaN(ft) ? ft : alt != null ? alt * 3.28084 : Double.NaN;
            Double pitch = v.get("pitch", now);
            lastSlope = OffRoad.slope(wayBack.grade(), pitch == null ? Double.NaN : pitch);

            // parked: offer the truck pin once per stop
            if (mph != null && mph < 1) {
                if (standingSince < 0) standingSince = now;
                if (!parkOffered && OffRoad.parkedFor(now - standingSince, PARK_MS) && (truck == null || TrailLog.metres(lat, lon, truck.lat, truck.lon) > 60)) {
                    parkOffered = true;
                    warn("Parked? Tap here to drop the truck pin.", 0xe61f4e8c, this::dropTruck);
                }
            } else if (mph != null) {
                standingSince = -1;
                if (mph > 5) parkOffered = false;
            }

            // alert pins ahead
            if (!alerts.isEmpty()) {
                TimeZone tz = TimeZone.getDefault();
                said.far(alerts, lat, lon);
                long wall = System.currentTimeMillis();
                AlertPins.Spot s = AlertPins.approaching(alerts, lat, lon, lastHeading, mph == null ? Double.NaN : mph, prefs.getBoolean(P_EARLY, false), wall, tz);
                if (s != null && said.first(s)) {
                    AlertPins.Why why = AlertPins.why(s, wall, tz);
                    double d = TrailLog.metres(lat, lon, s.lat, s.lon);
                    String msg = AlertPins.phrase(s, d, why);
                    nav.speak(msg);
                    warn(s.type.label.toUpperCase(Locale.US) + " AHEAD · " + MapSearch.distanceText(d) + (why == AlertPins.Why.USUAL ? "\nUsual spot at this time" : ""), 0xe6a02020, null);
                }
            }
        }

        // posted limit and the over-limit warning
        limit = nav.limitNow();
        if (prefs.getBoolean(P_LIMIT_WARN, true) && limit != null) {
            boolean over = watch.update(now, lastMph, limit[1], prefs.getInt(P_MARGIN, 5));
            if (over && !overSaid) {
                overSaid = true;
                nav.speak("Speed limit " + SpeedLimit.text(limit[0], limit[1]).replace("-", " to ") + ". You are going " + Math.round(lastMph) + ".");
            } else if (!over && !Double.isNaN(lastMph) && lastMph <= limit[1]) overSaid = false;
        } else {
            overSaid = false;
            watch.update(now, Double.NaN, Double.NaN, 0);
        }
        if (warnView.getVisibility() == View.VISIBLE && System.currentTimeMillis() - lastWarnMs > WARN_SHOW_MS) warnView.setVisibility(View.GONE);
        refreshReadouts();
        pushMarks();
    }

    /** The speed-limit cell text for the readout bar: "35-40", or "--". */
    String limitText() { return limit == null ? "--" : SpeedLimit.text(limit[0], limit[1]); }

    boolean overLimit() { return limit != null && !Double.isNaN(lastMph) && lastMph > limit[1] + prefs.getInt(P_MARGIN, 5) && prefs.getBoolean(P_LIMIT_WARN, true); }

    private void warn(String text, int color, Runnable tap) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(12 * dp);
        warnView.setBackground(bg);
        warnView.setText(text);
        warnView.setVisibility(View.VISIBLE);
        warnView.setOnClickListener(tap == null ? null : v -> { warnView.setVisibility(View.GONE); tap.run(); });
        lastWarnMs = System.currentTimeMillis();
    }

    private void refreshReadouts() {
        if (headingText == null) return;
        headingText.setText(Double.isNaN(lastHeading) ? "Heading --" : OffRoad.compass16(lastHeading) + " " + Math.round(lastHeading) + "°");
        altText.setText(Double.isNaN(lastAltFt) ? "GPS altitude --" : "GPS altitude " + Math.round(lastAltFt) + " ft");
        slopeText.setText("Slope " + OffRoad.slopeText(lastSlope));
        double pinBrg = Double.NaN;
        if (truck != null && !Double.isNaN(lastLat)) {
            pinBrg = OffRoad.bearing(lastLat, lastLon, truck.lat, truck.lon);
            truckText.setText("Truck: " + OffRoad.toPinText(lastLat, lastLon, truck.lat, truck.lon));
        } else truckText.setText(truck == null ? "No truck pin" : "Truck pin saved (no GPS fix)");
        compass.set(lastHeading, pinBrg);
    }

    private String lastMarks = "";

    private void pushMarks() {
        if (!marksDirty) return;
        marksDirty = false;
        OffRoad.Marks m = new OffRoad.Marks();
        for (TrailNotes.Note n : notes) m.add(n.lat, n.lon, n.level.color, n.level.label);
        for (AlertPins.Spot s : alerts) m.add(s.lat, s.lon, OffRoad.alertColor(s.type), s.type.label);
        if (truck != null) m.add(truck.lat, truck.lon, OffRoad.TRUCK_COLOR, "Truck");
        for (FuelStops.Stop f : fuel) m.add(f.lat, f.lon, OffRoad.FUEL_COLOR, f.name.isEmpty() ? "Gas" : f.name);
        if (trip != null && tripSum != null) {
            for (double[] sp : tripSum.stopPoints) m.add(sp[0], sp[1], "#9aa7bd", "Stop " + Math.round(sp[2] / 60) + " min");
            if (replayFrac >= 0) { double[] p = TripSummary.at(trip, replayFrac); m.add(p[0], p[1], OffRoad.REPLAY_COLOR, ""); }
        }
        String j = m.json();
        if (!j.equals(lastMarks)) { lastMarks = j; surface.setOffroad(j); }
    }

    void onMapReady() { marksDirty = true; lastMarks = ""; pushMarks(); }

    void stop() { playing = false; main.removeCallbacksAndMessages(null); }

    // ---------------- the compass ----------------

    /** A small dial: the heading arrow at the top (the dial turns so the heading is up), N marked, and the truck's direction in cyan. Redrawn only when a figure changed. */
    private final class CompassView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private double heading = Double.NaN, pin = Double.NaN;

        CompassView(Context c) { super(c); }

        void set(double h, double pinBrg) {
            boolean same = (Double.isNaN(h) ? Double.isNaN(heading) : !Double.isNaN(heading) && Math.abs(h - heading) < 2)
                    && (Double.isNaN(pinBrg) ? Double.isNaN(pin) : !Double.isNaN(pin) && Math.abs(pinBrg - pin) < 2);
            if (same) return;
            heading = h;
            pin = pinBrg;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - 4 * dp;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * dp);
            p.setColor(EDGE);
            c.drawCircle(cx, cy, r, p);
            double rot = Double.isNaN(heading) ? 0 : heading;          // the dial turns so the way the Jeep points is up
            p.setStyle(Paint.Style.FILL);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(12 * dp);
            p.setColor(BAD);
            double na = Math.toRadians(-rot);
            c.drawText("N", cx + (float) (Math.sin(na) * (r - 11 * dp)), cy - (float) (Math.cos(na) * (r - 11 * dp)) + 4 * dp, p);
            p.setColor(TEXT);
            Path a = new Path();
            a.moveTo(cx, cy - r + 22 * dp);
            a.lineTo(cx - 7 * dp, cy + 8 * dp);
            a.lineTo(cx + 7 * dp, cy + 8 * dp);
            a.close();
            c.drawPath(a, p);
            if (!Double.isNaN(pin)) {
                double ang = Math.toRadians(pin - rot);
                p.setColor(0xff00c8ff);
                c.drawCircle(cx + (float) (Math.sin(ang) * (r - 6 * dp)), cy - (float) (Math.cos(ang) * (r - 6 * dp)), 6 * dp, p);
            }
        }
    }
}
