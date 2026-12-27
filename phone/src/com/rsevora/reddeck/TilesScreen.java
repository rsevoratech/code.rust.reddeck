package com.rsevora.reddeck;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/** Web pages and apps the user chose, as large tiles. The PC goes to the one that is open already, or opens it. */
final class TilesScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final LinearLayout grid;
    private final View none;
    private final int across;
    private JSONArray tiles = new JSONArray();
    private String shape = "";

    TilesScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        across = wide ? 3 : 2;
        view = new FrameLayout(app);
        ScrollView s = new ScrollView(app);
        s.setVerticalScrollBarEnabled(false);
        s.setClipToPadding(false);
        s.setPadding(ui.dp(wide ? 8 : 28), ui.dp(16), ui.dp(28), ui.dp(16));
        s.setVerticalFadingEdgeEnabled(true);
        s.setFadingEdgeLength(ui.dp(28));
        LinearLayout all = ui.column();
        if (!wide) all.addView(ui.text("Shortcuts", 34, Ui.INK, ui.strong, 1), ui.margins(ui.box(-1, -2), 0, 0, 0, 18));
        all.addView(grid = ui.column());
        s.addView(all);
        view.addView(s, Ui.fill());
        LinearLayout quiet = ui.column();
        quiet.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_bolt);
        i.setAlpha(.5f);
        quiet.addView(i, ui.box(72, 72));
        TextView t = ui.text("Press \"Shortcuts\" in Red Deck on the PC to add some", 18, Ui.INK, ui.medium, 3);
        t.setGravity(Gravity.CENTER);
        quiet.addView(t, ui.margins(ui.box(-2, -2), 40, 16, 40, 0));
        view.addView(none = quiet, Ui.fill());
        Ui.show(none, false);
    }

    void set(JSONObject m) {
        JSONArray a = m.optJSONArray("tiles");
        tiles = a == null ? new JSONArray() : a;
        Ui.show(none, tiles.length() == 0);
        refresh();
    }

    /** Built again only when something in it changed. */
    void refresh() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < tiles.length(); i++) {
            JSONObject t = tiles.optJSONObject(i);
            String id = t.optString("id");
            s.append(id).append(t.optBoolean("open")).append(app.appIcon(id) != null).append(app.answered(id)).append('|');
        }
        if (s.toString().equals(shape)) return;
        shape = s.toString();
        grid.removeAllViews();
        for (int i = 0; i < tiles.length(); i += across) {
            LinearLayout row = ui.row();
            for (int k = 0; k < across; k++) {
                View v = i + k < tiles.length() ? tile(tiles.optJSONObject(i + k)) : new View(app);
                row.addView(v, ui.margins(new LinearLayout.LayoutParams(0, ui.dp(140), 1), k == 0 ? 0 : 14, 0, 0, 0));
            }
            grid.addView(row, ui.margins(ui.box(-1, -2), 0, 0, 0, 14));
        }
    }

    private View tile(JSONObject t) {
        String id = t.optString("id"), name = t.optString("name");
        boolean open = t.optBoolean("open");
        Bitmap b = app.appIcon(id);
        int color = b != null ? Ui.accent(b) : Ui.siteColor(name);
        LinearLayout l = ui.column();
        l.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(16));
        ui.press(l, Ui.RAISED, 28, open ? name + ", open" : name, v -> {
            app.toast(name, R.drawable.ic_pc);
            app.desk("tile", id);
        });
        GradientDrawable g = (GradientDrawable) ((RippleDrawable) l.getBackground()).getDrawable(0);
        g.setOrientation(GradientDrawable.Orientation.TL_BR);
        g.setColors(new int[] {mix(color, .38f), mix(color, .12f)});

        LinearLayout top = ui.row();
        top.setGravity(Gravity.TOP);
        ImageView i = new ImageView(app);
        i.setImageBitmap(b);
        FrameLayout sign = new FrameLayout(app);
        sign.addView(i, Ui.fill());
        if (b == null && app.answered(id)) sign.addView(ui.letter(name, 26, 16), Ui.fill());
        top.addView(sign, ui.box(56, 56));
        top.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1));
        View dot = new View(app);
        dot.setBackground(ui.round(open ? Ui.RED : 0, 5));
        top.addView(dot, ui.margins(ui.box(10, 10), 0, 4, 2, 0));
        l.addView(top, new LinearLayout.LayoutParams(-1, 0, 1));
        l.addView(ui.text(name, 18, Ui.INK, ui.medium, 1));
        return l;
    }

    /** A colour laid thinly over the dark ground. */
    private static int mix(int c, float much) {
        int g = Ui.RAISED;
        return Color.rgb(Math.round(Color.red(g) + (Color.red(c) - Color.red(g)) * much), Math.round(Color.green(g) + (Color.green(c) - Color.green(g)) * much),
                Math.round(Color.blue(g) + (Color.blue(c) - Color.blue(g)) * much));
    }
}
