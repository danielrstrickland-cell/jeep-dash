package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The look of the glass Home: plain background, and the glass in the widgets themselves (a sheen, bright bevelled edges
 * and a colour glowing inside). Night and Day each have their own set of inks. Everything here is drawn by Canvas from
 * shaders made when a size or a colour changes; nothing animates by itself.
 */
final class HomeGlassUi {
    private HomeGlassUi() { }

    /** The inks for night (dark) or day (light). */
    static final class Ink {
        final boolean day;
        final int bg, text, dim, faint, panel, panelEdge, chip, accentText;
        final int good = 0xFF3DDC84, warn = 0xFFFFB340, bad = 0xFFFF5A4E, info = 0xFF5AC8FA;
        Ink(boolean day) {
            this.day = day;
            bg = day ? 0xFFEEF0F5 : 0xFF05060A;
            text = day ? 0xFF1B1D2A : 0xFFE6E6EE;
            dim = day ? 0xFF5D6180 : 0xFF9A9AA4;
            faint = day ? 0xFF8A8DA6 : 0xFF6E6E78;
            panel = day ? 0x8CFFFFFF : 0x0AFFFFFF;
            panelEdge = day ? 0x1E7882C8 : 0x12FFFFFF;
            chip = day ? 0x1A6E78DC : 0x17FFFFFF;
            accentText = day ? 0xFFFFFFFF : 0xFF05060A;
        }
    }

    // ---------------- the glass ----------------

    /** One widget's glass: base sheen, colour glow (where depends on the widget), edge and bevel. */
    static final class Glass extends Drawable {
        private final float radius, density;
        private final Ink ink;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG),
                edge = new Paint(Paint.ANTI_ALIAS_FLAG), bevel = new Paint(Paint.ANTI_ALIAS_FLAG), shade = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF(), inner = new RectF();
        private int tint = Color.TRANSPARENT;
        private float gx = 0.2f, gy = 0f, strength = 1f;
        boolean selected;

        Glass(Context c, Ink ink, float radiusDp) {
            this.ink = ink;
            density = c.getResources().getDisplayMetrics().density;
            radius = radiusDp * density;
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, density));
            bevel.setStyle(Paint.Style.STROKE);
            bevel.setStrokeWidth(Math.max(1, density * 1.2f));
            shade.setColor(0x00000000);
        }

        /** Where the colour glows from, as a share of the card (0..1), and how strong (1 normal). */
        void glowAt(float x, float y, float strength) { gx = x; gy = y; this.strength = strength; glow(); invalidateSelf(); }

        /** The colour inside this glass (opaque ARGB); redraws only when it really changed. */
        void tint(int color) {
            if (color == tint) return;
            tint = color;
            glow();
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect b) { shaders(); }

        /** The parts that depend on the size alone; the colour's glow is the only one made again when the colour moves. */
        private void shaders() {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            r.set(b.left + edge.getStrokeWidth() / 2, b.top + edge.getStrokeWidth() / 2, b.right - edge.getStrokeWidth() / 2, b.bottom - edge.getStrokeWidth() / 2);
            float w = b.width(), h = b.height();
            // the sheen: brighter top left, darker middle, a little light back at the bottom right
            fill.setShader(new LinearGradient(b.left, b.top, b.left + w * 0.55f, b.bottom,
                    ink.day ? new int[]{0xDDFFFFFF, 0x99FFFFFF, 0x80FFFFFF, 0xBBFFFFFF} : new int[]{0x24FFFFFF, 0x08FFFFFF, 0x05FFFFFF, 0x14FFFFFF},
                    new float[]{0, 0.32f, 0.7f, 1}, Shader.TileMode.CLAMP));
            bevel.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                    ink.day ? new int[]{0xFFFFFFFF, 0x00FFFFFF, 0x267882C8} : new int[]{0x59FFFFFF, 0x00FFFFFF, 0x14FFFFFF},
                    new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
            float in = density * 1.5f;
            inner.set(r.left + in, r.top + in, r.right - in, r.bottom - in);
            glow();
        }

        private void glow() {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            float w = b.width(), h = b.height();
            if (Color.alpha(tint) > 0) {
                int a = Math.round((ink.day ? 70 : 120) * strength);
                int c0 = (tint & 0x00FFFFFF) | (Math.min(255, a) << 24);
                float rad = Math.max(w, h) * 0.85f;
                glow.setShader(new RadialGradient(b.left + w * gx, b.top + h * gy, rad, new int[]{c0, (c0 & 0x00FFFFFF) | ((a / 3) << 24), 0},
                        new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
            } else glow.setShader(null);
        }

        @Override
        public void draw(Canvas c) {
            float in = density * 1.5f;
            c.drawRoundRect(r, radius, radius, fill);
            if (glow.getShader() != null) c.drawRoundRect(r, radius, radius, glow);
            c.drawRoundRect(inner, radius - in, radius - in, bevel);
            edge.setColor(selected ? (ink.day ? 0xFF4B5BFF : 0xCCFFFFFF) : (ink.day ? 0xF0FFFFFF : 0x2EFFFFFF));
            c.drawRoundRect(r, radius, radius, edge);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** An inner panel inside a widget (the rounded boxes holding rows). */
    static GradientDrawable panel(Context c, Ink ink, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(ink.panel);
        g.setCornerRadius(radiusDp * c.getResources().getDisplayMetrics().density);
        g.setStroke(Math.max(1, Math.round(c.getResources().getDisplayMetrics().density)), ink.panelEdge);
        return g;
    }

    static GradientDrawable fill(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusDp * c.getResources().getDisplayMetrics().density);
        return g;
    }

    // ---------------- text ----------------

    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL),
            THIN = Typeface.create("sans-serif-thin", Typeface.NORMAL),
            REG = Typeface.create("sans-serif", Typeface.NORMAL),
            MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static TextView text(Context c, CharSequence s, float sp, int color, Typeface face) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        t.setSingleLine();
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setFontFeatureSettings("tnum");
        return t;
    }

    /** A small round dot in a colour. */
    static View dot(Context c, int color, int dp) {
        View v = new View(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
        int px = Math.round(dp * c.getResources().getDisplayMetrics().density);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px, px);
        lp.gravity = Gravity.CENTER_VERTICAL;
        v.setLayoutParams(lp);
        return v;
    }

    // ---------------- the small graph ----------------

    /** Two lines over the last ten minutes (rpm and battery), each scaled to its own range. Redrawn only when set. */
    static final class Graph extends View {
        private double[][] series = new double[0][];
        private int[] colors = new int[0];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Graph(Context c) {
            super(c);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * c.getResources().getDisplayMetrics().density);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        void set(double[][] s, int[] c) {
            if (java.util.Arrays.deepEquals(s, series) && java.util.Arrays.equals(c, colors)) return;
            series = s;
            colors = c;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            int n = series.length;
            if (n == 0) return;
            float h = getHeight(), w = getWidth(), band = h / n, pad = 3 * getResources().getDisplayMetrics().density;
            for (int k = 0; k < n; k++) {
                double[] s = series[k];
                if (s == null || s.length < 2) continue;
                double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
                for (double v : s) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
                if (hi - lo < 1e-6) { hi = lo + 1; lo -= 1; }
                float top = k * band + pad, bot = (k + 1) * band - pad;
                path.reset();
                for (int i = 0; i < s.length; i++) {
                    float x = w * i / (s.length - 1), y = (float) (bot - (s[i] - lo) / (hi - lo) * (bot - top));
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                p.setColor(colors[k % colors.length]);
                c.drawPath(path, p);
            }
        }
    }

    // ---------------- an app tile icon ----------------

    /** A rounded glass square with a tile's line icon, and a red dot when it needs attention. */
    static final class AppIcon extends View {
        private final String id;
        private final Ink ink;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), box = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        boolean badge, minus, plus;

        AppIcon(Context c, String id, Ink ink) {
            super(c);
            this.id = id;
            this.ink = ink;
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, c.getResources().getDisplayMetrics().density));
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()), cx = getWidth() / 2f, cy = getHeight() / 2f, d = getResources().getDisplayMetrics().density;
            r.set(cx - s / 2 + d, cy - s / 2 + d, cx + s / 2 - d, cy + s / 2 - d);
            float rad = s * 0.27f;
            box.setColor(ink.day ? 0xA6FFFFFF : 0x0FFFFFFF);
            c.drawRoundRect(r, rad, rad, box);
            edge.setColor(ink.day ? 0x1E7882C8 : 0x14FFFFFF);
            c.drawRoundRect(r, rad, rad, edge);
            line.setColor(ink.day ? 0xFF3A3E5C : 0xFFD8D8DE);
            if (plus) {
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(2 * d);
                line.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(cx - s * 0.16f, cy, cx + s * 0.16f, cy, line);
                c.drawLine(cx, cy - s * 0.16f, cx, cy + s * 0.16f, line);
            } else {
                HomeIcons.draw(c, id, cx, cy, s * 0.44f, line);
            }
            if (minus) {
                float mx = r.left + s * 0.12f, my = r.top + s * 0.12f, mr = s * 0.13f;
                box.setColor(ink.day ? 0xFF8A8FA8 : 0xFF3A3A44);
                c.drawCircle(mx, my, mr, box);
                box.setColor(0xFFFFFFFF);
                c.drawRect(mx - mr * 0.5f, my - d, mx + mr * 0.5f, my + d, box);
            }
            if (badge) {
                box.setColor(ink.bad);
                c.drawCircle(r.right - s * 0.14f, r.top + s * 0.14f, s * 0.07f, box);
            }
        }
    }
}
