package com.rsevora.reddeck;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/** The bar of app icons along the lower edge, where the thumb is. The same on every screen. */
final class Dock extends HorizontalScrollView {
    static final int HEIGHT = 72;

    static final class Item {
        final String id, name;
        final Bitmap icon;
        /** chosen: stands out; lit: a dot below; dim: not running. */
        final boolean chosen, dim;
        final int lit;

        Item(String id, String name, Bitmap icon, boolean chosen, int lit, boolean dim) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.chosen = chosen;
            this.lit = lit;
            this.dim = dim;
        }
    }

    interface Tapped {
        void on(String id, boolean longer);
    }

    private final Ui ui;
    private final LinearLayout line;
    private final Tapped tapped;
    private String shape = "";

    Dock(Ui ui, Tapped tapped) {
        super(ui.a);
        this.ui = ui;
        this.tapped = tapped;
        setHorizontalScrollBarEnabled(false);
        setFillViewport(true);
        setBackground(ui.round(0xb32a1f21, 28));
        setClipToOutline(true);
        setHorizontalFadingEdgeEnabled(true);
        setFadingEdgeLength(ui.dp(24));
        line = ui.row();
        line.setGravity(Gravity.CENTER);
        line.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        addView(line, new LayoutParams(-2, -1));
    }

    /** Rebuilt only when something in it changed, so a tap is never lost. */
    void set(List<Item> items) {
        StringBuilder s = new StringBuilder();
        for (Item i : items) s.append(i.id).append(i.name).append(i.chosen).append(i.lit).append(i.dim).append(i.icon != null).append('|');
        if (s.toString().equals(shape)) return;
        shape = s.toString();
        line.removeAllViews();
        for (Item i : new ArrayList<>(items)) {
            LinearLayout one = ui.column();
            one.setGravity(Gravity.CENTER);
            ui.press(one, i.chosen ? Ui.GLASS_ON : 0, 20, i.name, v -> tapped.on(i.id, false));
            one.setOnLongClickListener(v -> {
                tapped.on(i.id, true);
                return true;
            });
            one.setSelected(i.chosen);
            ImageView p = new ImageView(ui.a);
            if (i.icon != null) p.setImageBitmap(i.icon);
            else p.setImageResource(R.drawable.ic_apps);
            p.setAlpha(i.dim ? .5f : 1);
            one.addView(p, ui.box(34, 34));
            View dot = new View(ui.a);
            dot.setBackground(ui.round(i.lit > 0 ? Ui.RED : 0, 2));
            one.addView(dot, ui.margins(ui.box(i.lit > 1 ? 16 : 5, 4), 0, 5, 0, 0));
            line.addView(one, ui.margins(ui.box(54, 60), 1, 0, 1, 0));
        }
    }
}
