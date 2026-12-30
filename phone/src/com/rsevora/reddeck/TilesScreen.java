package com.rsevora.reddeck;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The first screen: what plays now, TV mode, the magic remote and the lock, and below them the web pages and apps the user
 * chose. The PC goes to the one that is open already, or opens it.
 */
final class TilesScreen {
    final FrameLayout view;
    private final MainActivity app;
    private final Ui ui;
    private final boolean wide;
    private final int across;
    private final Now now;
    private final LinearLayout two, grid;
    private final TextView none;
    private JSONArray tiles = new JSONArray();
    /** Whether the PC lets this phone move its pointer; null from a PC that does not know of it. */
    private Boolean remote;
    private final Again again;
    /** The film that was left in the middle, or null. */
    private JSONObject film, plays;
    private String shape = "";

    TilesScreen(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        this.ui = ui;
        this.wide = wide;
        across = wide ? 3 : 4;
        view = new FrameLayout(app);
        now = new Now();
        two = ui.row();
        grid = ui.column();
        again = new Again();
        none = ui.text("Press \"Shortcuts\" in Red Deck on the PC to add pages and apps here", 17, Ui.SOFT, ui.normal, 3);
        ScrollView s = new ScrollView(app);
        s.setVerticalScrollBarEnabled(false);
        s.setClipToPadding(false);
        LinearLayout all = ui.column();
        s.addView(all);
        if (wide) {
            LinearLayout halves = ui.row();
            halves.setPadding(ui.dp(MainActivity.SIDE), 0, ui.dp(24), 0);
            LinearLayout left = ui.column();
            left.addView(now.view, new LinearLayout.LayoutParams(-1, 0, 1));
            left.addView(two, ui.margins(ui.box(-1, 92), 0, 12, 0, 0));
            halves.addView(left, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), 0, 16, 20, 16));
            s.setPadding(0, ui.dp(24), 0, ui.dp(16));
            halves.addView(s, new LinearLayout.LayoutParams(0, -1, 1));
            view.addView(halves, Ui.fill());
        } else {
            s.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(MainActivity.UNDER));
            all.addView(now.view, ui.margins(ui.box(-1, 262), 0, 0, 0, 14));
            all.addView(two, ui.margins(ui.box(-1, 96), 0, 0, 0, 24));
            view.addView(s, Ui.fill());
        }
        all.addView(grid);
        all.addView(none, ui.margins(ui.box(-1, -2), 8, 12, 8, 0));
        all.addView(again.view, ui.margins(ui.box(-1, 70), 0, 2, 0, 0));
        Ui.show(none, false);
    }

    void set(JSONObject m) {
        JSONArray a = m.optJSONArray("tiles");
        tiles = a == null ? new JSONArray() : a;
        remote = app.hasRemote();
        Ui.show(none, tiles.length() == 0);
        refresh();
    }

    /** What plays or was paused, and the film that can be gone on with. */
    void playing(JSONObject p, JSONObject last, boolean quiet) {
        plays = p;
        film = last;
        now.set(p);
        // With a player there, even a paused one, the large card is its own; the film gets a line below the shortcuts.
        boolean both = p != null && quiet && last != null && !last.optString("id").equals(p.optString("film"));
        again.set(both ? last : null);
        if (wide) return;
        // The line has to stand clear of the bar below, with two rows of shortcuts above it.
        int high = ui.dp(both ? 194 : 262);
        if (now.view.getLayoutParams().height == high) return;
        now.view.getLayoutParams().height = high;
        now.view.requestLayout();
    }

    /** Built again only when something in it changed. */
    void refresh() {
        StringBuilder s = new StringBuilder().append(remote).append(app.hasTv());
        for (int i = 0; i < tiles.length(); i++) {
            JSONObject t = tiles.optJSONObject(i);
            String id = t.optString("id");
            s.append(id).append(t.optBoolean("open")).append(app.appIcon(id) != null).append(app.answered(id)).append('|');
        }
        if (s.toString().equals(shape)) return;
        shape = s.toString();
        two.removeAllViews();
        if (app.hasTv() != null) two.addView(tv(app.hasTv()), ui.margins(new LinearLayout.LayoutParams(0, -1, 1), 0, 0, 12, 0));
        if (remote != null) two.addView(remote(), ui.margins(new LinearLayout.LayoutParams(0, -1, 1), 0, 0, 12, 0));
        two.addView(new Hold(), new LinearLayout.LayoutParams(0, -1, 1));
        grid.removeAllViews();
        for (int i = 0; i < tiles.length(); i += across) {
            LinearLayout row = ui.row();
            for (int k = 0; k < across; k++) {
                View v = i + k < tiles.length() ? tile(tiles.optJSONObject(i + k)) : new View(app);
                row.addView(v, new LinearLayout.LayoutParams(0, ui.dp(122), 1));
            }
            grid.addView(row, ui.margins(ui.box(-1, -2), 0, 0, 0, 4));
        }
    }

    /** A sign on top, its word below. */
    private void fill(LinearLayout l, int icon, String word, int sign, int color) {
        l.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(app);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(sign));
        l.addView(i, ui.box(28, 28));
        l.addView(ui.text(word, 16, color, ui.medium, 1), ui.margins(ui.box(-2, -2), 0, 8, 0, 0));
    }

    /** Its sign is red while the monitor is a TV. */
    private View tv(boolean on) {
        LinearLayout l = ui.column();
        ui.press(l, on ? Ui.GLASS_ON : Ui.GLASS, 26, on ? "TV mode, on" : "TV mode", v -> app.tv());
        fill(l, R.drawable.ic_tv, "TV", on ? Ui.RED : Ui.INK, Ui.INK);
        return l;
    }

    /** Fainter while the PC does not allow it. */
    private View remote() {
        LinearLayout l = ui.column();
        ui.press(l, Ui.GLASS, 26, "Magic remote", v -> app.remote());
        fill(l, R.drawable.ic_remote, "Remote", remote ? Ui.INK : Ui.FAINT, remote ? Ui.INK : Ui.SOFT);
        return l;
    }

    /** Locks the PC once it was held long enough to fill up, so a slip of the hand does nothing. */
    private final class Hold extends LinearLayout {
        private static final int LONG = 650;
        private final Paint p = new Paint();
        private final Path clip = new Path();
        private ValueAnimator fills;
        private float part;

        Hold() {
            super(app);
            setOrientation(VERTICAL);
            ui.press(this, Ui.GLASS, 26, "Lock the PC", v -> app.toast("Hold it to lock the PC", R.drawable.ic_lock));
            setTooltipText(null); // it would come up while the finger waits
            fill(this, R.drawable.ic_lock, "Lock", Ui.INK, Ui.INK);
            p.setColor(Ui.RED);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            clip.rewind();
            clip.addRoundRect(0, 0, w, h, ui.dp(26), ui.dp(26), Path.Direction.CW);
        }

        @Override
        protected void dispatchDraw(Canvas c) {
            if (part > 0) {
                c.save();
                c.clipPath(clip);
                c.drawRect(0, 0, getWidth() * part, getHeight(), p);
                c.restore();
            }
            super.dispatchDraw(c);
        }

        private void to(float t) {
            part = t;
            invalidate();
        }

        private void stop() {
            if (fills != null) fills.cancel();
            fills = null;
            to(0);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    stop();
                    fills = ValueAnimator.ofFloat(0, 1).setDuration(LONG);
                    fills.setInterpolator(new LinearInterpolator());
                    fills.addUpdateListener(a -> to((float) a.getAnimatedValue()));
                    fills.start();
                    postDelayed(done, LONG);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (e.getX() < 0 || e.getY() < 0 || e.getX() > getWidth() || e.getY() > getHeight()) leave();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    leave();
                    break;
                default:
                    break;
            }
            return super.onTouchEvent(e);
        }

        private void leave() {
            removeCallbacks(done);
            stop();
        }

        /** By the clock and not by the animation, which a phone may have switched off. */
        private final Runnable done = () -> {
            stop();
            setPressed(false);
            cancelLongPress();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            app.lock();
            // What is left of this touch is no tap.
            MotionEvent c = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0, 0, 0);
            super.onTouchEvent(c);
            c.recycle();
        };

        @Override
        protected void onDetachedFromWindow() {
            leave();
            super.onDetachedFromWindow();
        }
    }

    private View tile(JSONObject t) {
        String id = t.optString("id"), name = t.optString("name");
        boolean open = t.optBoolean("open");
        Bitmap b = app.appIcon(id);
        LinearLayout l = ui.column();
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(0, ui.dp(6), 0, 0);
        ui.press(l, 0, 24, open ? name + ", open" : name, v -> {
            app.toast(name, R.drawable.ic_pc);
            app.desk("tile", id);
        });
        FrameLayout box = new FrameLayout(app);
        box.setBackground(ui.round(Ui.GLASS, 24));
        ImageView i = new ImageView(app);
        i.setImageBitmap(b);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.CENTER);
        box.addView(i, p);
        if (b == null && app.answered(id)) box.addView(ui.letter(name, 22, 13), p);
        l.addView(box, ui.box(72, 72));
        TextView w = ui.text(name, 13, Ui.INK, ui.medium, 1);
        w.setGravity(Gravity.CENTER);
        l.addView(w, ui.margins(ui.box(-1, -2), 2, 9, 2, 0));
        View dash = new View(app);
        dash.setBackground(ui.round(open ? Ui.RED : 0, 2));
        l.addView(dash, ui.margins(ui.box(14, 4), 0, 6, 0, 0));
        return l;
    }

    /** One line to go on with the last film while something else is paused. */
    private final class Again {
        final LinearLayout view = ui.row();
        private final Cover cover = new Cover(app, ui.dp(12), false);
        private final TextView title = ui.text("", 16, Ui.INK, ui.strong, 1), under = ui.text("", 13, Ui.SOFT, ui.normal, 1);

        Again() {
            ui.press(view, Ui.GLASS, 24, "Continue the last film", v -> goOn());
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(ui.dp(12), 0, ui.dp(18), 0);
            view.addView(cover, ui.box(84, 47));
            LinearLayout words = ui.column();
            words.addView(title);
            words.addView(under, ui.margins(ui.box(-1, -2), 0, 3, 0, 0));
            view.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 14, 0, 12, 0));
            ImageView i = new ImageView(app);
            i.setImageResource(R.drawable.ic_play);
            i.setImageTintList(ColorStateList.valueOf(Ui.INK));
            view.addView(i, ui.box(28, 28));
            Ui.show(view, false);
        }

        void set(JSONObject f) {
            Ui.show(view, f != null);
            if (f == null) return;
            cover.set(app.picture(f.optString("id")), null, null);
            cover.seen(f.optLong("dur") > 0 ? (float) f.optLong("at") / f.optLong("dur") : -1, Ui.RED);
            title.setText(f.optString("title"));
            under.setText(FilmsScreen.left(f));
        }
    }

    private void goOn() {
        if (film != null) app.open(film.optString("id"), film.optLong("at"));
    }

    /** What plays now, with its picture; a tap goes to its page. When nothing does, the film that was left in the middle. */
    private final class Now {
        final FrameLayout view = new FrameLayout(app);
        private final Cover cover = new Cover(app, ui.dp(28), false), line = new Cover(app, 0, false);
        private final TextView title = ui.text("", 25, Ui.INK, ui.strong, 2), under = ui.text("", 15, 0xfff0e4df, ui.normal, 1);
        private final ImageView play;
        private final View shade = new View(app);
        private final LinearLayout words = ui.column(), quiet = ui.column();
        /** The player's own sign, where there is no picture. */
        private final ImageView sign = new ImageView(app);

        Now() {
            ui.press(view, Ui.GLASS, 28, "Playing now", v -> app.go(plays != null ? MainActivity.PLAYING : MainActivity.FILMS));
            view.addView(cover, Ui.fill());
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0, 0x400d090a, 0xf50d090a});
            g.setCornerRadius(ui.dp(28));
            shade.setBackground(g);
            view.addView(shade, Ui.fill());
            view.addView(sign, ui.margins(new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48)), 18, 18, 0, 0));
            LinearLayout row = ui.row();
            row.setGravity(Gravity.BOTTOM);
            LinearLayout text = ui.column();
            text.addView(title);
            text.addView(under, ui.margins(ui.box(-1, -2), 0, 5, 0, 0));
            row.addView(text, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 0, 0, 14, 0));
            play = ui.button(R.drawable.ic_play, "Play", 64, 32, Ui.RED, Ui.ON_LIGHT, v -> {
                if (plays != null) app.toggle();
                else goOn();
            });
            row.addView(play, ui.box(64, 64));
            words.addView(row);
            words.addView(line, ui.margins(ui.box(-1, 4), 0, 14, 0, 0));
            view.addView(words, ui.margins(new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM), 20, 0, 20, 20));
            quiet.setGravity(Gravity.CENTER);
            ImageView i = new ImageView(app);
            i.setImageResource(R.drawable.ic_wave);
            i.setAlpha(.5f);
            quiet.addView(i, ui.box(44, 44));
            quiet.addView(ui.text("It is quiet on the PC", 16, Ui.SOFT, ui.medium, 1), ui.margins(ui.box(-2, -2), 0, 10, 0, 0));
            view.addView(quiet, Ui.fill());
            Ui.show(view, wide);
            Ui.show(words, false);
        }

        void set(JSONObject p) {
            // Upright the rest moves up when there is nothing at all; sideways the place stays.
            boolean any = p != null || film != null;
            Ui.show(view, wide || any);
            Ui.show(words, any);
            Ui.show(quiet, !any);
            Ui.show(sign, p != null);
            view.setClickable(any);
            view.setContentDescription(p != null ? "Playing now" : any ? "Last film" : null);
            if (p == null && any) {
                Bitmap b = app.picture(film.optString("id"));
                Ui.show(cover, b != null);
                Ui.show(shade, b != null);
                cover.set(b, null, null);
                title.setText(film.optString("title"));
                under.setText(FilmsScreen.left(film));
                Ui.show(line, film.optLong("dur") > 0);
                line.line((float) film.optLong("at") / Math.max(1, film.optLong("dur")));
                play.setImageResource(R.drawable.ic_play);
                play.setContentDescription("Continue the last film");
                return;
            }
            if (p == null) {
                Ui.show(cover, false);
                Ui.show(shade, false);
                return;
            }
            Bitmap art = app.art(p), icon = app.icon(p.optString("id"));
            Ui.show(cover, art != null);
            Ui.show(shade, art != null);
            cover.set(art, null, null);
            sign.setImageBitmap(art == null ? icon : null);
            String name = p.optString("title");
            title.setText(name.isEmpty() ? p.optString("name") : name);
            boolean on = p.optBoolean("on");
            play.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
            play.setContentDescription(on ? "Pause" : "Play");
            tick(p);
        }

        void tick(JSONObject p) {
            long dur = p.optLong("dur"), at = app.position(p);
            boolean film = !p.optString("film").isEmpty(), known = p.optBoolean("seek") && dur > 0;
            String by = p.optString("by"), s = known && (film || by.isEmpty()) ? Ui.minutes(dur - at) + " left" : by.isEmpty() ? p.optString("name") : by;
            if (!s.contentEquals(under.getText())) under.setText(s);
            Ui.show(line, known);
            if (known) line.line((float) at / dur);
        }
    }

    void tick(JSONObject p) {
        if (p != null) now.tick(p);
    }
}
