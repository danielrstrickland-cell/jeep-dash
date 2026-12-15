package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.HoloFace;
import com.strickland.jeepdash.core.HomePalette;
import com.strickland.jeepdash.core.HomeStrip;
import com.strickland.jeepdash.core.HomeTiles;
import com.strickland.jeepdash.core.NowPlaying;
import com.strickland.jeepdash.core.Vehicle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Daniel's Dongle Play": the app's front door and its launcher screen. A title and clock, a live strip (speed, rpm, coolant,
 * volts, long trim, link, alerts) fed by the link service, one big tile for every screen the app opens into (long-press a tile
 * to move it; the order is kept), a now-playing line when music is playing, and the offline download status. The colours follow
 * the dash's current look (HomePalette); the layout is the same clean grid in all of them. Tiles and rules: core/HomeTiles.
 */
public class HomeActivity extends Activity implements ServiceConnection {
    private static final String ORDER_PREF = "home_order";

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinkService service;
    private boolean bound;
    private MusicSession music;
    private HomePalette pal;
    private float dp;

    private TextView clock, offlineBtn, offlineLine, hint, nowTitle, nowSub;
    private LinearLayout strip, nowBar;
    private TileView tiles;
    private int manualPages = -1;
    private String offlineText = "";
    private final Map<String, String> hints = new HashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        music = new MusicSession(this, this::onMusic);
        build();
        if (b == null && Intent.ACTION_MAIN.equals(getIntent().getAction())) {
            String again = HomeNav.resumeTarget(this);
            if (again != null) main.post(() -> HomeNav.resume(this, again));
        }
    }

    private String look() {
        String[] looks = HoloFace.looks(Catalog.vehicle());
        return prefs.getString(Catalog.vehicle().key("look"), looks[0]);
    }

    private int px(float v) { return Math.round(v * dp); }

    // ---------------- the screen ----------------

    private void build() {
        pal = HomePalette.forLook(look());
        Typeface face = pal.mono ? Typeface.MONOSPACE : Typeface.DEFAULT;
        getWindow().setStatusBarColor(pal.bg);
        getWindow().setNavigationBarColor(pal.bg2);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{pal.bg, pal.bg2});
        root.setBackground(bg);
        root.setPadding(px(20), px(10), px(20), px(8));
        Ui.fitSystemBars(root);

        // title row: Daniel's Dongle Play, the clock, and the offline download button
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Daniel's Dongle Play");
        title.setTextColor(pal.text);
        title.setTextSize(26);
        title.setTypeface(face, Typeface.BOLD);
        title.setLetterSpacing(0.06f);
        title.setSingleLine();
        head.addView(title);
        clock = new TextView(this);
        clock.setTextColor(pal.dim);
        clock.setTextSize(15);
        clock.setTypeface(face);
        clock.setPadding(px(10), px(6), 0, 0);
        head.addView(clock);
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        offlineBtn = new TextView(this);
        offlineBtn.setTextColor(pal.text);
        offlineBtn.setTextSize(13);
        offlineBtn.setTypeface(face);
        offlineBtn.setPadding(px(14), px(8), px(14), px(8));
        offlineBtn.setBackground(Ui.shape(this, pal.panel, 10, pal.edge));
        offlineBtn.setOnClickListener(v -> offlineTapped());
        head.addView(offlineBtn);
        root.addView(head, new LinearLayout.LayoutParams(-1, -2));

        strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(px(18), px(10), px(18), px(10));
        strip.setBackground(Ui.shape(this, pal.panel, 14, pal.edge));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = px(8);
        sp.bottomMargin = px(8);
        root.addView(strip, sp);

        tiles = new TileView(this);
        root.addView(tiles, new LinearLayout.LayoutParams(-1, 0, 1f));

        offlineLine = new TextView(this);
        offlineLine.setTextColor(pal.dim);
        offlineLine.setTextSize(12);
        offlineLine.setTypeface(face);
        offlineLine.setPadding(px(4), px(2), px(4), px(4));
        root.addView(offlineLine, new LinearLayout.LayoutParams(-1, -2));

        nowBar = new LinearLayout(this);
        nowBar.setOrientation(LinearLayout.HORIZONTAL);
        nowBar.setGravity(Gravity.CENTER_VERTICAL);
        nowBar.setPadding(px(12), px(8), px(12), px(8));
        nowBar.setBackground(Ui.shape(this, pal.panel, 12, pal.edge));
        View art = new View(this);
        GradientDrawable ag = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{pal.tintOf(2), pal.accent});
        ag.setCornerRadius(px(8));
        art.setBackground(ag);
        nowBar.addView(art, new LinearLayout.LayoutParams(px(40), px(40)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(px(12), 0, 0, 0);
        nowTitle = new TextView(this);
        nowTitle.setTextColor(pal.text);
        nowTitle.setTextSize(15);
        nowTitle.setTypeface(face);
        nowTitle.setSingleLine();
        nowSub = new TextView(this);
        nowSub.setTextColor(pal.dim);
        nowSub.setTextSize(12);
        nowSub.setTypeface(face);
        nowSub.setSingleLine();
        words.addView(nowTitle);
        words.addView(nowSub);
        nowBar.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        hint = new TextView(this);
        hint.setTextColor(pal.dim);
        hint.setTextSize(12);
        hint.setTypeface(face);
        hint.setText("Long-press a tile to move it");
        nowBar.addView(hint);
        nowBar.setOnClickListener(v -> music.windowTap());
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = px(4);
        root.addView(nowBar, np);
        nowBar.setVisibility(View.GONE);

        setContentView(root);
        refreshTiles();
    }

    private void refreshTiles() {
        List<HomeTiles.Tile> all = HomeTiles.forVehicle(Catalog.vehicle(), false);
        tiles.set(HomeTiles.ordered(all, prefs.getString(ORDER_PREF, null)));
    }

    // ---------------- life ----------------

    @Override
    protected void onStart() {
        super.onStart();
        try {
            startService(new Intent(this, LinkService.class));          // the link connects from the moment the app opens
        } catch (RuntimeException ignored) {
            // not allowed right now; the strip shows the link state
        }
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        if (MusicSession.buttonOn(this) || MusicSession.hasAccess(this)) music.start();
        main.post(tick);
        new Thread(() -> {
            int pages = Catalog.vehicle() == Vehicle.JEEP ? OfflineStore.get(getApplicationContext()).count() : 0;
            main.post(() -> { manualPages = pages; });
        }, "home-manual-count").start();
    }

    @Override
    protected void onResume() {
        lastKey = null;                                   // palette or tiles may have changed while away
        super.onResume();
        HomePalette now = HomePalette.forLook(look());
        if (now != pal) build();             // the look was changed on the dash
        refreshTiles();
    }

    @Override
    protected void onStop() {
        main.removeCallbacksAndMessages(null);
        music.stop();
        service = null;
        if (bound) {
            unbindService(this);
            bound = false;
        }
        super.onStop();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        service.setActiveParams(new LinkedHashSet<>(Arrays.asList("speed", "rpm", "coolant", "batt_v", "ltft", "ltft_b1")));
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            main.postDelayed(this, 1000);
        }
    };

    private void onMusic() { refreshMusic(); }

    @Override
    public void onBackPressed() { super.onBackPressed(); }

    // ---------------- live strip, hints, offline line ----------------

    private Double val(String... ids) {
        if (service == null) return null;
        long t = LinkService.now();
        for (String id : ids) {
            Double v = service.values().get(id, t);
            if (v != null) return v;
        }
        return null;
    }

    private String lastKey;

    private void refresh() {
        clock.setText(" · " + android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date()));
        Double speed = val("speed"), rpm = val("rpm"), cool = val("coolant"), volts = val("batt_v", "dongle_v"), trim = val("ltft", "ltft_b1");
        Integer codes = CodeHistoryStore.countSince(this, System.currentTimeMillis() - 30L * 86400000L);
        Double oil = Catalog.vehicle() == Vehicle.JEEP ? MaintStore.get(this).oilLeft() : null;
        // Light on the tablet's graphics chip: rebuild and redraw only when something shown has changed.
        String key = speed + "|" + rpm + "|" + cool + "|" + volts + "|" + trim + "|" + codes + "|" + oil + "|"
                + (service == null ? null : service.status().name()) + "|" + manualPages + "|" + OfflineAll.running()
                + "|" + CharmDownloadService.active();
        if (key.equals(lastKey)) { refreshTail(); return; }
        lastKey = key;

        strip.removeAllViews();
        for (HomeStrip.Item it : HomeStrip.values(speed, rpm, cool, volts, trim)) strip.addView(stat(it.value, it.label, it.bad ? pal.bad : pal.text), statParams());
        String[] link = HomeStrip.link(service == null ? null : service.status().name());
        int linkColor = "LIVE".equals(link[0]) ? pal.good : "NO ACCESS".equals(link[0]) || "BUSY".equals(link[0]) ? pal.warn : pal.dim;
        strip.addView(stat(link[0], link[1], linkColor), statParams());
        strip.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        List<String> alerts = HomeStrip.alerts(codes, oil, cool);
        if (!alerts.isEmpty()) {
            boolean red = HomeStrip.serious(cool);
            TextView pill = new TextView(this);
            pill.setText(android.text.TextUtils.join(" · ", alerts));
            pill.setTextSize(15);
            pill.setTextColor(red ? pal.bad : pal.warn);
            pill.setPadding(px(14), px(8), px(14), px(8));
            pill.setBackground(Ui.shape(this, ((red ? pal.bad : pal.warn) & 0x00FFFFFF) | 0x33000000, 10, 0));
            strip.addView(pill);
        }

        hints.put(HomeTiles.CODES, HomeStrip.codesHint(codes));
        String oilHint = HomeStrip.oilHint(oil);
        if (oilHint != null) hints.put(HomeTiles.MAINT, oilHint);
        if (Catalog.vehicle() == Vehicle.JEEP && manualPages >= 0) hints.put(HomeTiles.MANUAL, HomeStrip.manualHint(manualPages, CharmDownloadService.active()));
        tiles.hints(hints);
        refreshTail();
    }

    /** The offline progress line and the music strip: cheap text updates, each only set when it changed. */
    private void refreshTail() {
        boolean running = OfflineAll.running();
        setIfChanged(offlineBtn, running ? "Downloading… (tap to stop)" : "Download everything for offline");
        setIfChanged(offlineLine, running ? OfflineAll.progress() : offlineText);
        if (!running && offlineTick++ % 30 == 0) refreshOfflineText();
        refreshMusic();
    }

    private int offlineTick;

    private static void setIfChanged(TextView v, CharSequence t) {
        if (t == null ? v.getText().length() != 0 : !t.toString().contentEquals(v.getText())) v.setText(t);
    }

    /** The "Offline ready" line reads the manual index, so it is worked out off the main thread. */
    private void refreshOfflineText() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            String s = OfflineAll.statusLine(app);
            main.post(() -> { offlineText = s; if (offlineLine != null && !OfflineAll.running()) offlineLine.setText(s); });
        }, "home-offline-status").start();
    }

    private LinearLayout.LayoutParams statParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = px(30);
        return p;
    }

    private View stat(String value, String label, int color) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView v = Ui.text(this, value, 22, color);
        v.setTypeface(pal.mono ? Typeface.MONOSPACE : Typeface.DEFAULT, Typeface.BOLD);
        TextView t = Ui.text(this, label, 12, pal.dim);
        l.addView(v);
        l.addView(t);
        return l;
    }

    private void refreshMusic() {
        if (!music.hasSession()) { nowBar.setVisibility(View.GONE); return; }
        nowBar.setVisibility(View.VISIBLE);
        String t = music.title();
        setIfChanged(nowTitle, (music.playing() ? "Now playing · " : "Paused · ") + (t == null ? "" : t));
        String a = music.artist();
        long pos = music.positionMs();
        String time = pos < 0 ? "" : String.format(Locale.US, "%d:%02d", pos / 60000, pos / 1000 % 60);
        setIfChanged(nowSub, (a == null ? "" : a) + (time.isEmpty() ? "" : " · " + time));
    }

    private void offlineTapped() {
        if (OfflineAll.running()) { OfflineAll.cancel(); return; }
        OfflineAll.start(this, () -> main.post(this::refresh));
        refresh();
    }

    // ---------------- the tile grid ----------------

    /** Draws the tiles itself: rounded gradient squares with a line icon, label and live subtitle; a long press picks one up to move it. */
    private final class TileView extends View {
        private List<HomeTiles.Tile> list = new ArrayList<>();
        private Map<String, String> sub = new HashMap<>();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private int cols = 1, rows = 1;
        private float icon, cellW, cellH, left, top;
        private int down = -1, drag = -1, target = -1;
        private float downX, downY, fx, fy;
        private boolean held;
        private final Runnable hold = () -> {
            if (down >= 0) {
                held = true;
                drag = down;
                target = down;
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                invalidate();
            }
        };

        TileView(Context c) { super(c); }

        void set(List<HomeTiles.Tile> l) { list = l; requestLayout(); invalidate(); }

        void hints(Map<String, String> h) { if (h.equals(sub)) return; sub = new HashMap<>(h); invalidate(); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            layoutGrid();
        }

        /** Picks the column count that makes the icons biggest: each cell is an icon with two text lines under it. */
        private void layoutGrid() {
            int n = Math.max(1, list.size());
            float w = getWidth(), h = getHeight(), best = -1;
            for (int c = 1; c <= 8; c++) {
                int r = (n + c - 1) / c;
                float size = Math.min(w / c * 0.78f, h / r / 1.62f);
                if (size > best) { best = size; cols = c; rows = r; }
            }
            icon = Math.max(px(40), best);
            cellW = w / cols;
            cellH = icon * 1.62f;
            left = 0;
            top = Math.max(0, Math.min(px(8), (h - rows * cellH) / 2));
        }

        @Override
        protected void onDraw(Canvas c) {
            if (cellW == 0) layoutGrid();
            for (int i = 0; i < list.size(); i++) {
                if (i == drag) continue;
                drawTile(c, list.get(i), cellX(i), cellY(i), 1f, 255);
            }
            if (drag >= 0 && target >= 0) {                              // the place the tile would land
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(px(2));
                line.setColor(pal.accent);
                float x = cellX(target) + cellW / 2, y = cellY(target);
                box.set(x - icon / 2, y, x + icon / 2, y + icon);
                c.drawRoundRect(box, icon * pal.corner, icon * pal.corner, line);
            }
            if (drag >= 0) drawTile(c, list.get(drag), fx - cellW / 2, fy - icon / 2, 1.08f, 235);
        }

        private float cellX(int i) { return left + (i % cols) * cellW; }

        private float cellY(int i) { return top + (i / cols) * cellH; }

        private void drawTile(Canvas c, HomeTiles.Tile t, float x, float y, float scale, int alpha) {
            float cx = x + cellW / 2, side = icon * scale;
            box.set(cx - side / 2, y - (side - icon) / 2, cx + side / 2, y - (side - icon) / 2 + side);
            int base = pal.tintOf(t.group);
            fill.setStyle(Paint.Style.FILL);
            fill.setShader(new LinearGradient(0, box.top, 0, box.bottom, lighten(base, 1.18f), darken(base, 0.72f), Shader.TileMode.CLAMP));
            fill.setAlpha(alpha);
            float r = side * pal.corner;
            c.drawRoundRect(box, r, r, fill);
            fill.setShader(null);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Math.max(1, px(1)));
            line.setColor(Color.argb(60, 255, 255, 255));
            c.drawRoundRect(box, r, r, line);
            line.setColor(pal.text);
            line.setAlpha(alpha);
            HomeIcons.draw(c, t.id, box.centerX(), box.centerY(), side * 0.46f, line);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(pal.mono ? Typeface.MONOSPACE : Typeface.DEFAULT_BOLD);
            text.setTextSize(icon * 0.135f);
            text.setColor(pal.text);
            text.setAlpha(alpha);
            float ty = y + icon + icon * 0.21f;
            c.drawText(fit(t.title, cellW * 0.96f), cx, ty, text);
            text.setTypeface(pal.mono ? Typeface.MONOSPACE : Typeface.DEFAULT);
            text.setTextSize(icon * 0.095f);
            text.setColor(pal.dim);
            text.setAlpha(alpha);
            String s = sub.get(t.id);
            c.drawText(fit(s == null ? t.hint : s, cellW * 0.96f), cx, ty + icon * 0.15f, text);
        }

        private String fit(String s, float width) {
            if (text.measureText(s) <= width) return s;
            int n = text.breakText(s, true, width - text.measureText("…"), null);
            return s.substring(0, Math.max(0, n)) + "…";
        }

        private int hit(float x, float y) {
            int c = (int) ((x - left) / cellW), r = (int) ((y - top) / cellH);
            if (x < left || y < top || c < 0 || c >= cols || r < 0 || r >= rows) return -1;
            int i = r * cols + c;
            return i < list.size() ? i : -1;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down = hit(e.getX(), e.getY());
                    downX = e.getX();
                    downY = e.getY();
                    held = false;
                    if (down >= 0) postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (drag >= 0) {
                        fx = e.getX();
                        fy = e.getY();
                        int t = hit(fx, fy);
                        if (t >= 0) target = t;
                        invalidate();
                    } else if (Math.abs(e.getX() - downX) > px(12) || Math.abs(e.getY() - downY) > px(12)) {
                        removeCallbacks(hold);
                        down = -1;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    if (drag >= 0) {
                        if (target >= 0 && target != drag) {
                            list = HomeTiles.move(list, drag, target);
                            prefs.edit().putString(ORDER_PREF, HomeTiles.formatOrder(list)).apply();
                        }
                    } else if (down >= 0 && !held) {
                        HomeNav.open(HomeActivity.this, list.get(down).id);
                    }
                    down = drag = target = -1;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(hold);
                    down = drag = target = -1;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    private static int lighten(int c, float k) { return scale(c, k); }

    private static int darken(int c, float k) { return scale(c, k); }

    private static int scale(int c, float k) {
        int r = Math.min(255, Math.round(Color.red(c) * k)), g = Math.min(255, Math.round(Color.green(c) * k)), b = Math.min(255, Math.round(Color.blue(c) * k));
        return Color.rgb(r, g, b);
    }
}
