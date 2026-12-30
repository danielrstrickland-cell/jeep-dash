package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.CodeDrives;
import com.strickland.jeepdash.core.GaugeSpec;
import com.strickland.jeepdash.core.HoloFace;
import com.strickland.jeepdash.core.LayoutCodec;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.NightHours;
import com.strickland.jeepdash.core.Replay;
import com.strickland.jeepdash.theme.GtTheme;
import com.strickland.jeepdash.theme.JeepTheme;
import com.strickland.jeepdash.theme.RetroTheme;
import com.strickland.jeepdash.theme.SilveradoTheme;
import com.strickland.jeepdash.theme.Theme;
import com.strickland.jeepdash.theme.WatchTheme;
import com.strickland.jeepdash.theme.XpTheme;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.ByteArrayOutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * Plays a saved drive log or capture back on the dash faces. It has its own LiveValues, filled only from the file, and
 * never gives them to the link service: no alerts, stall watch, fuel left, trip, performance tracking, recording or
 * Jeep Tune feed ever sees them. It only watches the link, without starting it, and closes when live data arrives.
 */
public class ReplayActivity extends Activity implements DashView.Host, ServiceConnection, LinkService.Listener {
    static final String EXTRA_WHERE = "where", EXTRA_NAME = "name";
    private static final int AMBER = 0xFFFFB020;
    private static final int[] SPEEDS = {1, 4, 16};
    private static final long TICK_MS = 100, LEAD_MS = 15000;

    static Intent intent(Context c, CenterLogs.Entry e) {
        return new Intent(c, ReplayActivity.class).putExtra(EXTRA_WHERE, e.where).putExtra(EXTRA_NAME, e.name);
    }

    /** This vehicle's drive logs and captures. */
    static boolean canReplay(CenterLogs.Entry e) {
        boolean kind = e.kind == CenterLogs.Kind.DRIVE || e.kind == CenterLogs.Kind.CAPTURE
                || e.kind == CenterLogs.Kind.STALL || e.kind == CenterLogs.Kind.MISFIRE;
        boolean other = com.strickland.jeepdash.core.LogNames.tagged(e.name)
                && !e.name.startsWith(com.strickland.jeepdash.core.LogNames.tag(Catalog.vehicle()));
        return kind && !other && e.name.endsWith(".csv");
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final LiveValues values = new LiveValues();
    private final NightSensor night = new NightSensor(this::onNight);
    private final List<Replay.Moment> moments = new ArrayList<>();
    private SharedPreferences prefs;
    private DashView view;
    private XpTheme xp;
    private WatchTheme watch;
    private String[] looks;
    private String look, name;
    private Replay replay;
    private LinkService service;
    private boolean bound, playing, ended;
    private long pos, tickedAt;
    private int speed, shownRow = -2;
    private TextView banner, play, rate, clock;
    private LinearLayout top, bar;
    private SeekBar seek;
    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        name = getIntent().getStringExtra(EXTRA_NAME);
        final String where = getIntent().getStringExtra(EXTRA_WHERE);
        if (name == null || where == null) { finish(); return; }
        prefs = getSharedPreferences("dash", MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // the 3D look needs its own scene: replay shows the other faces
        List<String> usable = new ArrayList<>();
        for (String l : HoloFace.looks(Catalog.vehicle())) if (!HoloFace.isHolo(l)) usable.add(l);
        looks = usable.toArray(new String[0]);
        look = prefs.getString(Catalog.vehicle().key("look"), looks[0]);
        if (!usable.contains(look)) look = looks[0];
        xp = new XpTheme(prefs.getString("xp_scheme", "Blue"));
        xp.setMode(prefs.getString("xp_mode", NightHours.AUTO));
        build();
        applyLook();
        new Thread(() -> load(where), "replay-load").start();
    }

    // ---------------- the file and the other files of its drive ----------------

    private InputStream open(String where) throws IOException {
        if (where.startsWith("file:")) return new FileInputStream(new File(where.substring(5)));
        InputStream in = getContentResolver().openInputStream(Uri.parse(where));
        if (in == null) throw new IOException("the file cannot be opened");
        return in;
    }

    private String text(String where) throws IOException {
        try (InputStream in = open(where)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void load(String where) {
        Replay read;
        try (Reader in = new InputStreamReader(open(where), StandardCharsets.UTF_8)) {
            read = Replay.parse(in);
        } catch (IOException | RuntimeException e) {
            main.post(() -> {
                if (isFinishing()) return;
                Toast.makeText(this, "Cannot replay this file: " + e.getMessage(), Toast.LENGTH_LONG).show();
                finish();
            });
            return;
        }
        List<Replay.Moment> found = new ArrayList<>(read.engineStops());
        String key = name.endsWith("drive.csv") ? Replay.driveKey(name) : null;
        if (key != null) {
            try {
                for (CenterLogs.Entry e : LogKit.allLogs(this)) {
                    Replay.Moment c = Replay.capture(e.name, key);
                    if (c != null) found.add(c);
                    else if (Replay.isCodesFile(e.name, key, TimeZone.getDefault())) found.addAll(Replay.codeReads(text(e.where)));
                }
            } catch (IOException | RuntimeException e) {
                Diag.info("REPLAY", "moments: " + e);
            }
        }
        List<Replay.Moment> sorted = Replay.sorted(found);
        main.post(() -> {
            if (isFinishing()) return;
            replay = read;
            moments.clear();
            moments.addAll(sorted);
            seek.setMax((int) replay.lengthMs());
            show(0);
            setPlaying(true);
        });
    }

    // ---------------- the screen ----------------

    private int px(float v) { return Math.round(v * dp); }

    private TextView button(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(px(48));
        t.setMinWidth(px(64));
        t.setPadding(px(16), px(6), px(16), px(6));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x33FFFFFF);
        g.setCornerRadius(px(24));
        t.setBackground(g);
        return t;
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF05070C);
        view = new DashView(this, this);
        view.chrome.canEdit = false;
        view.chrome.music = false;
        view.chrome.status = LinkService.Status.PAUSED;
        view.chrome.detail = "REPLAY, not live";
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));

        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER);
        top.setBackgroundColor(AMBER);
        banner = new TextView(this);
        banner.setText("REPLAY  ·  " + name.replaceAll("\\.csv$", ""));
        banner.setTextColor(Color.BLACK);
        banner.setTextSize(15);
        banner.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        banner.setSingleLine(true);
        banner.setPadding(px(12), px(4), px(12), px(4));
        top.addView(banner);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF10131C);
        bar.setPadding(px(10), px(6), px(10), px(6));
        TextView close = button("✕");
        close.setOnClickListener(v -> finish());
        play = button("▶");
        play.setOnClickListener(v -> setPlaying(!playing));
        rate = button("1×");
        rate.setOnClickListener(v -> { speed = (speed + 1) % SPEEDS.length; rate.setText(SPEEDS[speed] + "×"); });
        seek = new SeekBar(this);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) show(p); }
            @Override public void onStartTrackingTouch(SeekBar s) { setPlaying(false); }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        clock = new TextView(this);
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(15);
        clock.setPadding(px(6), 0, px(10), 0);
        TextView jump = button("Moments");
        jump.setOnClickListener(v -> showMoments());
        TextView face = button("Look");
        face.setOnClickListener(v -> nextLook());
        bar.addView(close);
        bar.addView(play, gap());
        bar.addView(rate, gap());
        bar.addView(seek, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(clock);
        bar.addView(jump);
        bar.addView(face, gap());
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // the dash keeps its own size (so the saved layout fits) and is shrunk to sit between the two bars
        root.addOnLayoutChangeListener((v, l, t, r, btm, ol, ot, or, ob) -> fit(r - l, btm - t));
        setContentView(root);
    }

    private LinearLayout.LayoutParams gap() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.leftMargin = px(8);
        return p;
    }

    private void fit(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float s = Math.max(0.5f, (h - top.getHeight() - bar.getHeight()) / (float) h);
        view.setPivotX(w / 2f);
        view.setPivotY(0);
        view.setScaleX(s);
        view.setScaleY(s);
        view.setTranslationY(top.getHeight());
    }

    private Theme theme() {
        switch (look) {
            case "jeep": return new JeepTheme(prefs.getString("jeep_backlight", "White"));
            case "s_grid": case "s_list": case "s_tgrid": case "s_tlist": return new SilveradoTheme(look);
            case "retro": case "p_retro": return new RetroTheme(look);
            case "p_gt": return new GtTheme();
            case "p_watch":
                if (watch == null) watch = new WatchTheme(prefs);
                return watch;
            default: return xp;
        }
    }

    private void applyLook() {
        view.chrome.tiles = com.strickland.jeepdash.core.SilveradoFace.isSilveradoLook(look);
        view.setTheme(theme());
        loadLayout();
    }

    private void loadLayout() {
        if (view.widthDp() <= 0) return;
        view.setLayout(LayoutCodec.decode(prefs.getString(Catalog.vehicle().layoutKey(look), null), look, view.widthDp(), view.heightDp()));
    }

    private void nextLook() {
        int i = 0;
        while (i < looks.length && !looks[i].equals(look)) i++;
        look = looks[(i + 1) % looks.length];
        applyLook();
    }

    private void onNight() {
        xp.setAutoDark(night.dark());
        view.invalidate();
    }

    @Override public void onDashSize(float wDp, float hDp) { loadLayout(); }
    @Override public void onDashAction(String action) { if ("switch".equals(action)) nextLook(); }
    @Override public void onGaugeTap(String key) { }
    @Override public void onLayoutEdited() { }
    @Override public void onSceneRect(GaugeSpec truck) { }

    // ---------------- playing ----------------

    /** Puts the moment on screen; the dash is redrawn only when the log's row changes. */
    private void show(long ms) {
        if (replay == null) return;
        pos = Math.max(0, Math.min(replay.lengthMs(), ms));
        int row = replay.rowAt(pos);
        if (row != shownRow) {
            shownRow = row;
            replay.fill(values, row, LinkService.now());
            view.setValues(values);
        }
        seek.setProgress((int) pos);
        String t = CodeDrives.logClock(pos) + " / " + CodeDrives.logClock(replay.lengthMs()) + (row < 0 ? "  (gap)" : "");
        if (!t.contentEquals(clock.getText())) clock.setText(t);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!playing || replay == null) return;
            long now = LinkService.now();
            show(pos + (now - tickedAt) * SPEEDS[speed]);
            tickedAt = now;
            if (pos >= replay.lengthMs()) setPlaying(false);
            else main.postDelayed(this, TICK_MS);
        }
    };

    private void setPlaying(boolean on) {
        if (replay == null) return;
        main.removeCallbacks(tick);
        playing = on;
        play.setText(on ? "❚❚" : "▶");
        if (!on) return;
        if (pos >= replay.lengthMs()) show(0);
        tickedAt = LinkService.now();
        main.postDelayed(tick, TICK_MS);
    }

    private void showMoments() {
        if (replay == null) return;
        if (moments.isEmpty()) {
            Toast.makeText(this, "No stops, code reads or captures found for this log.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] items = new String[moments.size()];
        for (int i = 0; i < items.length; i++) items[i] = CodeDrives.logClock(moments.get(i).atMs) + "   " + moments.get(i).label;
        new AlertDialog.Builder(this)
                .setTitle("Jump to")
                .setItems(items, (d, which) -> {
                    Replay.Moment m = moments.get(which);
                    // captures already point a minute early; the rest start a little before
                    show(m.label.startsWith("Capture:") ? m.atMs : m.atMs - LEAD_MS);
                    setPlaying(true);
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------------- live data ends the replay ----------------

    @Override
    protected void onStart() {
        super.onStart();
        if (view == null) return;
        // no BIND_AUTO_CREATE: replay never starts the link, it only notices one that is running
        bound = bindService(new Intent(this, LinkService.class), this, 0);
        if (NightHours.AUTO.equals(prefs.getString("xp_mode", NightHours.AUTO))) night.start(this);
    }

    @Override
    protected void onStop() {
        setPlaying(false);
        night.stop();
        if (service != null) service.removeListener(this);
        service = null;
        if (bound) { unbindService(this); bound = false; }
        super.onStop();
    }

    @Override
    public void onServiceConnected(ComponentName n, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        service.addListener(this);
    }

    @Override public void onServiceDisconnected(ComponentName n) { service = null; }

    @Override
    public void onValues(LiveValues live) {
        if (live.get("rpm", LinkService.now()) != null) endForLive();
    }

    @Override
    public void onStatus(LinkService.Status s, String detail) {
        if (s == LinkService.Status.LIVE && detail.isEmpty()) endForLive();
    }

    private void endForLive() {
        if (ended) return;
        ended = true;
        setPlaying(false);
        Toast.makeText(this, "Live data from the engine computer: replay ended.", Toast.LENGTH_LONG).show();
        finish();
    }
}
