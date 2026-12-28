package com.rsevora.reddeck;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/** A line to move along: thin for the position, a filled pill with its icon inside for the volume. */
final class Slide extends View {
    interface Moved {
        /** done is false while the finger is still down. */
        void to(float part, boolean done);

        /** The drag was called off. */
        default void back(float part) {
            to(part, false);
        }
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final boolean pill;
    private final Ui ui;
    private final Moved moved;
    private final Drawable loud, quiet;
    private float part, grown, downX, downPart, before;
    /** Where 100 % is on a line that goes on to 200 %; 0 when it ends there. */
    private float mark;
    private int color = Ui.RED;
    private boolean held;

    Slide(Ui ui, boolean pill, String name, Moved moved) {
        super(ui.a);
        this.ui = ui;
        this.pill = pill;
        this.moved = moved;
        loud = pill ? ui.a.getDrawable(R.drawable.ic_volume).mutate() : null;
        quiet = pill ? ui.a.getDrawable(R.drawable.ic_muted).mutate() : null;
        setContentDescription(name);
        setFocusable(true);
    }

    boolean held() {
        return held;
    }

    float part() {
        return part;
    }

    void mark(float at) {
        if (at == mark || held) return;
        mark = at;
        invalidate();
    }

    void set(float v, int color) {
        if (held) return; // the finger wins
        v = Math.max(0, Math.min(1, v));
        if (Math.abs(v - part) > .0004f || color != this.color) {
            part = v;
            this.color = color;
            invalidate();
        }
    }

    /** A drag that starts at the edge of the screen belongs to the line, not to the system's Back. */
    @Override
    protected void onLayout(boolean c, int l, int t, int r, int b) {
        super.onLayout(c, l, t, r, b);
        if (android.os.Build.VERSION.SDK_INT >= 29) setSystemGestureExclusionRects(java.util.Collections.singletonList(new android.graphics.Rect(-ui.dp(40), 0, getWidth() + ui.dp(40), getHeight())));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (pill) {
            float k = h / 2;
            r.set(0, 0, w, h);
            clip.rewind();
            clip.addRoundRect(r, k, k, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawColor(Ui.GLASS);
            p.setColor(held ? Ui.INK : 0xd9fff6f2);
            c.drawRect(0, 0, w * part, h, p);
            if (mark > 0) {
                // Louder than the film itself is.
                p.setColor(Ui.RED);
                if (part > mark) c.drawRect(w * mark, 0, w * part, h, p);
                p.setColor(0x80000000);
                c.drawRect(w * mark - ui.dp(1), h * .3f, w * mark + ui.dp(1), h * .7f, p);
            }
            c.restore();
            if (mark > 0 && (held || part > mark + .002f)) {
                p.setTypeface(ui.strong);
                p.setTextSize(ui.dp(15));
                String n = Math.round(part / mark * 100) + "%";
                float x = w - ui.dp(16) - p.measureText(n);
                p.setColor(w * part > x + p.measureText(n) / 2 ? Ui.ON_LIGHT : Ui.INK);
                c.drawText(n, x, h / 2 + ui.dp(5), p);
            }
            Drawable d = part < .005f ? quiet : loud;
            int s = ui.dp(22), x = ui.dp(16), y = (int) (h - s) / 2;
            d.setBounds(x, y, x + s, y + s);
            d.setTint(w * part > x + s * .6f ? Ui.ON_LIGHT : Ui.INK);
            d.draw(c);
            return;
        }
        // Grows a little under the finger.
        float want = held ? 1 : 0;
        grown += (want - grown) * .3f;
        if (Math.abs(want - grown) > .02f) postInvalidateOnAnimation();
        else grown = want;
        float t = ui.dp(5 + 7 * grown), y = h / 2, x = Math.max(t, w * part);
        p.setColor(0x38fff6f2);
        c.drawRoundRect(0, y - t / 2, w, y + t / 2, t, t, p);
        p.setColor(color);
        c.drawRoundRect(0, y - t / 2, x, y + t / 2, t, t, p);
        if (grown < .98f) {
            p.setColor(Ui.INK);
            c.drawCircle(Math.min(w - ui.dp(7), Math.max(ui.dp(7), w * part)), y, ui.dp(7) * (1 - grown), p);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        ui.draggedAt = android.os.SystemClock.elapsedRealtime();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                held = true;
                before = part;
                downX = e.getX();
                // The volume moves from where it is, so a touch never makes it suddenly loud.
                downPart = pill ? part : e.getX() / getWidth();
                getParent().requestDisallowInterceptTouchEvent(true);
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                move(e, false);
                return true;
            case MotionEvent.ACTION_MOVE:
                move(e, false);
                return true;
            case MotionEvent.ACTION_UP:
                move(e, true);
                held = false;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                // The system took the finger away, so this was not meant: back to where it was.
                held = false;
                part = before;
                moved.back(part);
                invalidate();
                return true;
            default:
                return false;
        }
    }

    private void move(MotionEvent e, boolean done) {
        float was = part;
        part = Math.max(0, Math.min(1, downPart + (e.getX() - downX) / getWidth()));
        if (mark > 0) {
            if (Math.abs(part - mark) < .02f && Math.abs(e.getX() - downX) > ui.dp(4)) part = mark; // 100 % is easy to hit
            if (part == mark && was != mark) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        invalidate();
        moved.to(part, done);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) {
        super.onInitializeAccessibilityNodeInfo(i);
        i.setClassName("android.widget.SeekBar");
        i.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, part * 100));
        i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }

    @Override
    public boolean performAccessibilityAction(int a, Bundle b) {
        boolean more = a == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, less = a == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        if (!more && !less) return super.performAccessibilityAction(a, b);
        part = Math.max(0, Math.min(1, part + (more ? .05f : -.05f)));
        invalidate();
        moved.to(part, true);
        return true;
    }
}
