package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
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
    final LinearLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final Motion motion;
    private final FrameLayout pad;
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
        view = wide ? ui.row() : ui.column();
        view.setPadding(ui.dp(wide ? 8 : 28), ui.dp(16), ui.dp(28), ui.dp(wide ? 16 : 8));
        if (!wide) view.addView(ui.text("Magic remote", 34, Ui.INK, ui.strong, 1), ui.margins(ui.box(-1, -2), 0, 0, 0, 18));

        LinearLayout top = ui.row();
        pad = new FrameLayout(app);
        pad.setBackground(ui.round(Ui.GLASS, 32));
        pad.setContentDescription("Pointer pad");
        hint = ui.column();
        hint.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_remote);
        i.setImageTintList(ColorStateList.valueOf(Ui.FAINT));
        hint.addView(i, ui.box(64, 64));
        String[] how = {motion.works() ? "Hold and point the phone" : "Slide to move", motion.works() ? "or slide. Tap to click" : "Tap to click", "Pinch to zoom"};
        for (String s : how) {
            TextView t = ui.text(s, 16, Ui.SOFT, ui.medium, 2);
            t.setGravity(Gravity.CENTER);
            hint.addView(t, ui.margins(ui.box(-2, -2), 12, 8, 12, 0));
        }
        pad.addView(hint, Ui.fill());
        pad.setOnTouchListener(new Pad());
        top.addView(pad, new LinearLayout.LayoutParams(0, -1, 1));

        FrameLayout wheel = new FrameLayout(app);
        wheel.setBackground(ui.round(Ui.GLASS, 32));
        wheel.setContentDescription("Scroll");
        ImageView w = new ImageView(app);
        w.setImageResource(R.drawable.ic_scroll);
        w.setImageTintList(ColorStateList.valueOf(Ui.SOFT));
        wheel.addView(w, new FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.CENTER));
        wheel.setOnTouchListener(new Wheel());
        top.addView(wheel, ui.margins(ui.box(64, -1), 12, 0, 0, 0));
        view.addView(top, wide ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout keys = wide ? ui.column() : ui.row();
        keys.setGravity(Gravity.CENTER);
        play = ui.button(R.drawable.ic_play, "Play", 72, 34, Ui.INK, Ui.ON_LIGHT, v -> app.toggle());
        View[] all = {ui.button(R.drawable.ic_back, "Page back", 64, 28, Ui.GLASS, Ui.INK, v -> app.hand("back")), play,
                ui.button(R.drawable.ic_menu, "Right click", 64, 28, Ui.GLASS, Ui.INK, v -> app.hand("menu"))};
        for (View v : all) keys.addView(v, ui.margins(ui.box(v == play ? 72 : 64, v == play ? 72 : 64), wide ? 0 : 14, wide ? 8 : 0, wide ? 0 : 14, wide ? 8 : 0));
        view.addView(keys, wide ? ui.margins(ui.box(80, -1), 16, 0, 0, 0) : ui.margins(ui.box(-1, 104), 0, 4, 0, 0));
    }

    /** The sensors only run while this screen can be seen. */
    void shown(boolean on) {
        if (on == shown) return;
        shown = on;
        if (on) motion.start();
        else {
            motion.stop();
            pad.setPressed(false);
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
        pad.setBackground(ui.round(on ? Ui.GLASS_ON : Ui.GLASS, 32));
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
                v.setBackground(ui.round(Ui.GLASS_ON, 32));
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
                v.setBackground(ui.round(Ui.GLASS, 32));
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
