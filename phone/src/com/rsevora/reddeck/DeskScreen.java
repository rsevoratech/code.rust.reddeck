package com.rsevora.reddeck;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The PC itself: the tabs of its browsers, and below them the apps to start or bring to the front. */
final class DeskScreen {
    final LinearLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final Dock dock;
    private final View none;
    private final int across;
    private final Rows rows = new Rows();
    private List<JSONObject> apps = new ArrayList<>();
    private List<JSONObject> browsers = new ArrayList<>();
    /** What each line of the list shows: one browser window, or up to `across` of its tabs. */
    private final List<List<JSONObject>> lines = new ArrayList<>();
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
            view.addView(head, ui.margins(new FrameLayout.LayoutParams(-1, ui.dp(44)), 4, 20, 0, 4));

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
            tab.setPadding(ui.dp(10), 0, 0, 0);
            tab.addView(sign, ui.box(38, 38));
            LinearLayout words = ui.column();
            words.addView(title);
            words.addView(under, ui.margins(ui.box(-1, -2), 0, 3, 0, 0));
            tab.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 12, 0, 4, 0));
            tab.addView(ui.button(R.drawable.ic_refresh, "Refresh tab", 44, 20, 0, Ui.SOFT, v -> again(v, is)), ui.box(44, 44));
            tab.addView(ui.button(R.drawable.ic_close, "Close tab", 44, 20, 0, Ui.SOFT, v -> close(is)), ui.box(44, 44));
            view.addView(tab, ui.margins(new FrameLayout.LayoutParams(-1, ui.dp(60)), 0, 2, 0, 2));
        }

        void set(JSONObject o) {
            is = o;
            view.setVisibility(o == null ? View.INVISIBLE : View.VISIBLE);
            if (o == null) return;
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
            JSONObject o = lines.get(i).get(0);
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
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = ui.row();
                Cell[] c = new Cell[across];
                for (int k = 0; k < across; k++) {
                    c[k] = new Cell();
                    row.addView(c[k].view, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), k == 0 ? 0 : 10, 0, 0, 0));
                }
                row.setTag(c);
            }
            Cell[] c = (Cell[]) row.getTag();
            List<JSONObject> l = lines.get(i);
            for (int k = 0; k < across; k++) c[k].set(k < l.size() ? l.get(k) : null);
            return row;
        }
    }

    DeskScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        across = wide ? 2 : 1;
        view = ui.column();
        view.setPadding(ui.dp(wide ? 8 : 28), 0, ui.dp(28), ui.dp(wide ? 16 : 8));
        FrameLayout f = new FrameLayout(app);
        view.addView(f, new LinearLayout.LayoutParams(-1, 0, 1));
        ListView list = new ListView(app);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, ui.dp(wide ? 0 : 16), 0, ui.dp(16));
        list.setVerticalFadingEdgeEnabled(true);
        list.setFadingEdgeLength(ui.dp(28));
        if (!wide) list.addHeaderView(ui.text("Tabs", 34, Ui.INK, ui.strong, 1), null, false);
        list.setAdapter(rows);
        f.addView(list, Ui.fill());
        LinearLayout quiet = ui.column();
        quiet.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_apps);
        i.setAlpha(.5f);
        quiet.addView(i, ui.box(64, 64));
        quiet.addView(ui.text("No browser is open", 20, Ui.INK, ui.medium, 1), ui.margins(ui.box(-2, -2), 0, 16, 0, 0));
        f.addView(none = quiet, Ui.fill());
        dock = new Dock(ui, this::tap);
        view.addView(dock, ui.margins(ui.box(-1, Dock.HEIGHT), 0, 4, 0, 0));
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
        for (JSONObject b : browsers) {
            lines.add(Collections.singletonList(b));
            List<JSONObject> t = list(b, "tabs");
            for (int i = 0; i < t.size(); i += across) lines.add(t.subList(i, Math.min(t.size(), i + across)));
        }
    }

    private static List<JSONObject> list(JSONObject o, String k) {
        List<JSONObject> l = new ArrayList<>();
        JSONArray a = o.optJSONArray(k);
        for (int i = 0; a != null && i < a.length(); i++) l.add(a.optJSONObject(i));
        return l;
    }

    void refresh() {
        rows.notifyDataSetChanged();
        Ui.show(none, lines.isEmpty() && !tag.isEmpty());
        List<Dock.Item> l = new ArrayList<>();
        for (JSONObject a : apps) {
            int open = list(a, "wins").size();
            l.add(new Dock.Item(a.optString("id"), a.optString("name"), app.appIcon(a.optString("id")), a.optBoolean("front"), open, open == 0));
        }
        dock.set(l);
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
        Sheet s = new Sheet(ui, a.optString("name"), app.appIcon(a.optString("id")));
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
