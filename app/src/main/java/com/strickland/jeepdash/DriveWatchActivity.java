package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.DriveWatch;
import com.strickland.jeepdash.core.EngineComputer;
import com.strickland.jeepdash.core.TransLog;

import java.util.LinkedHashSet;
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
    private DriveWatchView view;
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
        view = new DriveWatchView(this, ink);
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
        view.set(watch.rows(), watch.overall(), watch.banner(), foot, live);
    }

    private String footer(DriveWatch.Snapshot s, boolean live) {
        if (!live) return "";
        String comp = EngineComputer.current().name;
        long min = (System.currentTimeMillis() - startedMs) / 60_000;
        return String.format(Locale.US, "%s   ·   %s   ·   %s   ·   %s, %d min",
                s.rpm == null ? "– rpm" : String.format(Locale.US, "%.0f rpm", s.rpm),
                s.speed == null ? "– mph" : String.format(Locale.US, "%.0f mph", s.speed),
                s.mapKpa == null ? "MAP –" : String.format(Locale.US, "MAP %.0f kPa", s.mapKpa), comp, min);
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
