package com.strickland.jeepdash;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.GaugeSpec;
import com.strickland.jeepdash.core.Layout;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapGeoJson;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapPerf;
import com.strickland.jeepdash.core.NavRoute;
import com.strickland.jeepdash.core.NavTracker;
import com.strickland.jeepdash.core.MapStyle;
import com.strickland.jeepdash.core.TrailLog;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The Map gauge (Jeep only): a MapLibre view in TextureView mode laid over the gauge's box on the dash, in the active look's map style
 * (dark, Holo cyan, XP light, 80s neon). It follows the Jeep (heading up or north up, set per gauge), draws the way back dots, and shows only
 * what the GPS reports. The 3D Holo view must keep its frame rate, so each map renders slowly (see below), is stopped while the dash is
 * not on screen and while the layout is being edited (the box shows its dashed outline instead), and the touches go through it to the dash.
 * Checked twice a second against the layout, so adding, moving, resizing or deleting the gauge, or changing the look, needs no other hook.
 *
 * The drawing budget (core MapPerf, tuned for the tablet's small graphics chip): the map is drawn into a picture
 * {@link MapPerf#GAUGE_RENDER_SCALE} of the gauge's size each way and stretched to fit, at most {@link MapPerf#GAUGE_FPS} frames a
 * second, and while the Holo 3D scene is running at its full rate it stops gliding and only steps to the new position once a second.
 * With a route active (see {@link Nav}) the gauge draws the route line and shows the next turn across its top.
 */
final class MapGauges {
    private static final double ZOOM = 16;

    private final Activity activity;
    private final FrameLayout root;
    private final DashView dash;
    private final java.util.function.Supplier<LinkService> service;
    private final java.util.function.Supplier<String> look;
    private final java.util.function.BooleanSupplier holoFullRate;
    private final Nav nav;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, GaugeMap> maps = new HashMap<>();
    private boolean running, asked, positionOn;
    private final float density;

    /** holoFullRate says whether the Holo 3D scene is drawing at its full rate right now (read from the scene's own public state). */
    MapGauges(Activity a, FrameLayout root, DashView dash, java.util.function.Supplier<LinkService> service, java.util.function.Supplier<String> look,
              java.util.function.BooleanSupplier holoFullRate) {
        this.holoFullRate = holoFullRate;
        this.nav = Nav.get(a);
        this.activity = a;
        this.root = root;
        this.dash = dash;
        this.service = service;
        this.look = look;
        density = a.getResources().getDisplayMetrics().density;
    }

    void start() {
        if (running) return;
        running = true;
        main.post(this::tick);
    }

    /** The dash left the screen: every map stops (no GL work, no GPS). */
    void stop() {
        running = false;
        main.removeCallbacksAndMessages(null);
        for (GaugeMap g : maps.values()) {
            g.surface.destroy();
            root.removeView(g.box);
        }
        maps.clear();
        LinkService s = service.get();
        if (s != null && positionOn) s.wantPosition("gauge", false);
        positionOn = false;
    }

    private void tick() {
        if (!running) return;
        try {
            sync();
        } catch (RuntimeException e) {
            Diag.info("MAP", "map gauge update failed: " + e);
        }
        main.postDelayed(this::tick, 500);
    }

    private void sync() {
        Layout l = dash.layout();
        boolean editing = dash.chrome.editing;
        boolean jeep = com.strickland.jeepdash.core.Catalog.vehicle() == com.strickland.jeepdash.core.Vehicle.JEEP;
        java.util.Set<String> want = new java.util.HashSet<>();
        if (l != null && jeep) for (GaugeSpec g : l.gauges) if (g.isMap()) want.add(g.key);
        for (Iterator<Map.Entry<String, GaugeMap>> it = maps.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, GaugeMap> e = it.next();
            if (!want.contains(e.getKey())) {
                e.getValue().surface.destroy();
                root.removeView(e.getValue().box);
                it.remove();
            }
        }
        LinkService s = service.get();
        boolean show = !want.isEmpty() && !editing && "gauges".equals(dash.chrome.tab);
        if (s != null) {
            if (show && !positionOn && GpsFeed.usable(activity)) positionOn = s.wantPosition("gauge", true);
            else if (!show && positionOn) { s.wantPosition("gauge", false); positionOn = false; }
        }
        if (show && !GpsFeed.usable(activity) && !asked) {
            asked = true;
            if (activity.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                activity.requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 22);
        }
        if (l == null) return;
        MapStyle.Theme theme = MapStyle.forLook(look.get());
        boolean holo = false;
        try {
            holo = show && holoFullRate != null && holoFullRate.getAsBoolean();
        } catch (RuntimeException ignored) {
            // the scene is going away: treat it as not running
        }
        for (GaugeSpec g : l.gauges) {
            if (!g.isMap() || !jeep) continue;
            GaugeMap gm = maps.get(g.key);
            if (gm == null) {
                gm = new GaugeMap(activity, density);
                maps.put(g.key, gm);
                root.addView(gm.box, new FrameLayout.LayoutParams(1, 1));
            }
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) gm.box.getLayoutParams();
            int w = Math.round(g.w * density), h = Math.round(g.h * density), x = Math.round(g.x * density), y = Math.round(g.y * density);
            if (lp.width != w || lp.height != h || lp.leftMargin != x || lp.topMargin != y) {
                lp.width = w;
                lp.height = h;
                lp.leftMargin = x;
                lp.topMargin = y;
                gm.box.setLayoutParams(lp);
            }
            gm.size(w, h);
            gm.box.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                gm.surface.start();
                gm.surface.setTheme(theme);
                gm.dress(theme, g.mapHeadingUp());
                gm.update(s, g.mapHeadingUp(), holo, nav);
            } else {
                gm.surface.stop();
            }
        }
    }

    /** One gauge's map, its frame and its small labels. Touches pass through it. */
    private static final class GaugeMap {
        final FrameLayout box;
        final MapSurface surface;
        final TextView title, note, credit, turn;
        final GradientDrawable frame = new GradientDrawable();
        boolean haveCentered;
        int backCount = -1, navVersion = -1, navFrom = -1;
        double navPushedAlong = -1e9;
        long lastBack, lastStep;
        MapStyle.Theme dressed;
        boolean dressedUp;

        GaugeMap(Context c, float d) {
            box = new FrameLayout(c) {
                @Override public boolean dispatchTouchEvent(MotionEvent e) { return false; }      // a gauge is looked at, not touched: the dash gets the touch
            };
            final float r = 14 * d;
            box.setBackground(frame);
            box.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
            });
            box.setClipToOutline(true);
            // a smaller picture, stretched: the map view is laid out at GAUGE_RENDER_SCALE of the box and scaled back up from its corner,
            // with the pixel ratio lowered by the same factor so roads and names keep their size
            final float k = MapPerf.GAUGE_RENDER_SCALE;
            surface = new MapSurface(c, true, 39.5, -98.35, 3.5, d * k);
            surface.setInteractive(false);
            surface.setMaxFps(MapPerf.GAUGE_FPS);
            surface.setPivotX(0);
            surface.setPivotY(0);
            surface.setScaleX(1 / k);
            surface.setScaleY(1 / k);
            box.addView(surface, new FrameLayout.LayoutParams(1, 1));
            title = label(c, 11, d);
            box.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
            note = label(c, 13, d);
            note.setVisibility(View.GONE);
            box.addView(note, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            turn = label(c, 15, d);
            turn.setVisibility(View.GONE);
            turn.setGravity(Gravity.CENTER);
            turn.setMaxLines(2);
            GradientDrawable tb = new GradientDrawable();
            tb.setColor(0xf01b7a3d);
            tb.setCornerRadius(10 * d);
            turn.setBackground(tb);
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
            tl.setMargins(Math.round(8 * d), Math.round(8 * d), Math.round(8 * d), 0);
            box.addView(turn, tl);
            credit = label(c, 8, d);
            credit.setText(MapLimits.ATTRIBUTION);       // always on screen
            box.addView(credit, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        }

        /** The map picture's size for a box of w by h pixels (the box stretches it back up). */
        void size(int w, int h) {
            int sw = Math.max(1, Math.round(w * MapPerf.GAUGE_RENDER_SCALE)), sh = Math.max(1, Math.round(h * MapPerf.GAUGE_RENDER_SCALE));
            FrameLayout.LayoutParams sl = (FrameLayout.LayoutParams) surface.getLayoutParams();
            if (sl.width == sw && sl.height == sh) return;
            sl.width = sw;
            sl.height = sh;
            surface.setLayoutParams(sl);
        }

        private static TextView label(Context c, int sp, float d) {
            TextView t = new TextView(c);
            t.setTextSize(sp);
            t.setTextColor(Color.WHITE);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setShadowLayer(3 * d, 0, 0, Color.BLACK);
            t.setPadding(Math.round(8 * d), Math.round(4 * d), Math.round(8 * d), Math.round(4 * d));
            return t;
        }

        void dress(MapStyle.Theme t, boolean up) {
            if (t == dressed && up == dressedUp) return;
            dressed = t;
            dressedUp = up;
            frame.setColor(Color.TRANSPARENT);
            frame.setCornerRadius(14 * box.getResources().getDisplayMetrics().density);
            frame.setStroke(Math.round(2.5f * box.getResources().getDisplayMetrics().density), border(t));
            title.setText("MAP · " + (up ? "FOLLOW" : "NORTH UP"));
            int ink = t == MapStyle.Theme.XP ? 0xff1d2b3a : Color.WHITE;
            int halo = t == MapStyle.Theme.XP ? Color.WHITE : Color.BLACK;
            for (TextView v : new TextView[]{title, note, credit}) { v.setTextColor(ink); v.setShadowLayer(3 * box.getResources().getDisplayMetrics().density, 0, 0, halo); }
            turn.setTextColor(Color.WHITE);
        }

        void update(LinkService s, boolean headingUp, boolean holoFullRate, Nav nav) {
            if (s == null) return;
            LiveValues v = s.values();
            long now = LinkService.now();
            surface.setMaxFps(MapPerf.gaugeFps(holoFullRate));
            route(nav);
            // while the 3D scene runs at its full rate the map only steps once in GAUGE_HOLO_STEP_MS, without gliding (one drawn frame)
            boolean stepNow = !holoFullRate || now - lastStep >= MapPerf.GAUGE_HOLO_STEP_MS;
            Double lat = v.get(DrivePositions.LAT, now), lon = v.get(DrivePositions.LON, now), brg = v.get(DrivePositions.BEARING, now);
            if (lat != null && lon != null) {
                note.setVisibility(View.GONE);
                if (stepNow) {
                    lastStep = now;
                    surface.setMe(lat, lon, brg == null ? 0 : brg);
                    if (surface.ready()) {
                        surface.center(lat, lon, headingUp && brg != null ? brg : Double.NaN, ZOOM, haveCentered && !holoFullRate);
                        haveCentered = true;
                    }
                }
            } else {
                surface.clearMe();
                note.setText(GpsFeed.usable(box.getContext()) && GpsFeed.locationOn(box.getContext()) ? "Waiting for GPS" : "Location is off");
                note.setVisibility(View.VISIBLE);
            }
            TrailLog wb = s.wayBack();
            int n = wb.size();
            if (n != backCount && now - lastBack > MapPerf.BACK_PUSH_MS * (holoFullRate ? 3 : 1)) {
                lastBack = now;
                backCount = n;
                List<TrailLog.Point> pts = wb.points();
                double[] la = new double[pts.size()], lo = new double[pts.size()];
                for (int i = 0; i < la.length; i++) { la[i] = pts.get(i).lat; lo[i] = pts.get(i).lon; }
                surface.setWayBack(MapGeoJson.line(la, lo, la.length, MapPerf.SIMPLIFY_BACK_M));
            }
        }

        /** The route line and the next-turn strip, from the app's one navigation. */
        private void route(Nav nav) {
            NavRoute r = nav.route();
            NavTracker t = nav.tracker();
            if (nav.version() != navVersion) {
                navVersion = nav.version();
                navFrom = -1;
                navPushedAlong = -1e9;
                if (r == null) surface.setRoute(MapGeoJson.EMPTY);
            }
            if (r == null) {
                if (turn.getVisibility() != View.GONE) turn.setVisibility(View.GONE);
                title.setVisibility(View.VISIBLE);
                return;
            }
            int from = t != null && t.matched() ? t.segment() : 0;
            double along = t != null && t.matched() ? t.alongM() : 0;
            if (navFrom < 0 || along - navPushedAlong >= MapPerf.ROUTE_PUSH_M * 2 && from != navFrom) {
                navFrom = from;
                navPushedAlong = along;
                surface.setRoute(MapGeoJson.route(r, from, MapPerf.SIMPLIFY_ROUTE_M * 2));
            }
            String text = nav.bannerHead() + "  ·  " + nav.bannerText();
            if (!text.contentEquals(turn.getText())) turn.setText(text);
            if (turn.getVisibility() != View.VISIBLE) turn.setVisibility(View.VISIBLE);
            title.setVisibility(View.GONE);          // the turn strip takes the title's place
        }
    }

    /** The frame color of each look. */
    static int border(MapStyle.Theme t) {
        switch (t) {
            case HOLO: return 0xff29d3ff;
            case XP: return 0xff3a6ea5;
            case RETRO: return 0xffff2bd6;
            default: return 0xff4a5568;
        }
    }
}
