package com.rsevora.reddeck;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/** The PC with rings going out from it, while the phone is looking for it. */
final class Pulse extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable pc;
    private final Ui ui;

    Pulse(android.content.Context c, Ui ui) {
        super(c);
        this.ui = ui;
        pc = c.getDrawable(R.drawable.ic_pc).mutate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float x = getWidth() / 2f, y = getHeight() / 2f, k = ui.dp(48);
        boolean moves = ValueAnimator.areAnimatorsEnabled();
        for (int i = 0; i < 2; i++) {
            float t = moves ? (SystemClock.uptimeMillis() / 2200f + i * .5f) % 1 : .3f + i * .4f;
            p.setColor((int) (70 * (1 - t)) << 24 | 0xff5a4d);
            c.drawCircle(x, y, k + (x - k) * t, p);
        }
        p.setColor(Ui.RED);
        c.drawCircle(x, y, k, p);
        int s = ui.dp(20);
        pc.setBounds((int) x - s, (int) y - s, (int) x + s, (int) y + s);
        pc.setTint(Ui.ON_LIGHT);
        pc.draw(c);
        if (moves) postInvalidateOnAnimation();
    }
}
