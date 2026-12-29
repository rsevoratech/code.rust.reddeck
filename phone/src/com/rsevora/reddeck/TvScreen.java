package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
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
 * The remote of TV mode: what is on the TV, arrows with OK in their middle, four keys and the services. The PC decides
 * what a key does where it is.
 */
final class TvScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final Cover picture, line;
    private final TextView title, under;
    private final ImageView play, pointer;
    private final FrameLayout arrows;
    private final View slide;
    private final TextView[] apps = new TextView[4];
    /** The film that is open or chosen on the TV, or null. */
    private String film;
    private boolean open;
    /** How long an arrow is held before it repeats, how soon it does then, and how much sooner each time. */
    private static final int HELD = 350, EVERY = 150, LEAST = 75, SOONER = 12;

    TvScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        view = new FrameLayout(app);

        FrameLayout card = new FrameLayout(app);
        picture = new Cover(app, ui.dp(28), false);
        card.addView(picture, Ui.fill());
        GradientDrawable dark = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[] {0xeb0c0809, 0x8c0c0809, 0x330c0809});
        dark.setCornerRadius(ui.dp(28));
        View shade = new View(app);
        shade.setBackground(dark);
        card.addView(shade, Ui.fill());
        title = ui.text("", 23, Ui.INK, ui.strong, 1);
        under = ui.text("", 15, 0xffeadeda, ui.normal, 1);
        line = new Cover(app, 0, false);
        LinearLayout words = ui.column();
        words.addView(title);
        words.addView(under, ui.margins(ui.box(-1, -2), 0, 4, 0, 0));
        words.addView(line, ui.margins(ui.box(-1, 4), 0, 10, 0, 0));
        card.addView(words, ui.margins(new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM), 20, 0, 20, 16));
        View hide = ui.button(R.drawable.ic_chevron, "Hide this remote", 48, 26, 0x990c0809, Ui.INK, v -> app.leaveTv());
        hide.setRotation(180);
        card.addView(hide, ui.margins(new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.START), 12, 12, 0, 0));
        card.addView(ui.button(R.drawable.ic_power, "Close TV mode", 48, 22, 0x990c0809, Ui.RED, v -> app.tv("close")),
                ui.margins(new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.END), 0, 12, 12, 0));

        pointer = key(R.drawable.ic_pointer, "Pointer");
        pointer.setOnClickListener(v -> pointer(slideHidden()));
        play = key(R.drawable.ic_play, "Play");
        ImageView[] keys = {key(R.drawable.ic_back, "Back"), key(R.drawable.ic_home, "Home"), pointer, play};
        now(keys[0], "back", false);
        now(keys[1], "home", false);
        now(play, "play", false);
        LinearLayout four = ui.row();
        for (int i = 0; i < 4; i++) four.addView(keys[i], ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 0 ? 0 : 5, 0, i == 3 ? 0 : 5, 0));

        LinearLayout sites = ui.column();
        for (int r = 0; r < 2; r++) {
            LinearLayout row = ui.row();
            for (int i = 0; i < 2; i++) {
                int n = r * 2 + i;
                TextView t = apps[n] = ui.text("", 16, Color.WHITE, ui.strong, 1);
                t.setGravity(Gravity.CENTER);
                ui.press(t, Ui.GLASS, 20, "", v -> app.tv("site" + n));
                row.addView(t, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 0 ? 0 : 5, 0, i == 0 ? 5 : 0, 0));
            }
            sites.addView(row, ui.margins(ui.box(-1, wide ? 46 : 52), 0, r == 0 ? 0 : 10, 0, 0));
        }

        int size = wide ? 304 : 290;
        FrameLayout middle = new FrameLayout(app);
        arrows = pad(size);
        slide = slide(size);
        middle.addView(arrows, Ui.fill());
        middle.addView(slide, Ui.fill());
        Ui.show(slide, false);

        if (wide) {
            LinearLayout l = ui.row(), side = ui.column();
            l.setPadding(ui.dp(32), ui.dp(14), ui.dp(32), ui.dp(14));
            FrameLayout left = new FrameLayout(app);
            left.addView(middle, new FrameLayout.LayoutParams(ui.dp(size), ui.dp(size), Gravity.CENTER));
            l.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            side.addView(card, new LinearLayout.LayoutParams(-1, 0, 1));
            side.addView(four, ui.margins(ui.box(-1, 60), 0, 12, 0, 12));
            side.addView(sites);
            l.addView(side, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), 24, 0, 0, 0));
            view.addView(l, Ui.fill());
        } else {
            LinearLayout l = ui.column();
            l.setGravity(Gravity.CENTER_HORIZONTAL);
            l.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(22));
            l.addView(card, ui.box(-1, 176));
            l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
            l.addView(middle, ui.box(size, size));
            l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));
            l.addView(four, ui.box(-1, 66));
            l.addView(sites, ui.margins(ui.box(-1, -2), 0, 10, 0, 0));
            view.addView(l, Ui.fill());
        }
    }

    private ImageView key(int icon, String name) {
        ImageView v = ui.button(icon, name, 66, 27, Ui.GLASS, Ui.INK, x -> {});
        ui.press(v, Ui.GLASS, 24, name, x -> {});
        v.setPadding(0, 0, 0, 0);
        v.setScaleType(ImageView.ScaleType.CENTER);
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

    /** In place of the arrows: a finger that slides moves the PC's pointer, a tap clicks, two fingers scroll. */
    @SuppressLint("ClickableViewAccessibility")
    private View slide(int size) {
        FrameLayout p = new FrameLayout(app);
        View ground = new View(app);
        ground.setBackground(ground(size));
        ground.setContentDescription("Slide to move the pointer");
        ground.setOnTouchListener(new Finger());
        p.addView(ground, Ui.fill());
        LinearLayout words = ui.column();
        words.setGravity(Gravity.CENTER_HORIZONTAL);
        words.addView(ui.text("Slide to move", 18, Ui.INK, ui.strong, 1), ui.box(-2, -2));
        words.addView(ui.text("Tap to click, two fingers scroll", 14, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-2, -2), 0, 6, 0, 0));
        p.addView(words, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        p.addView(ui.button(R.drawable.ic_remote, "Point with the phone", 54, 26, Ui.GLASS, Ui.INK, v -> app.remote()),
                ui.margins(new FrameLayout.LayoutParams(ui.dp(54), ui.dp(54), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL), 0, 0, 0, 26));
        return p;
    }

    private boolean slideHidden() {
        return slide.getVisibility() != View.VISIBLE;
    }

    private void pointer(boolean on) {
        if (on && !app.mayPoint()) return;
        Ui.show(slide, on);
        Ui.show(arrows, !on);
        pointer.setSelected(on);
        Ui.color(pointer, on ? Ui.INK : Ui.GLASS);
        tint();
    }

    private final class Finger implements View.OnTouchListener {
        private float x, y, fromX, fromY, sumX, sumY, wheel;
        private long at;
        private boolean moves, two;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            float nx = 0, ny = 0;
            int n = e.getPointerCount();
            for (int i = 0; i < n; i++) {
                nx += e.getX(i) / n;
                ny += e.getY(i) / n;
            }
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
     * What the PC said last: {"on", "at": home, site or film, "busy": on its way, "name", "play", "film": its id, "n":
     * the service's place in "apps", which are names with colours}; null before it said anything.
     */
    void set(JSONObject m) {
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
        Bitmap b = film == null ? null : app.picture(film);
        picture.plain(service != null ? color(service.optString(1)) : Ui.RAISED);
        picture.set(b, null, null);
        picture.invalidate();
        JSONObject f = film == null ? null : app.film(film);
        title.setText(!on ? "TV mode" : m.optString("name"));
        under.setText(!on ? "Starting on the PC" : at.equals("home") ? service != null ? "Home, app" : f == null ? "On the TV" : "Home, " + about(f)
                : busy ? at.equals("film") ? "Starting" : "Opening" : plays ? "Playing on the TV" : open ? "Paused" : "On the TV");
        play.setImageResource(plays ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(plays ? "Pause" : "Play");
        long dur = f == null ? 0 : f.optLong("dur");
        line.setVisibility(film != null && (open || dur > 0 && f.optLong("at") > 0) ? View.VISIBLE : View.INVISIBLE);
        if (dur > 0) line.line(f.optLong("at") / (float) dur);
        tick();
        // A film has no use for the pointer, and a PC whose magic remote is off gives none.
        if ((open || !on) && !slideHidden()) pointer(false);
        tint();
    }

    private void tint() {
        boolean use = Boolean.TRUE.equals(app.hasRemote()) && !open;
        pointer.setImageTintList(ColorStateList.valueOf(!slideHidden() ? Ui.ON_LIGHT : use ? Ui.INK : Ui.FAINT));
    }

    /** How far the film is that plays now. */
    void tick() {
        JSONObject p = open ? app.playing(film) : null;
        if (p != null && p.optLong("dur") > 0) line.line(app.position(p) / (float) p.optLong("dur"));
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
