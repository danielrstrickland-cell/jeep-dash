package com.strickland.jeepdash;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.DriveReport;
import com.strickland.jeepdash.core.EngineStop;
import com.strickland.jeepdash.core.JeepDriveReport;
import com.strickland.jeepdash.core.TuneCompare;
import com.strickland.jeepdash.core.Vehicle;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The full drive report (opened from Reports and from the Jeep Center): the last drive's warm-up, boost and bank figures, and a trend over the
 * last ten drives. Reads the summaries the link service keeps; sends nothing to the car. Built for the head unit's
 * small screen: one scrolling column on a narrow display, three cards side by side only when there is room, large
 * touch targets, text that shortens rather than overlaps.
 */
public class DriveReportFullActivity extends Activity {

    @Override
    public void onBackPressed() { HomeNav.back(this, false); }
    private static final int BG = Color.rgb(14, 16, 20), CARD = Color.rgb(28, 32, 40), TEXT = Color.rgb(225, 228, 232),
            MUTED = Color.rgb(140, 148, 160), GOOD = Color.rgb(60, 200, 110), WARN = Color.rgb(240, 180, 40),
            TAB_ON = Color.rgb(50, 90, 160);

    private List<DriveReport> drives;
    private List<JeepDriveReport> jdrives;
    private boolean jeep;
    private LinearLayout body;
    private boolean trends;
    private TextView tabLast, tabTrends, tabTune;
    private boolean tuneTab;
    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dp = getResources().getDisplayMetrics().density;
        jeep = Catalog.vehicle() == Vehicle.JEEP;
        drives = DriveReport.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.DRIVE_REPORTS_PREF, ""));
        jdrives = JeepDriveReport.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.JEEP_DRIVE_REPORTS_PREF, ""));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(px(16), px(12), px(16), px(12));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = pill("Back", false);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = text(jeep ? "Jeep drive report" : "Cayenne drive report", 20, TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(px(16), 0, px(8), 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        tabLast = pill("Last drive", true);
        tabTrends = pill("Trends", false);
        tabLast.setOnClickListener(v -> show(false));
        tabTrends.setOnClickListener(v -> show(true));
        bar.addView(tabLast);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.leftMargin = px(8);
        bar.addView(tabTrends, gap);
        if (jeep) {
            tabTune = pill("Tune", false);
            tabTune.setOnClickListener(v -> showTune());
            LinearLayout.LayoutParams gap2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gap2.leftMargin = px(8);
            bar.addView(tabTune, gap2);
        }
        root.addView(bar);

        ScrollView scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        sp.topMargin = px(12);
        root.addView(scroll, sp);
        setContentView(root);
        show(false);
    }

    private int px(float v) { return Math.round(v * dp); }

    private boolean wide() { return getResources().getDisplayMetrics().widthPixels / dp >= 700; }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setFontFeatureSettings("tnum");
        return t;
    }

    private TextView pill(String s, boolean on) {
        TextView t = text(s, 16, TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(px(44));
        t.setMinWidth(px(88));
        t.setPadding(px(16), px(8), px(16), px(8));
        paint(t, on);
        return t;
    }

    private void paint(TextView t, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(px(10));
        g.setColor(on ? TAB_ON : CARD);
        t.setBackground(g);
    }

    private void show(boolean trendsTab) {
        trends = trendsTab;
        tuneTab = false;
        paint(tabLast, !trends);
        paint(tabTrends, trends);
        if (tabTune != null) paint(tabTune, false);
        body.removeAllViews();
        if (jeep) {
            if (jdrives.isEmpty()) {
                TextView t = text("No drives yet. A drive is saved when the key goes off after at least 3 minutes or a mile with the engine running.", 17, MUTED, false);
                t.setPadding(0, px(20), 0, 0);
                body.addView(t);
            } else if (trends) showJeepTrends(); else showJeepLast(jdrives.get(0));
            return;
        }
        if (drives.isEmpty()) {
            TextView t = text("No drives yet. A drive is saved when the key goes off after at least 3 minutes or a mile with the engine running.", 17, MUTED, false);
            t.setPadding(0, px(20), 0, 0);
            body.addView(t);
            return;
        }
        if (trends) showTrends(); else showLast(drives.get(0));
    }

    private static String when(long ms) { return new SimpleDateFormat("EEE MMM d, h:mm a", Locale.US).format(new Date(ms)); }

    private static String min(double m) {
        if (Double.isNaN(m)) return "not reached";
        int s = (int) Math.round(m * 60);
        return s >= 3600 ? (s / 3600) + " h " + (s % 3600) / 60 + " min" : (s / 60) + " min " + (s % 60) + " s";
    }

    private static String num(double v, String fmt, String unit) { return Double.isNaN(v) ? "no reading" : String.format(Locale.US, fmt, v) + unit; }

    private void showLast(DriveReport d) {
        TextView head = text(when(d.startMs) + ", " + min(d.minutes) + ", " + num(d.miles, "%.1f", " mi"), 15, MUTED, false);
        head.setPadding(0, 0, 0, px(8));
        body.addView(head);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(wide() ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card(row, d.coldStart() ? "Warm-up (cold start " + Math.round(d.startCoolantF) + " F)" : "Warm-up (warm start)", new String[][]{
                {"Coolant to 180 F", min(d.coolantWarmMin), Double.isNaN(d.coolantWarmMin) ? "w" : "g"},
                {"Oil to 175 F", min(d.oilWarmMin), Double.isNaN(d.oilWarmMin) ? "w" : "g"},
                {"Fuel trim while cold", num(d.coldTrim, "%+.1f", " %"), Double.isNaN(d.coldTrim) ? "n" : Math.abs(d.coldTrim) > 10 ? "w" : "g"}});
        card(row, "Boost", new String[][]{
                {"Pulls on boost", String.valueOf(d.pulls), "n"},
                {"Short of target", d.shortPulls == 0 ? "none" : d.shortPulls + (d.shortPulls == 1 ? " pull" : " pulls"), d.shortPulls == 0 ? "g" : "w"},
                {"Peak boost", num(d.peakBoost, "%.1f", " psi"), "n"}});
        card(row, "Banks at warm idle", new String[][]{
                {"Bank gap", num(d.bankGap, "%.1f", " %"), Double.isNaN(d.bankGap) ? "n" : Math.abs(d.bankGap) >= DriveReport.BANK_NOTICE ? "w" : "g"},
                {"Cam gap", num(d.camGap, "%.1f", " deg"), Double.isNaN(d.camGap) ? "n" : d.camGap > 6 ? "w" : "g"},
                {"Idle seen", Double.isNaN(d.bankGap) ? "no warm idle" : "yes", "n"}});
    }

    private void showJeepLast(JeepDriveReport d) {
        TextView head = text(when(d.startMs) + ", " + d.head(), 15, MUTED, false);
        head.setPadding(0, 0, 0, px(8));
        body.addView(head);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(wide() ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card(row, d.startCoolantF < JeepDriveReport.WARM_F ? "Warm-up (started " + Math.round(d.startCoolantF) + " F)" : "Warm-up (warm start)", new String[][]{
                {"Coolant to 180 F", Double.isNaN(d.warmMin) ? (d.startCoolantF >= JeepDriveReport.WARM_F ? "started warm" : "not reached") : min(d.warmMin), "n"}});
        card(row, "Warm idle", new String[][]{
                {"Manifold pressure", num(d.idleMap, "%.0f", " kPa"), "n"},
                {"Long-term fuel trim", num(d.idleLtft, "%+.1f", " %"), Double.isNaN(d.idleLtft) ? "n" : Math.abs(d.idleLtft) > 15 ? "w" : "g"},
                {"Idle speed steadiness", num(d.idleRpmSd, "%.0f", " rpm SD"), "n"}});
        // stalls: from the caught engine stops in this drive when there are any (so a corrected one counts), else the stored count
        List<EngineStop.Event> all = EngineStop.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.ENGINE_STOPS_PREF, ""));
        List<EngineStop.Event> mine = EngineStop.between(all, d.startMs, d.startMs + Math.round(d.minutes * 60000) + 120_000);
        int stalls = mine.isEmpty() ? d.stalls : EngineStop.count(mine, EngineStop.Kind.STALL);
        card(row, "Running", new String[][]{
                {"Lowest volts", num(d.minVolts, "%.1f", " V"), Double.isNaN(d.minVolts) ? "n" : d.minVolts < 13 ? "w" : "g"},
                {"Stalls", String.valueOf(stalls), stalls == 0 ? "g" : "w"}});
        card(row, "Tune and speed runs", new String[][]{
                {"Tune", d.tune.isEmpty() ? "not set" : d.tune, "n"},
                {"Best 0-60", num(d.zeroSixty, "%.2f", " s"), "n"},
                {"Quarter mile", num(d.quarter, "%.2f", " s"), "n"}});
        showEngineStops(all);
    }

    // ---------------- before and after a flash ----------------

    private String tuneLabel() {
        return getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.TUNE_LABEL_PREF, TuneCompare.STOCK);
    }

    /** The Tune tab: the label new drives are stamped with, and each tune set against Stock figure by figure. */
    private void showTune() {
        tuneTab = true;
        paint(tabLast, false);
        paint(tabTrends, false);
        paint(tabTune, true);
        body.removeAllViews();
        final String now = tuneLabel();
        TextView h = text("New drives are stamped: " + now, 18, TEXT, true);
        body.addView(h);
        TextView how = text("After a flash, tap Change and name the new tune. Drive as normal; each tune is compared with Stock from the drives stamped with it. Reads only: nothing is sent to the car.", 15, MUTED, false);
        how.setPadding(0, px(4), 0, px(8));
        body.addView(how);
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView change = pill("Change", false);
        change.setOnClickListener(v -> askTune());
        btns.addView(change);
        if (!now.equalsIgnoreCase(TuneCompare.STOCK)) {
            TextView stock = pill("Back to Stock", false);
            stock.setOnClickListener(v -> setTune(TuneCompare.STOCK));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = px(8);
            btns.addView(stock, lp);
        }
        body.addView(btns);

        List<JeepDriveReport> stored = JeepDriveReport.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.TUNE_DRIVES_PREF, ""));
        List<TuneCompare.Group> groups = TuneCompare.groups(stored);
        TuneCompare.Group base = TuneCompare.find(groups, TuneCompare.STOCK);
        if (groups.isEmpty()) {
            TextView t = text("No stamped drives yet. Drive on Stock first so there is a baseline; a drive is kept after 3 minutes or a mile.", 16, MUTED, false);
            t.setPadding(0, px(16), 0, 0);
            body.addView(t);
            return;
        }
        String head = TuneCompare.headline(stored, now, TuneCompare.STOCK);
        if (head != null) {
            TextView t = text(head, 17, TEXT, true);
            t.setPadding(0, px(16), 0, 0);
            body.addView(t);
        }
        for (TuneCompare.Group g : groups) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.topMargin = px(12);
            body.addView(row, rp);
            String title = g.label + ", " + g.drives.size() + (g.drives.size() == 1 ? " drive" : " drives");
            if (g == base || base == null) {
                card(row, title + (g == base ? " (baseline)" : ""), baselineLines(g));
                continue;
            }
            List<TuneCompare.Line> lines = TuneCompare.compare(base, g);
            String[][] rows = new String[Math.max(1, lines.size() * 2)][];
            if (lines.isEmpty()) rows[0] = new String[]{"No figures measured on both sides yet", "", "n"};
            for (int i = 0; i < lines.size(); i++) {
                TuneCompare.Line l = lines.get(i);
                rows[i * 2] = new String[]{l.fig.title, l.base + " to " + l.now, "n"};
                rows[i * 2 + 1] = new String[]{"   " + l.text, "", l.verdict > 0 ? "g" : l.verdict < 0 ? "w" : "n"};
            }
            card(row, title + " vs " + TuneCompare.STOCK, rows);
        }
        TextView n = text("Figures only, from real drives. A 0-60 or quarter mile needs 3 runs and a gap over 0.3 s before it is called; the speed reading's own timing is about that accurate.", 14, MUTED, false);
        n.setPadding(0, px(12), 0, 0);
        body.addView(n);
    }

    private static String[][] baselineLines(TuneCompare.Group g) {
        java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        for (TuneCompare.Fig f : TuneCompare.Fig.values()) {
            double v = g.value(f);
            if (!Double.isNaN(v)) out.add(new String[]{f.title, String.format(Locale.US, f.fmt, v) + f.unit, "n"});
        }
        if (out.isEmpty()) out.add(new String[]{"No figures measured yet", "", "n"});
        return out.toArray(new String[0][]);
    }

    private void askTune() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setSingleLine(true);
        in.setHint("e.g. Tune 1");
        in.setText(tuneLabel());
        in.selectAll();
        new android.app.AlertDialog.Builder(this)
                .setTitle("Name the tune on the car now")
                .setMessage("Every drive from now on is stamped with this name until you change it.")
                .setView(in)
                .setPositiveButton("Save", (d, w) -> setTune(in.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void setTune(String label) {
        String c = TuneCompare.clean(label);
        if (c.isEmpty()) c = TuneCompare.STOCK;
        getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).edit().putString(LinkService.TUNE_LABEL_PREF, c).apply();
        showTune();
    }

    /**
     * The engine stops the dash has caught, newest first: each called a stall, a key-off or unclear from what
     * happened next. Tap one to say what it really was (an unclear one, or a call the dash got wrong).
     */
    private void showEngineStops(List<EngineStop.Event> all) {
        if (all.isEmpty()) return;
        TextView h = text("Engine stops, newest first. Tap one to correct it.", 15, MUTED, false);
        h.setPadding(0, px(16), 0, px(8));
        body.addView(h);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(4), px(16), px(4));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(px(12));
        c.setBackground(g);
        for (int i = 0; i < Math.min(8, all.size()); i++) {
            final EngineStop.Event e = all.get(i);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(px(56));
            r.setPadding(0, px(6), 0, px(6));
            r.addView(text(when(e.wallMs) + " · " + e.kind.label, 16, e.kind == EngineStop.Kind.KEY_OFF ? TEXT : WARN, true));
            r.addView(text(e.why(), 14, MUTED, false));
            r.setOnClickListener(v -> askEngineStop(e));
            c.addView(r);
        }
        body.addView(c, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void askEngineStop(EngineStop.Event e) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Engine stopped " + when(e.wallMs))
                .setMessage("The dash called it: " + e.words() + ". What happened?")
                .setPositiveButton("It stalled", (d, w) -> answerEngineStop(e, true))
                .setNegativeButton("I turned the key off", (d, w) -> answerEngineStop(e, false))
                .setNeutralButton("Share capture", (d, w) -> shareCapture(e))
                .show();
    }

    /** The 30 s before and after the stop, as saved with the drive logs, handed to the share sheet. */
    private void shareCapture(EngineStop.Event e) {
        com.strickland.jeepdash.core.CenterLogs.Entry f = EngineStop.captureFor(DriveLogStore.listAll(this), e);
        if (f == null) {
            android.widget.Toast.makeText(this, "No saved capture found for that stop.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        DriveLogStore.share(this, android.net.Uri.parse(f.where), "Share stall capture");
    }

    private void answerEngineStop(EngineStop.Event e, boolean stalled) {
        android.content.SharedPreferences p = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        p.edit().putString(LinkService.ENGINE_STOPS_PREF, EngineStop.answer(p.getString(LinkService.ENGINE_STOPS_PREF, ""), e.wallMs, stalled)).apply();
        show(trends);
    }

    private void showJeepTrends() {
        TextView h = text("Idle fuel trim at warm idle, last " + jdrives.size() + " drives (oldest on the left)", 15, MUTED, false);
        h.setPadding(0, 0, 0, px(8));
        body.addView(h);
        body.addView(new Spark(this, JeepDriveReport.series(jdrives, r -> r.idleLtft), "%+.1f %%"), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(wide() ? 130 : 110)));
        TextView m = text("Warm idle manifold pressure over the same drives", 15, MUTED, false);
        m.setPadding(0, px(12), 0, px(8));
        body.addView(m);
        body.addView(new Spark(this, JeepDriveReport.series(jdrives, r -> r.idleMap), "%.0f kPa"), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(wide() ? 130 : 110)));
        TextView n = text("Figures only: the dash does not say what a change means.", 15, MUTED, false);
        n.setPadding(0, px(12), 0, 0);
        body.addView(n);
    }

    /** One figure per drive as a line, oldest on the left; a drive with no reading is a gap. */
    private final class Spark extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final double[] v;
        private final String fmt;

        Spark(Context c, double[] v, String fmt) { super(c); this.v = v; this.fmt = fmt; }

        @Override
        protected void onDraw(Canvas cv) {
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (double x : v) if (!Double.isNaN(x)) { lo = Math.min(lo, x); hi = Math.max(hi, x); }
            if (lo > hi) return;
            if (hi - lo < 1) { lo -= 0.5; hi += 0.5; }
            float w = getWidth(), h = getHeight(), pad = px(6), left = px(70);
            float step = v.length <= 1 ? 0 : (w - left - pad) / (v.length - 1);
            p.setTextSize(px(12));
            p.setColor(MUTED);
            p.setTextAlign(Paint.Align.LEFT);
            cv.drawText(String.format(Locale.US, fmt, hi), 0, pad + px(10), p);
            cv.drawText(String.format(Locale.US, fmt, lo), 0, h - pad, p);
            p.setStrokeWidth(px(2));
            float px0 = 0, py0 = 0;
            boolean have = false;
            for (int i = 0; i < v.length; i++) {
                if (Double.isNaN(v[i])) { have = false; continue; }
                float x = left + i * step, y = (float) (h - pad - (v[i] - lo) / (hi - lo) * (h - 2 * pad));
                p.setColor(GOOD);
                if (have) cv.drawLine(px0, py0, x, y, p);
                cv.drawCircle(x, y, px(4), p);
                px0 = x; py0 = y; have = true;
            }
        }
    }

    private void card(LinearLayout row, String title, String[][] lines) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(12), px(16), px(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(px(12));
        c.setBackground(g);
        TextView t = text(title, 14, MUTED, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(t);
        for (String[] l : lines) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(px(44));
            TextView a = text(l[0], 16, TEXT, false);
            a.setSingleLine(true);
            a.setEllipsize(TextUtils.TruncateAt.END);
            TextView v = text(l[1], 16, "g".equals(l[2]) ? GOOD : "w".equals(l[2]) ? WARN : TEXT, true);
            v.setSingleLine(true);
            v.setEllipsize(TextUtils.TruncateAt.END);
            v.setGravity(Gravity.END);
            r.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vp.leftMargin = px(12);
            r.addView(v, vp);
            c.addView(r);
        }
        LinearLayout.LayoutParams p = row.getOrientation() == LinearLayout.HORIZONTAL
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (row.getChildCount() > 0) { if (row.getOrientation() == LinearLayout.HORIZONTAL) p.leftMargin = px(12); else p.topMargin = px(12); }
        row.addView(c, p);
    }

    private void showTrends() {
        TextView h = text("Bank gap at warm idle, last " + drives.size() + " drives (oldest on the left)", 15, MUTED, false);
        h.setPadding(0, 0, 0, px(8));
        body.addView(h);
        Bars bars = new Bars(this);
        body.addView(bars, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(wide() ? 150 : 130)));
        String note = DriveReport.bankTrend(drives);
        TextView n = text(note != null ? note : drives.size() < 5 ? "Needs five drives with a warm idle before it can show a trend." : "Steady: no change worth a look.", 17, note != null ? WARN : TEXT, false);
        n.setPadding(0, px(12), 0, 0);
        body.addView(n);
        double w = 0; int c = 0, shorts = 0;
        for (DriveReport d : drives) { if (!Double.isNaN(d.coolantWarmMin)) { w += d.coolantWarmMin; c++; } shorts += d.shortPulls; }
        TextView s = text((c == 0 ? "" : "Coolant warm-up averages " + min(w / c) + ". ") + (shorts == 0 ? "No short boost pulls." : shorts + " short boost pull" + (shorts == 1 ? "" : "s") + " in these drives."), 16, MUTED, false);
        s.setPadding(0, px(8), 0, 0);
        body.addView(s);
    }

    /** The bank gap of each kept drive as bars, oldest first, labelled with the day. */
    private final class Bars extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Bars(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas cv) {
            int n = drives.size();
            float w = getWidth(), h = getHeight(), label = px(18), top = px(4);
            double max = DriveReport.BANK_NOTICE * 1.5;
            for (DriveReport d : drives) if (!Double.isNaN(d.bankGap)) max = Math.max(max, Math.abs(d.bankGap));
            float slot = w / DriveReport.KEEP, bw = slot * 0.62f;
            p.setTextSize(px(12));
            p.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < n; i++) {
                DriveReport d = drives.get(n - 1 - i);
                float x = i * slot + (slot - bw) / 2;
                if (!Double.isNaN(d.bankGap)) {
                    double v = Math.abs(d.bankGap);
                    float bh = (float) (v / max * (h - label - top));
                    p.setColor(v >= DriveReport.BANK_NOTICE ? WARN : GOOD);
                    cv.drawRect(x, h - label - bh, x + bw, h - label, p);
                } else {
                    p.setColor(CARD);
                    cv.drawRect(x, h - label - px(4), x + bw, h - label, p);
                }
                p.setColor(MUTED);
                cv.drawText(new SimpleDateFormat("M/d", Locale.US).format(new Date(d.startMs)), x + bw / 2, h - px(3), p);
            }
        }
    }
}
