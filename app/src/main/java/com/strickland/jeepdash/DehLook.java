package com.strickland.jeepdash;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import com.strickland.jeepdash.core.VizTune;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.Calendar;
import java.util.Random;

/**
 * An early-2000s head-unit display, filling the screen: an organic-EL dot panel 256 dots across, showing full,
 * shaded pictures in four tones with ordered dithering, like the panels of that era, and a column of stacked
 * level bars with LOUD and S/W on the right. Displays, picked in the tune menu: a swimmer with dolphins, a
 * sports car down the road, a big clock with a spinning globe, twin needle VU meters, a shaded cube over a grid,
 * engine pistons that run with the rpm, and Clips: .lkd animations the user imports. Everything else is drawn
 * here, original. Plain drawing, light on the processor.
 */
final class DehLook implements VizPainter.Extra {
    private static final int W = 256;
    private static final int OEL = 0xFF22B4FF, HOT = 0xFFE4F8FF;
    private static final int[] P9000 = {0xFF3A7BFF, 0xFF39FF8A, 0xFFFFD84A, 0xFFFF9A2E};
    private static final int RACE = 1, CLOCK = 2, VU = 3, CUBE = 4, PISTON = 5, CLIPS = 6;
    private static final int[] TONE = {0, 96, 176, 255};
    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};
    private static final float[] SIN = new float[1024];

    static {
        for (int i = 0; i < SIN.length; i++) SIN[i] = (float) Math.sin(i * 2 * Math.PI / SIN.length);
    }

    private static float sn(float x) { return SIN[(int) (x * (1024 / (2 * Math.PI))) & 1023]; }

    private final File clipDir;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);     // replaces what is under it: dark shapes
    private final Paint out = new Paint();
    private final Path path = new Path();
    private final Random rnd = new Random(7);
    private final Matrix m = new Matrix();
    private final RectF dst = new RectF(), tmp = new RectF();

    private int H, cell, lastW, lastH, pw, top;
    private Bitmap dots, hot, halo, grain, tile;
    private Canvas dc, hc;
    private ByteBuffer buf, hotBuf;
    private byte[] px, hx;
    private BitmapShader mask;

    DehLook(File clipDir) {
        this.clipDir = clipDir;
        solid.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC));
        for (int i = 0; i < 3; i++) dx[i] = 200 * (0.1f + 0.35f * i);
    }

    @Override
    public void draw(Canvas c, int w, int h, float dt, float seconds, VizPainter p) {
        int look = VizTune.DOLPHINS;
        dt = Math.min(dt, 0.1f);
        setup(w, h);
        int mode = Math.round(p.tune.get(look, "mode"));
        boolean side = p.tune.on(look, "side") && mode != CLIPS;
        boolean text = p.tune.on(look, "text") && mode != CLIPS;
        pw = side ? W - 52 : W;
        top = text ? 10 : 0;
        p.clipsNote = clipCount() > 0 ? clipCount() + " loaded" : "›";

        dots.eraseColor(0);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        boolean dither = true;
        int saved = dc.save();
        dc.clipRect(0, top, pw, H);
        switch (mode) {
            case RACE: race(dt, p); break;
            case CLOCK: clock(dt, p); break;
            case VU: vu(dt, p); break;
            case CUBE: cube(dt, p); break;
            case PISTON: piston(dt, p); break;
            case CLIPS: dither = !clips(dt, p); break;
            default: dolphins(dt, seconds, p);
        }
        dc.restoreToCount(saved);
        paint.setShader(null);
        if (side) column(dt, p);
        if (text) textLine(seconds, p);
        finish(dither, !dither);
        present(c, w, h, p);
    }

    // ---- panel ----

    private void setup(int w, int h) {
        if (dots != null && w == lastW && h == lastH) return;
        lastW = w;
        lastH = h;
        cell = Math.max(2, w / W);
        H = Math.max(64, h / cell);
        dots = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
        dc = new Canvas(dots);
        hot = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
        buf = ByteBuffer.allocate(dots.getRowBytes() * H);
        hotBuf = ByteBuffer.allocate(hot.getRowBytes() * H);
        px = buf.array();
        hx = hotBuf.array();
        halo = Bitmap.createBitmap(W / 3, Math.max(1, H / 3), Bitmap.Config.ALPHA_8);
        hc = new Canvas(halo);
        grain = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Random g = new Random(11);
        int[] gp = new int[W * H];
        for (int i = 0; i < gp.length; i++) gp[i] = g.nextInt(14) << 24;
        grain.setPixels(gp, 0, W, 0, 0, W, H);
        tile = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888);
        Canvas t = new Canvas(tile);
        t.drawColor(0xFF000000);
        Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
        hole.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        float gap = Math.max(1, cell * 0.18f);
        t.drawRect(gap / 2, gap / 2, cell - gap / 2, cell - gap / 2, hole);
        mask = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
    }

    /** Four tones with ordered dithering, as the panel shows them; the brightest tone also goes on the hot layer. */
    private void finish(boolean dither, boolean keepHot) {
        buf.rewind();
        dots.copyPixelsToBuffer(buf);
        int stride = dots.getRowBytes();
        if (dither)
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    int i = y * stride + x, v = px[i] & 0xFF;
                    int level = (v * 3 + BAYER[(y & 3) * 4 + (x & 3)] * 16) / 255;
                    if (level > 3) level = 3;
                    px[i] = (byte) TONE[level];
                    hx[i] = (byte) (level == 3 ? 150 : 0);
                }
        else if (!keepHot) java.util.Arrays.fill(hx, (byte) 0);
        buf.rewind();
        dots.copyPixelsFromBuffer(buf);
        hotBuf.rewind();
        hot.copyPixelsFromBuffer(hotBuf);
    }

    private void present(Canvas c, int w, int h, VizPainter p) {
        int look = VizTune.DOLPHINS;
        int tint = tint(p);
        float ox = Math.round((w - W * cell) / 2f), oy = Math.round((h - H * cell) / 2f);
        dst.set(ox, oy, ox + W * cell, oy + H * cell);
        c.drawColor(0xFF000000);
        out.setShader(null);
        boolean grid = p.tune.on(look, "grid");
        if (grid) {
            out.setColor((tint & 0x00FFFFFF) | 0x08000000);
            c.drawRect(dst, out);
        }
        float glow = p.tune.get(look, "halo");
        if (glow > 0.01f) {
            halo.eraseColor(0);
            out.setFilterBitmap(true);
            out.setColor(0xFFFFFFFF);
            tmp.set(0, 0, halo.getWidth(), halo.getHeight());
            hc.drawBitmap(dots, null, tmp, out);
            out.setColor(tint);
            out.setAlpha(Math.min(255, Math.round(110 * glow * (0.8f + 0.4f * p.bass))));
            float spread = cell * 3;
            tmp.set(dst.left - spread, dst.top - spread, dst.right + spread, dst.bottom + spread);
            c.drawBitmap(halo, null, tmp, out);
        }
        out.setFilterBitmap(false);
        out.setColor(tint);
        c.drawBitmap(dots, null, dst, out);
        out.setColor(Math.round(p.tune.get(look, "color")) == 0 ? HOT : 0xFFFFFFFF);
        c.drawBitmap(hot, null, dst, out);
        out.setColor(0xFFFFFFFF);
        c.drawBitmap(grain, null, dst, out);
        if (grid) {
            m.setTranslate(ox, oy);
            mask.setLocalMatrix(m);
            out.setShader(mask);
            c.drawRect(dst, out);
            out.setShader(null);
        }
    }

    private int tint(VizPainter p) {
        int mode = Math.round(p.tune.get(VizTune.DOLPHINS, "color"));
        if (mode == 1) return P9000[Math.max(0, Math.min(3, Math.round(p.tune.get(VizTune.DOLPHINS, "tint"))))];
        if (mode == 2) return p.color(1) | 0xFF000000;
        return OEL;
    }

    private void dot(float x, float y, int alpha) {
        paint.setColor(alpha << 24 | 0xFFFFFF);
        dc.drawRect(x, y, x + 1, y + 1, paint);
    }

    private void fillRect(float l, float t, float r, float b, int alpha) {
        solid.setShader(null);
        solid.setColor(alpha << 24 | 0xFFFFFF);
        dc.drawRect(l, t, r, b, solid);
    }

    /** Writes a brightness field straight into the picture area: f(x, y) gives 0..1 for each dot. */
    private interface Field { float at(int x, int y); }

    private void field(Field f) {
        buf.rewind();
        dots.copyPixelsToBuffer(buf);
        int stride = dots.getRowBytes();
        for (int y = top; y < H; y++)
            for (int x = 0; x < pw; x++) {
                float v = f.at(x, y);
                px[y * stride + x] = (byte) (v <= 0 ? 0 : v >= 1 ? 255 : (int) (v * 255));
            }
        buf.rewind();
        dots.copyPixelsFromBuffer(buf);
    }

    // ---- the right-hand column: stacked level bars, the EQ curve, LOUD and S/W ----

    private static final int BANDS = 8, SEGS = 12;
    private final float[] colLev = new float[BANDS], colPeak = new float[BANDS];

    private void column(float dt, VizPainter p) {
        int x0 = W - 50;
        fillRect(W - 52, 0, W, H, 0);
        int barsBottom = Math.round(H * 0.62f), pitch = Math.max(4, (barsBottom - top - 2) / BANDS), bh = Math.max(2, pitch - 2);
        int n = Math.max(1, p.shown);
        float lo = 0, hi = 0;
        for (int k = 0; k < BANDS; k++) {                     // low bands at the bottom, like the real panel
            int a = k * n / BANDS, b = Math.max(a + 1, (k + 1) * n / BANDS);
            float sum = 0;
            for (int j = a; j < b && j < n; j++) sum += p.bar(j);
            float want = Math.min(1, sum / (b - a) * (1.4f + 0.12f * k));
            colLev[k] = Math.max(want, colLev[k] - dt * 1.8f);
            colPeak[k] = Math.max(colLev[k], colPeak[k] - dt * 0.45f);
            if (k < BANDS / 2) lo += colLev[k]; else hi += colLev[k];
            int lit = Math.round(colLev[k] * SEGS), pk = Math.round(colPeak[k] * SEGS);
            float y = barsBottom - 2 - (k + 1) * pitch + (pitch - bh);
            for (int s2 = 0; s2 < SEGS; s2++) {
                float x = x0 + s2 * 4;
                fillRect(x, y, x + 3, y + bh, s2 < lit || (s2 == pk - 1 && pk > 0) ? 255 : 40);
            }
        }
        lo = lo / (BANDS / 2f);
        hi = hi / (BANDS / 2f);
        // the EQ curve: a filled shape that follows the bass and treble
        float ey = barsBottom + 4, eh = Math.max(8, H * 0.12f);
        path.reset();
        path.moveTo(x0, ey + eh);
        path.lineTo(x0, ey + eh * (0.5f - 0.4f * lo));
        path.lineTo(x0 + 18, ey + eh * (0.5f - 0.4f * lo));
        path.lineTo(x0 + 30, ey + eh * 0.75f);
        path.lineTo(x0 + 48, ey + eh * (0.5f - 0.4f * hi));
        path.lineTo(x0 + 48, ey + eh);
        path.close();
        solid.setShader(null);
        solid.setColor(0xFFFFFFFF);
        dc.drawPath(path, solid);
        float ty = ey + eh + 4;
        text("LOUD", x0, ty);
        fillRect(x0 + 26, ty + 5, x0 + 40, ty + 6, 255);
        text("S/W", x0, ty + 10);
    }

    // ---- text ----

    private static final String KEYS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:.-'&/!?(),";
    /** A 5 x 7 dot font, row by row. */
    private static final String[] GLYPH = {
            ".###.#...##...#######...##...##...#", "####.#...##...#####.#...##...#####.", ".###.#...##....#....#....#...#.###.",
            "####.#...##...##...##...##...#####.", "######....#....####.#....#....#####", "######....#....####.#....#....#....",
            ".###.#...##....#.####...##...#.####", "#...##...##...#######...##...##...#", ".###...#....#....#....#....#...###.",
            "..###...#....#....#....#.#..#..##..", "#...##..#.#.#..##...#.#..#..#.#...#", "#....#....#....#....#....#....#####",
            "#...###.###.#.##.#.##...##...##...#", "#...##...###..##.#.##..###...##...#", ".###.#...##...##...##...##...#.###.",
            "####.#...##...#####.#....#....#....", ".###.#...##...##...##.#.##..#..##.#", "####.#...##...#####.#.#..#..#.#...#",
            ".#####....#.....###.....#....#####.", "#####..#....#....#....#....#....#..", "#...##...##...##...##...##...#.###.",
            "#...##...##...##...##...#.#.#...#..", "#...##...##...##.#.##.#.##.#.#.#.#.", "#...##...#.#.#...#...#.#.#...##...#",
            "#...##...#.#.#...#....#....#....#..", "#####....#...#...#...#...#....#####", ".###.#...##..###.#.###..##...#.###.",
            "..#...##....#....#....#....#...###.", ".###.#...#....#...#...#...#...#####", "####.....#....#.###.....#....#####.",
            "...#...##..#.#.#..#.#####...#....#.", "######....####.....#....##...#.###.", "..##..#...#....####.#...##...#.###.",
            "#####....#...#...#...#....#....#...", ".###.#...##...#.###.#...##...#.###.", ".###.#...##...#.####....#...#..##..",
            ".......#....#.........#....#.......", "...........................#....#..", "................###................",
            "..#....#...#.......................", ".##..#..#.#.#...#...#.#.##..#..##.#", "....#...#....#...#...#....#...#....",
            "..#....#....#....#....#.........#..", ".###.#...#...#...#....#.........#..", "...#...#...#....#....#.....#.....#.",
            ".#.....#.....#....#....#...#...#...", "......................#....#...#...",
    };

    private int glyph(char ch) {
        ch = Character.toUpperCase(ch);
        if (ch >= 0xC0 && ch <= 0xDD) ch = "AAAAAAACEEEEIIIIDNOOOOOxOUUUUY".charAt(ch - 0xC0);
        return KEYS.indexOf(ch);
    }

    /** 5 x 7 text; scale makes each font dot a block of dots, with a dark gap, for big digits. */
    private void text(String s, float x, float y, int scale, int alpha) {
        solid.setShader(null);
        solid.setColor(alpha << 24 | 0xFFFFFF);
        float b = scale > 2 ? scale - 1 : scale;
        for (int i = 0; i < s.length(); i++, x += 6 * scale) {
            int g = glyph(s.charAt(i));
            if (g < 0 || x < -6 * scale || x > W) continue;
            String rows = GLYPH[g];
            for (int k = 0; k < rows.length() && k < 35; k++)
                if (rows.charAt(k) == '#') {
                    float bx = x + (k % 5) * scale, by = y + (k / 5) * scale;
                    dc.drawRect(bx, by, bx + b, by + b, solid);
                }
        }
    }

    private void text(String s, float x, float y) { text(s, x, y, 1, 255); }

    private String timeText(VizPainter p) {
        long ms = p.trackPos == null ? -1 : p.trackPos.getAsLong();
        if (ms >= 0) {
            long s = ms / 1000;
            return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
        }
        return clockText(Calendar.getInstance(), true);
    }

    private static String clockText(Calendar now, boolean colon) {
        int hr = now.get(Calendar.HOUR), mi = now.get(Calendar.MINUTE);
        return (hr == 0 ? 12 : hr) + (colon ? ":" : " ") + (mi < 10 ? "0" : "") + mi;
    }

    private void textLine(float seconds, VizPainter p) {
        fillRect(0, 0, pw, top, 0);
        String time = timeText(p);
        int tw = time.length() * 6 - 1;
        text(time, pw - tw - 1, 1);
        String title = p.trackTitle == null || p.trackTitle.isEmpty() ? "BT AUDIO" : p.trackTitle;
        float room = pw - tw - 8;
        int saved = dc.save();
        dc.clipRect(0, 0, room, top);
        float width = title.length() * 6;
        if (width <= room) text(title, 1, 1);
        else {
            float loop = width + 30, at = (seconds * 16) % loop;
            text(title, 1 - at, 1);
            text(title, 1 - at + loop, 1);
        }
        dc.restoreToCount(saved);
    }

    // ---- Dolphin: a swimmer with dolphins, dark against the lit water ----

    private static final float[] S = {0, 0.05f, 0.12f, 0.2f, 0.35f, 0.55f, 0.75f, 0.9f, 1};
    private static final float[] BACK = {0, 0.03f, 0.08f, 0.115f, 0.135f, 0.115f, 0.068f, 0.038f, 0.026f};
    private static final float[] BELLY = {0, 0.024f, 0.055f, 0.092f, 0.118f, 0.092f, 0.052f, 0.027f, 0.021f};
    private static final int N = 18, BUBBLES = 40, DROPS = 50;
    private final float[] dx = new float[3], depth = {0.12f, 0.4f, 0.25f}, size = {1.1f, 0.95f, 0.6f}, nextLeap = {1.5f, 3.5f, 5};
    private final int[] body = {0x00, 0x06, 0x22};
    private final float[] tail = new float[3], jump = new float[3], high = new float[3], prevY = new float[3];
    private final float[] yc = new float[N + 1], xs = new float[N + 1];
    private final float[] bx = new float[BUBBLES], by = new float[BUBBLES], bl = new float[BUBBLES];
    private final float[] qx = new float[DROPS], qy = new float[DROPS], qvx = new float[DROPS], qvy = new float[DROPS], ql = new float[DROPS];
    private float wave, swim, lastBeat, cool, puff, sx = 0.45f;
    private final LinearGradient dolphinShade = new LinearGradient(0, -0.16f, 0, 0.13f,
            new int[]{0xFFFFFFFF, 0x90FFFFFF, 0x00FFFFFF, 0x00FFFFFF}, new float[]{0, 0.05f, 0.14f, 1}, Shader.TileMode.CLAMP);

    private void dolphins(float dt, float seconds, VizPainter p) {
        float ph = H - top, surf = top + ph * 0.3f, sandY = H - ph * 0.08f;
        float music = 0.6f + 1.4f * p.vu;
        wave += dt * (1.2f + 2.5f * p.vu);
        swim += dt * music;
        final float t = seconds, wv = wave, sk = surf - top, deep = H - surf;
        field((x, y) -> {
            if (y < surf - 1) {                                                 // bright sky, brightest at the horizon
                float yy = (y - top) / sk;
                return 0.55f + 0.38f * yy + 0.07f * sn(x * 0.05f + y * 0.21f + t * 0.08f);
            }
            if (y < surf + 2 + sn(x * 0.09f + wv) * 1.2f) return 1;            // the bright surface line
            float d = (y - surf) / deep;
            float v = 1.02f - 1.05f * (float) Math.pow(d, 0.65f);               // lit near the top, black deep down
            float c1 = Math.abs(sn(x * 0.11f + sn(y * 0.09f + t * 0.7f) * 2 + t * 0.5f) + sn(y * 0.15f + sn(x * 0.07f - t * 0.6f) * 1.7f));
            v += (c1 * 0.24f - 0.12f) * (1 - d);                                // caustics
            float r = sn((x + y * 0.45f) * 0.045f + t * 0.15f) * 0.5f + 0.5f;
            r *= r;
            v += r * r * 0.35f * (1 - d);                                       // light shafts
            if (y > sandY + sn(x * 0.07f) * 2.5f)                               // sand, soft ripples across
                v = 0.2f + 0.07f * sn(y * 0.8f + sn(x * 0.05f) * 3);
            return (v - 0.5f) * 1.25f + 0.5f;                                   // punchier contrast, like the real panel
        });

        cool -= dt;
        boolean hit = p.beat > 0.9f && lastBeat <= 0.9f;
        lastBeat = p.beat;
        float jumpK = p.tune.get(VizTune.DOLPHINS, "jump");
        for (int i = 0; i < 3; i++) {                                           // they leap on their own too, more with the music
            nextLeap[i] -= dt * (0.6f + p.vu);
            if (nextLeap[i] <= 0 && jump[i] <= 0 && jumpK > 0.02f && dx[i] > pw * 0.05f && dx[i] < pw * 0.7f) {
                jump[i] = 0.0001f;
                high[i] = Math.min(1.8f, (0.8f + 0.6f * p.bass) * jumpK);
                nextLeap[i] = 2.5f + 3 * rnd.nextFloat();
            }
        }
        if (hit && cool <= 0 && jumpK > 0.02f) {
            int pick = -1;
            for (int i = 0; i < 3; i++)
                if (jump[i] <= 0 && dx[i] > pw * 0.1f && dx[i] < pw * 0.75f && (pick < 0 || size[i] > size[pick])) pick = i;
            if (pick >= 0) {
                jump[pick] = 0.0001f;
                high[pick] = Math.min(1.8f, (0.7f + p.bass) * jumpK);
                cool = 0.35f;
            }
        }
        bubbles(dt, surf, H);
        float span = H - surf;
        swimDolphin(2, dt, music, surf, span);
        swimmer(dt, music, surf, span);
        swimDolphin(1, dt, music, surf, span);
        swimDolphin(0, dt, music, surf, span);
        splash(dt, surf);
    }

    private void swimDolphin(int i, float dt, float music, float surf, float span) {
        float len = Math.min(pw * 0.42f, span * 1.1f) * size[i];
        float speed = pw * 0.07f * music * (0.7f + 0.3f * size[i]);
        float base = surf + span * (0.18f + 0.6f * depth[i]) + (float) Math.sin(swim * 0.9f + i * 2.1f) * len * 0.05f;
        float y = base, vy = (float) Math.cos(swim * 0.9f + i * 2.1f) * len * 0.045f * music;
        if (jump[i] > 0) {
            float dur = 1.3f + 0.3f * high[i];
            jump[i] += dt / dur;
            if (jump[i] >= 1) jump[i] = 0;
            else {
                float up = base - Math.max(top + len * 0.15f, surf - len * 0.4f * high[i]);
                y = base - up * (float) Math.sin(Math.PI * jump[i]);
                vy = -up * (float) (Math.PI * Math.cos(Math.PI * jump[i])) / dur;
                speed *= 1.4f;
            }
        }
        if (prevY[i] != 0 && (prevY[i] - surf) * (y - surf) < 0 && jump[i] > 0) splashAt(dx[i], surf, size[i]);
        prevY[i] = y;
        dx[i] += speed * dt;
        if (dx[i] > pw + len) {
            dx[i] = -len;
            jump[i] = 0;
            depth[i] = Math.max(0.05f, Math.min(0.5f, depth[i] + (rnd.nextFloat() - 0.5f) * 0.3f));
        }
        tail[i] += dt * (5 + 5 * music) * (jump[i] > 0 ? 0.4f : 1);
        dolphin(dx[i], y, len, (float) Math.toDegrees(Math.atan2(vy, speed)), tail[i], body[i]);
    }

    private static float at(float[] v, float s) {
        for (int k = 1; k < S.length; k++)
            if (s <= S[k]) return v[k - 1] + (v[k] - v[k - 1]) * (s - S[k - 1]) / (S[k] - S[k - 1]);
        return v[v.length - 1];
    }

    /** An original dolphin, nose right, in body lengths: dark, with light catching along its back. */
    private void dolphin(float x, float y, float len, float angle, float phase, int dark) {
        int saved = dc.save();
        dc.translate(x, y);
        dc.rotate(angle);
        dc.scale(len, len);
        for (int k = 0; k <= N; k++) {
            float s = k / (float) N;
            xs[k] = 0.5f - s * 0.9f;
            yc[k] = 0.06f * s * s * (float) Math.sin(phase - 3 * s);
        }
        path.reset();
        path.moveTo(xs[0], yc[0]);
        int fin = Math.round(N * 0.4f);
        for (int k = 1; k <= N; k++) {
            float s = k / (float) N, topY = yc[k] - at(BACK, s);
            if (k == fin) {
                float fx = 0.5f - 0.64f * 0.9f, fy = topY - 0.12f;
                path.lineTo(xs[k], topY);
                path.quadTo(xs[k] - 0.02f, fy + 0.04f, fx, fy);
                path.quadTo(fx + 0.02f, fy + 0.07f, 0.5f - 0.56f * 0.9f, yc[k] - at(BACK, 0.56f) + 0.005f);
                continue;
            }
            if (s > 0.4f && s < 0.56f) continue;
            path.lineTo(xs[k], topY);
        }
        float ty = yc[N], tx = xs[N], flick = 0.05f * (float) Math.sin(phase - 3.3f);
        path.lineTo(tx - 0.07f, ty - 0.1f + flick);
        path.quadTo(tx - 0.045f, ty, tx - 0.075f, ty + 0.09f + flick);
        path.lineTo(tx, ty + at(BELLY, 1));
        for (int k = N - 1; k >= 0; k--) path.lineTo(xs[k], yc[k] + at(BELLY, k / (float) N));
        path.close();
        float fs = 0.28f, fxp = 0.5f - fs * 0.9f, fyp = 0.06f * fs * fs * (float) Math.sin(phase - 3 * fs) + at(BELLY, fs);
        path.moveTo(fxp + 0.03f, fyp - 0.01f);
        path.quadTo(fxp - 0.02f, fyp + 0.05f, fxp - 0.08f, fyp + 0.07f);
        path.lineTo(fxp - 0.04f, fyp - 0.01f);
        path.close();
        solid.setShader(null);
        solid.setColor(dark << 24 | 0xFFFFFF);                              // the dark body
        dc.drawPath(path, solid);
        paint.setShader(dolphinShade);                                      // light along its back
        paint.setAlpha(110);
        dc.drawPath(path, paint);
        paint.setShader(null);
        solid.setColor(0xFFFFFFFF);
        dc.drawCircle(0.5f - 0.15f * 0.9f, yc[3] - 0.018f, 0.022f, solid);   // the eye catches the light
        dc.restoreToCount(saved);
    }

    private void swimmer(float dt, float music, float surf, float span) {
        float len = Math.min(pw * 0.28f, span * 0.8f);
        sx += dt * 0.02f * (music - 0.9f);
        sx = Math.max(0.3f, Math.min(0.6f, sx));
        float x = pw * sx, y = surf + span * 0.55f + (float) Math.sin(swim * 0.7f) * len * 0.04f;
        float kick = swim * 7, stroke = swim * 2.6f;
        int saved = dc.save();
        dc.translate(x, y);
        dc.rotate((float) Math.sin(swim * 0.7f + 1.2f) * 4);
        dc.scale(len, len);
        solid.setShader(null);
        solid.setStyle(Paint.Style.STROKE);
        solid.setStrokeCap(Paint.Cap.ROUND);
        arm(stroke + (float) Math.PI, 0x40);
        solid.setColor(0x1CFFFFFF);
        solid.setStrokeWidth(0.15f);
        dc.drawLine(0.26f, 0, -0.04f, 0.015f, solid);
        leg(kick, 0x34);
        leg(kick + (float) Math.PI, 0x1C);
        solid.setStyle(Paint.Style.FILL);
        solid.setColor(0x1CFFFFFF);
        dc.drawCircle(0.37f, -0.03f, 0.075f, solid);
        solid.setStyle(Paint.Style.STROKE);
        arm(stroke, 0x1C);
        solid.setStrokeWidth(0.03f);                                          // light along the top of the back
        solid.setColor(0xE0FFFFFF);
        dc.drawLine(0.25f, -0.07f, -0.02f, -0.055f, solid);
        dc.restoreToCount(saved);
        solid.setStrokeCap(Paint.Cap.BUTT);
        solid.setStyle(Paint.Style.FILL);
        puff -= dt;
        if (puff <= 0) {
            puff = 1.4f + rnd.nextFloat();
            for (int k = 0; k < 3; k++) bubble(x + len * 0.42f + k, y - len * 0.08f - k * 2);
        }
    }

    private void arm(float a, int dark) {
        solid.setColor(dark << 24 | 0xFFFFFF);
        solid.setStrokeWidth(0.075f);
        float ex = 0.24f + 0.16f * (float) Math.cos(a), ey = -0.01f + 0.09f * (float) Math.sin(a);
        float hx2 = ex + 0.15f * (float) Math.cos(a - 0.35f), hy2 = ey + 0.1f * (float) Math.sin(a - 0.35f);
        dc.drawLine(0.24f, -0.01f, ex, ey, solid);
        dc.drawLine(ex, ey, hx2, hy2, solid);
    }

    private void leg(float a, int dark) {
        solid.setColor(dark << 24 | 0xFFFFFF);
        solid.setStrokeWidth(0.09f);
        float t = (float) Math.sin(a) * 0.32f;
        float kx = -0.04f - 0.19f * (float) Math.cos(t), ky = 0.015f + 0.19f * (float) Math.sin(t);
        float t2 = t + 0.25f + (float) Math.sin(a - 0.8f) * 0.2f;
        float fx = kx - 0.19f * (float) Math.cos(t2), fy = ky + 0.19f * (float) Math.sin(t2);
        dc.drawLine(-0.04f, 0.015f, kx, ky, solid);
        dc.drawLine(kx, ky, fx, fy, solid);
    }

    private void bubbles(float dt, float surf, float bottom) {
        if (rnd.nextFloat() < dt * 3) bubble(pw * rnd.nextFloat(), bottom - 2);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.8f);
        paint.setColor(0xFFFFFFFF);
        for (int i = 0; i < BUBBLES; i++) {
            if (bl[i] <= 0) continue;
            by[i] -= dt * 12;
            bx[i] += (float) Math.sin(by[i] * 0.4f + i) * dt * 3;
            if (by[i] < surf + 2) bl[i] = 0;
            else dc.drawCircle(bx[i], by[i], 1 + (i % 3) * 0.4f, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void bubble(float x, float y) {
        for (int i = 0; i < BUBBLES; i++)
            if (bl[i] <= 0) {
                bx[i] = x;
                by[i] = y;
                bl[i] = 1;
                return;
            }
    }

    private void splashAt(float x, float surf, float scale) {
        int made = 0;
        for (int i = 0; i < DROPS && made < 12 * scale; i++)
            if (ql[i] <= 0) {
                qx[i] = x + (rnd.nextFloat() - 0.5f) * 8;
                qy[i] = surf - 1;
                qvx[i] = (rnd.nextFloat() - 0.5f) * 40;
                qvy[i] = -(16 + rnd.nextFloat() * 20) * scale;
                ql[i] = 0.9f;
                made++;
            }
    }

    private void splash(float dt, float surf) {
        for (int i = 0; i < DROPS; i++) {
            if (ql[i] <= 0) continue;
            ql[i] -= dt;
            qvy[i] += 70 * dt;
            qx[i] += qvx[i] * dt;
            qy[i] += qvy[i] * dt;
            if (qy[i] > surf + 1) ql[i] = 0;
            else {
                dot(Math.round(qx[i]), Math.round(qy[i]), 255);
                dot(Math.round(qx[i]) + 1, Math.round(qy[i]), 255);
            }
        }
    }

    // ---- Race: an original sports car down the road, blurred with speed ----

    private float road, bounce, bounceV, wheel;
    private final LinearGradient carShade = new LinearGradient(0, -0.36f, 0, -0.05f,
            new int[]{0xFFFFFFFF, 0xC0FFFFFF, 0x70FFFFFF, 0xA0FFFFFF, 0x40FFFFFF}, new float[]{0, 0.25f, 0.5f, 0.62f, 1}, Shader.TileMode.CLAMP);

    private void race(float dt, VizPainter p) {
        float mph = p.speed != null ? (float) (double) p.speed : 40 + 70 * p.vu;
        float run = 8 + mph * 1.2f;
        road += dt * run;
        wheel += dt * run * 0.25f;
        bounceV += (-bounce * 60 - bounceV * 6 + p.beat * 25) * dt;            // the body bobs on the bass
        bounce += bounceV * dt;
        float ph = H - top, hz = top + ph * 0.5f, roadTop = top + ph * 0.62f, roadBot = top + ph * 0.95f;
        final float rd = road;
        field((x, y) -> {
            if (y < hz) {                                                       // sky, brightest at the horizon
                float v = 0.25f + 0.65f * (y - top) / (hz - top);
                float hill = hz - 6 - Math.abs(sn((x + rd * 0.15f) * 0.03f)) * ph * 0.12f - sn((x + rd * 0.15f) * 0.011f + 1) * ph * 0.05f;
                if (y > hill) v = 0.35f + 0.1f * sn(x * 0.5f + y);               // hills, sliding slowly
                return v;
            }
            if (y < roadTop) {                                                  // roadside blurred into streaks
                float streak = sn(y * 2.3f) * 0.5f + 0.5f;
                return 0.3f + 0.45f * streak * (0.6f + 0.4f * sn((x + rd * 1.5f) * 0.02f + y));
            }
            if (y < roadBot) {                                                  // the road and its dashes
                float v = 0.45f + 0.15f * (y - roadTop) / (roadBot - roadTop);
                float mid = (roadTop + roadBot) / 2;
                if (Math.abs(y - mid) < 1.2f && ((int) ((x + rd * 2) / 18)) % 2 == 0) v = 1;
                return v;
            }
            return 0.2f;
        });
        float len = pw * 0.56f, cx = pw * 0.2f, cy = roadTop + (roadBot - roadTop) * 0.62f - bounce;
        int saved = dc.save();
        dc.translate(cx, cy);
        dc.scale(len, len);
        solid.setShader(null);
        solid.setColor(0x10FFFFFF);
        tmp.set(-0.02f, -0.03f, 1.04f, 0.035f);
        dc.drawOval(tmp, solid);                                                // shadow
        path.reset();                                                           // body, front to the right
        path.moveTo(0.0f, -0.06f);
        path.lineTo(0.0f, -0.16f);
        path.lineTo(0.05f, -0.2f);
        path.lineTo(0.27f, -0.22f);
        path.quadTo(0.36f, -0.35f, 0.47f, -0.355f);
        path.lineTo(0.58f, -0.35f);
        path.quadTo(0.66f, -0.3f, 0.73f, -0.235f);
        path.lineTo(0.95f, -0.195f);
        path.quadTo(1.01f, -0.17f, 1.0f, -0.09f);
        path.lineTo(0.97f, -0.05f);
        path.lineTo(0.03f, -0.05f);
        path.close();
        solid.setShader(carShade);
        dc.drawPath(path, solid);
        solid.setShader(null);
        path.reset();                                                           // windows
        path.moveTo(0.33f, -0.235f);
        path.quadTo(0.39f, -0.33f, 0.47f, -0.335f);
        path.lineTo(0.57f, -0.33f);
        path.quadTo(0.63f, -0.29f, 0.68f, -0.235f);
        path.close();
        solid.setColor(0x18FFFFFF);
        dc.drawPath(path, solid);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.012f);
        paint.setColor(0xC0FFFFFF);
        dc.drawLine(0.55f, -0.33f, 0.6f, -0.24f, paint);                       // a reflection on the glass
        dc.drawLine(0.03f, -0.12f, 0.97f, -0.12f, paint);                      // the side crease
        paint.setColor(0x50FFFFFF);
        dc.drawLine(0.5f, -0.33f, 0.5f, -0.235f, paint);                       // door pillar
        for (int k = 0; k < 2; k++) {                                           // wheels: dark tyre, bright rim, spokes
            float wx = k == 0 ? 0.2f : 0.8f, wy = -0.05f, r = 0.085f;
            solid.setColor(0x14FFFFFF);
            dc.drawCircle(wx, wy, r + 0.012f, solid);
            solid.setColor(0x90FFFFFF);
            dc.drawCircle(wx, wy, r * 0.62f, solid);
            solid.setColor(0x30FFFFFF);
            dc.drawCircle(wx, wy, r * 0.2f, solid);
            paint.setStrokeWidth(0.014f);
            paint.setColor(0x30FFFFFF);
            for (int s = 0; s < 5; s++) {
                double a = wheel + s * 2 * Math.PI / 5;
                dc.drawLine(wx, wy, wx + r * 0.6f * (float) Math.cos(a), wy + r * 0.6f * (float) Math.sin(a), paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
        solid.setColor(0xFFFFFFFF);
        dc.drawRect(0.975f, -0.15f, 1.0f, -0.12f, solid);                       // headlight
        dc.restoreToCount(saved);
        paint.setColor(0xFFFFFFFF);                                             // speed lines
        for (int k = 0; k < 6; k++) {
            float ly = top + ph * (0.15f + 0.13f * k), lx = pw - ((road * (3 + k) + k * 97) % (pw + 60));
            dc.drawRect(lx, ly, lx + 14 + k * 3, ly + 1, paint);
        }
    }

    // ---- Clock: big digits over a dithered band, a spinning globe, the seconds along the bottom ----

    private float globe;

    private void clock(float dt, VizPainter p) {
        globe += dt * (0.5f + 1.5f * p.vu);
        float ph = H - top;
        final float bandTop = top + ph * 0.18f, bandBot = top + ph * 0.72f, pwF = pw;
        field((x, y) -> {
            if (y < bandTop || y > bandBot) return 0.08f;
            float s = ((x + y * 2) % 6) < 3 ? 0.45f : 0.2f;                      // diagonal stripes
            return s * (0.6f + 0.4f * (x / pwF));
        });
        Calendar now = Calendar.getInstance();
        int sec = now.get(Calendar.SECOND);
        int scale = Math.max(2, Math.round(Math.min((bandBot - bandTop) * 0.9f / 7, pw * 0.62f / 29)));
        String t = clockText(now, now.get(Calendar.MILLISECOND) < 500 || p.beat > 0.8f);
        float tx = pw * 0.04f, ty = bandTop + (bandBot - bandTop - 7 * scale) / 2f;
        fillRect(tx - scale, ty - scale, tx + t.length() * 6 * scale, ty + 8 * scale, 0);
        text(t, tx, ty, scale, 255);
        // the globe: shaded, with turning lines of longitude and fixed latitudes
        float gx = pw * 0.8f, gy = top + ph * 0.45f, gr = Math.min(pw * 0.15f, ph * 0.38f);
        paint.setShader(new RadialGradient(gx - gr * 0.35f, gy - gr * 0.35f, gr * 1.4f, 0xE0FFFFFF, 0x20FFFFFF, Shader.TileMode.CLAMP));
        dc.drawCircle(gx, gy, gr, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(0xFFFFFFFF);
        dc.drawCircle(gx, gy, gr, paint);
        for (int k = 0; k < 6; k++) {
            float a = globe + k * (float) Math.PI / 6, wdt = Math.abs((float) Math.cos(a)) * gr;
            tmp.set(gx - wdt, gy - gr, gx + wdt, gy + gr);
            paint.setColor((Math.sin(a) > 0 ? 0xFF : 0x50) << 24 | 0xFFFFFF);
            dc.drawOval(tmp, paint);
        }
        paint.setColor(0xC0FFFFFF);
        for (int k = -2; k <= 2; k++) {
            float ly = gy + k * gr * 0.35f, lw = (float) Math.sqrt(Math.max(0, gr * gr - (ly - gy) * (ly - gy)));
            tmp.set(gx - lw, ly - lw * 0.18f, gx + lw, ly + lw * 0.18f);
            dc.drawOval(tmp, paint);
        }
        int sv = dc.save();                                                     // an orbit ring around it
        dc.rotate(-20 + (float) Math.sin(globe * 0.5f) * 10, gx, gy);
        tmp.set(gx - gr * 1.45f, gy - gr * 0.4f, gx + gr * 1.45f, gy + gr * 0.4f);
        paint.setStrokeWidth(1.5f);
        paint.setColor(0xFFFFFFFF);
        dc.drawOval(tmp, paint);
        dc.restoreToCount(sv);
        paint.setStyle(Paint.Style.FILL);
        float sy = top + ph * 0.84f, step = pw * 0.58f / 60;                    // the seconds, and the date
        for (int k = 0; k < 60; k++) {
            float x = pw * 0.04f + k * step;
            fillRect(x, sy, x + Math.max(1, step - 1), sy + 3, k <= sec ? 255 : 85);
        }
        String[] days = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
        text(days[now.get(Calendar.DAY_OF_WEEK) - 1] + " " + now.get(Calendar.DAY_OF_MONTH), pw * 0.04f, top + ph * 0.06f);
    }

    // ---- VU: twin needle meters ----

    private final float[] needle = new float[2], needleV = new float[2];
    private static final String[] MARKS = {"20", "10", "7", "5", "3", "0", "3"};

    private void vu(float dt, VizPainter p) {
        int half = Math.max(1, p.shown / 2);
        float lo = 0, hi = 0;
        for (int j = 0; j < half; j++) lo += p.bar(j);
        for (int j = half; j < p.shown; j++) hi += p.bar(j);
        float[] want = {Math.min(1.1f, lo / half * 1.6f), Math.min(1.1f, hi / Math.max(1, p.shown - half) * 2.2f)};
        float ph = H - top;
        field((x, y) -> 0.05f);
        for (int k = 0; k < 2; k++) {
            needleV[k] += ((want[k] - needle[k]) * 90 - needleV[k] * 11) * dt;   // weight and a spring
            needle[k] = Math.max(-0.05f, Math.min(1.15f, needle[k] + needleV[k] * dt));
            float mw = pw / 2f - 4, mx = k * pw / 2f + 2, cx = mx + mw / 2, cy = top + ph * 0.93f;
            float r = Math.min(mw * 0.48f, ph * 0.8f);
            paint.setShader(new RadialGradient(cx, cy, r * 1.15f, 0xB0FFFFFF, 0x18FFFFFF, Shader.TileMode.CLAMP));
            tmp.set(cx - r * 1.05f, cy - r * 1.05f, cx + r * 1.05f, cy + r * 1.05f);
            dc.drawArc(tmp, 180, 180, true, paint);                             // the dial face
            paint.setShader(null);
            float a0 = 215, sweep = 110;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f);
            paint.setColor(0xFFFFFFFF);
            tmp.set(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f);
            dc.drawArc(tmp, a0, sweep, false, paint);                           // the scale
            paint.setStrokeWidth(3);
            dc.drawArc(tmp, a0 + sweep * 0.72f, sweep * 0.28f, false, paint);   // the red zone
            paint.setStrokeWidth(1);
            for (int t = 0; t < MARKS.length; t++) {
                double a = Math.toRadians(a0 + sweep * t / (MARKS.length - 1));
                float c = (float) Math.cos(a), s = (float) Math.sin(a);
                dc.drawLine(cx + c * r * 0.86f, cy + s * r * 0.86f, cx + c * r * 0.95f, cy + s * r * 0.95f, paint);
                if (r > 30) text(MARKS[t], cx + c * r * 1.02f - MARKS[t].length() * 3, cy + s * r * 1.02f - 8);
            }
            double a = Math.toRadians(a0 + sweep * Math.max(0, Math.min(1.05f, needle[k])));
            paint.setStrokeWidth(1.4f);
            dc.drawLine(cx, cy, cx + (float) Math.cos(a) * r * 0.97f, cy + (float) Math.sin(a) * r * 0.97f, paint);
            paint.setStyle(Paint.Style.FILL);
            fillRect(cx - 5, cy - 2, cx + 5, H, 85);
            text(k == 0 ? "L" : "R", mx + 2, top + 2);
            text("VU", cx - 5, cy - r * 0.45f);
        }
    }

    // ---- Cube: a shaded solid cube turning over a grid ----

    private float spinA, spinB, gridRun;
    private final float[] vx = new float[8], vy = new float[8], vz = new float[8], faceZ = new float[6];
    private final int[] order = new int[6];
    private static final int[][] FACES = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};

    private void cube(float dt, VizPainter p) {
        spinA += dt * (0.5f + 2 * p.vu);
        spinB += dt * (0.3f + 1.1f * p.vu);
        gridRun += dt * (0.6f + 2.5f * p.vu);
        float ph = H - top, hz = top + ph * 0.55f;
        final float run = gridRun, cxF = pw / 2f;
        field((x, y) -> {
            if (y < hz) return 0.15f + 0.55f * (y - top) / (hz - top);
            float d = (y - hz + 1) / (H - hz);                                  // 0 far .. 1 near
            float z = 1 / d, gx = (x - cxF) * z / 40;
            boolean line = Math.abs(gx - Math.round(gx)) < 0.05f * z || ((z + run) % 1f) < 0.08f * z;
            return (line ? 0.95f : 0.18f) * (0.35f + 0.65f * d);
        });
        float s = ph * (0.3f + 0.08f * p.bass), ccx = pw / 2f, ccy = top + ph * 0.45f;
        int n = 0;
        for (int x = -1; x <= 1; x += 2)
            for (int y = -1; y <= 1; y += 2)
                for (int z = -1; z <= 1; z += 2) {
                    double X = x * Math.cos(spinA) - z * Math.sin(spinA), Z = x * Math.sin(spinA) + z * Math.cos(spinA);
                    double Y = y * Math.cos(spinB) - Z * Math.sin(spinB);
                    Z = y * Math.sin(spinB) + Z * Math.cos(spinB);
                    float f = (float) (3.5 / (Z + 5));
                    vx[n] = ccx + (float) X * f * s;
                    vy[n] = ccy + (float) Y * f * s;
                    vz[n] = (float) Z;
                    n++;
                }
        solid.setShader(null);
        solid.setColor(0x10FFFFFF);
        tmp.set(ccx - s * 1.1f, hz + ph * 0.25f, ccx + s * 1.1f, hz + ph * 0.36f);
        dc.drawOval(tmp, solid);                                                // shadow on the floor
        for (int i = 0; i < 6; i++) {                                           // far faces first
            int[] f = FACES[i];
            faceZ[i] = vz[f[0]] + vz[f[1]] + vz[f[2]] + vz[f[3]];
            order[i] = i;
        }
        for (int i = 1; i < 6; i++)
            for (int j = i; j > 0 && faceZ[order[j]] > faceZ[order[j - 1]]; j--) {
                int t = order[j];
                order[j] = order[j - 1];
                order[j - 1] = t;
            }
        for (int o = 3; o < 6; o++) {                                           // the three nearest faces show
            int[] f = FACES[order[o]];
            float ax = vx[f[1]] - vx[f[0]], ay = vy[f[1]] - vy[f[0]], bxx = vx[f[3]] - vx[f[0]], byy = vy[f[3]] - vy[f[0]];
            float area = Math.abs(ax * byy - ay * bxx) / (s * s * 2.2f);        // how square-on it faces us
            float lx = (vx[f[0]] + vx[f[2]]) / 2 - ccx, ly = (vy[f[0]] + vy[f[2]]) / 2 - ccy;
            float lit = 0.2f + 0.5f * Math.min(1, area) + 0.3f * (-lx - ly) / s; // lit from the upper left
            path.reset();
            path.moveTo(vx[f[0]], vy[f[0]]);
            for (int k = 1; k < 4; k++) path.lineTo(vx[f[k]], vy[f[k]]);
            path.close();
            solid.setColor(Math.max(20, Math.min(255, Math.round(lit * 255))) << 24 | 0xFFFFFF);
            dc.drawPath(path, solid);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1);
            paint.setColor(0xFFFFFFFF);
            dc.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    // ---- Piston: a cutaway of one bank of a V8, turning with the rpm ----

    private float crank;
    private final float[] fireGlow = new float[4];

    private void piston(float dt, VizPainter p) {
        float rate = p.rpm != null ? (float) (p.rpm / 60.0) * 0.1f : 0.6f + 2.5f * p.vu;
        crank += dt * rate * (float) (2 * Math.PI);
        float ph = H - top;
        final float headY = top + ph * 0.08f;
        field((x, y) -> y < headY ? 0.3f : 0.07f + 0.08f * (y - top) / ph);
        float[] phase = {0, 1.57f, 4.71f, 3.14f};
        float pitch = pw / 4f;
        for (int k = 0; k < 4; k++) {
            float x = pitch * (k + 0.5f), a = crank + phase[k];
            float bore = pitch * 0.7f, r = ph * 0.13f, rod = ph * 0.36f;
            float mainY = top + ph * 0.84f;
            float cxk = x + r * (float) Math.sin(a), cyk = mainY - r * (float) Math.cos(a);
            float py = cyk - (float) Math.sqrt(rod * rod - (cxk - x) * (cxk - x));
            float pTop = py - ph * 0.2f;
            paint.setShader(new LinearGradient(x - bore / 2, 0, x + bore / 2, 0,
                    new int[]{0x50FFFFFF, 0x18FFFFFF, 0x50FFFFFF}, null, Shader.TileMode.CLAMP));
            dc.drawRect(x - bore / 2, headY, x + bore / 2, mainY - r * 1.1f, paint);   // the bore
            if (Math.cos(a) > 0.9 && p.bass > 0.3f) fireGlow[k] = 1;             // fire at the top, on the bass
            fireGlow[k] = Math.max(0, fireGlow[k] - dt * 4);
            if (fireGlow[k] > 0) {
                paint.setShader(new RadialGradient(x, headY + 2, Math.max(2, (pTop - headY) + 6),
                        (Math.round(255 * fireGlow[k]) << 24) | 0xFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                dc.drawRect(x - bore / 2, headY, x + bore / 2, pTop, paint);
            }
            paint.setShader(new LinearGradient(x - bore / 2, 0, x + bore / 2, 0,
                    new int[]{0x60FFFFFF, 0xFFFFFFFF, 0x90FFFFFF, 0x40FFFFFF}, new float[]{0, 0.35f, 0.65f, 1}, Shader.TileMode.CLAMP));
            dc.drawRect(x - bore / 2 + 1, pTop, x + bore / 2 - 1, py + 2, paint);       // the piston, round-shaded
            paint.setShader(null);
            for (int g = 0; g < 3; g++) fillRect(x - bore / 2 + 1, pTop + 2 + g * 2.5f, x + bore / 2 - 1, pTop + 3 + g * 2.5f, 0x30);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(2, bore * 0.18f));
            paint.setColor(0xB0FFFFFF);
            dc.drawLine(x, py, cxk, cyk, paint);                                 // the rod
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(x - r * 0.4f, mainY - r * 0.4f, r * 1.6f, 0xD0FFFFFF, 0x30FFFFFF, Shader.TileMode.CLAMP));
            dc.drawCircle(x, mainY, r * 1.05f, paint);                           // the crank throw
            paint.setShader(null);
            solid.setShader(null);
            solid.setColor(0xFFFFFFFF);
            dc.drawCircle(cxk, cyk, Math.max(1.2f, bore * 0.07f), solid);
        }
        fillRect(0, headY - 1, pw, headY, 255);                                // the head gasket line
    }

    // ---- Clips: imported .lkd animations ----

    private File[] clipFiles = new File[0];
    private int clipVersion = -1, clipIndex, loops;
    private float frameClock;
    private volatile DehClips.Clip clip;
    private volatile boolean loading;

    private int clipCount() {
        if (clipVersion != DehClips.version) {
            clipVersion = DehClips.version;
            clipFiles = DehClips.list(clipDir);
            clipIndex = 0;
            clip = null;
        }
        return clipFiles.length;
    }

    /** True when a clip frame was shown (no dithering wanted); false with a hint instead. */
    private boolean clips(float dt, VizPainter p) {
        if (clipCount() == 0) {
            text("IMPORT .LKD CLIPS", 6, top + (H - top) / 2f - 10);
            text("FROM THE SIDE MENU", 6, top + (H - top) / 2f + 2);
            return false;
        }
        DehClips.Clip now = clip;
        if (now == null) {
            load(clipIndex);
            text("LOADING", 6, top + (H - top) / 2f - 4);
            return false;
        }
        frameClock += dt * p.tune.get(VizTune.DOLPHINS, "clipfps");
        int frames = now.lum.length;
        if (frameClock >= frames) {
            frameClock -= frames;
            if (++loops >= 3 && clipFiles.length > 1) {                          // three times round, then the next
                loops = 0;
                clipIndex = (clipIndex + 1) % clipFiles.length;
                load(clipIndex);
            }
        }
        int f = Math.min(frames - 1, (int) frameClock);
        buf.rewind();
        dots.copyPixelsToBuffer(buf);
        java.util.Arrays.fill(hx, (byte) 0);
        int stride = dots.getRowBytes(), y0 = Math.max(0, (H - DehClips.FH) / 2);
        for (int y = 0; y < DehClips.FH && y0 + y < H; y++) {
            System.arraycopy(now.lum[f], y * DehClips.FW, px, (y0 + y) * stride, DehClips.FW);
            System.arraycopy(now.hot[f], y * DehClips.FW, hx, (y0 + y) * stride, DehClips.FW);
        }
        buf.rewind();
        dots.copyPixelsFromBuffer(buf);
        return true;
    }

    private void load(int index) {
        if (loading || index >= clipFiles.length) return;
        loading = true;
        File f = clipFiles[index];
        new Thread(() -> {
            try {
                clip = DehClips.decode(f);
            } catch (Exception e) {
                clipIndex = (index + 1) % Math.max(1, clipFiles.length);       // skip one that will not read
            } finally {
                loading = false;
            }
        }, "deh-clip").start();
    }
}
