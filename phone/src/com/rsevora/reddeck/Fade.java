package com.rsevora.reddeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.view.View;

/** A large picture without edges: it melts into the ground below it, or sideways to one side of it. */
final class Fade extends View {
    private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG), down = new Paint(), side = new Paint();
    private final Matrix m = new Matrix();
    static final int DOWN = 0, LEFT = 1, RIGHT = 2;
    private final int way;
    private Bitmap picture;
    private int ground;

    Fade(Context c, int way) {
        super(c);
        this.way = way;
        down.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        side.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setLayerType(LAYER_TYPE_HARDWARE, null); // drawn once, then only moved
    }

    /** The colour is shown while there is no picture. */
    void set(Bitmap b, int color) {
        if (b == picture && color == ground) return;
        picture = b;
        ground = color;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        // Upright the words stand on its lower part, and the clock on the upper edge.
        boolean wide = way == LEFT;
        int[] c = wide ? new int[] {0xff000000, 0xff000000, 0} : new int[] {0x8c000000, 0xff000000, 0xff000000, 0x2e000000, 0};
        down.setShader(new LinearGradient(0, 0, 0, h, c, wide ? new float[] {0, .6f, 1} : new float[] {0, .2f, .42f, .76f, 1}, Shader.TileMode.CLAMP));
        // On the left the bar stands on it.
        side.setShader(way == RIGHT ? new LinearGradient(0, 0, w, 0, new int[] {0x99000000, 0xff000000, 0xff000000, 0}, new float[] {0, .22f, .5f, 1}, Shader.TileMode.CLAMP)
                : new LinearGradient(0, 0, w, 0, new int[] {0, 0xff000000}, new float[] {0, .55f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (picture == null) {
            c.drawColor(ground);
        } else {
            float s = Math.max(w / picture.getWidth(), h / picture.getHeight());
            m.setScale(s, s);
            float[] eye = Eye.of(picture);
            m.postTranslate(Eye.shift(w, picture.getWidth() * s, eye[0], way == LEFT ? .6f : way == RIGHT ? .52f : .5f), Eye.shift(h, picture.getHeight() * s, eye[1], way == DOWN ? .36f : .45f));
            c.drawBitmap(picture, m, p);
        }
        if (way != RIGHT) c.drawRect(0, 0, w, h, down);
        if (way != DOWN) c.drawRect(0, 0, w, h, side);
    }
}
