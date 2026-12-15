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
import com.strickland.jeepdash.core.MapStyle;
import com.strickland.jeepdash.core.TrailLog;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The Map gauge (Jeep only): a MapLibre view in TextureView mode laid over the gauge's box on the dash, in the active look's map style
 * (dark, Holo cyan, XP light, 80s neon). It follows the Jeep (heading up or north up, set per gauge), draws the way back dots, and shows only
 * what the GPS reports. The 3D Holo view must keep its frame rate, so each map renders at {@link #FPS}, is stopped while the dash is
 * not on screen and while the layout is being edited (the box shows its dashed outline instead), and the touches go through it to the dash.
 * Checked twice a second against the layout, so adding, moving, resizing or deleting the gauge, or changing the look, needs no other hook.
 */
final class MapGauges {
    /** The most frames a second a gauge map draws: gentle on the GPU next to the Holo 3D truck. */
    static final int FPS = 12;
    private static final double ZOOM = 16;

    private final Activity activity;
    private final FrameLayout root;
    private final DashView dash;
    private final java.util.function.Supplier<LinkService> service;
    private final java.util.function.Supplier<String> look;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, GaugeMap> maps = new HashMap<>();
    private boolean running, asked, positionOn;
    private final float density;

    MapGauges(Activity a, FrameLayout root, DashView dash, java.util.function.Supplier<LinkService> service, java.util.function.Supplier<String> look) {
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
            gm.box.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                gm.surface.start();
                gm.surface.setTheme(theme);
                gm.dress(theme, g.mapHeadingUp());
                gm.update(s, g.mapHeadingUp());
            } else {
                gm.surface.stop();
            }
        }
    }

    /** One gauge's map, its frame and its small labels. Touches pass through it. */
    private static final class GaugeMap {
        final FrameLayout box;
        final MapSurface surface;
        final TextView title, note, credit;
        final GradientDrawable frame = new GradientDrawable();
        boolean haveCentered;
        int backCount = -1;
        long lastBack;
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
            surface = new MapSurface(c, true, 39.5, -98.35, 3.5);
            surface.setInteractive(false);
            surface.setMaxFps(FPS);
            box.addView(surface, new FrameLayout.LayoutParams(-1, -1));
            title = label(c, 11, d);
            box.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
            note = label(c, 13, d);
            note.setVisibility(View.GONE);
            box.addView(note, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            credit = label(c, 8, d);
            credit.setText(MapLimits.ATTRIBUTION);       // always on screen
            box.addView(credit, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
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
        }

        void update(LinkService s, boolean headingUp) {
            if (s == null) return;
            LiveValues v = s.values();
            long now = LinkService.now();
            Double lat = v.get(DrivePositions.LAT, now), lon = v.get(DrivePositions.LON, now), brg = v.get(DrivePositions.BEARING, now);
            if (lat != null && lon != null) {
                note.setVisibility(View.GONE);
                surface.setMe(lat, lon, brg == null ? 0 : brg);
                if (surface.ready()) {
                    surface.center(lat, lon, headingUp && brg != null ? brg : Double.NaN, ZOOM, haveCentered);
                    haveCentered = true;
                }
            } else {
                surface.clearMe();
                note.setText(GpsFeed.usable(box.getContext()) ? "Waiting for GPS" : "Location is off");
                note.setVisibility(View.VISIBLE);
            }
            TrailLog wb = s.wayBack();
            int n = wb.size();
            if (n != backCount && now - lastBack > 2000) {
                lastBack = now;
                backCount = n;
                List<TrailLog.Point> pts = wb.points();
                double[] la = new double[pts.size()], lo = new double[pts.size()];
                for (int i = 0; i < la.length; i++) { la[i] = pts.get(i).lat; lo[i] = pts.get(i).lon; }
                surface.setWayBack(MapGeoJson.line(la, lo, la.length));
            }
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
