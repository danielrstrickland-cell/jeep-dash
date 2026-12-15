package com.strickland.jeepdash.theme;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;

import com.strickland.jeepdash.LinkService;
import com.strickland.jeepdash.core.LiveValues;
import com.strickland.jeepdash.core.PanelData;
import com.strickland.jeepdash.core.Panels;
import com.strickland.jeepdash.core.Param;

import java.util.Locale;

/**
 * Draws the Jeep's panel gauges (see core PanelData: the misfire strip, switch lamps, drive-trend sparkline and the
 * text gauges) inside whatever frame the look has already drawn. The look supplies a {@link Look}: its colours, lettering
 * and whether bars and lamps are solid, segmented, round or square, with or without glow. So each look draws the
 * same real data in its own style. Nothing here makes up a figure: no data, no drawing but a dash.
 */
public final class PanelPainter {
    private PanelPainter() { }

    /** Set by the dash view: where the panels are made. */
    static volatile LiveValues live;

    /** The dash view hands over the readings the panels are made in. */
    public static void use(LiveValues v) { live = v; }

    /** One look's way of drawing a panel. */
    static final class Look {
        int ink, dim, good, warn, bad, off;     // main figure colour, titles, the three levels, and an unlit lamp or empty bar
        Typeface face = Art.MONO, title = Art.COND;
        boolean segmented;                      // bars as stacked LED segments
        boolean roundLamps = true;              // lamps round (else square)
        boolean glow;                           // soft glow round lit things
        boolean filled = true;                  // sparkline filled underneath
        boolean caps = true;                    // titles in capitals
        float letterSpacing = 0.08f;
        float corner = 2;                       // bar corner radius, dp
    }

    static boolean is(Param p) { return Panels.isPanel(p.id); }

    static PanelData data(Param p) {
        LiveValues v = live;
        return v == null ? null : v.panel(p.id, LinkService.now());
    }

    private static int levelColor(Look k, PanelData d) {
        return d == null ? k.dim : d.level == PanelData.GOOD ? k.good : d.level == PanelData.WARN ? k.warn : d.level == PanelData.BAD ? k.bad : k.ink;
    }

    private static void text(Canvas c, String s, float x, float base, float size, int color, Typeface tf, Paint.Align a, float spacing, float maxW) {
        Paint p = Art.paint();
        p.setTypeface(tf);
        p.setLetterSpacing(spacing);
        p.setTextSize(size);
        float w = p.measureText(s);
        if (maxW > 0 && w > maxW && w > 0) p.setTextSize(Math.max(5, size * maxW / w));
        p.setColor(color);
        p.setTextAlign(a);
        c.drawText(s, x, base, p);
    }

    private static void glowRect(Canvas c, float l, float t, float r, float b, float rad, int color, Look k, boolean round) {
        Paint p = Art.paint();
        p.setColor(color);
        if (k.glow) p.setShadowLayer(Math.max(3, (b - t) * 0.25f), 0, 0, (color & 0x00ffffff) | 0x99000000);
        if (round) c.drawCircle((l + r) / 2, (t + b) / 2, Math.min(r - l, b - t) / 2, p);
        else c.drawRoundRect(Art.rect(l, t, r, b), rad, rad, p);
    }

    /** Draws the panel for this gauge's value into the box. */
    static void body(Canvas c, float l, float t, float r, float b, Param p, Look k, boolean editing) {
        PanelData d = data(p);
        float w = r - l, h = b - t;
        if (w < 30 || h < 24) return;
        float pad = Math.min(10, Math.min(w, h) * 0.08f);
        float tl = l + pad, tr = r - pad;
        String title = k.caps ? p.name.toUpperCase(Locale.US) : p.name;
        float ts = Math.max(7, Math.min(15, h * 0.12f));
        PanelData.Kind kind = Panels.kind(p.id);
        boolean headBeside = kind != PanelData.Kind.TEXT;
        text(c, title, tl, t + pad + ts * 0.85f, ts, k.dim, k.title, Paint.Align.LEFT, k.letterSpacing, (tr - tl) * (headBeside ? 0.58f : 1f));
        float top = t + pad + ts * 1.5f;
        if (d == null) {
            float size = Art.fit("—", Math.min(h * 0.4f, 60), w, k.face);
            text(c, "—", (l + r) / 2, Art.centre((top + b) / 2, size, k.face), size, k.dim, k.face, Paint.Align.CENTER, 0, 0);
            return;
        }
        int lc = levelColor(k, d);
        if (headBeside && !d.head.isEmpty())
            text(c, d.head, tr, t + pad + ts * 0.9f, ts * 1.15f, lc, k.face, Paint.Align.RIGHT, 0, (tr - tl) * 0.4f);
        switch (d.kind) {
            case STRIP: strip(c, tl, top, tr, b - pad, d, k); break;
            case LAMPS: lamps(c, tl, top, tr, b - pad, d, k); break;
            case TREND: trend(c, tl, top, tr, b - pad, d, k); break;
            case HEAT: heat(c, tl, top, tr, b - pad, d, k); break;
            default: words(c, tl, top, tr, b - pad, d, k, lc); break;
        }
    }

    private static void words(Canvas c, float l, float t, float r, float b, PanelData d, Look k, int lc) {
        float room = b - t, w = r - l;
        int n = d.lines.size();
        float headSize = Art.fit(d.head, Math.min(room * (n == 0 ? 0.7f : 0.38f), 64), w, k.face);
        text(c, d.head, l, t + headSize * 0.92f, headSize, lc, k.face, Paint.Align.LEFT, 0, w);
        float y = t + headSize * 1.25f;
        float line = Math.max(8, Math.min(16, (b - y) / Math.max(1, Math.min(n, 7)) * 0.9f));
        for (int i = 0; i < n && y + line <= b + 1; i++) {
            y += line;
            text(c, d.lines.get(i), l, y - line * 0.2f, line * 0.9f, k.ink, k.face == Art.MONO ? Art.MONO : k.title, Paint.Align.LEFT, 0, w);
        }
    }

    private static void strip(Canvas c, float l, float t, float r, float b, PanelData d, Look k) {
        int n = d.series.length;
        float label = Math.max(7, Math.min(13, (b - t) * 0.16f));
        float slot = (r - l) / n, bw = slot * 0.62f, floor = b - label * 1.5f, h = floor - t;
        if (h < 8) return;
        for (int i = 0; i < n; i++) {
            float x = l + i * slot + (slot - bw) / 2;
            double v = d.series[i];
            boolean none = Double.isNaN(v);
            int color = none ? k.off : v <= 0 ? k.good : v >= 4 ? k.bad : k.warn;
            if (k.segmented) {
                int segs = 7;
                float sh = h / segs, gap = Math.max(1, sh * 0.2f);
                for (int s = 0; s < segs; s++) {
                    boolean on = !none && v >= s + 1;
                    float y1 = floor - s * sh, y0 = y1 - sh + gap;
                    int sc = on ? (s >= 3 ? k.bad : s >= 1 ? k.warn : k.good) : k.off;
                    if (on) glowRect(c, x, y0, x + bw, y1, k.corner, sc, k, false);
                    else {
                        Paint p = Art.paint();
                        p.setColor(sc);
                        p.setAlpha(110);
                        c.drawRoundRect(Art.rect(x, y0, x + bw, y1), k.corner, k.corner, p);
                    }
                }
                if (!none && v <= 0) glowRect(c, x, floor - Math.max(2, gap * 1.5f), x + bw, floor, k.corner, k.good, k, false);
            } else {
                Paint p = Art.paint();
                p.setColor(k.off);
                p.setAlpha(90);
                c.drawRoundRect(Art.rect(x, t, x + bw, floor), k.corner, k.corner, p);
                float bh = none ? 0 : v <= 0 ? Math.max(2, h * 0.04f) : (float) Math.min(1, v / d.full) * h;
                bh = none ? 0 : Math.max(bh, h * 0.1f * (v > 0 ? 1 : 0));
                if (!none) glowRect(c, x, floor - bh, x + bw, floor, k.corner, color, k, false);
            }
            text(c, d.labels[i], x + bw / 2, b - label * 0.3f, label, none ? k.dim : k.ink, k.title, Paint.Align.CENTER, 0, slot);
        }
    }

    private static void lamps(Canvas c, float l, float t, float r, float b, PanelData d, Look k) {
        int n = d.lit.length;
        StringBuilder names = new StringBuilder();
        for (String lab : d.labels) {
            int sp = lab.indexOf(' ');
            if (sp > 0) names.append(names.length() == 0 ? "" : "  ").append("bit ").append(lab, 0, sp).append(" = ").append(lab.substring(sp + 1));
        }
        float label = Math.max(7, Math.min(13, (b - t) * 0.2f));
        float cap = names.length() > 0 && b - t > label * 5 ? label * 1.3f : 0;
        if (cap > 0) text(c, names.toString(), l, b - label * 0.1f, label * 0.9f, k.dim, k.title, Paint.Align.LEFT, 0, r - l);
        b -= cap;
        float slot = (r - l) / n;
        float size = Math.max(6, Math.min(slot * 0.62f, (b - t) - label * 2.6f));
        float cy = t + (b - t - label * 1.6f) / 2;
        for (int i = 0; i < n; i++) {
            float cx = l + (i + 0.5f) * slot;
            if (d.lit[i]) glowRect(c, cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, k.corner + 2, k.ink, k, k.roundLamps);
            else {
                Paint p = Art.paint();
                p.setColor(k.off);
                if (k.roundLamps) c.drawCircle(cx, cy, size / 2, p);
                else c.drawRoundRect(Art.rect(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2), k.corner + 2, k.corner + 2, p);
            }
            String lab = d.labels[i];
            int sp = lab.indexOf(' ');
            text(c, sp > 0 ? lab.substring(0, sp) : lab, cx, b - label * 0.1f, label, d.lit[i] ? k.ink : k.dim, k.title, Paint.Align.CENTER, 0, slot);
        }
    }

    /**
     * The learned trim map: one square per fuel cell, coloured by its average trim (the look's good, worth-a-look and bad
     * colours, stronger the further out), numbered by cell, the cell in use now picked out with a ring and glow.
     */
    private static void heat(Canvas c, float l, float t, float r, float b, PanelData d, Look k) {
        int n = d.series.length;
        float w = r - l, h = b - t;
        if (n == 0 || w < 12 || h < 12) return;
        int cols = 1;
        float best = 0;
        for (int cc = 1; cc <= n; cc++) {
            float s = Math.min(w / cc, h / ((n + cc - 1) / cc));
            if (s > best) { best = s; cols = cc; }
        }
        int rows = (n + cols - 1) / cols;
        float gap = Math.max(1, best * 0.1f), side = best - gap;
        float x0 = l + (w - cols * best) / 2 + gap / 2, y0 = t + (h - rows * best) / 2 + gap / 2;
        for (int i = 0; i < n; i++) {
            float x = x0 + (i % cols) * best, y = y0 + (i / cols) * best;
            double v = d.series[i];
            boolean none = Double.isNaN(v);
            int lv = i < d.levels.length ? d.levels[i] : PanelData.PLAIN;
            int color = none ? k.off : lv == PanelData.GOOD ? k.good : lv == PanelData.WARN ? k.warn : lv == PanelData.BAD ? k.bad : k.ink;
            Paint p = Art.paint();
            p.setColor(color);
            p.setAlpha(none ? 90 : (int) (95 + 160 * Math.min(1, Math.abs(v) / d.full)));
            c.drawRoundRect(Art.rect(x, y, x + side, y + side), k.corner, k.corner, p);
            boolean now = i == d.mark;
            if (now) {
                Paint ring = Art.paint();
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(Math.max(2, side * 0.08f));
                ring.setColor(k.ink);
                if (k.glow) ring.setShadowLayer(Math.max(3, side * 0.2f), 0, 0, (k.ink & 0x00ffffff) | 0xaa000000);
                c.drawRoundRect(Art.rect(x, y, x + side, y + side), k.corner, k.corner, ring);
            }
            float num = Math.max(6, Math.min(13, side * 0.3f));
            boolean room = side >= num * 3.2f && !none;
            text(c, d.labels[i], x + side / 2, room ? y + side * 0.38f : y + side / 2 + num * 0.35f, num, now ? k.ink : k.dim, k.title, Paint.Align.CENTER, 0, side * 0.9f);
            if (room) text(c, String.format(Locale.US, "%+.0f", v), x + side / 2, y + side * 0.78f, Math.max(6, num * 1.1f), k.ink, k.face, Paint.Align.CENTER, 0, side * 0.9f);
        }
    }

    private static void trend(Canvas c, float l, float t, float r, float b, PanelData d, Look k) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (double v : d.series) if (!Double.isNaN(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (lo > hi) return;
        if (hi - lo < d.minSpan) { double mid = (hi + lo) / 2; lo = mid - d.minSpan / 2; hi = mid + d.minSpan / 2; }
        float label = Math.max(7, Math.min(12, (b - t) * 0.16f));
        float left = l + label * 3.2f, bot = b - label * 0.2f, top = t + label * 0.3f;
        int n = d.series.length;
        float step = n <= 1 ? 0 : (r - left - 4) / (n - 1);
        text(c, String.format(Locale.US, d.fmt, hi), l, top + label * 0.8f, label, k.dim, k.title, Paint.Align.LEFT, 0, label * 3);
        text(c, String.format(Locale.US, d.fmt, lo), l, bot, label, k.dim, k.title, Paint.Align.LEFT, 0, label * 3);
        Paint g = Art.paint();
        g.setColor(k.off);
        g.setStyle(Paint.Style.STROKE);
        g.setStrokeWidth(1);
        c.drawLine(left, bot, r, bot, g);
        c.drawLine(left, top, r, top, g);
        Path line = new Path(), fill = new Path();
        boolean open = false;
        float lastX = 0, lastY = 0;
        for (int i = 0; i < n; i++) {
            double v = d.series[i];
            if (Double.isNaN(v)) { open = false; continue; }
            float x = left + 2 + i * step, y = (float) (bot - (v - lo) / (hi - lo) * (bot - top));
            if (!open) {
                line.moveTo(x, y);
                fill.moveTo(x, bot);
                fill.lineTo(x, y);
                open = true;
            } else {
                line.lineTo(x, y);
                fill.lineTo(x, y);
            }
            lastX = x;
            lastY = y;
            boolean nextBreak = i + 1 >= n || Double.isNaN(d.series[i + 1]);
            if (nextBreak) { fill.lineTo(x, bot); fill.close(); open = false; }
        }
        if (k.filled) {
            Paint f = Art.paint();
            f.setShader(new LinearGradient(0, top, 0, bot, (k.ink & 0x00ffffff) | 0x55000000, (k.ink & 0x00ffffff) | 0x08000000, Shader.TileMode.CLAMP));
            c.drawPath(fill, f);
        }
        Paint p = Art.paint();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, (b - t) * 0.025f));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(k.ink);
        if (k.glow) p.setShadowLayer(4, 0, 0, (k.ink & 0x00ffffff) | 0x99000000);
        c.drawPath(line, p);
        Paint dot = Art.paint();
        dot.setColor(k.ink);
        float rad = Math.max(2, (b - t) * 0.035f);
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(d.series[i])) continue;
            float x = left + 2 + i * step, y = (float) (bot - (d.series[i] - lo) / (hi - lo) * (bot - top));
            c.drawCircle(x, y, i == n - 1 || Double.isNaN(d.series[Math.min(n - 1, i + 1)]) && i == n - 1 ? rad * 1.7f : rad, dot);
        }
    }
}
