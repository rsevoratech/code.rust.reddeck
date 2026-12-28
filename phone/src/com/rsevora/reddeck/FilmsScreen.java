package com.rsevora.reddeck;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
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
import android.widget.Space;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The film folder of the PC like a cinema: one film large on top, shelves to push sideways, films that belong together
 * as one card, then all of them. Pictures are as wide as the films, with the name below.
 */
final class FilmsScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final LinearLayout top, shelves, empty, heroKeys;
    private final Fade heroPicture;
    private final TextView heroTitle, heroAbout, why;
    private final Cover heroLine;
    private final View clock;
    private final Drawable sign;
    private final int across, side;
    private final boolean wide;
    private final Rows rows = new Rows();
    private final List<Card> onShelves = new ArrayList<>();
    /** The small pictures of films that belong together. */
    private final Map<Cover, JSONObject> piled = new HashMap<>();
    private Shelves all = new Shelves(null);

    /** A film's picture, below it its name and what there is to know. */
    private final class Card {
        final LinearLayout view = ui.column();
        final Cover cover = new Cover(app, ui.dp(16), false);
        final TextView title = ui.text("", 15, Ui.INK, ui.medium, 1), under = ui.text("", 13, Ui.SOFT, ui.normal, 1);
        final ImageView live, part;
        JSONObject film;
        /** Kept while the card shows this film, so that it is not asked for over and over. */
        private Bitmap picture;

        Card() {
            FrameLayout frame = new FrameLayout(app) {
                @Override
                protected void onMeasure(int w, int h) {
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 9 / 16, MeasureSpec.EXACTLY));
                }
            };
            frame.addView(cover, Ui.fill());
            live = mark(R.drawable.ic_wave, Ui.ON_LIGHT, Ui.RED);
            frame.addView(live, ui.margins(new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.TOP | Gravity.END), 0, 8, 8, 0));
            part = mark(R.drawable.ic_down, Ui.INK, 0xb30d090a);
            frame.addView(part, ui.margins(new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.TOP | Gravity.START), 8, 8, 0, 0));
            view.addView(frame, ui.box(-1, -2));
            view.addView(title, ui.margins(ui.box(-1, -2), 2, 9, 2, 0));
            view.addView(under, ui.margins(ui.box(-1, -2), 2, 3, 2, 4));
        }

        private ImageView mark(int icon, int tint, int back) {
            ImageView i = new ImageView(app);
            i.setImageResource(icon);
            i.setImageTintList(ColorStateList.valueOf(tint));
            i.setBackground(ui.round(back, 13));
            int p = ui.dp(5);
            i.setPadding(p, p, p, p);
            return i;
        }

        void set(JSONObject f) {
            if (f == null || film == null || !f.optString("id").equals(film.optString("id"))) picture = null;
            film = f;
            view.setVisibility(f == null ? View.INVISIBLE : View.VISIBLE);
            if (f == null) return;
            String name = f.optString("title");
            long at = f.optLong("at"), dur = f.optLong("dur");
            if (picture == null) picture = app.picture(f.optString("id"));
            // Without a picture it is a plain card in a colour of its own.
            cover.plain(Ui.siteColor(name));
            cover.set(picture, null, sign);
            cover.seen(at > 0 && dur > 0 ? (float) at / dur : -1, Ui.RED);
            title.setText(name);
            boolean coming = f.optBoolean("part");
            under.setText(at > 0 && dur > 0 ? left(f) : coming ? "Still downloading" : about(f, false).isEmpty() ? about(f, true) : about(f, false));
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
                l.setPadding(ui.dp(side), 0, ui.dp(28), ui.dp(14));
                Card[] c = new Card[across];
                for (int k = 0; k < across; k++) {
                    c[k] = new Card();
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
        across = wide ? 4 : 2;
        sign = app.getDrawable(R.drawable.ic_film).mutate();
        side = wide ? MainActivity.SIDE : 28;
        view = new FrameLayout(app);
        ListView list = new ListView(app);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, ui.dp(wide ? 16 : MainActivity.UNDER));
        top = ui.column();

        FrameLayout hero = new FrameLayout(app);
        heroPicture = new Fade(app, wide ? Fade.LEFT : Fade.DOWN);
        heroPicture.setOnClickListener(v -> open(all.first));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, ui.dp(wide ? 236 : 430), Gravity.TOP);
        if (wide) p.leftMargin = ui.dp(314);
        hero.addView(heroPicture, p);
        LinearLayout words = ui.column();
        heroTitle = ui.text("", 32, Ui.INK, ui.strong, 2);
        words.addView(heroTitle);
        heroAbout = ui.text("", 15, Ui.SOFT, ui.normal, 1);
        words.addView(heroAbout, ui.margins(ui.box(-1, -2), 0, 6, 0, 0));
        heroLine = new Cover(app, 0, false);
        words.addView(heroLine, ui.margins(ui.box(-1, 4), 0, 12, 0, 0));
        heroKeys = ui.row();
        words.addView(heroKeys, ui.margins(ui.box(-1, 56), 0, 16, 0, 0));
        // Upright the words stand on the lower part of the picture.
        FrameLayout.LayoutParams w = new FrameLayout.LayoutParams(wide ? ui.dp(330) : -1, -2, wide ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
        hero.addView(words, ui.margins(w, side, 0, 28, 0));
        top.addView(hero, ui.box(-1, wide ? 236 : 430));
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

        // Whatever is pushed up behind the clock is darkened there.
        clock = new View(app);
        clock.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xd90d090a, 0x990d090a, 0}));
        view.addView(clock, new FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
    }

    /** How far the clock's bar reaches down; the page begins behind it. */
    void above(int n) {
        int high = n == 0 ? 0 : n + ui.dp(12);
        if (clock.getLayoutParams().height == high) return;
        clock.getLayoutParams().height = high;
        clock.requestLayout();
    }

    private View head(String name) {
        TextView t = ui.text(name, 19, Ui.INK, ui.strong, 1);
        t.setPadding(ui.dp(side), ui.dp(24), ui.dp(28), ui.dp(12));
        return t;
    }

    void set(JSONObject m) {
        JSONArray a = m.optJSONArray("list");
        all = new Shelves(a);
        why.setText(m.isNull("folder") ? "Choose a film folder in Red Deck on the PC" : "No films in \"" + m.optString("folder") + "\"");
        shelves.removeAllViews();
        onShelves.clear();
        piled.clear();
        for (Shelves.Shelf s : all.rows) shelf(s.name, s.films);
        if (!all.groups.isEmpty()) {
            shelves.addView(head("Collections"));
            int beside = wide ? 2 : 1;
            for (int i = 0; i < all.groups.size(); i += beside) {
                LinearLayout l = ui.row();
                for (int k = 0; k < beside; k++) {
                    View v = i + k < all.groups.size() ? group(all.groups.get(i + k)) : new Space(app);
                    l.addView(v, ui.margins(new LinearLayout.LayoutParams(0, ui.dp(94), 1), k == 0 ? 0 : 12, 0, 0, 0));
                }
                shelves.addView(l, ui.margins(ui.box(-1, -2), side, 0, 28, 12));
            }
        }
        if (!all.coming.isEmpty()) shelf("Still downloading", all.coming);
        refresh();
    }

    private void shelf(String name, List<JSONObject> films) {
        shelves.addView(head(name));
        LinearLayout l = ui.row();
        l.setPadding(ui.dp(side), 0, ui.dp(16), 0);
        for (JSONObject f : films) {
            Card c = new Card();
            c.set(f);
            onShelves.add(c);
            l.addView(c.view, ui.margins(ui.box(212, -2), 0, 0, 12, 0));
        }
        HorizontalScrollView h = new HorizontalScrollView(app);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(l);
        shelves.addView(h);
    }

    /** Films that belong together: the first ones as a small pile, and how many there are. */
    private View group(Shelves.Shelf s) {
        LinearLayout l = ui.row();
        l.setPadding(ui.dp(12), 0, ui.dp(14), 0);
        String many = s.films.size() + " films";
        ui.press(l, 0xff1f1719, 22, s.name + ", " + many, v -> together(s));
        FrameLayout pile = new FrameLayout(app);
        for (int i = Math.min(3, s.films.size()) - 1; i >= 0; i--) {
            FrameLayout leaf = new FrameLayout(app);
            leaf.setBackground(ui.round(0xff1f1719, 14));
            int p = ui.dp(2);
            leaf.setPadding(p, p, p, p);
            Cover c = new Cover(app, ui.dp(12), false);
            c.setAlpha(1 - i * .3f);
            leaf.addView(c, Ui.fill());
            piled.put(c, s.films.get(i));
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(ui.dp(124 - i * 14), ui.dp(70 - i * 8), Gravity.CENTER_VERTICAL);
            at.leftMargin = ui.dp(i * 28);
            pile.addView(leaf, at);
        }
        l.addView(pile, ui.box(156, 70));
        LinearLayout words = ui.column();
        words.addView(ui.text(s.name, 18, Ui.INK, ui.strong, 2));
        words.addView(ui.text(many, 13, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-2, -2), 0, 4, 0, 0));
        l.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 12, 0, 4, 0));
        ImageView go = new ImageView(app);
        go.setImageResource(R.drawable.ic_go);
        go.setImageTintList(ColorStateList.valueOf(Ui.FAINT));
        l.addView(go, ui.box(22, 22));
        return l;
    }

    private void together(Shelves.Shelf s) {
        Sheet t = new Sheet(ui, s.name);
        for (JSONObject f : s.films) {
            LinearLayout l = ui.row();
            l.setPadding(ui.dp(6), 0, ui.dp(6), 0);
            ui.press(l, 0, 18, f.optString("title"), v -> {
                t.close();
                open(f);
            });
            Cover c = new Cover(app, ui.dp(12), false);
            piled.put(c, f);
            picture(c, f);
            l.addView(c, ui.box(112, 63));
            LinearLayout words = ui.column();
            words.addView(ui.text(f.optString("title"), 17, Ui.INK, ui.medium, 2));
            words.addView(ui.text(f.optLong("at") > 0 && f.optLong("dur") > 0 ? left(f) : about(f, true), 13, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-1, -2), 0, 4, 0, 0));
            l.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 14, 0, 0, 0));
            t.body.addView(l, ui.margins(ui.box(-1, 75), 0, 2, 0, 2));
        }
        t.show();
    }

    private void picture(Cover c, JSONObject f) {
        c.plain(Ui.siteColor(f.optString("title")));
        c.set(app.picture(f.optString("id")), null, sign);
        long at = f.optLong("at"), dur = f.optLong("dur");
        c.seen(at > 0 && dur > 0 ? (float) at / dur : -1, Ui.RED);
    }

    void refresh() {
        Ui.show(empty, all.first == null);
        Ui.show(top, all.first != null);
        for (Card c : onShelves) c.set(c.film);
        for (Map.Entry<Cover, JSONObject> e : piled.entrySet()) picture(e.getKey(), e.getValue());
        rows.notifyDataSetChanged();
        if (all.first != null) hero(all.first);
    }

    private void hero(JSONObject f) {
        String id = f.optString("id");
        long at = f.optLong("at"), dur = f.optLong("dur");
        Bitmap b = app.picture(id);
        heroPicture.set(b, Ui.siteColor(f.optString("title")));
        heroPicture.setContentDescription(f.optString("title"));
        heroTitle.setText(f.optString("title"));
        String s = about(f, true);
        heroAbout.setText(at > 0 && dur > 0 ? (about(f, false).isEmpty() ? "" : about(f, false) + " \u00b7 ") + left(f) : s);
        Ui.show(heroLine, at > 0 && dur > 0);
        heroLine.line(dur > 0 ? (float) at / dur : 0);
        heroKeys.removeAllViews();
        keys(heroKeys, f, b == null ? Ui.INK : Ui.accent(b), 56, () -> {});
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

    static String left(JSONObject f) {
        long dur = f.optLong("dur"), at = f.optLong("at");
        return dur > 0 ? Ui.minutes(dur - at) + " left" : "Seen up to " + Ui.clock(at); // Windows cannot tell every length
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
        Sheet s = new Sheet(ui, f.optString("title"));
        Card c = new Card();
        c.set(f);
        c.view.setClickable(false);
        c.view.setFocusable(false);
        Ui.show(c.title, false); // it stands in the head already
        Ui.show(c.under, false);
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
