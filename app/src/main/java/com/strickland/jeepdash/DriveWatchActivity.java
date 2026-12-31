package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.DriveWatch;
import com.strickland.jeepdash.core.DriveWatch.Level;
import com.strickland.jeepdash.core.EngineComputer;
import com.strickland.jeepdash.core.TransLog;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The drive watch: one page for the first drives on the Ram computer (and the 5.9 as the baseline). Fuel trim, timing, coolant,
 * trans temp, idle and battery, each with the 5.9's normal band, and a banner that turns amber or red when one leaves what the 5.9
 * itself showed in Dan's drive logs (rules and limits: {@link DriveWatch}). A reading that stops arriving says "No reading".
 * There is no knock detection in either computer and nothing here implies any. Drawn by hand and only when the text changes.
 */
public class DriveWatchActivity extends Activity implements ServiceConnection {
    private static final long TICK_MS = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final NightSensor night = new NightSensor(this::onNightChanged);
    private final DriveWatch watch = new DriveWatch();
    private SharedPreferences prefs;
    private LinkService service;
    private boolean bound, day;
    private WatchView view;
    private long startedMs;
    private String shown = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        build();
    }

    private boolean dayNow() {
        String m = prefs.getString("home_day", HomeActivity.DAY_AUTO);
        if (HomeActivity.DAY_ON.equals(m)) return true;
        if (HomeActivity.DAY_OFF.equals(m)) return false;
        Boolean dark = night.dark();
        if (dark != null) return !dark;
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    private void onNightChanged() { if (day != dayNow()) { build(); shown = ""; } }

    private void build() {
        day = dayNow();
        Ink ink = new Ink(day);
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        if (android.os.Build.VERSION.SDK_INT >= 23)
            getWindow().getDecorView().setSystemUiVisibility(day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
        FrameLayout root = new FrameLayout(this);
        view = new WatchView(this, ink);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        Ui.fitSystemBars(root);
        setContentView(root);
    }

    private Double read(String id) {
        return service == null ? null : service.values().get(id, LinkService.now());
    }

    private void refresh() {
        boolean live = service != null && service.status() == LinkService.Status.LIVE;
        DriveWatch.Snapshot s = new DriveWatch.Snapshot();
        if (live) {
            s.rpm = read("rpm"); s.speed = read("speed"); s.throttle = read("throttle"); s.mapKpa = read("map_kpa");
            s.spark = read("spark"); s.stft = read("stft"); s.ltft = read("ltft"); s.coolant = read("coolant");
            s.trans = read(TransLog.TEMP); s.volts = read("batt_v");
        }
        watch.update(s, LinkService.now());
        StringBuilder sig = new StringBuilder(watch.banner()).append(live);
        for (DriveWatch.Row r : watch.rows()) sig.append('|').append(r.level).append(r.value).append(r.detail).append(r.worst);
        String foot = footer(s, live);
        sig.append(foot);
        if (sig.toString().equals(shown)) return;
        shown = sig.toString();
        view.set(watch, live, foot);
    }

    private String footer(DriveWatch.Snapshot s, boolean live) {
        if (!live) return "No engine link";
        String comp = EngineComputer.current().name;
        long min = (System.currentTimeMillis() - startedMs) / 60_000;
        return String.format(Locale.US, "%s   ·   %s   ·   %s   ·   %s, %d min",
                s.rpm == null ? "– rpm" : String.format(Locale.US, "%.0f rpm", s.rpm),
                s.speed == null ? "– mph" : String.format(Locale.US, "%.0f mph", s.speed),
                s.mapKpa == null ? "MAP –" : String.format(Locale.US, "MAP %.0f kPa", s.mapKpa), comp, min);
    }

    // ---------------- drawing ----------------

    private static final class WatchView extends View {
        private final Ink ink;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private DriveWatch watch;
        private boolean live;
        private String footer = "";

        WatchView(Context c, Ink ink) { super(c); this.ink = ink; }

        void set(DriveWatch w, boolean live, String footer) { this.watch = w; this.live = live; this.footer = footer; invalidate(); }

        private int color(Level l) {
            switch (l) {
                case ALERT: return ink.bad;
                case WARN: return ink.warn;
                case OK: return ink.good;
                default: return ink.faint;
            }
        }

        private void text(Canvas c, String t, float x, float y, float size, int col, boolean bold, Paint.Align a) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(col);
            p.setTextSize(size);
            p.setTextAlign(a);
            p.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif-light", Typeface.NORMAL));
            c.drawText(t, x, y, p);
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(ink.bg);
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            float pad = 20 * d, u = Math.min(w / 900f, h / 560f) * d * 1f;
            if (watch == null) return;
            // banner
            Level o = live ? watch.overall() : Level.NO_DATA;
            int bc = color(o);
            float bh = 56 * u;
            r.set(pad, pad, w - pad, pad + bh);
            p.setStyle(Paint.Style.FILL);
            p.setColor((bc & 0xFFFFFF) | (o == Level.OK || o == Level.NO_DATA ? 0x22000000 : o == Level.WARN ? 0x55000000 : 0x99000000));
            c.drawRoundRect(r, 18 * u, 18 * u, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * u); p.setColor(bc);
            c.drawRoundRect(r, 18 * u, 18 * u, p);
            String bt = !live ? "No engine link" : watch.banner();
            text(c, bt, pad + 20 * u, pad + bh * 0.66f, 26 * u, o == Level.OK || o == Level.NO_DATA ? ink.text : (day() ? ink.text : 0xFFFFFFFF), true, Paint.Align.LEFT);
            // rows
            List<DriveWatch.Row> rows = watch.rows();
            float top = pad + bh + 12 * u, bottom = h - pad - 26 * u;
            float rh = (bottom - top) / rows.size();
            for (int i = 0; i < rows.size(); i++) {
                DriveWatch.Row row = rows.get(i);
                Level l = live ? row.level : Level.NO_DATA;
                int col = color(l);
                float y0 = top + i * rh;
                r.set(pad, y0 + 4 * u, w - pad, y0 + rh - 4 * u);
                p.setStyle(Paint.Style.FILL);
                p.setColor(l == Level.WARN ? 0x30FFB340 : l == Level.ALERT ? 0x40FF5A4E : ink.panel);
                c.drawRoundRect(r, 18 * u, 18 * u, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(l == Level.WARN || l == Level.ALERT ? 2 * u : 1 * d()); p.setColor(l == Level.WARN || l == Level.ALERT ? col : ink.panelEdge);
                c.drawRoundRect(r, 18 * u, 18 * u, p);
                float cy = (r.top + r.bottom) / 2;
                p.setStyle(Paint.Style.FILL); p.setColor(col);
                c.drawCircle(r.left + 22 * u, cy, 7 * u, p);
                text(c, row.label, r.left + 40 * u, cy + 8 * u, 22 * u, ink.dim, false, Paint.Align.LEFT);
                boolean none = !live || l == Level.NO_DATA;
                text(c, none ? "No reading" : row.value, r.left + 230 * u, cy + (none ? 10 : 18) * u, (none ? 26 : 40) * u, none ? ink.dim : ink.text, false, Paint.Align.LEFT);
                float bx0 = r.left + 480 * u, bx1 = r.right - 24 * u, by = cy - 8 * u;
                drawBar(c, row, bx0, bx1, by, u, none);
                String sub = none ? row.detail : row.detail + (row.worst.isEmpty() ? "" : "  ·  " + row.worst);
                text(c, sub, bx0, cy + 28 * u, 16 * u, l == Level.WARN ? ink.warn : l == Level.ALERT ? ink.bad : ink.faint, false, Paint.Align.LEFT);
            }
            text(c, footer, w / 2, h - pad + 2 * u, 16 * u, ink.faint, false, Paint.Align.CENTER);
        }

        private float d() { return getResources().getDisplayMetrics().density; }
        private boolean day() { return ink.day; }

        private void drawBar(Canvas c, DriveWatch.Row row, float x0, float x1, float y, float u, boolean none) {
            double[] b = DriveWatch.band(row.id);
            p.setStyle(Paint.Style.FILL);
            p.setColor(ink.chip);
            r.set(x0, y - 5 * u, x1, y + 5 * u);
            c.drawRoundRect(r, 5 * u, 5 * u, p);
            float a = (float) (x0 + (b[2] - b[0]) / (b[1] - b[0]) * (x1 - x0)), z = (float) (x0 + (b[3] - b[0]) / (b[1] - b[0]) * (x1 - x0));
            p.setColor((ink.good & 0xFFFFFF) | 0x77000000);
            r.set(a, y - 5 * u, z, y + 5 * u);
            c.drawRoundRect(r, 5 * u, 5 * u, p);
            if (!none && row.number != null) {
                double f = Math.max(0, Math.min(1, (row.number - b[0]) / (b[1] - b[0])));
                float x = (float) (x0 + f * (x1 - x0));
                p.setColor(ink.text);
                r.set(x - 3 * u, y - 13 * u, x + 3 * u, y + 13 * u);
                c.drawRoundRect(r, 3 * u, 3 * u, p);
            }
        }
    }

    // ---------------- lifecycle ----------------

    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); main.postDelayed(this, TICK_MS); }
    };

    @Override
    protected void onStart() {
        super.onStart();
        startedMs = System.currentTimeMillis();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        if (HomeActivity.DAY_AUTO.equals(prefs.getString("home_day", HomeActivity.DAY_AUTO))) night.start(this);
        main.post(tick);
    }

    @Override
    protected void onStop() {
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
        for (String id : new String[]{"rpm", "speed", "throttle", "map_kpa", "spark", "stft", "ltft", "coolant", TransLog.TEMP, "batt_v"}) want.add(id);
        service.setActiveParams(want);
        service.refreshActive();
        refresh();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }
}
