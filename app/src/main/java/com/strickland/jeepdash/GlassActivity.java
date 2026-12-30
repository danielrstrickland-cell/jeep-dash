package com.strickland.jeepdash;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.HomeGlassUi.Glass;
import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.HomeStrip;

import java.util.Locale;

/**
 * The shared frame of the glass screens that left the Jeep Center (Codes, Logs, Reports): the plain Home background in Day or
 * Night (the same "home_day" setting Home uses), a back chevron with the title and subtitle, the link dot top right, and the
 * glass panels, caps headers and pill buttons. Plain Views and nothing animates; the screen is rebuilt only when its content
 * changes ({@link #rebuild()}) and the link dot only when the link state changed.
 */
abstract class GlassActivity extends Activity implements ServiceConnection {
    protected final Handler main = new Handler(Looper.getMainLooper());
    protected SharedPreferences prefs;
    protected LinkService service;
    protected Ink ink;
    protected float dp;
    private boolean bound;
    private final NightSensor night = new NightSensor(this::onNightChanged);
    private TextView linkText;
    private View linkDot;
    private String shownLink;
    private final Runnable linkTick = new Runnable() {
        @Override public void run() { showLink(); main.postDelayed(this, 2000); }
    };

    /** Big title and the small line under it. */
    protected abstract String screenTitle();
    protected abstract String screenSubtitle();
    /** Fills the area under the header (a vertical LinearLayout that scrolls). */
    protected abstract void buildBody(LinearLayout body);
    /** False for a body that scrolls its own panes (the body then fills the space under the header instead of sitting in a ScrollView). */
    protected boolean scrollBody() { return true; }
    /** The service has just connected (main thread). */
    protected void serviceReady() { }

    @Override
    public void onBackPressed() { HomeNav.back(this, false); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (ink == null || ink.day != dayNow()) rebuild();
        bound = bindService(new Intent(this, LinkService.class), this, Context.BIND_AUTO_CREATE);
        if ("auto".equals(prefs.getString("home_day", "auto"))) night.start(this);
        main.post(linkTick);
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(linkTick);
        night.stop();
        service = null;
        if (bound) { unbindService(this); bound = false; }
        super.onStop();
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((LinkService.LocalBinder) binder).service();
        showLink();
        serviceReady();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { service = null; }

    // ---------------- day and night (the same setting and rule as Home) ----------------

    private boolean dayNow() {
        String m = prefs.getString("home_day", "auto");
        if ("day".equals(m)) return true;
        if ("night".equals(m)) return false;
        Boolean dark = night.dark();
        if (dark == null) dark = NightSensor.remembered(this);
        if (dark != null) return !dark;
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    private void onNightChanged() { if (ink != null && ink.day != dayNow()) rebuild(); }

    // ---------------- the frame ----------------

    /** Builds the whole screen again from the current state. Call only when something really changed. */
    protected final void rebuild() {
        ink = new Ink(dayNow());
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        if (android.os.Build.VERSION.SDK_INT >= 23)
            getWindow().getDecorView().setSystemUiVisibility(ink.day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ink.bg);
        boolean slim = getResources().getConfiguration().screenWidthDp < 600;
        root.setPadding(px(slim ? 14 : 24), px(16), px(slim ? 14 : 24), px(16));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = HomeGlassUi.text(this, "‹", 30, ink.text, HomeGlassUi.LIGHT);
        back.setGravity(Gravity.CENTER);
        back.setBackground(HomeGlassUi.panel(this, ink, 24));
        back.setOnClickListener(v -> onBackPressed());
        bar.addView(back, new LinearLayout.LayoutParams(px(48), px(48)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(px(16), 0, px(8), 0);
        titles.addView(HomeGlassUi.text(this, screenTitle(), 28, ink.text, HomeGlassUi.LIGHT));
        TextView sub = HomeGlassUi.text(this, screenSubtitle(), 14, ink.dim, HomeGlassUi.REG);
        sub.setPadding(0, px(2), 0, 0);
        titles.addView(sub);
        bar.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        linkText = HomeGlassUi.text(this, "", 15, ink.dim, HomeGlassUi.REG);
        linkDot = HomeGlassUi.dot(this, ink.faint, 9);
        bar.addView(linkText);
        LinearLayout.LayoutParams dl = (LinearLayout.LayoutParams) linkDot.getLayoutParams();
        dl.leftMargin = px(8);
        bar.addView(linkDot, dl);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        sp.topMargin = px(16);
        if (scrollBody()) {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.addView(body, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, sp);
        } else {
            root.addView(body, sp);
        }
        buildBody(body);
        setContentView(root);
        shownLink = null;
        showLink();
    }

    private void showLink() {
        if (linkText == null || ink == null) return;
        String[] l = HomeStrip.link(service == null ? null : service.status().name());
        boolean live = "LIVE".equals(l[0]);
        String text = live ? "Linked" : l[0].charAt(0) + l[0].substring(1).toLowerCase(Locale.US);
        if (text.equals(shownLink)) return;
        shownLink = text;
        linkText.setText(text);
        int dc = live ? ink.good : "NO ACCESS".equals(l[0]) || "BUSY".equals(l[0]) ? ink.warn : ink.faint;
        ((GradientDrawable) linkDot.getBackground()).setColor(dc);
    }

    // ---------------- pieces ----------------

    protected final int px(float v) { return Math.round(v * dp); }

    protected final void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    protected static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    /** A vertical glass panel (tint: the colour glowing inside, 0 for none). */
    protected final LinearLayout glassPanel(int tint, float glowX, float glowY, float glowStrength) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(px(24), px(24), px(24), px(24));
        Glass g = new Glass(this, ink, 26);
        if (tint != 0) { g.glowAt(glowX, glowY, glowStrength); g.tint(tint); }
        p.setBackground(g);
        return p;
    }

    /** Section header, sentence case. */
    protected final TextView caps(String s) {
        TextView t = HomeGlassUi.text(this, s, 13, ink.dim, HomeGlassUi.MED);
        return t;
    }

    /** A rounded inner box for a row or a figure. */
    protected final void box(View v, int padH, int padV) {
        v.setBackground(HomeGlassUi.panel(this, ink, 14));
        v.setPadding(px(padH), px(padV), px(padH), px(padV));
    }

    protected static final int PRIMARY = 0, DANGER = 1, PLAIN = 2;

    /** A pill button: blue for the main action, red tint for Clear, a quiet glass one otherwise. */
    protected final TextView pill(String s, int kind) {
        int fill, text, stroke;
        if (kind == PRIMARY) { fill = 0xFF1F5FD6; text = 0xFFFFFFFF; stroke = 0xFF4C86F5; }
        else if (kind == DANGER) { fill = ink.day ? 0x33FF5A4E : 0x66C0392E; text = ink.day ? 0xFFB3261E : 0xFFFFB4AE; stroke = ink.day ? 0x99FF5A4E : 0xFFC0392E; }
        else { fill = ink.chip; text = ink.text; stroke = ink.panelEdge; }
        TextView t = HomeGlassUi.text(this, s, 17, text, HomeGlassUi.MED);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(px(50));
        t.setMinWidth(px(120));
        t.setPadding(px(24), px(12), px(24), px(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(28));
        g.setStroke(Math.max(1, px(1)), stroke);
        t.setBackground(g);
        t.setClickable(true);
        return t;
    }

    protected final View gap(int dpW, int dpH) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(px(dpW), px(dpH)));
        return v;
    }

    protected static int alpha(int color, int a) { return (color & 0x00FFFFFF) | (a << 24); }

    protected static final int RED = 0xFFFF5A4E;
}
