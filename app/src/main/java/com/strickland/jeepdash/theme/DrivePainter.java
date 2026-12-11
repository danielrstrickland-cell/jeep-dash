package com.strickland.jeepdash.theme;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The Drive scene's gauges (the owner's approved mockups), drawn to suit where the Jeep is. In the garage they are
 * things in the room: the wall TV's picture (speed, revs, gear; shown in the 3D room itself) and, close to the
 * viewer, a battery tender reading the battery, a shop gauge for coolant and a scan tool for the fuel readings.
 * On the highway they are either film titles (Cinematic) or a dash camera's burned-in data (Dash cam). Plain
 * drawing over the 3D picture: no glow or extra layers. Sizes are dp, on a canvas already scaled.
 */
public final class DrivePainter {
    /** Latest reading by its Catalog id, in its own unit; null when there is none. */
    public interface Readings {
        Double get(String id);
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD), plain = Typeface.SANS_SERIF,
            mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    private final SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US);
    private int fade = 255;

    private static String num(Double v, int decimals) {
        return v == null ? "--" : String.format(Locale.US, "%." + decimals + "f", v);
    }

    private static String signed(Double v) { return v == null ? "--" : String.format(Locale.US, "%+.1f", v); }

    private static String gear(Double g) { return g == null ? "-" : g < 0.5 ? "N" : String.valueOf(Math.round(g)); }

    private int ink(int argb) { return (argb & 0xffffff) | ((((argb >>> 24) * fade) / 255) << 24); }

    private void text(Canvas c, String s, float x, float y, float size, Typeface tf, int color, Paint.Align a) {
        p.reset();
        p.setAntiAlias(true);
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setTextAlign(a);
        p.setColor(ink(color));
        c.drawText(s, x, y, p);
    }

    private void shadowed(Canvas c, String s, float x, float y, float size, Typeface tf, int color, Paint.Align a) {
        text(c, s, x + size * 0.05f, y + size * 0.05f, size, tf, 0xb0000000, a);
        text(c, s, x, y, size, tf, color, a);
    }

    private void fill(Canvas c, float l, float t, float rt, float b, float round, int color) {
        p.reset();
        p.setAntiAlias(true);
        p.setColor(ink(color));
        r.set(l, t, rt, b);
        c.drawRoundRect(r, round, round, p);
    }

    /** What the TV shows, as text: a new picture is drawn only when this changes. */
    public String tvKey(Readings v) {
        return num(v.get("speed"), 0) + "|" + (v.get("rpm") == null ? "--" : String.valueOf(Math.round(v.get("rpm") / 20) * 20)) + "|"
                + gear(v.get("gear")) + "|" + num(v.get("coolant"), 0) + "|" + num(v.get("mpg_avg"), 1);
    }

    /** The wall TV's picture, w by h pixels: speed, gear, a rev bar, coolant and mpg. */
    public void tv(Canvas c, int w, int h, Readings v) {
        fade = 255;
        float u = h / 428f;
        c.drawColor(0xff05080c);
        text(c, num(v.get("speed"), 0), 360 * u, 250 * u, 230 * u, bold, 0xffe9eef2, Paint.Align.RIGHT);
        text(c, "MPH", 376 * u, 250 * u, 40 * u, plain, 0xff8fa3b3, Paint.Align.LEFT);
        text(c, gear(v.get("gear")), 680 * u, 120 * u, 84 * u, bold, 0xffe9eef2, Paint.Align.CENTER);
        text(c, "GEAR", 680 * u, 156 * u, 26 * u, plain, 0xff8fa3b3, Paint.Align.CENTER);
        Double rpm = v.get("rpm");
        float bar = 678 * u, share = rpm == null ? 0 : (float) Math.max(0, Math.min(1, rpm / 6000));
        fill(c, 45 * u, 314 * u, 45 * u + bar, 348 * u, 0, 0xff1b2a36);
        fill(c, 45 * u, 314 * u, 45 * u + bar * share, 348 * u, 0, 0xff35c6f4);
        fill(c, 45 * u + bar * 0.86f, 314 * u, 45 * u + bar, 320 * u, 0, 0xffc0392b);
        text(c, rpm == null ? "--" : String.valueOf(Math.round(rpm / 20) * 20), 45 * u, 398 * u, 42 * u, bold, 0xffe9eef2, Paint.Align.LEFT);
        text(c, "RPM", 170 * u, 398 * u, 26 * u, plain, 0xff8fa3b3, Paint.Align.LEFT);
        text(c, "COOLANT " + num(v.get("coolant"), 0) + "°F    MPG " + num(v.get("mpg_avg"), 1), 723 * u, 398 * u, 26 * u,
                plain, 0xff8fa3b3, Paint.Align.RIGHT);
    }

    /** The garage's close-up things over the picture: battery tender, shop gauge, scan tool. light 0..1 fades them. */
    public void garage(Canvas c, float w, float h, Readings v, float light) {
        fade = Math.round(255 * Math.max(0, Math.min(1, light)));
        if (fade == 0) return;
        float u = Math.min(w / 1280f, h / 800f), base = h - 56 * u;
        // battery tender, bottom left: a green case, a dark window, the battery's volts
        float x = 28 * u, bw = 250 * u, bh = 150 * u, y = base - bh;
        fill(c, x + 6 * u, y + 8 * u, x + bw + 6 * u, base + 8 * u, 16 * u, 0x70000000);
        p.reset();
        p.setAntiAlias(true);
        p.setShader(new LinearGradient(0, y, 0, base, ink(0xff2a8a45), ink(0xff17552a), Shader.TileMode.CLAMP));
        r.set(x, y, x + bw, base);
        c.drawRoundRect(r, 16 * u, 16 * u, p);
        fill(c, x + 18 * u, y + 34 * u, x + bw - 18 * u, base - 34 * u, 6 * u, 0xff04140a);
        text(c, "BATTERY TENDER", x + 20 * u, y + 24 * u, 14 * u, bold, 0xffd9f2df, Paint.Align.LEFT);
        Double volts = v.get("batt_v");
        text(c, num(volts, 1), x + bw - 70 * u, base - 50 * u, 62 * u, mono, 0xff5dff8a, Paint.Align.RIGHT);
        text(c, "V", x + bw - 34 * u, base - 50 * u, 30 * u, bold, 0xff5dff8a, Paint.Align.RIGHT);
        String state = volts == null ? "NO READING" : volts >= 13.2 ? "CHARGING" : volts >= 12.4 ? "CHARGED" : volts >= 12.0 ? "LOW" : "FLAT";
        int lamp = volts == null ? 0xff5a6b5e : volts >= 12.4 ? 0xff5dff8a : volts >= 12.0 ? 0xffffc23a : 0xffff4a3a;
        p.reset();
        p.setAntiAlias(true);
        p.setColor(ink(lamp));
        c.drawCircle(x + 28 * u, base - 17 * u, 6 * u, p);
        text(c, state, x + 42 * u, base - 12 * u, 14 * u, bold, 0xffd9f2df, Paint.Align.LEFT);

        // shop gauge, above the tender: coolant on a round white dial
        float cx = x + 78 * u, cy = y - 96 * u, rad = 76 * u;
        p.reset();
        p.setAntiAlias(true);
        p.setColor(ink(0x70000000));
        c.drawCircle(cx + 5 * u, cy + 7 * u, rad, p);
        p.setColor(ink(0xff2b2d30));
        c.drawCircle(cx, cy, rad, p);
        p.setColor(ink(0xfff2f0e8));
        c.drawCircle(cx, cy, rad - 8 * u, p);
        p.setColor(ink(0xff222222));
        p.setStrokeWidth(2 * u);
        for (int i = 0; i <= 20; i++) {
            double a = Math.PI * (0.75 + 1.5 * i / 20.0);
            float r0 = rad - (i % 5 == 0 ? 26 : 20) * u, r1 = rad - 13 * u;
            c.drawLine(cx + r0 * (float) Math.cos(a), cy + r0 * (float) Math.sin(a), cx + r1 * (float) Math.cos(a), cy + r1 * (float) Math.sin(a), p);
        }
        // the red end of the scale: over 220 F
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5 * u);
        p.setColor(ink(0xffc0392b));
        r.set(cx - rad + 15 * u, cy - rad + 15 * u, cx + rad - 15 * u, cy + rad - 15 * u);
        c.drawArc(r, 135 + 270 * 0.8f, 270 * 0.2f, false, p);
        text(c, "COOLANT °F", cx, cy - 22 * u, 12 * u, bold, 0xff222222, Paint.Align.CENTER);
        Double cool = v.get("coolant");
        text(c, num(cool, 0), cx, cy + 44 * u, 26 * u, bold, 0xff222222, Paint.Align.CENTER);
        double share = cool == null ? 0 : Math.max(0, Math.min(1, (cool - 100) / 150.0));         // 100..250 F
        double a = Math.PI * (0.75 + 1.5 * share);
        p.reset();
        p.setAntiAlias(true);
        p.setColor(ink(0xffc0392b));
        p.setStrokeWidth(4 * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(cx, cy, cx + (rad - 24 * u) * (float) Math.cos(a), cy + (rad - 24 * u) * (float) Math.sin(a), p);
        p.setColor(ink(0xff222222));
        c.drawCircle(cx, cy, 7 * u, p);

        // scan tool, bottom right: the fuel readings on a small dark screen
        float sw = 300 * u, sh = 190 * u, sx = w - 28 * u - sw, sy = base - sh;
        fill(c, sx + 6 * u, sy + 8 * u, sx + sw + 6 * u, base + 8 * u, 18 * u, 0x70000000);
        fill(c, sx, sy, sx + sw, base, 18 * u, 0xff2c2f34);
        fill(c, sx + 5 * u, sy + 5 * u, sx + sw - 5 * u, base - 5 * u, 14 * u, 0xffd8731a);
        fill(c, sx + 16 * u, sy + 16 * u, sx + sw - 16 * u, base - 16 * u, 6 * u, 0xff0b1420);
        float tx = sx + 28 * u, vx = sx + sw - 28 * u, ty = sy + 46 * u, step = 33 * u;
        String[][] rows = {{"FUEL TRIM LONG", signed(v.get("ltft")) + " %"}, {"FUEL TRIM SHORT", signed(v.get("stft")) + " %"},
                {"MANIFOLD", num(v.get("map_kpa"), 0) + " kPa"}, {"INTAKE AIR", num(v.get("iat"), 0) + " °F"},
                {"MPG THIS DRIVE", num(v.get("mpg_avg"), 1)}};
        for (int i = 0; i < rows.length; i++) {
            text(c, rows[i][0], tx, ty + i * step, 14 * u, plain, 0xff9fd0ff, Paint.Align.LEFT);
            text(c, rows[i][1], vx, ty + i * step, 19 * u, mono, 0xffffffff, Paint.Align.RIGHT);
        }
        fade = 255;
    }

    /** Highway, Cinematic: film bars, the speed large at the lower left, a thin rev line, readings along the bottom bar. */
    public void cinematic(Canvas c, float w, float h, Readings v, float light) {
        fade = Math.round(255 * Math.max(0, Math.min(1, light)));
        float bar = h * 0.085f;
        // the bars stay through a dip to black; only what is written on them fades
        p.reset();
        p.setColor(0xff000000);
        c.drawRect(0, 0, w, bar, p);
        c.drawRect(0, h - bar, w, h, p);
        if (fade == 0) return;
        float x = w * 0.04f, y = h - bar - h * 0.05f;
        shadowed(c, num(v.get("speed"), 0), x, y, h * 0.15f, bold, 0xffffffff, Paint.Align.LEFT);
        float sx = x + h * 0.15f * 1.25f;
        shadowed(c, "MPH", sx, y, h * 0.032f, plain, 0xffffffff, Paint.Align.LEFT);
        shadowed(c, gear(v.get("gear")), sx, y - h * 0.05f, h * 0.045f, bold, 0xffffffff, Paint.Align.LEFT);
        Double rpm = v.get("rpm");
        float lw = w * 0.3f, share = rpm == null ? 0 : (float) Math.max(0, Math.min(1, rpm / 6000));
        fill(c, x, y + h * 0.02f, x + lw, y + h * 0.028f, 0, 0x40ffffff);
        fill(c, x, y + h * 0.02f, x + lw * share, y + h * 0.028f, 0, 0xffffffff);
        shadowed(c, (rpm == null ? "--" : String.format(Locale.US, "%,d", Math.round(rpm / 10) * 10)) + " RPM", x + lw + w * 0.01f,
                y + h * 0.03f, h * 0.024f, plain, 0xffffffff, Paint.Align.LEFT);
        String[] items = {"COOLANT " + num(v.get("coolant"), 0) + "°F", "BATTERY " + num(v.get("batt_v"), 1) + " V",
                "MANIFOLD " + num(v.get("map_kpa"), 0) + " kPa", "MPG " + num(v.get("mpg_avg"), 1),
                "FUEL TRIM " + signed(v.get("ltft")) + "%", "BODY ROLL " + num(v.get("roll"), 1) + "°"};
        // the dash's own buttons sit at the bottom right: the readings keep to the left three quarters
        float span = w * 0.74f;
        for (int i = 0; i < items.length; i++)
            text(c, items[i], span * (i + 0.5f) / items.length, h - bar * 0.38f, h * 0.022f, plain, 0xffd8d8d8, Paint.Align.CENTER);
        fade = 255;
    }

    /** Highway, Dash cam: a recording mark and clock on top, speed and readings burned in round the edge, a focus frame. */
    public void dashCam(Canvas c, float w, float h, Readings v, float light, long nowMs, long sinceMs) {
        fade = Math.round(255 * Math.max(0, Math.min(1, light)));
        if (fade == 0) return;
        float u = h * 0.034f, pad = w * 0.022f, top = pad + u * 1.6f, low = h - u * 2.4f;
        long s = Math.max(0, (nowMs - sinceMs) / 1000);
        if ((nowMs / 600) % 2 == 0) {
            p.reset();
            p.setAntiAlias(true);
            p.setColor(ink(0xffff2a2a));
            c.drawCircle(pad + u * 0.4f, top - u * 0.36f, u * 0.38f, p);
        }
        shadowed(c, "REC", pad + u * 1.1f, top, u, mono, 0xffff2a2a, Paint.Align.LEFT);
        shadowed(c, String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60), pad + u * 3.4f, top, u, mono, 0xfff4f4f4, Paint.Align.LEFT);
        shadowed(c, "CAM 1  FRONT-L", pad, top + u * 1.3f, u * 0.72f, mono, 0xfff4f4f4, Paint.Align.LEFT);
        shadowed(c, stamp.format(new Date()), w - pad, top, u, mono, 0xfff4f4f4, Paint.Align.RIGHT);
        shadowed(c, "ROLL " + num(v.get("roll"), 1) + "  PITCH " + num(v.get("pitch"), 1), w - pad, top + u * 1.3f, u * 0.72f, mono,
                0xfff4f4f4, Paint.Align.RIGHT);
        shadowed(c, num(v.get("speed"), 0), pad, low - u * 1.5f, u * 3.4f, mono, 0xfff4f4f4, Paint.Align.LEFT);
        shadowed(c, "MPH", pad + u * 4.6f, low - u * 1.5f, u, mono, 0xfff4f4f4, Paint.Align.LEFT);
        Double rpm = v.get("rpm");
        shadowed(c, "RPM " + (rpm == null ? "--" : String.valueOf(Math.round(rpm / 10) * 10)) + "   GEAR " + gear(v.get("gear")) + "   MAP "
                + num(v.get("map_kpa"), 0) + " kPa", pad, low, u * 0.8f, mono, 0xfff4f4f4, Paint.Align.LEFT);
        float rx = w - pad, ry = low - u * 3.0f;
        shadowed(c, "COOLANT " + num(v.get("coolant"), 0) + "F", rx, ry - u * 2.6f, u * 0.8f, mono, 0xfff4f4f4, Paint.Align.RIGHT);
        shadowed(c, "BATT " + num(v.get("batt_v"), 1) + "V   IAT " + num(v.get("iat"), 0) + "F", rx, ry - u * 1.3f, u * 0.8f, mono, 0xfff4f4f4, Paint.Align.RIGHT);
        shadowed(c, "MPG " + num(v.get("mpg_avg"), 1) + "   TRIM " + signed(v.get("ltft")) + "%", rx, ry, u * 0.8f, mono, 0xfff4f4f4, Paint.Align.RIGHT);
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, h * 0.003f));
        p.setColor(ink(0xc0ffffff));
        float k = h * 0.06f, mx = w * 0.3f, my = h * 0.26f;
        float[][] corners = {{mx, my, 1, 1}, {w - mx, my, -1, 1}, {mx, h - my, 1, -1}, {w - mx, h - my, -1, -1}};
        for (float[] q : corners) {
            c.drawLine(q[0], q[1], q[0] + q[2] * k, q[1], p);
            c.drawLine(q[0], q[1], q[0], q[1] + q[3] * k, p);
        }
        fade = 255;
    }
}
