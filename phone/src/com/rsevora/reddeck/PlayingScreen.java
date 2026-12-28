package com.rsevora.reddeck;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * What plays now: its picture, and every control within reach of a thumb. A film or a wide picture fills the upper part
 * of the screen, a cover floats there.
 */
final class PlayingScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final LinearLayout body, tools;
    private final Dock dock;
    private final View left;
    private final FrameLayout empty;
    private final Cover cover;
    /** Only upright; sideways the cover has the height of the screen anyway. */
    private final Fade large;
    private int above;
    private final TextView title, by, now, length, hint, bubble;
    private final View times;
    private final Slide seek, volume;
    private final ImageView play, prev, next, back, skip, subs, audio, full;
    private final Drawable note;
    private long volumeAt;
    /** The loudest this player can be: 100, or 200 with VLC. */
    private int most = 100;

    PlayingScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        note = app.getDrawable(R.drawable.ic_note).mutate();
        // Upright everything is one column; sideways the cover stands left, the controls right of it.
        LinearLayout all = wide ? ui.row() : ui.column();
        view = new FrameLayout(app);
        view.setClipChildren(false);
        large = wide ? null : new Fade(app, false);
        if (large != null) view.addView(large, new FrameLayout.LayoutParams(-1, ui.dp(400), Gravity.TOP));
        view.addView(all, Ui.fill());
        all.setPadding(ui.dp(wide ? 8 : 28), ui.dp(wide ? 16 : 8), ui.dp(28), ui.dp(wide ? 16 : 8));
        LinearLayout left = wide ? ui.column() : all, right = wide ? ui.column() : all;
        this.left = wide ? left : null;
        if (wide) {
            all.addView(left, new LinearLayout.LayoutParams(0, -1, 42));
            right.setGravity(Gravity.CENTER_VERTICAL);
            all.addView(right, ui.margins(new LinearLayout.LayoutParams(0, -1, 58), 28, 0, 0, 0));
        }
        dock = new Dock(ui, (id, longer) -> app.choose(id));

        body = ui.column();
        body.setGravity(Gravity.CENTER_VERTICAL);
        cover = new Cover(app, ui.dp(28), true);
        left.addView(cover, ui.margins(new LinearLayout.LayoutParams(-1, 0, 1), 0, 0, 0, wide ? 12 : 4));
        right.addView(body, new LinearLayout.LayoutParams(-1, -2));
        cover.setOnTouchListener(new Swipe());
        cover.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> v.post(this::fit));
        cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        title = ui.text("", wide ? 24 : 26, Ui.INK, ui.strong, wide ? 1 : 2);
        by = ui.text("", 16, Ui.SOFT, ui.normal, 1);
        body.addView(title, ui.margins(ui.box(-1, -2), 0, 8, 0, 6));
        body.addView(by);

        LinearLayout t = ui.column();
        times = t;
        now = ui.text("", 13, Ui.SOFT, ui.medium, 1);
        length = ui.text("", 13, Ui.SOFT, ui.medium, 1);
        seek = new Slide(ui, false, "Position", new Slide.Moved() {
            @Override
            public void to(float part, boolean done) {
                JSONObject p = app.current();
                if (p == null) return;
                long to = (long) (part * p.optLong("dur"));
                now.setText(Ui.clock(to));
                bubble.setText(Ui.clock(to));
                bubble(!done, part);
                if (done) app.seek(to);
            }

            @Override
            public void back(float part) {
                bubble(false, part);
            }
        });
        t.addView(seek, ui.box(-1, 40));
        LinearLayout line = ui.row();
        line.addView(now, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(length);
        t.addView(line);
        body.addView(t, ui.margins(ui.box(-1, -2), 0, 10, 0, 0));
        bubble = ui.text("", 22, Ui.ON_LIGHT, ui.strong, 1);
        bubble.setGravity(Gravity.CENTER);
        bubble.setBackground(ui.round(Ui.INK, 22));
        bubble.setVisibility(View.INVISIBLE);
        // Stands above the line without taking room from the rest.
        t.addView(bubble, 0, ui.margins(ui.box(112, 44), 0, -52, 0, 8));
        t.setClipChildren(false);
        body.setClipChildren(false);
        ((ViewGroup) body.getParent()).setClipChildren(false);

        LinearLayout moves = ui.row();
        prev = ui.button(R.drawable.ic_prev, "Previous", 48, 30, 0, Ui.INK, v -> app.act("prev", null));
        back = ui.button(R.drawable.ic_back10, "Back 10 seconds", 56, 36, 0, Ui.INK, v -> app.skip(-10000));
        play = ui.button(R.drawable.ic_play, "Play", 84, 42, Ui.RED, Ui.ON_LIGHT, v -> app.toggle());
        skip = ui.button(R.drawable.ic_skip10, "Forward 10 seconds", 56, 36, 0, Ui.INK, v -> app.skip(10000));
        next = ui.button(R.drawable.ic_next, "Next", 48, 30, 0, Ui.INK, v -> app.act("next", null));
        View[] order = {prev, back, play, skip, next};
        float[] size = {48, 56, 84, 56, 48};
        for (int i = 0; i < 5; i++) {
            if (i > 0) moves.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1));
            moves.addView(order[i], ui.box(size[i], size[i]));
        }
        body.addView(moves, ui.margins(ui.box(-1, -2), 0, wide ? 8 : 12, 0, wide ? 12 : 16));

        tools = ui.row();
        volume = new Slide(ui, true, "Volume", new Slide.Moved() {
            @Override
            public void to(float part, boolean done) {
                // A few times a second is smooth to the ear and light on the network.
                if (!done && SystemClock.elapsedRealtime() - volumeAt < 60) return;
                volumeAt = SystemClock.elapsedRealtime();
                app.volume(Math.round(part * most));
            }

            @Override
            public void back(float part) {
                to(part, true); // it was heard already, so it has to be put back
            }
        });
        tools.addView(volume, new LinearLayout.LayoutParams(0, ui.dp(54), 1));
        subs = tool(R.drawable.ic_subs, "Subtitles", v -> pick("subs", "Subtitles", true));
        audio = tool(R.drawable.ic_note, "Audio track", v -> pick("audio", "Audio track", false));
        full = tool(R.drawable.ic_full, "Full screen", v -> app.act("full", null));
        body.addView(tools, ui.margins(ui.box(-1, 54), 0, 0, 0, wide ? 0 : 12));
        hint = ui.text("Position and subtitles work after VLC is closed and opened once.", 13, Ui.SOFT, ui.normal, 2);
        hint.setGravity(Gravity.CENTER);
        body.addView(hint, ui.margins(ui.box(-1, -2), 0, wide ? 8 : 0, 0, 12));

        empty = new FrameLayout(app);
        right.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        left.addView(dock, ui.box(-1, Dock.HEIGHT));
        LinearLayout quiet = ui.column();
        quiet.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(R.drawable.ic_wave);
        i.setAlpha(.5f);
        quiet.addView(i, ui.box(72, 72));
        TextView q = ui.text("It is quiet on the PC", 20, Ui.INK, ui.medium, 1);
        quiet.addView(q, ui.margins(ui.box(-2, -2), 0, 16, 0, 0));
        empty.addView(quiet, Ui.fill());
    }

    /** How far the clock's bar reaches down; the large picture begins behind it. */
    void above(int n) {
        if (above == n) return;
        above = n;
        fit();
    }

    private void fit() {
        if (large == null || cover.getHeight() == 0) return;
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) large.getLayoutParams();
        int high = above + cover.getBottom() + ui.dp(44);
        if (p.height == high && p.topMargin == -above) return;
        p.height = high;
        p.topMargin = -above;
        large.setLayoutParams(p);
    }

    /** A cover is square; what is wide, and every film, may fill the width. */
    private boolean fills(JSONObject p, Bitmap art) {
        return large != null && art != null && (!p.optString("film").isEmpty() || art.getWidth() >= 480 && art.getWidth() > art.getHeight() * 1.4f);
    }

    private void bubble(boolean on, float part) {
        bubble.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        float w = seek.getWidth(), x = part * w - bubble.getWidth() / 2f;
        bubble.setTranslationX(Math.max(0, Math.min(w - bubble.getWidth(), x)));
    }

    /** A tap plays or pauses; a sideways drag takes the cover along and goes to the next player. */
    private final class Swipe implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(app).getScaledTouchSlop();
        private VelocityTracker speed;
        private float x, y;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            ui.draggedAt = SystemClock.elapsedRealtime();
            // Counted on the screen, because the cover itself moves.
            float dx = e.getRawX() - x, dy = e.getRawY() - y;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getRawX();
                    y = e.getRawY();
                    moved = false;
                    speed = VelocityTracker.obtain();
                    v.animate().cancel();
                    if (large != null) large.animate().cancel();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!moved && Math.hypot(dx, dy) > slop) moved = true;
                    if (moved) {
                        // Alone there is nothing to go to, and it only gives a little.
                        move(v, app.alone() ? dx * .12f : dx, app.alone() ? 1 : 1 - Math.min(.6f, Math.abs(dx) / v.getWidth()));
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    speed.computeCurrentVelocity(1000);
                    float fast = speed.getXVelocity();
                    boolean far = Math.abs(dx) > v.getWidth() * .3f || Math.abs(fast) > ui.dp(700) && fast * dx > 0 && Math.abs(dx) > ui.dp(24);
                    if (!moved) play.performClick();
                    else if (far && Math.abs(dx) > Math.abs(dy) && !app.alone()) {
                        app.step(dx < 0 ? 1 : -1);
                        move(v, dx < 0 ? v.getWidth() / 2f : -v.getWidth() / 2f, 0);
                    }
                    end(v);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    end(v);
                    return true;
                default:
                    return true;
            }
            MotionEvent raw = MotionEvent.obtain(e);
            raw.offsetLocation(e.getRawX() - e.getX(), 0);
            speed.addMovement(raw);
            raw.recycle();
            return true;
        }

        private void move(View v, float x, float alpha) {
            for (View o : new View[] {v, large}) {
                if (o == null) continue;
                o.setTranslationX(x);
                o.setAlpha(alpha);
            }
        }

        private void end(View v) {
            speed.recycle();
            for (View o : new View[] {v, large}) {
                if (o != null) o.animate().translationX(0).alpha(1).setDuration(240).setInterpolator(new android.view.animation.DecelerateInterpolator(2));
            }
        }
    }

    private ImageView tool(int icon, String name, View.OnClickListener c) {
        ImageView b = ui.button(icon, name, 54, 24, Ui.GLASS, Ui.INK, c);
        tools.addView(b, ui.margins(ui.box(54, 54), 8, 0, 0, 0));
        return b;
    }

    void update(List<JSONObject> all, JSONObject p) {
        showPlayers(all, p);
        Ui.show(empty, p == null);
        Ui.show(body, p != null);
        Ui.show(cover, p != null);
        Ui.show(dock, p != null);
        if (left != null) Ui.show(left, p != null);
        if (p == null) {
            if (large != null) Ui.show(large, false);
            return;
        }
        String id = p.optString("id");
        Bitmap art = app.art(p);
        int accent = Ui.accent(art);
        cover.set(art, app.icon(id), note);
        boolean fills = fills(p, art);
        cover.bare(fills);
        if (large != null) {
            Ui.show(large, fills);
            if (fills) large.set(art, 0);
        }
        String name = p.optString("title");
        text(title, name.isEmpty() ? p.optString("name") : name);
        text(by, p.optString("by"));
        Ui.show(by, !p.optString("by").isEmpty());
        boolean on = p.optBoolean("on"), can = p.optBoolean("seek");
        play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(on ? "Pause" : "Play");
        Ui.color(play, accent);
        Ui.show(times, can);
        Ui.show(back, can);
        Ui.show(skip, can);
        boolean before = p.optBoolean("prev"), after = p.optBoolean("next");
        // One alone keeps the other's place, so the play button stays in the middle.
        prev.setVisibility(before ? View.VISIBLE : after ? View.INVISIBLE : View.GONE);
        next.setVisibility(after ? View.VISIBLE : before ? View.INVISIBLE : View.GONE);
        Ui.show(subs, any(p, "subs"));
        Ui.show(audio, any(p, "audio"));
        Ui.show(full, !p.isNull("full"));
        full.setImageResource(p.optBoolean("full") ? R.drawable.ic_small : R.drawable.ic_full);
        Ui.show(volume, !p.isNull("vol"));
        Ui.show(hint, p.optBoolean("basic"));
        if (SystemClock.elapsedRealtime() - volumeAt > 1200) {
            most = p.optInt("most", 100);
            volume.mark(most > 100 ? 100f / most : 0);
            volume.set((float) p.optInt("vol") / most, Ui.INK);
        }
        time(p, accent);
    }

    private int lastAccent = Ui.RED;

    private void time(JSONObject p, int accent) {
        lastAccent = accent;
        if (seek.held() || p.optLong("dur") <= 0) return;
        long at = app.position(p);
        seek.set((float) at / p.optLong("dur"), accent);
        text(now, Ui.clock(at));
        text(length, Ui.clock(p.optLong("dur")));
    }

    void tick(JSONObject p) {
        if (p != null) time(p, lastAccent);
    }

    private static void text(TextView t, String s) {
        if (!s.contentEquals(t.getText())) t.setText(s);
    }

    private static boolean any(JSONObject p, String list) {
        return p.optJSONArray(list) != null && p.optJSONArray(list).length() > 0;
    }

    private void showPlayers(List<JSONObject> all, JSONObject chosen) {
        List<Dock.Item> l = new ArrayList<>();
        for (JSONObject p : all) {
            boolean on = p.optBoolean("on");
            l.add(new Dock.Item(p.optString("id"), p.optString("name"), app.icon(p.optString("id")), p == chosen, on ? 1 : 0, false));
        }
        dock.set(l);
    }

    private void pick(String action, String head, boolean off) {
        JSONObject p = app.current();
        JSONArray a = p == null ? null : p.optJSONArray(action);
        if (a == null) return;
        String id = p.optString("id");
        // VLC does not say which one is on; only a choice made here is known.
        int is = p.isNull(action + "On") ? Integer.MIN_VALUE : p.optInt(action + "On");
        Sheet s = new Sheet(ui, head, action.equals("subs") ? R.drawable.ic_subs : R.drawable.ic_note);
        if (off) s.line("Off", is == -1, () -> app.send(id, action, -1));
        for (int i = 0; i < a.length(); i++) {
            int n = a.optJSONArray(i).optInt(0);
            s.line(a.optJSONArray(i).optString(1), is == n, () -> app.send(id, action, n));
        }
        s.show();
    }
}
