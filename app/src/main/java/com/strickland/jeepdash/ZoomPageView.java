package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** One rendered PDF page with pinch zoom, pan and double-tap; matched words drawn as translucent boxes over it. */
final class ZoomPageView extends View {
    private Bitmap page;
    private List<float[]> marks = new ArrayList<>();
    private final Matrix m = new Matrix();
    private final float[] v = new float[9];
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG), hl = new Paint(), note = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ScaleGestureDetector scale;
    private final GestureDetector gestures;
    private String message = "";

    ZoomPageView(Context c) {
        super(c);
        hl.setColor(Color.argb(110, 250, 204, 21));
        note.setColor(Ui.T2);
        note.setTextSize(Ui.dp(c, 15));
        note.setTextAlign(Paint.Align.CENTER);
        scale = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                m.postScale(d.getScaleFactor(), d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                clamp();
                invalidate();
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                m.postTranslate(-dx, -dy);
                clamp();
                invalidate();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (zoom() > fitZoom() * 1.5f) fit(); else { m.postScale(2.5f, 2.5f, e.getX(), e.getY()); clamp(); }
                invalidate();
                return true;
            }

            @Override
            public boolean onDown(MotionEvent e) { return true; }
        });
    }

    void show(Bitmap b, List<float[]> boxes) {
        page = b;
        marks = boxes == null ? new ArrayList<>() : boxes;
        message = "";
        fit();
        invalidate();
    }

    void setMarks(List<float[]> boxes) { marks = boxes == null ? new ArrayList<>() : boxes; invalidate(); }

    void say(String s) { page = null; message = s; invalidate(); }

    private float zoom() { m.getValues(v); return v[Matrix.MSCALE_X]; }

    private float fitZoom() {
        if (page == null || getWidth() == 0) return 1;
        return Math.min(getWidth() / (float) page.getWidth(), getHeight() / (float) page.getHeight());
    }

    private void fit() {
        m.reset();
        if (page == null || getWidth() == 0) return;
        float f = fitZoom();
        m.postScale(f, f);
        m.postTranslate((getWidth() - page.getWidth() * f) / 2f, (getHeight() - page.getHeight() * f) / 2f);
    }

    private void clamp() {
        if (page == null) return;
        float z = zoom(), min = fitZoom() * 0.9f, max = fitZoom() * 8f;
        if (z < min) m.postScale(min / z, min / z, getWidth() / 2f, getHeight() / 2f);
        else if (z > max) m.postScale(max / z, max / z, getWidth() / 2f, getHeight() / 2f);
        RectF r = new RectF(0, 0, page.getWidth(), page.getHeight());
        m.mapRect(r);
        float dx = 0, dy = 0;
        if (r.width() <= getWidth()) dx = (getWidth() - r.width()) / 2f - r.left; else if (r.left > 0) dx = -r.left; else if (r.right < getWidth()) dx = getWidth() - r.right;
        if (r.height() <= getHeight()) dy = (getHeight() - r.height()) / 2f - r.top; else if (r.top > 0) dy = -r.top; else if (r.bottom < getHeight()) dy = getHeight() - r.bottom;
        m.postTranslate(dx, dy);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) { fit(); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        getParent().requestDisallowInterceptTouchEvent(true);
        scale.onTouchEvent(e);
        if (!scale.isInProgress()) gestures.onTouchEvent(e);
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(Color.rgb(32, 38, 46));
        if (page == null) {
            c.drawText(message, getWidth() / 2f, getHeight() / 2f, note);
            return;
        }
        c.drawBitmap(page, m, paint);
        float w = page.getWidth(), h = page.getHeight();
        RectF r = new RectF();
        for (float[] b : marks) {
            r.set(b[0] * w, b[1] * h, b[2] * w, b[3] * h);
            m.mapRect(r);
            c.drawRect(r, hl);
        }
    }
}
