package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The magic remote. While a thumb rests on the pad the PC's pointer follows where the phone points; a thumb that
 * slides moves it like a touchpad. A tap clicks, a tap followed at once by a hold drags, two fingers zoom.
 */
final class RemoteScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final Motion motion;
    private final Glow pad;
    private final FrameLayout over;
    private final LinearLayout hint;
    private final ImageView play;
    private boolean shown;

    /** How long a still thumb rests before the phone's own movement counts, so that a tap clicks where one aimed. */
    private static final int REST = 140;
    private static final int AGAIN = 300;
    /** Ten-thousandths of the monitor's width: for one radian of turning, and for one dp of sliding. */
    private static final float TURN = 16000, SLIDE = 22;

    @SuppressLint("ClickableViewAccessibility")
    RemoteScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        motion = new Motion();
        view = new FrameLayout(app);
        pad = new Glow();
        pad.setContentDescription("Pointer pad");
        pad.setOnTouchListener(new Pad());
        view.addView(pad, Ui.fill());

        // What lies on the pad keeps clear of the system's bars.
        over = new FrameLayout(app);
        view.addView(over, Ui.fill());
        LinearLayout low = ui.column();
        low.setGravity(Gravity.CENTER_HORIZONTAL);
        hint = ui.column();
        hint.setGravity(Gravity.CENTER);
        hint.addView(ui.text(motion.works() ? "Hold and point the phone" : "Slide to move", 18, Ui.INK, ui.strong, 1), ui.box(-2, -2));
        hint.addView(ui.text(motion.works() ? "Tap to click, slide for small steps, pinch to zoom" : "Tap to click, pinch to zoom", 14, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-2, -2), 0, 7, 0, 0));
        low.addView(hint, ui.margins(ui.box(-2, -2), 0, 0, 0, wide ? 14 : 30));
        LinearLayout keys = ui.row();
        play = ui.button(R.drawable.ic_play, "Play", wide ? 72 : 84, wide ? 34 : 40, Ui.INK, Ui.ON_LIGHT, v -> app.toggle());
        View[] all = {ui.button(R.drawable.ic_back, "Page back", 64, 28, Ui.GLASS_ON, Ui.INK, v -> app.hand("back")), play,
                ui.button(R.drawable.ic_menu, "Right click", 64, 28, Ui.GLASS_ON, Ui.INK, v -> app.hand("menu"))};
        for (View v : all) {
            int s = v != play ? 64 : wide ? 72 : 84;
            keys.addView(v, ui.margins(ui.box(s, s), 13, 0, 13, 0));
        }
        low.addView(keys);
        over.addView(low, ui.margins(new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL), 0, 0, 0, wide ? 16 : 32));

        FrameLayout wheel = new FrameLayout(app);
        wheel.setBackground(ui.round(Ui.GLASS, 27));
        wheel.setContentDescription("Scroll");
        ImageView w = new ImageView(app);
        w.setImageResource(R.drawable.ic_scroll);
        w.setImageTintList(ColorStateList.valueOf(Ui.SOFT));
        wheel.addView(w, new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER));
        wheel.setOnTouchListener(new Wheel());
        over.addView(wheel, ui.margins(new FrameLayout.LayoutParams(ui.dp(54), ui.dp(wide ? 280 : 400), Gravity.END | (wide ? Gravity.CENTER_VERTICAL : Gravity.TOP)), 0, wide ? 0 : 120, 14, 0));
        over.addView(ui.button(R.drawable.ic_back, "Back to the shortcuts", 50, 24, Ui.GLASS, Ui.INK, v -> app.go(MainActivity.TILES)),
                ui.margins(new FrameLayout.LayoutParams(ui.dp(50), ui.dp(50), Gravity.TOP | Gravity.START), 20, 12, 0, 0));
    }

    void edges(int left, int top, int right, int bottom) {
        over.setPadding(left, top, right, bottom);
    }

    /** The pad: dark, with a red light where the finger is. Drawn only when something moves. */
    private final class Glow extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), wash = new Paint(), near = new Paint();
        private final Matrix m = new Matrix();
        private final RadialGradient far = light(ui.dp(430), 0x66), close = light(ui.dp(70), 0xb3);
        private float x, y, toX, toY, big, toBig;

        Glow() {
            super(app);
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
            float k = toBig > 0 ? .45f : .2f;
            x += (toX - x) * k;
            y += (toY - y) * k;
            big += (toBig - big) * .25f;
            if (Math.hypot(toX - x, toY - y) > .5f || Math.abs(toBig - big) > .01f) postInvalidateOnAnimation();
            c.drawColor(Ui.BASE);
            m.setTranslate(x, y);
            far.setLocalMatrix(m);
            c.drawRect(0, 0, getWidth(), getHeight(), wash);
            close.setLocalMatrix(m);
            c.drawCircle(x, y, ui.dp(70), near);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ui.dp(1));
            int[] ring = {58, 104, 152};
            for (int i = 0; i < 3; i++) {
                p.setColor((i == 0 ? 0xb3 : i == 1 ? 0x59 : 0x2e) << 24 | 0xff5a4d);
                c.drawCircle(x, y, ui.dp(ring[i]) * (1 + big * .12f), p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.RED);
            c.drawCircle(x, y, ui.dp(26) * (1 + big * .25f), p);
        }
    }

    /** The sensors only run while this screen can be seen. */
    void shown(boolean on) {
        if (on == shown) return;
        shown = on;
        if (on) motion.start();
        else {
            motion.stop();
            pad.rest();
        }
    }

    /** What the button in the middle does: null when nothing plays. */
    void playing(Boolean on) {
        play.setVisibility(on == null ? View.INVISIBLE : View.VISIBLE);
        if (on == null) return;
        play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(on ? "Pause" : "Play");
    }

    private void light(boolean on) {
        if (!on) pad.rest();
        hint.animate().alpha(on ? 0 : 1).setDuration(150);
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

    /** Scrolls the page along with the finger, as on the phone itself. */
    private final class Wheel implements View.OnTouchListener {
        private float y, sum, felt;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                y = e.getY();
                sum = felt = 0;
                v.setBackground(ui.round(Ui.GLASS_ON, 27));
            } else if (a == MotionEvent.ACTION_MOVE) {
                float dy = e.getY() - y;
                y = e.getY();
                sum += dy / ui.dp(1) * 4.5f;
                felt += Math.abs(dy);
                if (Math.abs(sum) >= 12) {
                    app.wheel((int) sum);
                    sum -= (int) sum;
                }
                if (felt > ui.dp(28)) {
                    felt = 0;
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                v.setBackground(ui.round(Ui.GLASS, 27));
                ui.draggedAt = SystemClock.elapsedRealtime();
            }
            return true;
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
            float s = at == 0 ? 0 : Math.min(.05f, (e.timestamp - at) * 1e-9f);
            at = e.timestamp;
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
