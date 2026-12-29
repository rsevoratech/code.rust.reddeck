package com.rsevora.reddeck;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** A panel that slides up from the lower edge. It goes away with a tap beside it, a drag down or Back; a cross means closing something on the PC. */
final class Sheet {
    final LinearLayout body;
    private final Dialog dialog;
    private final Ui ui;
    private final ScrollView scroll;

    /** Follows a finger downwards and goes away when it was pulled far enough. */
    private final class Pull extends LinearLayout {
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float x, y;
        private boolean pulls;

        Pull(Ui ui) {
            super(ui.a);
            setOrientation(VERTICAL);
        }

        private boolean follow(MotionEvent e) {
            float dy = e.getRawY() - y;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getRawX();
                    y = e.getRawY();
                    pulls = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!pulls && dy > slop && dy > Math.abs(e.getRawX() - x) && !scroll.canScrollVertically(-1)) pulls = true;
                    if (pulls) setTranslationY(Math.max(0, dy));
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pulls && e.getActionMasked() == MotionEvent.ACTION_UP && dy > Math.min(ui.dp(120), getHeight() / 3f)) dialog.dismiss();
                    else if (pulls) animate().translationY(0).setDuration(200);
                    break;
                default:
                    break;
            }
            return pulls;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            return follow(e);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            follow(e);
            return true;
        }
    }

    Sheet(Ui ui, String name) {
        this.ui = ui;
        dialog = new Dialog(ui.a, R.style.Sheet);
        dialog.setTitle(name);
        dialog.setCanceledOnTouchOutside(true); // off by itself in a theme like this one
        LinearLayout all = new Pull(ui);
        all.setBackground(ui.round(Ui.RAISED, 32));
        all.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(20));
        View grip = new View(ui.a);
        grip.setBackground(ui.round(Ui.FAINT, 2));
        LinearLayout.LayoutParams g = ui.margins(ui.box(36, 4), 0, 0, 0, 16);
        g.gravity = Gravity.CENTER_HORIZONTAL;
        all.addView(grip, g);
        all.addView(ui.text(name, 23, Ui.INK, ui.strong, 2), ui.margins(ui.box(-1, -2), 12, 8, 12, 16));
        scroll = new ScrollView(ui.a) {
            @Override
            protected void onMeasure(int w, int h) {
                int most = getResources().getDisplayMetrics().heightPixels * 6 / 10;
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        body = ui.column();
        scroll.addView(body);
        all.addView(scroll);
        dialog.setContentView(all);
    }

    /** The chosen one is filled with the colour of what plays. */
    void line(String s, boolean on, int color, Runnable r) {
        LinearLayout l = ui.row();
        l.setPadding(ui.dp(16), 0, ui.dp(16), 0);
        ui.press(l, on ? color : Ui.GLASS, 18, s, v -> {
            r.run();
            dialog.dismiss();
        });
        l.addView(ui.text(s, 17, on ? Ui.ON_LIGHT : Ui.INK, on ? ui.strong : ui.normal, 2), new LinearLayout.LayoutParams(0, -2, 1));
        if (on) {
            ImageView i = new ImageView(ui.a);
            i.setImageResource(R.drawable.ic_check);
            i.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
            l.addView(i, ui.box(22, 22));
        }
        body.addView(l, ui.margins(ui.box(-1, 54), 0, 4, 0, 4));
    }

    /** A window of an app: a tap shows it, the cross closes it. */
    void window(String s, Runnable show, Runnable shut) {
        LinearLayout l = ui.row();
        l.setPadding(ui.dp(16), 0, 0, 0);
        ui.press(l, 0, 18, s, v -> {
            show.run();
            dialog.dismiss();
        });
        l.addView(ui.text(s, 16, Ui.INK, ui.normal, 2), new LinearLayout.LayoutParams(0, -2, 1));
        l.addView(ui.button(R.drawable.ic_close, "Close window", 48, 20, 0, Ui.SOFT, v -> {
            shut.run();
            dialog.dismiss();
        }), ui.box(48, 48));
        body.addView(l, ui.margins(ui.box(-1, 60), 0, 2, 0, 2));
    }

    void close() {
        dialog.dismiss();
    }

    void show() {
        Window w = dialog.getWindow();
        w.setGravity(Gravity.BOTTOM);
        android.view.WindowManager.LayoutParams at = w.getAttributes();
        at.y = ui.dp(10);
        w.setAttributes(at);
        int most = ui.a.getResources().getDisplayMetrics().widthPixels;
        w.setLayout(Math.min(most - ui.dp(16), ui.dp(620)), -2);
        dialog.show();
    }
}
