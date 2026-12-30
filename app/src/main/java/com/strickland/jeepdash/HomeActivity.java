package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.HomeGlassUi.Glass;
import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.DrivePositions;
import com.strickland.jeepdash.core.HomeGlass;
import com.strickland.jeepdash.core.HomeLayout;
import com.strickland.jeepdash.core.HomeStrip;
import com.strickland.jeepdash.core.HomeTiles;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.MapLimits;
import com.strickland.jeepdash.core.MapStyle;
import com.strickland.jeepdash.core.Param;
import com.strickland.jeepdash.core.TripMeter;
import com.strickland.jeepdash.core.Vehicle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * "Daniel's Dongle Play": the app's front door and launcher screen. A plain background with glass widgets in three
 * columns (engine computer, map, now playing, trip, apps by default), each with its own colour glowing inside the glass
 * that shifts slowly between blue, galaxy purple and deep green (core HomeGlass), a floating toolbar of quick actions,
 * Day and Night inks, and an edit mode to add, remove, move and colour widgets (core HomeLayout).
 * Light on the tablet's GPU: values update once a second and only where text changed; colours ease every three seconds.
 */
public class HomeActivity extends Activity implements ServiceConnection {
    private static final String ORDER_PREF = "home_order", LAYOUT_PREF = "home_layout", MODE_PREF = "home_glass_mode", DAY_PREF = "home_day", HIDDEN_PREF = "home_hidden";
    static final String DAY_AUTO = "auto", DAY_ON = "day", DAY_OFF = "night";
    private static final long REFRESH_MS = 1000;
    private static final String DARK_LAST = "home_dark_last", DARK_AT = "home_dark_at";
    /** How long the light sensor's last answer is believed when Home opens again, before it has a new one. */
    private static final long DARK_KEEP_MS = 30 * 60_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinkService service;
    private boolean bound, editing, started;
    private MusicSession music;
    private float dp;
    private Ink ink;
    private HomeLayout layout;
    private final HomeGlass glass = new HomeGlass();
    private final NightSensor night = new NightSensor(this::onNightChanged);
    private final List<Card> cards = new ArrayList<>();
    private Card engineCard;
    private MapCard mapCard;
    private WireGrid grid;
    private TextView clock, linkText, offlinePill;
    private View linkDot;
    private LinearLayout toolbar;
    private int tickCount;
    private String offlineText;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        music = new MusicSession(this, this::refreshMusic);
        layout = HomeLayout.parse(prefs.getString(LAYOUT_PREF, null));
        if (!safeBuild()) return;
        if (b == null && Intent.ACTION_MAIN.equals(getIntent().getAction())) {
            String again = HomeNav.resumeTarget(this);
            if (again != null) main.post(() -> HomeNav.resume(this, again));
        }
    }

    private boolean fellBack;

    /** Builds Home. On the Cayenne, if that throws, the gauges open instead (and nothing else here runs); any other car keeps the crash. */
    private boolean safeBuild() {
        try {
            build();
            return true;
        } catch (RuntimeException | LinkageError e) {
            if (Catalog.vehicle() != Vehicle.PORSCHE) throw e;
            Diag.info("Home", "could not build Home, opening the gauges: " + e);
            fellBack = true;
            startActivity(new Intent(this, SplashActivity.class));
            finish();
            return false;
        }
    }

    private int px(float v) { return Math.round(v * dp); }

    /** A short screen (a car head unit, about 8 inches): tighter gaps, a lower Engine card, smaller icons, Trip left out. */
    private boolean compact() { return getResources().getConfiguration().screenHeightDp < 720 || stacked(); }
    /** A phone held upright: the widgets stack in one scrolling column instead of three columns. */
    private boolean stacked() { return getResources().getConfiguration().screenWidthDp < 600; }
    /** A tablet size, or the smaller one on a compact screen. */
    private int px(float tablet, float small) { return px(compact() ? small : tablet); }

    private boolean jeep() { return Catalog.vehicle() == Vehicle.JEEP; }

    // ---------------- day and night ----------------

    private boolean dayNow() {
        String m = prefs.getString(DAY_PREF, DAY_AUTO);
        if (DAY_ON.equals(m)) return true;
        if (DAY_OFF.equals(m)) return false;
        Boolean dark = night.dark();
        if (dark != null) return !dark;
        // just opened: what the sensor last said, so Home is not built by the clock and then all over again by the sensor
        long age = System.currentTimeMillis() - prefs.getLong(DARK_AT, 0);
        if (age >= 0 && age < DARK_KEEP_MS) return !prefs.getBoolean(DARK_LAST, true);
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    private void onNightChanged() {
        keepDark();
        if (ink != null && ink.day != dayNow()) build();
    }

    private void keepDark() {
        Boolean d = night.dark();
        if (d != null) prefs.edit().putBoolean(DARK_LAST, d).putLong(DARK_AT, System.currentTimeMillis()).apply();
    }

    /** Runs once the frame now due has been drawn: for what the first look at Home does not need (the map, the link, the music). */
    private void afterFrame(Runnable r) {
        android.view.Choreographer.getInstance().postFrameCallback(t -> main.post(() -> { if (started) r.run(); }));
    }

    // ---------------- the screen ----------------

    private void build() {
        long t0 = PerfWatch.begin();
        buildNow();
        PerfWatch.end("Home build", t0);
    }

    private void buildNow() {
        if (mapCard != null) { mapCard.destroy(); mapCard = null; }
        cards.clear();
        engineCard = null;
        ink = new Ink(dayNow());
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        if (android.os.Build.VERSION.SDK_INT >= 23)
            getWindow().getDecorView().setSystemUiVisibility(ink.day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ink.bg);
        root.setPadding(px(20, 12), px(16, 8), px(20, 12), px(16, 8));
        Ui.fitSystemBars(root);

        root.addView(topBar(), new LinearLayout.LayoutParams(-1, -2));

        if (stacked()) {
            grid = null;
            ScrollView sv = new ScrollView(this);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout stack = new LinearLayout(this);
            stack.setOrientation(LinearLayout.VERTICAL);
            sv.addView(stack, new ViewGroup.LayoutParams(-1, -2));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1f);
            sp.topMargin = px(10);
            sp.bottomMargin = px(10);
            root.addView(sv, sp);
            for (int i = 0; i < 3; i++) {
                for (HomeLayout.Widget w : layout.cols.get(i)) {
                    if (HomeLayout.MAP.equals(w.kind) && !jeep()) continue;
                    Card c = card(w);
                    cards.add(c);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, stackHeight(w.kind));
                    if (stack.getChildCount() > 0) lp.topMargin = px(10);
                    stack.addView(c.view, lp);
                }
            }
        } else {
            grid = new WireGrid(this);
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, 0, 1f);
            gp.topMargin = px(16, 8);
            gp.bottomMargin = px(16, 8);
            root.addView(grid, gp);
            float[] colWeight = compact() ? new float[]{1.0f, 1.2f, 1.1f} : new float[]{0.86f, 1.25f, 1.2f};
            for (int i = 0; i < 3; i++) {
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -1, colWeight[i]);
                if (i > 0) cp.leftMargin = px(i == 1 ? 34 : 16, i == 1 ? 24 : 10);
                grid.addView(col, cp);
                boolean weighted = false;
                for (HomeLayout.Widget w : layout.cols.get(i)) {
                    if (HomeLayout.MAP.equals(w.kind) && !jeep()) continue;        // the offline map is the Jeep's
                    if (compact() && HomeLayout.TRIP.equals(w.kind) && hasKind(layout.cols.get(i), HomeLayout.APPS)) continue;   // no room beside the apps; Reports has the trip
                    Card c = card(w);
                    cards.add(c);
                    float wt = weight(w.kind);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, wt > 0 ? 0 : -2, wt);
                    if (col.getChildCount() > 0) lp.topMargin = px(16, 8);
                    col.addView(c.view, lp);
                    weighted |= wt > 0;
                }
                if (!weighted) col.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));
            }
        }

        toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(px(8), px(8), px(8), px(8));
        Glass tg = new Glass(this, ink, 20);
        toolbar.setBackground(tg);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.gravity = Gravity.CENTER_HORIZONTAL;
        if (stacked()) {                       // six buttons are wider than a phone: slide sideways
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(toolbar, new ViewGroup.LayoutParams(-2, -2));
            root.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        } else root.addView(toolbar, tp);
        fillToolbar();

        setContentView(root);
        lastValues = null;
        colorTick();
        refresh();
        if (started && mapCard != null) mapCard.start();
    }

    /** Height of a card in the phone's single column (dp); the cards that size themselves return wrap. */
    private int stackHeight(String kind) {
        switch (kind) {
            case HomeLayout.ENGINE: return px(jeep() ? 372 : 336);
            case HomeLayout.MAP: return px(240);
            case HomeLayout.MUSIC: return px(150);
            case HomeLayout.GRAPH: return px(170);
            case HomeLayout.HEALTH: return px(190);
            case HomeLayout.APPS: {
                List<HomeTiles.Tile> all = appOrder();
                int cells = HomeTiles.visible(all, prefs.getString(HIDDEN_PREF, "")).size() + (editing ? 1 : 0);
                return px(48 + Math.max(1, (cells + 3) / 4) * 82);
            }
            default: return -2;
        }
    }

    private static boolean hasKind(List<HomeLayout.Widget> l, String kind) {
        for (HomeLayout.Widget w : l) if (kind.equals(w.kind)) return true;
        return false;
    }

    private static float weight(String kind) {
        switch (kind) {
            case HomeLayout.ENGINE: case HomeLayout.MUSIC: case HomeLayout.APPS: return 1f;
            case HomeLayout.MAP: return 1.3f;
            case HomeLayout.GRAPH: return 0.7f;
            case HomeLayout.HEALTH: return 0.85f;
            default: return 0f;
        }
    }

    private View topBar() {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(pill(HomeGlassUi.text(this, "Daniel's Dongle Play", 15, ink.text, HomeGlassUi.MED)));
        clock = HomeGlassUi.text(this, "", 15, ink.dim, HomeGlassUi.REG);
        View cp = pill(clock);
        ((LinearLayout.LayoutParams) cp.getLayoutParams()).leftMargin = px(8);
        if (stacked()) cp.setVisibility(View.GONE);            // no room on a phone: the status bar has the time
        head.addView(cp);
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        // Long status lines must not push the link pill and Settings off the right edge: cap and ellipsize them.
        int screenW = getResources().getDisplayMetrics().widthPixels;
        offlinePill = HomeGlassUi.text(this, "", 13, ink.dim, HomeGlassUi.REG);
        offlinePill.setSingleLine(true);
        offlinePill.setEllipsize(android.text.TextUtils.TruncateAt.END);
        offlinePill.setMaxWidth(Math.min(px(420), Math.round(screenW * 0.28f)));
        View op = pill(offlinePill);
        if (stacked()) op.setVisibility(View.GONE);            // the offline status line has no room on a phone; Settings > Downloads has it
        op.setOnClickListener(v -> offlineTapped());
        op.setOnLongClickListener(v -> { android.widget.Toast.makeText(this, offlinePill.getText(), android.widget.Toast.LENGTH_LONG).show(); return true; });
        head.addView(op);

        LinearLayout link = new LinearLayout(this);
        link.setOrientation(LinearLayout.HORIZONTAL);
        link.setGravity(Gravity.CENTER_VERTICAL);
        linkDot = HomeGlassUi.dot(this, ink.faint, 8);
        link.addView(linkDot);
        linkText = HomeGlassUi.text(this, "", 15, ink.text, HomeGlassUi.REG);
        linkText.setSingleLine(true);
        linkText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        linkText.setMaxWidth(Math.min(px(320), Math.round(screenW * 0.2f)));
        linkText.setPadding(px(8), 0, 0, 0);
        link.addView(linkText);
        View lp = pill(link);
        ((LinearLayout.LayoutParams) lp.getLayoutParams()).leftMargin = px(8);
        lp.setOnClickListener(v -> HomeNav.open(this, HomeTiles.CENTER));
        head.addView(lp);

        IconButton set = new IconButton(this, HomeTiles.SETTINGS, ink.dim);
        set.setBackground(new Glass(this, ink, 14));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(px(44), px(44));
        sp.leftMargin = px(8);
        set.setOnClickListener(v -> HomeNav.open(this, HomeTiles.SETTINGS));
        head.addView(set, sp);
        return head;
    }

    private View pill(View inner) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(new Glass(this, ink, 14));
        f.setPadding(px(16), px(12), px(16), px(12));
        f.addView(inner, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(-2, px(44)));
        return f;
    }

    // ---------------- the toolbar ----------------

    private void fillToolbar() {
        toolbar.removeAllViews();
        if (editing) {
            toolbar.addView(tool(Tool.PLUS, "Add widget", true, v -> addWidget()));
            toolbar.addView(toolSep());
            toolbar.addView(tool(Tool.PALETTE, "Color mode", false, v -> chooseMode()));
            toolbar.addView(tool(Tool.RESET, "Reset layout", false, v -> resetLayout()));
            toolbar.addView(toolSep());
            toolbar.addView(tool(Tool.CHECK, "Done", true, v -> setEditing(false)));
            return;
        }
        boolean rec = service != null && service.recordAll();
        toolbar.addView(tool(Tool.RECORD, rec ? "Recording all" : "Record all", rec, v -> {
            if (service == null) return;
            service.setRecordAll(!service.recordAll());
            fillToolbar();
        }));
        if (jeep()) toolbar.addView(tool(Tool.FLAG, "Mark", false, v -> {          // Jeep only: the Cayenne and Silverado have no Mark button
            if (service == null) { Toast.makeText(this, "Not connected", Toast.LENGTH_SHORT).show(); return; }
            boolean ok = service.mark();
            Toast.makeText(this, ok ? "Marked: 30 s before and after are saved" : "Not marked: no live data yet", Toast.LENGTH_SHORT).show();
        }));
        if (jeep()) {                                       // the sniff drives (Lab): one tap when getting in, it stops by itself after key off
            boolean sniffing = service != null && service.sniff().running();
            toolbar.addView(tool(Tool.RECORD, sniffing ? "Sniffing" : "Sniff", sniffing, v -> {
                if (service == null) { Toast.makeText(this, "Not connected", Toast.LENGTH_SHORT).show(); return; }
                Toast.makeText(this, service.sniffToggle(), Toast.LENGTH_LONG).show();
                fillToolbar();
            }));
        }
        if (!jeep() && service != null && Catalog.porsche()) {              // the Cayenne's guided cross-check: one tap
            boolean busy = service.crossRunning();
            toolbar.addView(tool(Tool.RECORD, busy ? "Cross-check running" : "Get cross-check data", true, v -> {
                CrossCheckDialog.show(this, service);
                fillToolbar();
            }));
        }
        if (!jeep() && Catalog.porsche()) {                                 // the Durametric cable plugged into this unit: one-tap read-only test
            toolbar.addView(tool(Tool.RECORD, "USB cable test", false, v -> startActivity(new Intent(this, CableTestActivity.class))));
        }
        toolbar.addView(tool(Tool.CODES, "Codes", false, v -> {
            if (service != null) CodesDialog.show(this, service);
            else HomeNav.open(this, HomeTiles.CODES);
        }));
        toolbar.addView(toolSep());
        String m = prefs.getString(DAY_PREF, DAY_AUTO);
        String dayLabel = DAY_ON.equals(m) ? "Day" : DAY_OFF.equals(m) ? "Night" : "Auto light";
        toolbar.addView(tool(ink.day ? Tool.SUN : Tool.MOON, dayLabel, false, v -> {
            String cur = prefs.getString(DAY_PREF, DAY_AUTO);
            String next = DAY_AUTO.equals(cur) ? (ink.day ? DAY_OFF : DAY_ON) : DAY_ON.equals(cur) ? DAY_OFF : DAY_AUTO;
            prefs.edit().putString(DAY_PREF, next).apply();
            if (ink.day != dayNow()) build(); else fillToolbar();
        }));
        toolbar.addView(tool(Tool.PALETTE, "Colors", false, v -> chooseMode()));
        toolbar.addView(tool(Tool.EDIT, "Edit", false, v -> setEditing(true)));
    }

    private View toolSep() {
        View s = new View(this);
        s.setBackgroundColor(ink.day ? 0x1A000000 : 0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, px(1)), px(26));
        lp.leftMargin = px(8);
        lp.rightMargin = px(8);
        s.setLayoutParams(lp);
        return s;
    }

    private View tool(int icon, String label, boolean on, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(px(16), px(12), px(16), px(12));
        int fg = on ? ink.accentText : ink.text;
        if (on) b.setBackground(HomeGlassUi.fill(this, ink.day ? 0xFF4B5BFF : 0xF0EEEEF6, 13));
        Tool t = new Tool(this, icon, fg);
        b.addView(t, new LinearLayout.LayoutParams(px(20), px(20)));
        TextView tx = HomeGlassUi.text(this, label, 16, fg, on ? HomeGlassUi.MED : HomeGlassUi.REG);
        tx.setPadding(px(8), 0, 0, 0);
        b.addView(tx);
        b.setOnClickListener(l);
        return b;
    }

    // ---------------- cards ----------------

    /** One widget on screen: its glass, its view and how it updates. */
    private final class Card {
        final HomeLayout.Widget w;
        final FrameLayout view;
        final Glass glass;
        final LinearLayout body;
        final TextView right;
        Runnable update = () -> { };
        boolean glassSpotSet;
        View editBar;

        Card(HomeLayout.Widget w) {
            this.w = w;
            view = new FrameLayout(HomeActivity.this);
            glass = new Glass(HomeActivity.this, ink, 26);
            view.setBackground(glass);
            view.setPadding(px(16, 12), px(12, 8), px(16, 12), px(16, 10));
            LinearLayout inner = new LinearLayout(HomeActivity.this);
            inner.setOrientation(LinearLayout.VERTICAL);
            LinearLayout head = new LinearLayout(HomeActivity.this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(px(4), px(2), px(4), px(12, 6));
            head.addView(HomeGlassUi.dot(HomeActivity.this, ink.text, 7));
            TextView t = HomeGlassUi.text(HomeActivity.this, title(w), 16, ink.text, HomeGlassUi.REG);
            t.setPadding(px(8), 0, 0, 0);
            head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            right = HomeGlassUi.text(HomeActivity.this, "", 13, ink.dim, HomeGlassUi.REG);
            head.addView(right);
            inner.addView(head);
            body = new LinearLayout(HomeActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);
            inner.addView(body, new LinearLayout.LayoutParams(-1, weight(w.kind) > 0 ? 0 : -2, 1f));
            view.addView(inner, new FrameLayout.LayoutParams(-1, -1));
            view.setOnLongClickListener(v -> { setEditing(!editing); return true; });
            view.setOnClickListener(v -> {
                if (editing) colorWidget(this);
                else open(w);
            });
            if (editing) addEditBar();
        }

        void addEditBar() {
            LinearLayout bar = new LinearLayout(HomeActivity.this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setPadding(px(4), px(4), px(4), px(4));
            bar.setBackground(HomeGlassUi.fill(HomeActivity.this, ink.day ? 0xF2FFFFFF : 0xF0202028, 16));
            bar.setElevation(px(4));
            bar.addView(editBtn(Tool.UP, v -> moveWidget(w, -1)));
            bar.addView(editBtn(Tool.DOWN, v -> moveWidget(w, 1)));
            bar.addView(editBtn(Tool.PALETTE, v -> colorWidget(this)));
            if (!HomeLayout.APPS.equals(w.kind)) bar.addView(editBtn(Tool.MINUS, v -> removeWidget(w)));
            view.addView(bar, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
            editBar = bar;
            glass.selected = true;
        }

        View editBtn(int icon, View.OnClickListener l) {
            Tool t = new Tool(HomeActivity.this, icon, ink.text);
            t.setPadding(px(8), px(8), px(8), px(8));
            t.setOnClickListener(l);
            t.setLayoutParams(new LinearLayout.LayoutParams(px(40), px(40)));
            return t;
        }
    }

    private String title(HomeLayout.Widget w) {
        if (HomeLayout.VALUE.equals(w.kind)) {
            Param p = Catalog.byId(w.param);
            return p == null ? w.param : p.name;
        }
        if (HomeLayout.ENGINE.equals(w.kind)) return Catalog.vehicle() == Vehicle.JEEP ? "Engine computer" : "Engine";
        return HomeLayout.title(w.kind);
    }

    private void open(HomeLayout.Widget w) {
        switch (w.kind) {
            case HomeLayout.MAP: HomeNav.open(this, HomeTiles.MAP); break;
            case HomeLayout.MUSIC: music.windowTap(); break;
            case HomeLayout.TRIP: if (jeep() || Catalog.porsche()) HomeNav.open(this, HomeTiles.REPORTS); break;
            case HomeLayout.HEALTH: HomeNav.open(this, HomeTiles.CODES); break;
            case HomeLayout.APPS: break;
            case HomeLayout.VALUE: HomeNav.open(this, HomeTiles.DASH); break;
            default: HomeNav.open(this, HomeTiles.CENTER);
        }
    }

    private Card card(HomeLayout.Widget w) {
        Card c = new Card(w);
        switch (w.kind) {
            case HomeLayout.ENGINE: buildEngine(c); engineCard = c; break;
            case HomeLayout.MAP: buildMap(c); break;
            case HomeLayout.MUSIC: buildMusic(c); break;
            case HomeLayout.TRIP: buildTrip(c); break;
            case HomeLayout.APPS: buildApps(c); break;
            case HomeLayout.HEALTH: buildHealth(c); break;
            case HomeLayout.GRAPH: buildGraph(c, c.body, true); break;
            default: buildValue(c);
        }
        return c;
    }

    // ---- shared pieces ----

    private LinearLayout panel(LinearLayout parent, float weight) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(HomeGlassUi.panel(this, ink, 16));
        p.setPadding(px(16, 12), px(8, 6), px(16, 12), px(8, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, weight > 0 ? 0 : -2, weight);
        if (parent.getChildCount() > 0) lp.topMargin = px(12, 8);
        parent.addView(p, lp);
        return p;
    }

    /** A labelled row with a dot and a value chip; returns {value, unit, dot holder}. */
    private TextView[] row(LinearLayout parent, int dotColor, String label, String unit, float textSp) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, px(4, 2), 0, px(4, 2));
        r.addView(HomeGlassUi.dot(this, dotColor, 7));
        TextView l = HomeGlassUi.text(this, label, textSp, ink.dim, HomeGlassUi.REG);
        l.setPadding(px(12, 8), 0, px(8, 4), 0);
        l.setSingleLine(true);
        r.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.BOTTOM | Gravity.END);
        chip.setBackground(HomeGlassUi.fill(this, ink.chip, 10));
        chip.setPadding(px(12, 8), px(8, 4), px(12, 8), px(8, 4));
        chip.setMinimumWidth(px(104, 84));
        TextView v = HomeGlassUi.text(this, "--", textSp + 3, ink.text, HomeGlassUi.REG);
        TextView u = HomeGlassUi.text(this, unit, 12, ink.faint, HomeGlassUi.REG);
        u.setPadding(px(4), 0, 0, px(1));
        chip.addView(v);
        chip.addView(u);
        r.addView(chip);
        parent.addView(r);
        return new TextView[]{v, u, l};
    }

    private static void set(TextView v, CharSequence s) {
        if (v != null && !s.toString().contentEquals(v.getText())) v.setText(s);
    }

    private static void color(TextView v, int c) { if (v != null && v.getCurrentTextColor() != c) v.setTextColor(c); }

    // ---- Engine computer ----

    private void buildEngine(Card c) {
        LinearLayout big = panel(c.body, 0);
        boolean small = compact();
        LinearLayout sp = new LinearLayout(this);
        sp.setOrientation(LinearLayout.HORIZONTAL);
        sp.setGravity(small ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
        TextView speed = HomeGlassUi.text(this, "--", small ? 44 : 76, ink.text, HomeGlassUi.THIN);
        TextView unit = HomeGlassUi.text(this, "mph", small ? 15 : 18, ink.faint, HomeGlassUi.REG);
        unit.setPadding(px(8), 0, 0, small ? 0 : px(12));
        if (small) {
            // short screen: the label, the number and the unit share one line
            big.addView(sp);
            sp.addView(HomeGlassUi.text(this, "Speed", 13, ink.dim, HomeGlassUi.REG), new LinearLayout.LayoutParams(0, -2, 1f));
            sp.addView(speed);
            sp.addView(unit);
        } else {
            big.addView(HomeGlassUi.text(this, "Speed", 13, ink.dim, HomeGlassUi.REG));
            sp.addView(speed);
            sp.addView(unit);
            big.addView(sp);
        }

        LinearLayout rows = panel(c.body, 0);
        TextView[] rpm = row(rows, ink.info, "Engine", "rpm", 17);
        TextView[] cool = row(rows, ink.good, "Coolant", "°F", 17);
        TextView[] batt = row(rows, ink.good, "Battery", "V", 17);
        TextView[] trim = row(rows, ink.warn, jeep() ? "Long trim" : "Fuel trim", "%", 17);

        Runnable graph = () -> { };
        if (!small) {                       // the 10 minute graph needs height a head unit does not have
            LinearLayout g = panel(c.body, 1f);
            graph = buildGraph(c, g, false);
        } else c.body.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));
        final Runnable graphRun = graph;
        final int[] codesLook = {-1};

        LinearLayout alerts = small ? rows : panel(c.body, 0);      // short screen: one panel, no second frame
        LinearLayout codeRow = new LinearLayout(this);
        codeRow.setOrientation(LinearLayout.HORIZONTAL);
        codeRow.setGravity(Gravity.CENTER_VERTICAL);
        codeRow.setPadding(0, px(4), 0, px(4));
        codeRow.addView(HomeGlassUi.dot(this, ink.bad, 7));
        TextView cl = HomeGlassUi.text(this, "Trouble codes", 16, ink.dim, HomeGlassUi.REG);
        cl.setPadding(px(12), 0, 0, 0);
        codeRow.addView(cl, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView codes = HomeGlassUi.text(this, "--", 15, ink.text, HomeGlassUi.MED);
        codes.setPadding(px(12), px(4), px(12), px(4));
        codes.setOnClickListener(v -> { if (service != null) CodesDialog.show(this, service); else HomeNav.open(this, HomeTiles.CODES); });
        codeRow.addView(codes);
        alerts.addView(codeRow);
        TextView[] oil = jeep() || Catalog.porsche() ? row(alerts, ink.faint, "Oil change", "mi", 16) : null;
        TextView[] fuelLeft = jeep() ? row(alerts, ink.warn, "Fuel left (est.)", "gal", 16) : null;
        if (fuelLeft != null)               // tap the row to tell the dash what is in the tank
            ((View) fuelLeft[2].getParent()).setOnClickListener(v -> FuelLevelDialog.show(this, () -> { }));

        c.update = () -> {
            set(c.right, service != null && service.status() == LinkService.Status.LIVE ? "live" : "");
            color(c.right, ink.good);
            Double mph = val("speed"), r = val("rpm"), t = val("coolant"), v = val("batt_v", "dongle_v"), lt = trimNow();
            set(speed, mph == null ? "--" : String.valueOf(Math.round(mph)));
            set(rpm[0], r == null ? "--" : String.valueOf(Math.round(r)));
            set(cool[0], t == null ? "--" : String.valueOf(Math.round(t)));
            color(cool[0], t != null && t >= HomeStrip.OVERHEAT_F ? ink.bad : ink.text);
            set(batt[0], v == null ? "--" : String.format(Locale.US, "%.1f", v));
            color(batt[0], v != null && v < 11.8 ? ink.bad : ink.text);
            set(trim[0], lt == null ? "--" : (lt > 0 ? "+" : lt < 0 ? "−" : "") + Math.abs(Math.round(lt)));
            color(trim[0], lt != null && Math.abs(lt) >= 10 ? ink.warn : ink.text);
            Integer n = codeCount();
            boolean any = n != null && n > 0;
            set(codes, n == null ? "--" : any ? n + " · Read" : "none");
            if (codesLook[0] != (any ? 1 : 0)) {             // a new background redraws the whole card: only when it differs
                codesLook[0] = any ? 1 : 0;
                codes.setTextColor(any ? 0xFF111111 : ink.text);
                codes.setBackground(HomeGlassUi.fill(this, any ? ink.bad : ink.chip, 9));
            }
            if (oil != null) {
                Double left = oilLeftNow();
                set(oil[0], left == null ? "--" : String.format(Locale.US, "%,d", Math.round(Math.abs(left))));
                set(oil[1], left != null && left < 0 ? "mi over" : "mi");
                color(oil[0], left != null && left < 500 ? ink.warn : ink.text);
            }
            if (fuelLeft != null) {
                Double gal = FuelStore.get(this).levelGal();
                set(fuelLeft[0], gal == null ? "--" : String.format(Locale.US, "~%.1f", gal));
                set(fuelLeft[1], gal == null ? "tap to set" : "gal");
                color(fuelLeft[0], gal != null && gal < 3 ? ink.warn : ink.text);
            }
            graphRun.run();
        };
    }

    /** Miles to the next oil change: the Maintenance tracker's, or (Cayenne, tracker odometer not set) the dash's own oil countdown. */
    private Double oilLeftNow() {
        Double left = MaintStore.get(this).oilLeft();
        if (left == null && Catalog.porsche() && service != null) left = service.oilCountdown().milesLeft();
        return left;
    }

    private Integer codesCache;
    private long codesAt;

    private Integer codeCount() {
        long now = System.currentTimeMillis();
        if (now - codesAt > 5000) {
            codesAt = now;
            codesCache = CodeHistoryStore.countSince(this, now - 30L * 86400000L);
        }
        return codesCache;
    }

    // ---- graph ----

    private Runnable buildGraph(Card c, LinearLayout into, boolean own) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView a = HomeGlassUi.text(this, "Last 10 min", 12, ink.faint, HomeGlassUi.REG);
        head.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(HomeGlassUi.text(this, "rpm · battery", 12, ink.faint, HomeGlassUi.REG));
        LinearLayout box = own ? panel(into, 1f) : into;
        box.addView(head);
        HomeGlassUi.Graph g = new HomeGlassUi.Graph(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
        lp.topMargin = px(8);
        g.setMinimumHeight(px(48));
        box.addView(g, lp);
        final long[] last = {0};
        Runnable r = () -> {
            long now = LinkService.now();
            if (service == null || now - last[0] < 5000) return;
            last[0] = now;
            g.set(new double[][]{service.rpmSeries().recent(now), service.battSeries().recent(now)}, new int[]{ink.info, ink.good});
        };
        if (own) c.update = r;
        return r;
    }

    // ---- Trip ----

    private void buildTrip(Card c) {
        LinearLayout p = panel(c.body, 0);
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        for (LinearLayout r : new LinearLayout[]{r1, r2}) { r.setOrientation(LinearLayout.HORIZONTAL); p.addView(r); }
        TextView[] miles = row(half(r1, false), ink.info, "Distance", "mi", 15);
        TextView[] time = row(half(r1, true), ink.info, "Time", "min", 15);
        TextView[] avg = row(half(r2, false), ink.info, "Avg", "mph", 15);
        TextView[] idle = row(half(r2, true), ink.info, "Idle", "min", 15);
        for (TextView[] t : new TextView[][]{miles, time, avg, idle}) ((View) t[0].getParent()).setMinimumWidth(px(84));
        c.right.setText("since key on");
        c.update = () -> {
            if (service == null) return;
            TripMeter m = service.trip();
            set(miles[0], String.format(Locale.US, "%.1f", m.miles()));
            set(time[0], String.valueOf(Math.round(m.runMinutes())));
            Double a = m.avgMph();
            set(avg[0], a == null ? "--" : String.valueOf(Math.round(a)));
            set(idle[0], String.valueOf(Math.round(m.idleMinutes())));
        };
    }

    private LinearLayout half(LinearLayout r, boolean second) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (second) lp.leftMargin = px(16);
        r.addView(h, lp);
        return h;
    }

    // ---- Health ----

    private void buildHealth(Card c) {
        LinearLayout p = panel(c.body, 0);
        TextView[] codes = row(p, ink.bad, "Trouble codes", "", 16);
        TextView[] cool = row(p, ink.good, "Coolant", "", 16);
        TextView[] chg = row(p, ink.good, "Charging", "", 16);
        TextView[] fuel = row(p, ink.warn, "Fuel trim", "", 16);
        TextView[] oil = jeep() || Catalog.porsche() ? row(p, ink.faint, "Oil change", "mi", 16) : null;
        c.update = () -> {
            Integer n = codeCount();
            set(codes[0], n == null ? "--" : n == 0 ? "none" : n + " stored");
            color(codes[0], n != null && n > 0 ? ink.bad : ink.text);
            Double t = val("coolant"), r = val("rpm"), v = val("batt_v", "dongle_v"), lt = trimNow();
            set(cool[0], t == null ? "--" : t >= HomeStrip.OVERHEAT_F ? "hot" : t < 160 && r != null && r > 300 ? "warming" : "normal");
            color(cool[0], t != null && t >= HomeStrip.OVERHEAT_F ? ink.bad : ink.text);
            boolean running = r != null && r > 500;
            set(chg[0], v == null ? "--" : !running ? String.format(Locale.US, "%.1f V", v) : v < 13.0 ? "low" : v > 15.0 ? "high" : "normal");
            color(chg[0], running && v != null && (v < 13.0 || v > 15.0) ? ink.warn : ink.text);
            set(fuel[0], lt == null ? "--" : lt <= -10 ? "rich" : lt >= 10 ? "lean" : "normal");
            color(fuel[0], lt != null && Math.abs(lt) >= 10 ? ink.warn : ink.text);
            if (oil != null) {
                Double left = oilLeftNow();
                set(oil[0], left == null ? "--" : String.format(Locale.US, "%,d", Math.round(Math.abs(left))));
                set(oil[1], left != null && left < 0 ? "mi over" : "mi");
            }
        };
    }

    // ---- one live value ----

    private void buildValue(Card c) {
        LinearLayout p = panel(c.body, 0);
        LinearLayout sp = new LinearLayout(this);
        sp.setOrientation(LinearLayout.HORIZONTAL);
        sp.setGravity(Gravity.BOTTOM);
        TextView v = HomeGlassUi.text(this, "--", 56, ink.text, HomeGlassUi.THIN);
        Param pr = Catalog.byId(c.w.param);
        TextView u = HomeGlassUi.text(this, pr == null ? "" : pr.unit, 16, ink.faint, HomeGlassUi.REG);
        u.setPadding(px(8), 0, 0, px(12));
        sp.addView(v);
        sp.addView(u);
        p.addView(sp);
        boolean fine = Arrays.asList("batt_v", "o2_front", "o2_rear", "map_v", "inj_ms").contains(c.w.param);
        c.update = () -> {
            Double x = val(c.w.param);
            set(v, x == null ? "--" : fine ? String.format(Locale.US, x < 2 ? "%.2f" : "%.1f", x) : String.valueOf(Math.round(x)));
        };
    }

    // ---- Apps ----

    private final List<HomeGlassUi.AppIcon> codeIcons = new ArrayList<>();

    private void buildApps(Card c) {
        codeIcons.clear();
        List<HomeTiles.Tile> all = appOrder();
        String hidden = prefs.getString(HIDDEN_PREF, "");
        List<HomeTiles.Tile> tiles = HomeTiles.visible(all, hidden);
        List<HomeTiles.Tile> off = HomeTiles.hiddenOf(all, hidden);
        c.right.setText(editing ? "hold and drag to move" : "hold to edit");
        int cells = tiles.size() + (editing ? 1 : 0);
        int cols = 4, rows = Math.max(1, (cells + cols - 1) / cols);
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            c.body.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
            for (int k = 0; k < cols; k++) {
                final int i = r * cols + k;
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                row.addView(cell, new LinearLayout.LayoutParams(0, -1, 1f));
                if (editing) cell.setOnDragListener((v, e) -> appDrag(v, e, Math.min(i, tiles.size() - 1)));
                if (editing && i == tiles.size()) {
                    HomeGlassUi.AppIcon plus = new HomeGlassUi.AppIcon(this, "+", ink);
                    plus.plus = true;
                    cell.addView(plus, new LinearLayout.LayoutParams(px(58, 46), px(58, 46)));
                    TextView l = HomeGlassUi.text(this, off.isEmpty() ? "All shown" : "Add app", 13, ink.dim, HomeGlassUi.REG);
                    l.setGravity(Gravity.CENTER);
                    l.setPadding(0, px(8, 3), 0, 0);
                    cell.addView(l);
                    cell.setOnClickListener(v -> addApps(off));
                    continue;
                }
                if (i >= tiles.size()) continue;
                HomeTiles.Tile t = tiles.get(i);
                HomeGlassUi.AppIcon ic = new HomeGlassUi.AppIcon(this, t.id, ink);
                ic.minus = editing;
                if (HomeTiles.CODES.equals(t.id)) codeIcons.add(ic);
                cell.addView(ic, new LinearLayout.LayoutParams(px(58, 46), px(58, 46)));
                TextView l = HomeGlassUi.text(this, t.title, compact() ? 11 : 13, ink.dim, HomeGlassUi.REG);
                l.setSingleLine(true);
                l.setEllipsize(android.text.TextUtils.TruncateAt.END);
                l.setGravity(Gravity.CENTER);
                l.setPadding(0, px(8, 3), 0, 0);
                cell.addView(l);
                if (editing) {
                    cell.setOnClickListener(v -> hideApp(t, tiles.size()));
                    cell.setOnLongClickListener(v -> {
                        v.startDragAndDrop(android.content.ClipData.newPlainText("app", t.id), new View.DragShadowBuilder(v), i, 0);
                        v.setAlpha(0.3f);
                        return true;
                    });
                } else {
                    cell.setOnClickListener(v -> HomeNav.open(this, t.id));
                    cell.setOnLongClickListener(v -> { setEditing(true); return true; });
                }
            }
        }
        c.update = () -> {
            Integer n = codeCount();
            for (HomeGlassUi.AppIcon ic : codeIcons) {
                boolean b = n != null && n > 0;
                if (ic.badge != b) { ic.badge = b; ic.invalidate(); }
            }
        };
    }

    private final Runnable rebuild = this::build;

    private List<HomeTiles.Tile> appOrder() {
        List<HomeTiles.Tile> out = new ArrayList<>();
        for (HomeTiles.Tile t : HomeTiles.ordered(HomeTiles.forVehicle(Catalog.vehicle(), false), prefs.getString(ORDER_PREF, null)))
            if (!HomeTiles.SETTINGS.equals(t.id)) out.add(t);
        return out;
    }

    /** A dragged app dropped on cell {@code to}: tint the cell while over it, move and save on drop. */
    private boolean appDrag(View cell, android.view.DragEvent e, int to) {
        switch (e.getAction()) {
            case android.view.DragEvent.ACTION_DRAG_STARTED: return e.getLocalState() instanceof Integer;
            case android.view.DragEvent.ACTION_DRAG_ENTERED: cell.setBackground(HomeGlassUi.fill(this, ink.chip, 14)); return true;
            case android.view.DragEvent.ACTION_DRAG_EXITED: cell.setBackground(null); return true;
            case android.view.DragEvent.ACTION_DROP:
                int from = (Integer) e.getLocalState();
                if (from != to && to >= 0) {
                    prefs.edit().putString(ORDER_PREF, HomeTiles.moveVisible(appOrder(), prefs.getString(HIDDEN_PREF, ""), from, to)).apply();
                }
                main.removeCallbacks(rebuild);
                main.post(rebuild);
                return true;
            case android.view.DragEvent.ACTION_DRAG_ENDED:
                if (!e.getResult()) { main.removeCallbacks(rebuild); main.post(rebuild); }
                return true;
            default: return true;
        }
    }

    private void hideApp(HomeTiles.Tile t, int shown) {
        if (shown <= 1) { Toast.makeText(this, "Keep at least one app", Toast.LENGTH_SHORT).show(); return; }
        prefs.edit().putString(HIDDEN_PREF, HomeTiles.setHidden(prefs.getString(HIDDEN_PREF, ""), t.id, true)).apply();
        build();
        Toast.makeText(this, t.title + " removed from Home. Add app puts it back.", Toast.LENGTH_SHORT).show();
    }

    private void addApps(List<HomeTiles.Tile> off) {
        if (off.isEmpty()) { Toast.makeText(this, "Every app is already on Home", Toast.LENGTH_SHORT).show(); return; }
        String[] names = new String[off.size()];
        boolean[] pick = new boolean[off.size()];
        for (int i = 0; i < names.length; i++) names[i] = off.get(i).title;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Add apps")
                .setMultiChoiceItems(names, pick, (d, w, on) -> pick[w] = on)
                .setPositiveButton("Add", (d, x) -> {
                    String h = prefs.getString(HIDDEN_PREF, "");
                    for (int i = 0; i < pick.length; i++) if (pick[i]) h = HomeTiles.setHidden(h, off.get(i).id, false);
                    prefs.edit().putString(HIDDEN_PREF, h).apply();
                    build();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---- Now playing ----

    private void buildMusic(Card c) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        c.body.addView(row, new LinearLayout.LayoutParams(-1, -1));
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF8F7BFF, 0xFF4A3FA8, 0xFF141428});
        ph.setCornerRadius(px(16));
        art.setBackground(ph);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(16)); }
        });
        art.setClipToOutline(true);
        row.addView(art, new LinearLayout.LayoutParams(px(132, 92), px(132, 92)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(px(16, 12), 0, 0, 0);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView title = HomeGlassUi.text(this, "Nothing playing", compact() ? 18 : 22, ink.text, HomeGlassUi.REG);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView artist = HomeGlassUi.text(this, "Tap to open your music", 14, ink.dim, HomeGlassUi.REG);
        artist.setPadding(0, px(4), 0, 0);
        words.addView(title);
        words.addView(artist);
        Progress bar = new Progress(this);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, px(4));
        bp.topMargin = px(16, 8);
        words.addView(bar, bp);
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, px(48));
        cp.topMargin = px(12, 6);
        words.addView(ctl, cp);
        Tool prev = new Tool(this, Tool.PREV, ink.text), next = new Tool(this, Tool.NEXT, ink.text);
        Tool play = new Tool(this, Tool.PLAY, ink.accentText);
        play.setBackground(HomeGlassUi.fill(this, ink.day ? 0xFF4B5BFF : 0xF0EEEEF6, 13));
        play.setPadding(px(16), px(12), px(16), px(12));
        prev.setPadding(px(12), px(12), px(12), px(12));
        next.setPadding(px(12), px(12), px(12), px(12));
        ctl.addView(prev, new LinearLayout.LayoutParams(px(48), px(48)));
        ctl.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ctl.addView(play, new LinearLayout.LayoutParams(px(58), px(46)));
        ctl.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        ctl.addView(next, new LinearLayout.LayoutParams(px(48), px(48)));
        prev.setOnClickListener(v -> music.transport(-1));
        play.setOnClickListener(v -> music.transport(0));
        next.setOnClickListener(v -> music.transport(1));
        c.right.setText("");
        final Bitmap[] shown = {null};
        final List<View> extras = new ArrayList<>();
        final String[] offered = {""};
        c.update = () -> {
            musicExtras(ctl, extras, offered);
            if (!music.hasSession()) {
                set(title, "Nothing playing");
                set(artist, "Tap to open your music");
                bar.set(0);
                play.icon(Tool.PLAY);
                if (shown[0] != null) { art.setImageDrawable(null); shown[0] = null; }
                return;
            }
            String t = music.title(), a = music.artist();
            set(title, t == null ? "Playing" : t);
            set(artist, a == null ? "" : a);
            long pos = music.positionMs(), dur = music.durationMs();
            bar.set(pos >= 0 && dur > 0 ? (float) pos / dur : 0);
            play.icon(music.playing() ? Tool.PAUSE : Tool.PLAY);
            Bitmap b = music.art();
            if (b != shown[0]) { art.setImageBitmap(b); shown[0] = b; }
        };
    }

    /**
     * The music app's own buttons (shuffle, save, ...) at the ends of the controls row, as many as fit. Rebuilt
     * only when what it offers changes.
     */
    private void musicExtras(LinearLayout ctl, List<View> added, String[] offered) {
        List<android.media.session.PlaybackState.CustomAction> list = music.extras();
        int room = (ctl.getWidth() - px(48 + 58 + 48)) / px(44);
        int n = Math.max(0, Math.min(list.size(), room));
        StringBuilder now = new StringBuilder();
        for (int i = 0; i < n; i++) now.append(list.get(i).getAction()).append(list.get(i).getIcon()).append(';');
        if (now.toString().equals(offered[0])) return;
        offered[0] = now.toString();
        for (View v : added) ctl.removeView(v);
        added.clear();
        for (int i = 0; i < n; i++) {
            final int which = i;
            ImageView b = new ImageView(this);
            b.setImageDrawable(music.extraIcon(list.get(i)));
            b.setColorFilter(ink.text);
            b.setScaleType(ImageView.ScaleType.FIT_CENTER);
            b.setPadding(px(10), px(10), px(10), px(10));
            b.setContentDescription(list.get(i).getName());
            b.setOnClickListener(v -> music.extra(which));
            boolean left = i < (n + 1) / 2;
            ctl.addView(b, left ? i : ctl.getChildCount(), new LinearLayout.LayoutParams(px(44), px(44)));
            added.add(b);
        }
    }

    private void refreshMusic() {
        for (Card c : cards) if (HomeLayout.MUSIC.equals(c.w.kind)) c.update.run();
    }

    // ---- Map ----

    private void buildMap(Card c) {
        mapCard = new MapCard(this);
        c.body.addView(mapCard.box, new LinearLayout.LayoutParams(-1, -1));
        c.right.setText("offline");
        View cover = new View(this);                         // the map is looked at; a tap opens the full Map
        cover.setOnClickListener(v -> { if (editing) colorWidget(c); else HomeNav.open(this, HomeTiles.MAP); });
        cover.setOnLongClickListener(v -> { setEditing(!editing); return true; });
        mapCard.box.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        c.update = () -> mapCard.update(service);
    }

    /** The map in its card: a MapLibre view that follows the Jeep, at a low frame cap. */
    private final class MapCard {
        static final int FPS = 8;
        static final double ZOOM = 15.5;
        final FrameLayout box;
        /** The map itself, made after Home's first frame (it is the slowest part of the screen); null until then. */
        private MapSurface surface;
        final TextView note;
        boolean haveCentered, positionOn, asked, usable;
        private int gpsTick;

        MapCard(Context c) {
            box = new FrameLayout(c);
            float r = 16 * dp;
            box.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
            });
            box.setClipToOutline(true);
            box.setBackgroundColor(ink.day ? 0xFFE9ECF5 : 0xFF14161C);
            note = HomeGlassUi.text(c, "", 15, ink.text, HomeGlassUi.REG);
            note.setPadding(px(16), px(8), px(16), px(8));
            note.setBackground(HomeGlassUi.fill(c, ink.day ? 0xEEFFFFFF : 0xE6161618, 12));
            box.addView(note, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            TextView credit = HomeGlassUi.text(c, MapLimits.ATTRIBUTION, 9, ink.dim, HomeGlassUi.REG);
            credit.setPadding(px(8), px(4), px(8), px(4));
            box.addView(credit, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        }

        void start() {
            on = true;
            if (surface == null) afterFrame(this::open);
            else surface.start();
        }

        private boolean on, gone;

        private void open() {
            if (gone || !on || surface != null) return;
            long t0 = PerfWatch.begin();
            surface = new MapSurface(HomeActivity.this, true, 26.71, -80.06, 10);
            surface.setInteractive(false);
            surface.setMaxFps(FPS);
            surface.setTheme(ink.day ? MapStyle.Theme.XP : MapStyle.Theme.DARK);
            box.addView(surface, 0, new FrameLayout.LayoutParams(-1, -1));
            surface.start();
            PerfWatch.end("Home map", t0);
            update(service);
        }

        void stop() {
            on = false;
            if (surface != null) surface.stop();
            if (service != null && positionOn) service.wantPosition("home", false);
            positionOn = false;
        }

        void destroy() {
            stop();
            gone = true;
            if (surface != null) surface.destroy();
        }

        void update(LinkService s) {
            if (s == null) return;
            if (!positionOn && ++gpsTick % 3 == 1) {          // each look asks the system: not every second
                usable = GpsFeed.usable(HomeActivity.this);
                if (usable) positionOn = s.wantPosition("home", true);
            }
            if (!positionOn && !usable && !asked) {
                asked = true;
                if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 23);
            }
            LiveValues v = s.values();
            long now = LinkService.now();
            Double lat = v.get(DrivePositions.LAT, now), lon = v.get(DrivePositions.LON, now), brg = v.get(DrivePositions.BEARING, now);
            if (lat != null && lon != null) {
                note.setVisibility(View.GONE);
                if (surface != null) surface.setMe(lat, lon, brg == null ? 0 : brg);
                if (surface != null && surface.ready()) {
                    surface.center(lat, lon, Double.NaN, ZOOM, haveCentered);
                    haveCentered = true;
                }
            } else {
                set(note, (positionOn || usable) && GpsFeed.locationOn(HomeActivity.this) ? "Waiting for GPS" : "Location is off");
                note.setVisibility(View.VISIBLE);
            }
        }
    }

    // ---------------- edit mode ----------------

    private void setEditing(boolean on) {
        if (editing == on) return;
        editing = on;
        build();
    }

    private void saveLayout() {
        prefs.edit().putString(LAYOUT_PREF, layout.format()).apply();
        build();
    }

    private void moveWidget(HomeLayout.Widget w, int by) { layout.move(w, by); saveLayout(); }

    private void removeWidget(HomeLayout.Widget w) { if (layout.remove(w)) saveLayout(); }

    private void resetLayout() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Reset Home?")
                .setMessage("Puts back the five standard widgets with the moving colors.")
                .setPositiveButton("Reset", (d, x) -> { layout = HomeLayout.parse(HomeLayout.DEFAULT); saveLayout(); })
                .setNegativeButton("Cancel", null).show();
    }

    private void addWidget() {
        String[] kinds = HomeLayout.ADDABLE;
        String[] names = new String[kinds.length];
        for (int i = 0; i < kinds.length; i++) names[i] = HomeLayout.title(kinds[i]) + "  ·  " + HomeLayout.describe(kinds[i]);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Add a widget")
                .setItems(names, (d, i) -> {
                    String k = kinds[i];
                    if (HomeLayout.MAP.equals(k) && !jeep()) { Toast.makeText(this, "The offline map is for the Jeep", Toast.LENGTH_SHORT).show(); return; }
                    if (HomeLayout.VALUE.equals(k)) { pickValue(); return; }
                    layout.add(new HomeLayout.Widget(k, null, Float.NaN));
                    saveLayout();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void pickValue() {
        List<String> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String id : HomeLayout.VALUES) {
            Param p = Catalog.byId(id);
            if (p == null) continue;
            ids.add(id);
            names.add(p.name + (p.unit.isEmpty() ? "" : " (" + p.unit + ")"));
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Which value?")
                .setItems(names.toArray(new String[0]), (d, i) -> {
                    layout.add(new HomeLayout.Widget(HomeLayout.VALUE, ids.get(i), Float.NaN));
                    saveLayout();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void chooseMode() {
        HomeGlass.Mode[] ms = HomeGlass.Mode.values();
        String[] names = new String[ms.length];
        for (int i = 0; i < ms.length; i++) names[i] = HomeGlass.label(ms[i]);
        int cur = HomeGlass.mode(prefs.getString(MODE_PREF, null)).ordinal();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("What moves the colors")
                .setSingleChoiceItems(names, cur, (d, i) -> {
                    prefs.edit().putString(MODE_PREF, ms[i].name()).apply();
                    d.dismiss();
                    colorTick();
                })
                .setNegativeButton("Close", null).show();
    }

    /** The per-widget colour slider: a hue for this widget alone, or back to the moving colours. */
    private void colorWidget(Card c) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(24), px(16), px(24), px(8));
        View swatch = new View(this);
        Glass g = new Glass(this, ink, 18);
        float start = Float.isNaN(c.w.hue) ? 230 : c.w.hue;
        g.tint(HomeGlass.color(start));
        g.glowAt(0.3f, 0.2f, 1.4f);
        swatch.setBackground(g);
        FrameLayout sw = new FrameLayout(this);
        sw.setBackgroundColor(ink.bg);
        sw.addView(swatch, new FrameLayout.LayoutParams(-1, -1));
        box.addView(sw, new LinearLayout.LayoutParams(-1, px(96)));
        SeekBar bar = new SeekBar(this);
        bar.setMax(359);
        bar.setProgress(Math.round(start));
        GradientDrawable rainbow = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{
                HomeGlass.color(0), HomeGlass.color(60), HomeGlass.color(120), HomeGlass.color(180), HomeGlass.color(240), HomeGlass.color(300), HomeGlass.color(359)});
        rainbow.setCornerRadius(px(6));
        rainbow.setSize(1, px(12));
        bar.setProgressDrawable(rainbow);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { g.tint(HomeGlass.color(p)); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, px(48));
        bl.topMargin = px(16);
        box.addView(bar, bl);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title(c.w) + " color")
                .setView(box)
                .setPositiveButton("Set", (d, x) -> { layout.replace(c.w, c.w.withHue(bar.getProgress())); saveLayout(); })
                .setNeutralButton("Moving colors", (d, x) -> { layout.replace(c.w, c.w.withHue(Float.NaN)); saveLayout(); })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- colours ----------------

    private final Runnable colorLoop = new Runnable() {
        @Override public void run() {
            // the values once a second, the slowly drifting colours on every third of those, in the same frame:
            // a colour step redraws every card's glass, the costliest thing Home does
            refresh();
            if (tickCount++ % 3 == 0) colorTick();
            main.postDelayed(this, REFRESH_MS);
        }
    };

    /** Where each widget's colour glows from, so neighbours do not all light the same corner. */
    private static float[] glowSpot(String kind) {
        switch (kind) {
            case HomeLayout.ENGINE: return new float[]{0.2f, 0f, 1.2f};
            case HomeLayout.MAP: return new float[]{0.9f, 1f, 0.8f};
            case HomeLayout.MUSIC: return new float[]{0.3f, 1f, 1.2f};
            case HomeLayout.TRIP: return new float[]{1f, 0f, 0.9f};
            case HomeLayout.APPS: return new float[]{0.5f, 1.1f, 0.8f};
            default: return new float[]{0.15f, 0.1f, 1f};
        }
    }

    private void colorTick() {
        int n = cards.size();
        if (n == 0) return;
        float[] fixed = new float[n];
        int engineAt = -1;
        for (int i = 0; i < n; i++) {
            fixed[i] = cards.get(i).w.hue;
            if (cards.get(i) == engineCard) engineAt = i;
        }
        Integer codes = codeCount();
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        float[] h = glass.step(HomeGlass.targets(HomeGlass.mode(prefs.getString(MODE_PREF, null)), n, System.currentTimeMillis(), hour,
                !ink.day, HomeGlass.engineState(val("rpm"), val("speed")), codes != null && codes > 0, engineAt, fixed));
        for (int i = 0; i < n; i++) {
            Card c = cards.get(i);
            if (c.glass.getBounds().isEmpty() || c.glassSpotSet) {
                c.glass.tint(HomeGlass.color(h[i]));
            } else {
                float[] s = glowSpot(c.w.kind);
                c.glass.glowAt(s[0], s[1], s[2]);
                c.glassSpotSet = true;
                c.glass.tint(HomeGlass.color(h[i]));
            }
        }
        if (grid != null && cards.size() > 1) grid.colors(HomeGlass.color(h[0]), HomeGlass.color(h[Math.min(1, n - 1)]));
    }

    // ---------------- life ----------------

    @Override
    protected void onStart() {
        super.onStart();
        if (fellBack) return;
        started = true;
        clockFormat = android.text.format.DateFormat.getTimeFormat(this);
        if (DAY_AUTO.equals(prefs.getString(DAY_PREF, DAY_AUTO))) night.start(this);
        if (mapCard != null) mapCard.start();
        afterFrame(this::connect);
        main.post(colorLoop);
    }

    /** The link and the music: after Home is on screen, so their own start-up work does not hold it back. */
    private void connect() {
        if (bound) return;
        try {
            startService(new Intent(this, LinkService.class));          // the link connects from the moment the app opens
        } catch (RuntimeException ignored) {
            // not allowed right now; the top bar shows the link state
        }
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        if (MusicSession.buttonOn(this) || MusicSession.hasAccess(this)) music.start();
    }

    private java.text.DateFormat clockFormat;

    @Override
    protected void onResume() {
        super.onResume();
        if (fellBack) return;
        HomeLayout now = HomeLayout.parse(prefs.getString(LAYOUT_PREF, null));
        if (!now.format().equals(layout.format()) || ink.day != dayNow()) { layout = now; safeBuild(); }
    }

    @Override
    protected void onStop() {
        if (fellBack) { super.onStop(); return; }
        main.removeCallbacksAndMessages(null);
        music.stop();
        keepDark();
        night.stop();
        if (mapCard != null) mapCard.stop();
        started = false;
        service = null;
        if (bound) {
            unbindService(this);
            bound = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (mapCard != null) { mapCard.destroy(); mapCard = null; }
        super.onDestroy();
    }

    private android.view.GestureDetector pageSwipe;

    /** Swipe left on Home (not while editing): the glass tiles gauge face, one page to the right. */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (pageSwipe == null) pageSwipe = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(android.view.MotionEvent a, android.view.MotionEvent e, float vx, float vy) {
                if (editing || a == null || e == null) return false;
                float dx = e.getX() - a.getX(), dy = e.getY() - a.getY();
                if (dx < -160 * dp && Math.abs(dx) > 2 * Math.abs(dy) && vx < 0) {
                    startActivity(new Intent(HomeActivity.this, GaugeFaceActivity.class));
                    return true;
                }
                return false;
            }
        });
        pageSwipe.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        Set<String> want = new LinkedHashSet<>(Arrays.asList("speed", "rpm", "coolant", "batt_v", "ltft", "ltft_b1", "trim_1", "trim_2"));
        for (HomeLayout.Widget w : layout.all()) if (w.param != null) want.add(w.param);
        service.setActiveParams(want);
        fillToolbar();
        refresh();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    // ---------------- values ----------------

    /** The fuel trim shown: the Jeep's long-term trim, or the Cayenne's two banks averaged. */
    private Double trimNow() {
        if (!Catalog.porsche()) return val("ltft", "ltft_b1");
        Double a = val("trim_1"), b = val("trim_2");
        return a == null ? b : b == null ? a : (a + b) / 2;
    }

    private Double val(String... ids) {
        if (service == null) return null;
        long t = LinkService.now();
        for (String id : ids) {
            Double v = service.values().get(id, t);
            if (v != null) return v;
        }
        return null;
    }

    private String lastValues;

    private void refresh() {
        long t0 = PerfWatch.begin();
        refreshNow();
        PerfWatch.end("Home refresh", t0);
    }

    private void refreshNow() {
        if (clockFormat == null) clockFormat = android.text.format.DateFormat.getTimeFormat(this);
        set(clock, clockFormat.format(new java.util.Date()));
        String[] link = HomeStrip.link(service == null ? null : service.status().name());
        boolean live = "LIVE".equals(link[0]);
        set(linkText, live ? "Engine computer live" : link[0].charAt(0) + link[0].substring(1).toLowerCase(Locale.US) + " · " + link[1]);
        int dc = live ? ink.good : "NO ACCESS".equals(link[0]) || "BUSY".equals(link[0]) ? ink.warn : ink.faint;
        if (dc != dotColor || linkDot != dotOn) {
            dotColor = dc;
            dotOn = linkDot;
            ((GradientDrawable) linkDot.getBackground()).setColor(dc);
        }
        refreshOffline();
        for (Card c : cards) {
            try {
                c.update.run();
            } catch (RuntimeException e) {
                Diag.info("HOME", "widget " + c.w.kind + " update failed: " + e);
            }
        }
    }

    private int offlineTick, dotColor;
    private View dotOn;

    private void refreshOffline() {
        if (OfflineAll.running()) { set(offlinePill, OfflineAll.progress() + "  · tap to stop"); return; }
        if (offlineTick++ % 30 == 0) {
            final Context app = getApplicationContext();
            new Thread(() -> {
                String s = OfflineAll.statusLine(app);
                main.post(() -> offlineText = s);
            }, "home-offline-status").start();
        }
        set(offlinePill, offlineText == null || offlineText.isEmpty() ? "Download for offline" : offlineText);
    }

    private void offlineTapped() {
        if (OfflineAll.running()) { OfflineAll.cancel(); return; }
        OfflineAll.start(this, () -> main.post(this::refresh));
        refresh();
    }

    // ---------------- small views ----------------

    /** The three columns, with thin wires from the engine computer to the cards in the middle column (not while editing). */
    private final class WireGrid extends LinearLayout {
        private final Paint wire = new Paint(Paint.ANTI_ALIAS_FLAG), dotP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int c0 = 0xFF5AC8FA, c1 = 0xFF3DDC84;

        WireGrid(Context c) {
            super(c);
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            wire.setStyle(Paint.Style.STROKE);
            wire.setStrokeWidth(1.6f * dp);
        }

        void colors(int a, int b) {
            if (a == c0 && b == c1) return;
            c0 = a;
            c1 = b;
            invalidate();
        }

        @Override
        protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            if (editing || getChildCount() < 2) return;
            ViewGroup left = (ViewGroup) getChildAt(0), mid = (ViewGroup) getChildAt(1);
            if (left.getChildCount() == 0 || engineCard == null || engineCard.view.getParent() != left) return;
            View src = engineCard.view;
            float x0 = left.getRight(), x1 = mid.getLeft();
            int n = Math.min(2, mid.getChildCount());
            for (int i = 0; i < n; i++) {
                View dst = mid.getChildAt(i);
                if (dst.getHeight() == 0) continue;
                float y0 = left.getTop() + src.getTop() + src.getHeight() * (i == 0 ? 0.22f : 0.68f);
                float y1 = mid.getTop() + dst.getTop() + 26 * dp;
                float mx = (x0 + x1) / 2;
                path.reset();
                path.moveTo(x0, y0);
                path.cubicTo(mx, y0, mx, y1, x1, y1);
                int col = i == 0 ? c0 : c1;
                wire.setColor((col & 0x00FFFFFF) | 0x99000000);
                c.drawPath(path, wire);
                dotP.setStyle(Paint.Style.FILL);
                dotP.setColor(col);
                c.drawCircle(x0, y0, 4.5f * dp, dotP);
                dotP.setColor(ink.bg);
                c.drawCircle(x1, y1, 4.5f * dp, dotP);
                dotP.setStyle(Paint.Style.STROKE);
                dotP.setStrokeWidth(1.6f * dp);
                dotP.setColor(ink.text);
                c.drawCircle(x1, y1, 4.5f * dp, dotP);
            }
        }
    }

    /** A thin progress line. */
    private final class Progress extends View {
        private float f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Progress(Context c) { super(c); }
        void set(float v) {
            v = Math.max(0, Math.min(1, v));
            if (Math.abs(v - f) < 0.002f) return;
            f = v;
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), r = h / 2;
            p.setColor(ink.day ? 0x1A000000 : 0x26FFFFFF);
            c.drawRoundRect(0, 0, getWidth(), h, r, r, p);
            p.setColor(ink.text);
            c.drawRoundRect(0, 0, getWidth() * f, h, r, r, p);
        }
    }

    /** A Home tile icon used as a button (the top bar's settings). */
    private final class IconButton extends View {
        private final String id;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        IconButton(Context c, String id, int color) { super(c); this.id = id; p.setColor(color); }
        @Override protected void onDraw(Canvas c) {
            p.setColor(ink.dim);
            HomeIcons.draw(c, id, getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) * 0.46f, p);
        }
    }

    /** Small line icons for the toolbar, the edit buttons and the music controls (24 x 24 grid, drawn in code). */
    static final class Tool extends View {
        static final int RECORD = 1, FLAG = 2, CODES = 3, SUN = 4, MOON = 5, PALETTE = 6, EDIT = 7, PLUS = 8, CHECK = 9, RESET = 10,
                UP = 11, DOWN = 12, MINUS = 13, PREV = 14, PLAY = 15, PAUSE = 16, NEXT = 17;
        private int icon;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path q = new Path();

        Tool(Context c, int icon, int color) {
            super(c);
            this.icon = icon;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        void icon(int i) { if (i != icon) { icon = i; invalidate(); } }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth() - getPaddingLeft() - getPaddingRight(), h = getHeight() - getPaddingTop() - getPaddingBottom();
            float s = Math.min(w, h) / 24f;
            c.save();
            c.translate(getPaddingLeft() + (w - 24 * s) / 2, getPaddingTop() + (h - 24 * s) / 2);
            c.scale(s, s);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.9f);
            q.reset();
            switch (icon) {
                case RECORD: c.drawCircle(12, 12, 7, p); p.setStyle(Paint.Style.FILL); c.drawCircle(12, 12, 3.2f, p); break;
                case FLAG: q.moveTo(5, 21); q.lineTo(5, 4); q.lineTo(17, 4); q.lineTo(14.5f, 8.5f); q.lineTo(17, 13); q.lineTo(5, 13); c.drawPath(q, p); break;
                case CODES: q.moveTo(12, 3); q.lineTo(22, 20.5f); q.lineTo(2, 20.5f); q.close(); c.drawPath(q, p); c.drawLine(12, 9.5f, 12, 14.5f, p); c.drawPoint(12, 17.5f, p); break;
                case SUN:
                    c.drawCircle(12, 12, 4, p);
                    for (int k = 0; k < 8; k++) {
                        double a = Math.PI * k / 4;
                        c.drawLine((float) (12 + 7 * Math.cos(a)), (float) (12 + 7 * Math.sin(a)), (float) (12 + 9.5 * Math.cos(a)), (float) (12 + 9.5 * Math.sin(a)), p);
                    }
                    break;
                case MOON: q.addCircle(12, 12, 8.5f, Path.Direction.CW); Path cut = new Path(); cut.addCircle(16.5f, 8, 7.5f, Path.Direction.CW); q.op(cut, Path.Op.DIFFERENCE); c.drawPath(q, p); break;
                case PALETTE:
                    c.drawCircle(12, 12, 9, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(8, 9.5f, 1.6f, p); c.drawCircle(12.5f, 7.5f, 1.6f, p); c.drawCircle(16.5f, 10.5f, 1.6f, p); c.drawCircle(9, 15, 1.6f, p);
                    break;
                case EDIT: q.moveTo(4, 20); q.lineTo(5, 15.5f); q.lineTo(16, 4.5f); q.lineTo(19.5f, 8); q.lineTo(8.5f, 19); q.close(); c.drawPath(q, p); c.drawLine(13.5f, 7, 17, 10.5f, p); break;
                case PLUS: c.drawLine(12, 5, 12, 19, p); c.drawLine(5, 12, 19, 12, p); break;
                case MINUS: c.drawLine(5, 12, 19, 12, p); break;
                case CHECK: q.moveTo(5, 12.5f); q.lineTo(10, 17.5f); q.lineTo(19, 7); c.drawPath(q, p); break;
                case RESET: RectF r = new RectF(5, 5, 19, 19); c.drawArc(r, -60, 300, false, p); q.moveTo(19.5f, 3.5f); q.lineTo(18.6f, 8.2f); q.lineTo(14, 7.2f); c.drawPath(q, p); break;
                case UP: q.moveTo(6, 15); q.lineTo(12, 9); q.lineTo(18, 15); c.drawPath(q, p); break;
                case DOWN: q.moveTo(6, 9); q.lineTo(12, 15); q.lineTo(18, 9); c.drawPath(q, p); break;
                case PREV: p.setStyle(Paint.Style.FILL); q.moveTo(19, 5); q.lineTo(19, 19); q.lineTo(9, 12); q.close(); c.drawPath(q, p); c.drawRect(5, 5, 8, 19, p); break;
                case NEXT: p.setStyle(Paint.Style.FILL); q.moveTo(5, 5); q.lineTo(5, 19); q.lineTo(15, 12); q.close(); c.drawPath(q, p); c.drawRect(16, 5, 19, 19, p); break;
                case PLAY: p.setStyle(Paint.Style.FILL); q.moveTo(7, 4.5f); q.lineTo(7, 19.5f); q.lineTo(19.5f, 12); q.close(); c.drawPath(q, p); break;
                case PAUSE: p.setStyle(Paint.Style.FILL); c.drawRoundRect(6, 5, 10, 19, 1, 1, p); c.drawRoundRect(14, 5, 18, 19, 1, 1, p); break;
                default: break;
            }
            c.restore();
        }
    }
}
