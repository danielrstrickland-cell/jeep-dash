package com.strickland.jeepdash;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import com.strickland.jeepdash.core.HomeTiles;

/**
 * The Home tiles' line icons, drawn as paths on a 24 x 24 grid (original shapes, no brand marks). The app has no resource
 * folder, so they are code rather than vector XML; each is one stroke style: round caps and joins, no fill.
 */
final class HomeIcons {
    private HomeIcons() { }

    /** Draws the icon for a tile id centred at (cx, cy), {@code size} px wide, in the paint's colour (the paint is changed). */
    static void draw(Canvas c, String id, float cx, float cy, float size, Paint p) {
        float s = size / 24f;
        c.save();
        c.translate(cx - size / 2, cy - size / 2);
        c.scale(s, s);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.7f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        Path q = new Path();
        RectF r = new RectF();
        switch (id) {
            case HomeTiles.DASH:                                   // gauge: arc, needle, hub
                r.set(3, 5, 21, 23);
                c.drawArc(r, 160, 220, false, p);
                c.drawLine(12, 15, 16.5f, 9.5f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 15, 1.6f, p);
                break;
            case HomeTiles.MAP:                                    // hills and a sun
                q.moveTo(2.5f, 19); q.lineTo(8.5f, 9.5f); q.lineTo(12.5f, 15); q.lineTo(15, 12); q.lineTo(21.5f, 19); q.close();
                c.drawPath(q, p);
                c.drawCircle(17.5f, 5.5f, 2.2f, p);
                break;
            case HomeTiles.VISUALIZER:                             // waves out of a dot
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 1.8f, p);
                p.setStyle(Paint.Style.STROKE);
                r.set(7, 7, 17, 17); c.drawArc(r, -40, 80, false, p); c.drawArc(r, 140, 80, false, p);
                r.set(3, 3, 21, 21); c.drawArc(r, -40, 80, false, p); c.drawArc(r, 140, 80, false, p);
                break;
            case HomeTiles.SOUND:                                  // two notes joined by a beam
                c.drawCircle(7, 18, 2.8f, p);
                c.drawCircle(17, 16, 2.8f, p);
                q.moveTo(9.8f, 18); q.lineTo(9.8f, 6); q.lineTo(19.8f, 4); q.lineTo(19.8f, 16);
                c.drawPath(q, p);
                break;
            case HomeTiles.CENTER:                                 // screen with a pulse line
                r.set(2.5f, 4, 21.5f, 20);
                c.drawRoundRect(r, 2.5f, 2.5f, p);
                q.moveTo(5.5f, 14); q.lineTo(9, 10.5f); q.lineTo(12, 13.5f); q.lineTo(15, 8.5f); q.lineTo(18.5f, 12);
                c.drawPath(q, p);
                break;
            case HomeTiles.CODES:                                  // warning triangle
                q.moveTo(12, 3.5f); q.lineTo(21.5f, 20); q.lineTo(2.5f, 20); q.close();
                c.drawPath(q, p);
                c.drawLine(12, 9.5f, 12, 14.5f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 17.2f, 1.1f, p);
                break;
            case HomeTiles.TESTS:                                  // spanner
                r.set(12, 2.5f, 21.5f, 12);
                c.drawArc(r, 120, 280, false, p);
                c.drawLine(13.5f, 10.5f, 4.5f, 19.5f, p);
                c.drawLine(4.5f, 19.5f, 6.2f, 21.2f, p);
                c.drawLine(6.2f, 21.2f, 15.2f, 12.2f, p);
                break;
            case HomeTiles.REPORTS:                                // bars
                c.drawLine(5, 20, 5, 12, p); c.drawLine(9.7f, 20, 9.7f, 5, p);
                c.drawLine(14.3f, 20, 14.3f, 9, p); c.drawLine(19, 20, 19, 3.5f, p);
                break;
            case HomeTiles.MAINT:                                  // calendar
                r.set(3.5f, 5, 20.5f, 20.5f);
                c.drawRoundRect(r, 2.5f, 2.5f, p);
                c.drawLine(3.5f, 10, 20.5f, 10, p);
                c.drawLine(8, 3, 8, 7, p); c.drawLine(16, 3, 16, 7, p);
                c.drawLine(7.5f, 14, 13, 14, p); c.drawLine(7.5f, 17.2f, 11, 17.2f, p);
                break;
            case HomeTiles.MANUAL:                                 // open book
                q.moveTo(12, 6.5f); q.lineTo(12, 20);
                q.moveTo(12, 6.5f); q.cubicTo(9.5f, 4.5f, 5.5f, 4.5f, 3, 5.5f); q.lineTo(3, 18.5f); q.cubicTo(5.5f, 17.5f, 9.5f, 17.5f, 12, 20);
                q.cubicTo(14.5f, 17.5f, 18.5f, 17.5f, 21, 18.5f); q.lineTo(21, 5.5f); q.cubicTo(18.5f, 4.5f, 14.5f, 4.5f, 12, 6.5f);
                c.drawPath(q, p);
                break;
            case HomeTiles.WATCH:                                  // pulse line in a ring
                c.drawCircle(12, 12, 9, p);
                q.moveTo(5, 12.5f); q.lineTo(9, 12.5f); q.lineTo(10.8f, 8); q.lineTo(13.4f, 16); q.lineTo(15, 12.5f); q.lineTo(19, 12.5f);
                c.drawPath(q, p);
                break;
            case HomeTiles.LAB:                                    // magnifier with a plus
                c.drawCircle(10, 10, 6.5f, p);
                c.drawLine(14.8f, 14.8f, 21, 21, p);
                c.drawLine(10, 7.2f, 10, 12.8f, p); c.drawLine(7.2f, 10, 12.8f, 10, p);
                break;
            case HomeTiles.LOGS:                                   // page with a folded corner
                q.moveTo(6, 2.8f); q.lineTo(14, 2.8f); q.lineTo(19, 7.8f); q.lineTo(19, 21.2f); q.lineTo(6, 21.2f); q.close();
                c.drawPath(q, p);
                q.reset(); q.moveTo(14, 2.8f); q.lineTo(14, 7.8f); q.lineTo(19, 7.8f);
                c.drawPath(q, p);
                c.drawLine(9, 12.5f, 16, 12.5f, p); c.drawLine(9, 16, 16, 16, p);
                break;
            case HomeTiles.TUNE:                                   // grid with a cursor cell
                r.set(3.5f, 3.5f, 20.5f, 20.5f);
                c.drawRoundRect(r, 2.5f, 2.5f, p);
                c.drawLine(3.5f, 9.2f, 20.5f, 9.2f, p); c.drawLine(3.5f, 14.8f, 20.5f, 14.8f, p);
                c.drawLine(9.2f, 3.5f, 9.2f, 20.5f, p); c.drawLine(14.8f, 3.5f, 14.8f, 20.5f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 1.9f, p);
                break;
            case HomeTiles.SETTINGS:                               // ring with eight teeth
                c.drawCircle(12, 12, 3.6f, p);
                for (int k = 0; k < 8; k++) {
                    double a = Math.PI / 4 * k;
                    float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                    c.drawLine(12 + ca * 6.6f, 12 + sa * 6.6f, 12 + ca * 9.2f, 12 + sa * 9.2f, p);
                }
                break;
            default:
                c.drawCircle(12, 12, 8, p);
        }
        c.restore();
    }
}
