package com.rsevora.reddeck;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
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
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The film folder of the PC: the one to continue on top, then all of them, the newest first. */
final class FilmsScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final Drawable sign;
    private final LinearLayout top, empty;
    private final Card hero;
    private final int across;
    private final boolean wide;
    private final Rows rows = new Rows();
    private final TextView why;
    private List<JSONObject> films = new ArrayList<>();
    private JSONObject last;

    /** A picture, a title and a line about it. */
    private final class Card {
        final LinearLayout view = ui.column();
        final Cover cover;
        final TextView title, about;
        final ImageView live;
        JSONObject film;

        Card(boolean big) {
            cover = new Cover(app, ui.dp(big ? 28 : 20), false);
            title = ui.text("", big ? wide ? 26 : 22 : 15, Ui.INK, big ? ui.strong : ui.medium, big ? 2 : 1);
            about = ui.text("", big ? 15 : 13, Ui.SOFT, ui.normal, 1);
            FrameLayout f = new FrameLayout(app) {
                @Override
                protected void onMeasure(int w, int h) {
                    int wide = MeasureSpec.getSize(w);
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(wide * 9 / 16, MeasureSpec.EXACTLY));
                }
            };
            f.addView(cover, Ui.fill());
            live = new ImageView(app);
            live.setImageResource(R.drawable.ic_wave);
            live.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
            live.setBackground(ui.round(Ui.RED, 14));
            int p = ui.dp(5);
            live.setPadding(p, p, p, p);
            FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.TOP | Gravity.END);
            f.addView(live, ui.margins(l, 0, 10, 10, 0));
            if (big) {
                ImageView go = new ImageView(app);
                go.setImageResource(R.drawable.ic_play);
                go.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
                go.setBackground(ui.round(Ui.INK, 32));
                int q = ui.dp(16);
                go.setPadding(q, q, q, q);
                f.addView(go, new FrameLayout.LayoutParams(ui.dp(64), ui.dp(64), Gravity.CENTER));
            }
            if (big && wide) {
                view.setOrientation(LinearLayout.HORIZONTAL);
                view.setGravity(Gravity.CENTER_VERTICAL);
                view.addView(f, new LinearLayout.LayoutParams(0, -2, 1));
                LinearLayout words = ui.column();
                words.addView(title);
                words.addView(about, ui.margins(ui.box(-1, -2), 0, 8, 0, 0));
                view.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 24, 0, 8, 0));
                return;
            }
            view.addView(f, ui.box(-1, -2));
            view.addView(title, ui.margins(ui.box(-1, -2), 4, big ? 14 : 10, 4, 3));
            view.addView(about, ui.margins(ui.box(-1, -2), 4, 0, 4, 0));
        }

        void set(JSONObject f, boolean big) {
            film = f;
            view.setVisibility(f == null ? View.INVISIBLE : View.VISIBLE);
            if (f == null) return;
            long at = f.optLong("at"), dur = f.optLong("dur");
            title.setText(f.optString("title"));
            about.setText(big && at > 0 && dur > 0 ? Ui.minutes(dur - at) + " left" : FilmsScreen.about(f, false));
            Bitmap b = app.picture(f.optString("id"));
            cover.set(b, null, sign);
            cover.seen(at > 0 && dur > 0 ? (float) at / dur : -1, big ? Ui.accent(b) : Ui.RED);
            boolean on = app.isPlaying(f.optString("id"));
            Ui.show(live, on);
            ui.press(view, 0, big ? 28 : 20, f.optString("title"), v -> open(film));
        }
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return (films.size() + across - 1) / across;
        }

        @Override
        public Object getItem(int i) {
            return films.get(i * across);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public boolean isEnabled(int i) {
            return false; // the cards themselves are what one taps
        }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            LinearLayout l = (LinearLayout) old;
            if (l == null) {
                l = ui.row();
                l.setGravity(Gravity.TOP);
                l.setPadding(0, 0, 0, ui.dp(20));
                Card[] c = new Card[across];
                for (int k = 0; k < across; k++) {
                    c[k] = new Card(false);
                    l.addView(c[k].view, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), k == 0 ? 0 : 14, 0, 0, 0));
                }
                l.setTag(c);
            }
            Card[] c = (Card[]) l.getTag();
            for (int k = 0; k < across; k++) c[k].set(i * across + k < films.size() ? films.get(i * across + k) : null, false);
            return l;
        }
    }

    FilmsScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        this.wide = wide;
        across = wide ? 4 : 2;
        sign = app.getDrawable(R.drawable.ic_film).mutate();
        view = new FrameLayout(app);
        ListView list = new ListView(app);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(ui.dp(wide ? 8 : 28), ui.dp(16), ui.dp(28), ui.dp(16));
        list.setVerticalFadingEdgeEnabled(true);
        list.setFadingEdgeLength(ui.dp(28));
        top = ui.column();
        if (!wide) top.addView(ui.text("Films", 34, Ui.INK, ui.strong, 1), ui.margins(ui.box(-1, -2), 0, 0, 0, 18));
        hero = new Card(true);
        top.addView(hero.view, ui.margins(ui.box(-1, -2), 0, 0, 0, 28));
        list.addHeaderView(top, null, false);
        list.setAdapter(rows);
        view.addView(list, Ui.fill());
        empty = ui.column();
        empty.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_film);
        i.setAlpha(.5f);
        empty.addView(i, ui.box(72, 72));
        why = ui.text("Looking into the film folder", 18, Ui.INK, ui.medium, 3);
        why.setGravity(Gravity.CENTER);
        empty.addView(why, ui.margins(ui.box(-2, -2), 40, 16, 40, 0));
        view.addView(empty, Ui.fill());
    }

    void set(JSONObject m) {
        films = new ArrayList<>();
        last = null;
        JSONArray a = m.optJSONArray("list");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject f = a.optJSONObject(i);
            films.add(f);
            if (f.optLong("at") > 0 && (last == null || f.optInt("last") < last.optInt("last"))) last = f;
        }
        String folder = m.optString("folder");
        why.setText(m.isNull("folder") ? "Choose a film folder in Red Deck on the PC" : "No films in \"" + folder + "\"");
        refresh();
    }

    void refresh() {
        Ui.show(empty, films.isEmpty());
        Ui.show(top, !films.isEmpty());
        Ui.show(hero.view, last != null);
        if (last != null) hero.set(last, true);
        rows.notifyDataSetChanged();
    }

    static String about(JSONObject f, boolean length) {
        List<String> s = new ArrayList<>();
        if (!f.isNull("year")) s.add(f.optString("year"));
        if (!f.optString("tag").isEmpty()) s.add(f.optString("tag"));
        if (f.optLong("dur") > 0 && (length || s.size() < 2)) s.add(Ui.minutes(f.optLong("dur")));
        return String.join(" \u00b7 ", s);
    }

    private void open(JSONObject f) {
        if (f == null) return;
        String id = f.optString("id");
        long at = f.optLong("at");
        Bitmap b = app.picture(id);
        Sheet s = new Sheet(ui, f.optString("title"), R.drawable.ic_film);
        Card c = new Card(false);
        c.set(f, false);
        c.view.setClickable(false);
        c.view.setFocusable(false);
        Ui.show(c.title, false); // it stands in the head already
        c.about.setTextSize(15);
        c.about.setPadding(0, ui.dp(12), 0, 0);
        c.about.setText(about(f, true));
        LinearLayout to = s.body;
        if (wide) { // little height: the picture stands beside the rest
            c.view.removeView(c.about);
            LinearLayout both = ui.row();
            both.addView(c.view, new LinearLayout.LayoutParams(0, -2, 1));
            to = ui.column();
            to.addView(c.about);
            both.addView(to, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 20, 0, 0, 0));
            s.body.addView(both);
        } else {
            to.addView(c.view);
        }
        LinearLayout l = ui.row();
        LinearLayout go = ui.row();
        go.setGravity(Gravity.CENTER);
        ui.press(go, Ui.accent(b), 32, at > 0 ? "Continue at " + Ui.clock(at) : "Play on the PC", v -> {
            s.close();
            app.open(id, at);
        });
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_play);
        i.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
        go.addView(i, ui.box(32, 32));
        if (at > 0) go.addView(ui.text(Ui.clock(at), 18, Ui.ON_LIGHT, ui.strong, 1), ui.margins(ui.box(-2, -2), 8, 0, 6, 0));
        l.addView(go, new LinearLayout.LayoutParams(0, ui.dp(64), 1));
        if (at > 0) {
            View again = ui.button(R.drawable.ic_replay, "Play from the start", 64, 28, Ui.GLASS, Ui.INK, v -> {
                s.close();
                app.open(id, 0);
            });
            l.addView(again, ui.margins(ui.box(64, 64), 12, 0, 0, 0));
        }
        to.addView(l, ui.margins(ui.box(-1, -2), 0, 20, 0, 4));
        s.show();
    }
}
