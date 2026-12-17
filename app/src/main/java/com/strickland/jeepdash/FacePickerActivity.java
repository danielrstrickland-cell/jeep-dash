package com.strickland.jeepdash;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.strickland.jeepdash.HomeGlassUi.Glass;
import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.Catalog;
import com.strickland.jeepdash.core.HoloFace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the Dash tile opens: a home screen for the dash faces. One glass card per face with the picture saved the last time it was
 * on screen (none yet = a plain placeholder); tap one and it opens. Nothing is drawn live here.
 */
public class FacePickerActivity extends Activity {
    static final String PAGE_GLASS = "page_glass", PAGE_AMBIENT = "page_ambient", LAST = "face_last";
    private static final int COLUMNS = 4;

    private SharedPreferences prefs;
    private float dp;
    private boolean day;

    private int px(float v) { return Math.round(v * dp); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(DashApp.PREFS, MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onStart() {
        super.onStart();
        build();
    }

    /** Sentence-case name of a dash look. */
    static String faceName(String id) {
        String s = DashActivity.lookName(id).toLowerCase(Locale.US);
        s = Character.toUpperCase(s.charAt(0)) + s.substring(1);
        return s.replace("Xp", "XP").replace("Gt ", "GT ").replace("80s", "80s");
    }

    private static final class Face {
        final String key, name, sub;
        Face(String key, String name, String sub) { this.key = key; this.name = name; this.sub = sub; }
    }

    private void build() {
        day = HomeActivity.DAY_ON.equals(prefs.getString("home_day", HomeActivity.DAY_AUTO));
        if (HomeActivity.DAY_AUTO.equals(prefs.getString("home_day", HomeActivity.DAY_AUTO))) {
            int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            day = h >= 7 && h < 19;
        }
        Ink ink = new Ink(day);
        getWindow().setStatusBarColor(ink.bg);
        getWindow().setNavigationBarColor(ink.bg);
        if (android.os.Build.VERSION.SDK_INT >= 23)
            getWindow().getDecorView().setSystemUiVisibility(day ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0);

        SharedPreferences dash = getSharedPreferences("dash", MODE_PRIVATE);
        String[] looks = HoloFace.looks(Catalog.vehicle());
        String current = dash.getString(Catalog.vehicle().key("look"), looks[0]);
        String last = prefs.getString(LAST, current);

        List<Face> faces = new ArrayList<>();
        faces.add(new Face(PAGE_GLASS, "Glass tiles", "Also a swipe from Home"));
        faces.add(new Face(PAGE_AMBIENT, "Ambient", "Color shows engine health"));
        for (String l : looks) faces.add(new Face(l, faceName(l), HoloFace.isHolo(l) ? "Jeep only" : ""));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                day ? new int[]{0xFFEEF0F5, 0xFFE4E3F2} : new int[]{0xFF0A0E28, 0xFF1A0A34}));
        page.setPadding(px(24), px(18), px(24), px(18));
        Ui.fitSystemBars(page);

        TextView title = text(ink.text, 30, "sans-serif-light");
        title.setText("Dash faces");
        page.addView(title, new LinearLayout.LayoutParams(-2, -2));
        TextView hint = text(ink.dim, 14, "sans-serif");
        hint.setText("Tap one to open it");
        page.addView(hint, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        for (int i = 0; i < faces.size(); i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                rp.topMargin = px(14);
                grid.addView(row, rp);
            }
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % COLUMNS > 0) cp.leftMargin = px(14);
            row.addView(card(faces.get(i), ink, faces.get(i).key.equals(last)), cp);
        }
        while (faces.size() % COLUMNS != 0 && row != null) {          // keep the last row's cards the same width
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            ((LinearLayout.LayoutParams) row.getChildAt(row.getChildCount() - 1).getLayoutParams()).leftMargin = px(14);
            faces.add(null);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(grid);
        sv.setVerticalScrollBarEnabled(false);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(page);
    }

    private TextView text(int color, float sp, String face) {
        TextView t = new TextView(this);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setTypeface(Typeface.create(face, Typeface.NORMAL));
        return t;
    }

    private View card(Face f, Ink ink, boolean isLast) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(10), px(10), px(10), px(12));
        Glass g = new Glass(this, ink, 22);
        g.tint(f.key.startsWith("page_") ? 0xFF5A8CFF : 0xFF8A64E8);
        c.setBackground(g);
        Bitmap bm = FacePreviews.load(this, FacePreviews.keyFor(f.key));
        if (bm != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bm);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            c.addView(iv, new LinearLayout.LayoutParams(-1, px(118)));
        } else {
            TextView ph = text(ink.faint, 12, "sans-serif");
            ph.setText("Preview appears after you open it once");
            ph.setGravity(Gravity.CENTER);
            ph.setBackgroundColor(day ? 0x14000000 : 0x40000000);
            c.addView(ph, new LinearLayout.LayoutParams(-1, px(118)));
        }
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setOrientation(LinearLayout.HORIZONTAL);
        TextView n = text(ink.text, 16, "sans-serif-medium");
        n.setText(f.name);
        line.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
        if (isLast) {
            View dot = new View(this);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(ink.good);
            dot.setBackground(d);
            line.addView(dot, new LinearLayout.LayoutParams(px(10), px(10)));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(8);
        c.addView(line, lp);
        TextView s = text(ink.dim, 12, "sans-serif");
        s.setText(f.sub.isEmpty() ? " " : f.sub);
        c.addView(s, new LinearLayout.LayoutParams(-2, -2));
        c.setOnClickListener(v -> open(f));
        return c;
    }

    private void open(Face f) {
        prefs.edit().putString(LAST, f.key).apply();
        if (PAGE_GLASS.equals(f.key)) { startActivity(new Intent(this, GaugeFaceActivity.class)); return; }
        if (PAGE_AMBIENT.equals(f.key)) { startActivity(new Intent(this, AmbientActivity.class)); return; }
        getSharedPreferences("dash", MODE_PRIVATE).edit().putString(Catalog.vehicle().key("look"), f.key).apply();
        HomeNav.openDash(this);
    }
}
