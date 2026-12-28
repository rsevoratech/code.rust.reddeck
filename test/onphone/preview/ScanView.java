package com.rsevora.reddeck;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/** Takes the camera's place in the test copy of the app: a painted desk with a painted code on it.
 *  First the code is away, then it is seen, then read; the text comes with the start of the app. With "slow" there
 *  is time to look at each step. */
final class ScanView extends View {
    interface Found {
        boolean text(String s);
        void seen(QrText.Look l);
        void failed(String why);
    }

    private final Found found;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long from = SystemClock.uptimeMillis();
    private final int pace;
    private boolean closed;

    ScanView(Context c, Found f) {
        super(c);
        found = f;
        pace = ((Activity) c).getIntent().getBooleanExtra("slow", false) ? 10 : 1;
        postDelayed(this::look, 100);
    }

    private void look() {
        if (closed) return;
        long t = SystemClock.uptimeMillis() - from;
        QrText.Look l = new QrText.Look();
        l.bright = 90;
        float s = size(), x = left(), y = top();
        if (t > 400 * pace) {
            l.corners.add(new float[] {x + s * .14f, y + s * .14f});
            l.corners.add(new float[] {x + s * .86f, y + s * .14f});
            l.corners.add(new float[] {x + s * .14f, y + s * .86f});
        }
        found.seen(l);
        String text = ((Activity) getContext()).getIntent().getStringExtra("qr");
        if (t > 900 * pace && text != null && found.text(text)) return;
        invalidate();
        postDelayed(this::look, 100);
    }

    private float size() { return getWidth() * .42f; }
    private float left() { return getWidth() * .36f; }
    private float top() { return getHeight() * .4f; }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(0xff3b4652);
        p.setColor(0xff22282f);
        c.drawRect(getWidth() * .08f, getHeight() * .2f, getWidth() * .95f, getHeight() * .7f, p);
        if (SystemClock.uptimeMillis() - from < 350 * pace) return;
        float s = size(), u = s / 29, x = left(), y = top();
        p.setColor(0xffffffff);
        c.drawRect(x - 2 * u, y - 2 * u, x + s + 2 * u, y + s + 2 * u, p);
        p.setColor(0xff000000);
        for (int i = 0; i < 29; i++) for (int j = 0; j < 29; j++) {
            boolean corner = i < 8 && j < 8 || i > 20 && j < 8 || i < 8 && j > 20;
            if (!corner && (i * 7 + j * 13 + i * j) % 5 < 2) c.drawRect(x + i * u, y + j * u, x + i * u + u, y + j * u + u, p);
        }
        for (int[] k : new int[][] {{0, 0}, {22, 0}, {0, 22}}) {
            float a = x + k[0] * u, b = y + k[1] * u;
            p.setColor(0xff000000);
            c.drawRect(a, b, a + 7 * u, b + 7 * u, p);
            p.setColor(0xffffffff);
            c.drawRect(a + u, b + u, a + 6 * u, b + 6 * u, p);
            p.setColor(0xff000000);
            c.drawRect(a + 2 * u, b + 2 * u, a + 5 * u, b + 5 * u, p);
        }
    }

    boolean hasTorch() { return true; }
    void torch(boolean on) { }
    void close() { closed = true; }
}
