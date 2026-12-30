package com.rsevora.reddeck;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** The TV's remote while a film plays there: its picture, the time to drag, play and pause, how loud it is, subtitles and audio. */
final class FilmRemote {
    final FrameLayout view;
    private final MainActivity app;
    private final boolean wide;
    private final Fade large;
    private final int[] edge = new int[3];
    private final TextView title, under, subs, audio;
    private final ImageView play;
    private final Timeline time;
    private final Loudness loud;
    private final View[] needs;
    private final View subsKey, audioKey;
    private final Ui ui;
    private String film;

    FilmRemote(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        this.wide = wide;
        view = new FrameLayout(app);
        view.setClipChildren(false);
        large = new Fade(app, wide ? Fade.RIGHT : Fade.DOWN);
        view.addView(large, new FrameLayout.LayoutParams(-1, ui.dp(330), Gravity.TOP | Gravity.START));

        title = ui.text("", wide ? 27 : 31, Ui.INK, ui.strong, 2);
        under = ui.text("", 17, Ui.SOFT, ui.normal, 1);
        LinearLayout words = ui.column();
        words.addView(title);
        words.addView(under, ui.margins(ui.box(-1, -2), 0, 6, 0, 0));

        time = new Timeline(app, ui, 40, 16, this::player);
        LinearLayout moves = ui.row();
        ImageView back = ui.button(R.drawable.ic_back10, "Back 10 seconds", 84, 42, Ui.GLASS, Ui.INK, v -> skip(-10000));
        play = ui.button(R.drawable.ic_pause, "Pause", 116, 50, Ui.RED, Ui.ON_LIGHT, v -> {
            JSONObject p = player();
            if (p != null) app.toggle(p);
        });
        ImageView on = ui.button(R.drawable.ic_skip10, "Forward 10 seconds", 84, 42, Ui.GLASS, Ui.INK, v -> skip(10000));
        moves.addView(back, ui.box(84, 84));
        moves.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1));
        moves.addView(play, ui.box(116, 116));
        moves.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1));
        moves.addView(on, ui.box(84, 84));
        loud = new Loudness(app, ui, true, this::player);
        LinearLayout tools = ui.row();
        subs = ui.text("", 18, Ui.INK, ui.medium, 1);
        audio = ui.text("", 18, Ui.INK, ui.medium, 1);
        subsKey = tool(tools, R.drawable.ic_subs, "Subtitles", subs, true);
        audioKey = tool(tools, R.drawable.ic_note, "Audio", audio, false);
        needs = new View[] {time, back, play, on, tools};

        if (wide) {
            LinearLayout l = ui.row(), right = ui.column();
            l.setClipChildren(false);
            l.setPadding(ui.dp(32), ui.dp(14), ui.dp(32), ui.dp(14));
            FrameLayout left = new FrameLayout(app);
            left.addView(words, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            l.addView(left, new LinearLayout.LayoutParams(0, -1, 46));
            right.setClipChildren(false);
            stack(right, 1, time, moves, loud.view, tools);
            l.addView(right, ui.margins(new LinearLayout.LayoutParams(0, -1, 54), 32, 0, 0, 0));
            view.addView(l, Ui.fill());
        } else {
            LinearLayout l = ui.column();
            l.setClipChildren(false);
            l.setPadding(ui.dp(24), 0, ui.dp(24), ui.dp(24));
            stack(l, 5, words, time, moves, loud.view, tools);
            view.addView(l, Ui.fill());
        }
        View hide = ui.button(R.drawable.ic_chevron, "Hide this remote", 48, 26, 0xb30d090a, Ui.INK, v -> app.leaveTv());
        hide.setRotation(180);
        view.addView(hide, ui.margins(new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.START), 20, 12, 0, 0));
        view.addView(ui.button(R.drawable.ic_close, "End the film", 48, 22, 0xb30d090a, Ui.INK, v -> app.tv("back")),
                ui.margins(new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | (wide ? Gravity.START : Gravity.END)), wide ? 80 : 0, 12, 20, 0)); // sideways the time is at the right
    }

    /** Spreads the parts over the height, with more or less room above the first. */
    private void stack(LinearLayout l, float first, View... parts) {
        for (int i = 0; i < parts.length; i++) {
            l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, i == 0 ? first : 1));
            boolean line = parts[i] == loud.view, tools = i == parts.length - 1;
            l.addView(parts[i], ui.box(-1, line ? 46 : tools ? wide ? 64 : 74 : -2));
        }
        if (wide) l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
    }

    private View tool(LinearLayout tools, int icon, String name, TextView value, boolean subs) {
        LinearLayout l = ui.row(), words = ui.column();
        l.setPadding(ui.dp(18), 0, ui.dp(12), 0);
        ui.press(l, Ui.GLASS, 24, name, v -> {
            JSONObject p = player();
            if (p != null) Tracks.show(app, ui, p, Ui.INK, subs, true);
        });
        ImageView i = new ImageView(app);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(Ui.INK));
        l.addView(i, ui.box(24, 24));
        words.addView(ui.text(name, 14, Ui.SOFT, ui.normal, 1));
        words.addView(value, ui.margins(ui.box(-2, -2), 0, 2, 0, 0));
        l.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 12, 0, 0, 0));
        tools.addView(l, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), subs ? 0 : 6, 0, subs ? 6 : 0, 0));
        return l;
    }

    private JSONObject player() {
        return film == null ? null : app.playing(film);
    }

    private void skip(int by) {
        JSONObject p = player();
        if (p == null) return;
        app.skip(p, by);
        tick();
    }

    /** How wide the system's bars are; the picture begins behind them. */
    void edges(int left, int top, int bottom) {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) large.getLayoutParams();
        int high = wide ? view.getHeight() + top + bottom : ui.dp(330) + top, across = wide ? left + view.getWidth() * 58 / 100 : -1;
        if (wide && view.getHeight() == 0 || p.height == high && p.width == across && edge[0] == left && edge[1] == top) return;
        edge[0] = left;
        edge[1] = top;
        p.height = high;
        p.width = across;
        p.topMargin = -top;
        p.leftMargin = -left;
        large.setLayoutParams(p);
    }

    /** The film the PC says is open; it takes a moment until VLC has it. */
    void set(String film, String name) {
        this.film = film;
        Bitmap b = film == null ? null : app.picture(film);
        large.set(b, Ui.RAISED);
        title.setText(name);
        JSONObject p = player();
        for (View v : needs) v.setAlpha(p == null ? .4f : 1);
        if (p != null) {
            boolean on = p.optBoolean("on");
            play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
            play.setContentDescription(on ? "Pause" : "Play");
            loud.set(p);
            time.setVisibility(p.optLong("dur") > 0 ? View.VISIBLE : View.INVISIBLE);
            track(subsKey, subs, p, "subs");
            track(audioKey, audio, p, "audio");
        }
        tick();
    }

    private static void track(View key, TextView value, JSONObject p, String list) {
        Timeline.text(value, Tracks.chosen(p, list));
        key.setEnabled(Tracks.any(p, list));
        key.setAlpha(Tracks.any(p, list) ? 1 : .45f);
    }

    void tick() {
        JSONObject p = player();
        if (p == null) {
            Timeline.text(under, "Starting on the TV");
            return;
        }
        time.set(p, Ui.RED);
        long dur = p.optLong("dur");
        Timeline.text(under, (p.optBoolean("on") ? "On the TV" : "Paused") + (dur > 0 ? ", " + Ui.minutes(dur - app.position(p)) + " left" : ""));
    }
}
