package com.rsevora.reddeck;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/** A thin line to move along: the position, or the volume with its sign at the left. */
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
    private final boolean sound;
    private final Ui ui;
    private final Moved moved;
    private final Drawable loud, quiet;
    private float part, grown, downX, downPart, before;
    /** Where 100 % is on a line that goes on to 200 %; 0 when it ends there. */
    private float mark;
    private int color = Ui.RED;
    private boolean held, tells;

    Slide(Ui ui, boolean sound, String name, Moved moved) {
        super(ui.a);
        this.ui = ui;
        this.sound = sound;
        this.moved = moved;
        loud = sound ? ui.a.getDrawable(R.drawable.ic_volume).mutate() : null;
        quiet = sound ? ui.a.getDrawable(R.drawable.ic_muted).mutate() : null;
        setContentDescription(name);
        setFocusable(true);
    }

    boolean held() {
        return held;
    }

    float part() {
        return part;
    }

    /** Where the line begins. */
    private int from() {
        return sound ? ui.dp(40) : 0;
    }

    /** Keeps the number beside the line, and a knob on it. */
    void tells(boolean on) {
        tells = on;
    }

    /** How long the line is. */
    private float across() {
        return getWidth() - from() - (tells ? ui.dp(52) : 0);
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
        float l = from(), w = across(), h = getHeight();
        // Grows a little under the finger.
        float want = held ? 1 : 0;
        grown += (want - grown) * .3f;
        if (Math.abs(want - grown) > .02f) postInvalidateOnAnimation();
        else grown = want;
        float t = ui.dp(5 + 7 * grown), y = h / 2, top = y - t / 2, end = y + t / 2, x = Math.max(t, w * part);
        p.setColor(0x38fff6f2);
        c.drawRoundRect(l, top, l + w, end, t, t, p);
        if (!sound) {
            p.setColor(color);
            c.drawRoundRect(l, top, l + x, end, t, t, p);
            if (grown < .98f) {
                p.setColor(Ui.INK);
                c.drawCircle(Math.min(w - ui.dp(7), Math.max(ui.dp(7), w * part)), y, ui.dp(7) * (1 - grown), p);
            }
            return;
        }
        if (mark > 0 && part > mark) { // louder than the film itself is
            p.setColor(Ui.RED);
            c.drawRoundRect(l, top, l + x, end, t, t, p);
        }
        p.setColor(Ui.INK);
        if (part > 0) c.drawRoundRect(l, top, l + (mark > 0 ? Math.min(x, w * mark) : x), end, t, t, p);
        if (mark > 0) {
            p.setColor(part > mark ? 0x80000000 : 0x80fff6f2);
            c.drawRect(l + w * mark - ui.dp(1), y - ui.dp(5), l + w * mark + ui.dp(1), y + ui.dp(5), p);
        }
        if (tells) {
            p.setColor(Ui.INK);
            c.drawCircle(l + Math.max(ui.dp(9), Math.min(w - ui.dp(9), w * part)), y, ui.dp(9 + 2 * grown), p);
        }
        if (tells || held || mark > 0 && part > mark + .002f) {
            p.setTypeface(ui.strong);
            p.setTextSize(ui.dp(tells ? 17 : 13));
            p.setColor(Ui.INK);
            String n = Math.round(part / (mark > 0 ? mark : 1) * 100) + (tells ? "" : "%");
            c.drawText(n, getWidth() - p.measureText(n), tells ? y + ui.dp(6) : y - ui.dp(11), p);
        }
        Drawable d = part < .005f ? quiet : loud;
        int s = ui.dp(24), up = (int) (h - s) / 2;
        d.setBounds(0, up, s, up + s);
        d.setTint(Ui.SOFT);
        d.draw(c);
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
                downPart = sound ? part : e.getX() / getWidth();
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
        part = Math.max(0, Math.min(1, downPart + (e.getX() - downX) / across()));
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
