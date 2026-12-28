package com.rsevora.reddeck;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/** The apps in a row above the bar, where the thumb is. */
final class Dock extends HorizontalScrollView {
    static final int HEIGHT = 64;

    static final class Item {
        final String id, name;
        final Bitmap icon;
        /** How many windows; without any it is dimmed. */
        final int open;

        Item(String id, String name, Bitmap icon, int open) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.open = open;
        }
    }

    interface Tapped {
        void on(String id, boolean longer);
    }

    private final Ui ui;
    private final LinearLayout line;
    private final Tapped tapped;
    private String shape = "";

    Dock(Ui ui, int from, int to, Tapped tapped) {
        super(ui.a);
        this.ui = ui;
        this.tapped = tapped;
        setHorizontalScrollBarEnabled(false);
        setFillViewport(true);
        setClipToPadding(false);
        line = ui.row();
        line.setGravity(Gravity.CENTER);
        line.setPadding(ui.dp(from), 0, ui.dp(to), 0);
        addView(line, new LayoutParams(-2, -1));
    }

    /** Rebuilt only when something in it changed, so a tap is never lost. */
    void set(List<Item> items) {
        StringBuilder s = new StringBuilder();
        for (Item i : items) s.append(i.id).append(i.name).append(i.open).append(i.icon != null).append('|');
        if (s.toString().equals(shape)) return;
        shape = s.toString();
        line.removeAllViews();
        for (Item i : new ArrayList<>(items)) {
            LinearLayout one = ui.column();
            one.setGravity(Gravity.CENTER);
            ui.press(one, 0, 18, i.name, v -> tapped.on(i.id, false));
            one.setOnLongClickListener(v -> {
                tapped.on(i.id, true);
                return true;
            });
            ImageView p = new ImageView(ui.a);
            if (i.icon != null) p.setImageBitmap(i.icon);
            else p.setImageResource(R.drawable.ic_apps);
            p.setAlpha(i.open == 0 ? .5f : 1);
            one.addView(p, ui.box(38, 38));
            View dot = new View(ui.a);
            dot.setBackground(ui.round(i.open > 0 ? Ui.RED : 0, 2));
            one.addView(dot, ui.margins(ui.box(i.open > 1 ? 16 : 5, 4), 0, 5, 0, 0));
            line.addView(one, ui.margins(ui.box(54, 60), 1, 0, 1, 0));
        }
    }
}
