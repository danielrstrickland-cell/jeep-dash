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
import android.graphics.RectF;
import android.graphics.Shader;

import com.strickland.jeepdash.core.VizTune;

import java.nio.ByteBuffer;
import java.util.Calendar;
import java.util.Random;

/**
 * An early-2000s head-unit display: a 128 x 33 dot organic-EL strip across the screen, in eight brightness
 * steps, with the track and play time on a text line along the top. Seven displays, picked in the tune menu:
 * a swimmer with leaping dolphins, a racing car down a winding track, a spinning cube over a grid, engine
 * pistons that run with the rpm, spinning shapes, a dot spectrum and a left/right level meter. All drawn here,
 * original; plain drawing, light on the processor, so it runs on every tablet and the Cayenne.
 */
final class DehLook implements VizPainter.Extra {
    private static final int W = 128, H = 33, LEVELS = 8;
    private static final int OEL = 0xFF4A9BFF;
    private static final int[] P9000 = {0xFF3A7BFF, 0xFF39FF8A, 0xFFFFD84A, 0xFFFF9A2E};
    private static final int DOLPHIN = 0, RACING = 1, CUBE = 2, PISTONS = 3, SHAPES = 4, METER1 = 5, METER2 = 6;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint out = new Paint();
    private final Path path = new Path();
    private final Random rnd = new Random(7);
    private final Matrix m = new Matrix();
    private final RectF dst = new RectF();
    private final Bitmap dots = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
    private final Canvas dc = new Canvas(dots);
    private final Bitmap halo = Bitmap.createBitmap(W / 2, (H + 1) / 2, Bitmap.Config.ALPHA_8);
    private final Canvas hc = new Canvas(halo);
    private final Bitmap grain = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final ByteBuffer buf = ByteBuffer.allocate(dots.getRowBytes() * H);
    private Bitmap tile;
    private BitmapShader mask;
    private int cell;
    private final LinearGradient shade = new LinearGradient(0, -0.16f, 0, 0.13f, 0xFFFFFFFF, 0x70FFFFFF, Shader.TileMode.CLAMP);

    DehLook() {
        Random g = new Random(11);
        int[] px = new int[W * H];
        for (int i = 0; i < px.length; i++) px[i] = g.nextInt(40) << 24;      // a slightly uneven panel
        grain.setPixels(px, 0, W, 0, 0, W, H);
        cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        for (int i = 0; i < 3; i++) dx[i] = W * (0.1f + 0.35f * i);
    }

    @Override
    public void draw(Canvas c, int w, int h, float dt, float seconds, VizPainter p) {
        int look = VizTune.DOLPHINS;
        dt = Math.min(dt, 0.1f);
        int mode = Math.round(p.tune.get(look, "mode"));
        boolean text = p.tune.on(look, "text");
        int top = text ? 9 : 0;

        dots.eraseColor(0);
        int saved = dc.save();
        dc.clipRect(0, top, W, H);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        switch (mode) {
            case RACING: racing(dt, top, p); break;
            case CUBE: cube(dt, top, p); break;
            case PISTONS: pistons(dt, top, p); break;
            case SHAPES: shapes(dt, top, p); break;
            case METER1: meter1(dt, top, p); break;
            case METER2: meter2(dt, top, p); break;
            default: dolphins(dt, seconds, top, p);
        }
        dc.restoreToCount(saved);
        paint.setShader(null);
        if (text) textLine(seconds, p);
        quantize();
        present(c, w, h, p);
    }

    // ---- on screen ----

    private void present(Canvas c, int w, int h, VizPainter p) {
        int look = VizTune.DOLPHINS;
        int tint = tint(p);
        int want = Math.max(2, (int) (w * 0.96f / W));
        if (want != cell) {
            cell = want;
            tile = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888);
            Canvas t = new Canvas(tile);
            t.drawColor(0xFF000000);
            Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
            hole.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            float gap = Math.max(1, cell * 0.16f), r = cell * 0.12f;
            t.drawRoundRect(gap / 2, gap / 2, cell - gap / 2, cell - gap / 2, r, r, hole);
            mask = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        float ox = Math.round((w - W * cell) / 2f), oy = Math.round((h - H * cell) / 2f);
        dst.set(ox, oy, ox + W * cell, oy + H * cell);
        c.drawColor(0xFF000000);
        out.setShader(null);
        boolean grid = p.tune.on(look, "grid");
        if (grid) {                                                         // the unlit dots
            out.setColor((tint & 0x00FFFFFF) | 0x14000000);
            c.drawRect(dst, out);
        }
        float glow = p.tune.get(look, "halo");
        if (glow > 0.01f) {                                                 // the soft glow around lit dots
            halo.eraseColor(0);
            out.setFilterBitmap(true);
            out.setColor(0xFFFFFFFF);
            hc.drawBitmap(dots, null, new RectF(0, 0, halo.getWidth(), halo.getHeight()), out);
            out.setColor(tint);
            out.setAlpha(Math.min(255, Math.round(140 * glow * (0.8f + 0.4f * p.bass))));
            float spread = cell * 2;
            c.drawBitmap(halo, null, new RectF(dst.left - spread, dst.top - spread, dst.right + spread, dst.bottom + spread), out);
        }
        out.setFilterBitmap(false);
        out.setColor(tint);
        c.drawBitmap(dots, null, dst, out);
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

    /** Eight brightness steps, like the panel. */
    private void quantize() {
        buf.rewind();
        dots.copyPixelsToBuffer(buf);
        byte[] a = buf.array();
        for (int i = 0; i < a.length; i++) {
            int v = a[i] & 0xFF;
            a[i] = (byte) (Math.round(v * (LEVELS - 1) / 255f) * 255 / (LEVELS - 1));
        }
        buf.rewind();
        dots.copyPixelsFromBuffer(buf);
    }

    private void dot(float x, float y, int alpha) {
        paint.setColor(alpha << 24 | 0xFFFFFF);
        dc.drawRect(x, y, x + 1, y + 1, paint);
    }

    // ---- the text line ----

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

    private void text(String s, float x, float y) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        for (int i = 0; i < s.length(); i++, x += 6) {
            int g = glyph(s.charAt(i));
            if (g < 0 || x < -6 || x > W) continue;
            String rows = GLYPH[g];
            for (int k = 0; k < rows.length() && k < 35; k++)
                if (rows.charAt(k) == '#') dc.drawRect(x + k % 5, y + k / 5, x + k % 5 + 1, y + k / 5 + 1, paint);
        }
    }

    private void textLine(float seconds, VizPainter p) {
        long ms = p.trackPos == null ? -1 : p.trackPos.getAsLong();
        String time;
        if (ms >= 0) {
            long s = ms / 1000;
            time = (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
        } else {
            Calendar now = Calendar.getInstance();
            int hr = now.get(Calendar.HOUR);
            int mi = now.get(Calendar.MINUTE);
            time = (hr == 0 ? 12 : hr) + ":" + (mi < 10 ? "0" : "") + mi;
        }
        int tw = time.length() * 6 - 1;
        text(time, W - tw, 0);
        String title = p.trackTitle == null || p.trackTitle.isEmpty() ? "BT AUDIO" : p.trackTitle;
        float room = W - tw - 6;
        int saved = dc.save();
        dc.clipRect(0, 0, room, 8);
        float width = title.length() * 6;
        if (width <= room) text(title, 0, 0);
        else {                                                              // scrolls, like the head unit
            float loop = width + 24, at = (seconds * 14) % loop;
            text(title, -at, 0);
            text(title, -at + loop, 0);
        }
        dc.restoreToCount(saved);
    }

    // ---- 0: the swimmer with the dolphins ----

    /** Back and belly half-thickness of the dolphin, snout (0) to tail stock (1). */
    private static final float[] S = {0, 0.05f, 0.12f, 0.2f, 0.35f, 0.55f, 0.75f, 0.9f, 1};
    private static final float[] BACK = {0, 0.03f, 0.08f, 0.115f, 0.135f, 0.115f, 0.068f, 0.038f, 0.026f};
    private static final float[] BELLY = {0, 0.024f, 0.055f, 0.092f, 0.118f, 0.092f, 0.052f, 0.027f, 0.021f};
    private static final int N = 18, BUBBLES = 24, DROPS = 40;
    private final float[] dx = new float[3], depth = {0.15f, 0.6f, 0.35f}, size = {1, 0.95f, 0.62f};
    private final float[] bright = {255, 230, 110}, tail = new float[3], jump = new float[3], high = new float[3], prevY = new float[3];
    private final float[] yc = new float[N + 1], xs = new float[N + 1];
    private final float[] bx = new float[BUBBLES], by = new float[BUBBLES], bl = new float[BUBBLES];
    private final float[] px = new float[DROPS], py = new float[DROPS], pvx = new float[DROPS], pvy = new float[DROPS], pl = new float[DROPS];
    private float wave, swim, lastBeat, cool, puff, sx = 0.45f;

    private float surfaceY(float x, float surf) {
        return surf + (float) (Math.sin(x * 0.12f + wave) * 0.6f + Math.sin(x * 0.31f - wave * 1.6f) * 0.3f);
    }

    private void dolphins(float dt, float seconds, int top, VizPainter p) {
        float surf = top + (H - top) * 0.22f, bottom = H;
        float music = 0.6f + 1.4f * p.vu;
        wave += dt * (1.2f + 2.5f * p.vu);
        swim += dt * music;
        // the water, light rays and the surface
        paint.setColor(0x26FFFFFF);
        dc.drawRect(0, surf, W, bottom, paint);
        paint.setColor(0x1CFFFFFF);
        for (int k = 0; k < 4; k++) {
            float x0 = 12 + k * 33 + (float) Math.sin(seconds * 0.4f + k * 1.7f) * 3;
            path.reset();
            path.moveTo(x0, surf);
            path.lineTo(x0 + 4, surf);
            path.lineTo(x0 + 9 - 8, bottom);
            path.lineTo(x0 - 6, bottom);
            path.close();
            dc.drawPath(path, paint);
        }
        float amp = 1 + 1.5f * p.vu;
        for (int x = 0; x < W; x++) dot(x, Math.round(surf + (surfaceY(x, surf) - surf) * amp), 190);
        for (int k = 0; k < 5; k++) {                                       // seaweed on the bottom
            float x0 = 8 + k * 27;
            for (int s = 0; s < 4; s++) dot(Math.round(x0 + Math.sin(seconds * 1.3f + k + s) * s * 0.4f), bottom - 1 - s, 120);
        }
        bubbles(dt, surf, bottom);

        cool -= dt;
        boolean hit = p.beat > 0.9f && lastBeat <= 0.9f;
        lastBeat = p.beat;
        float jumpK = p.tune.get(VizTune.DOLPHINS, "jump");
        if (hit && cool <= 0 && jumpK > 0.02f) {
            int pick = -1;
            for (int i = 0; i < 3; i++)
                if (jump[i] <= 0 && dx[i] > W * 0.1f && dx[i] < W * 0.75f && (pick < 0 || size[i] > size[pick])) pick = i;
            if (pick >= 0) {
                jump[pick] = 0.0001f;
                high[pick] = Math.min(2.2f, (0.45f + p.bass) * jumpK);
                cool = 0.35f;
            }
        }
        float span = bottom - surf;
        swimDolphin(2, dt, music, surf, span, top);
        swimmer(dt, music, surf, span);
        swimDolphin(1, dt, music, surf, span, top);
        swimDolphin(0, dt, music, surf, span, top);
        splash(dt, surf);
    }

    private void swimDolphin(int i, float dt, float music, float surf, float span, int top) {
        float len = span * 0.95f * size[i];
        float speed = W * 0.08f * music * (0.7f + 0.3f * size[i]);
        float base = surf + span * (0.25f + 0.6f * depth[i]) + (float) Math.sin(swim * 0.9f + i * 2.1f) * len * 0.06f;
        float y = base, vy = (float) Math.cos(swim * 0.9f + i * 2.1f) * len * 0.05f * music;
        if (jump[i] > 0) {
            float dur = 1.0f + 0.25f * high[i];
            jump[i] += dt / dur;
            if (jump[i] >= 1) jump[i] = 0;
            else {
                float up = base - Math.max(top + len * 0.12f, surf - len * 0.25f * high[i] - 2);
                y = base - up * (float) Math.sin(Math.PI * jump[i]);
                vy = -up * (float) (Math.PI * Math.cos(Math.PI * jump[i])) / dur;
                speed *= 1.5f;
            }
        }
        if (prevY[i] != 0 && (prevY[i] - surf) * (y - surf) < 0 && jump[i] > 0) splashAt(dx[i], surf, size[i]);
        prevY[i] = y;
        dx[i] += speed * dt;
        if (dx[i] > W + len) {
            dx[i] = -len;
            jump[i] = 0;
            depth[i] = Math.max(0.05f, Math.min(0.9f, depth[i] + (rnd.nextFloat() - 0.5f) * 0.4f));
        }
        tail[i] += dt * (5 + 5 * music) * (jump[i] > 0 ? 0.4f : 1);
        dolphin(dx[i], y, len, (float) Math.toDegrees(Math.atan2(vy, speed)), tail[i], Math.round(bright[i]));
    }

    private static float at(float[] v, float s) {
        for (int k = 1; k < S.length; k++)
            if (s <= S[k]) return v[k - 1] + (v[k] - v[k - 1]) * (s - S[k - 1]) / (S[k] - S[k - 1]);
        return v[v.length - 1];
    }

    /** An original dolphin, nose to the right, in body lengths, shaded from the top; its tail beats as it swims. */
    private void dolphin(float x, float y, float len, float angle, float phase, int alpha) {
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
            if (k == fin) {                                                 // the dorsal fin, swept back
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
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        paint.setShader(shade);
        paint.setAlpha(alpha);
        dc.drawPath(path, paint);
        paint.setShader(null);
        dc.drawCircle(0.5f - 0.15f * 0.9f, yc[3] - 0.015f, 0.025f, cut);   // the eye
        dc.restoreToCount(saved);
    }

    private void swimmer(float dt, float music, float surf, float span) {
        float len = span * 0.85f;
        sx += dt * 0.02f * (music - 0.9f);
        sx = Math.max(0.3f, Math.min(0.6f, sx));
        float x = W * sx, y = surf + span * 0.5f + (float) Math.sin(swim * 0.7f) * len * 0.04f;
        float kick = swim * 7, stroke = swim * 2.6f;
        int saved = dc.save();
        dc.translate(x, y);
        dc.rotate((float) Math.sin(swim * 0.7f + 1.2f) * 4);
        dc.scale(len, len);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFFFFFFFF);
        arm(stroke + (float) Math.PI, 0.55f);
        paint.setAlpha(225);
        paint.setStrokeWidth(0.15f);
        dc.drawLine(0.26f, 0, -0.04f, 0.015f, paint);
        leg(kick, 0.65f);
        leg(kick + (float) Math.PI, 0.9f);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(240);
        dc.drawCircle(0.37f, -0.03f, 0.075f, paint);
        paint.setStyle(Paint.Style.STROKE);
        arm(stroke, 1);
        dc.restoreToCount(saved);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
        puff -= dt;
        if (puff <= 0) {
            puff = 1.4f + rnd.nextFloat();
            bubble(x + len * 0.42f, y - len * 0.08f);
            bubble(x + len * 0.45f, y - len * 0.2f);
        }
    }

    private void arm(float a, float shade) {
        paint.setAlpha(Math.round(250 * shade));
        paint.setStrokeWidth(0.075f);
        float ex = 0.24f + 0.16f * (float) Math.cos(a), ey = -0.01f + 0.09f * (float) Math.sin(a);
        float hx = ex + 0.15f * (float) Math.cos(a - 0.35f), hy = ey + 0.1f * (float) Math.sin(a - 0.35f);
        dc.drawLine(0.24f, -0.01f, ex, ey, paint);
        dc.drawLine(ex, ey, hx, hy, paint);
    }

    private void leg(float a, float shade) {
        paint.setAlpha(Math.round(240 * shade));
        paint.setStrokeWidth(0.09f);
        float t = (float) Math.sin(a) * 0.32f;
        float kx = -0.04f - 0.19f * (float) Math.cos(t), ky = 0.015f + 0.19f * (float) Math.sin(t);
        float t2 = t + 0.25f + (float) Math.sin(a - 0.8f) * 0.2f;
        float fx = kx - 0.19f * (float) Math.cos(t2), fy = ky + 0.19f * (float) Math.sin(t2);
        dc.drawLine(-0.04f, 0.015f, kx, ky, paint);
        dc.drawLine(kx, ky, fx, fy, paint);
    }

    private void bubbles(float dt, float surf, float bottom) {
        if (rnd.nextFloat() < dt * 2) bubble(W * rnd.nextFloat(), bottom - 1);
        for (int i = 0; i < BUBBLES; i++) {
            if (bl[i] <= 0) continue;
            by[i] -= dt * 7;
            bx[i] += (float) Math.sin(by[i] * 0.6f + i) * dt * 2;
            if (by[i] < surf + 1) bl[i] = 0;
            else dot(Math.round(bx[i]), Math.round(by[i]), 170);
        }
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
        for (int i = 0; i < DROPS && made < 7 * scale; i++)
            if (pl[i] <= 0) {
                px[i] = x + (rnd.nextFloat() - 0.5f) * 4;
                py[i] = surf - 1;
                pvx[i] = (rnd.nextFloat() - 0.5f) * 18;
                pvy[i] = -(8 + rnd.nextFloat() * 10) * scale;
                pl[i] = 0.8f;
                made++;
            }
    }

    private void splash(float dt, float surf) {
        for (int i = 0; i < DROPS; i++) {
            if (pl[i] <= 0) continue;
            pl[i] -= dt;
            pvy[i] += 35 * dt;
            px[i] += pvx[i] * dt;
            py[i] += pvy[i] * dt;
            if (py[i] > surf + 1) pl[i] = 0;
            else dot(Math.round(px[i]), Math.round(py[i]), 255);
        }
    }

    // ---- 1: racing ----

    private float road, bend, bendTo, bendTimer, sway;

    private void racing(float dt, int top, VizPainter p) {
        float mph = p.speed != null ? (float) (double) p.speed : 35 + 60 * p.vu;
        road += dt * (6 + mph * 0.18f);
        bendTimer -= dt;
        if (bendTimer <= 0) {                                               // the track winds left and right
            bendTo = (rnd.nextFloat() - 0.5f) * 2;
            bendTimer = 2.5f + rnd.nextFloat() * 3;
        }
        bend += (bendTo - bend) * Math.min(1, dt * 0.8f);
        sway += (bend - sway) * Math.min(1, dt * 2);
        float hz = top + (H - top) * 0.3f;
        // hills on the horizon, sliding the other way through the bends
        float shift = -sway * 12 + road * 0.02f;
        for (int x = 0; x < W; x++) {
            float hy = hz - 1 - Math.abs((float) Math.sin((x + shift) * 0.07f)) * 3 - (float) Math.sin((x + shift) * 0.023f + 1) * 1.5f;
            for (float y = hy; y < hz; y++) dot(x, Math.round(y), y < hy + 1 ? 140 : 50);
        }
        for (int y = Math.round(hz); y < H; y++) {
            float t = (y - hz + 1) / (H - hz);                              // 0 far .. 1 near
            float dist = 1 / t;
            float half = 3 + t * 62;
            float centre = W / 2f + bend * (1 - t) * (1 - t) * 50 - sway * 10 * t;
            boolean band = ((int) (dist * 3 + road)) % 2 == 0;
            paint.setColor((band ? 0x22 : 0x12) << 24 | 0xFFFFFF);         // grass
            dc.drawRect(0, y, W, y + 1, paint);
            paint.setColor(0x40FFFFFF);                                     // tarmac
            dc.drawRect(centre - half, y, centre + half, y + 1, paint);
            float kerb = 1 + t * 5;
            paint.setColor((band ? 0xFF : 0x70) << 24 | 0xFFFFFF);
            dc.drawRect(centre - half - kerb, y, centre - half, y + 1, paint);
            dc.drawRect(centre + half, y, centre + half + kerb, y + 1, paint);
            if (band) {
                paint.setColor(0xD0FFFFFF);
                dc.drawRect(centre - 0.5f - t, y, centre + 0.5f + t, y + 1, paint);
            }
        }
        // an original open-wheel racer from behind, leaning into the bends
        float cx = W / 2f - sway * 6, cy = H - 1;
        float lean = sway * 4;
        int saved = dc.save();
        dc.rotate(lean, cx, cy);
        paint.setColor(0xFFFFFFFF);
        dc.drawRect(cx - 13, cy - 15, cx + 13, cy - 12, paint);              // rear wing
        paint.setColor(0xB0FFFFFF);
        dc.drawRect(cx - 12, cy - 12, cx - 10, cy - 8, paint);               // wing posts
        dc.drawRect(cx + 10, cy - 12, cx + 12, cy - 8, paint);
        paint.setColor(0xD8FFFFFF);
        path.reset();                                                       // engine cover
        path.moveTo(cx - 6, cy - 3);
        path.lineTo(cx + 6, cy - 3);
        path.lineTo(cx + 3, cy - 13);
        path.lineTo(cx - 3, cy - 13);
        path.close();
        dc.drawPath(path, paint);
        paint.setColor(0xFFFFFFFF);
        dc.drawCircle(cx, cy - 15, 2.4f, paint);                            // helmet
        for (int s = -1; s <= 1; s += 2) {                                  // rear tyres, tread rolling
            float tx = cx + s * 10;
            paint.setColor(0x90FFFFFF);
            dc.drawRect(tx - 4, cy - 9, tx + 4, cy + 1, paint);
            paint.setColor(0x40FFFFFF);
            for (int k = 0; k < 3; k++) {
                float ty = cy - 9 + ((road * 3 + k * 3.3f) % 10);
                dc.drawRect(tx - 4, ty, tx + 4, ty + 1, paint);
            }
        }
        paint.setColor(0xF0FFFFFF);
        dc.drawRect(cx - 7, cy - 4, cx + 7, cy, paint);                      // diffuser
        if (p.bass > 0.6f) {                                                // exhaust flash on the bass
            paint.setColor(0xFFFFFFFF);
            dc.drawCircle(cx, cy - 2, 1 + p.bass, paint);
        }
        dc.restoreToCount(saved);
    }

    // ---- 2: spinning cube over a grid ----

    private float spinA, spinB, gridRun;
    private final float[] cx3 = new float[8], cy3 = new float[8];

    private void cube(float dt, int top, VizPainter p) {
        spinA += dt * (0.6f + 2.2f * p.vu);
        spinB += dt * (0.35f + 1.2f * p.vu);
        gridRun += dt * (0.5f + 2 * p.vu);
        float hz = top + (H - top) * 0.45f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.8f);
        paint.setColor(0x70FFFFFF);
        for (int i = -14; i <= 14; i++) dc.drawLine(W / 2f + i * 1.5f, hz, W / 2f + i * 12, H + 2, paint);
        for (int k = 0; k < 7; k++) {
            float d = ((k + gridRun) % 7) / 7f;
            float y = hz + (H - hz) * d * d;
            paint.setAlpha(Math.round(40 + 120 * d));
            dc.drawLine(0, y, W, y, paint);
        }
        float s = (H - top) * (0.75f + 0.35f * p.bass);
        float ccx = W / 2f, ccy = top + (H - top) * 0.45f;
        int n = 0;
        for (int x = -1; x <= 1; x += 2)
            for (int y = -1; y <= 1; y += 2)
                for (int z = -1; z <= 1; z += 2) {
                    double X = x * Math.cos(spinA) - z * Math.sin(spinA), Z = x * Math.sin(spinA) + z * Math.cos(spinA);
                    double Y = y * Math.cos(spinB) - Z * Math.sin(spinB);
                    Z = y * Math.sin(spinB) + Z * Math.cos(spinB);
                    float f = (float) (3.2 / (Z + 4.5));
                    cx3[n] = ccx + (float) X * f * s * 0.5f;
                    cy3[n] = ccy + (float) Y * f * s * 0.5f;
                    n++;
                }
        paint.setStrokeWidth(1.1f);
        paint.setColor(0xFFFFFFFF);
        for (int i = 0; i < 8; i++)
            for (int j = i + 1; j < 8; j++)
                if (Integer.bitCount(i ^ j) == 1) dc.drawLine(cx3[i], cy3[i], cx3[j], cy3[j], paint);
        paint.setStyle(Paint.Style.FILL);
    }

    // ---- 3: pistons ----

    private float crank;

    private void pistons(float dt, int top, VizPainter p) {
        // one bank of a V8; with the Jeep connected the crank turns with the rpm, slowed so you can see it
        float rate = p.rpm != null ? (float) (p.rpm / 60.0) * 0.12f : 0.6f + 2.5f * p.vu;
        crank += dt * rate * (float) (2 * Math.PI);
        float hh = H - top;
        float[] phase = {0, 1.5f, 4.7f, 3.1f};
        for (int k = 0; k < 4; k++) {
            float x = 16 + k * 32, a = crank + phase[k];
            float r = hh * 0.16f, rod = hh * 0.38f;
            float pinY = top + hh * 0.86f, crankX = x + r * (float) Math.sin(a), crankY = pinY - r * (float) Math.cos(a);
            float py = crankY - (float) Math.sqrt(rod * rod - Math.pow(crankX - x, 2));
            paint.setColor(0x60FFFFFF);                                     // cylinder walls and head
            dc.drawRect(x - 10, top + 1, x - 9, pinY - r, paint);
            dc.drawRect(x + 9, top + 1, x + 10, pinY - r, paint);
            dc.drawRect(x - 10, top, x + 10, top + 1, paint);
            float pTop = py - hh * 0.22f;
            boolean fire = Math.cos(a) > 0.92 && p.bass > 0.35f;            // a spark at the top, on the bass
            if (fire) {
                paint.setColor(0xFFFFFFFF);
                dc.drawCircle(x, top + 2, 1.5f + p.bass * 1.5f, paint);
            }
            paint.setColor(0xF0FFFFFF);                                     // piston with ring grooves
            dc.drawRect(x - 8, pTop, x + 8, py + 1, paint);
            paint.setColor(0x60FFFFFF);
            dc.drawRect(x - 8, pTop + 1, x + 8, pTop + 2, paint);
            dc.drawRect(x - 8, pTop + 3, x + 8, pTop + 4, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setColor(0xC0FFFFFF);
            dc.drawLine(x, py, crankX, crankY, paint);                       // connecting rod
            paint.setStrokeWidth(1);
            paint.setColor(0x70FFFFFF);
            dc.drawCircle(x, pinY, r, paint);                                // crank circle
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            dc.drawCircle(crankX, crankY, 1.2f, paint);
        }
    }

    // ---- 4: spinning shapes ----

    private float turn;

    private void shapes(float dt, int top, VizPainter p) {
        turn += dt * (0.4f + 1.6f * p.vu);
        float cy = top + (H - top) / 2f, hh = (H - top) / 2f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        for (int k = 0; k < 7; k++) {
            int sides = 3 + (k + (int) (turn * 0.3f)) % 4;
            float level = p.bar(k * p.shown / 7);
            float r = hh * (0.25f + k * 0.17f) * (0.8f + 0.5f * level);
            float a = turn * (k % 2 == 0 ? 1 : -1.3f) + k * 0.4f;
            path.reset();
            for (int j = 0; j <= sides; j++) {
                double t = a + j * 2 * Math.PI / sides;
                float x = W / 2f + r * 2.6f * (float) Math.cos(t), y = cy + r * (float) Math.sin(t);
                if (j == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            paint.setColor(Math.round(255 - k * 22) << 24 | 0xFFFFFF);
            dc.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        for (int k = 0; k < 12; k++) {                                      // sparkles out on the beat
            double t = turn * 0.7 + k * Math.PI / 6;
            float r = hh * (1.2f + 1.4f * p.beat);
            dot(Math.round(W / 2f + r * 2.6f * (float) Math.cos(t)), Math.round(cy + r * (float) Math.sin(t)), 200);
        }
    }

    // ---- 5 and 6: level meters ----

    private final float[] peak = new float[32], hold = new float[32];
    private float levL, levR, pkL, pkR;

    private void meter1(float dt, int top, VizPainter p) {
        int rows = (H - top) / 2, cols = 32;
        for (int col = 0; col < cols; col++) {
            float v = Math.max(0, Math.min(1, p.bar(col * p.shown / cols)));
            int lit = Math.round(v * rows);
            if (lit >= peak[col]) {
                peak[col] = lit;
                hold[col] = 0.5f;
            } else if ((hold[col] -= dt) <= 0) peak[col] = Math.max(0, peak[col] - dt * rows * 0.7f);
            float x = col * 4;
            for (int r = 0; r < lit; r++) {
                paint.setColor((r >= rows - 3 ? 0xFF : 0xC8) << 24 | 0xFFFFFF);
                dc.drawRect(x, H - 1 - r * 2, x + 3, H - r * 2, paint);
            }
            int pk = Math.round(peak[col]);
            if (pk > lit) dot(x, H - 1 - (pk - 1) * 2, 255);
            if (pk > lit) dot(x + 1, H - 1 - (pk - 1) * 2, 255);
            if (pk > lit) dot(x + 2, H - 1 - (pk - 1) * 2, 255);
        }
    }

    private void meter2(float dt, int top, VizPainter p) {
        // two long dotted bars with a scale between, like a tape deck's: low and high halves of the music
        float lo = 0, hi = 0;
        int half = Math.max(1, p.shown / 2);
        for (int j = 0; j < half; j++) lo += p.bar(j);
        for (int j = half; j < p.shown; j++) hi += p.bar(j);
        lo = Math.min(1, lo / half * 1.4f);
        hi = Math.min(1, hi / Math.max(1, p.shown - half) * 1.8f);
        levL = Math.max(lo, levL - dt * 1.5f);
        levR = Math.max(hi, levR - dt * 1.5f);
        pkL = Math.max(levL, pkL - dt * 0.4f);
        pkR = Math.max(levR, pkR - dt * 0.4f);
        float hh = H - top, barH = Math.max(3, Math.round(hh * 0.28f));
        float y1 = top + Math.round(hh * 0.12f), y2 = H - barH - Math.round(hh * 0.1f);
        text("L", 0, y1 + (barH - 7) / 2f);
        text("R", 0, y2 + (barH - 7) / 2f);
        bar(y1, barH, levL, pkL);
        bar(y2, barH, levR, pkR);
        float sy = (y1 + barH + y2) / 2f;                                   // the scale between
        for (int k = 0; k <= 10; k++) dot(Math.round(8 + k * 11.8f), Math.round(sy), k >= 8 ? 255 : 150);
        for (int x = 8; x < W; x += 2) dot(x, Math.round(sy) + 1, 60);
    }

    private void bar(float y, float h, float lev, float pk) {
        int segs = 40;
        float step = (W - 8) / (float) segs;
        int lit = Math.round(lev * segs), p = Math.min(segs - 1, Math.round(pk * segs));
        for (int k = 0; k < segs; k++) {
            float x = 8 + k * step;
            int a = k < lit ? (k >= segs * 0.8f ? 0xFF : 0xD0) : k == p ? 0xFF : 0x18;
            paint.setColor(a << 24 | 0xFFFFFF);
            dc.drawRect(x, y, x + step - 1, y + h, paint);
        }
    }
}
