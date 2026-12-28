package com.rsevora.reddeck;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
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

/** The film folder of the PC like a cinema: one film large on top, shelves to push sideways, then all of them. */
final class FilmsScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final LinearLayout top, shelves, empty, heroKeys;
    private final Fade heroPicture;
    private final TextView heroTitle, heroAbout, why;
    private final Cover heroLine;
    private final int across, side;
    private final boolean wide;
    private final Rows rows = new Rows();
    private final List<Card> onShelves = new ArrayList<>();
    private Shelves all = new Shelves(null);

    /** A film as an upright poster, or wide with how much of it was seen. */
    private final class Card {
        final FrameLayout view;
        final Cover cover;
        final TextView title;
        final View shade;
        final ImageView live, part;
        JSONObject film;
        /** Kept while the card shows this film, so that it is not asked for over and over. */
        private Bitmap picture;

        Card(boolean flat) {
            view = new FrameLayout(app) {
                @Override
                protected void onMeasure(int w, int h) {
                    int is = MeasureSpec.getSize(w);
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(flat ? is * 9 / 16 : is * 3 / 2, MeasureSpec.EXACTLY));
                }
            };
            cover = new Cover(app, ui.dp(16), false);
            view.addView(cover, Ui.fill());
            // The name stands on the picture, so the lower part of it is darkened.
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0, 0x400d090a, 0xe60d090a});
            g.setCornerRadius(ui.dp(16));
            shade = new View(app);
            shade.setBackground(g);
            view.addView(shade, Ui.fill());
            title = ui.text("", 14, Ui.INK, ui.strong, 3);
            title.setPadding(ui.dp(10), 0, ui.dp(10), ui.dp(flat ? 20 : 11));
            view.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            live = new ImageView(app);
            live.setImageResource(R.drawable.ic_wave);
            live.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
            live.setBackground(ui.round(Ui.RED, 13));
            int p = ui.dp(5);
            live.setPadding(p, p, p, p);
            view.addView(live, ui.margins(new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.TOP | Gravity.END), 0, 8, 8, 0));
            part = new ImageView(app);
            part.setImageResource(R.drawable.ic_down);
            part.setImageTintList(ColorStateList.valueOf(Ui.INK));
            part.setBackground(ui.round(0xb30d090a, 13));
            part.setPadding(p, p, p, p);
            view.addView(part, ui.margins(new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.TOP | Gravity.START), 8, 8, 0, 0));
        }

        void set(JSONObject f) {
            if (f == null || film == null || !f.optString("id").equals(film.optString("id"))) picture = null;
            film = f;
            view.setVisibility(f == null ? View.INVISIBLE : View.VISIBLE);
            if (f == null) return;
            String name = f.optString("title");
            long at = f.optLong("at"), dur = f.optLong("dur");
            if (picture == null) picture = app.picture(f.optString("id"));
            cover.set(picture, null, null);
            // Without a picture it is a plain card in a colour of its own.
            cover.plain(Ui.siteColor(name));
            cover.seen(at > 0 && dur > 0 ? (float) at / dur : -1, Ui.RED);
            title.setText(name);
            boolean coming = f.optBoolean("part");
            Ui.show(part, coming);
            cover.setAlpha(coming ? .55f : 1);
            Ui.show(live, app.isPlaying(f.optString("id")));
            ui.press(view, 0, 16, coming ? name + ", still downloading" : name, v -> open(film));
        }
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return (all.all.size() + across - 1) / across;
        }

        @Override
        public Object getItem(int i) {
            return all.all.get(i * across);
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
                l.setPadding(ui.dp(side), 0, ui.dp(28), ui.dp(12));
                Card[] c = new Card[across];
                for (int k = 0; k < across; k++) {
                    c[k] = new Card(false);
                    l.addView(c[k].view, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), k == 0 ? 0 : 12, 0, 0, 0));
                }
                l.setTag(c);
            }
            Card[] c = (Card[]) l.getTag();
            for (int k = 0; k < across; k++) c[k].set(i * across + k < all.all.size() ? all.all.get(i * across + k) : null);
            return l;
        }
    }

    FilmsScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        this.wide = wide;
        across = wide ? 6 : 3;
        side = wide ? 8 : 28;
        view = new FrameLayout(app);
        ListView list = new ListView(app);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, ui.dp(16));
        top = ui.column();

        FrameLayout hero = new FrameLayout(app);
        heroPicture = new Fade(app, wide);
        heroPicture.setOnClickListener(v -> open(all.first));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, ui.dp(wide ? 236 : 300), Gravity.TOP);
        if (wide) p.leftMargin = ui.dp(230);
        hero.addView(heroPicture, p);
        if (!wide) hero.addView(ui.text("Films", 34, Ui.INK, ui.strong, 1), ui.margins(new FrameLayout.LayoutParams(-2, -2), side, 16, 0, 0));
        LinearLayout words = ui.column();
        heroTitle = ui.text("", 30, Ui.INK, ui.strong, 2);
        words.addView(heroTitle);
        heroAbout = ui.text("", 15, Ui.SOFT, ui.normal, 1);
        words.addView(heroAbout, ui.margins(ui.box(-1, -2), 0, 6, 0, 0));
        heroLine = new Cover(app, 0, false);
        words.addView(heroLine, ui.margins(ui.box(-1, 4), 0, 12, 0, 0));
        heroKeys = ui.row();
        words.addView(heroKeys, ui.margins(ui.box(-1, 56), 0, 16, 0, 0));
        FrameLayout.LayoutParams w = new FrameLayout.LayoutParams(wide ? ui.dp(330) : -1, -2, wide ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        hero.addView(words, ui.margins(w, side, wide ? 0 : 196, 28, 0));
        top.addView(hero, ui.box(-1, wide ? 236 : -2));
        shelves = ui.column();
        top.addView(shelves);
        top.addView(head("All films"));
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

    private View head(String name) {
        TextView t = ui.text(name, 19, Ui.INK, ui.strong, 1);
        t.setPadding(ui.dp(side), ui.dp(26), ui.dp(28), ui.dp(12));
        return t;
    }

    void set(JSONObject m) {
        JSONArray a = m.optJSONArray("list");
        all = new Shelves(a);
        why.setText(m.isNull("folder") ? "Choose a film folder in Red Deck on the PC" : "No films in \"" + m.optString("folder") + "\"");
        shelves.removeAllViews();
        onShelves.clear();
        for (Shelves.Shelf s : all.rows) {
            shelves.addView(head(s.name));
            LinearLayout l = ui.row();
            l.setPadding(ui.dp(side), 0, ui.dp(28), 0);
            for (JSONObject f : s.films) {
                Card c = new Card(s.begun);
                c.set(f);
                onShelves.add(c);
                l.addView(c.view, ui.margins(ui.box(s.begun ? 208 : 112, -2), 0, 0, 12, 0));
            }
            HorizontalScrollView h = new HorizontalScrollView(app);
            h.setHorizontalScrollBarEnabled(false);
            h.addView(l);
            shelves.addView(h);
        }
        refresh();
    }

    void refresh() {
        Ui.show(empty, all.first == null);
        Ui.show(top, all.first != null);
        for (Card c : onShelves) c.set(c.film);
        rows.notifyDataSetChanged();
        if (all.first != null) hero(all.first);
    }

    private void hero(JSONObject f) {
        String id = f.optString("id");
        long at = f.optLong("at"), dur = f.optLong("dur");
        heroPicture.set(app.picture(id), Ui.siteColor(f.optString("title")));
        heroPicture.setContentDescription(f.optString("title"));
        heroTitle.setText(f.optString("title"));
        String s = about(f, true);
        heroAbout.setText(at > 0 && dur > 0 ? (s.isEmpty() ? "" : about(f, false) + " \u00b7 ") + Ui.minutes(dur - at) + " left" : s);
        Ui.show(heroLine, at > 0 && dur > 0);
        heroLine.line(dur > 0 ? (float) at / dur : 0);
        heroKeys.removeAllViews();
        keys(heroKeys, f, Ui.INK, 56, () -> {});
    }

    /** Play, or go on from where it was left, and then also play from the start. */
    private void keys(LinearLayout l, JSONObject f, int color, int high, Runnable before) {
        String id = f.optString("id");
        long at = f.optLong("at");
        LinearLayout go = ui.row();
        go.setGravity(Gravity.CENTER);
        ui.press(go, color, high / 2f, at > 0 ? "Continue at " + Ui.clock(at) : "Play on the PC", v -> {
            before.run();
            app.open(id, at);
        });
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_play);
        i.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
        go.addView(i, ui.box(32, 32));
        if (at > 0) go.addView(ui.text(Ui.clock(at), 18, Ui.ON_LIGHT, ui.strong, 1), ui.margins(ui.box(-2, -2), 8, 0, 6, 0));
        l.addView(go, new LinearLayout.LayoutParams(0, ui.dp(high), 1));
        if (at <= 0) return;
        View again = ui.button(R.drawable.ic_replay, "Play from the start", high, 26, Ui.GLASS_ON, Ui.INK, v -> {
            before.run();
            app.open(id, 0);
        });
        l.addView(again, ui.margins(ui.box(high, high), 12, 0, 0, 0));
    }

    static String about(JSONObject f, boolean length) {
        List<String> s = new ArrayList<>();
        if (f.optBoolean("part")) s.add("Still downloading");
        if (!f.isNull("year")) s.add(f.optString("year"));
        if (!f.optString("tag").isEmpty()) s.add(f.optString("tag"));
        if (f.optLong("dur") > 0 && length) s.add(Ui.minutes(f.optLong("dur")));
        return String.join(" \u00b7 ", s);
    }

    private void open(JSONObject f) {
        if (f == null) return;
        Bitmap b = app.picture(f.optString("id"));
        Sheet s = new Sheet(ui, f.optString("title"), R.drawable.ic_film);
        Card c = new Card(true);
        c.set(f);
        c.view.setClickable(false);
        c.view.setFocusable(false);
        Ui.show(c.title, b == null); // it stands in the head already
        Ui.show(c.shade, b == null);
        TextView about = ui.text(about(f, true), 15, Ui.SOFT, ui.normal, 1);
        LinearLayout to = s.body, l = ui.row();
        if (wide) { // little height: the picture stands beside the rest
            LinearLayout both = ui.row();
            both.addView(c.view, new LinearLayout.LayoutParams(0, -2, 1));
            to = ui.column();
            both.addView(to, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 20, 0, 0, 0));
            s.body.addView(both);
        } else {
            to.addView(c.view);
        }
        to.addView(about, ui.margins(ui.box(-1, -2), 4, wide ? 0 : 14, 4, 0));
        keys(l, f, Ui.accent(b), 64, s::close);
        to.addView(l, ui.margins(ui.box(-1, -2), 0, 20, 0, 4));
        s.show();
    }
}
