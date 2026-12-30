package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * The pad of the magic remote. While a thumb rests on it the PC's pointer follows where the phone points; a thumb that
 * slides moves it like a touchpad. A tap clicks, a tap followed at once by a hold drags, two fingers zoom.
 * On the TV's remote the pointer follows the phone by itself: a tap clicks, a thumb that rests holds it still, and one
 * that slides scrolls.
 */
final class PointPad {
    final View view;
    private final MainActivity app;
    private final Ui ui;
    private final Motion motion;
    private final Glow pad;
    /** Words on the pad, which go while it is used. */
    private View hint;
    private boolean shown;
    /** On the TV, with a phone that can tell where it points. */
    private final boolean free;
    private final Free own = new Free();

    /** How long a still thumb rests before the phone's own movement counts, so that a tap clicks where one aimed. */
    private static final int REST = 140;
    private static final int AGAIN = 300;
    /** Ten-thousandths of the monitor's width: for one radian of turning, and for one dp of sliding. */
    private static final float TURN = 16000, SLIDE = 22;

    /** small: a field of the TV's remote instead of the whole screen. */
    @SuppressLint("ClickableViewAccessibility")
    PointPad(MainActivity app, Ui ui, boolean small) {
        this.app = app;
        this.ui = ui;
        motion = new Motion();
        view = pad = new Glow(small);
        pad.setContentDescription("Pointer pad");
        free = small && motion.works();
        pad.setOnTouchListener(free ? own : new Pad());
        pad.setTag(this);
    }

    void hint(View words) {
        hint = words;
    }

    /** Whether this phone can tell where it points; without that the pad is a touchpad. */
    boolean points() {
        return motion.works();
    }

    /** The sensors only run while the pad can be seen. */
    void shown(boolean on) {
        if (on == shown) return;
        shown = on;
        if (on) {
            motion.start();
            if (free) own.start();
        } else {
            motion.stop();
            pad.rest();
        }
    }

    /** The pointer goes to the middle of the TV, where one finds it. */
    void middle() {
        if (!free || !shown) return;
        motion.take();
        app.hand("middle");
    }

    /** The phone turned like this, in radians a second; also for a test, which cannot take it in its hand. */
    void turned(float[] how, long at) {
        motion.turned(how, at);
    }

    private void light(boolean on) {
        if (!on) pad.rest();
        if (hint != null) hint.animate().alpha(on ? 0 : 1).setDuration(150);
    }

    /** The same light for the touchpad of the TV's remote. */
    Glow glow() {
        return new Glow(true);
    }

    /** The pad: dark, with a red light where the finger is. Drawn only when something moves. */
    final class Glow extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), wash = new Paint(), near = new Paint();
        private final Matrix m = new Matrix();
        private final RadialGradient far, close;
        /** Its size beside that of the large pad, and its ground. */
        private final float k;
        private final int ground;
        private float x, y, toX, toY, big, toBig;

        Glow(boolean small) {
            super(app);
            k = small ? .66f : 1;
            ground = small ? 0xff251b1d : Ui.BASE;
            far = light(ui.dp(430) * k, small ? 0x40 : 0x66);
            close = light(ui.dp(70) * k, 0xb3);
            if (small) {
                setOutlineProvider(new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, Outline o) {
                        o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), ui.dp(40));
                    }
                });
                setClipToOutline(true);
            }
            wash.setShader(far);
            near.setShader(close);
        }

        private RadialGradient light(float r, int strong) {
            return new RadialGradient(0, 0, r, new int[] {strong << 24 | 0xff5a4d, strong / 3 << 24 | 0xff5a4d, 0xff5a4d}, new float[] {0, .45f, 1}, Shader.TileMode.CLAMP);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            rest();
            x = toX;
            y = toY;
        }

        void at(float x, float y) {
            toX = x;
            toY = y;
            toBig = 1;
            invalidate();
        }

        void rest() {
            toX = getWidth() / 2f;
            toY = getHeight() * (getWidth() > getHeight() ? .36f : .4f);
            toBig = 0;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float soon = toBig > 0 ? .45f : .2f;
            x += (toX - x) * soon;
            y += (toY - y) * soon;
            big += (toBig - big) * .25f;
            if (Math.hypot(toX - x, toY - y) > .5f || Math.abs(toBig - big) > .01f) postInvalidateOnAnimation();
            c.drawColor(ground);
            m.setTranslate(x, y);
            far.setLocalMatrix(m);
            c.drawRect(0, 0, getWidth(), getHeight(), wash);
            close.setLocalMatrix(m);
            c.drawCircle(x, y, ui.dp(70) * k, near);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ui.dp(1));
            int[] ring = {58, 104, 152};
            for (int i = 0; i < 3; i++) {
                p.setColor((i == 0 ? 0xb3 : i == 1 ? 0x59 : 0x2e) << 24 | 0xff5a4d);
                c.drawCircle(x, y, ui.dp(ring[i]) * k * (1 + big * .12f), p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.RED);
            c.drawCircle(x, y, ui.dp(26) * k * (1 + big * .25f), p);
        }
    }

    /** The TV's way: the phone points without being touched. */
    private final class Free implements View.OnTouchListener, Choreographer.FrameCallback {
        /** What was moved in the last pictures before a touch: pressing a thumb down shakes the phone. */
        private static final int BACK = 5, SHAKEN = 220;
        private final int[] lastX = new int[BACK], lastY = new int[BACK];
        private int now;
        private float y, fromX, fromY, sumX, sumY, wheel, felt;
        private long downAt;
        private boolean down, slides;

        void start() {
            down = false;
            sumX = sumY = 0;
            java.util.Arrays.fill(lastX, 0);
            java.util.Arrays.fill(lastY, 0);
            middle();
            Choreographer.getInstance().removeFrameCallback(this);
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override
        public void doFrame(long t) {
            if (!shown) return;
            Choreographer.getInstance().postFrameCallback(this);
            float[] m = motion.take();
            if (down) return;
            sumX += m[0] * TURN;
            sumY += m[1] * TURN;
            int dx = (int) sumX, dy = (int) sumY;
            sumX -= dx;
            sumY -= dy;
            now = (now + 1) % BACK;
            lastX[now] = dx;
            lastY[now] = dy;
            if (dx == 0 && dy == 0) return;
            app.move(dx, dy);
            app.pointed();
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down = true;
                    slides = false;
                    fromX = e.getX();
                    fromY = y = e.getY();
                    wheel = felt = 0;
                    downAt = SystemClock.uptimeMillis();
                    steady();
                    pad.at(fromX, fromY);
                    light(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    pad.at(e.getX(), e.getY());
                    if (!slides && Math.hypot(e.getX() - fromX, e.getY() - fromY) > ui.dp(10)) {
                        slides = true;
                        y = e.getY();
                    }
                    if (slides) scroll(e.getY() - y);
                    y = e.getY();
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    slides = true; // two fingers do not click
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                    y = e.getY(e.getActionIndex() == 0 ? 1 : 0);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && !slides && SystemClock.uptimeMillis() - downAt < 350) {
                        app.hand("click");
                        pad.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    }
                    if (slides) ui.draggedAt = SystemClock.elapsedRealtime();
                    motion.take(); // how it was moved while it was held still
                    down = false;
                    light(false);
                    break;
                default:
                    break;
            }
            return true;
        }

        /** Back to where one aimed; a phone that was on its way is left alone. */
        private void steady() {
            int x = 0, y = 0;
            for (int i = 0; i < BACK; i++) {
                x += lastX[i];
                y += lastY[i];
                lastX[i] = lastY[i] = 0;
            }
            if ((x != 0 || y != 0) && Math.hypot(x, y) < SHAKEN) app.move(-x, -y);
        }

        /** As on the phone itself: the page goes with the finger. */
        private void scroll(float dy) {
            wheel += dy / ui.dp(100) * 100 * 4.5f;
            felt += Math.abs(dy);
            if (Math.abs(wheel) >= 12) {
                app.wheel((int) wheel);
                wheel -= (int) wheel;
            }
            if (felt > ui.dp(28)) {
                felt = 0;
                pad.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }
    }

    private final class Pad implements View.OnTouchListener, Choreographer.FrameCallback {
        private float x, y, fromX, fromY, sumX, sumY, moved, apart;
        private long downAt, tapAt, sentAt;
        private boolean down, slides, points, drags, second, pinches;
        private int zoomed;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = fromX = e.getX();
                    y = fromY = e.getY();
                    sumX = sumY = moved = 0;
                    downAt = SystemClock.uptimeMillis();
                    second = downAt - tapAt < AGAIN;
                    slides = points = drags = false;
                    down = true;
                    pad.at(x, y);
                    Choreographer.getInstance().removeFrameCallback(this);
                    Choreographer.getInstance().postFrameCallback(this);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (!pinches) pinch();
                    apart = 0;
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    apart = 0; // other fingers, another distance
                    return true;
                case MotionEvent.ACTION_MOVE:
                    pad.at(e.getX(), e.getY());
                    if (pinches) {
                        zoom(e);
                        return true;
                    }
                    if (!down) return true;
                    float dx = e.getX() - x, dy = e.getY() - y;
                    if (!slides && !points && Math.hypot(e.getX() - fromX, e.getY() - fromY) > ui.dp(8)) begin(false);
                    if (slides || points) {
                        // Slow is exact, quick goes far.
                        float dp = ui.dp(100) / 100f, much = (float) Math.hypot(dx, dy) / dp;
                        float k = SLIDE / dp * Math.min(2.2f, .6f + much * .09f);
                        // A thumb that only rests is never quite still.
                        if (slides || much > 1.5f) add(dx * k, dy * k);
                    }
                    x = e.getX();
                    y = e.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pinches) {
                        pinches = false;
                        tapAt = 0;
                        ui.draggedAt = SystemClock.elapsedRealtime();
                        light(false);
                    }
                    if (!down) return true;
                    down = false;
                    flush();
                    long now = SystemClock.uptimeMillis();
                    boolean tap = !slides && moved < 60 && now - downAt < 350 && e.getActionMasked() == MotionEvent.ACTION_UP;
                    if (drags) app.hand("up");
                    else if (tap) {
                        app.hand("click");
                        pad.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    }
                    tapAt = tap && !drags ? now : 0;
                    pad.rest();
                    if (slides || points) {
                        ui.draggedAt = SystemClock.elapsedRealtime();
                        light(false);
                    }
                    return true;
                default:
                    return true;
            }
        }

        private void begin(boolean point) {
            points = point;
            slides = !point;
            motion.take(); // what came before does not count
            light(true);
            if (second) {
                drags = true;
                app.hand("down");
                pad.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
        }

        /** From the second finger until all are up the pointer stands still. */
        private void pinch() {
            pinches = true;
            if (down) flush();
            down = false;
            if (drags) app.hand("up");
            drags = false;
            light(true);
        }

        private void zoom(MotionEvent e) {
            if (!shown || e.getPointerCount() < 2) return;
            float now = Math.max(ui.dp(40), (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)));
            if (apart == 0) {
                apart = now;
                zoomed = 0;
            }
            int n = Aim.zoom(apart, now, zoomed);
            zoomed += n;
            for (int i = Math.abs(n); i > 0; i--) app.hand(n > 0 ? "in" : "out");
            if (n != 0) pad.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }

        private void add(float dx, float dy) {
            sumX += dx;
            sumY += dy;
            moved += Math.abs(dx) + Math.abs(dy);
        }

        @Override
        public void doFrame(long t) {
            if (!down) return;
            if (!shown) { // left in the middle of it
                down = false;
                if (drags) app.hand("up");
                light(false);
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (!slides && !points && motion.works() && now - downAt > REST) begin(true);
            if (points) {
                float[] m = motion.take();
                add(m[0] * TURN, m[1] * TURN);
            }
            flush();
            // The PC lets go of a drag it hears nothing of.
            if (drags && now - sentAt > 800) {
                app.move(0, 0);
                sentAt = now;
            }
            Choreographer.getInstance().postFrameCallback(this);
        }

        private void flush() {
            int dx = (int) sumX, dy = (int) sumY;
            if (dx == 0 && dy == 0) return;
            sumX -= dx;
            sumY -= dy;
            sentAt = SystemClock.uptimeMillis();
            app.move(dx, dy);
        }
    }

    /** How the phone turns, whichever way it is held: left and right around the plumb line, up and down across it. */
    private final class Motion implements SensorEventListener {
        private final SensorManager all = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        private final Sensor turn = all.getDefaultSensor(Sensor.TYPE_GYROSCOPE), down = all.getDefaultSensor(Sensor.TYPE_GRAVITY);
        private final float[] up = {0, 0, 1};
        private float x, y, calmX, calmY;
        private long at;
        private int side;

        boolean works() {
            return turn != null && down != null;
        }

        void start() {
            if (!works()) return;
            at = 0;
            x = y = 0;
            calmX = calmY = 0;
            side = app.getWindowManager().getDefaultDisplay().getRotation();
            all.registerListener(this, turn, 8000);
            all.registerListener(this, down, 20000);
        }

        void stop() {
            all.unregisterListener(this);
        }

        /** Both are told on the screen's thread, as is this. */
        float[] take() {
            float[] r = {x, y};
            x = y = 0;
            return r;
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            float[] v = e.values;
            if (e.sensor == down) {
                float n = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
                if (n > 1) for (int i = 0; i < 3; i++) up[i] = v[i] / n;
                return;
            }
            turned(v, e.timestamp);
        }

        void turned(float[] v, long now) {
            float s = at == 0 ? 0 : Math.max(0, Math.min(.05f, (now - at) * 1e-9f));
            at = now;
            float[] r = Aim.turn(v, up, side == Surface.ROTATION_90 ? 1 : side == Surface.ROTATION_180 ? 2 : side == Surface.ROTATION_270 ? 3 : 0);
            calmX += (r[0] - calmX) * .3f;
            calmY += (r[1] - calmY) * .3f;
            float k = Aim.gain((float) Math.hypot(calmX, calmY)) * s;
            x += r[0] * k;
            y += r[1] * k;
        }

        @Override
        public void onAccuracyChanged(Sensor s, int n) {}
    }
}
