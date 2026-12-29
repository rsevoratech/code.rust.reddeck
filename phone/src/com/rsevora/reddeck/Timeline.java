package com.rsevora.reddeck;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Supplier;
import org.json.JSONObject;

/** Where a film or a song is: a line to drag, the times below it, and while a finger is on it the time above it. */
final class Timeline extends LinearLayout {
    private final MainActivity app;
    private final Slide line;
    private final TextView now, length, bubble;

    Timeline(MainActivity app, Ui ui, float high, float words, Supplier<JSONObject> player) {
        super(app);
        this.app = app;
        setOrientation(VERTICAL);
        setClipChildren(false);
        now = ui.text("", words, Ui.SOFT, ui.medium, 1);
        length = ui.text("", words, Ui.SOFT, ui.medium, 1);
        bubble = ui.text("", 22, Ui.ON_LIGHT, ui.strong, 1);
        bubble.setGravity(Gravity.CENTER);
        bubble.setBackground(ui.round(Ui.INK, 22));
        bubble.setVisibility(INVISIBLE);
        line = new Slide(ui, false, "Position", new Slide.Moved() {
            @Override
            public void to(float part, boolean done) {
                JSONObject p = player.get();
                if (p == null) return;
                long to = (long) (part * p.optLong("dur"));
                now.setText(Ui.clock(to));
                bubble.setText(Ui.clock(to));
                bubble(!done, part);
                if (done) app.seek(p, to);
            }

            @Override
            public void back(float part) {
                bubble(false, part);
            }
        });
        // Stands above the line without taking room from the rest.
        addView(bubble, ui.margins(ui.box(112, 44), 0, -52, 0, 8));
        addView(line, ui.box(-1, high));
        LinearLayout times = ui.row();
        times.addView(now, new LayoutParams(0, -2, 1));
        times.addView(length);
        addView(times);
    }

    private void bubble(boolean on, float part) {
        bubble.setVisibility(on ? VISIBLE : INVISIBLE);
        float w = line.getWidth(), x = part * w - bubble.getWidth() / 2f;
        bubble.setTranslationX(Math.max(0, Math.min(w - bubble.getWidth(), x)));
    }

    void set(JSONObject p, int color) {
        if (line.held() || p.optLong("dur") <= 0) return;
        long at = app.position(p);
        line.set((float) at / p.optLong("dur"), color);
        text(now, Ui.clock(at));
        text(length, Ui.clock(p.optLong("dur")));
    }

    static void text(TextView t, String s) {
        if (!s.contentEquals(t.getText())) t.setText(s);
    }
}
