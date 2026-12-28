package com.rsevora.reddeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/** The ground of every screen: dark; while music plays its cover, far out of focus; a red glow where the phone waits. */
final class Backdrop extends View {
    private static final int FADE = 420;
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG), shade = new Paint();
    private final Rect to = new Rect();
    private Bitmap source, now, before;
    private long since;
    private final Paint light = new Paint();
    private boolean glow;

    Backdrop(Context c) {
        super(c);
    }

    void set(Bitmap b) {
        if (b == source) return;
        source = b;
        before = now;
        now = b == null ? null : soft(b);
        since = SystemClock.uptimeMillis();
        invalidate();
    }

    void glow(boolean on) {
        if (on == glow) return;
        glow = on;
        invalidate();
    }

    /** Tiny and smoothed; stretching it over the screen does the rest, at no cost per frame. */
    private static Bitmap soft(Bitmap b) {
        int w = 18, h = 32;
        // The middle of the picture in the shape of the screen.
        int cw = Math.min(b.getWidth(), Math.max(1, b.getHeight() * w / h));
        Bitmap cut = Bitmap.createBitmap(b, (b.getWidth() - cw) / 2, 0, cw, b.getHeight());
        Bitmap s = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(cut, w * 4, h * 4, true), w, h, true).copy(Bitmap.Config.ARGB_8888, true);
        int[] p = new int[w * h], q = new int[w * h];
        s.getPixels(p, 0, w, 0, 0, w, h);
        for (int turn = 0; turn < 6; turn++) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int r = 0, g = 0, l = 0, n = 0;
                    for (int j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++) {
                        for (int i = Math.max(0, x - 1); i <= Math.min(w - 1, x + 1); i++) {
                            int c = p[j * w + i];
                            r += c >> 16 & 255;
                            g += c >> 8 & 255;
                            l += c & 255;
                            n++;
                        }
                    }
                    q[y * w + x] = 0xff000000 | r / n << 16 | g / n << 8 | l / n;
                }
            }
            int[] t = p;
            p = q;
            q = t;
        }
        // Lively, but never so light that white words are lost on it.
        float[] c = new float[3];
        for (int i = 0; i < p.length; i++) {
            Color.colorToHSV(p[i], c);
            c[1] = Math.min(1, c[1] * 1.2f);
            c[2] = Math.min(.66f, c[2]);
            p[i] = Color.HSVToColor(c);
        }
        s.setPixels(p, 0, w, 0, 0, w, h);
        return s;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        shade.setShader(new LinearGradient(0, 0, 0, h, new int[] {0x1a0d090a, 0x800d090a, 0xf50d090a}, new float[] {0, .55f, 1}, Shader.TileMode.CLAMP));
        if (w > 0) light.setShader(new RadialGradient(w / 2f, h * .36f, Math.max(w, h) * .55f, new int[] {0x73ff5a4d, 0x2eff5a4d, 0}, new float[] {0, .45f, 1}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        float t = Math.min(1, (SystemClock.uptimeMillis() - since) / (float) FADE);
        to.set(-getWidth() / 10, -getHeight() / 10, getWidth() * 11 / 10, getHeight() * 11 / 10);
        c.drawColor(Ui.BASE);
        if (glow) c.drawRect(0, 0, getWidth(), getHeight(), light);
        if (before != null && t < 1) draw(c, before, 1 - t);
        if (now != null) draw(c, now, t);
        if (now != null || before != null) c.drawRect(0, 0, getWidth(), getHeight(), shade);
        if (t < 1) postInvalidateOnAnimation();
        else before = null;
    }

    private void draw(Canvas c, Bitmap b, float alpha) {
        picture.setAlpha(Math.round(255 * alpha));
        c.drawBitmap(b, null, to, picture);
    }
}
