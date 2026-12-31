package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import com.strickland.jeepdash.HomeGlassUi.Glass;
import com.strickland.jeepdash.HomeGlassUi.Ink;
import com.strickland.jeepdash.core.DriveWatch;
import com.strickland.jeepdash.core.DriveWatch.Level;

import java.util.List;
import java.util.Locale;

/**
 * Draws the drive watch (see {@link DriveWatchActivity}): a status banner, then six glass rows, each with its value, a line of words,
 * the 5.9's normal band as a bar with its two numbers, and a white marker where the reading is now. Sizes come from the view's
 * own size (one unit = 1/1280 of the width or 1/680 of the height, whichever is smaller), so it fills a tablet or a phone alike.
 * Drawn by hand and only when {@link #set} is called with something new.
 */
final class DriveWatchView extends View {
    private final Ink ink;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Glass banner, rowGlass[] = new Glass[DriveWatch.ROWS.length];
    private final Rect tmp = new Rect();
    private List<DriveWatch.Row> rows;
    private Level overall = Level.NO_DATA;
    private String bannerText = "", footer = "";
    private boolean live;
    private Shader field;
    private int fieldColor;

    DriveWatchView(Context c, Ink ink) {
        super(c);
        this.ink = ink;
        banner = new Glass(c, ink, 22);
        for (int i = 0; i < rowGlass.length; i++) rowGlass[i] = new Glass(c, ink, 18);
    }

    void set(List<DriveWatch.Row> rows, Level overall, String bannerText, String footer, boolean live) {
        this.rows = rows; this.overall = overall; this.bannerText = bannerText; this.footer = footer; this.live = live;
        invalidate();
    }

    private int color(Level l) {
        switch (l) {
            case ALERT: return ink.bad;
            case WARN: return ink.warn;
            case OK: return ink.good;
            default: return ink.faint;
        }
    }

    /** Draws t at the size, shrunk until it fits maxW. */
    private void text(Canvas c, String t, float x, float y, float size, float maxW, int col, boolean medium, Paint.Align a) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        p.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        p.setTextAlign(a);
        p.setTextSize(size);
        float w = p.measureText(t);
        if (w > maxW && maxW > 0) p.setTextSize(size * maxW / w);
        c.drawText(t, x, y, p);
    }

    private static String num(String id, double v) {
        switch (id) {
            case DriveWatch.TRIM: return String.format(Locale.US, "%+.0f", v);
            case DriveWatch.SPARK: return String.format(Locale.US, "%.0f°", v);
            case DriveWatch.VOLTS: return String.format(Locale.US, "%.1f", v);
            default: return String.format(Locale.US, "%.0f", v);
        }
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        c.drawColor(ink.bg);
        if (rows == null || w <= 0) return;
        float u = Math.min(w / 1280f, h / 680f);
        Level top = live ? overall : Level.NO_DATA;
        int sc = color(top);
        if (field == null || fieldColor != sc) {
            fieldColor = sc;
            field = new RadialGradient(w * 0.5f, h * 1.0f, Math.max(w, h) * 0.7f, (sc & 0xFFFFFF) | (ink.day ? 0x30000000 : 0x38000000), sc & 0xFFFFFF, Shader.TileMode.CLAMP);
        }
        p.setShader(field);
        p.setStyle(Paint.Style.FILL);
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);

        float pad = 24 * u, gap = 10 * u;
        float bannerH = 92 * u, footH = 30 * u;
        // banner
        banner.tint(top == Level.OK || top == Level.NO_DATA ? (top == Level.OK ? ink.good : 0) : sc);
        banner.setBounds(Math.round(pad), Math.round(pad), Math.round(w - pad), Math.round(pad + bannerH));
        banner.draw(c);
        if (top == Level.WARN || top == Level.ALERT) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * u); p.setColor(sc);
            r.set(pad, pad, w - pad, pad + bannerH);
            c.drawRoundRect(r, 22 * u, 22 * u, p);
        }
        float bcy = pad + bannerH / 2;
        p.setStyle(Paint.Style.FILL); p.setColor(sc);
        c.drawCircle(pad + 36 * u, bcy, 13 * u, p);
        String label = !live ? "No engine link" : bannerText;
        text(c, label, pad + 68 * u, bcy + 12 * u, 38 * u, w - 2 * pad - 100 * u, ink.text, true, Paint.Align.LEFT);

        // rows
        float rowsTop = pad + bannerH + gap;
        float rowsBottom = h - pad - (live ? footH : 0);
        float rh = (rowsBottom - rowsTop - gap * (rows.size() - 1)) / rows.size();
        for (int i = 0; i < rows.size(); i++) {
            DriveWatch.Row row = rows.get(i);
            Level l = live ? row.level : Level.NO_DATA;
            boolean none = l == Level.NO_DATA;
            int col = color(l);
            float y0 = rowsTop + i * (rh + gap);
            Glass g = rowGlass[i];
            g.tint(l == Level.WARN || l == Level.ALERT ? col : 0);
            g.setBounds(Math.round(pad), Math.round(y0), Math.round(w - pad), Math.round(y0 + rh));
            g.draw(c);
            float rw = w - 2 * pad, x0 = pad;
            float cy = y0 + rh / 2;
            if (l == Level.WARN || l == Level.ALERT) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * u); p.setColor(col);
                r.set(x0, y0, x0 + rw, y0 + rh);
                c.drawRoundRect(r, 18 * u, 18 * u, p);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(col);
            c.drawCircle(x0 + 28 * u, cy, 9 * u, p);
            text(c, row.label, x0 + 52 * u, cy + 9 * u, 28 * u, rw * 0.19f - 52 * u, ink.text, true, Paint.Align.LEFT);
            float vx = x0 + rw * 0.215f, vw = rw * 0.21f;
            if (none) text(c, "No reading", vx, cy + 12 * u, 34 * u, vw, ink.dim, false, Paint.Align.LEFT);
            else text(c, row.value, vx, cy + 19 * u, 58 * u, vw, ink.text, false, Paint.Align.LEFT);
            float bx0 = x0 + rw * 0.46f, bx1 = x0 + rw - 28 * u, bw = bx1 - bx0;
            String detail = row.detail;
            int dc = l == Level.WARN ? ink.warn : l == Level.ALERT ? ink.bad : ink.dim;
            text(c, detail, bx0, y0 + rh * 0.33f, 20 * u, bw, dc, false, Paint.Align.LEFT);
            if (!none && !row.worst.isEmpty()) text(c, row.worst, bx1, y0 + rh * 0.88f, 18 * u, bw * 0.3f, ink.dim, false, Paint.Align.RIGHT);
            drawBar(c, row, bx0, bx1, y0 + rh * 0.56f, u, none);
            double[] b = DriveWatch.band(row.id);
            float a = (float) (bx0 + (b[2] - b[0]) / (b[1] - b[0]) * bw), z = (float) (bx0 + (b[3] - b[0]) / (b[1] - b[0]) * bw);
            float ny = y0 + rh * 0.88f;
            text(c, num(row.id, b[2]), a, ny, 18 * u, 80 * u, ink.faint, false, Paint.Align.CENTER);
            text(c, num(row.id, b[3]), z, ny, 18 * u, 80 * u, ink.faint, false, Paint.Align.CENTER);
        }
        if (live) text(c, footer, w / 2, h - pad + 4 * u, 20 * u, w - 2 * pad, ink.faint, false, Paint.Align.CENTER);
    }

    private void drawBar(Canvas c, DriveWatch.Row row, float x0, float x1, float y, float u, boolean none) {
        double[] b = DriveWatch.band(row.id);
        float bw = x1 - x0, th = 14 * u;
        p.setStyle(Paint.Style.FILL);
        p.setColor(ink.chip);
        r.set(x0, y - th / 2, x1, y + th / 2);
        c.drawRoundRect(r, th / 2, th / 2, p);
        float a = (float) (x0 + (b[2] - b[0]) / (b[1] - b[0]) * bw), z = (float) (x0 + (b[3] - b[0]) / (b[1] - b[0]) * bw);
        p.setColor((ink.good & 0xFFFFFF) | (ink.day ? 0xAA000000 : 0x99000000));
        r.set(a, y - th / 2, z, y + th / 2);
        c.drawRoundRect(r, th / 2, th / 2, p);
        if (!none && row.number != null) {
            double f = Math.max(0, Math.min(1, (row.number - b[0]) / (b[1] - b[0])));
            float x = (float) (x0 + f * bw);
            r.set(x - 5 * u, y - 19 * u, x + 5 * u, y + 19 * u);
            p.setColor(ink.day ? 0xFFFFFFFF : 0xFF05060A);
            c.drawRoundRect(r, 5 * u, 5 * u, p);
            r.inset(2 * u, 2 * u);
            p.setColor(ink.text);
            c.drawRoundRect(r, 3 * u, 3 * u, p);
        }
    }
}
