package com.strickland.jeepdash.theme;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.strickland.jeepdash.LinkService;
import com.strickland.jeepdash.core.GaugeSpec;
import com.strickland.jeepdash.core.Param;
import com.strickland.jeepdash.core.SilveradoFace;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Silverado's two plain looks (see {@link SilveradoFace} and mockups/silverado-dash-v2.png): the Grid, big-number
 * tiles with the name in small teal caps top left, the figure large and white and the unit small and grey; and the
 * List, a name and a value per row. Flat rectangles and text only: nothing here costs the graphics chip anything.
 * A thin strip along the bottom holds the link state, REC, codes, MARK and the menu.
 */
public final class SilveradoTheme implements Theme {
    private static final int BG = 0xff000000, TILE = 0xff0c1114, EDGE = 0xff1d272c, TEAL = 0xff59d6bd, WHITE = 0xffffffff,
            GREY = 0xff8b959b, DIM = 0xff566066, RED = 0xffff4336, AMBER = 0xffffb13b, GOOD = 0xff59d6bd, ROW = 0xffc9d0d4,
            LINE = 0xff222b30;

    private final String look;
    private final boolean list;
    private final Map<String, RectF> buttons = new LinkedHashMap<>();
    private Double partner;

    /** @param look SilveradoFace.GRID or SilveradoFace.LIST */
    public SilveradoTheme(String look) {
        this.look = look;
        this.list = SilveradoFace.LIST.equals(look);
    }

    @Override
    public String id() { return look; }

    @Override
    public String partnerOf(String paramId) { return SilveradoFace.partner(look, paramId); }

    @Override
    public void partner(Double value) { partner = value; }

    @Override
    public void drawBackground(Canvas c, float w, float h) {
        Paint p = Art.paint();
        p.setColor(BG);
        c.drawRect(0, 0, w, h, p);
    }

    // ---------------- tiles and rows ----------------

    private static Paint text(Typeface tf, float size, int color, Paint.Align align, float spacing) {
        Paint p = Art.paint();
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        p.setLetterSpacing(spacing);
        return p;
    }

    @Override
    public void drawGauge(Canvas c, GaugeSpec g, Param p, Double value, Double shown, boolean flashOn, boolean editing) {
        String id = p.id;
        boolean paired = SilveradoFace.partner(look, id) != null;
        Double second = paired ? partner : null;
        partner = null;
        if (list) row(c, g, p, value, second, paired, flashOn);
        else tile(c, g, p, value, second, paired, flashOn);
    }

    private void tile(Canvas c, GaugeSpec g, Param p, Double value, Double second, boolean paired, boolean flash) {
        float l = g.x, t = g.y, r = g.x + g.w, b = g.y + g.h;
        Paint bg = Art.paint();
        bg.setColor(TILE);
        c.drawRect(l, t, r, b, bg);
        Paint edge = Art.paint();
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(flash ? 2.5f : 1);
        edge.setColor(flash ? RED : EDGE);
        c.drawRect(l + 0.5f, t + 0.5f, r - 0.5f, b - 0.5f, edge);

        float pad = Math.max(5, Math.min(12, g.h * 0.09f));
        float labelSize = Math.max(8, Math.min(16, g.h * 0.15f));
        String name = SilveradoFace.tileName(p.id, p.name);
        Paint lp = text(Art.SANS, labelSize, TEAL, Paint.Align.LEFT, 0.08f);
        float fitted = Art.fit(name, labelSize, g.w - 2 * pad, Art.SANS);
        lp.setTextSize(fitted);
        c.drawText(name, l + pad, t + pad + fitted * 0.9f, lp);

        String v = SilveradoFace.tileText(p.id, value, second, paired);
        String u = value == null ? "" : SilveradoFace.unitText(p.id, p.unit);
        boolean none = value == null && (!paired || second == null);
        float room = g.w - 2 * pad, base = b - pad - g.h * 0.05f;
        float size = Math.min(g.h * 0.56f, g.w * 0.5f);
        float unitSize = Math.max(8, size * 0.32f), gap = u.isEmpty() ? 0 : unitSize * 0.35f;
        float total = Art.width(v, size, Art.SANS) + gap + (u.isEmpty() ? 0 : Art.width(u, unitSize, Art.SANS));
        if (total > room && total > 0) {
            float k = room / total;
            size *= k;
            unitSize *= k;
            gap *= k;
        }
        Paint vp = text(Art.SANS, size, flash ? RED : none ? DIM : WHITE, Paint.Align.LEFT, 0);
        c.drawText(v, l + pad, base, vp);
        if (!u.isEmpty()) {
            float vw = vp.measureText(v);
            Paint up = text(Art.SANS, unitSize, GREY, Paint.Align.LEFT, 0);
            c.drawText(u, l + pad + vw + gap, base, up);
        }
    }

    private void row(Canvas c, GaugeSpec g, Param p, Double value, Double second, boolean paired, boolean flash) {
        float l = g.x + 6, r = g.x + g.w - 6, mid = g.y + g.h / 2;
        Paint line = Art.paint();
        line.setColor(LINE);
        line.setStrokeWidth(1);
        c.drawLine(g.x, g.y + g.h - 0.5f, g.x + g.w, g.y + g.h - 0.5f, line);
        float size = Math.max(9, Math.min(20, g.h * 0.5f));
        String v = SilveradoFace.rowText(p.id, value, second, paired, p.unit);
        boolean none = SilveradoFace.NONE.equals(v);
        float vw = Art.width(v, size, Art.SANS);
        float nameRoom = Math.max(10, r - l - vw - 12);
        String name = SilveradoFace.rowName(p.id, p.name);
        float ns = Art.fit(name, size, nameRoom, Art.SANS);
        Paint np = text(Art.SANS, ns, ROW, Paint.Align.LEFT, 0);
        c.drawText(name, l, Art.centre(mid, ns, Art.SANS), np);
        Paint vp = text(Art.SANS, size, flash ? RED : none ? DIM : WHITE, Paint.Align.RIGHT, 0);
        c.drawText(v, r, Art.centre(mid, size, Art.SANS), vp);
    }

    @Override
    public void drawPanel(Canvas c, float w, float h, String title, String message) {
        Art.text(c, title, w / 2, h / 2 - 10, 24, WHITE, Art.SANS, Paint.Align.CENTER);
        Art.text(c, message, w / 2, h / 2 + 22, 16, GREY, Art.SANS, Paint.Align.CENTER);
    }

    // ---------------- the strip along the bottom ----------------

    private float button(Canvas c, String action, float right, float top, float h, String label, boolean strong, boolean dim) {
        float size = Math.max(9, h * 0.42f);
        float w = Art.width(label, size, Art.SANS) + h * 0.9f, l = right - w;
        Paint p = Art.paint();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f);
        p.setColor(dim ? DIM : strong ? AMBER : GREY);
        c.drawRoundRect(Art.rect(l, top, right, top + h), 5, 5, p);
        Paint tp = text(Art.SANS, size, dim ? DIM : strong ? AMBER : WHITE, Paint.Align.CENTER, 0.04f);
        c.drawText(label, l + w / 2, Art.centre(top + h / 2, size, Art.SANS), tp);
        buttons.put(action, new RectF(l - 5, top - 8, right + 5, top + h + 8));
        return l;
    }

    static String linkText(Chrome s) {
        if (s.status == LinkService.Status.LIVE && s.detail.isEmpty()) return "● LIVE " + s.readsPerSec + "/s";
        if (s.status == LinkService.Status.LIVE) return "KEY OFF";
        if (!s.detail.isEmpty() && s.status != LinkService.Status.NO_PERMISSION) return s.detail;
        return JeepTheme.linkText(s);
    }

    @Override
    public void drawChrome(Canvas c, float w, float h, Chrome s) {
        buttons.clear();
        float strip = SilveradoFace.stripHeight(h), top = h - strip + 3, bh = strip - 6, x = w - 8;
        if (s.editing) {
            x = button(c, "done", x, top, bh, "DONE", true, false) - 8;
            x = button(c, "snap", x, top, bh, s.snap ? "SNAP ON" : "SNAP OFF", false, false) - 8;
            button(c, "add", x, top, bh, "+ GAUGE", false, false);
            Art.text(c, "Drag a tile to move it, its corner to resize, tap for its reading",
                    10, Art.centre(top + bh / 2, 12, Art.SANS), 12, GREY, Art.SANS, Paint.Align.LEFT);
            return;
        }
        boolean live = s.status == LinkService.Status.LIVE;
        x = button(c, "menu", x, top, bh, "≡", false, false) - 8;
        float keep = bh;
        x = button(c, "mark", x, top, keep, "MARK", true, !live) - 8;
        if (s.music) x = button(c, "music", x, top, bh, "♪", s.musicOpen, false) - 8;
        x = button(c, "codes", x, top, bh, "CODES", false, false) - 8;

        boolean good = live && s.detail.isEmpty();
        boolean bad = s.status == LinkService.Status.BUSY || s.status == LinkService.Status.NO_PERMISSION;
        int ink = good ? GOOD : bad ? RED : AMBER;
        float size = Math.max(10, bh * 0.44f), cy = top + bh / 2, left = 10;
        // REC: a red dot while a drive log is being written
        String rec = "REC";
        float recW = Art.width(rec, size, Art.SANS);
        String lt = linkText(s);
        float room = x - left - recW - size * 2.6f - 12;
        float ls = Art.fit(lt, size, Math.max(40, room * 0.7f), Art.SANS);
        Art.text(c, lt, left, Art.centre(cy, ls, Art.SANS), ls, ink, Art.SANS, Paint.Align.LEFT);
        buttons.put("status", new RectF(0, top - 8, left + Art.width(lt, ls, Art.SANS) + 10, top + bh + 8));
        float rx = left + Art.width(lt, ls, Art.SANS) + size * 1.4f;
        Art.text(c, rec, rx, Art.centre(cy, size, Art.SANS), size, s.recording ? WHITE : DIM, Art.SANS, Paint.Align.LEFT);
        Paint dot = Art.paint();
        dot.setColor(s.recording ? RED : DIM);
        c.drawCircle(rx + recW + size * 0.7f, cy, size * 0.3f, dot);
        float nx = rx + recW + size * 2f;
        if (s.detail.isEmpty() && !s.notice.isEmpty() && x - nx > 60) {
            float ns = Art.fit(s.notice, size, x - nx - 8, Art.SANS);
            Art.text(c, s.notice, nx, Art.centre(cy, ns, Art.SANS), ns, AMBER, Art.SANS, Paint.Align.LEFT);
            buttons.put("notice", new RectF(nx - 4, top - 8, x, top + bh + 8));
        }
    }

    @Override
    public RectF buttonRect(String action) { return buttons.get(action); }

    @Override
    public String hit(float x, float y) {
        for (Map.Entry<String, RectF> e : buttons.entrySet())
            if (e.getValue().contains(x, y)) return e.getKey();
        return null;
    }
}
