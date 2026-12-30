package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.HomeGlassUi.Glass;
import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.FuelUse;
import com.strickland.jeepdash.core.Param;
import com.strickland.jeepdash.core.Units;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The glass tiles gauge face: a page to the right of Home (swipe left on Home; swipe right or Back returns). One glass tile per
 * live value with a big thin number and a thin bar. Only real readings: a value with no fresh reading shows a dash. Plain
 * Views, and a tile redraws only when its text or bar changes.
 */
public class GaugeFaceActivity extends Activity implements ServiceConnection {
    private static final int BLUE = 0xFF5A8CFF, PURPLE = 0xFFA678FF, GREEN = 0xFF3DDC84;
    private static final long TICK_MS = 250;

    /** Not a reading from the car: gallons left worked out by FuelUse from what you entered (tap the tile to set it). */
    private static final String FUEL_LEFT = "fuel_left";

    /** id, title, unit shown, decimals, thousands separator, accent, bar from/to (in the shown unit), size class (0 hero, 1 medium, 2 small). */
    private static final Object[][] JEEP_TILES = {
            {"speed", "Speed", "mph", 0, false, BLUE, 0.0, 120.0, 0},
            {"rpm", "Engine speed", "rpm", 0, true, PURPLE, 0.0, 5200.0, 0},
            {"coolant", "Coolant", "°F", 0, false, GREEN, 100.0, 260.0, 1},
            {"batt_v", "Battery", "volts", 1, false, GREEN, 10.0, 16.0, 1},
            {"map_kpa", "Intake manifold", "inHg", 1, false, BLUE, 0.0, 30.0, 2},
            {"iat", "Intake air", "°F", 0, false, PURPLE, 40.0, 200.0, 2},
            {"ltft", "Fuel trim", "%", 1, false, GREEN, -35.0, 35.0, 2},
            {"throttle", "Throttle", "%", 0, false, BLUE, 0.0, 100.0, 3},
            {"load", "Engine load", "%", 0, false, PURPLE, 0.0, 100.0, 3},
            {FUEL_LEFT, "Fuel left (estimate)", "gal", 1, false, 0xFFFFB020, 0.0, 23.0, 3},
    };

    /** The Cayenne has no manifold pressure or long-term trim of the Jeep's kind: boost (combined) and the bank 1 trim take their places. */
    private static Object[][] tiles() {
        if (!Catalog.porsche()) return JEEP_TILES;
        Object[][] t = new Object[JEEP_TILES.length - 1][];       // no calculated tank level on the Cayenne's page
        for (int i = 0; i < t.length; i++) {
            Object[] o = JEEP_TILES[i].clone();
            if ("map_kpa".equals(o[0])) { o[0] = "boost_c"; o[1] = "Boost"; o[2] = "psi"; o[6] = -15.0; o[7] = 20.0; }
            else if ("ltft".equals(o[0])) { o[0] = "trim_1"; o[1] = "Fuel trim bank 1"; o[6] = -25.0; o[7] = 25.0; }
            t[i] = o;
        }
        return t;
    }
    private final Object[][] TILES = tiles();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Tile> tiles = new ArrayList<>();
    private final NightSensor night = new NightSensor(this::onNightChanged);
    private SharedPreferences prefs;
    private LinkService service;
    private boolean bound, day;
    private float dp;
    private android.view.GestureDetector swipes;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        swipes = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(MotionEvent a, MotionEvent e, float vx, float vy) {
                if (a == null || e == null) return false;
                float dx = e.getX() - a.getX(), dy = e.getY() - a.getY();
                if (dx > 160 * dp && Math.abs(dx) > 2 * Math.abs(dy) && vx > 0) { finish(); return true; }
                if (dx < -160 * dp && Math.abs(dx) > 2 * Math.abs(dy) && vx < 0) { startActivity(new Intent(GaugeFaceActivity.this, AmbientActivity.class)); return true; }
                return false;
            }
        });
        build();
    }

    private int px(float v) { return Math.round(v * dp); }

    private boolean dayNow() {
        String m = prefs.getString("home_day", HomeActivity.DAY_AUTO);
        if (HomeActivity.DAY_ON.equals(m)) return true;
        if (HomeActivity.DAY_OFF.equals(m)) return false;
        Boolean dark = night.dark();
        if (dark != null) return !dark;
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    private void onNightChanged() { if (day != dayNow()) build(); }

    private void build() {
        day = dayNow();
        Ink ink = new Ink(day);
        tiles.clear();
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        if (android.os.Build.VERSION.SDK_INT >= 23)
            getWindow().getDecorView().setSystemUiVisibility(day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                day ? new int[]{0xFFEEF0F5, 0xFFE4E3F2} : new int[]{0xFF0A0E28, 0xFF1A0A34}));
        root.setPadding(px(20), px(16), px(20), px(16));
        Ui.fitSystemBars(root);

        LinearLayout r1 = row(), r2 = row(), r3 = row();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        for (Object[] t : TILES) {
            Tile tile = new Tile(t, ink);
            tiles.add(tile);
            int cls = (Integer) t[8];
            if (cls == 0) r1.addView(tile.view, lp(1f, 0));
            else if (cls == 1) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1f);
                if (col.getChildCount() > 0) p.topMargin = px(12);
                col.addView(tile.view, p);
            } else if (cls == 2) r2.addView(tile.view, lp(1f, r2.getChildCount() > 0 ? 12 : 0));
            else r3.addView(tile.view, lp(1f, r3.getChildCount() > 0 ? 12 : 0));
        }
        r1.addView(col, lp(0.9f, 12));
        root.addView(r1, rowLp(2.2f, 0));
        root.addView(r2, rowLp(1.3f, 12));
        root.addView(r3, rowLp(0.85f, 12));
        setContentView(root);
        refresh();
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private LinearLayout.LayoutParams lp(float w, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, w);
        p.leftMargin = px(left);
        return p;
    }

    private LinearLayout.LayoutParams rowLp(float w, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, w);
        p.topMargin = px(top);
        return p;
    }

    // ---------------- one tile ----------------

    private final class Tile {
        final String id, title, unit, fmt;
        final boolean thousands;
        final double from, to;
        final int accent, cls;
        final LinearLayout view;
        final TextView value, unitView;
        final Bar bar;
        String shown = "";

        Tile(Object[] t, Ink ink) {
            id = (String) t[0]; title = (String) t[1]; unit = (String) t[2];
            fmt = "%." + t[3] + "f"; thousands = (Boolean) t[4]; accent = (Integer) t[5];
            from = (Double) t[6]; to = (Double) t[7]; cls = (Integer) t[8];
            view = new LinearLayout(GaugeFaceActivity.this);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(px(18), px(12), px(18), px(14));
            Glass g = new Glass(GaugeFaceActivity.this, ink, 22);
            g.tint(accent);
            view.setBackground(g);
            TextView name = new TextView(GaugeFaceActivity.this);
            name.setText(title);
            name.setTextColor(ink.dim);
            name.setTextSize(cls == 3 ? 14 : 15);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            view.addView(name, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout line = new LinearLayout(GaugeFaceActivity.this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.BOTTOM);
            value = new TextView(GaugeFaceActivity.this);
            value.setTextColor(ink.text);
            value.setTextSize(cls == 0 ? (id.equals("rpm") ? 84 : 104) : cls == 1 ? 44 : cls == 2 ? 46 : 34);
            value.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            value.setIncludeFontPadding(false);
            value.setText("–");
            line.addView(value, new LinearLayout.LayoutParams(-2, -2));
            TextView u = new TextView(GaugeFaceActivity.this);
            u.setText(unit);
            u.setTextColor(ink.faint);
            u.setTextSize(cls == 0 ? 20 : 15);
            unitView = u;
            u.setPadding(px(8), 0, 0, px(cls == 0 ? 14 : 6));
            line.addView(u, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams lpLine = new LinearLayout.LayoutParams(-1, 0, 1f);
            view.addView(line, lpLine);
            bar = new Bar(GaugeFaceActivity.this, ink, accent);
            view.addView(bar, new LinearLayout.LayoutParams(-1, px(5)));
            if (FUEL_LEFT.equals(id)) view.setOnClickListener(v -> FuelLevelDialog.show(GaugeFaceActivity.this, GaugeFaceActivity.this::refresh));
        }

        /** The value in the shown unit, or null when there is no fresh reading. */
        Double read() {
            if (FUEL_LEFT.equals(id)) return FuelStore.get(GaugeFaceActivity.this).levelGal();
            if (service == null) return null;
            Double v = service.values().get(id, LinkService.now());
            if (v == null) return null;
            Param p = Catalog.byId(id);
            if (p != null && "kPa".equals(p.unit) && "inHg".equals(unit)) return Units.convert(v, "kPa", "inHg");
            return v;
        }

        void update() {
            Double v = read();
            String s = v == null ? "–" : String.format(Locale.US, thousands ? "%,." + fmt.substring(2, 3) + "f" : fmt, v);
            if (v != null && fmt.equals("%.1f") && (id.equals("ltft") || id.equals("trim_1")) && v > 0) s = "+" + s;
            if (!s.equals(shown)) { shown = s; value.setText(s); }
            if (FUEL_LEFT.equals(id)) {
                FuelUse f = FuelStore.get(GaugeFaceActivity.this);
                Double range = f.rangeMiles();
                String u = v == null ? "tap to set" : "gal" + (range == null ? "" : " · ~" + Math.round(range / 5) * 5 + " mi")
                        + (f.levelIncomplete() ? " · may be less" : "");
                if (!u.contentEquals(unitView.getText())) unitView.setText(u);
                bar.set(v == null ? 0 : v / f.tankGal());
                return;
            }
            bar.set(v == null ? 0 : (v - from) / (to - from));
        }
    }

    /** A thin track with a filled share; redraws only when the share moves by more than a pixel or two. */
    private static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float frac = -1;

        Bar(Context c, Ink ink, int accent) {
            super(c);
            track.setColor(ink.day ? 0x22404A80 : 0x30FFFFFF);
            fill.setColor(accent);
        }

        void set(double f) {
            float n = (float) Math.max(0, Math.min(1, f));
            if (Math.abs(n - frac) < 0.004f) return;
            frac = n;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            r.set(0, 0, w, h);
            c.drawRoundRect(r, h / 2, h / 2, track);
            if (frac > 0) {
                r.set(0, 0, Math.max(h, w * frac), h);
                c.drawRoundRect(r, h / 2, h / 2, fill);
            }
        }
    }

    // ---------------- life ----------------

    private void refresh() {
        for (Tile t : tiles) t.update();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); main.postDelayed(this, TICK_MS); }
    };

    @Override
    protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        if (HomeActivity.DAY_AUTO.equals(prefs.getString("home_day", HomeActivity.DAY_AUTO))) night.start(this);
        main.post(tick);
    }

    @Override
    protected void onStop() {
        FacePreviews.save(this, "page_glass", getWindow().getDecorView());
        main.removeCallbacksAndMessages(null);
        night.stop();
        service = null;
        if (bound) { unbindService(this); bound = false; }
        super.onStop();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        Set<String> want = new LinkedHashSet<>();
        for (Object[] t : TILES) if (!FUEL_LEFT.equals(t[0])) want.add((String) t[0]);
        service.setActiveParams(want);
        service.refreshActive();
        refresh();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        swipes.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }
}
