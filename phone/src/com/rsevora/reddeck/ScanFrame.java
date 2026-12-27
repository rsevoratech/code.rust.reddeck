package com.rsevora.reddeck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import java.util.List;

/** Drawn over the camera: round corners that glide onto whatever looks like a code, over a field of
 *  soft dots that ripples while the app is looking. */
final class ScanFrame extends View {
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF is = new RectF(), want = new RectF(), rest = new RectF();
    private final float dp;
    private long seenAt = -10000;
    private boolean done;

    ScanFrame(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(4.5f * dp);
        line.setColor(0xffffffff);
        line.setShadowLayer(6 * dp, 0, 0, 0x59000000);
    }

    /** The points are the middles of a code's corner squares, in pixels of this view. */
    void found(List<float[]> points) {
        if (points.size() < 3 || done) return;
        float l = Float.MAX_VALUE, t = l, r = -l, b = -l;
        for (float[] p : points) {
            l = Math.min(l, p[0]);
            t = Math.min(t, p[1]);
            r = Math.max(r, p[0]);
            b = Math.max(b, p[1]);
        }
        float side = Math.max(r - l, b - t);
        if (side < 40 * dp) return; // a grain of noise, not a code
        float m = side * .26f + 14 * dp;
        want.set(l - m, t - m, r + m, b + m);
        seenAt = SystemClock.uptimeMillis();
    }

    void done() {
        done = true;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float s = Math.min(w * .72f, h * .5f), t = h * .43f - s / 2;
        rest.set((w - s) / 2, t, (w + s) / 2, t + s);
        is.set(rest);
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        boolean on = done || now - seenAt < 700;
        RectF to = on ? want : rest;
        float k = on ? .3f : .16f;
        is.set(is.left + (to.left - is.left) * k, is.top + (to.top - is.top) * k,
                is.right + (to.right - is.right) * k, is.bottom + (to.bottom - is.bottom) * k);

        if (!on) {
            float gap = 26 * dp, wave = now % 2400 / 2400f * 1.6f;
            for (float y = is.top + gap; y < is.bottom - gap / 2; y += gap) {
                for (float x = is.left + gap; x < is.right - gap / 2; x += gap) {
                    float away = (float) Math.hypot(x - is.centerX(), y - is.centerY()) / is.width();
                    float near = Math.max(0, 1 - Math.abs(away - wave) * 5);
                    dot.setColor((int) (50 + 190 * near) << 24 | 0xffffff);
                    c.drawCircle(x, y, (1.3f + 1.5f * near) * dp, dot);
                }
            }
        } else {
            dot.setColor(done ? 0x59ffffff : 0x24ffffff);
            c.drawRoundRect(is, 30 * dp, 30 * dp, dot);
        }

        float r = Math.min(34 * dp, is.width() / 3), arm = Math.min(22 * dp, is.width() / 8);
        path.rewind();
        path.moveTo(is.left, is.top + r + arm);
        path.lineTo(is.left, is.top + r);
        path.arcTo(is.left, is.top, is.left + 2 * r, is.top + 2 * r, 180, 90, false);
        path.lineTo(is.left + r + arm, is.top);
        path.moveTo(is.right - r - arm, is.top);
        path.lineTo(is.right - r, is.top);
        path.arcTo(is.right - 2 * r, is.top, is.right, is.top + 2 * r, 270, 90, false);
        path.lineTo(is.right, is.top + r + arm);
        path.moveTo(is.right, is.bottom - r - arm);
        path.lineTo(is.right, is.bottom - r);
        path.arcTo(is.right - 2 * r, is.bottom - 2 * r, is.right, is.bottom, 0, 90, false);
        path.lineTo(is.right - r - arm, is.bottom);
        path.moveTo(is.left + r + arm, is.bottom);
        path.lineTo(is.left + r, is.bottom);
        path.arcTo(is.left, is.bottom - 2 * r, is.left + 2 * r, is.bottom, 90, 90, false);
        path.lineTo(is.left, is.bottom - r - arm);
        c.drawPath(path, line);
        postInvalidateOnAnimation();
    }
}
