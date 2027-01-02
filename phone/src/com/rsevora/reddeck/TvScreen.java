package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The remote of TV mode: what is on the TV; arrows, a touchpad or the phone itself as a pointer; a row of keys, how loud the
 * PC is, and the services. The PC decides what a key does where it is. While a film plays there a remote of its own takes the place, and for a text box a keyboard.
 */
final class TvScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final TextView title, under;
    private final ImageView play, keyboard, earlier, later;
    private final View main;
    /** The three ways to move about, each with its word, and which of them is chosen. */
    static final int ARROWS = 0, TOUCH = 1, POINT = 2;
    private final View[] ways = new View[3];
    private final TextView[] words = new TextView[3];
    private int way = ARROWS;
    private final PointPad pad;
    private final Loudness loud;
    private final FilmRemote movie;
    private final Typing typing;
    private final TextView[] apps = new TextView[4];
    /** The film that is open or chosen on the TV, or null. */
    private String film;
    private boolean open;
    private JSONObject last;
    /** How long an arrow is held before it repeats, how soon it does then, and how much sooner each time. */
    private static final int HELD = 350, EVERY = 150, LEAST = 75, SOONER = 12;

    TvScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        view = new FrameLayout(app);
        view.setClipChildren(false);

        title = ui.text("", 21, Ui.INK, ui.strong, 1);
        under = ui.text("", 15, Ui.SOFT, ui.normal, 1);
        title.setGravity(Gravity.CENTER);
        under.setGravity(Gravity.CENTER);
        LinearLayout head = ui.row(), name = ui.column();
        View hide = ui.button(R.drawable.ic_chevron, "Hide this remote", 48, 26, Ui.GLASS, Ui.INK, v -> app.leaveTv());
        hide.setRotation(180);
        head.addView(hide, ui.box(48, 48));
        name.addView(title, ui.box(-1, -2));
        name.addView(under, ui.margins(ui.box(-1, -2), 0, 3, 0, 0));
        head.addView(name, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 12, 0, 12, 0));
        head.addView(ui.button(R.drawable.ic_power, "Close TV mode", 48, 23, Ui.GLASS, Ui.RED, v -> app.tv("close")), ui.box(48, 48));

        LinearLayout three = ui.row();
        three.setBackground(ui.round(Ui.RAISED, 30));
        int in = ui.dp(5);
        three.setPadding(in, in, in, in);
        String[] names = {"Arrows", "Touchpad", "Point"};
        for (int i = 0; i < 3; i++) {
            int n = i;
            TextView t = words[i] = ui.text(names[i], 16, Ui.INK, ui.medium, 1);
            t.setGravity(Gravity.CENTER);
            ui.press(t, 0, 25, names[i], v -> way(n));
            three.addView(t, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 0 ? 0 : 4, 0, 0, 0));
        }

        play = key(R.drawable.ic_play, "Play");
        keyboard = key(R.drawable.ic_keyboard, "Type on the TV");
        int high = wide ? 50 : 62;
        earlier = ten(R.drawable.ic_back10, "Back 10 seconds", high);
        later = ten(R.drawable.ic_skip10, "Forward 10 seconds", high);
        ImageView[] keys = {key(R.drawable.ic_back, "Back"), key(R.drawable.ic_home, "Home"), earlier, play, later, keyboard};
        now(keys[0], "back", false);
        now(keys[1], "home", false);
        now(play, "play", false);
        now(earlier, "back10", false);
        now(later, "on10", false);
        keyboard.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            type();
        });
        LinearLayout four = ui.row();
        for (int i = 0; i < keys.length; i++) four.addView(keys[i], ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 0 ? 0 : 5, 0, i > 3 ? 0 : 5, 0));

        loud = new Loudness(ui, true, app::loud);

        LinearLayout sites = ui.column();
        for (int r = 0; r < 2; r++) {
            LinearLayout row = ui.row();
            for (int i = 0; i < 2; i++) {
                int n = r * 2 + i;
                TextView t = apps[n] = ui.text("", 16, Color.WHITE, ui.strong, 1);
                t.setGravity(Gravity.CENTER);
                ui.press(t, Ui.GLASS, 19, "", v -> app.tv("site" + n));
                row.addView(t, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 0 ? 0 : 5, 0, i == 0 ? 5 : 0, 0));
            }
            sites.addView(row, ui.margins(ui.box(-1, wide ? 42 : 50), 0, r == 0 ? 0 : wide ? 8 : 10, 0, 0));
        }

        int size = wide ? 304 : 276;
        FrameLayout middle = new FrameLayout(app);
        pad = new PointPad(app, ui, true);
        ways[ARROWS] = pad(size);
        ways[TOUCH] = slide();
        ways[POINT] = point();
        for (View v : ways) middle.addView(v, v == ways[ARROWS] ? new FrameLayout.LayoutParams(ui.dp(size), ui.dp(size), Gravity.CENTER) : Ui.fill());
        way(ARROWS);

        if (wide) {
            LinearLayout l = ui.row(), side = ui.column();
            l.setPadding(ui.dp(32), ui.dp(14), ui.dp(32), ui.dp(14));
            l.addView(middle, new LinearLayout.LayoutParams(0, -1, 1));
            spread(side, new View[] {head, three, four, loud.view, sites}, new int[] {48, 46, 50, 36, -2});
            l.addView(side, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), 24, 0, 0, 0));
            view.addView(main = l, Ui.fill());
        } else {
            LinearLayout l = ui.column();
            l.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(22));
            spread(l, new View[] {head, three, middle, four, loud.view, sites}, new int[] {48, 60, size, 62, 44, -2});
            view.addView(main = l, Ui.fill());
        }
        movie = new FilmRemote(app, ui, wide);
        view.addView(movie.view, Ui.fill());
        typing = new Typing(app, ui, wide);
        view.addView(typing.view, Ui.fill());
    }

    /** One under the other, with the same room between them. */
    private void spread(LinearLayout l, View[] parts, int[] high) {
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
            l.addView(parts[i], ui.box(-1, high[i]));
        }
    }

    /** The box is still chosen on the TV, and the phone went back to the arrows. */
    private void type() {
        if (!typing.waits()) {
            app.toast("Choose a text box on the TV first", R.drawable.ic_keyboard);
            return;
        }
        typing.again();
        set(last);
    }

    /** Leaves the keyboard for the arrows; false when it was not there. */
    boolean arrows() {
        if (!typing.open()) return false;
        typing.leave();
        set(last);
        return true;
    }

    void from(TvScreen old) {
        typing.from(old.typing);
        way(old.way);
    }

    /** How wide the system's bars are; a film's picture reaches behind them. */
    void edges(int left, int top, int bottom) {
        movie.edges(left, top, bottom);
    }

    /** The player of the film that is open on the TV, or null. */
    JSONObject film() {
        return open ? app.playing(film) : null;
    }

    private ImageView key(int icon, String name) {
        ImageView v = ui.button(icon, name, 66, 27, Ui.GLASS, Ui.INK, x -> {});
        ui.press(v, Ui.GLASS, 24, name, x -> {});
        v.setPadding(0, 0, 0, 0);
        v.setScaleType(ImageView.ScaleType.CENTER);
        return v;
    }

    /** A key with a figure in it, which has to be larger to be read. */
    private ImageView ten(int icon, String name, int high) {
        ImageView v = key(icon, name);
        int p = ui.dp((high - 36) / 2);
        v.setPadding(0, p, 0, p);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return v;
    }

    private FrameLayout pad(int size) {
        FrameLayout p = new FrameLayout(app);
        p.setBackground(ground(size));
        String[] names = {"Up", "Right", "Down", "Left"}, keys = {"up", "right", "down", "left"};
        int[] place = {Gravity.TOP | Gravity.CENTER_HORIZONTAL, Gravity.END | Gravity.CENTER_VERTICAL, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, Gravity.START | Gravity.CENTER_VERTICAL};
        int part = Math.round(size * .33f);
        for (int i = 0; i < 4; i++) {
            ImageView a = ui.button(R.drawable.ic_chevron, names[i], part, 40, 0, Ui.INK, v -> {});
            a.setRotation(90 * i);
            now(a, keys[i], true);
            p.addView(a, new FrameLayout.LayoutParams(ui.dp(part), ui.dp(part), place[i]));
        }
        TextView ok = ui.text("OK", 26, Ui.ON_LIGHT, ui.strong, 1);
        ok.setGravity(Gravity.CENTER);
        int mid = Math.round(size * .37f);
        ui.press(ok, Ui.RED, mid / 2f, "OK", v -> {});
        now(ok, "ok", false);
        p.addView(ok, new FrameLayout.LayoutParams(ui.dp(mid), ui.dp(mid), Gravity.CENTER));
        return p;
    }

    private GradientDrawable ground(int size) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff33272a, 0xff231a1c});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(ui.dp(size * .52f));
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(ui.dp(1), 0xff3d3032);
        return g;
    }

    /** A finger that slides moves the PC's pointer, a tap clicks, two fingers scroll. */
    @SuppressLint("ClickableViewAccessibility")
    private View slide() {
        FrameLayout p = new FrameLayout(app);
        PointPad.Glow ground = pad.glow();
        ground.setContentDescription("Slide to move the pointer");
        LinearLayout l = hint("Slide to move", "Tap to click, two fingers scroll");
        ground.setOnTouchListener(new Finger(ground, l));
        p.addView(ground, Ui.fill());
        p.addView(l, ui.margins(new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL), 0, 0, 0, 22));
        return p;
    }

    /** The phone itself points, as the remote of a TV does. */
    private View point() {
        FrameLayout p = new FrameLayout(app);
        p.addView(pad.view, Ui.fill());
        LinearLayout l = pad.points() ? hint("Point the phone at the TV", "Tap to click, slide to scroll, hold to stop") : hint("Slide to move", "Tap to click");
        pad.hint(l);
        p.addView(l, ui.margins(new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL), 0, 0, 0, 22));
        return p;
    }

    private LinearLayout hint(String what, String how) {
        LinearLayout l = ui.column();
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.addView(ui.text(what, 18, Ui.INK, ui.strong, 1), ui.box(-2, -2));
        l.addView(ui.text(how, 14, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-2, -2), 0, 6, 0, 0));
        return l;
    }

    /** Arrows, touchpad or pointing. The last two only where the PC allows its pointer to be moved. */
    void way(int to) {
        if (to != ARROWS && !app.mayPoint()) return;
        if (to == POINT && way == POINT) pad.middle(); // chosen once more, as one lost it
        way = to;
        for (int i = 0; i < 3; i++) {
            Ui.show(ways[i], i == to);
            Ui.color(words[i], i == to ? Ui.INK : 0);
            words[i].setTextColor(i == to ? Ui.ON_LIGHT : Ui.INK);
            words[i].setSelected(i == to);
        }
        app.pointing();
    }

    /** Whether the phone is being pointed with; it must not turn its screen then. */
    boolean points() {
        return way == POINT && main.getVisibility() == View.VISIBLE && !typing.open();
    }

    /** The sensors only run while they are used. */
    void aim(boolean on) {
        pad.shown(on);
    }

    private final class Finger implements View.OnTouchListener {
        private float x, y, fromX, fromY, sumX, sumY, wheel;
        private long at;
        private boolean moves, two;
        private final PointPad.Glow glow;
        private final View words;

        Finger(PointPad.Glow glow, View words) {
            this.glow = glow;
            this.words = words;
        }

        private void light(int what, float x, float y) {
            boolean ends = what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL;
            if (ends) glow.rest(); else glow.at(x, y);
            if (ends || what == MotionEvent.ACTION_DOWN) words.animate().alpha(ends ? 1 : 0).setDuration(150);
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            float nx = 0, ny = 0;
            int n = e.getPointerCount();
            for (int i = 0; i < n; i++) {
                nx += e.getX(i) / n;
                ny += e.getY(i) / n;
            }
            light(e.getActionMasked(), nx, ny);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fromX = nx;
                    fromY = ny;
                    sumX = sumY = wheel = 0;
                    at = SystemClock.uptimeMillis();
                    moves = two = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    two = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dp = ui.dp(100) / 100f, dx = (nx - x) / dp, dy = (ny - y) / dp;
                    if (two) {
                        if (n < 2) break; // one of the two is up already
                        wheel += dy * 4.5f;
                        if (Math.abs(wheel) >= 12) {
                            app.wheel((int) wheel);
                            wheel -= (int) wheel;
                        }
                        break;
                    }
                    if (!moves && Math.hypot(nx - fromX, ny - fromY) < ui.dp(8)) return true;
                    moves = true;
                    // Slow is exact, quick goes far.
                    float k = 22 * Math.min(2.2f, .6f + (float) Math.hypot(dx, dy) * .09f);
                    sumX += dx * k;
                    sumY += dy * k;
                    app.move((int) sumX, (int) sumY);
                    sumX -= (int) sumX;
                    sumY -= (int) sumY;
                    break;
                case MotionEvent.ACTION_UP:
                    if (!moves && !two && SystemClock.uptimeMillis() - at < 350) {
                        app.hand("click");
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    }
                    break;
                default:
                    break;
            }
            x = nx;
            y = ny;
            if (e.getActionMasked() == MotionEvent.ACTION_POINTER_UP) {
                // What counts now is the middle of the fingers that stay.
                int up = e.getActionIndex();
                x = (nx * n - e.getX(up)) / (n - 1);
                y = (ny * n - e.getY(up)) / (n - 1);
            }
            return true;
        }
    }

    /** A key that works as soon as it is touched; an arrow goes on while it is held, sooner and sooner. */
    @SuppressLint("ClickableViewAccessibility")
    private void now(View v, String key, boolean again) {
        v.setOnClickListener(x -> app.tv(key)); // for those who have the screen read out
        v.setTooltipText(null);
        v.setLongClickable(false);
        int[] wait = {EVERY};
        Runnable more = new Runnable() {
            @Override
            public void run() {
                if (!v.isPressed() || !v.isShown()) return;
                app.tv(key);
                v.postDelayed(this, wait[0]);
                wait[0] = Math.max(LEAST, wait[0] - SOONER);
            }
        };
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    app.tv(key);
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    wait[0] = EVERY;
                    if (again) v.postDelayed(more, HELD);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    v.removeCallbacks(more);
                    break;
                default:
                    break;
            }
            return true;
        });
    }

    /**
     * What the PC said last: {"on", "at": home, site or film, "busy": on its way, "name", "play", "watch": a film of the service fills the screen, "film": its id, "n":
     * the service's place in "apps", which are names with colours, "box": the text box that is chosen}; null before it said anything.
     */
    void set(JSONObject m) {
        last = m;
        boolean on = m != null && m.optBoolean("on"), plays = on && m.optBoolean("play"), busy = on && m.optBoolean("busy");
        String at = on ? m.optString("at") : "";
        JSONArray all = on ? m.optJSONArray("apps") : null;
        for (int i = 0; i < apps.length && on; i++) {
            JSONArray a = all == null ? null : all.optJSONArray(i);
            apps[i].setVisibility(a == null ? View.INVISIBLE : View.VISIBLE);
            if (a == null) continue;
            apps[i].setText(a.optString(0));
            apps[i].setContentDescription("Open " + a.optString(0));
            Ui.color(apps[i], color(a.optString(1)));
        }
        film = on && !m.isNull("film") ? m.optString("film") : null;
        open = at.equals("film");
        JSONArray service = all == null || m.isNull("n") ? null : all.optJSONArray(m.optInt("n"));
        JSONObject f = film == null ? null : app.film(film);
        title.setText(!on ? "TV mode" : m.optString("name"));
        under.setText(!on ? "Starting on the PC" : at.equals("home") ? service != null ? "Home, app" : f == null ? "On the TV" : "Home, " + about(f)
                : busy ? "Opening" : plays ? "Playing on the TV" : "On the TV");
        play.setImageResource(plays ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(plays ? "Pause" : "Play");
        boolean tells = on && !m.isNull("vol");
        loud.view.setVisibility(tells ? View.VISIBLE : View.INVISIBLE);
        if (tells) loud.set(m.optInt("vol"), 100);
        Ui.show(movie.view, open);
        Ui.show(main, !open);
        if (open) movie.set(film, m.optString("name"));
        typing.set(on && app.onTv() ? m.optJSONObject("box") : null, service == null ? "" : service.optString(0));
        // While a film of a service runs there is nothing to type, but something to go back and on in.
        boolean watch = on && m.optBoolean("watch") && !typing.waits();
        Ui.show(earlier, watch);
        Ui.show(later, watch);
        Ui.show(keyboard, !watch);
        // Bright while there is a box to type in.
        keyboard.setImageTintList(ColorStateList.valueOf(typing.waits() ? Ui.INK : Ui.FAINT));
        // A PC whose magic remote was switched off has no pointer to move.
        boolean may = Boolean.TRUE.equals(app.hasRemote());
        if (!may && way != ARROWS) way(ARROWS);
        for (int i = TOUCH; i <= POINT; i++) words[i].setAlpha(may ? 1 : .5f);
        app.pointing();
    }

    /** How far the film is that plays now. */
    void tick() {
        if (open) movie.tick();
    }

    private static String about(JSONObject f) {
        long at = f.optLong("at"), dur = f.optLong("dur");
        if (at > 0) return dur > 0 ? Ui.minutes(dur - at) + " left" : "seen up to " + Ui.clock(at);
        return dur > 0 ? Ui.minutes(dur) : f.isNull("year") ? "film" : f.optString("year");
    }

    private static int color(String s) {
        try {
            return Color.parseColor(s);
        } catch (IllegalArgumentException e) {
            return Ui.RAISED;
        }
    }
}
