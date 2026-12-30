package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.CenterHistory;
import com.strickland.jeepdash.core.CenterLogs;
import com.strickland.jeepdash.core.CenterRec;
import com.strickland.jeepdash.core.CenterRows;
import com.strickland.jeepdash.core.CenterSystem;
import com.strickland.jeepdash.core.CenterTabs;
import com.strickland.jeepdash.core.DebugBundle;
import com.strickland.jeepdash.core.DiagLog;
import com.strickland.jeepdash.core.GovPressure;
import com.strickland.jeepdash.core.JeepDriveReport;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.LogNames;
import com.strickland.jeepdash.core.PowerRun;
import com.strickland.jeepdash.core.BrakeTest;
import com.strickland.jeepdash.core.Specs;
import com.strickland.jeepdash.core.TrailLog;
import com.strickland.jeepdash.core.Vehicle;

import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Jeep Center: the master screen for everything that is not a dash gauge (mockups approved by the owner). Tabs along the top:
 * Live data (every real value, grouped, with Raw / Freeze / MARK / REC all values), System, Codes, Reports, Tests and tools, Logs,
 * Maintenance and Manual. The Cayenne and the Silverado get Live data, System, Codes and Logs with their own values. Black, monospace,
 * no frills. The screen starts below the status bar (window insets are applied as padding). Values are read only while it is on screen:
 * it tells the link service which ids it needs on resume (PollRunner schedules the reads) and puts a minimal list back when it is left.
 * Every action is written to the app diagnostics log (tag CENTER).
 */
public class JeepCenterActivity extends Activity implements ServiceConnection {

    @Override
    public void onBackPressed() { HomeNav.back(this, false); }
    private static final int BG = Color.BLACK, PANEL = Color.rgb(16, 16, 16), EDGE = Color.rgb(40, 40, 40), TEXT = Color.rgb(235, 235, 235),
            DIM = Color.rgb(130, 135, 140), RAW = Color.rgb(70, 140, 90), HEAD = Color.rgb(110, 150, 200), GOOD = Color.rgb(60, 220, 120),
            AMBER = Color.rgb(250, 190, 40), RED = Color.rgb(200, 30, 30), BTN = Color.rgb(28, 28, 28), TAB_ON = Color.rgb(50, 50, 50);
    private static final long TICK_MS = 300;

    private final Handler main = new Handler(Looper.getMainLooper());
    private LinkService service;
    private boolean bound, leavingForChild;
    private float dp;

    private final Vehicle vehicle = Catalog.vehicle();
    private final List<CenterTabs.Tab> tabs = CenterTabs.forVehicle(vehicle);
    private final List<CenterRows.Group> groups = vehicle == Vehicle.JEEP ? CenterRows.jeep() : CenterRows.generic(Catalog.all());
    private CenterTabs.Tab tab = CenterTabs.Tab.LIVE;

    private LinearLayout tabBar, body, actions;
    private TextView liveChip, rawBtn, freezeBtn, recBtn;
    private ScrollView scroll;

    private boolean raw, frozen, extraMarkPending;
    private final CenterHistory history = new CenterHistory();
    private final List<RowView> rowViews = new ArrayList<>();
    private TextView systemText;
    private LinearLayout systemHolder, logsHolder;
    private List<CenterLogs.Entry> logEntries = new ArrayList<>();

    // REC all values
    private CenterRec rec;
    private Writer recOut;
    private String recName, pendingMark;
    private long recLastMs;
    private int recSinceFlush;

    private static final class RowView {
        final CenterRows.Row row;
        final TextView value, unit, rawText, flag;
        RowView(CenterRows.Row r, TextView value, TextView unit, TextView rawText, TextView flag) {
            row = r; this.value = value; this.unit = unit; this.rawText = rawText; this.flag = flag;
        }
    }

    // ---------------- life ----------------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (CenterTabs.Tab.MAP.name().equals(getIntent().getStringExtra(HomeNav.EXTRA_TAB))) {      // the Map has its own screen now: old links land there
            startActivity(new Intent(this, MapActivity.class).putExtra(HomeNav.FROM_HOME, getIntent().getBooleanExtra(HomeNav.FROM_HOME, false)));
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        dp = getResources().getDisplayMetrics().density;
        setContentView(build());
        CenterTabs.Tab first = CenterTabs.Tab.LIVE;
        String want = getIntent().getStringExtra(HomeNav.EXTRA_TAB);        // Home's Codes, Lab and Logs tiles open their own tab
        if (want != null) {
            for (CenterTabs.Tab t : tabs) if (t.name().equals(want)) first = t;
        }
        select(first);
        Diag.info("CENTER", vehicle.logTag() + " Center opened");
    }

    @Override
    protected void onStart() {
        super.onStart();
        leavingForChild = false;
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        main.post(this::tick);
    }

    @Override
    protected void onStop() {
        main.removeCallbacksAndMessages(null);
        stopRec();
        if (service != null && !leavingForChild) service.setActiveParams(new LinkedHashSet<>(Arrays.asList("rpm", "batt_v", "coolant")));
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
        pushReads();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    /** The ids this screen needs read, only while the Live data tab is showing (and the rest of the time just a few). */
    private void pushReads() {
        if (service == null) return;
        if (tab == CenterTabs.Tab.LIVE) service.setActiveParams(CenterRows.readIds(groups));
        else service.setActiveParams(new LinkedHashSet<>(Arrays.asList("rpm", "batt_v", "coolant", "speed", com.strickland.jeepdash.core.Catalog.SOCKET_V)));
    }

    // ---------------- frame ----------------

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int l, t, r, bt;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                l = i.left; t = i.top; r = i.right; bt = i.bottom;
            } else {
                l = ins.getSystemWindowInsetLeft(); t = ins.getSystemWindowInsetTop();
                r = ins.getSystemWindowInsetRight(); bt = ins.getSystemWindowInsetBottom();
            }
            v.setPadding(l + px(12), t + px(4), r + px(12), bt);          // the screen starts below the status bar
            return ins;
        });

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, px(4), 0, px(4));
        TextView back = button("Back", false);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView title = mono(vehicle.logTag() + " Center", 18, TEXT, true);
        title.setPadding(px(12), 0, px(12), 0);
        top.addView(title);
        liveChip = chip("LIVE");
        top.addView(liveChip);
        View sp = new View(this);
        top.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        rawBtn = button("Raw", false);
        rawBtn.setOnClickListener(v -> { raw = !raw; styleToggle(rawBtn, raw); applyRaw(); });
        freezeBtn = button("Freeze", false);
        freezeBtn.setOnClickListener(v -> { frozen = !frozen; styleToggle(freezeBtn, frozen); Diag.info("CENTER", "freeze " + frozen); });
        TextView mark = button("MARK", false);
        mark.setOnClickListener(v -> mark());
        recBtn = button("● REC all values", false);
        recBtn.setBackgroundColor(RED);
        recBtn.setOnClickListener(v -> { if (rec == null) startRec(); else stopRec(); });
        for (View a : new View[]{rawBtn, freezeBtn, mark, recBtn}) actions.addView(a, gapped());
        top.addView(actions);
        root.addView(top);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(tabBar);
        root.addView(hs);
        for (CenterTabs.Tab t : tabs) {
            TextView tv = button(t.title, false);
            tv.setTag(t);
            tv.setOnClickListener(v -> select(t));
            tabBar.addView(tv, gapped());
        }
        View line = new View(this);
        line.setBackgroundColor(EDGE);
        root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(8), 0, px(8));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private void select(CenterTabs.Tab t) {
        tab = t;
        Diag.info("CENTER", "tab " + t.title);
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            View c = tabBar.getChildAt(i);
            c.setBackgroundColor(c.getTag() == t ? TAB_ON : BTN);
        }
        actions.setVisibility(t == CenterTabs.Tab.LIVE ? View.VISIBLE : View.GONE);
        body.removeAllViews();
        rowViews.clear();
        systemText = null;
        systemHolder = null;
        logsHolder = null;
        try {
            buildTab(t);
        } catch (RuntimeException e) {                       // a broken tab must never close Jeep Center
            Diag.error("CENTER", "tab " + t.title + " failed: " + e);
            android.util.Log.e("JeepCenter", "tab " + t.title + " failed", e);
            if (t != CenterTabs.Tab.LIVE) {
                Toast.makeText(this, t.title + " hit an error and was closed. It's in the crash log.", Toast.LENGTH_LONG).show();
                select(CenterTabs.Tab.LIVE);
                return;
            }
        }
        pushReads();
        scroll.scrollTo(0, 0);
    }

    private void buildTab(CenterTabs.Tab t) {
        switch (t) {
            case LIVE: buildLive(); break;
            case SYSTEM: systemHolder = new LinearLayout(this); systemHolder.setOrientation(LinearLayout.VERTICAL); body.addView(systemHolder); refreshSystem(); break;
            case CODES: buildCodes(); break;
            case REPORTS: buildReports(); break;
            case TESTS: buildTests(); break;
            case LOGS: buildLogs(); break;
            case MAINTENANCE: openMaintenance(0); break;
            case MANUAL: openMaintenance(3); break;
            default: break;
        }
    }

    private void openMaintenance(int tabIndex) {
        body.addView(note("Opens the " + (tabIndex == 3 ? "Manual" : "Maintenance") + " screen (its own screen, owned by Maintenance)."));
        TextView open = button("Open " + (tabIndex == 3 ? "Manual" : "Maintenance"), true);
        open.setOnClickListener(v -> child(new Intent(this, MaintenanceActivity.class).putExtra("tab", tabIndex)));
        body.addView(open, gapped());
        child(new Intent(this, MaintenanceActivity.class).putExtra("tab", tabIndex));
    }

    private void child(Intent i) {
        leavingForChild = true;
        Diag.info("CENTER", "opening " + i.getComponent().getShortClassName());
        startActivity(i);
    }

    // ---------------- live data tab ----------------

    private void buildLive() {
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout[] c = new LinearLayout[3];
        int[] used = new int[3];
        for (int i = 0; i < 3; i++) {
            c[i] = new LinearLayout(this);
            c[i].setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = i < 2 ? px(8) : 0;
            cols.addView(c[i], lp);
        }
        for (CenterRows.Group g : groups) {
            int at = 0;
            for (int i = 1; i < 3; i++) if (used[i] < used[at]) at = i;
            used[at] += g.rows.size() + 2;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundColor(PANEL);
            card.addView(mono(g.title, 12, HEAD, true), pad(px(8), px(8), px(8), px(4)));
            for (CenterRows.Row r : g.rows) card.addView(rowView(r));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(8);
            c[at].addView(card, lp);
        }
        body.addView(cols);
        body.addView(note("One home for everything that is not a dash gauge. Raw shows the computer's id and answer bytes. "
                + "✓ in spec, ! out of spec or worth a look. REC all values logs every value here to \"" + LogNames.named(vehicle, "diag-date.csv")
                + "\" (auto-shared). MARK keeps 30 s either side. Tap a row for a 60 s graph, its spec and where it comes from."));
        applyRaw();
    }

    private View rowView(CenterRows.Row r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(8), px(4), px(8), px(4));
        TextView label = mono(r.label, 14, TEXT, false);
        label.setSingleLine(true);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = mono("--", 15, DIM, true);
        value.setGravity(Gravity.END);
        row.addView(value, new LinearLayout.LayoutParams(px(84), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView unit = mono(r.unit, 11, DIM, false);
        unit.setPadding(px(4), 0, 0, 0);
        row.addView(unit, new LinearLayout.LayoutParams(px(46), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView rawText = mono("", 10, RAW, false);
        rawText.setSingleLine(true);
        row.addView(rawText, new LinearLayout.LayoutParams(px(110), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView flag = mono("", 15, GOOD, true);
        flag.setGravity(Gravity.CENTER);
        row.addView(flag, new LinearLayout.LayoutParams(px(18), ViewGroup.LayoutParams.WRAP_CONTENT));
        rowViews.add(new RowView(r, value, unit, rawText, flag));
        row.setOnClickListener(v -> detail(r));
        View sep = new View(this);
        sep.setBackgroundColor(EDGE);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(row);
        wrap.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return wrap;
    }

    private void applyRaw() {
        for (RowView rv : rowViews) rv.rawText.setVisibility(raw ? View.VISIBLE : View.GONE);
    }

    private void refreshLive(LiveValues v, long now) {
        for (RowView rv : rowViews) {
            CenterRows.Cell c = CenterRows.cell(rv.row, v, now);
            rv.value.setText(c.text);
            rv.value.setTextColor(!c.live ? DIM : Specs.CHECK.equals(c.flag) ? AMBER : Specs.OK.equals(c.flag) ? GOOD : TEXT);
            rv.unit.setText(c.unit);
            rv.rawText.setText(c.source);
            rv.flag.setText(c.flag == null ? "" : c.flag);
            rv.flag.setTextColor(Specs.CHECK.equals(c.flag) ? AMBER : GOOD);
        }
    }

    private void recordHistory(LiveValues v, long now) {
        for (CenterRows.Row r : CenterRows.flat(groups)) {
            Double x = r.kind == CenterRows.Kind.MISFIRES ? v.get(com.strickland.jeepdash.core.Misfire.CYLS, now) : v.get(r.id, now);
            if (x != null) history.add(r.id, now, x);
        }
    }

    // row detail: 60 s graph, spec, where it comes from

    private void detail(CenterRows.Row r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(16), px(8), px(16), px(8));
        final TextView now = mono("", 22, TEXT, true);
        box.addView(now);
        final Graph graph = new Graph(this, r.id);
        box.addView(graph, new LinearLayout.LayoutParams(px(520), px(180)));
        String spec = Specs.describe(r.id);
        box.addView(mono("Spec: " + (spec == null ? "none on record for this value" : spec), 13, TEXT, false));
        box.addView(mono("From: " + CenterRows.source(r.id), 13, TEXT, false));
        if (r.id.equals(GovPressure.ACTUAL) || r.id.equals(GovPressure.TARGET))
            box.addView(mono("Raw counts until the psi calibration is set; the governor sender reads about 0.66 V at 0 mph to 2.95 V at 60 mph.", 12, DIM, false));
        AlertDialog d = new AlertDialog.Builder(this).setTitle(r.label).setView(box).setPositiveButton("Close", null).create();
        final Runnable[] loop = new Runnable[1];
        loop[0] = () -> {
            if (!d.isShowing()) return;
            if (service != null) {
                CenterRows.Cell c = CenterRows.cell(r, service.values(), LinkService.now());
                now.setText(c.text + " " + c.unit + (c.flag == null ? "" : "  " + c.flag));
            }
            graph.invalidate();
            main.postDelayed(loop[0], 500);
        };
        d.show();
        loop[0].run();
        Diag.info("CENTER", "detail " + r.id);
    }

    private final class Graph extends View {
        private final String id;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Graph(Context c, String id) { super(c); this.id = id; }

        @Override protected void onDraw(Canvas cv) {
            cv.drawColor(PANEL);
            List<double[]> pts = history.points(id);
            p.setTextSize(11 * dp);
            if (pts.size() < 2) {
                p.setColor(DIM);
                cv.drawText("collecting (60 s window)", 8 * dp, getHeight() / 2f, p);
                return;
            }
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (double[] q : pts) { lo = Math.min(lo, q[1]); hi = Math.max(hi, q[1]); }
            if (hi - lo < 1e-9) { hi += 1; lo -= 1; }
            long t1 = (long) pts.get(pts.size() - 1)[0], t0 = t1 - CenterHistory.WINDOW_MS;
            float w = getWidth(), h = getHeight(), pad = 6 * dp;
            p.setColor(GOOD);
            p.setStrokeWidth(2 * dp);
            for (int i = 1; i < pts.size(); i++) {
                float x0 = (float) ((pts.get(i - 1)[0] - t0) / CenterHistory.WINDOW_MS * w), x1 = (float) ((pts.get(i)[0] - t0) / CenterHistory.WINDOW_MS * w);
                float y0 = (float) (h - pad - (pts.get(i - 1)[1] - lo) / (hi - lo) * (h - 2 * pad)), y1 = (float) (h - pad - (pts.get(i)[1] - lo) / (hi - lo) * (h - 2 * pad));
                cv.drawLine(x0, y0, x1, y1, p);
            }
            p.setColor(DIM);
            cv.drawText(String.format(Locale.US, "%.2f", hi), 4 * dp, 14 * dp, p);
            cv.drawText(String.format(Locale.US, "%.2f", lo), 4 * dp, h - 4 * dp, p);
            cv.drawText("-60 s", w - 44 * dp, h - 4 * dp, p);
        }
    }

    // MARK and REC

    private void mark() {
        if (service == null) return;
        boolean started = service.mark();
        pendingMark = "MARK";
        service.logCenter("MARK pressed" + (started ? "" : " (a capture is already running)"));
        toast(started ? "MARK saved: 30 s either side" : "A capture is already running");
    }

    private void startRec() {
        if (service == null) { toast("Not linked yet"); return; }
        try {
            long wall = System.currentTimeMillis();
            recName = CenterRec.fileName(vehicle, wall, TimeZone.getDefault());
            Uri u = DriveLogStore.createCsv(this, recName);
            if (u == null) { toast("Could not create the file (needs Android 10 or newer)"); return; }
            recOut = DriveLogStore.writer(this, u);
            rec = new CenterRec(vehicle, CenterRows.flat(groups), TimeZone.getDefault());
            recOut.write(rec.header());
            recLastMs = 0;
            recSinceFlush = 0;
            recBtn.setText("■ STOP REC");
            service.logCenter("REC all values started: " + recName);
            toast("Recording every value to " + recName);
        } catch (IOException | RuntimeException e) {
            rec = null;
            recOut = null;
            Diag.error("CENTER", "REC could not start: " + e);
            toast("Could not start REC: " + e.getMessage());
        }
    }

    private void stopRec() {
        if (rec == null) return;
        int n = rec.rowsWritten();
        try { recOut.close(); } catch (IOException | RuntimeException ignored) { }
        Diag.info("CENTER", "REC stopped: " + recName + ", " + n + " rows");
        rec = null;
        recOut = null;
        if (recBtn != null) recBtn.setText("● REC all values");
        DriveShare.kick(this);
        toast("Saved " + recName + " (" + n + " rows)");
    }

    private void writeRec(LiveValues v, long now) {
        if (rec == null || now - recLastMs < 1000) return;
        recLastMs = now;
        try {
            recOut.write(rec.row(System.currentTimeMillis(), v, now, pendingMark));
            pendingMark = null;
            if (++recSinceFlush >= 5) { recOut.flush(); recSinceFlush = 0; }
        } catch (IOException | RuntimeException e) {
            Diag.error("CENTER", "REC write failed: " + e);
            stopRec();
        }
    }

    // ---------------- the refresh loop ----------------

    private void tick() {
        if (isFinishing()) return;
        long now = LinkService.now();
        if (service != null) {
            LiveValues v = service.values();
            int rps = service.readsPerSecond();
            liveChip.setText(service.status() == LinkService.Status.LIVE ? "LIVE " + rps + " reads/s" : service.status().name());
            liveChip.setTextColor(service.status() == LinkService.Status.LIVE ? GOOD : AMBER);
            if (tab == CenterTabs.Tab.LIVE) {
                if (!frozen) { recordHistory(v, now); refreshLive(v, now); }
                writeRec(v, now);
            }
        }
        if (tab == CenterTabs.Tab.SYSTEM && systemHolder != null && (now / TICK_MS) % 3 == 0) refreshSystem();
        main.postDelayed(this::tick, TICK_MS);
    }

    // ---------------- system tab ----------------

    private void refreshSystem() {
        if (systemHolder == null) return;
        CenterSystem.Info i = info();
        List<CenterSystem.Group> gs = CenterSystem.groups(i, TimeZone.getDefault(), vehicle);
        systemHolder.removeAllViews();
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout[] c = new LinearLayout[3];
        for (int k = 0; k < 3; k++) {
            c[k] = new LinearLayout(this);
            c[k].setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = k < 2 ? px(8) : 0;
            cols.addView(c[k], lp);
        }
        int n = 0;
        for (CenterSystem.Group g : gs) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundColor(PANEL);
            card.addView(mono(g.title, 12, HEAD, true), pad(px(8), px(8), px(8), px(4)));
            for (CenterSystem.Line ln : g.lines) card.addView(sysLine(ln));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = px(8);
            c[n++ % 3].addView(card, lp);
        }
        systemHolder.addView(cols);
        systemHolder.addView(offlineCard());
        systemHolder.addView(note("System: the link, the computer, this trip, motion, history and the tablet. Figures the app does not have yet show --. "
                + "Motion and GPS fill in while the dash shows a gauge that uses them."));
    }

    private String offlineText = "";
    private long offlineAt;

    /** "Download everything for offline" with its progress and the "Offline ready" line (the same as Home's). */
    private View offlineCard() {
        long t = android.os.SystemClock.elapsedRealtime();
        if (!OfflineAll.running() && t - offlineAt > 20000) {
            offlineAt = t;
            final android.content.Context app = getApplicationContext();
            new Thread(() -> { String x = OfflineAll.statusLine(app); main.post(() -> offlineText = x); }, "center-offline-status").start();
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(PANEL);
        card.addView(mono("Offline", 12, HEAD, true), pad(px(8), px(8), px(8), px(4)));
        card.addView(mono(OfflineAll.running() ? OfflineAll.progress() : offlineText, 14, TEXT, false), pad(px(8), px(2), px(8), px(4)));
        TextView b = button(OfflineAll.running() ? "Stop the download" : "Download everything for offline", false);
        b.setOnClickListener(v -> {
            if (OfflineAll.running()) OfflineAll.cancel();
            else OfflineAll.start(getApplicationContext(), () -> main.post(this::refreshSystem));
            refreshSystem();
        });
        card.addView(b, gapped());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(8);
        card.setLayoutParams(lp);
        return card;
    }

    private View sysLine(CenterSystem.Line ln) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(px(8), px(4), px(8), px(4));
        row.addView(mono(ln.label, 14, TEXT, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = mono(ln.value, 14, Specs.CHECK.equals(ln.flag) ? AMBER : Specs.OK.equals(ln.flag) ? GOOD : TEXT, true);
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView f = mono(ln.flag == null ? "" : ln.flag, 14, Specs.CHECK.equals(ln.flag) ? AMBER : GOOD, true);
        f.setGravity(Gravity.CENTER);
        row.addView(f, new LinearLayout.LayoutParams(px(20), ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private CenterSystem.Info info() {
        CenterSystem.Info i = new CenterSystem.Info();
        long now = LinkService.now();
        i.build = "dash-" + buildNumber();
        TimeZone.getDefault();
        i.freeGb = freeGb();
        Integer unsent = unsentCount();
        i.unsentLogs = unsent;
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            i.charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
        }
        if (vehicle == Vehicle.JEEP) {
            Double oil = MaintStore.get(this).oilLeft();
            i.oilDueMi = oil;
        }
        if (service == null) { i.link = "not bound"; return i; }
        LiveValues v = service.values();
        i.link = service.status() == LinkService.Status.LIVE ? "LIVE" : service.status().name() + (service.statusDetail() == null || service.statusDetail().isEmpty() ? "" : " (" + service.statusDetail() + ")");
        i.readsPerSec = service.readsPerSecond();
        i.missed5min = service.missedSince(5 * 60_000L);
        i.line = service.lineText();
        i.dongle = service.dongleName();
        i.socketVolts = v.get(Catalog.SOCKET_V, now);
        i.engineRpm = v.get("rpm", now);
        if (vehicle == Vehicle.JEEP) {
            CenterSystem.applyBackup(i, service.flashCheckResult(), service.flashCheckAtMs());
            i.toolsLock = service.toolsUnlocked() ? "unlocked this key cycle" : "locked (run Check computer matches backup)";
        }
        i.fuelGal = v.get("fuel_used", now);
        i.mpg = v.get("mpg_avg", now);
        if (i.fuelGal != null && i.mpg != null) i.distanceMi = i.fuelGal * i.mpg;
        long started = LinkService.driveStartedMs();
        if (started > 0) i.driveMin = Math.max(0, (now - started) / 60000.0);
        double mx = service.tripMaxCoolantF();
        i.maxCoolantF = Double.isNaN(mx) ? null : mx;
        i.stalls = service.stallsCaught();
        i.glitches = service.glitches();
        i.gpsMph = v.get("gps_mph", now);
        i.speedoErrPct = v.get("speedo_err", now);
        i.altitudeFt = v.get(TrailLog.ALTITUDE, now);
        i.gradePct = v.get(TrailLog.GRADE, now);
        i.rollDeg = v.get("roll", now);
        i.pitchDeg = v.get("pitch", now);
        i.gNow = v.get("g_force", now);
        i.tabletTempF = v.get("tablet_temp", now);
        i.tabletBatteryPct = v.get("tablet_batt", now);
        if (vehicle == Vehicle.JEEP) {
            String h = CodeHistoryStore.text(this);
            if (h != null) {
                String[] lines = h.split("\n");
                i.codesSeen = lines[0] + (lines.length > 1 ? "  (+" + (lines.length - 1) + " more)" : "");
            }
            List<JeepDriveReport> ds = JeepDriveReport.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.JEEP_DRIVE_REPORTS_PREF, ""));
            if (!ds.isEmpty()) {
                JeepDriveReport last = ds.get(0), first = ds.get(ds.size() - 1);
                if (!Double.isNaN(last.crankVolts) && last.crankVolts > 0) { i.lastStartVolts = last.crankVolts; i.lastStartSecs = Double.isNaN(last.crankSecs) ? null : last.crankSecs; }
                if (!Double.isNaN(first.idleLtft) && !Double.isNaN(last.idleLtft)) { i.idleTrimFrom = first.idleLtft; i.idleTrimTo = last.idleLtft; i.idleTrimDrives = ds.size(); }
            }
            Double pw = v.get(PowerRun.LAST, now), bk = v.get(BrakeTest.LAST, now);
            i.lastPower = pw == null ? null : String.format(Locale.US, "%.0f whp", pw);
            i.lastBrake = bk == null ? null : String.format(Locale.US, "%.2f g", bk);
        }
        return i;
    }

    private double freeGb() {
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            return fs.getAvailableBytes() / 1073741824.0;
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    private volatile Integer unsentKnown;
    private long unsentAt;

    /** How many logs wait to be sent, as counted in the last 20 seconds; the count itself reads the folder on its own thread. */
    private Integer unsentCount() {
        long t = android.os.SystemClock.elapsedRealtime();
        if (unsentAt == 0 || t - unsentAt > 20_000) {
            unsentAt = t;
            new Thread(() -> {
                try {
                    unsentKnown = CenterLogs.unsent(allLogs(), DriveShare.sentNames(this), DriveLogStore.openName()).size();
                } catch (RuntimeException e) {
                    unsentKnown = null;
                }
            }, "center-unsent").start();
        }
        return unsentKnown;
    }

    // ---------------- codes, reports, tests ----------------

    private void buildCodes() {
        body.addView(note("The engine computer's stored trouble codes, and every code ever seen (clearing does not erase the history)."));
        TextView read = button("Read / clear codes", true);
        read.setOnClickListener(v -> {
            if (service == null) { toast("Not linked yet"); return; }
            Diag.info("CENTER", "codes dialog");
            CodesDialog.show(this, service);
        });
        body.addView(read, gapped());
        String h = vehicle == Vehicle.JEEP ? CodeHistoryStore.text(this) : null;
        body.addView(mono(vehicle == Vehicle.JEEP ? "History" : "", 12, HEAD, true), pad(px(8), px(12), px(8), px(4)));
        body.addView(mono(vehicle != Vehicle.JEEP ? "Read the codes with the button; the dash keeps code history for the Jeep only."
                : h == null ? "No code has been seen on record." : h, 14, h == null ? DIM : AMBER, false), pad(px(8), 0, px(8), 0));
    }

    private void buildReports() {
        body.addView(button("Drive report (warm-up, idle MAP and trim, volts, trends)", true), gapped());
        body.getChildAt(0).setOnClickListener(v -> child(new Intent(this, DriveReportFullActivity.class)));
        final LinearLayout lists = new LinearLayout(this);
        lists.setOrientation(LinearLayout.VERTICAL);
        body.addView(lists);
        new Thread(() -> {
            final List<CenterLogs.Entry> all = allLogs();
            runOnUiThread(() -> {
                if (isDestroyed() || lists.getParent() == null) return;      // another tab by now
                reportList(lists, "Power runs", CenterLogs.only(all, CenterLogs.Kind.POWER));
                reportList(lists, "Brake tests", CenterLogs.only(all, CenterLogs.Kind.BRAKE));
                reportList(lists, "Trail logs", CenterLogs.only(all, CenterLogs.Kind.TRAIL));
            });
        }, "center-reports").start();
        body.addView(note("Tap a file to open it (or share it when no app opens it). Power runs, brake tests and trail logs are armed from the dash menu."));
    }

    private void reportList(LinearLayout into, String title, List<CenterLogs.Entry> es) {
        into.addView(mono(title + "  (" + es.size() + ")", 12, HEAD, true), pad(px(8), px(12), px(8), px(4)));
        if (es.isEmpty()) into.addView(mono("none yet", 13, DIM, false), pad(px(8), 0, px(8), 0));
        for (CenterLogs.Entry e : es) into.addView(logRow(e, true));
    }

    private void buildTests() {
        body.addView(note("Everything that talks to the engine computer beyond live data. Tests only read and run; tools change settings for a while, behind the backup check."));
        TextView t1 = button("Engine tests and tools", true);
        t1.setOnClickListener(v -> child(new Intent(this, EngineTestsActivity.class)));
        body.addView(t1, gapped());
        TextView t2 = button("Check computer matches backup (engine off, reads only)", true);
        t2.setOnClickListener(v -> {
            if (service == null) { toast("Not linked yet"); return; }
            Diag.info("CENTER", "backup check dialog");
            FlashCheckDialog.show(this, service);
        });
        body.addView(t2, gapped());
        TextView t3 = button("Scan all values (engine idling warm, in Park)", true);
        t3.setOnClickListener(v -> { if (service != null) ScanDialog.show(this, service); });
        body.addView(t3, gapped());
    }

    // ---------------- logs tab ----------------

    private List<CenterLogs.Entry> allLogs() {
        List<CenterLogs.Entry> out = new ArrayList<>(DriveLogStore.listAll(this));
        File[] priv = getFilesDir().listFiles((d, n) -> n.startsWith("exit-") || n.equals(DashApp.CRASH_FILE));
        if (priv != null) for (File f : priv) out.add(new CenterLogs.Entry(f.getName(), "file:" + f.getAbsolutePath(), f.length(), f.lastModified()));
        File mis = getExternalFilesDir("misfire");
        File[] ms = mis == null ? null : mis.listFiles((d, n) -> n.endsWith(".csv"));
        if (ms != null) for (File f : ms) out.add(new CenterLogs.Entry(f.getName(), "file:" + f.getAbsolutePath(), f.length(), f.lastModified()));
        return CenterLogs.sorted(out);
    }

    private void buildLogs() {
        logsHolder = new LinearLayout(this);
        logsHolder.setOrientation(LinearLayout.VERTICAL);
        body.addView(logsHolder);
        refreshLogs();
    }

    /** How many logs are listed, newest first; the button under them adds more. */
    private static final int MORE_LOGS = 80;
    private int logLimit = MORE_LOGS;

    private void refreshLogs() {
        final LinearLayout holder = logsHolder;
        if (holder == null) return;
        if (holder.getChildCount() == 0) holder.addView(note("Reading the files…"));
        new Thread(() -> {                     // the whole folder: not on the screen's thread
            final List<CenterLogs.Entry> all = allLogs();
            runOnUiThread(() -> { if (logsHolder == holder && !isDestroyed()) showLogs(all); });
        }, "center-logs").start();
    }

    private void showLogs(List<CenterLogs.Entry> found) {
        logsHolder.removeAllViews();
        logEntries = found;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        TextView all = button("Share all unsent", true);
        all.setOnClickListener(v -> shareUnsent());
        TextView bundle = button("Debug bundle", true);
        bundle.setOnClickListener(v -> debugBundle());
        TextView save = button("Save diagnostics log now", false);
        save.setOnClickListener(v -> saveDiag());
        TextView refresh = button("Refresh", false);
        refresh.setOnClickListener(v -> refreshLogs());
        TextView downloads = button("Downloads", true);
        downloads.setOnClickListener(v -> child(new Intent(this, DownloadsActivity.class)));
        for (View b : new View[]{all, bundle, save, refresh, downloads}) bar.addView(b, gapped());
        logsHolder.addView(bar);
        logsHolder.addView(mono(CenterLogs.summary(logEntries) + "  ·  auto-share: " + DriveShare.status(this), 12, DIM, false), pad(px(8), px(8), px(8), px(4)));
        int n = Math.min(logLimit, logEntries.size());
        for (CenterLogs.Entry e : logEntries.subList(0, n)) logsHolder.addView(logRow(e, false));
        if (n < logEntries.size()) {
            TextView more = button("Show older logs (" + (logEntries.size() - n) + ")", false);
            more.setOnClickListener(v -> { logLimit += MORE_LOGS; showLogs(logEntries); });
            logsHolder.addView(more, gapped());
        }
        logsHolder.addView(note("Every log the app writes: drive logs, captures (mark, engine stopped, stall watch, misfire), engine tests and tools, backup checks, "
                + "Diag REC, link log, crash reports, performance, benchmark and graphics logs, probes, scans, value scans, power runs, brake tests, trail logs. "
                + "Files live in Downloads/JeepDash; crash reports and misfire captures are also kept in the app's own folder. The debug bundle is one zip for a bug report."));
    }

    private View logRow(CenterLogs.Entry e, boolean open) {
        TextView t = mono(CenterLogs.line(e, TimeZone.getDefault()), 12, TEXT, false);
        t.setSingleLine(true);
        t.setPadding(px(8), px(8), px(8), px(8));
        t.setOnClickListener(v -> { if (open) openFile(e); else shareEntry(e); });
        t.setOnLongClickListener(v -> { shareEntry(e); return true; });
        return t;
    }

    private void openFile(CenterLogs.Entry e) {
        try {
            if (e.where.startsWith("file:")) { shareEntry(e); return; }
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.where), mime(e.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            leavingForChild = true;
            startActivity(i);
        } catch (RuntimeException ex) {
            shareEntry(e);
        }
    }

    private static String mime(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.endsWith(".csv") ? "text/csv" : n.endsWith(".json") ? "application/json" : n.endsWith(".gpx") ? "application/gpx+xml" : n.endsWith(".zip") ? "application/zip" : "text/plain";
    }

    private void shareEntry(CenterLogs.Entry e) {
        Diag.info("CENTER", "share " + e.name);
        try {
            Intent i = new Intent(Intent.ACTION_SEND).setType(mime(e.name)).putExtra(Intent.EXTRA_SUBJECT, e.name);
            if (e.where.startsWith("file:")) {
                byte[] data = java.nio.file.Files.readAllBytes(new File(e.where.substring(5)).toPath());
                String text = new String(data, StandardCharsets.UTF_8);
                i.setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.length() > 100000 ? text.substring(0, 100000) : text);
            } else {
                i.putExtra(Intent.EXTRA_STREAM, Uri.parse(e.where)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            leavingForChild = true;
            startActivity(Intent.createChooser(i, "Share " + e.name));
        } catch (IOException | RuntimeException ex) {
            toast("Could not share: " + ex.getMessage());
        }
    }

    private void shareUnsent() {
        Intent all = DriveShare.unsentIntent(this);
        Diag.info("CENTER", "share all unsent: " + (all == null ? "nothing waiting" : "sheet opened"));
        if (all == null) { toast("Nothing waiting: every log has been sent"); return; }
        leavingForChild = true;
        startActivity(all);
    }

    private void saveDiag() {
        String name = "jeepdash-perf-" + stamp() + ".txt";
        Uri u = DriveLogStore.saveText(this, name, deviceInfo() + Diag.LOG.export((int) buildNumber(), null, DiagLog.INFO, null, 400000));
        if (u != null) DriveShare.kick(this);
        toast(u == null ? "Could not save the file" : "Saved " + name);
        refreshLogs();
    }

    /** One zip with the link log, trace, last crash, performance log and device info; saved next to the other logs and shared. */
    private void debugBundle() {
        try {
            String perf = Diag.LOG.export((int) buildNumber(), null, DiagLog.INFO, DiagLog.GFX, 400000);
            DebugBundle b = new DebugBundle()
                    .add("device.txt", deviceInfo())
                    .add("link-log.txt", service == null ? null : "Build " + buildNumber() + "\n" + service.linkLog())
                    .add("diagnostics.txt", Diag.LOG.export((int) buildNumber(), null, DiagLog.INFO, null, 400000))
                    .add("performance.txt", perf)
                    .add("last-crash.txt", DashApp.latestCrash(this) != null ? DashApp.latestCrash(this) : DashApp.lastCrash(this))
                    .add("logs-list.txt", listing())
                    .add("system.txt", CenterSystem.text(CenterSystem.groups(info(), TimeZone.getDefault(), vehicle)));
            String name = DebugBundle.fileName(vehicle, stamp());
            Uri u = DriveLogStore.saveBytes(this, name, b.zip(), "application/zip");
            Diag.info("CENTER", "debug bundle " + name + (u == null ? " NOT saved" : ""));
            if (u == null) { toast("Could not save the bundle"); return; }
            DriveShare.kick(this);
            Intent i = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u)
                    .putExtra(Intent.EXTRA_SUBJECT, "Jeep Dash debug bundle").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            leavingForChild = true;
            startActivity(Intent.createChooser(i, "Send the debug bundle"));
            refreshLogs();
        } catch (IOException | RuntimeException e) {
            toast("Debug bundle failed: " + e.getMessage());
        }
    }

    private String listing() {
        StringBuilder sb = new StringBuilder();
        for (CenterLogs.Entry e : allLogs()) sb.append(CenterLogs.line(e, TimeZone.getDefault())).append('\n');
        return sb.toString();
    }

    private String deviceInfo() {
        return "Jeep Dash dash-" + buildNumber() + " (" + vehicle.logTag() + ")\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android "
                + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\nFree storage: " + String.format(Locale.US, "%.1f GB", freeGb()) + "\n";
    }

    // ---------------- small helpers ----------------

    @SuppressWarnings("deprecation")
    private long buildNumber() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String stamp() { return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private int px(int v) { return Math.round(v * dp); }

    private TextView mono(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    private TextView note(String s) {
        TextView t = mono(s, 12, DIM, false);
        t.setPadding(px(8), px(12), px(8), px(12));
        return t;
    }

    private TextView chip(String s) {
        TextView t = mono(s, 13, GOOD, false);
        t.setPadding(px(12), px(8), px(12), px(8));
        t.setBackgroundColor(BTN);
        return t;
    }

    private TextView button(String s, boolean wide) {
        TextView t = mono(s, 14, TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(wide ? 18 : 12), px(8), px(wide ? 18 : 12), px(8));
        t.setBackgroundColor(BTN);
        t.setClickable(true);
        return t;
    }

    private void styleToggle(TextView t, boolean on) { t.setBackgroundColor(on ? Color.rgb(60, 90, 140) : BTN); }

    private LinearLayout.LayoutParams gapped() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(4), px(4), px(4), px(4));
        return lp;
    }

    private LinearLayout.LayoutParams pad(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }
}
