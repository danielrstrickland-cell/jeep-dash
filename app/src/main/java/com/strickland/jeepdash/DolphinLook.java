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
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;

import com.strickland.jeepdash.core.VizTune;

import java.util.Random;

/**
 * Early-2000s head-unit dolphins, full screen, on an organic-EL style dot display: a swimmer kicking along
 * underwater with dolphins, light rays, bubbles and a rolling surface, and a grainy dot level meter along the
 * bottom. Dolphins leap clear of the water on bass hits, higher the harder the hit, with a splash.
 *
 * The scene is drawn as brightness only into a small bitmap, one bitmap pixel per display dot, then blown up
 * with hard edges, a soft halo and a dot mask, and tinted: classic OEL aqua, one of four P9000-style colours,
 * or the colour profile. All shapes are original. Plain drawing, light on the processor, so it runs anywhere.
 */
final class DolphinLook implements VizPainter.Extra {
    private static final int TARGET_DOTS = 192;                         // dots across the screen
    private static final int OEL = 0xFF2EF2C2;
    private static final int[] P9000 = {0xFF3A7BFF, 0xFF39FF8A, 0xFFFFD84A, 0xFFFF9A2E};
    /** The dolphin's shape along its body, snout (0) to tail stock (1): back and belly half-thickness. */
    private static final float[] S = {0, 0.05f, 0.12f, 0.2f, 0.35f, 0.55f, 0.75f, 0.9f, 1};
    private static final float[] BACK = {0, 0.03f, 0.08f, 0.115f, 0.135f, 0.115f, 0.068f, 0.038f, 0.026f};
    private static final float[] BELLY = {0, 0.024f, 0.055f, 0.092f, 0.118f, 0.092f, 0.052f, 0.027f, 0.021f};
    private static final int DOLPHINS = 3, BUBBLES = 40, DROPS = 60, RINGS = 8;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint out = new Paint();
    private final Path path = new Path();
    private final Random rnd = new Random(7);
    private final Matrix m = new Matrix();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    private Bitmap dots, halo, grain, tile;
    private Canvas dc, hc;
    private BitmapShader mask;
    private int W, H, cell, lastW, lastH;
    private float ox, oy;

    // dolphins: position (dots), depth (0..1 of the water), size, brightness, tail phase, jump 0..1, jump height
    private final float[] dx = new float[DOLPHINS], depth = {0.25f, 0.62f, 0.45f}, size = {1, 0.9f, 0.62f};
    private final float[] bright = {255, 235, 120}, tail = new float[DOLPHINS], jump = new float[DOLPHINS];
    private final float[] high = new float[DOLPHINS], prevY = new float[DOLPHINS];
    private final float[] bx = new float[BUBBLES], by = new float[BUBBLES], br = new float[BUBBLES], bl = new float[BUBBLES];
    private final float[] px = new float[DROPS], py = new float[DROPS], pvx = new float[DROPS], pvy = new float[DROPS], pl = new float[DROPS];
    private final float[] rx = new float[RINGS], rl = new float[RINGS];
    private final float[] peak = new float[64];
    private float wave, swim, sx = 0.35f, ray, lastBeat, cool, puff;
    private boolean started;
    private static final int N = 18;
    private final float[] yc = new float[N + 1], xs = new float[N + 1];
    private LinearGradient waterFill, rays;
    private float gradTop = -1, gradBottom = -1;

    @Override
    public void draw(Canvas c, int w, int h, float dt, float seconds, VizPainter p) {
        int look = VizTune.DOLPHINS;
        dt = Math.min(dt, 0.1f);
        setup(w, h);
        int tint = tint(p);
        boolean meter = p.tune.on(look, "meter");
        int meterH = meter ? Math.round(H * 0.2f) : 0;
        float sceneB = H - meterH - (meter ? 2 : 0);                       // bottom of the sea

        dots.eraseColor(0);
        float music = 0.6f + 1.4f * p.vu;
        float surf = sceneB * 0.3f;
        wave += dt * (1.2f + 2.5f * p.vu);
        ray += dt * 0.4f;
        sea(surf, sceneB, p);
        floor(sceneB, seconds);
        bubbles(dt, surf, sceneB);

        // a bass hit sends a dolphin leaping, the nearer ones first
        cool -= dt;
        boolean hit = p.beat > 0.9f && lastBeat <= 0.9f;
        lastBeat = p.beat;
        float jumpK = p.tune.get(look, "jump");
        if (hit && cool <= 0 && jumpK > 0.02f) {
            int pick = -1;
            for (int i = 0; i < DOLPHINS; i++)
                if (jump[i] <= 0 && dx[i] > W * 0.1f && dx[i] < W * 0.8f && (pick < 0 || size[i] > size[pick])) pick = i;
            if (pick >= 0) {
                jump[pick] = 0.0001f;
                high[pick] = Math.min(2.4f, (0.45f + p.bass) * jumpK);
                cool = 0.35f;
            }
        }

        swim += dt * music;
        drawDolphin(2, dt, music, surf, sceneB);                         // the far one, behind the swimmer
        if (p.tune.on(look, "swimmer")) swimmer(dt, music, surf, sceneB);
        drawDolphin(1, dt, music, surf, sceneB);
        drawDolphin(0, dt, music, surf, sceneB);
        splash(dt, surf);
        if (meter) meter(dt, H - meterH, p);

        // on screen: unlit dots, a soft halo, the dots themselves, then the black gaps between them
        c.drawColor(0xFF000000);
        dst.set(ox, oy, ox + W * cell, oy + H * cell);
        boolean grid = p.tune.on(look, "grid");
        out.setShader(null);
        out.setXfermode(null);
        if (grid) {
            out.setColor((tint & 0x00FFFFFF) | 0x12000000);
            c.drawRect(dst, out);
        }
        float glow = p.tune.get(look, "halo");
        if (glow > 0.01f) {
            hc.drawColor(0, PorterDuff.Mode.CLEAR);
            src.set(0, 0, halo.getWidth(), halo.getHeight());
            out.setFilterBitmap(true);
            out.setColor(0xFFFFFFFF);
            hc.drawBitmap(dots, null, src, out);
            out.setColor(tint);
            out.setAlpha(Math.min(255, Math.round(150 * glow * (0.8f + 0.4f * p.bass))));
            c.drawBitmap(halo, null, dst, out);
        }
        out.setFilterBitmap(false);
        out.setColor(tint);
        c.drawBitmap(dots, null, dst, out);
        out.setColor(0xFFFFFFFF);
        c.drawBitmap(grain, null, dst, out);                               // uneven dots, like a real panel
        if (grid) {
            m.setTranslate(ox, oy);
            mask.setLocalMatrix(m);
            out.setShader(mask);
            c.drawRect(0, 0, w, h, out);
            out.setShader(null);
        }
    }

    private int tint(VizPainter p) {
        int mode = Math.round(p.tune.get(VizTune.DOLPHINS, "color"));
        if (mode == 1) return P9000[Math.max(0, Math.min(3, Math.round(p.tune.get(VizTune.DOLPHINS, "tint"))))];
        if (mode == 2) return p.color(1) | 0xFF000000;
        return OEL;
    }

    /** Sizes the dot display to the screen: whole screen pixels per dot, so the dot mask lines up. */
    private void setup(int w, int h) {
        if (dots != null && w == lastW && h == lastH) return;
        lastW = w;
        lastH = h;
        cell = Math.max(3, Math.round(w / (float) TARGET_DOTS));
        W = (w + cell - 1) / cell;
        H = (h + cell - 1) / cell;
        ox = (w - W * cell) / 2f;
        oy = (h - H * cell) / 2f;
        dots = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
        dc = new Canvas(dots);
        halo = Bitmap.createBitmap(Math.max(1, W / 3), Math.max(1, H / 3), Bitmap.Config.ALPHA_8);
        hc = new Canvas(halo);
        grain = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Random g = new Random(11);
        int[] px = new int[W * H];
        for (int i = 0; i < px.length; i++) px[i] = (g.nextInt(46)) << 24;   // black at 0..18%
        grain.setPixels(px, 0, W, 0, 0, W, H);
        tile = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888);
        Canvas t = new Canvas(tile);
        t.drawColor(0xFF000000);
        Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
        hole.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        float gap = Math.max(1, cell * 0.2f), r = cell * 0.22f;
        t.drawRoundRect(gap / 2, gap / 2, cell - gap / 2, cell - gap / 2, r, r, hole);
        mask = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        if (!started) {
            started = true;
            for (int i = 0; i < DOLPHINS; i++) dx[i] = W * (0.15f + 0.33f * i);
            for (int i = 0; i < BUBBLES; i++) bl[i] = 0;
        }
    }

    // ---- the water ----

    private float surfaceY(float x, float surf) {
        return surf + (float) (Math.sin(x * 0.07f + wave) * 1.4f + Math.sin(x * 0.19f - wave * 1.6f) * 0.6f);
    }

    private void sea(float surf, float bottom, VizPainter p) {
        // faint water below the surface
        path.reset();
        path.moveTo(0, surfaceY(0, surf));
        for (int x = 2; x <= W; x += 2) path.lineTo(x, surfaceY(x, surf));
        path.lineTo(W, bottom);
        path.lineTo(0, bottom);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        if (surf != gradTop || bottom != gradBottom) {
            gradTop = surf;
            gradBottom = bottom;
            waterFill = new LinearGradient(0, surf, 0, bottom, 0x30FFFFFF, 0x0AFFFFFF, Shader.TileMode.CLAMP);
            rays = new LinearGradient(0, surf, 0, bottom, 0x50FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        }
        paint.setShader(waterFill);
        dc.drawPath(path, paint);
        // light rays slanting down from the surface, swaying
        paint.setShader(rays);
        for (int k = 0; k < 5; k++) {
            float x0 = W * (0.08f + 0.21f * k) + (float) Math.sin(ray + k * 1.7f) * W * 0.03f;
            float wd = W * (0.025f + 0.012f * (k % 3));
            float lean = (bottom - surf) * 0.35f;
            path.reset();
            path.moveTo(x0, surf);
            path.lineTo(x0 + wd, surf);
            path.lineTo(x0 + wd * 2.2f - lean, bottom);
            path.lineTo(x0 - lean, bottom);
            path.close();
            dc.drawPath(path, paint);
        }
        paint.setShader(null);
        // the surface itself, rolling harder when the music is loud
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setColor(0xDDFFFFFF);
        path.reset();
        path.moveTo(0, surfaceY(0, surf));
        float amp = 1 + 1.5f * p.vu;
        for (int x = 1; x <= W; x++)
            path.lineTo(x, surf + (surfaceY(x, surf) - surf) * amp);
        dc.drawPath(path, paint);
        // a few glints on the swell
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFFFFF);
        for (int k = 0; k < 6; k++) {
            float gx = (k * W / 6f + wave * 6) % W;
            dc.drawRect(gx, surf - 3 - (k % 2), gx + 1, surf - 2 - (k % 2), paint);
        }
    }

    private void floor(float bottom, float seconds) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x60FFFFFF);
        path.reset();
        path.moveTo(0, bottom);
        for (int x = 0; x <= W; x += 3)
            path.lineTo(x, bottom - 3 - (float) (Math.sin(x * 0.11f) * 1.5f + Math.sin(x * 0.037f + 1) * 2));
        path.lineTo(W, bottom);
        path.close();
        dc.drawPath(path, paint);
        // seaweed swaying in the current
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(0x90FFFFFF);
        for (int k = 0; k < 7; k++) {
            float x0 = W * (0.06f + 0.14f * k) + (k % 2) * 5, tall = 6 + (k * 5) % 9;
            path.reset();
            path.moveTo(x0, bottom - 3);
            for (int s = 1; s <= 4; s++) {
                float yy = bottom - 3 - tall * s / 4f;
                path.lineTo(x0 + (float) Math.sin(seconds * 1.3f + k + s * 0.8f) * s * 0.8f, yy);
            }
            dc.drawPath(path, paint);
        }
    }

    private void bubbles(float dt, float surf, float bottom) {
        puff -= dt;
        if (rnd.nextFloat() < dt * 2.5f) bubble(W * rnd.nextFloat(), bottom - 4, 0.6f + rnd.nextFloat() * 0.6f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.7f);
        paint.setColor(0xB0FFFFFF);
        for (int i = 0; i < BUBBLES; i++) {
            if (bl[i] <= 0) continue;
            by[i] -= dt * (6 + br[i] * 6);
            bx[i] += (float) Math.sin(by[i] * 0.5f + i) * dt * 3;
            if (by[i] < surf + 1) {
                bl[i] = 0;
                continue;
            }
            dc.drawCircle(bx[i], by[i], br[i], paint);
        }
    }

    private void bubble(float x, float y, float r) {
        for (int i = 0; i < BUBBLES; i++)
            if (bl[i] <= 0) {
                bx[i] = x;
                by[i] = y;
                br[i] = r;
                bl[i] = 1;
                return;
            }
    }

    // ---- the dolphins ----

    private void drawDolphin(int i, float dt, float music, float surf, float bottom) {
        float len = (bottom - surf) * 0.62f * size[i];
        float water = bottom - surf - len * 0.3f;
        float speed = W * 0.07f * music * (0.7f + 0.3f * size[i]);
        float base = surf + len * 0.2f + depth[i] * water + (float) Math.sin(swim * 0.9f + i * 2.1f) * len * 0.08f;
        float y = base, vy = (float) Math.cos(swim * 0.9f + i * 2.1f) * len * 0.08f * 0.9f * music;
        if (jump[i] > 0) {
            float dur = 1.0f + 0.25f * high[i];
            jump[i] += dt / dur;
            if (jump[i] >= 1) jump[i] = 0;
            else {
                float up = base - surf + len * 0.55f * high[i] + len * 0.2f;
                y = base - up * (float) Math.sin(Math.PI * jump[i]);
                vy = -up * (float) (Math.PI * Math.cos(Math.PI * jump[i])) / dur;
                speed *= 1.5f;
            }
        }
        // a splash where it breaks the surface, going out and coming back in
        if (prevY[i] != 0 && (prevY[i] - surf) * (y - surf) < 0 && jump[i] > 0) splashAt(dx[i], surf, size[i]);
        prevY[i] = y;
        dx[i] += speed * dt;
        if (dx[i] > W + len) {
            dx[i] = -len;
            jump[i] = 0;
            depth[i] = Math.max(0.1f, Math.min(0.85f, depth[i] + (rnd.nextFloat() - 0.5f) * 0.3f));
        }
        tail[i] += dt * (5 + 5 * music) * (jump[i] > 0 ? 0.4f : 1);
        float angle = (float) Math.toDegrees(Math.atan2(vy, speed));
        int a = Math.round(bright[i] * (y < surf ? 1 : 0.92f));
        dolphin(dx[i], y, len, angle, tail[i], a);
        if (jump[i] <= 0 && i < 2 && rnd.nextFloat() < dt * 0.4f) bubble(dx[i] + len * 0.3f, y - len * 0.08f, 0.6f);
    }

    private static float at(float[] v, float s) {
        for (int k = 1; k < S.length; k++)
            if (s <= S[k]) {
                float t = (s - S[k - 1]) / (S[k] - S[k - 1]);
                return v[k - 1] + (v[k] - v[k - 1]) * t;
            }
        return v[v.length - 1];
    }

    /** An original dolphin, nose to the right, in body lengths; its tail beats up and down as it swims. */
    private void dolphin(float x, float y, float len, float angle, float phase, int alpha) {
        int saved = dc.save();
        dc.translate(x, y);
        dc.rotate(angle);
        dc.scale(len, len);
        final int n = N;
        float[] yc = this.yc, xs = this.xs;
        for (int k = 0; k <= n; k++) {
            float s = k / (float) n;
            xs[k] = 0.5f - s * 0.9f;
            yc[k] = 0.06f * s * s * (float) Math.sin(phase - 3 * s);
        }
        path.reset();
        path.moveTo(xs[0], yc[0]);
        for (int k = 1; k <= n; k++) {
            float s = k / (float) n;
            float top = yc[k] - at(BACK, s);
            if (k == Math.round(n * 0.4f)) {                                // the dorsal fin, swept back
                float s2 = 0.64f;
                float fx = 0.5f - s2 * 0.9f, fy = yc[k] - at(BACK, s) - 0.12f;
                path.lineTo(xs[k], top);
                path.quadTo(xs[k] - 0.02f, fy + 0.04f, fx, fy);
                path.quadTo(fx + 0.02f, fy + 0.07f, 0.5f - 0.56f * 0.9f, yc[k] - at(BACK, 0.56f) + 0.005f);
                continue;
            }
            if (s > 0.4f && s < 0.56f) continue;
            path.lineTo(xs[k], top);
        }
        float ty = yc[n], tx = xs[n];
        float flick = 0.05f * (float) Math.sin(phase - 3.3f);
        path.lineTo(tx - 0.07f, ty - 0.1f + flick);                       // the flukes
        path.quadTo(tx - 0.045f, ty, tx - 0.075f, ty + 0.09f + flick);
        path.lineTo(tx, ty + at(BELLY, 1));
        for (int k = n - 1; k >= 0; k--) path.lineTo(xs[k], yc[k] + at(BELLY, k / (float) n));
        path.close();
        // a flipper under the chest
        float fs = 0.28f, fxp = 0.5f - fs * 0.9f, fyp = 0.06f * fs * fs * (float) Math.sin(phase - 3 * fs) + at(BELLY, fs);
        path.moveTo(fxp + 0.03f, fyp - 0.01f);
        path.quadTo(fxp - 0.02f, fyp + 0.05f, fxp - 0.08f, fyp + 0.07f);
        path.lineTo(fxp - 0.04f, fyp - 0.01f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(alpha << 24 | 0xFFFFFF);
        dc.drawPath(path, paint);
        // the eye and the line of the mouth
        dc.drawCircle(0.5f - 0.15f * 0.9f, yc[3] - 0.012f, 0.016f, cut);
        cut.setStyle(Paint.Style.STROKE);
        cut.setStrokeWidth(0.012f);
        dc.drawLine(0.5f, 0.004f, 0.5f - 0.09f, 0.012f, cut);
        cut.setStyle(Paint.Style.FILL);
        dc.restoreToCount(saved);
    }

    // ---- the swimmer ----

    private void swimmer(float dt, float music, float surf, float bottom) {
        float len = (bottom - surf) * 0.62f;
        sx += dt * 0.02f * (music - 0.9f);                                 // drifts with the music, stays in view
        if (sx > 0.62f) sx = 0.62f;
        if (sx < 0.28f) sx = 0.28f;
        float x = W * sx, y = surf + (bottom - surf) * 0.47f + (float) Math.sin(swim * 0.7f) * len * 0.04f;
        float kick = swim * 7, stroke = swim * 2.6f;
        int saved = dc.save();
        dc.translate(x, y);
        dc.rotate((float) Math.sin(swim * 0.7f + 1.2f) * 4);
        dc.scale(len, len);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xF0FFFFFF);
        // far arm first, dimmer
        arm(stroke + (float) Math.PI, 0.6f);
        paint.setColor(0xF0FFFFFF);
        paint.setStrokeWidth(0.15f);
        dc.drawLine(0.26f, 0, -0.04f, 0.015f, paint);                     // body
        leg(kick, 0.7f);
        leg(kick + (float) Math.PI, 1);
        paint.setStyle(Paint.Style.FILL);
        dc.drawCircle(0.37f, -0.03f, 0.075f, paint);                      // head
        dc.drawRect(0.33f, -0.1f, 0.4f, -0.075f, paint);                  // goggle strap / hair line
        dc.drawCircle(0.41f, -0.035f, 0.016f, cut);                       // goggles
        paint.setStyle(Paint.Style.STROKE);
        arm(stroke, 1);
        dc.restoreToCount(saved);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
        if (puff <= 0) {                                                   // breath bubbles
            puff = 1.4f + rnd.nextFloat();
            for (int k = 0; k < 3; k++) bubble(x + len * 0.4f + k, y - len * 0.08f - k * 1.5f, 0.5f + 0.3f * k);
        }
    }

    /** One arm of a front crawl: reach forward over the head, pull down and back under the body. */
    private void arm(float a, float shade) {
        paint.setAlpha(Math.round(240 * shade));
        paint.setStrokeWidth(0.075f);
        float sx0 = 0.24f, sy0 = -0.01f;
        float ex = sx0 + 0.16f * (float) Math.cos(a), ey = sy0 + 0.09f * (float) Math.sin(a);
        float hx = ex + 0.15f * (float) Math.cos(a - 0.35f), hy = ey + 0.1f * (float) Math.sin(a - 0.35f);
        dc.drawLine(sx0, sy0, ex, ey, paint);
        dc.drawLine(ex, ey, hx, hy, paint);
    }

    /** One leg of a flutter kick from the hip, the knee bending a little. */
    private void leg(float a, float shade) {
        paint.setAlpha(Math.round(240 * shade));
        paint.setStrokeWidth(0.09f);
        float hx = -0.04f, hy = 0.015f;
        float t = (float) Math.sin(a) * 0.32f;
        float kx = hx - 0.19f * (float) Math.cos(t), ky = hy + 0.19f * (float) Math.sin(t);
        float t2 = t + 0.25f + (float) Math.sin(a - 0.8f) * 0.2f;
        float fx = kx - 0.19f * (float) Math.cos(t2), fy = ky + 0.19f * (float) Math.sin(t2);
        dc.drawLine(hx, hy, kx, ky, paint);
        dc.drawLine(kx, ky, fx, fy, paint);
        paint.setStrokeWidth(0.04f);
        dc.drawLine(fx, fy, fx - 0.06f, fy + 0.02f, paint);              // pointed toes
    }

    // ---- splashes ----

    private void splashAt(float x, float surf, float scale) {
        int made = 0;
        for (int i = 0; i < DROPS && made < 10 * scale; i++)
            if (pl[i] <= 0) {
                px[i] = x + (rnd.nextFloat() - 0.5f) * 6;
                py[i] = surf - 1;
                pvx[i] = (rnd.nextFloat() - 0.5f) * 30;
                pvy[i] = -(18 + rnd.nextFloat() * 22) * scale;
                pl[i] = 0.7f + rnd.nextFloat() * 0.4f;
                made++;
            }
        for (int i = 0; i < RINGS; i++)
            if (rl[i] <= 0) {
                rx[i] = x;
                rl[i] = 1;
                break;
            }
    }

    private void splash(float dt, float surf) {
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < DROPS; i++) {
            if (pl[i] <= 0) continue;
            pl[i] -= dt;
            pvy[i] += 70 * dt;
            px[i] += pvx[i] * dt;
            py[i] += pvy[i] * dt;
            if (py[i] > surf + 1) {
                pl[i] = 0;
                continue;
            }
            paint.setColor(Math.round(255 * Math.min(1, pl[i] * 2)) << 24 | 0xFFFFFF);
            dc.drawRect(px[i], py[i], px[i] + 1, py[i] + 1, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.9f);
        for (int i = 0; i < RINGS; i++) {
            if (rl[i] <= 0) continue;
            rl[i] -= dt / 0.9f;
            float age = 1 - rl[i], r = 2 + age * 16;
            paint.setColor(Math.round(200 * Math.max(0, rl[i])) << 24 | 0xFFFFFF);
            dc.drawOval(rx[i] - r, surf - r * 0.16f, rx[i] + r, surf + r * 0.16f, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    // ---- the level meter ----

    private void meter(float dt, int top, VizPainter p) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x80FFFFFF);
        for (int x = 1; x < W; x += 2) dc.drawRect(x, top - 2, x + 1, top - 1, paint);   // dotted divider
        int cols = Math.min(peak.length, (W - 2) / 4), rows = (H - top) / 2;
        float left = (W - cols * 4) / 2f + 0.5f;
        for (int col = 0; col < cols; col++) {
            float v = Math.max(0, Math.min(1, p.bar(col * p.shown / cols)));
            int lit = Math.round(v * rows);
            peak[col] = Math.max(peak[col] - dt * rows * 0.6f, lit);
            float x = left + col * 4;
            for (int r = 0; r < lit; r++) {
                float yy = H - 1 - r * 2;
                paint.setColor((r > rows * 0.8f ? 0xFF : 0xE0) << 24 | 0xFFFFFF);
                dc.drawRect(x, yy - 1, x + 3, yy, paint);
            }
            int pk = Math.round(peak[col]);
            if (pk > lit && pk > 0) {
                paint.setColor(0xFFFFFFFF);
                float yy = H - 1 - (pk - 1) * 2;
                dc.drawRect(x, yy - 1, x + 3, yy, paint);
            }
        }
    }
}
