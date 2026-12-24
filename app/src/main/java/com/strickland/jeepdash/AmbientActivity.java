package com.strickland.jeepdash;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.HomeGlassUi.Glass;
import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.Param;
import com.strickland.jeepdash.core.Units;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The ambient gauge face: a soft colour field that says how the engine is (green normal, amber warm or low volts, red hot or
 * charging badly, blue with no engine link), one huge thin speed number, and five quiet chips. The field is drawn once per
 * colour and only moves in a short fade when the engine's state changes; the numbers change only when a reading does.
 * Only real readings: no fresh reading shows a dash.
 */
public class AmbientActivity extends Activity implements ServiceConnection {
    private static final int NORMAL = 0xFF28A878, WARM = 0xFFE0952A, HOT = 0xFFD8443A, NOLINK = 0xFF3A5FC8;
    private static final long TICK_MS = 250, FADE_MS = 800;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final NightSensor night = new NightSensor(this::onNightChanged);
    private SharedPreferences prefs;
    private LinkService service;
    private boolean bound, day;
    private float dp;
    private Field field;
    private TextView status, speed;
    private final TextView[] chips = new TextView[5];
    private final String[] chipShown = new String[5];
    private String statusShown = "", speedShown = "";
    private int stateColor = NOLINK;
    private android.view.GestureDetector swipes;

    private static final String[] CHIP_IDS_JEEP = {"rpm", "coolant", "batt_v", "map_kpa", "iat"};
    private static final String[] CHIP_UNITS_JEEP = {"rpm", "°F coolant", "volts", "inHg", "°F air"};
    /** The Cayenne has no manifold pressure: its boost (combined) takes the place. */
    private final String[] CHIP_IDS = Catalog.porsche() ? new String[]{"rpm", "coolant", "batt_v", "boost_c", "iat"} : CHIP_IDS_JEEP;
    private final String[] CHIP_UNITS = Catalog.porsche() ? new String[]{"rpm", "°F coolant", "volts", "psi boost", "°F air"} : CHIP_UNITS_JEEP;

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
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        if (android.os.Build.VERSION.SDK_INT >= 23)
            getWindow().getDecorView().setSystemUiVisibility(day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
        FrameLayout stack = new FrameLayout(this);
        field = new Field(this, ink);
        field.setColor(stateColor);
        stack.addView(field, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(px(24), px(20), px(24), px(20));
        Ui.fitSystemBars(col);

        status = text(ink.text, 20, "sans-serif-medium");
        status.setText("No engine link");
        statusShown = "No engine link";
        col.addView(status, new LinearLayout.LayoutParams(-2, -2));
        speed = text(ink.text, 190, "sans-serif-thin");
        speed.setText("–");
        speed.setIncludeFontPadding(false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, 0, 1f);
        sp.gravity = Gravity.CENTER_HORIZONTAL;
        speed.setGravity(Gravity.CENTER);
        col.addView(speed, sp);
        TextView mph = text(ink.dim, 20, "sans-serif");
        mph.setText("mph");
        col.addView(mph, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 5; i++) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.VERTICAL);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(px(10), px(10), px(10), px(10));
            Glass g = new Glass(this, ink, 30);
            g.tint(stateColor);
            chip.setBackground(g);
            chips[i] = text(ink.text, 22, "sans-serif-medium");
            chips[i].setText("–");
            chipShown[i] = "–";
            chip.addView(chips[i], new LinearLayout.LayoutParams(-2, -2));
            TextView u = text(ink.faint, 12, "sans-serif");
            u.setText(CHIP_UNITS[i]);
            chip.addView(u, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, px(64), 1f);
            if (i > 0) cp.leftMargin = px(10);
            row.addView(chip, cp);
        }
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = px(14);
        col.addView(row, rp);
        stack.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(stack);
        refresh();
    }

    private TextView text(int color, float sp, String face) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setTypeface(Typeface.create(face, Typeface.NORMAL));
        return t;
    }

    // ---------------- the colour field ----------------

    /** Two soft glows over the page background, redrawn only while the colour fades. */
    private static final class Field extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Ink ink;
        private int color = NOLINK;
        private ValueAnimator fade;

        Field(Context c, Ink ink) { super(c); this.ink = ink; }

        void setColor(int c) { color = c; invalidate(); }

        void fadeTo(int target) {
            if (fade != null) fade.cancel();
            final int from = color;
            fade = ValueAnimator.ofFloat(0, 1);
            fade.setDuration(FADE_MS);
            fade.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                color = Color.argb(255, lerp(Color.red(from), Color.red(target), f), lerp(Color.green(from), Color.green(target), f), lerp(Color.blue(from), Color.blue(target), f));
                invalidate();
            });
            fade.start();
        }

        private static int lerp(int a, int b, float f) { return Math.round(a + (b - a) * f); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            c.drawColor(ink.bg);
            int a = ink.day ? 0x66 : 0x96;
            paint.setShader(new RadialGradient(w * 0.5f, h * 0.62f, Math.max(w, h) * 0.55f, (color & 0xFFFFFF) | (a << 24), color & 0xFFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(w * 0.95f, 0, Math.max(w, h) * 0.4f, 0x70285AC8 & (ink.day ? 0x66FFFFFF : 0xFFFFFFFF), 0x00285AC8, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }
    }

    // ---------------- values ----------------

    private Double read(String id) {
        if (service == null) return null;
        Double v = service.values().get(id, LinkService.now());
        if (v == null) return null;
        Param p = Catalog.byId(id);
        if (p != null && "kPa".equals(p.unit) && "map_kpa".equals(id)) return Units.convert(v, "kPa", "inHg");
        return v;
    }

    /** The state colour and its one line, from the readings the engine computer gave just now. */
    private void refresh() {
        Double sp = read("speed"), rpm = read("rpm"), cool = read("coolant"), volts = read("batt_v");
        int color;
        String line;
        if (service == null || service.status() != LinkService.Status.LIVE) { color = NOLINK; line = "No engine link"; }
        else if (cool != null && cool >= 245) { color = HOT; line = "Engine hot"; }
        else if (volts != null && rpm != null && rpm > 600 && volts < 12.0) { color = HOT; line = "Charging low"; }
        else if (cool != null && cool >= 230) { color = WARM; line = "Running warm"; }
        else if (volts != null && rpm != null && rpm > 600 && volts < 12.8) { color = WARM; line = "Battery a little low"; }
        else { color = NORMAL; line = "All normal"; }
        if (color != stateColor) {
            stateColor = color;
            field.fadeTo(color);
            // chips follow the same colour, a step at a time with the field
            for (TextView t : chips) ((Glass) ((View) t.getParent()).getBackground()).tint(color);
        }
        if (!line.equals(statusShown)) { statusShown = line; status.setText(line); }
        String s = sp == null ? "–" : String.format(Locale.US, "%.0f", sp);
        if (!s.equals(speedShown)) { speedShown = s; speed.setText(s); }
        for (int i = 0; i < 5; i++) {
            Double v = read(CHIP_IDS[i]);
            String t = v == null ? "–" : String.format(Locale.US, i == 0 ? "%,.0f" : i == 2 || i == 3 ? "%.1f" : "%.0f", v);
            if (!t.equals(chipShown[i])) { chipShown[i] = t; chips[i].setText(t); }
        }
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
        FacePreviews.save(this, "page_ambient", getWindow().getDecorView());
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
        want.add("speed");
        for (String id : CHIP_IDS) want.add(id);
        service.setActiveParams(want);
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
