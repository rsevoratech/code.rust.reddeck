package com.rsevora.reddeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/** A picture with round corners. On the Playing screen it keeps its shape, on a card it fills it. */
final class Cover extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), under = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Matrix m = new Matrix();
    private final float radius;
    private final boolean whole;
    private Bitmap picture, icon;
    private Drawable sign;
    private float seen = -1;
    private int bar = Ui.RED, ground;
    private float line = -1;
    private boolean bare;

    /** whole: show all of the picture, floating; otherwise fill the view. */
    Cover(Context c, float radius, boolean whole) {
        super(c);
        this.radius = radius;
        this.whole = whole;
    }

    void set(Bitmap b, Bitmap icon, Drawable sign) {
        if (b == picture && icon == this.icon && sign == this.sign) return;
        picture = b;
        this.icon = icon;
        this.sign = sign;
        invalidate();
    }

    /** Shows nothing, but can still be touched. */
    void bare(boolean on) {
        if (bare == on) return;
        bare = on;
        invalidate();
    }

    /** The colour of a card that has no picture. */
    void plain(int color) {
        ground = color;
    }

    /** Only a line, this far along. */
    void line(float part) {
        line = part;
        invalidate();
    }

    /** How much was seen, 0 to 1; a line along the lower edge. Below 0 for none. */
    void seen(float part, int color) {
        if (seen != part || bar != color) {
            seen = part;
            bar = color;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || bare) return;
        if (line >= 0) {
            p.setColor(0x40ffffff);
            c.drawRoundRect(0, 0, w, h, h, h, p);
            p.setColor(bar);
            c.drawRoundRect(0, 0, Math.max(h, w * Math.min(1, line)), h, h, h, p);
            return;
        }
        if (whole) {
            float shape = picture == null ? 1 : Math.max(.7f, Math.min(2, (float) picture.getWidth() / picture.getHeight()));
            float gap = radius * .8f, iw = Math.min(w, (h - gap) * shape), ih = iw / shape;
            r.set((w - iw) / 2, (h - ih) / 2, (w + iw) / 2, (h + ih) / 2);
            under.setColor(Ui.RAISED);
            under.setShadowLayer(radius, 0, radius * .35f, 0x80000000);
            c.drawRoundRect(r, radius, radius, under);
        } else {
            r.set(0, 0, w, h);
        }
        if (picture != null) {
            float s = Math.max(r.width() / picture.getWidth(), r.height() / picture.getHeight());
            m.setScale(s, s);
            float[] eye = Eye.of(picture);
            m.postTranslate(r.left + Eye.shift(r.width(), picture.getWidth() * s, eye[0], .5f), r.top + Eye.shift(r.height(), picture.getHeight() * s, eye[1], .42f));
            BitmapShader b = new BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            b.setLocalMatrix(m);
            p.setColor(0xffffffff); // how solid the last colour was would count too
            p.setShader(b);
            c.drawRoundRect(r, radius, radius, p);
            p.setShader(null);
        } else {
            p.setColor(whole ? 0xff2a1f21 : ground != 0 ? ground : Ui.GLASS);
            c.drawRoundRect(r, radius, radius, p);
            float s = Math.min(r.width(), r.height()) * (whole ? .17f : .16f);
            if (icon != null) {
                p.setColor(0xffffffff);
                c.drawBitmap(icon, null, new RectF(r.centerX() - s, r.centerY() - s, r.centerX() + s, r.centerY() + s), p);
            } else if (sign != null) {
                sign.setBounds((int) (r.centerX() - s), (int) (r.centerY() - s), (int) (r.centerX() + s), (int) (r.centerY() + s));
                sign.setTint(Ui.FAINT);
                sign.draw(c);
            }
        }
        if (seen >= 0) {
            float t = Math.max(h * .035f, radius * .2f), in = radius * .7f, y = r.bottom - in * .75f, end = r.right - in;
            p.setColor(0x66ffffff);
            c.drawRoundRect(r.left + in, y - t / 2, end, y + t / 2, t, t, p);
            p.setColor(bar);
            c.drawRoundRect(r.left + in, y - t / 2, r.left + in + Math.max(t, (end - r.left - in) * Math.min(1, seen)), y + t / 2, t, t, p);
        }
    }
}
