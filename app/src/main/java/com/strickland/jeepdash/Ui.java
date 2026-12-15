package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Small view helpers for the Maintenance screens: quiet dark chrome, one blue accent, 4dp spacing. */
final class Ui {
    private Ui() { }

    // The palette of the Maintenance and Manual screens: night by default, switched to the glass Day or Night ink by apply().
    static int BG = Color.rgb(11, 14, 18), PANEL = Color.rgb(20, 26, 34), BTN = Color.rgb(29, 37, 48),
            EDGE = Color.rgb(38, 48, 62), T1 = Color.rgb(230, 236, 243), T2 = Color.rgb(143, 160, 179), T3 = Color.rgb(96, 110, 126),
            ACCENT = Color.rgb(47, 111, 224), GREEN = Color.rgb(61, 201, 119), YELLOW = Color.rgb(240, 180, 41),
            RED = Color.rgb(239, 90, 80), MUTED_DOT = Color.rgb(70, 82, 98);
    static boolean day;

    /** Takes the glass ink's colours (opaque, so panels do not show what is under them). Call before building views. */
    static void apply(HomeGlassUi.Ink ink) {
        day = ink.day;
        BG = ink.bg;
        PANEL = day ? 0xFFF8F9FD : 0xFF0E1015;
        BTN = day ? 0xFFE4E7F5 : 0xFF1A1D26;
        EDGE = day ? 0xFFD3D7EC : 0xFF262A35;
        T1 = ink.text; T2 = ink.dim; T3 = ink.faint;
        GREEN = day ? 0xFF1F9D5B : ink.good;
        YELLOW = day ? 0xFFC98200 : ink.warn;
        RED = day ? 0xFFD93A2E : ink.bad;
        MUTED_DOT = ink.faint;
    }

    /** A dialog builder in the light theme by day and the dark one by night, so the dialog's text reads on its background. */
    static AlertDialog.Builder builder(Context c) {
        return new AlertDialog.Builder(c, day ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT : AlertDialog.THEME_DEVICE_DEFAULT_DARK);
    }
    static final int ROW_DP = 56, CONTROL_DP = 40;

    /**
     * Keeps a full-screen screen's content out from under the system bars (targetSdk 35 draws edge to edge): pads the
     * root by the status bar, navigation bar, cutout and keyboard insets. The bars stay visible.
     */
    static void fitSystemBars(View root) {
        final int l = root.getPaddingLeft(), t = root.getPaddingTop(), r = root.getPaddingRight(), b = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int il, it, ir, ib;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = in.getInsets(WindowInsets.Type.ime());
                il = bars.left; it = bars.top; ir = bars.right; ib = Math.max(bars.bottom, ime.bottom);
            } else {
                il = in.getSystemWindowInsetLeft(); it = in.getSystemWindowInsetTop();
                ir = in.getSystemWindowInsetRight(); ib = in.getSystemWindowInsetBottom();
            }
            v.setPadding(l + il, t + it, r + ir, b + ib);
            return in;
        });
        root.requestApplyInsets();
    }

    static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static TextView text(Context c, CharSequence s, int sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setFontFeatureSettings("tnum");
        t.setIncludeFontPadding(false);
        return t;
    }

    static GradientDrawable shape(Context c, int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(1, stroke);
        return g;
    }

    static TextView button(Context c, String label, boolean primary, View.OnClickListener l) {
        TextView t = text(c, label, 15, T1);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, CONTROL_DP));
        t.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        t.setBackground(primary ? shape(c, ACCENT, 8, 0) : shape(c, BTN, 8, EDGE));
        if (l != null) t.setOnClickListener(l);
        return t;
    }

    /** A pill: the selected one is the accent (tabs) or a plain raised one (sources). */
    static TextView chip(Context c, String label, boolean selected, int selectedFill, int textColor, View.OnClickListener l) {
        TextView t = text(c, label, 14, selected ? Color.WHITE : textColor);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 36));
        t.setPadding(dp(c, 16), dp(c, 4), dp(c, 16), dp(c, 4));
        t.setBackground(shape(c, selected ? selectedFill : BTN, 18, selected ? 0 : EDGE));
        if (l != null) t.setOnClickListener(l);
        return t;
    }

    static View dot(Context c, int color) {
        View v = new View(c);
        v.setBackground(shape(c, color, 5, 0));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 10), dp(c, 10)));
        return v;
    }

    /** A thin bar, filled to frac of its width. */
    static View bar(Context c, double frac, int color) {
        LinearLayout track = new LinearLayout(c);
        track.setBackground(shape(c, BTN, 2, 0));
        View fill = new View(c);
        fill.setBackground(shape(c, color, 2, 0));
        float f = (float) Math.max(0, Math.min(1, frac));
        track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, f));
        View rest = new View(c);
        track.addView(rest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1 - f));
        return track;
    }

    static LinearLayout panel(Context c) {
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(shape(c, PANEL, 12, EDGE));
        p.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        return p;
    }

    static LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b, Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(EDGE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    static ScrollView scroll(Context c, View child) {
        ScrollView s = new ScrollView(c);
        s.setFillViewport(false);
        s.addView(child, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return s;
    }

    static EditText field(Context c, String hint, String value, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(inputType);
        e.setTextColor(T1);
        e.setHintTextColor(T3);
        e.setTextSize(16);
        e.setSingleLine((inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        e.setMinHeight(dp(c, CONTROL_DP));
        e.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        e.setBackground(shape(c, BG, 8, EDGE));
        return e;
    }

    interface Done { void ok(String[] values); }

    /** A small form in a dialog: one labelled field per entry. extra (nullable) adds a neutral button such as Delete. */
    static void form(Activity a, String title, String[] labels, String[] values, String[] hints, int[] types, String okLabel,
                     Done done, String extraLabel, Runnable extra) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 24), dp(a, 8), dp(a, 24), 0);
        EditText[] f = new EditText[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView l = text(a, labels[i], 13, T2);
            box.addView(l, lp(-2, -2, 0, 12, 0, 4, a));
            f[i] = field(a, hints == null ? "" : hints[i], values[i] == null ? "" : values[i], types[i]);
            box.addView(f[i], new LinearLayout.LayoutParams(-1, -2));
        }
        AlertDialog.Builder b = builder(a).setTitle(title).setView(scroll(a, box))
                .setPositiveButton(okLabel, (d, w) -> {
                    String[] out = new String[f.length];
                    for (int i = 0; i < f.length; i++) out[i] = f[i].getText().toString().trim();
                    done.ok(out);
                })
                .setNegativeButton("Cancel", null);
        if (extraLabel != null) b.setNeutralButton(extraLabel, (d, w) -> extra.run());
        b.show();
    }

    static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            LONG = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            NUM = InputType.TYPE_CLASS_NUMBER, DEC = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
            URL = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;

    static Typeface bold() { return Typeface.create("sans-serif-medium", Typeface.NORMAL); }
}
