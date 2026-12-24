package com.strickland.jeepdash;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

import com.strickland.jeepdash.core.GrayPng;
import com.strickland.jeepdash.core.KindleBoard;

import java.util.List;

/**
 * Draws the Kindle board (the words from core KindleBoard.board, the same ones the page uses) with a Canvas on a plain
 * software Bitmap, so it costs only CPU and never the tablet's GPU, and writes it as an 8-bit grayscale PNG for a
 * jailbroken Kindle to download and draw with eips. Black on white, thick rules, no gray fills. The layout follows the page.
 */
final class KindleRender {
    private KindleRender() { }

    static final int W = 758, H = 1024, X = 40, R = 718;
    private static final int PAD = 18, LINE = 39;

    private static Paint paint(float size, boolean bold, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, bold ? Typeface.BOLD : Typeface.NORMAL));
        p.setTextSize(size);
        p.setColor(color);
        return p;
    }

    /** The text cut to fit the width, with an ellipsis when it had to be shortened. */
    private static String fit(String s, Paint p, float width) {
        if (p.measureText(s) <= width) return s;
        int n = p.breakText(s, true, width - p.measureText("…"), null);
        return s.substring(0, Math.max(0, n)) + "…";
    }

    static byte[] png(KindleBoard.Board b) {
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);      // software: drawn by the CPU
        try {
            draw(new Canvas(bmp), b);
            int[] px = new int[W * H];
            bmp.getPixels(px, 0, W, 0, 0, W, H);
            byte[] gray = new byte[W * H];
            for (int i = 0; i < px.length; i++) gray[i] = (byte) (px[i] & 0xff);      // the board is black and white: any channel is the gray
            return GrayPng.encode(gray, W, H);
        } finally {
            bmp.recycle();
        }
    }

    private static void rule(Canvas c, float y, float thick) {
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        c.drawRect(X, y, R, y + thick, p);
    }

    private static float row(Canvas c, float top, String label, String note, String value, float height) {
        Paint lab = paint(26, true, Color.BLACK), nt = paint(22, false, Color.BLACK), val = paint(48, true, Color.BLACK);
        val.setTextAlign(Paint.Align.RIGHT);
        float valW = val.measureText(value);
        c.drawText(value, R, top + height / 2 + 17, val);
        c.drawText(fit(label, lab, R - X - valW - 20), X, note == null ? top + height / 2 + 9 : top + 13 + 24, lab);
        if (note != null) c.drawText(fit(note, nt, R - X - valW - 20), X, top + 57, nt);
        rule(c, top + height - 2, 2);
        return top + height;
    }

    private static float box(Canvas c, float top, String label, boolean inverted, List<String> lines) {
        Paint lab = paint(26, true, inverted ? Color.WHITE : Color.BLACK), txt = paint(26, false, Color.BLACK), ink = new Paint();
        ink.setColor(Color.BLACK);
        float height = 74 + lines.size() * LINE;                              // border, padding, label, gap, lines, padding, border (as the page)
        // the frame: four black bars 4 px thick (no gray)
        c.drawRect(X, top, R, top + 4, ink);
        c.drawRect(X, top + height - 4, R, top + height, ink);
        c.drawRect(X, top, X + 4, top + height, ink);
        c.drawRect(R - 4, top, R, top + height, ink);
        float lx = X + PAD + 4;
        float base = top + 4 + 14 + 25;
        String text = label;
        if (inverted) {
            float w = lab.measureText(text);
            c.drawRect(lx, top + 18, lx + w + 20, top + 50, ink);
            c.drawText(text, lx + 10, base, lab);
        } else {
            c.drawText(fit(text, lab, R - lx - PAD), lx, base, lab);
        }
        float y = base + 40;
        for (String s : lines) {
            c.drawText(fit(s, txt, R - lx - PAD), lx, y, txt);
            y += LINE;
        }
        return top + height;
    }

    static void draw(Canvas c, KindleBoard.Board b) {
        c.drawColor(Color.WHITE);
        Paint title = paint(40, true, Color.BLACK);
        title.setLetterSpacing(0.025f);
        c.drawText(fit(b.title, title, R - X), X, 34 + 36, title);
        Paint sub = paint(22, false, Color.BLACK);
        c.drawText(fit(b.sub, sub, R - X), X, 34 + 40 + 4 + 18 - 2, sub);
        rule(c, 129, 4);
        float y = 133;
        y = row(c, y, b.batteryLabel, b.batteryNote, b.batteryValue, 90);
        y = row(c, y, "Oil change", b.oilNote, b.oilValue, 90);
        y = row(c, y, "Odometer", null, b.odoValue, 82);
        y = box(c, y + 16, b.codesLabel, true, b.codeLines);
        y = box(c, y + 16, b.driveLabel, false, b.driveLines);
        // a stall takes Next up's place: the page is full
        if (!b.alertLines.isEmpty()) box(c, y + 16, "STALL CAUGHT", true, b.alertLines);
        else box(c, y + 16, "Next up", false, b.nextLines);
        Paint foot = paint(20, false, Color.BLACK);
        c.drawText(b.footerLeft, X + 2, H - 30, foot);
        foot.setTextAlign(Paint.Align.RIGHT);
        c.drawText(b.footerRight, R - 2, H - 30, foot);
    }
}
