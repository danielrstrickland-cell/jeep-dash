package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.LinkReport;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.Param;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The Link report: the dongle link and the value scan as big monospace pages meant to be photographed from the screen
 * and sent on, for when a head unit has no way to share a file. Shows everything the link log and the last scan hold;
 * as many pages as it takes. Long lines wrap; a page holds only what fits, so nothing overlaps or is cut. Tap the right
 * or left half of the page (or the big buttons) to turn it. Reads only what the link service already has.
 */
public class LinkReportActivity extends Activity implements ServiceConnection {
    private static final int BG = Color.rgb(8, 10, 14), PANEL = Color.rgb(28, 32, 40), TEXT = Color.rgb(240, 242, 245),
            DIM = Color.rgb(150, 158, 170), RED = Color.rgb(255, 100, 90), AMBER = Color.rgb(255, 196, 60), GREEN = Color.rgb(90, 220, 130),
            ON = Color.rgb(50, 90, 160);
    private static final float SP = 19;

    private LinkService service;
    private boolean bound;
    private LinearLayout pageBox;
    private TextView counter, tab1, tab2, tab3;
    private List<List<String>> pages = new ArrayList<>();
    private int page;
    private int[] sectionStart = new int[3];
    private int perPage = 14, perLine = 70;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(Math.round(12 * dp), Math.round(8 * dp), Math.round(12 * dp), Math.round(8 * dp));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(button("Back", dp, false, v -> finish()));
        tab1 = button("1 Link", dp, true, v -> jump(0));
        tab2 = button("2 Values", dp, false, v -> jump(1));
        tab3 = button("3 Notes", dp, false, v -> jump(2));
        counter = new TextView(this);
        counter.setTextColor(TEXT);
        counter.setTextSize(18);
        counter.setGravity(Gravity.CENTER);
        bar.addView(counter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(tab1);
        bar.addView(tab2);
        bar.addView(tab3);
        bar.addView(button("Prev", dp, false, v -> turn(-1)));
        bar.addView(button("Next", dp, false, v -> turn(1)));
        if (getResources().getConfiguration().screenWidthDp < 600) {          // a phone held upright: the buttons slide sideways
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(bar);
            counter.setPadding(Math.round(12 * dp), 0, Math.round(12 * dp), 0);
            bar.removeView(counter);
            bar.addView(counter, 1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(hs);
        } else root.addView(bar);

        pageBox = new LinearLayout(this);
        pageBox.setOrientation(LinearLayout.VERTICAL);
        pageBox.setPadding(Math.round(10 * dp), Math.round(6 * dp), Math.round(10 * dp), Math.round(6 * dp));
        GradientDrawable g = new GradientDrawable();
        g.setColor(PANEL);
        g.setCornerRadius(12 * dp);
        pageBox.setBackground(g);
        pageBox.setOnClickListener(v -> turn(1));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        pp.topMargin = Math.round(8 * dp);
        root.addView(pageBox, pp);
        setContentView(root);
        pageBox.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
            if (r - l != or - ol || bt - t != ob - ot) rebuild();
        });
    }

    private TextView button(String s, float dp, boolean on, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(TEXT);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Math.round(46 * dp));
        t.setMinWidth(Math.round(72 * dp));
        t.setPadding(Math.round(10 * dp), 0, Math.round(10 * dp), 0);
        paint(t, on, dp);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = Math.round(6 * dp);
        t.setLayoutParams(p);
        return t;
    }

    private void paint(TextView t, boolean on, float dp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(10 * dp);
        g.setColor(on ? ON : PANEL);
        t.setBackground(g);
    }

    @Override
    protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        if (bound) {
            unbindService(this);
            bound = false;
        }
        service = null;
        super.onStop();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        rebuild();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    // ---------------- building the pages ----------------

    private void rebuild() {
        if (service == null || pageBox.getHeight() == 0) return;
        Paint p = new Paint();
        p.setTypeface(Typeface.MONOSPACE);
        float sp = SP * getResources().getDisplayMetrics().scaledDensity;
        p.setTextSize(sp);
        int usableW = pageBox.getWidth() - pageBox.getPaddingLeft() - pageBox.getPaddingRight();
        perLine = Math.max(30, (int) (usableW / p.measureText("M")));
        Paint.FontMetrics fm = p.getFontMetrics();
        float lineH = (fm.descent - fm.ascent) * 1.12f;
        perPage = Math.max(6, (int) ((pageBox.getHeight() - pageBox.getPaddingTop() - pageBox.getPaddingBottom()) / lineH));

        List<List<String>> all = new ArrayList<>();
        int[] starts = new int[3];
        starts[0] = 0;
        List<List<String>> a = LinkReport.pages(wrap(LinkReport.connection(service.linkLog())), perPage);
        all.addAll(a);
        starts[1] = all.size();
        all.addAll(LinkReport.pages(wrap(LinkReport.scan(service.scanCsv())), perPage));
        starts[2] = all.size();
        all.addAll(LinkReport.pages(wrap(LinkReport.notes(facts(), liveValues())), perPage));
        pages = all;
        sectionStart = starts;
        page = Math.min(page, pages.size() - 1);
        show();
    }

    /** Wraps lines longer than a screen row onto continuation rows that keep the colour mark. */
    private List<String> wrap(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            String mark = l.isEmpty() ? " " : l.substring(0, 1), body = l.isEmpty() ? "" : l.substring(1);
            if (body.length() <= perLine) { out.add(l); continue; }
            out.add(mark + body.substring(0, perLine));
            int i = perLine;
            while (i < body.length()) {
                int end = Math.min(body.length(), i + perLine - 2);
                out.add(mark + "  " + body.substring(i, end));
                i = end;
            }
        }
        return out;
    }

    private List<String> facts() {
        List<String> f = new ArrayList<>();
        f.add(" Build " + build() + "   " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        f.add(" Car: " + Catalog.vehicle().menuName);
        f.add(" Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + "), " + Build.MANUFACTURER + " " + Build.MODEL + ", " + Build.DEVICE);
        f.add(" Screen " + getResources().getDisplayMetrics().widthPixels + "x" + getResources().getDisplayMetrics().heightPixels
                + " density " + getResources().getDisplayMetrics().density);
        f.add(" Link state: " + service.status() + (service.statusDetail().isEmpty() ? "" : " - " + service.statusDetail()));
        f.add(" Readings per second: " + service.readsPerSecond());
        f.add(" Scan: " + (service.scan() == null ? "not run" : service.scan().progress()));
        return f;
    }

    private List<String> liveValues() {
        List<String> out = new ArrayList<>();
        LiveValues v = service.values();
        long now = LinkService.now();
        StringBuilder row = new StringBuilder();
        for (Param p : Catalog.all()) {
            Double x = v.get(p.id, now);
            if (x == null) continue;
            String item = p.id + "=" + String.format(Locale.US, Math.abs(x) >= 100 ? "%.0f" : "%.2f", x);
            if (row.length() + item.length() + 2 > 60) { out.add(row.toString()); row.setLength(0); }
            if (row.length() > 0) row.append("  ");
            row.append(item);
        }
        if (row.length() > 0) out.add(row.toString());
        return out;
    }

    private String build() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return String.valueOf(Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Exception e) {
            return "?";
        }
    }

    // ---------------- showing a page ----------------

    private void turn(int d) {
        if (pages.isEmpty()) return;
        page = (page + d + pages.size()) % pages.size();
        show();
    }

    private void jump(int section) {
        if (pages.isEmpty()) return;
        page = Math.min(sectionStart[section], pages.size() - 1);
        show();
    }

    private void show() {
        float dp = getResources().getDisplayMetrics().density;
        int sec = page >= sectionStart[2] ? 2 : page >= sectionStart[1] ? 1 : 0;
        paint(tab1, sec == 0, dp);
        paint(tab2, sec == 1, dp);
        paint(tab3, sec == 2, dp);
        counter.setText("Page " + (page + 1) + " of " + pages.size());
        pageBox.removeAllViews();
        for (String l : pages.get(page)) {
            String mark = l.isEmpty() ? " " : l.substring(0, 1), body = l.isEmpty() ? "" : l.substring(1);
            TextView t = new TextView(this);
            t.setTypeface(Typeface.MONOSPACE, ".".equals(mark) && body.length() > 0 ? Typeface.BOLD : Typeface.NORMAL);
            t.setTextSize(SP);
            t.setSingleLine(true);
            t.setIncludeFontPadding(false);
            t.setTextColor("!".equals(mark) ? RED : "~".equals(mark) ? AMBER : "+".equals(mark) ? GREEN : ".".equals(mark) ? DIM : TEXT);
            t.setText(body.isEmpty() ? " " : body);
            pageBox.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    /** Opens the report from anywhere in the app. */
    static void open(Activity a) { a.startActivity(new Intent(a, LinkReportActivity.class)); }
}
