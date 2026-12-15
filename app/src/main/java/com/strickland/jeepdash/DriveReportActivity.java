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

import com.strickland.jeepdash.core.DriveReport;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The Cayenne's drive report (Diagnostics): the last drive's warm-up, boost and bank figures, and a trend over the
 * last ten drives. Reads the summaries the link service keeps; sends nothing to the car. Built for the head unit's
 * small screen: one scrolling column on a narrow display, three cards side by side only when there is room, large
 * touch targets, text that shortens rather than overlaps.
 */
public class DriveReportActivity extends Activity {
    private static final int BG = Color.rgb(14, 16, 20), CARD = Color.rgb(28, 32, 40), TEXT = Color.rgb(225, 228, 232),
            MUTED = Color.rgb(140, 148, 160), GOOD = Color.rgb(60, 200, 110), WARN = Color.rgb(240, 180, 40),
            TAB_ON = Color.rgb(50, 90, 160);

    private List<DriveReport> drives;
    private LinearLayout body;
    private boolean trends;
    private TextView tabLast, tabTrends;
    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dp = getResources().getDisplayMetrics().density;
        drives = DriveReport.parseAll(getSharedPreferences(DashApp.PREFS, MODE_PRIVATE).getString(LinkService.DRIVE_REPORTS_PREF, ""));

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
        TextView title = text("Cayenne drive report", 20, TEXT, true);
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
        paint(tabLast, !trends);
        paint(tabTrends, trends);
        body.removeAllViews();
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
