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
 * A thin strip along the bottom holds the link state, REC, codes, MARK and the menu. The Terminal look (green
 * monospace on black, mockups/silverado-terminal.png) is the same two layouts in another dress.
 * Every Paint here is this class's own: Art.paint() hands out ONE shared Paint that Art.fit/width/centre reset, which
 * left the labels and buttons black when a paint from it was still waiting to be used.
 */
public final class SilveradoTheme implements Theme {
    private static final int BG = 0xff000000, TILE = 0xff0c1114, EDGE = 0xff1d272c, TEAL = 0xff59d6bd, WHITE = 0xffffffff,
            GREY = 0xff8b959b, DIM = 0xff566066, RED = 0xffff4336, AMBER = 0xffffb13b, GOOD = 0xff59d6bd, ROW = 0xffc9d0d4,
            LINE = 0xff222b30;

    private static final Typeface MONO_BOLD = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);

    // Terminal colours
    private static final int T_BORDER = 0xff0f5a1e, T_LABEL = 0xff5dff7a, T_VALUE = 0xff33ff66, T_UNIT = 0xff2bbf52,
            T_WARN = 0xffffd23f, T_DIM = 0xff1d6b2c, T_BAD = 0xffff5a4a;

    private final String look;
    private final boolean list, term;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG), linePaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            textPaint = new Paint(Paint.ANTI_ALIAS_FLAG), unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            measure = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Map<String, RectF> buttons = new LinkedHashMap<>();
    private Double partner;

    /** @param look SilveradoFace.GRID, LIST, TERM_GRID or TERM_LIST */
    public SilveradoTheme(String look) {
        this.look = look;
        this.list = SilveradoFace.isList(look);
        this.term = SilveradoFace.isTerminal(look);
    }

    @Override
    public String id() { return look; }

    @Override
    public String partnerOf(String paramId) { return SilveradoFace.partner(look, paramId); }

    @Override
    public void partner(Double value) { partner = value; }

    @Override
    public void drawBackground(Canvas c, float w, float h) {
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(BG);
        c.drawRect(0, 0, w, h, fillPaint);
    }

    // ---------------- paints and measuring (this class's own, never Art's shared one) ----------------

    private Paint ink(Paint p, Typeface tf, float size, int color, Paint.Align align, float spacing) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        p.setLetterSpacing(spacing);
        return p;
    }

    private float width(String s, float size, Typeface tf, float spacing) {
        ink(measure, tf, size, 0, Paint.Align.LEFT, spacing);
        return measure.measureText(s);
    }

    /** The largest size up to {@code size} at which the text is no wider than maxW, and not under {@code floor}. */
    private float fit(String s, float size, float maxW, Typeface tf, float spacing, float floor) {
        float w = width(s, size, tf, spacing);
        if (w <= maxW || w <= 0) return size;
        return Math.max(floor, size * maxW / w);
    }

    /** Baseline that centres text of this size on cy. */
    private float centre(float cy, float size, Typeface tf) {
        ink(measure, tf, size, 0, Paint.Align.LEFT, 0);
        Paint.FontMetrics m = measure.getFontMetrics();
        return cy - (m.ascent + m.descent) / 2;
    }

    private void draw(Canvas c, String s, float x, float baseline, float size, int color, Typeface tf, Paint.Align align, float spacing) {
        c.drawText(s, x, baseline, ink(textPaint, tf, size, color, align, spacing));
    }

    private Typeface face(boolean bold) { return term ? (bold ? MONO_BOLD : Typeface.MONOSPACE) : Art.SANS; }

    // ---------------- tiles and rows ----------------

    @Override
    public void drawGauge(Canvas c, GaugeSpec g, Param p, Double value, Double shown, boolean flashOn, boolean editing) {
        String id = p.id;
        boolean paired = SilveradoFace.partner(look, id) != null;
        Double second = paired ? partner : null;
        partner = null;
        if (list) row(c, g, p, value, second, paired, flashOn);
        else tile(c, g, p, value, second, paired, flashOn);
    }

    /** Terminal: amber for a reading to watch (see SilveradoFace.watch). */
    private boolean watch(Param p, Double value, Double second) {
        return term && (SilveradoFace.watch(p.id, p.unit, value) || SilveradoFace.watch(SilveradoFace.partner(look, p.id), p.unit, second));
    }

    private void tile(Canvas c, GaugeSpec g, Param p, Double value, Double second, boolean paired, boolean flash) {
        float l = g.x, t = g.y, r = g.x + g.w, b = g.y + g.h;
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(term ? BG : TILE);
        c.drawRect(l, t, r, b, fillPaint);
        boolean amber = watch(p, value, second);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(term ? (flash ? 2.5f : 1.2f) : flash ? 2.5f : 1);
        linePaint.setColor(term ? (flash ? T_WARN : T_BORDER) : flash ? RED : EDGE);
        c.drawRect(l + 0.5f, t + 0.5f, r - 0.5f, b - 0.5f, linePaint);

        float pad = Math.max(5, Math.min(12, g.h * 0.09f));
        Typeface lf = face(true), vf = face(true);
        float labelSize = term ? Math.max(14, Math.min(22, g.h * 0.16f)) : Math.max(8, Math.min(16, g.h * 0.15f));
        float spacing = term ? 0 : 0.08f;
        String name = (term ? "> " : "") + SilveradoFace.tileName(p.id, p.name);
        float fitted = fit(name, labelSize, g.w - 2 * pad, lf, spacing, term ? 11 : 6);
        draw(c, name, l + pad, t + pad + fitted * 0.9f, fitted, term ? T_LABEL : TEAL, term ? lf : Art.SANS, Paint.Align.LEFT, spacing);

        String v = SilveradoFace.tileText(p.id, value, second, paired);
        String u = value == null ? "" : SilveradoFace.unitText(p.id, p.unit);
        boolean none = value == null && (!paired || second == null);
        float room = g.w - 2 * pad, base = b - pad - g.h * 0.05f;
        Typeface tf = term ? vf : Art.SANS;
        float size = Math.min(g.h * (term ? 0.5f : 0.56f), g.w * (term ? 0.3f : 0.5f));
        float unitSize = Math.max(term ? 11 : 8, size * (term ? 0.36f : 0.32f)), gap = u.isEmpty() ? 0 : unitSize * 0.35f;
        float total = width(v, size, tf, 0) + gap + (u.isEmpty() ? 0 : width(u, unitSize, tf, 0));
        if (total > room && total > 0) {
            float k = room / total;
            size *= k;
            unitSize *= k;
            gap *= k;
        }
        int vInk = term ? (none ? T_DIM : amber || flash ? T_WARN : T_VALUE) : (flash ? RED : none ? DIM : WHITE);
        float vw = width(v, size, tf, 0);
        draw(c, v, l + pad, base, size, vInk, tf, Paint.Align.LEFT, 0);
        if (!u.isEmpty())
            draw(c, u, l + pad + vw + gap, base, unitSize, term ? (amber ? T_WARN : T_UNIT) : GREY, tf, Paint.Align.LEFT, 0);
    }

    private void row(Canvas c, GaugeSpec g, Param p, Double value, Double second, boolean paired, boolean flash) {
        float l = g.x + 6, r = g.x + g.w - 6, mid = g.y + g.h / 2;
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setColor(term ? T_BORDER : LINE);
        linePaint.setStrokeWidth(1);
        c.drawLine(g.x, g.y + g.h - 0.5f, g.x + g.w, g.y + g.h - 0.5f, linePaint);
        float size = term ? Math.max(14, Math.min(22, g.h * 0.5f)) : Math.max(9, Math.min(20, g.h * 0.5f));
        Typeface tf = term ? MONO_BOLD : Art.SANS;
        String v = SilveradoFace.rowText(p.id, value, second, paired, p.unit);
        boolean none = SilveradoFace.NONE.equals(v);
        float vw = width(v, size, tf, 0);
        float nameRoom = Math.max(10, r - l - vw - 12);
        String name = (term ? "> " : "") + SilveradoFace.rowName(p.id, p.name);
        float ns = fit(name, size, nameRoom, tf, 0, term ? 11 : 6);
        draw(c, name, l, centre(mid, ns, tf), ns, term ? T_LABEL : ROW, tf, Paint.Align.LEFT, 0);
        int vInk = term ? (none ? T_DIM : watch(p, value, second) || flash ? T_WARN : T_VALUE) : (flash ? RED : none ? DIM : WHITE);
        draw(c, v, r, centre(mid, size, tf), size, vInk, tf, Paint.Align.RIGHT, 0);
    }

    @Override
    public void drawPanel(Canvas c, float w, float h, String title, String message) {
        Typeface tf = face(true);
        draw(c, title, w / 2, h / 2 - 10, 24, term ? T_VALUE : WHITE, tf, Paint.Align.CENTER, 0);
        draw(c, message, w / 2, h / 2 + 22, 16, term ? T_UNIT : GREY, tf, Paint.Align.CENTER, 0);
    }

    // ---------------- the strip along the bottom ----------------

    private float button(Canvas c, String action, float right, float top, float h, String label, boolean strong, boolean dim) {
        Typeface tf = term ? MONO_BOLD : Art.SANS;
        float size = term ? Math.max(14, h * 0.5f) : Math.max(9, h * 0.42f);
        float spacing = term ? 0 : 0.04f;
        float w = width(label, size, tf, spacing) + h * (term ? 0.7f : 0.9f), l = right - w;
        int edge = term ? (dim ? T_DIM : strong ? T_WARN : T_VALUE) : (dim ? DIM : strong ? AMBER : GREY);
        int ink = term ? (dim ? T_DIM : strong ? T_WARN : T_VALUE) : (dim ? DIM : strong ? AMBER : WHITE);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(term ? 1.5f : 1.2f);
        linePaint.setColor(edge);
        box.set(l, top, right, top + h);
        if (term) c.drawRect(box, linePaint);
        else c.drawRoundRect(box, 5, 5, linePaint);
        draw(c, label, l + w / 2, centre(top + h / 2, size, tf), size, ink, tf, Paint.Align.CENTER, spacing);
        buttons.put(action, new RectF(l - 5, top - 8, right + 5, top + h + 8));
        return l;
    }

    static String linkText(Chrome s) {
        if (s.status == LinkService.Status.LIVE && s.detail.isEmpty()) return "● LIVE " + s.readsPerSec + "/s";
        if (s.status == LinkService.Status.LIVE) return "KEY OFF";
        if (!s.detail.isEmpty() && s.status != LinkService.Status.NO_PERMISSION) return s.detail;
        return JeepTheme.linkText(s);
    }

    /** The Terminal's prompt: "C:\TRUCK> LIVE 9/s_" while live, the plain state after the prompt otherwise. */
    private static String promptText(Chrome s) {
        if (s.status == LinkService.Status.LIVE && s.detail.isEmpty()) return "C:\\TRUCK> LIVE " + s.readsPerSec + "/s_";
        String t = linkText(s);
        return "C:\\TRUCK> " + (t.startsWith("● ") ? t.substring(2) : t) + "_";
    }

    @Override
    public void drawChrome(Canvas c, float w, float h, Chrome s) {
        buttons.clear();
        Typeface tf = term ? MONO_BOLD : Art.SANS;
        float strip = SilveradoFace.stripHeight(h), top = h - strip + 3, bh = strip - 6, x = w - 8;
        if (s.editing) {
            x = button(c, "done", x, top, bh, "DONE", true, false) - 8;
            x = button(c, "snap", x, top, bh, s.snap ? "SNAP ON" : "SNAP OFF", false, false) - 8;
            button(c, "add", x, top, bh, "+ GAUGE", false, false);
            draw(c, "Drag a tile to move it, its corner to resize, tap for its reading",
                    10, centre(top + bh / 2, 12, tf), 12, term ? T_UNIT : GREY, tf, Paint.Align.LEFT, 0);
            return;
        }
        boolean live = s.status == LinkService.Status.LIVE;
        x = button(c, "menu", x, top, bh, term ? "MENU" : "≡", false, false) - 8;
        if (term) x = button(c, "switch", x, top, bh, "LOOK", false, false) - 8;
        x = button(c, "mark", x, top, bh, "MARK", true, !live) - 8;
        if (s.music) x = button(c, "music", x, top, bh, term ? "MUSIC" : "♪", s.musicOpen, false) - 8;
        x = button(c, "codes", x, top, bh, "CODES", false, false) - 8;

        boolean good = live && s.detail.isEmpty();
        boolean bad = s.status == LinkService.Status.BUSY || s.status == LinkService.Status.NO_PERMISSION;
        int ink = term ? (good ? T_VALUE : bad ? T_BAD : T_WARN) : (good ? GOOD : bad ? RED : AMBER);
        float size = term ? Math.max(14, bh * 0.5f) : Math.max(10, bh * 0.44f), cy = top + bh / 2, left = 10;
        // REC: a dot while a drive log is being written
        String rec = "REC";
        float spacing = 0;
        float recW = width(rec, size, tf, spacing);
        String lt = term ? promptText(s) : linkText(s);
        float room = x - left - recW - size * 2.6f - 12;
        float ls = fit(lt, size, Math.max(40, room * 0.7f), tf, spacing, term ? 11 : 6);
        draw(c, lt, left, centre(cy, ls, tf), ls, ink, tf, Paint.Align.LEFT, spacing);
        float ltw = width(lt, ls, tf, spacing);
        buttons.put("status", new RectF(0, top - 8, left + ltw + 10, top + bh + 8));
        float rx = left + ltw + size * 1.4f;
        draw(c, rec, rx, centre(cy, size, tf), size, term ? (s.recording ? T_VALUE : T_DIM) : (s.recording ? WHITE : DIM), tf, Paint.Align.LEFT, spacing);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(term ? (s.recording ? T_VALUE : T_DIM) : (s.recording ? RED : DIM));
        c.drawCircle(rx + recW + size * 0.7f, cy, size * 0.3f, fillPaint);
        float nx = rx + recW + size * 2f;
        if (s.detail.isEmpty() && !s.notice.isEmpty() && x - nx > 60) {
            float ns = fit(s.notice, size, x - nx - 8, tf, spacing, term ? 11 : 6);
            draw(c, s.notice, nx, centre(cy, ns, tf), ns, term ? T_WARN : AMBER, tf, Paint.Align.LEFT, spacing);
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
