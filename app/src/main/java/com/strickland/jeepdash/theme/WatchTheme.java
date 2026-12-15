package com.strickland.jeepdash.theme;

import android.content.SharedPreferences;
import android.content.res.Resources;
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
import android.graphics.SweepGradient;

import com.strickland.jeepdash.core.GaugeSpec;
import com.strickland.jeepdash.core.GaugeType;
import com.strickland.jeepdash.core.Param;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The Cayenne's skeleton-watch look (the owner's approved mockup): the tachometer is an open-worked watch whose
 * movement turns with the revs (rose-gold wheels, a beating balance with its hairspring, bridges with Geneva
 * stripes and polished bevels, ruby jewels, blued screws) under a machined, knurled bezel and sapphire glass.
 * Sub-dials sit in the tach's open dial; smaller watches stand either side; a sapphire window shows the gear.
 * Original artwork, no maker's name or badge.
 *
 * Made for the head unit (MT8163): everything that does not move is drawn once into pictures at the screen's
 * own pixel size; each frame only turns those pictures and draws the hands. Detail runs Auto (full detail, down
 * to light when the dash takes too long to draw), Full or Light; a small badge in the corner shows the choice
 * and the frame rate and time, and a tap on it changes it.
 */
public final class WatchTheme implements Theme {
    public static final String PREF_DETAIL = "watch_detail";
    private static final String[] DETAILS = {"auto", "full", "light"};

    private static final int INK = 0xff0b0c0e, WHITE = 0xfff3f1ec, GREY = 0xff8e8b84, RED = 0xffd81b2c,
            BLUE = 0xff2c4fb8, BLUE_HI = 0xff7c9cff;
    private static final int[] STEEL = {0xffeef0f3, 0xff7c818a, 0xffd8dbe0, 0xff5c6169, 0xffe6e9ed, 0xff6f747c, 0xffeef0f3};
    private static final int[] GOLD = {0xfff2c6a6, 0xffb9785a, 0xffe9b590, 0xff9c6046, 0xfff2c6a6, 0xffb0704f, 0xfff2c6a6};

    /** Open-worked dial radius, as a share of the tach's radius. */
    private static final float OPEN = 0.60f;
    /** The train: x, y, radius (share of R), teeth, turn ratio, steel (1) or gold (0). */
    private static final float[][] TRAIN = {
            {-0.30f, -0.27f, 0.19f, 72, 1.0f, 0},     // barrel
            {0f, 0f, 0.17f, 64, -1.25f, 0},           // centre wheel, under the hands
            {0.26f, -0.23f, 0.12f, 48, 1.8f, 0},      // third
            {0.07f, -0.41f, 0.10f, 40, -2.4f, 0},     // fourth
            {-0.13f, -0.47f, 0.065f, 15, 6.0f, 1},    // escape wheel
            {-0.37f, 0.31f, 0.10f, 36, 0.35f, 1},     // crown wheel
            {0.37f, 0.31f, 0.085f, 30, -0.5f, 0},     // a transmission wheel, lower right
    };
    private static final float[] BALANCE = {0.33f, -0.43f, 0.12f};
    private static final float[][][] BRIDGES = {
            {{-0.585f, -0.06f}, {-0.30f, -0.27f}, {-0.10f, -0.56f}},
            {{0.585f, -0.10f}, {0.26f, -0.23f}, {0.07f, -0.41f}, {-0.13f, -0.47f}, {-0.34f, -0.48f}},
            {{0.54f, -0.22f}, {0.33f, -0.43f}},
            {{-0.57f, 0.22f}, {-0.37f, 0.31f}, {-0.22f, 0.50f}},
            {{0.57f, 0.22f}, {0.37f, 0.31f}, {0.22f, 0.50f}},
    };
    private static final float[] BRIDGE_W = {0.07f, 0.05f, 0.05f, 0.045f, 0.045f};
    /** A side watch's smaller movement, the same parts in fewer pieces (shares of its own radius). */
    private static final float[][] SIDE_TRAIN = {
            {-0.24f, -0.20f, 0.15f, 48, 1.0f, 0},
            {0.22f, -0.24f, 0.11f, 40, -1.4f, 0},
            {0f, 0f, 0.11f, 36, -1.1f, 0},
            {-0.27f, 0.13f, 0.065f, 15, 5.0f, 1},
    };
    private static final float[] SIDE_BALANCE = {0.27f, 0.08f, 0.11f};
    private static final float[][][] SIDE_BRIDGES = {
            {{-0.55f, -0.04f}, {-0.24f, -0.20f}, {-0.02f, -0.53f}},
            {{0.55f, -0.10f}, {0.27f, 0.08f}, {0.12f, 0.52f}},
    };
    private static final float[] SIDE_BRIDGE_W = {0.06f, 0.05f};

    private final GtTheme chromeLook = new GtTheme();
    private final SharedPreferences prefs;
    private final float density = Math.max(1f, Resources.getSystem().getDisplayMetrics().density);
    private final Map<String, Pics> arts = new HashMap<>();
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF(), badge = new RectF();
    private final Path hair = new Path(), handPath = new Path(), subHand = new Path();
    private final Matrix mx = new Matrix();

    private int detail;                       // index into DETAILS
    private boolean autoLight;                // what Auto picked
    private long lastNs, overSince, underSince;
    private double phase, beat;
    private float avgMs = 8, fps;
    private int frames;
    private long fpsFrom;
    private Double partnerValue;
    private Bitmap carbon;
    private Shader carbonShader;
    private float carbonDensity;

    public WatchTheme(SharedPreferences prefs) {
        this.prefs = prefs;
        String d = prefs == null ? "auto" : prefs.getString(PREF_DETAIL, "auto");
        for (int i = 0; i < DETAILS.length; i++) if (DETAILS[i].equals(d)) detail = i;
        hairspring(hair);
    }

    @Override
    public String id() { return "p_watch"; }

    private boolean light() { return detail == 2 || (detail == 0 && autoLight); }

    /** Auto, then Full, then Light. */
    public void cycleDetail() {
        detail = (detail + 1) % DETAILS.length;
        autoLight = false;
        if (prefs != null) prefs.edit().putString(PREF_DETAIL, DETAILS[detail]).apply();
    }

    @Override public boolean animating() { return true; }

    @Override public long frameDelayMs() { return light() ? 50 : 33; }

    @Override
    public void frameDrawn(long drawNs) {
        float ms = drawNs / 1e6f;
        avgMs = avgMs * 0.9f + ms * 0.1f;
        long now = System.nanoTime();
        frames++;
        if (fpsFrom == 0) fpsFrom = now;
        if (now - fpsFrom > 1_000_000_000L) {
            fps = frames * 1e9f / (now - fpsFrom);
            frames = 0;
            fpsFrom = now;
        }
        if (detail != 0) return;
        // Auto: light after 2 s over 20 ms a frame (the head unit falling behind), full again after 4 s under 9 ms
        if (!autoLight) {
            if (avgMs > 20) { if (overSince == 0) overSince = now; } else overSince = 0;
            if (overSince != 0 && now - overSince > 2_000_000_000L) { autoLight = true; overSince = 0; }
        } else {
            if (avgMs < 9) { if (underSince == 0) underSince = now; } else underSince = 0;
            if (underSince != 0 && now - underSince > 4_000_000_000L) { autoLight = false; underSince = 0; }
        }
    }

    @Override
    public String partnerOf(String paramId) { return com.strickland.jeepdash.core.HoloFace.watchPartner(paramId); }

    @Override
    public void partner(Double value) { partnerValue = value; }

    // ---------------- background: carbon weave under a soft light ----------------

    @Override
    public void drawBackground(Canvas c, float w, float h) {
        if (carbonShader == null || carbonDensity != density) {
            int t = Math.round(16 * density);
            carbon = Bitmap.createBitmap(t * 2, t * 2, Bitmap.Config.ARGB_8888);
            Canvas k = new Canvas(carbon);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
                boolean across = (i + j) % 2 == 0;
                p.setShader(across ? new LinearGradient(0, j * t, 0, j * t + t, 0xff1d1f23, 0xff0b0c0e, Shader.TileMode.CLAMP)
                        : new LinearGradient(i * t, 0, i * t + t, 0, 0xff16181b, 0xff070809, Shader.TileMode.CLAMP));
                k.drawRect(i * t, j * t, i * t + t, j * t + t, p);
            }
            carbonShader = new BitmapShader(carbon, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            Matrix m = new Matrix();
            m.setScale(1 / density, 1 / density);
            m.postRotate(45);
            carbonShader.setLocalMatrix(m);
            carbonDensity = density;
        }
        pt.reset();
        pt.setShader(carbonShader);
        c.drawRect(0, 0, w, h, pt);
        pt.reset();
        pt.setShader(new RadialGradient(w / 2, h * 0.45f, Math.max(w, h) * 0.7f, new int[]{0x00000000, 0x99000000, 0xee000000},
                new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, pt);
    }

    // ---------------- gauges ----------------

    @Override
    public void drawGauge(Canvas c, GaugeSpec g, Param p, Double value, Double shown, boolean flashOn, boolean editing) {
        if (PanelPainter.is(p)) {                      // misfire strip, switch lamps, drive trends, text gauges
            plate(c, g, flashOn);
            PanelPainter.body(c, g.x, g.y, g.x + g.w, g.y + g.h, p, PANEL, editing);
            return;
        }
        Double partner = partnerValue;
        partnerValue = null;
        if (g.type == GaugeType.DIGITAL) window(c, g, p, value, partner, flashOn);
        else if ("rpm".equals(p.id)) {
            tach(c, g, p, shown, flashOn);
            oilLamp(c, g, partner);
        }
        else subDial(c, g, p, value, shown, partner, flashOn);
    }

    /** One gauge's drawn-once pictures. */
    private static final class Pics {
        String sig;
        Bitmap floor, bridges, chapter, glass, balance;
        Bitmap[] gears;
        Shader handSteel;
        float[][] train;
        float[] bal;
        float open;
    }

    private static Art.Scale scaleFor(Param p) {
        Art.Scale s = Art.scale(p);
        if ("rpm".equals(p.id) && p.redLine == null) s.redFrom = Math.min(6500.0, p.max * 0.93);
        if (s.major <= 0) { s.major = (p.max - p.min) / 8; s.minor = s.major / 2; s.labelEvery = s.major * 2; }
        if (s.labelDiv <= 0) s.labelDiv = 1;
        return s;
    }

    private Bitmap canvasBitmap(float sizeDp) {
        int px = Math.max(8, Math.round(sizeDp * density));
        return Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
    }

    /** A canvas on the bitmap with dp units and the origin at its middle. */
    private Canvas centred(Bitmap b) {
        Canvas k = new Canvas(b);
        k.scale(density, density);
        k.translate(b.getWidth() / density / 2, b.getHeight() / density / 2);
        return k;
    }

    private void layer(Canvas c, Bitmap b, float cx, float cy, float half) {
        if (b == null) return;
        r.set(cx - half, cy - half, cx + half, cy + half);
        c.drawBitmap(b, null, r, bmp);
    }

    // ---------------- the tachometer: the whole movement ----------------

    private void tach(Canvas c, GaugeSpec g, Param p, Double shown, boolean flash) {
        float R = Math.min(g.w, g.h) / 2, cx = g.x + g.w / 2, cy = g.y + g.h / 2;
        Art.Scale sc = scaleFor(p);
        Pics a = tachArt(g, p, R, sc);
        lastTachSpec = g;
        boolean light = light();

        long now = System.nanoTime();
        double dt = lastNs == 0 ? 0 : Math.min(0.1, (now - lastNs) / 1e9);
        lastNs = now;
        double rpm = shown == null ? 0 : Math.max(0, shown);
        phase += dt * rpm / 60.0 * 0.012;        // the train runs with the engine
        beat += dt;                               // the balance beats always, like a running watch

        drawMovement(c, a, cx, cy, R, light);
        // the ratchet wheel on the barrel bridge, steel, turning as the barrel winds
        c.save();
        c.translate(cx + TRAIN[0][0] * R, cy + TRAIN[0][1] * R);
        if (!light) c.rotate((float) (-phase * 360 * 0.3 % 360));
        layer(c, a.gears[TRAIN.length], 0, 0, 0.13f * R * 1.12f);
        c.restore();

        layer(c, a.chapter, cx, cy, R);

        // red zone breathing once the revs are in it
        if (sc.redFrom != null && shown != null && shown >= sc.redFrom) {
            float redAt = Art.frac(p, sc.redFrom);
            float pulse = (float) (0.55 + 0.45 * Math.sin(now / 1e9 * 18));
            pt.reset();
            pt.setAntiAlias(true);
            pt.setStyle(Paint.Style.STROKE);
            pt.setStrokeWidth(R * 0.05f);
            pt.setColor(alpha(0xd81b2c, (int) (90 * pulse)));
            float rr = R * 0.877f;
            r.set(cx - rr, cy - rr, cx + rr, cy + rr);
            c.drawArc(r, 135 + 270 * redAt, 270 * (1 - redAt), false, pt);
        }
        if (flash) {
            pt.reset();
            pt.setAntiAlias(true);
            pt.setStyle(Paint.Style.STROKE);
            pt.setStrokeWidth(R * 0.012f);
            pt.setColor(RED);
            c.drawCircle(cx, cy, R * 0.9f, pt);
        }

        lastTachSpec = g;
        pending = a;
        pendX = cx;
        pendY = cy;
        pendR = R;
        pendDeg = shown == null ? Float.NaN : 135 + 270 * Art.frac(p, shown);
    }

    // the tach's hand, hub and glass go on last, over its sub-dials and the gear window
    private Pics pending;
    private float pendX, pendY, pendR, pendDeg;

    private void finishTach(Canvas c) {
        Pics a = pending;
        pending = null;
        if (a == null) return;
        boolean light = light();
        if (!Float.isNaN(pendDeg)) mainHand(c, a, pendX, pendY, pendR, pendDeg, light);
        hub(c, pendX, pendY, pendR * 0.065f);
        if (!light) layer(c, a.glass, pendX, pendY, pendR);
    }

    /** Amber until the oil is warm enough for full boost (see CayenneWatch.OIL_WARM_F); nothing once it is. */
    private void oilLamp(Canvas c, GaugeSpec g, Double oil) {
        if (oil == null || oil >= com.strickland.jeepdash.core.CayenneWatch.OIL_WARM_F) return;
        float R = Math.min(g.w, g.h) / 2, cx = g.x + g.w / 2, cy = g.y + g.h / 2;
        float x = cx - R * 0.13f, y = cy + R * 0.705f, lr = R * 0.02f;
        pt.reset();
        pt.setAntiAlias(true);
        pt.setShader(new RadialGradient(x, y, lr * 3.5f, new int[]{0x99ffa000, 0x00ffa000}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, lr * 3.5f, pt);
        pt.setShader(null);
        pt.setColor(0xffffb020);
        c.drawCircle(x, y, lr, pt);
        pt.setTypeface(Art.BOLD);
        pt.setLetterSpacing(0.12f);
        pt.setTextSize(R * 0.036f);
        pt.setColor(0xffffb020);
        c.drawText("OIL " + Math.round(oil) + "°", x + lr * 2.2f, y + R * 0.012f, pt);
        pt.setLetterSpacing(0);
    }

    private static int alpha(int rgb, int alpha) { return (Math.max(0, Math.min(255, alpha)) << 24) | rgb; }

    private void drawFork(Canvas c, float x, float y, float R, double swing) {
        c.save();
        c.translate(x, y);
        c.rotate((float) (Math.signum(swing) * 9));
        pt.reset();
        pt.setAntiAlias(true);
        pt.setColor(0xffc9ccd2);
        pt.setStrokeWidth(R * 0.012f);
        pt.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(0, 0, R * 0.13f, R * 0.0f, pt);
        pt.setColor(0xffb0102a);
        c.drawCircle(-R * 0.01f, -R * 0.018f, R * 0.009f, pt);
        c.drawCircle(-R * 0.01f, R * 0.018f, R * 0.009f, pt);
        c.restore();
    }

    private Pics tachArt(GaugeSpec g, Param p, float R, Art.Scale sc) {
        String sig = "t" + g.key + R + p.id + p.unit + sc.redFrom + density;
        Pics a = arts.get(g.key);
        if (a != null && sig.equals(a.sig)) return a;
        if (a != null) recycle(a);
        a = new Pics();
        a.sig = sig;
        float open = R * OPEN;

        buildMovement(a, R, OPEN, TRAIN, BALANCE, BRIDGES, BRIDGE_W, true);
        Canvas k;

        // the bezel, knurling, chapter flange with the scale, the inner polished ring; open in the middle
        a.chapter = canvasBitmap(R * 2);
        k = centred(a.chapter);
        chapter(k, p, R, sc, true);

        a.glass = canvasBitmap(R * 2);
        glass(centred(a.glass), R);
        a.handSteel = new LinearGradient(0, -R * 0.03f, 0, R * 0.03f, new int[]{0xfff8fafc, 0xffb9bec6, 0xff5d626a},
                new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP);
        arts.put(g.key, a);
        return a;
    }

    /** The movement's drawn-once pictures: perlage floor, wheels, balance, and the bridges over them. */
    private void buildMovement(Pics a, float R, float openFrac, float[][] train, float[] bal, float[][][] bridges,
                               float[] bridgeW, boolean ratchet) {
        float open = R * openFrac;
        // the floor: anthracite main plate with perlage (overlapping circular graining)
        a.floor = canvasBitmap(open * 2);
        Canvas k = centred(a.floor);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setColor(0xff1b1d21);
        k.drawCircle(0, 0, open, q);
        float step = Math.max(2.5f, R * 0.05f), rad = step * 0.68f;
        for (float y = -open; y <= open; y += step * 0.85f) {
            for (float x = -open + ((Math.round((y + open) / (step * 0.85f)) % 2) * step / 2); x <= open; x += step) {
                if (Math.hypot(x, y) > open) continue;
                q.setShader(new RadialGradient(x - rad * 0.2f, y - rad * 0.2f, rad, new int[]{0xff3a3e45, 0xff24272c, 0xff1a1c20},
                        new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP));
                k.drawCircle(x, y, rad, q);
            }
        }
        q.setShader(new RadialGradient(0, 0, open, new int[]{0x00000000, 0x00000000, 0xcc000000}, new float[]{0, 0.7f, 1},
                Shader.TileMode.CLAMP));
        k.drawCircle(0, 0, open, q);

        // the wheels (and the ratchet as the last one)
        a.train = train;
        a.bal = bal;
        a.open = openFrac;
        a.gears = new Bitmap[train.length + (ratchet ? 1 : 0)];
        for (int i = 0; i < train.length; i++) a.gears[i] = gear(train[i][2] * R, (int) train[i][3], train[i][5] > 0);
        if (ratchet) a.gears[train.length] = gear(0.13f * R, 54, true);
        a.balance = balance(bal[2] * R);

        // bridges: Geneva stripes, polished bevels, jewels and blued screws
        a.bridges = canvasBitmap(open * 2);
        k = centred(a.bridges);
        k.save();
        Path clip = new Path();
        clip.addCircle(0, 0, open, Path.Direction.CW);
        k.clipPath(clip);
        for (int b = 0; b < bridges.length; b++) bridge(k, bridges[b], bridgeW[b] * R, R);
        for (float[] t : train) jewel(k, t[0] * R, t[1] * R, R * 0.022f);
        jewel(k, bal[0] * R, bal[1] * R, R * 0.026f);
        for (float[][] br : bridges) {
            float[] e = br[br.length - 1];
            screw(k, e[0] * R, e[1] * R, R * 0.022f, b2(e));
        }
        k.restore();
    }

    /** Floor, turning wheels, beating balance with its hairspring and fork, then the bridges over them. */
    private void drawMovement(Canvas c, Pics a, float cx, float cy, float R, boolean light) {
        layer(c, a.floor, cx, cy, R * a.open);
        for (int i = 0; i < a.train.length; i++) {
            float[] t = a.train[i];
            c.save();
            c.translate(cx + t[0] * R, cy + t[1] * R);
            if (!light) c.rotate((float) (phase * 360 * t[4] % 360));
            layer(c, a.gears[i], 0, 0, t[2] * R * 1.12f);
            c.restore();
        }
        float bx = cx + a.bal[0] * R, by = cy + a.bal[1] * R, br = a.bal[2] * R;
        double swing = Math.sin(beat * Math.PI * 2 * 2.5);
        c.save();
        c.translate(bx, by);
        c.rotate((float) (swing * (light ? 40 : 200)));
        layer(c, a.balance, 0, 0, br * 1.15f);
        c.restore();
        if (!light) {
            c.save();
            c.translate(bx, by);
            float breathe = (float) (1 + 0.05 * swing);
            c.scale(br * 0.78f * breathe, br * 0.78f * breathe);
            pt.reset();
            pt.setAntiAlias(true);
            pt.setStyle(Paint.Style.STROKE);
            pt.setStrokeWidth(0.012f);
            pt.setColor(BLUE_HI);
            c.drawPath(hair, pt);
            c.restore();
        }
        drawFork(c, bx - 0.16f * R * (a.bal[0] >= 0 ? 1 : -1), by - 0.02f * R, R, swing);
        layer(c, a.bridges, cx, cy, R * a.open);
    }

    private static float b2(float[] e) { return (e[0] * 31 + e[1] * 17) % 3; }

    private static void recycle(Pics a) {
        for (Bitmap b : new Bitmap[]{a.floor, a.bridges, a.chapter, a.glass, a.balance}) if (b != null) b.recycle();
        if (a.gears != null) for (Bitmap b : a.gears) if (b != null) b.recycle();
    }

    /** A skeletonised wheel: teeth, five or four cut-out spokes, a brushed sunburst finish. */
    private Bitmap gear(float gr, int teeth, boolean steel) {
        Bitmap b = canvasBitmap(gr * 2.24f);
        Canvas k = centred(b);
        Path s = new Path();
        s.setFillType(Path.FillType.EVEN_ODD);
        float tooth = Math.max(gr * 0.07f, 0.6f);
        int n = teeth * 4;
        for (int i = 0; i <= n; i++) {
            double ang = i * Math.PI * 2 / n;
            int q = i % 4;
            float rr = (q == 1 || q == 2) ? gr + tooth : gr;
            float x = (float) (Math.cos(ang) * rr), y = (float) (Math.sin(ang) * rr);
            if (i == 0) s.moveTo(x, y); else s.lineTo(x, y);
        }
        s.close();
        int spokes = teeth > 20 ? 5 : 4;
        float rin = gr * 0.80f, rhub = Math.max(gr * 0.24f, 1f);
        RectF o = new RectF(-rin, -rin, rin, rin), h = new RectF(-rhub, -rhub, rhub, rhub);
        float gap = 360f / spokes * 0.18f;
        for (int k2 = 0; k2 < spokes; k2++) {
            float a0 = k2 * 360f / spokes + gap, sweep = 360f / spokes - 2 * gap;
            Path hole = new Path();
            hole.arcTo(o, a0, sweep);
            hole.arcTo(h, a0 + sweep, -sweep);
            hole.close();
            s.addPath(hole);
        }
        s.addCircle(0, 0, Math.max(gr * 0.07f, 0.8f), Path.Direction.CW);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new SweepGradient(0, 0, steel ? STEEL : GOLD, null));
        k.drawPath(s, q);
        q.setShader(null);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(Math.max(0.4f, gr * 0.012f));
        q.setColor(steel ? 0x88202328 : 0x885a2c18);
        k.drawPath(s, q);
        q.setColor(steel ? 0x66ffffff : 0x66fff0e0);
        k.drawCircle(0, 0, rin, q);
        return b;
    }

    private Bitmap balance(float br) {
        Bitmap b = canvasBitmap(br * 2.3f);
        Canvas k = centred(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(br * 0.12f);
        q.setShader(new SweepGradient(0, 0, GOLD, null));
        k.drawCircle(0, 0, br * 0.92f, q);
        q.setStrokeWidth(br * 0.07f);
        for (int i = 0; i < 3; i++) {
            double a = i * Math.PI * 2 / 3;
            k.drawLine(0, 0, (float) Math.cos(a) * br * 0.9f, (float) Math.sin(a) * br * 0.9f, q);
        }
        q.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 16; i++) {
            double a = i * Math.PI * 2 / 16;
            k.drawCircle((float) Math.cos(a) * br * 1.02f, (float) Math.sin(a) * br * 1.02f, br * 0.055f, q);
        }
        q.setShader(null);
        q.setColor(0xffb0102a);
        k.drawCircle(0, 0, br * 0.09f, q);
        return b;
    }

    /** A spiral of nine turns in a unit circle; scaled and breathing at draw time. */
    private static void hairspring(Path p) {
        p.reset();
        for (int i = 0; i <= 360; i++) {
            double t = i / 360.0, a = t * Math.PI * 2 * 9, rr = 0.12 + t * 0.85;
            float x = (float) (Math.cos(a) * rr), y = (float) (Math.sin(a) * rr);
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
    }

    private void bridge(Canvas k, float[][] pts, float w, float R) {
        Path s = new Path();
        int n = pts.length;
        float[][] left = new float[n][2], right = new float[n][2];
        for (int i = 0; i < n; i++) {
            float[] pa = pts[Math.max(0, i - 1)], pb = pts[Math.min(n - 1, i + 1)];
            float dx = pb[0] - pa[0], dy = pb[1] - pa[1], l = (float) Math.hypot(dx, dy);
            if (l == 0) l = 1;
            left[i][0] = pts[i][0] * R - dy / l * w;
            left[i][1] = pts[i][1] * R + dx / l * w;
            right[i][0] = pts[i][0] * R + dy / l * w;
            right[i][1] = pts[i][1] * R - dx / l * w;
        }
        s.moveTo(left[0][0], left[0][1]);
        for (int i = 1; i < n; i++) s.lineTo(left[i][0], left[i][1]);
        for (int i = n - 1; i >= 0; i--) s.lineTo(right[i][0], right[i][1]);
        s.close();
        // round ends where the bridge carries a jewel
        Path ends = new Path();
        for (float[] e : new float[][]{pts[0], pts[n - 1]}) ends.addCircle(e[0] * R, e[1] * R, w * 1.15f, Path.Direction.CW);
        s.op(ends, Path.Op.UNION);

        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        // the shadow it throws on the plate
        k.save();
        k.translate(R * 0.012f, R * 0.02f);
        q.setColor(0x99000000);
        k.drawPath(s, q);
        k.restore();
        // Geneva stripes: mirrored bands across the whole bridge
        float band = R * 0.045f;
        q.setShader(new LinearGradient(0, 0, band, band * 0.55f, new int[]{0xffd9dce1, 0xff9ba0a8, 0xffc7cbd1},
                new float[]{0, 0.55f, 1}, Shader.TileMode.MIRROR));
        k.drawPath(s, q);
        q.setShader(null);
        // polished bevel: a bright edge, a thin dark line inside it
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(Math.max(0.6f, R * 0.007f));
        q.setColor(0xfff6f8fb);
        k.drawPath(s, q);
        q.setStrokeWidth(Math.max(0.4f, R * 0.003f));
        q.setColor(0x80303339);
        k.save();
        k.translate(R * 0.003f, R * 0.004f);
        k.drawPath(s, q);
        k.restore();
    }

    private static void jewel(Canvas k, float x, float y, float jr) {
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new SweepGradient(x, y, GOLD, null));
        k.drawCircle(x, y, jr * 1.55f, q);
        q.setShader(new RadialGradient(x - jr * 0.3f, y - jr * 0.3f, jr * 1.2f, new int[]{0xffff7a8a, 0xffc0102a, 0xff5a0010},
                new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
        k.drawCircle(x, y, jr, q);
        q.setShader(null);
        q.setColor(0xccffffff);
        k.drawCircle(x - jr * 0.35f, y - jr * 0.35f, jr * 0.22f, q);
        q.setColor(0xff101114);
        k.drawCircle(x, y, jr * 0.18f, q);
    }

    private static void screw(Canvas k, float x, float y, float sr, float turn) {
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(x - sr * 0.4f, y - sr * 0.4f, sr * 1.4f, new int[]{0xff9db4ff, 0xff2c4fb8, 0xff0d1a4a},
                new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
        k.drawCircle(x, y, sr, q);
        q.setShader(null);
        q.setColor(0xff070a18);
        q.setStrokeWidth(sr * 0.28f);
        double a = turn * 1.1;
        float dx = (float) Math.cos(a) * sr * 0.85f, dy = (float) Math.sin(a) * sr * 0.85f;
        k.drawLine(x - dx, y - dy, x + dx, y + dy, q);
    }

    /**
     * Bezel, knurling, chapter flange with ticks, numbers and the red zone, and an inner polished ring; the
     * middle is left open. big: the tach (numbers in thousands and a caption in the bottom gap).
     */
    private void chapter(Canvas k, Param p, float R, Art.Scale sc, boolean big) {
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        float outer = big ? 0.955f : 0.92f, knurl = big ? 0.905f : 0.86f, flangeOut = big ? 0.895f : 0.85f,
                flangeIn = big ? 0.66f : 0.62f, openR = big ? OPEN : 0.57f;
        // drop shadow of the case
        q.setShader(new RadialGradient(R * 0.02f, R * 0.05f, R, new int[]{0xcc000000, 0x00000000}, new float[]{0.92f, 1},
                Shader.TileMode.CLAMP));
        k.drawCircle(R * 0.02f, R * 0.05f, R, q);
        // polished case ring
        q.setShader(new SweepGradient(0, 0, STEEL, null));
        k.drawCircle(0, 0, R * 0.995f, q);
        q.setShader(null);
        q.setColor(0xff1c1e22);
        k.drawCircle(0, 0, R * outer, q);
        // knurled bezel: alternating light and dark notches
        int notches = big ? 160 : 72;
        q.setStrokeWidth((float) (Math.PI * 2 * R * outer / notches * 0.55));
        for (int i = 0; i < notches; i++) {
            double a = i * Math.PI * 2 / notches;
            float lum = (float) (0.5 + 0.5 * Math.cos(a - Math.PI * 1.25));
            int base = 0x70 + (int) (0x70 * lum);
            q.setColor(0xff000000 | base << 16 | (base + 4) << 8 | (base + 10));
            float c0 = (float) Math.cos(a), s0 = (float) Math.sin(a);
            k.drawLine(c0 * R * knurl, s0 * R * knurl, c0 * R * outer, s0 * R * outer, q);
        }
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(R * 0.006f);
        q.setColor(0xffe9ecf0);
        k.drawCircle(0, 0, R * (knurl - 0.004f), q);
        q.setStyle(Paint.Style.FILL);
        // the flange: dark, falling away toward the open middle
        q.setShader(new RadialGradient(0, 0, R * flangeOut, new int[]{0xff24272d, 0xff17191d, 0xff0d0e11},
                new float[]{flangeIn / flangeOut, 0.85f, 1}, Shader.TileMode.CLAMP));
        k.drawCircle(0, 0, R * flangeOut, q);
        q.setShader(null);

        // red zone band at the outer edge of the flange
        float redAt = sc.redFrom == null ? 1 : Art.frac(p, sc.redFrom);
        RectF arc = new RectF();
        if (redAt < 1) {
            float rr = R * (flangeOut - (big ? 0.018f : 0.03f));
            arc.set(-rr, -rr, rr, rr);
            q.setStyle(Paint.Style.STROKE);
            q.setStrokeWidth(R * (big ? 0.03f : 0.05f));
            q.setColor(0xffb3101f);
            k.drawArc(arc, 135 + 270 * redAt, 270 * (1 - redAt), false, q);
            q.setStyle(Paint.Style.FILL);
        }
        // ticks
        double span = p.max - p.min;
        double minor = sc.minor > 0 ? sc.minor : span / 40;
        int count = (int) Math.min(400, Math.round(span / minor));
        for (int i = 0; i <= count; i++) {
            double v = p.min + i * minor;
            float f = (float) ((v - p.min) / span), ang = (float) Math.toRadians(135 + 270 * f);
            boolean major = isMultiple(v - p.min, sc.major) || isMultiple(v, sc.major);
            float r1 = R * (flangeOut - 0.015f), r2 = R * (flangeOut - (major ? (big ? 0.075f : 0.10f) : (big ? 0.04f : 0.055f)));
            boolean red = sc.redFrom != null && v >= sc.redFrom;
            q.setColor(red ? 0xffff4a55 : (major ? WHITE : 0xffa9a69f));
            q.setStrokeWidth(R * (major ? (big ? 0.011f : 0.02f) : (big ? 0.005f : 0.01f)));
            float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
            k.drawLine(cs * r1, sn * r1, cs * r2, sn * r2, q);
        }
        // numbers
        q.setTypeface(Art.COND);
        q.setTextAlign(Paint.Align.CENTER);
        q.setTextSize(R * (big ? 0.085f : 0.15f));
        double every = sc.labelEvery > 0 ? sc.labelEvery : sc.major * 2;
        int labels = (int) Math.min(30, Math.round(span / every));
        float lr = R * (big ? 0.745f : 0.70f);
        if (!big && labels > 5) { every *= 2; labels = (int) Math.round(span / every); }
        for (int i = 0; i <= labels; i++) {
            double v = p.min + i * every;
            if (v > p.max + 1e-6) break;
            float f = (float) ((v - p.min) / span), ang = (float) Math.toRadians(135 + 270 * f);
            boolean red = sc.redFrom != null && v >= sc.redFrom;
            q.setColor(red ? 0xffff4a55 : WHITE);
            String s = fmt(v / sc.labelDiv);
            k.drawText(s, (float) Math.cos(ang) * lr, (float) Math.sin(ang) * lr + q.getTextSize() * 0.36f, q);
        }
        // the caption in the bottom gap
        q.setTypeface(Art.BOLD);
        q.setLetterSpacing(0.12f);
        q.setTextSize(R * (big ? 0.042f : 0.085f));
        q.setColor(GREY);
        String cap = big ? "× 1000 R/MIN" : caption(p);
        float capW = q.measureText(cap), room = R * (big ? 0.5f : 0.9f);
        if (capW > room && capW > 0) q.setTextSize(q.getTextSize() * room / capW);
        k.drawText(cap, 0, R * (big ? 0.80f : 0.76f), q);
        q.setLetterSpacing(0);

        // inner polished ring and the open middle
        q.setShader(new SweepGradient(0, 0, STEEL, null));
        k.drawCircle(0, 0, R * flangeIn, q);
        q.setShader(null);
        q.setColor(0xff0b0c0e);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(R * 0.004f);
        k.drawCircle(0, 0, R * flangeIn, q);
        q.setStyle(Paint.Style.FILL);
        q.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        k.drawCircle(0, 0, R * openR, q);
        q.setXfermode(null);
        // the open dial's edge throws a little shadow inward
        q.setShader(new RadialGradient(0, 0, R * openR, new int[]{0x00000000, 0x00000000, 0x99000000},
                new float[]{0, 0.86f, 1}, Shader.TileMode.CLAMP));
        k.drawCircle(0, 0, R * openR, q);
        q.setShader(null);
    }

    private static boolean isMultiple(double v, double step) {
        if (step <= 0) return false;
        double k = v / step;
        return Math.abs(k - Math.round(k)) < 1e-4;
    }

    private static String fmt(double v) {
        if (Math.abs(v - Math.round(v)) < 1e-6) return String.valueOf(Math.round(v));
        return String.format(Locale.US, "%.1f", v);
    }

    private static String caption(Param p) {
        switch (p.id) {
            case "boost_c": case "boost": case "boost_s": return "BOOST PSI";
            case "boost_set": return "BOOST TARGET";
            case "boost_peak_c": return "PEAK BOOST";
            case "batt_v": return "VOLTS · AIR °F";
            case "speed": return p.unit.toUpperCase(Locale.US);
            case "coolant": return "COOLANT " + p.unit;
            case "oil_temp": return "OIL " + p.unit;
            default: return (p.name + " " + p.unit).toUpperCase(Locale.US);
        }
    }

    /** Sapphire: a soft sheen across the top left and a bright line along the rim. */
    private void glass(Canvas k, float R) {
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path sheen = new Path();
        sheen.addCircle(0, 0, R * 0.93f, Path.Direction.CW);
        Path cut = new Path();
        cut.addCircle(R * 0.35f, R * 0.45f, R * 1.05f, Path.Direction.CW);
        sheen.op(cut, Path.Op.DIFFERENCE);
        q.setShader(new LinearGradient(-R, -R, R * 0.2f, R * 0.2f, 0x30ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        k.drawPath(sheen, q);
        q.setShader(null);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeCap(Paint.Cap.ROUND);
        q.setStrokeWidth(R * 0.008f);
        q.setColor(0x70ffffff);
        RectF o = new RectF(-R * 0.93f, -R * 0.93f, R * 0.93f, R * 0.93f);
        k.drawArc(o, 200, 55, false, q);
        q.setColor(0x26ffffff);
        k.drawArc(o, 20, 40, false, q);
    }

    /** The tach hand: an open-worked steel lance with a red lacquered tip and a ring counterweight. */
    private void mainHand(Canvas c, Pics a, float cx, float cy, float R, float deg, boolean light) {
        handPath.reset();
        handPath.setFillType(Path.FillType.EVEN_ODD);
        float tip = R * 0.86f, tail = -R * 0.2f, w0 = R * 0.034f, w1 = R * 0.007f;
        handPath.moveTo(tail, -w0 * 0.7f);
        handPath.lineTo(0, -w0);
        handPath.lineTo(tip, -w1);
        handPath.lineTo(tip + R * 0.02f, 0);
        handPath.lineTo(tip, w1);
        handPath.lineTo(0, w0);
        handPath.lineTo(tail, w0 * 0.7f);
        handPath.close();
        // open-work window
        handPath.moveTo(R * 0.16f, -w0 * 0.42f);
        handPath.lineTo(R * 0.56f, -w1 * 1.4f);
        handPath.lineTo(R * 0.56f, w1 * 1.4f);
        handPath.lineTo(R * 0.16f, w0 * 0.42f);
        handPath.close();
        handPath.addCircle(-R * 0.14f, 0, R * 0.03f, Path.Direction.CW);

        if (!light) {
            c.save();
            c.translate(cx + R * 0.018f, cy + R * 0.03f);
            c.rotate(deg);
            pt.reset();
            pt.setAntiAlias(true);
            pt.setColor(0x80000000);
            c.drawPath(handPath, pt);
            c.restore();
        }
        c.save();
        c.translate(cx, cy);
        c.rotate(deg);
        pt.reset();
        pt.setAntiAlias(true);
        pt.setShader(a.handSteel);
        c.drawPath(handPath, pt);
        pt.setShader(null);
        // red tip
        pt.setColor(RED);
        subHand.reset();
        subHand.moveTo(R * 0.60f, -w1 * 1.6f);
        subHand.lineTo(tip, -w1);
        subHand.lineTo(tip + R * 0.02f, 0);
        subHand.lineTo(tip, w1);
        subHand.lineTo(R * 0.60f, w1 * 1.6f);
        subHand.close();
        c.drawPath(subHand, pt);
        pt.setColor(0x66ffffff);
        pt.setStrokeWidth(R * 0.003f);
        c.drawLine(0, -w0 * 0.6f, tip, -w1 * 0.6f, pt);
        c.restore();
    }

    private void hub(Canvas c, float x, float y, float hr) {
        pt.reset();
        pt.setAntiAlias(true);
        pt.setShader(new RadialGradient(x - hr * 0.35f, y - hr * 0.35f, hr * 1.3f, new int[]{0xffffffff, 0xffb7bcc4, 0xff4b5058},
                new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, hr, pt);
        pt.setShader(null);
        pt.setColor(0xff8a0f1b);
        c.drawCircle(x, y, hr * 0.42f, pt);
        pt.setColor(0xaaffffff);
        c.drawCircle(x - hr * 0.15f, y - hr * 0.15f, hr * 0.12f, pt);
    }

    // ---------------- sub-dials and the side watches ----------------

    private void subDial(Canvas c, GaugeSpec g, Param p, Double value, Double shown, Double partner, boolean flash) {
        float R = Math.min(g.w, g.h) / 2, cx = g.x + g.w / 2, cy = g.y + g.h / 2;
        Art.Scale sc = scaleFor(p);
        String pid = partnerOf(p.id);
        Param pp = pid == null ? null : com.strickland.jeepdash.core.Catalog.byId(pid);
        String sig = "s" + g.key + R + p.id + p.unit + sc.redFrom + (pp == null ? "" : pp.id) + density + overTach(g);
        Pics a = arts.get(g.key);
        if (a == null || !sig.equals(a.sig)) {
            if (a != null) recycle(a);
            a = new Pics();
            a.sig = sig;
            a.chapter = canvasBitmap(R * 2);
            Canvas k = centred(a.chapter);
            chapter(k, p, R, sc, false);
            if (pp != null) innerScale(k, pp, R);
            if (!overTach(g)) buildMovement(a, R, 0.57f, SIDE_TRAIN, SIDE_BALANCE, SIDE_BRIDGES, SIDE_BRIDGE_W, false);
            a.glass = canvasBitmap(R * 2);
            glass(centred(a.glass), R);
            arts.put(g.key, a);
        }
        boolean light = light();
        // a side watch shows its own movement through the open dial; the sub-dials show the tach's
        if (a.floor != null) drawMovement(c, a, cx, cy, R, light);
        layer(c, a.chapter, cx, cy, R);
        if (flash) {
            pt.reset();
            pt.setAntiAlias(true);
            pt.setStyle(Paint.Style.STROKE);
            pt.setStrokeWidth(R * 0.03f);
            pt.setColor(RED);
            c.drawCircle(cx, cy, R * 0.88f, pt);
        }
        // the reading on a small dark plate in the open middle
        String text = value == null ? "—" : reading(p, value);
        if (pp != null) text += "  " + (partner == null ? "—" : Math.round(partner) + "°");
        pt.reset();
        pt.setAntiAlias(true);
        pt.setTypeface(Art.COND);
        pt.setTextSize(R * 0.17f);
        pt.setTextAlign(Paint.Align.CENTER);
        float tw = pt.measureText(text);
        r.set(cx - tw / 2 - R * 0.06f, cy + R * 0.22f, cx + tw / 2 + R * 0.06f, cy + R * 0.44f);
        pt.setColor(0xcc07080a);
        c.drawRoundRect(r, R * 0.05f, R * 0.05f, pt);
        pt.setColor(flash ? RED : WHITE);
        c.drawText(text, cx, cy + R * 0.39f, pt);

        if (pp != null && partner != null) {
            float f = clamp01((float) ((partner - pp.min) / (pp.max - pp.min)));
            subHandDraw(c, cx, cy, R * 0.5f, 135 + 270 * f, BLUE, light, R);
        }
        if (shown != null) subHandDraw(c, cx, cy, R * 0.8f, 135 + 270 * Art.frac(p, shown), 0, light, R);
        hub(c, cx, cy, R * 0.07f);
        if (!light) layer(c, a.glass, cx, cy, R);
    }

    /** True for a sub-dial whose middle lies inside the tach's open dial. */
    private boolean overTach(GaugeSpec g) {
        GaugeSpec t = lastTachSpec;
        if (t == null) return false;
        float R = Math.min(t.w, t.h) / 2, cx = t.x + t.w / 2, cy = t.y + t.h / 2;
        return Math.hypot(g.x + g.w / 2 - cx, g.y + g.h / 2 - cy) < R * OPEN;
    }

    private GaugeSpec lastTachSpec;

    private static float clamp01(float f) { return Math.max(0, Math.min(1, f)); }

    /** A thin lance (steel with a red tip, or blued for the partner reading), with its shadow. */
    private void subHandDraw(Canvas c, float cx, float cy, float len, float deg, int color, boolean light, float R) {
        float w = Math.max(0.8f, R * 0.022f);
        subHand.reset();
        subHand.moveTo(-len * 0.18f, -w);
        subHand.lineTo(len, -w * 0.25f);
        subHand.lineTo(len + w, 0);
        subHand.lineTo(len, w * 0.25f);
        subHand.lineTo(-len * 0.18f, w);
        subHand.close();
        if (!light) {
            c.save();
            c.translate(cx + R * 0.025f, cy + R * 0.04f);
            c.rotate(deg);
            pt.reset();
            pt.setAntiAlias(true);
            pt.setColor(0x80000000);
            c.drawPath(subHand, pt);
            c.restore();
        }
        c.save();
        c.translate(cx, cy);
        c.rotate(deg);
        pt.reset();
        pt.setAntiAlias(true);
        if (color == 0) {
            pt.setShader(new LinearGradient(0, -w, 0, w, 0xfff8fafc, 0xff5d626a, Shader.TileMode.CLAMP));
            c.drawPath(subHand, pt);
            pt.setShader(null);
            pt.setColor(RED);
            c.drawRect(len * 0.7f, -w * 0.45f, len, w * 0.45f, pt);
        } else {
            pt.setShader(new LinearGradient(0, -w, 0, w, BLUE_HI, 0xff14286a, Shader.TileMode.CLAMP));
            c.drawPath(subHand, pt);
            pt.setShader(null);
        }
        c.restore();
    }

    /** The partner's own small scale inside the main one (intake air on the volts dial). */
    private void innerScale(Canvas k, Param pp, float R) {
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r1 = R * 0.555f, r2 = R * 0.50f;
        for (int i = 0; i <= 10; i++) {
            float f = i / 10f, ang = (float) Math.toRadians(135 + 270 * f);
            q.setColor(i % 5 == 0 ? BLUE_HI : 0xff5c74c4);
            q.setStrokeWidth(R * (i % 5 == 0 ? 0.018f : 0.01f));
            float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
            k.drawLine(cs * r1, sn * r1, cs * (i % 5 == 0 ? r2 - R * 0.02f : r2), sn * (i % 5 == 0 ? r2 - R * 0.02f : r2), q);
        }
        q.setTypeface(Art.COND);
        q.setTextAlign(Paint.Align.CENTER);
        q.setTextSize(R * 0.09f);
        q.setColor(BLUE_HI);
        for (int i = 0; i <= 2; i++) {
            float f = i / 2f, ang = (float) Math.toRadians(135 + 270 * f);
            double v = pp.min + (pp.max - pp.min) * f;
            k.drawText(String.valueOf(Math.round(v)), (float) Math.cos(ang) * R * 0.43f, (float) Math.sin(ang) * R * 0.43f + R * 0.03f, q);
        }
    }

    private static String reading(Param p, Double v) {
        if (v == null) return "—";
        if (p.unit.startsWith("°") || p.unit.equals("rpm") || p.unit.equals("mph") || p.unit.equals("km/h"))
            return String.valueOf(Math.round(v));
        return String.format(Locale.US, "%.1f", v);
    }

    // ---------------- the gear window ----------------

    private void window(Canvas c, GaugeSpec g, Param p, Double value, Double partner, boolean flash) {
        float x = g.x, y = g.y, w = g.w, h = g.h, rad = Math.min(w, h) * 0.22f;
        pt.reset();
        pt.setAntiAlias(true);
        // polished frame
        r.set(x, y, x + w, y + h);
        pt.setShader(new LinearGradient(x, y, x, y + h, new int[]{0xfff2f4f7, 0xff7a8088, 0xffd5d9de, 0xff50555c},
                new float[]{0, 0.4f, 0.6f, 1}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, pt);
        // recessed black with an inner shadow
        float inset = Math.max(2, Math.min(w, h) * 0.09f);
        r.set(x + inset, y + inset, x + w - inset, y + h - inset);
        pt.setShader(new LinearGradient(x, y + inset, x, y + h - inset, new int[]{0xff000000, 0xff121418, 0xff1b1e23},
                new float[]{0, 0.35f, 1}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad * 0.7f, rad * 0.7f, pt);
        pt.setShader(null);

        boolean gear = p.id.startsWith("gear");
        float ih = h - 2 * inset;
        pt.setTypeface(Art.COND);
        pt.setColor(flash ? RED : WHITE);
        if (gear) {
            String gtxt = value == null ? "—" : (Math.round(value) <= 0 ? "N" : String.valueOf(Math.round(value)));
            pt.setTextSize(ih * 0.82f);
            pt.setTextAlign(Paint.Align.CENTER);
            float gx = x + inset + ih * 0.55f;
            c.drawText(gtxt, gx, y + inset + ih * 0.80f, pt);
            pt.setColor(0x55ffffff);
            pt.setStrokeWidth(Math.max(1, ih * 0.03f));
            float sep = gx + ih * 0.5f;
            c.drawLine(sep, y + inset + ih * 0.18f, sep, y + h - inset - ih * 0.18f, pt);
            String s = partner == null ? "—" : String.valueOf(Math.round(partner));
            pt.setColor(WHITE);
            pt.setTextAlign(Paint.Align.RIGHT);
            pt.setTextSize(ih * 0.62f);
            float right = x + w - inset - ih * 0.12f;
            pt.setTextSize(ih * 0.30f);
            pt.setColor(GREY);
            float unitW = pt.measureText(" MPH");
            c.drawText(" MPH", right, y + inset + ih * 0.74f, pt);
            pt.setTextSize(ih * 0.62f);
            pt.setColor(WHITE);
            c.drawText(s, right - unitW, y + inset + ih * 0.74f, pt);
        } else {
            pt.setTextAlign(Paint.Align.CENTER);
            pt.setTextSize(ih * 0.6f);
            c.drawText(reading(p, value) + " " + p.unit, x + w / 2, y + inset + ih * 0.74f, pt);
        }
        // a glint across the sapphire
        if (!light()) {
            pt.setShader(new LinearGradient(x, y, x + w * 0.6f, y + h, 0x30ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
            r.set(x + inset, y + inset, x + w - inset, y + inset + ih * 0.45f);
            c.drawRoundRect(r, rad * 0.7f, rad * 0.7f, pt);
            pt.setShader(null);
        }
    }

    // ---------------- chrome: the GT look's buttons, plus the detail badge ----------------

    @Override
    public void drawPanel(Canvas c, float w, float h, String title, String message) { chromeLook.drawPanel(c, w, h, title, message); }

    @Override
    public void drawChrome(Canvas c, float w, float h, Chrome s) {
        finishTach(c);
        chromeLook.drawChrome(c, w, h, s);
        String mode = DETAILS[detail];
        String text = String.format(Locale.US, "DETAIL %s%s · %d FPS · %.1f MS", mode.toUpperCase(Locale.US),
                detail == 0 ? (autoLight ? " (LIGHT)" : " (FULL)") : "", Math.round(fps), avgMs);
        pt.reset();
        pt.setAntiAlias(true);
        pt.setTypeface(Art.BOLD);
        pt.setLetterSpacing(0.08f);
        pt.setTextSize(9);
        float tw = pt.measureText(text);
        badge.set(8, h - 22, 8 + tw + 14, h - 6);
        pt.setColor(0x99000000);
        c.drawRoundRect(badge, 6, 6, pt);
        pt.setColor(0x99a9a69f);
        c.drawText(text, badge.left + 7, badge.bottom - 5, pt);
        pt.setLetterSpacing(0);
    }

    @Override
    public String hit(float x, float y) {
        if (badge.width() > 0 && x >= badge.left - 6 && x <= badge.right + 6 && y >= badge.top - 10 && y <= badge.bottom + 6)
            return "watch_detail";
        return chromeLook.hit(x, y);
    }

    @Override
    public RectF buttonRect(String action) { return chromeLook.buttonRect(action); }

    @Override
    public MusicPainter.Dress musicDress() { return chromeLook.musicDress(); }

    /** The watch look's panels: a dark enamel plate in a steel rim, ivory condensed figures, thin hairline sparkline. */
    private static final PanelPainter.Look PANEL = new PanelPainter.Look();
    static {
        PANEL.ink = WHITE; PANEL.dim = GREY; PANEL.good = 0xff7fc79a; PANEL.warn = 0xffe0b25a; PANEL.bad = RED; PANEL.off = 0xff2a2c30;
        PANEL.face = Art.COND; PANEL.title = Art.COND; PANEL.letterSpacing = 0.1f; PANEL.corner = 3; PANEL.filled = false;
    }

    private void plate(Canvas c, GaugeSpec g, boolean flash) {
        float round = Math.min(16, Math.min(g.w, g.h) * 0.12f);
        pt.reset();
        pt.setAntiAlias(true);
        pt.setColor(0xf007080a);
        c.drawRoundRect(g.x, g.y, g.x + g.w, g.y + g.h, round, round, pt);
        pt.setStyle(Paint.Style.STROKE);
        pt.setStrokeWidth(2.2f);
        pt.setShader(new LinearGradient(g.x, g.y, g.x + g.w, g.y + g.h, STEEL, null, Shader.TileMode.CLAMP));
        if (flash) { pt.setShader(null); pt.setColor(RED); }
        c.drawRoundRect(g.x + 1, g.y + 1, g.x + g.w - 1, g.y + g.h - 1, round, round, pt);
        pt.reset();
    }
}
