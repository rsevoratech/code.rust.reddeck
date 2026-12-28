package com.rsevora.reddeck;

import android.content.res.ColorStateList;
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

/**
 * The first screen: a button that locks the PC, the magic remote as a wide card, and below it the web pages and apps the user chose. The PC goes to
 * the one that is open already, or opens it.
 */
final class TilesScreen {
    private static final int ACROSS = 3;
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final boolean wide;
    private final FrameLayout first;
    private final LinearLayout grid;
    private final TextView none;
    private JSONArray tiles = new JSONArray();
    /** Whether the PC lets this phone move its pointer; null from a PC that does not know of it. */
    private Boolean remote;
    private String shape = "";

    TilesScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        this.wide = wide;
        view = new FrameLayout(app);
        first = new FrameLayout(app);
        grid = ui.column();
        none = ui.text("Press \"Shortcuts\" in Red Deck on the PC to add pages and apps here", 17, Ui.SOFT, ui.normal, 3);
        ScrollView s = new ScrollView(app);
        s.setVerticalScrollBarEnabled(false);
        s.setClipToPadding(false);
        s.setVerticalFadingEdgeEnabled(true);
        s.setFadingEdgeLength(ui.dp(28));
        LinearLayout all = ui.column();
        s.addView(all);
        if (wide) {
            // Sideways the remote stands beside the others, as high as the screen.
            LinearLayout two = ui.row();
            two.setPadding(ui.dp(8), 0, ui.dp(28), 0);
            LinearLayout side = ui.column();
            side.addView(first, new LinearLayout.LayoutParams(-1, 0, 1));
            side.addView(lock(56), ui.margins(ui.box(-1, 56), 0, 12, 0, 0));
            two.addView(side, ui.margins(ui.box(188, -1), 0, 16, 14, 16));
            s.setPadding(0, ui.dp(16), 0, ui.dp(4));
            two.addView(s, new LinearLayout.LayoutParams(0, -1, 1));
            view.addView(two, Ui.fill());
        } else {
            s.setPadding(ui.dp(28), ui.dp(16), ui.dp(28), ui.dp(4));
            LinearLayout head = ui.row();
            head.addView(ui.text("Shortcuts", 34, Ui.INK, ui.strong, 1), new LinearLayout.LayoutParams(0, -2, 1));
            head.addView(lock(48), ui.box(48, 48));
            all.addView(head, ui.margins(ui.box(-1, -2), 0, 0, 0, 14));
            all.addView(first, ui.margins(ui.box(-1, 104), 0, 0, 0, 14));
            view.addView(s, Ui.fill());
        }
        all.addView(grid);
        all.addView(none, ui.margins(ui.box(-1, -2), 0, 12, 0, 0));
        Ui.show(first, false);
        Ui.show(none, false);
    }

    private View lock(float high) {
        return ui.button(R.drawable.ic_lock, "Lock the PC", high, 24, Ui.GLASS, Ui.INK, v -> app.lock());
    }

    void set(JSONObject m) {
        JSONArray a = m.optJSONArray("tiles");
        tiles = a == null ? new JSONArray() : a;
        remote = m.has("remote") ? (Boolean) m.optBoolean("remote") : null;
        Ui.show(none, tiles.length() == 0);
        refresh();
    }

    /** Built again only when something in it changed. */
    void refresh() {
        StringBuilder s = new StringBuilder().append(remote);
        for (int i = 0; i < tiles.length(); i++) {
            JSONObject t = tiles.optJSONObject(i);
            String id = t.optString("id");
            s.append(id).append(t.optBoolean("open")).append(app.appIcon(id) != null).append(app.answered(id)).append('|');
        }
        if (s.toString().equals(shape)) return;
        shape = s.toString();
        first.removeAllViews();
        Ui.show(first, remote != null);
        if (remote != null) first.addView(remote(), Ui.fill());
        grid.removeAllViews();
        for (int i = 0; i < tiles.length(); i += ACROSS) {
            LinearLayout row = ui.row();
            for (int k = 0; k < ACROSS; k++) {
                View v = i + k < tiles.length() ? tile(tiles.optJSONObject(i + k)) : new View(app);
                row.addView(v, ui.margins(new LinearLayout.LayoutParams(0, ui.dp(wide ? 150 : 128), 1), k == 0 ? 0 : 12, 0, 0, 0));
            }
            grid.addView(row, ui.margins(ui.box(-1, -2), 0, 0, 0, 12));
        }
    }

    private View remote() {
        LinearLayout l = wide ? ui.column() : ui.row();
        l.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20));
        ui.press(l, Ui.RAISED, 32, "Magic remote", v -> {
            if (remote) app.go(MainActivity.REMOTE);
            else app.toast("First switch it on in Red Deck on the PC", R.drawable.ic_warn);
        });
        colors(l, remote ? 0xffe5473b : mix(Ui.RED, .3f), remote ? 0xff8f1f2b : mix(Ui.RED, .12f));
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_remote);
        i.setImageTintList(ColorStateList.valueOf(remote ? Ui.ON_LIGHT : Ui.INK));
        i.setBackground(ui.round(remote ? Ui.INK : Ui.GLASS, 32));
        int p = ui.dp(16);
        i.setPadding(p, p, p, p);
        l.addView(i, ui.box(64, 64));
        if (wide) l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
        LinearLayout words = ui.column();
        words.addView(ui.text("Magic remote", 21, Ui.INK, ui.strong, 1));
        words.addView(ui.text(remote ? "Point at the screen" : "Off on the PC", 15, remote ? 0xe0fff6f2 : Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-2, -2), 0, 6, 0, 0));
        l.addView(words, ui.margins(wide ? ui.box(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1), wide ? 0 : 18, 0, 0, 0));
        return l;
    }

    private View tile(JSONObject t) {
        String id = t.optString("id"), name = t.optString("name");
        boolean open = t.optBoolean("open");
        Bitmap b = app.appIcon(id);
        int color = b != null ? Ui.accent(b) : Ui.siteColor(name);
        FrameLayout f = new FrameLayout(app);
        ui.press(f, Ui.RAISED, 28, open ? name + ", open" : name, v -> {
            app.toast(name, R.drawable.ic_pc);
            app.desk("tile", id);
        });
        // One that is open is lit.
        colors(f, mix(color, open ? .46f : .2f), mix(color, open ? .2f : .08f));

        LinearLayout l = ui.column();
        l.setGravity(Gravity.CENTER);
        FrameLayout sign = new FrameLayout(app);
        ImageView i = new ImageView(app);
        i.setImageBitmap(b);
        sign.addView(i, Ui.fill());
        if (b == null && app.answered(id)) sign.addView(ui.letter(name, 26, 16), Ui.fill());
        l.addView(sign, ui.box(56, 56));
        TextView w = ui.text(name, 14, Ui.INK, ui.medium, 1);
        w.setGravity(Gravity.CENTER);
        l.addView(w, ui.margins(ui.box(-1, -2), 6, 14, 6, 0));
        f.addView(l, Ui.fill());
        if (open) {
            View dot = new View(app);
            dot.setBackground(ui.round(Ui.RED, 5));
            f.addView(dot, ui.margins(new FrameLayout.LayoutParams(ui.dp(9), ui.dp(9), Gravity.TOP | Gravity.END), 0, 13, 13, 0));
        }
        return f;
    }

    private static void colors(View v, int from, int to) {
        GradientDrawable g = (GradientDrawable) ((RippleDrawable) v.getBackground()).getDrawable(0);
        g.setOrientation(GradientDrawable.Orientation.TL_BR);
        g.setColors(new int[] {from, to});
    }

    /** A colour laid thinly over the dark ground. */
    private static int mix(int c, float much) {
        int g = Ui.RAISED;
        return Color.rgb(Math.round(Color.red(g) + (Color.red(c) - Color.red(g)) * much), Math.round(Color.green(g) + (Color.green(c) - Color.green(g)) * much),
                Math.round(Color.blue(g) + (Color.blue(c) - Color.blue(g)) * much));
    }
}
