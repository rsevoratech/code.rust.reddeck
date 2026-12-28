package com.rsevora.reddeck;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The PC itself: small pictures of the open windows, the tabs of its browsers, and the apps to start. */
final class DeskScreen {
    /** A picture of a window is asked for again after this long, and only while one can see it. */
    private static final int FRESH = 10000;
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final Dock dock;
    private final View none;
    private final LinearLayout open, shelf;
    private final HorizontalScrollView pushed;
    private final TextView tabs, many;
    private final List<Shown> cards = new ArrayList<>();
    private String shape = "";
    private final Rows rows = new Rows();
    private List<JSONObject> apps = new ArrayList<>();
    private List<JSONObject> browsers = new ArrayList<>();
    /** What each line of the list shows: a browser window, or a tab. */
    private final List<JSONObject> lines = new ArrayList<>();
    private String tag = "";

    /** Holds a browser's head or a tab, whichever it is given. */
    private final class Cell {
        final FrameLayout view = new FrameLayout(app);
        final LinearLayout head = ui.row(), tab = ui.row();
        final ImageView icon = new ImageView(app), sound = new ImageView(app), logo = new ImageView(app);
        final TextView count = ui.text("", 17, Ui.INK, ui.strong, 1), letter = ui.text("", 16, Ui.INK, ui.strong, 1);
        final TextView title = ui.text("", 15, Ui.INK, ui.medium, 1), under = ui.text("", 12, Ui.SOFT, ui.normal, 1);
        JSONObject is;

        Cell() {
            head.addView(icon, ui.box(28, 28));
            head.addView(count, ui.margins(ui.box(-2, -2), 12, 0, 0, 0));
            view.addView(head, ui.margins(new FrameLayout.LayoutParams(-1, ui.dp(40)), 10, 12, 0, 4));

            FrameLayout sign = new FrameLayout(app);
            letter.setGravity(Gravity.CENTER);
            sign.addView(letter, Ui.fill());
            sign.addView(logo, Ui.fill());
            sound.setImageResource(R.drawable.ic_wave);
            sound.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
            sound.setBackground(ui.round(Ui.RED, 12));
            int p = ui.dp(9);
            sound.setPadding(p, p, p, p);
            sign.addView(sound, Ui.fill());
            tab.setPadding(ui.dp(10), 0, ui.dp(4), 0);
            tab.addView(sign, ui.box(38, 38));
            LinearLayout words = ui.column();
            words.addView(title);
            words.addView(under, ui.margins(ui.box(-1, -2), 0, 3, 0, 0));
            tab.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 12, 0, 4, 0));
            tab.addView(ui.button(R.drawable.ic_refresh, "Refresh tab", 44, 20, 0, Ui.SOFT, v -> again(v, is)), ui.box(44, 44));
            tab.addView(ui.button(R.drawable.ic_close, "Close tab", 44, 20, 0, Ui.SOFT, v -> close(is)), ui.box(44, 44));
            view.addView(tab, ui.margins(new FrameLayout.LayoutParams(-1, ui.dp(62)), 0, 2, 0, 2));
        }

        void set(JSONObject o) {
            is = o;
            JSONArray tabs = o.optJSONArray("tabs");
            Ui.show(head, tabs != null);
            Ui.show(tab, tabs == null);
            if (tabs != null) {
                icon.setImageBitmap(app.appIcon(o.optString("app")));
                count.setText(tabs.length() == 1 ? "1 tab" : tabs.length() + " tabs");
                head.setContentDescription(o.optString("name") + ", " + count.getText());
                return;
            }
            boolean on = o.optBoolean("on"), asleep = o.optBoolean("asleep"), plays = o.optBoolean("sound");
            String name = o.optString("title"), group = o.optString("group");
            ui.press(tab, on ? Ui.GLASS_ON : 0, 20, name + (plays ? ", playing" : ""), v -> open(is));
            title.setText(name.isEmpty() ? "New tab" : name);
            under.setText(group);
            Ui.show(under, !group.isEmpty());
            title.setMaxLines(group.isEmpty() ? 2 : 1);
            // One end of most titles names the site, usually the shorter one; its tabs share a letter and colour.
            int a1 = name.indexOf(" - "), a2 = name.lastIndexOf(" - ");
            String site = a1 < 0 ? name : a1 < name.length() - a2 - 3 ? name.substring(0, a1) : name.substring(a2 + 3);
            ui.letter(letter, site, 12);
            // The page of a shortcut has the shortcut's picture.
            Bitmap b = o.isNull("tile") ? null : app.appIcon(o.optString("tile"));
            logo.setImageBitmap(b);
            Ui.show(logo, b != null && !plays);
            Ui.show(letter, b == null && !plays);
            Ui.show(sound, plays);
            float a = asleep && !on ? .6f : 1;
            title.setAlpha(a);
            letter.setAlpha(a);
            logo.setAlpha(a);
        }
    }

    /** One open window: its picture, or its app's sign while there is none, and its name. */
    private final class Shown {
        final LinearLayout view = ui.column();
        private final Cover cover = new Cover(app, ui.dp(18), false);
        private final TextView title = ui.text("", 14, Ui.INK, ui.medium, 1);
        private final String id, of;
        private final boolean shot;
        private long at = -FRESH;

        Shown(JSONObject a, JSONObject w, int count) {
            id = w.optString("id");
            of = a.optString("id");
            shot = w.optBoolean("shot");
            String name = count > 1 ? w.optString("title") : a.optString("name");
            ui.press(view, 0, 18, name, v -> app.desk("win", id));
            view.setOnLongClickListener(v -> {
                JSONObject n = now(of);
                if (n != null) windows(n);
                return true;
            });
            title.setText(name);
            cover.plain(Ui.GLASS);
            view.addView(cover, ui.box(176, 104));
            view.addView(title, ui.margins(ui.box(-1, -2), 3, 9, 3, 3));
        }

        void look() {
            cover.set(app.shot(id), app.appIcon(of), null);
            // Only what can be seen is asked for, and not all the time.
            long now = SystemClock.elapsedRealtime();
            if (!shot || now - at < FRESH || !view.isShown() || !view.getGlobalVisibleRect(new Rect())) return;
            if (app.askShot(id)) at = now;
        }
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return lines.size();
        }

        @Override
        public Object getItem(int i) {
            return lines.get(i);
        }

        @Override
        public long getItemId(int i) {
            JSONObject o = lines.get(i);
            return (o.has("tabs") ? "w" + o.optString("win") : o.optString("id")).hashCode();
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }

        @Override
        public boolean isEnabled(int i) {
            return false; // the cells themselves are what one taps
        }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            Cell c = old == null ? new Cell() : (Cell) old.getTag();
            c.view.setTag(c);
            c.set(lines.get(i));
            return c.view;
        }
    }

    DeskScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        view = new FrameLayout(app);
        int under = MainActivity.UNDER - 14;
        ListView list = new ListView(app);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(ui.dp(18), ui.dp(wide ? 20 : 12), ui.dp(18), ui.dp(wide ? 16 : under + Dock.HEIGHT + 16));
        open = ui.column();
        open.addView(ui.text("Open now", 22, Ui.INK, ui.strong, 1), ui.margins(ui.box(-1, -2), wide ? 0 : 10, 0, 0, 14));
        shelf = ui.row();
        shelf.setPadding(ui.dp(wide ? 0 : 28), 0, ui.dp(16), 0);
        pushed = new HorizontalScrollView(app);
        pushed.setHorizontalScrollBarEnabled(false);
        pushed.addView(shelf);
        pushed.setOnScrollChangeListener((v, x, y, ox, oy) -> look());
        // Upright it runs from one edge of the screen to the other.
        open.addView(pushed, ui.margins(ui.box(-1, -2), wide ? 0 : -18, 0, wide ? 0 : -18, wide ? 0 : 22));
        open.setClipChildren(false);
        LinearLayout word = ui.row();
        word.setBaselineAligned(true);
        tabs = ui.text("Tabs", 22, Ui.INK, ui.strong, 1);
        many = ui.text("", 16, Ui.FAINT, ui.medium, 1);
        word.addView(tabs);
        word.addView(many, ui.margins(ui.box(-2, -2), 7, 0, 0, 0));
        LinearLayout top = ui.column();
        top.setClipChildren(false);
        if (!wide) top.addView(open);
        top.addView(word, ui.margins(ui.box(-1, -2), 10, 0, 0, 10));
        list.setClipChildren(false);
        list.addHeaderView(top, null, false);
        list.setAdapter(rows);
        dock = new Dock(ui, wide ? 0 : 20, wide ? 0 : 20, this::tap);
        if (wide) {
            // Sideways the windows and apps stand left, the tabs right.
            LinearLayout halves = ui.row(), first = ui.column();
            halves.setPadding(ui.dp(MainActivity.SIDE), 0, 0, 0);
            FrameLayout most = new FrameLayout(app);
            most.addView(open);
            first.addView(most, new LinearLayout.LayoutParams(-1, 0, 1));
            first.addView(dock, ui.box(-1, Dock.HEIGHT));
            halves.addView(first, ui.margins(new LinearLayout.LayoutParams(0, -1, 45), 0, 20, 6, 14));
            halves.addView(list, new LinearLayout.LayoutParams(0, -1, 55));
            view.addView(halves, Ui.fill());
        } else {
            view.addView(list, Ui.fill());
        }
        LinearLayout quiet = ui.column();
        quiet.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_apps);
        i.setAlpha(.5f);
        quiet.addView(i, ui.box(64, 64));
        quiet.addView(ui.text("No window is open", 20, Ui.INK, ui.medium, 1), ui.margins(ui.box(-2, -2), 0, 16, 0, 0));
        view.addView(none = quiet, Ui.fill());
        if (wide) return;
        // The list goes dark before it gets to the apps.
        View dark = new View(app);
        dark.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[] {Ui.BASE, 0xf50d090a, 0}));
        view.addView(dark, new FrameLayout.LayoutParams(-1, ui.dp(under + Dock.HEIGHT + 44), Gravity.BOTTOM));
        view.addView(dock, ui.margins(new FrameLayout.LayoutParams(-1, ui.dp(Dock.HEIGHT), Gravity.BOTTOM), 0, 0, 0, under));
    }

    /** What the phone shows now; the PC answers only when it has something else. */
    String tag() {
        return tag;
    }

    void set(JSONObject m) {
        tag = m.optString("tag");
        apps = list(m, "apps");
        browsers = list(m, "browsers");
        arrange();
        refresh();
    }

    private void arrange() {
        lines.clear();
        int n = 0;
        for (JSONObject b : browsers) {
            if (browsers.size() > 1) lines.add(b); // else the heading says it all
            List<JSONObject> t = list(b, "tabs");
            n += t.size();
            Shelves.tabs(t);
            lines.addAll(t);
        }
        many.setText(String.valueOf(n));
        Ui.show(tabs, n > 0);
        Ui.show(many, n > 0);
    }

    private static List<JSONObject> list(JSONObject o, String k) {
        List<JSONObject> l = new ArrayList<>();
        JSONArray a = o.optJSONArray(k);
        for (int i = 0; a != null && i < a.length(); i++) l.add(a.optJSONObject(i));
        return l;
    }

    void refresh() {
        rows.notifyDataSetChanged();
        shelf();
        Ui.show(none, lines.isEmpty() && cards.isEmpty() && !tag.isEmpty());
        List<Dock.Item> l = new ArrayList<>();
        for (JSONObject a : apps) {
            int open = list(a, "wins").size();
            l.add(new Dock.Item(a.optString("id"), a.optString("name"), app.appIcon(a.optString("id")), open));
        }
        dock.set(l);
    }

    /** Built again only when a window came, went or got another name. Private windows are left out. */
    private void shelf() {
        StringBuilder s = new StringBuilder();
        List<Shown> l = new ArrayList<>();
        for (int front = 1; front >= 0; front--) {
            for (JSONObject a : apps) {
                if (a.optBoolean("front") != (front == 1)) continue;
                List<JSONObject> w = list(a, "wins");
                for (JSONObject o : w) {
                    if (o.optBoolean("private")) continue;
                    l.add(new Shown(a, o, w.size()));
                    s.append(o.optString("id")).append(o.optBoolean("shot")).append(w.size() > 1 ? o.optString("title") : "").append('|');
                }
            }
        }
        if (!s.toString().equals(shape)) {
            shape = s.toString();
            cards.clear();
            cards.addAll(l);
            shelf.removeAllViews();
            for (Shown c : l) shelf.addView(c.view, ui.margins(ui.box(176, -2), 0, 0, 12, 0));
        }
        Ui.show(open, !cards.isEmpty());
        look();
        shelf.post(this::look); // new ones have no place yet
    }

    /** The pictures were thrown away, so they are asked for at once when this page is seen again. */
    void forget() {
        for (Shown c : cards) c.at = -FRESH;
    }

    /** Shows the pictures there are, and asks for those that are missing or old. */
    void look() {
        for (Shown c : cards) c.look();
    }

    private JSONObject now(String id) {
        for (JSONObject a : apps) if (a.optString("id").equals(id)) return a;
        return null;
    }

    private void tap(String id, boolean longer) {
        JSONObject a = now(id);
        if (a == null) return;
        int open = list(a, "wins").size();
        if (open > 1 || longer && open == 1) {
            windows(a);
            return;
        }
        if (open == 0) app.toast("Starting " + a.optString("name"), R.drawable.ic_pc);
        app.desk("app", a.optString("id"));
    }

    private void windows(JSONObject a) {
        Sheet s = new Sheet(ui, a.optString("name"));
        for (JSONObject w : list(a, "wins")) {
            String id = w.optString("id");
            s.window(w.optString("title"), () -> app.desk("win", id), () -> app.desk("shut", id));
        }
        s.show();
    }

    private void open(JSONObject t) {
        // Shown at once; the PC's answer corrects it if it did not work.
        for (JSONObject b : browsers) {
            List<JSONObject> l = list(b, "tabs");
            if (l.contains(t)) for (JSONObject o : l) MainActivity.put(o, "on", o == t);
        }
        rows.notifyDataSetChanged();
        app.desk("tab", t.optString("id"));
    }

    private void again(View button, JSONObject t) {
        button.setRotation(0);
        button.animate().rotation(360).setDuration(600);
        app.desk("reload", t.optString("id"));
    }

    private void close(JSONObject t) {
        for (JSONObject b : browsers) {
            JSONArray l = b.optJSONArray("tabs");
            for (int i = l.length() - 1; i >= 0; i--) if (l.opt(i) == t) l.remove(i);
        }
        arrange();
        rows.notifyDataSetChanged();
        app.desk("shuttab", t.optString("id"));
    }
}
