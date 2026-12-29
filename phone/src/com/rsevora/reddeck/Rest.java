package com.rsevora.reddeck;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.View;
import java.util.Date;

/**
 * What a phone on its charger shows while nobody touches it: black, with the time and what plays. Black parts of such a
 * screen are switched off. Everything moves a little each minute, so that nothing burns in.
 */
final class Rest extends View {
    private static final int DIM = 0xffa3908c, LOW = 0xff94837f;
    private final Ui ui;
    private final TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private String clock = "", title = "", under = "";
    private float part = -1;
    private long minute;

    Rest(Ui ui) {
        super(ui.a);
        this.ui = ui;
        setContentDescription("Touch to use");
        setBackgroundColor(0xff000000);
    }

    /** title is null when nothing plays; part is how far it is, or less than 0. */
    void set(String title, String under, float part) {
        long now = System.currentTimeMillis();
        String t = DateFormat.getTimeFormat(getContext()).format(new Date(now)), a = title == null ? "" : title, b = title == null ? "" : under;
        if (t.equals(clock) && a.equals(this.title) && b.equals(this.under) && Math.abs(part - this.part) < .004f) return;
        clock = t;
        this.title = a;
        this.under = b;
        this.part = part;
        minute = now / 60000;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float x = getWidth() / 2f + ui.dp(minute * 7 % 25 - 12), y = getHeight() * (getWidth() > getHeight() ? .42f : .44f) + ui.dp(minute * 11 % 49 - 24);
        p.setTextAlign(Paint.Align.CENTER);
        write(c, clock, x, y, 76, DIM, false);
        if (!title.isEmpty()) {
            write(c, title, x, y + ui.dp(54), 20, DIM, true);
            write(c, under, x, y + ui.dp(108), 16, LOW, false);
            if (part >= 0) {
                float w = ui.dp(180), h = ui.dp(4), l = x - w / 2, t = y + ui.dp(72);
                p.setColor(0xff3a3130);
                c.drawRoundRect(l, t, l + w, t + h, h, h, p);
                p.setColor(0xffa8453d);
                c.drawRoundRect(l, t, l + Math.max(h, w * Math.min(1, part)), t + h, h, h, p);
            }
        }
        write(c, "Touch to use", x, getHeight() - ui.dp(getWidth() > getHeight() ? 34 : 70), 16, LOW, false);
    }

    private void write(Canvas c, String s, float x, float y, float size, int color, boolean bold) {
        p.setTypeface(bold ? ui.medium : ui.normal);
        p.setTextSize(ui.dp(size));
        p.setColor(color);
        c.drawText(TextUtils.ellipsize(s, p, getWidth() - ui.dp(64), TextUtils.TruncateAt.END).toString(), x, y, p);
    }
}
