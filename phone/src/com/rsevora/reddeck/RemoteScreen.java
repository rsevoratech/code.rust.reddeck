package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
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
    private final PointPad pad;
    private final FrameLayout over;
    private final ImageView play;

    @SuppressLint("ClickableViewAccessibility")
    RemoteScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        view = new FrameLayout(app);
        pad = new PointPad(app, ui, false);
        view.addView(pad.view, Ui.fill());

        // What lies on the pad keeps clear of the system's bars.
        over = new FrameLayout(app);
        view.addView(over, Ui.fill());
        LinearLayout low = ui.column();
        low.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout hint = ui.column();
        hint.setGravity(Gravity.CENTER);
        hint.addView(ui.text(pad.points() ? "Hold and point the phone" : "Slide to move", 18, Ui.INK, ui.strong, 1), ui.box(-2, -2));
        hint.addView(ui.text(pad.points() ? "Tap to click, slide for small steps, pinch to zoom" : "Tap to click, pinch to zoom", 14, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-2, -2), 0, 7, 0, 0));
        low.addView(hint, ui.margins(ui.box(-2, -2), 0, 0, 0, wide ? 14 : 30));
        pad.hint(hint);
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
        over.addView(ui.button(R.drawable.ic_back, "Leave the remote", 50, 24, Ui.GLASS, Ui.INK, v -> app.leaveRemote()),
                ui.margins(new FrameLayout.LayoutParams(ui.dp(50), ui.dp(50), Gravity.TOP | Gravity.START), 20, 12, 0, 0));
    }

    void edges(int left, int top, int right, int bottom) {
        over.setPadding(left, top, right, bottom);
    }

    void shown(boolean on) {
        pad.shown(on);
    }

    /** What the button in the middle does: null when nothing plays. */
    void playing(Boolean on) {
        play.setVisibility(on == null ? View.INVISIBLE : View.VISIBLE);
        if (on == null) return;
        play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(on ? "Pause" : "Play");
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
}
