package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** The remote of TV mode: arrows with OK in their middle, and six keys. The PC decides what a key does where it is. */
final class TvScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final TextView title, under;
    private final ImageView play, pointer;
    /** How long an arrow is held before it repeats, and how often it does then. */
    private static final int HELD = 400, EVERY = 150;

    TvScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        view = new FrameLayout(app);
        title = ui.text("", 24, Ui.INK, ui.strong, 1);
        under = ui.text("", 15, Ui.SOFT, ui.normal, 1);
        LinearLayout head = ui.row(), words = ui.column();
        words.addView(title);
        words.addView(under, ui.margins(ui.box(-1, -2), 0, 5, 0, 0));
        View hide = ui.button(R.drawable.ic_chevron, "Hide this remote", 50, 28, Ui.GLASS, Ui.INK, v -> app.leaveTv());
        hide.setRotation(180);
        head.addView(hide, ui.box(50, 50));
        head.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 16, 0, 16, 0));
        head.addView(ui.button(R.drawable.ic_power, "Close TV mode", 50, 24, Ui.GLASS, Ui.RED, v -> app.tv("close")), ui.box(50, 50));

        pointer = key(R.drawable.ic_pointer, "Pointer", v -> app.remote());
        play = key(R.drawable.ic_play, "Play", v -> app.tv("play"));
        ImageView[] keys = {key(R.drawable.ic_back, "Back", v -> app.tv("back")), key(R.drawable.ic_home, "Home", v -> app.tv("home")), pointer,
                key(R.drawable.ic_quieter, "Quieter", null), play, key(R.drawable.ic_louder, "Louder", null)};
        again(keys[3], "quieter");
        again(keys[5], "louder");
        LinearLayout six = ui.column();
        for (int r = 0; r < 2; r++) {
            LinearLayout row = ui.row();
            for (int i = 0; i < 3; i++) {
                row.addView(keys[r * 3 + i], ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 0 ? 0 : 6, 0, i == 2 ? 0 : 6, 0));
            }
            six.addView(row, ui.margins(ui.box(-1, 72), 0, r == 0 ? 0 : 12, 0, 0));
        }

        if (wide) {
            LinearLayout l = ui.row(), side = ui.column();
            l.setPadding(ui.dp(32), ui.dp(16), ui.dp(32), ui.dp(16));
            FrameLayout left = new FrameLayout(app);
            left.addView(pad(300), new FrameLayout.LayoutParams(ui.dp(300), ui.dp(300), Gravity.CENTER));
            l.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            side.addView(head);
            side.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
            side.addView(six);
            l.addView(side, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), 24, 0, 0, 0));
            view.addView(l, Ui.fill());
        } else {
            LinearLayout l = ui.column();
            l.setGravity(Gravity.CENTER_HORIZONTAL);
            l.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(32));
            l.addView(head);
            l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
            l.addView(pad(304), ui.box(304, 304));
            l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
            l.addView(six);
            view.addView(l, Ui.fill());
        }
    }

    private ImageView key(int icon, String name, View.OnClickListener c) {
        ImageView v = ui.button(icon, name, 72, 28, Ui.GLASS, Ui.INK, c == null ? x -> {} : c);
        ui.press(v, Ui.GLASS, 26, name, c == null ? x -> {} : c);
        return v;
    }

    private View pad(int size) {
        FrameLayout p = new FrameLayout(app);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff3a2b2d, 0xff251b1d});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(ui.dp(size * .52f));
        g.setShape(GradientDrawable.OVAL);
        p.setBackground(g);
        String[] names = {"Up", "Right", "Down", "Left"}, keys = {"up", "right", "down", "left"};
        int[] place = {Gravity.TOP | Gravity.CENTER_HORIZONTAL, Gravity.END | Gravity.CENTER_VERTICAL, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, Gravity.START | Gravity.CENTER_VERTICAL};
        int part = Math.round(size * .33f);
        for (int i = 0; i < 4; i++) {
            ImageView a = ui.button(R.drawable.ic_chevron, names[i], part, 40, 0, Ui.INK, v -> {});
            a.setRotation(90 * i);
            again(a, keys[i]);
            p.addView(a, new FrameLayout.LayoutParams(ui.dp(part), ui.dp(part), place[i]));
        }
        TextView ok = ui.text("OK", 26, Ui.ON_LIGHT, ui.strong, 1);
        ok.setGravity(Gravity.CENTER);
        int mid = Math.round(size * .36f);
        ui.press(ok, Ui.RED, mid / 2f, "OK", v -> app.tv("ok"));
        p.addView(ok, new FrameLayout.LayoutParams(ui.dp(mid), ui.dp(mid), Gravity.CENTER));
        return p;
    }

    /** A key that works as soon as it is touched, and again and again while it is held. */
    @SuppressLint("ClickableViewAccessibility")
    private void again(View v, String key) {
        v.setOnClickListener(x -> app.tv(key)); // for those who have the screen read out
        v.setTooltipText(null);
        v.setLongClickable(false);
        Runnable more = new Runnable() {
            @Override
            public void run() {
                if (!v.isPressed() || !v.isShown()) return;
                app.tv(key);
                v.postDelayed(this, EVERY);
            }
        };
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    app.tv(key);
                    v.postDelayed(more, HELD);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    v.removeCallbacks(more);
                    break;
                default:
                    break;
            }
            return true;
        });
    }

    /** What the PC said last: {"on", "at": home, site or film, "name", "play"}; null before it said anything. */
    void set(JSONObject m) {
        boolean on = m != null && m.optBoolean("on"), plays = on && m.optBoolean("play");
        String at = on ? m.optString("at") : "";
        title.setText(!on ? "TV mode" : at.equals("home") ? "Home" : m.optString("name"));
        under.setText(!on ? "Starting on the PC" : at.equals("home") ? "On the TV" : plays ? "Playing on the TV" : at.equals("film") ? "Paused" : "On the TV");
        play.setImageResource(plays ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(plays ? "Pause" : "Play");
        // Films need no pointer; a PC whose magic remote is off has none.
        Boolean may = app.hasRemote();
        boolean use = may != null && may && !at.equals("film");
        pointer.setImageTintList(ColorStateList.valueOf(use ? Ui.INK : Ui.FAINT));
    }
}
