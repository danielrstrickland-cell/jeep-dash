package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Sits over the map while an area is being drawn: a finger drag makes a lasso (or a rectangle), and the shape is handed back as screen points. */
final class LassoView extends View {
    interface Done { void onShape(List<PointF> screenPoints); }

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
            halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<PointF> pts = new ArrayList<>();
    private boolean rect;
    private Done done;
    private final float dp;

    LassoView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(3 * dp);
        line.setColor(0xff4da3ff);
        line.setPathEffect(new DashPathEffect(new float[]{10 * dp, 6 * dp}, 0));
        fill.setColor(0x333aa0ff);
        text.setColor(Color_WHITE);
        text.setTextSize(16 * dp);
        halo.setColor(0xff000000);
        halo.setTextSize(16 * dp);
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeWidth(4 * dp);
        setVisibility(GONE);
    }

    private static final int Color_WHITE = 0xffffffff;

    void begin(boolean rectangle, Done d) {
        rect = rectangle;
        done = d;
        pts.clear();
        setVisibility(VISIBLE);
        invalidate();
    }

    void end() {
        setVisibility(GONE);
        pts.clear();
        done = null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pts.clear();
                pts.add(new PointF(e.getX(), e.getY()));
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (rect) {
                    while (pts.size() > 1) pts.remove(pts.size() - 1);
                    pts.add(new PointF(e.getX(), e.getY()));
                } else if (!pts.isEmpty()) {
                    PointF last = pts.get(pts.size() - 1);
                    if (Math.hypot(e.getX() - last.x, e.getY() - last.y) > 4 * dp) pts.add(new PointF(e.getX(), e.getY()));
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                List<PointF> shape = new ArrayList<>();
                if (rect && pts.size() >= 2) {
                    PointF a = pts.get(0), b = pts.get(pts.size() - 1);
                    shape.add(new PointF(a.x, a.y));
                    shape.add(new PointF(b.x, a.y));
                    shape.add(new PointF(b.x, b.y));
                    shape.add(new PointF(a.x, b.y));
                } else {
                    shape.addAll(pts);
                }
                Done d = done;
                // too small to be an area (a tap): ignore
                float minX = 1e9f, maxX = -1e9f, minY = 1e9f, maxY = -1e9f;
                for (PointF p : shape) { minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x); minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y); }
                if (shape.size() >= 3 && maxX - minX > 30 * dp && maxY - minY > 30 * dp && d != null) {
                    pts.clear();
                    d.onShape(shape);
                } else {
                    pts.clear();
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pts.clear();
                invalidate();
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (pts.isEmpty()) {
            String hint = rect ? "drag a finger to stretch a rectangle" : "drag a finger to circle an area";
            float w = text.measureText(hint);
            c.drawText(hint, (getWidth() - w) / 2, getHeight() * 0.18f, halo);
            c.drawText(hint, (getWidth() - w) / 2, getHeight() * 0.18f, text);
            return;
        }
        Path p = new Path();
        if (rect && pts.size() >= 2) {
            PointF a = pts.get(0), b = pts.get(pts.size() - 1);
            p.addRect(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.max(a.x, b.x), Math.max(a.y, b.y), Path.Direction.CW);
        } else {
            p.moveTo(pts.get(0).x, pts.get(0).y);
            for (int i = 1; i < pts.size(); i++) p.lineTo(pts.get(i).x, pts.get(i).y);
            p.close();
        }
        c.drawPath(p, fill);
        c.drawPath(p, line);
    }
}
