package com.rsevora.reddeck;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Holds what the PC said last, and shows pairing, connecting or one of the screens. */
public final class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private Ui ui;
    private Safe safe;
    private Link link;
    private Link.Pc pc;

    private Backdrop backdrop;
    private FrameLayout root, page;
    private PlayingScreen playing;
    private FilmsScreen films;
    private DeskScreen desk;
    private TilesScreen tiles;
    private RemoteScreen remote;
    private TvScreen tv;
    private LinearLayout nav;
    private View foot;
    private final ImageView[] tabs = new ImageView[SCREENS];
    private TextView ways, hint;
    private View waiting, retry;
    /** The PC did not answer in any way. */
    private boolean away;
    private String note;
    private ScanView scan;
    static final int TILES = 0, PLAYING = 1;
    static final int FILMS = 3;
    private static final int DESK = 2, SCREENS = 4;
    /** The room the floating bar takes: from below when upright, from the left when sideways. */
    static final int UNDER = 100, SIDE = 92;
    /** Reached from the shortcuts and from what plays, so it has no button of its own along the edge. */
    static final int REMOTE = 4, TV = 5;
    private int screen = TILES, remoteFrom = TILES, tvFrom = TILES;

    private List<JSONObject> players = new ArrayList<>();
    private final Map<String, Bitmap> covers = new HashMap<>(), icons = new HashMap<>();
    /** Film pictures, as many as fit in a quarter of the app's memory; the others are read again from the phone. */
    private final android.util.LruCache<String, Bitmap> pictures = new android.util.LruCache<>((int) (Runtime.getRuntime().maxMemory() / 4096)) {
        @Override
        protected int sizeOf(String id, Bitmap b) {
            return b.getByteCount() / 1024;
        }

        @Override
        protected void entryRemoved(boolean full, String id, Bitmap b, Bitmap next) {
            if (next == null) asked.remove(id);
        }
    };
    /** Small pictures of open windows. Only kept here, and gone when the app is left. */
    private final Map<String, Bitmap> shots = new HashMap<>();
    /** Pictures asked for already, from this phone's memory card or from the PC. */
    private final Set<String> asked = new HashSet<>();
    private final Map<String, String> tried = new LinkedHashMap<>();
    private long stateAt;
    private boolean connected, wide, held;
    /** While a finger is down nothing is moved under it; what comes from the PC waits until it is up. */
    private boolean touching, waits;
    /** What the PC said last about films and apps; shown again after the phone is turned. */
    private JSONObject lastFilms, lastDesk, lastTv;
    /** The film that was left in the middle, or null. */
    private JSONObject begun;
    private String chosen;
    private boolean byHand;

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            // On a charger it is a deck and stays lit; on battery the phone sleeps as usual.
            if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) {
                if (!plugged) {
                    plugged = true;
                    touched();
                }
            } else {
                plugged = false;
                rest(false);
                touched();
            }
            lit();
        }
    };

    /** Whether the app can be seen. */
    private boolean seen;
    /** Pressed on the lock screen while the link was away; done if it is back soon. */
    private Runnable later;
    private long laterAt;
    /** How long what is paused stays on the lock screen, and how long a PC that went away is waited for there. */
    private static final int PAUSED = 10 * 60_000, GONE = 2 * 60_000, OVER = 15_000;
    private boolean ends, wanted;
    private final Runnable end = this::over;

    /** How long nobody touches a phone on its charger before it goes dark. */
    static int restAfter = 90_000;
    private Rest rest;
    /** woken: the finger that woke it is still down. */
    private boolean plugged, woken;
    private final Runnable sleep = () -> rest(true);

    private int looked;
    private long backAt;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            main.postDelayed(this, 500);
            if (rest != null) return; // it looks after itself
            if (screen == PLAYING && playing != null) playing.tick(current());
            if (screen == TILES && tiles != null) tiles.tick(current());
            if (screen == TV && tv != null) tv.tick();
            if (screen == DESK && desk != null) desk.look();
            if ((screen == DESK || screen == TILES) && link != null && ++looked % (screen == DESK ? 5 : 10) == 0) link.desk(desk.tag());
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        safe = new Safe(this);
        root = new FrameLayout(this);
        backdrop = new Backdrop(this);
        root.addView(backdrop, Ui.fill());
        page = new FrameLayout(this);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        root.addView(page, Ui.fill());
        bars();
        // The ground reaches behind the system's bars, the content does not.
        page.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(), i.getSystemWindowInsetTop(), i.getSystemWindowInsetRight(), i.getSystemWindowInsetBottom());
            main.post(this::refresh); // the large pictures reach up behind the clock
            return i;
        });
        setContentView(root);
        pc = safe.load();
        if (pc == null) showStart(null);
        else showDeck();
    }

    @Override
    protected void onStart() {
        super.onStart();
        seen = true;
        registerReceiver(power, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        touched();
        ends(-1);
        OnAir.awake(false);
        if (pc == null) return;
        if (link == null || !connected) connect();
        else { // it was kept for the lock screen
            main.post(tick);
            link.films();
            link.desk("");
            refresh();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        seen = false;
        touching = false;
        rest(false);
        main.removeCallbacks(sleep);
        if (remote != null) remote.shown(false);
        if (tv != null) tv.aim(false);
        unregisterReceiver(power);
        awake(false);
        main.removeCallbacks(tick);
        if (scan != null) showStart(null);
        // What plays stays within reach from the lock screen; else nothing is left running.
        if (connected && !isFinishing() && OnAir.here() && air() != null) {
            forget();
            OnAir.awake(true);
            onAir();
        } else over();
    }

    private void over() {
        ends(-1);
        later = null;
        OnAir.end();
        if (!seen) disconnect();
    }

    /** Ends what is kept for the lock screen after this time; less than 0: not at all. Once it runs it is not put off. */
    private void ends(int ms) {
        if (ms < 0) main.removeCallbacks(end);
        else if (!ends) main.postDelayed(end, ms);
        ends = ms >= 0;
    }

    /** The player on the lock screen: the film on the TV, else what is chosen here. */
    private JSONObject air() {
        JSONObject f = tv == null ? null : tv.film();
        return f != null ? f : current();
    }

    /** Shows on the lock screen what plays. It comes when something plays while the app is seen, and stays while it is paused. */
    private void onAir() {
        JSONObject p = connected ? air() : null;
        ends(!connected ? GONE : seen || p != null && p.optBoolean("on") ? -1 : p == null ? OVER : PAUSED);
        if (p == null) {
            if (seen && connected) OnAir.end();
            return;
        }
        if (!OnAir.here() && !(seen && p.optBoolean("on"))) return;
        OnAir.Show s = new OnAir.Show();
        s.title = p.optString("title").isEmpty() ? p.optString("name") : p.optString("title");
        s.by = p.optString("by").isEmpty() ? "Red Deck, on " + (tv != null && tv.film() != null ? "the TV" : "the PC") : p.optString("by");
        s.on = p.optBoolean("on");
        s.dur = p.optLong("dur");
        s.at = position(p);
        s.skips = p.optBoolean("seek") && s.dur > 0;
        if (!p.isNull("vol")) s.vol = p.optInt("vol");
        s.most = p.optInt("most", 100);
        s.art = art(p);
        OnAir.show(this, s, new OnAir.Controls() {
            /** The player as it is by now; the one shown may have been closed since. */
            private void with(java.util.function.Consumer<JSONObject> what) {
                Runnable r = () -> {
                    JSONObject q = air();
                    if (q != null) what.accept(q);
                };
                if (connected) r.run();
                else {
                    later = r;
                    laterAt = SystemClock.elapsedRealtime();
                }
            }

            @Override
            public void toggle(boolean on) {
                with(q -> {
                    if (q.optBoolean("on") != on) MainActivity.this.toggle(q);
                });
            }

            @Override
            public void skip(int ms) {
                with(q -> {
                    MainActivity.this.skip(q, ms);
                    refresh();
                });
            }

            @Override
            public void seek(long at) {
                with(q -> {
                    MainActivity.this.seek(q, at);
                    refresh();
                });
            }

            @Override
            public void volume(int n) {
                with(q -> MainActivity.this.volume(q, n));
            }
        });
    }

    // ---- the dark screen of a phone on its charger ----

    /** Somebody is here. */
    void touched() {
        main.removeCallbacks(sleep);
        if (plugged && seen) main.postDelayed(sleep, restAfter);
    }

    /** When the phone was last pointed with, which needs no finger. Its screen stays on for a while then. */
    private long pointedAt;
    private static final int POINTED = 60_000;
    private final Runnable lit = this::lit;

    void pointed() {
        long now = SystemClock.elapsedRealtime();
        if (pointedAt != 0 && now - pointedAt < 1000) return;
        pointedAt = now;
        touched();
        lit();
        main.removeCallbacks(lit);
        main.postDelayed(lit, POINTED + 100);
    }

    private void lit() {
        boolean on = plugged || pointedAt != 0 && SystemClock.elapsedRealtime() - pointedAt < POINTED;
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void rest(boolean on) {
        if (on == (rest != null)) return;
        if (on) {
            if (touching || playing == null || !seen || !hasWindowFocus()) { // held, being paired, or something lies on top
                touched();
                return;
            }
            rest = new Rest(ui);
            root.addView(rest, Ui.fill());
            rest();
        } else {
            root.removeView(rest);
            rest = null;
            main.removeCallbacks(dark);
        }
        // Nothing below it is drawn meanwhile, and no sensor runs.
        page.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        backdrop.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        WindowManager.LayoutParams a = getWindow().getAttributes();
        a.screenBrightness = on ? .01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(a);
        bars();
        refresh();
        if (on) main.post(dark);
    }

    /** Also while there is no link, when nothing else ticks. */
    private final Runnable dark = new Runnable() {
        @Override
        public void run() {
            rest();
            main.postDelayed(this, 5000);
        }
    };

    private void rest() {
        if (rest == null) return;
        JSONObject p = connected ? air() : null;
        if (p == null) {
            rest.set(null, "", -1);
            return;
        }
        long dur = p.optLong("dur"), at = position(p);
        boolean known = p.optBoolean("seek") && dur > 0;
        rest.set(p.optString("title").isEmpty() ? p.optString("name") : p.optString("title"), !p.optBoolean("on") ? "Paused" : known ? Ui.minutes(dur - at) + " left" : p.optString("by"), known ? (float) at / dur : -1);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        over();
        main.removeCallbacksAndMessages(null);
        disk.shutdown();
    }

    // ---- link ----

    private void connect() {
        disconnect();
        tried.clear();
        away = false;
        refresh();
        Link[] me = new Link[1];
        me[0] = link = new Link(pc, Build.MODEL, new Link.Listener() {
            private void ui(Runnable r) {
                main.post(() -> {
                    if (link == me[0]) r.run(); // an old link has nothing more to say
                });
            }

            @Override
            public void connected(Link.Pc p) {
                boolean kept = safe.save(p);
                ui(() -> {
                    connected = true;
                    asked.clear();
                    link.films();
                    link.desk("");
                    refresh();
                    main.removeCallbacks(tick);
                    if (seen) main.post(tick);
                    if (later != null && SystemClock.elapsedRealtime() - laterAt < 10_000) wanted = true;
                    if (!kept) toast("This phone could not save the pairing", R.drawable.ic_warn);
                });
            }

            @Override
            public void message(JSONObject m) {
                // Pictures are unpacked here, away from the screen's thread.
                Bitmap b = null;
                String t = m.optString("t");
                byte[] data = m.isNull("data") ? null : bytes(m.optString("data"));
                if (data != null && t.equals("icon")) b = icon(data, m.optInt("size"));
                else if (data != null) b = picture(data, t.equals("pic") || t.equals("shot"));
                if (b != null && t.equals("pic")) keep(m.optString("id"), data);
                Bitmap picture = b;
                ui(() -> take(m, picture));
            }

            @Override
            public void lost() {
                ui(() -> {
                    connected = away = false;
                    main.removeCallbacks(tick);
                    refresh();
                });
            }

            @Override
            public void trying(String way) {
                ui(() -> way(way, "trying"));
            }

            @Override
            public void failed(String way, String why) {
                ui(() -> way(way, why));
            }

            @Override
            public void away() {
                ui(() -> {
                    away = true;
                    refresh();
                });
            }

            @Override
            public void refused(String why) {
                ui(() -> {
                    disconnect();
                    safe.clear();
                    pc = null;
                    showStart(why.equals("code") ? "That code was used or too old. Press \"Pair a phone\" on the PC again."
                            : why.equals("full") ? "The PC already knows four phones. Press \"Forget phones\" there first."
                            : "The PC does not know this phone any more. Pair it again.");
                });
            }
        });
        link.start();
    }

    private void disconnect() {
        if (link != null) link.stop();
        link = null;
        connected = false;
        forget();
    }

    private void way(String way, String how) {
        tried.remove(way);
        tried.put(way, how);
        while (tried.size() > 3) tried.remove(tried.keySet().iterator().next());
        refresh();
    }

    private void take(JSONObject m, Bitmap b) {
        String id = m.optString("id");
        switch (m.optString("t")) {
            case "state":
                JSONArray a = m.optJSONArray("players");
                boolean film = film();
                players = new ArrayList<>();
                for (int i = 0; a != null && i < a.length(); i++) players.add(a.optJSONObject(i));
                stateAt = SystemClock.elapsedRealtime();
                if (wanted) main.post(() -> { // now it is known what plays
                    if (later != null && connected) later.run();
                    later = null;
                });
                wanted = false;
                // VLC writes down where it was when it closes, a moment after it is gone from the list.
                if (film && !film()) main.postDelayed(() -> {
                    if (connected && link != null) link.films();
                }, 2500);
                break;
            case "art":
                covers.put(id, b);
                break;
            case "icon":
                // The same message for a player and for an app; their ids never meet.
                icons.put(id, b);
                if (desk != null) {
                    desk.refresh();
                    tiles.refresh();
                }
                break;
            case "desk":
                lastDesk = m;
                if (touching) waits = true;
                else setDesk();
                return;
            case "shot":
                if (b == null || screen != DESK) shots.remove(id);
                else shots.put(id, b);
                if (desk != null) desk.look();
                return;
            case "note":
                toast(m.optString("s"), R.drawable.ic_warn);
                return;
            case "pic":
                if (b != null) pictures.put(id, b);
                if (films != null) films.refresh();
                break;
            case "tv":
                lastTv = m;
                tiles.refresh();
                if (!m.optBoolean("on")) {
                    if (screen == TV) leaveTv();
                }
                break;
            case "films":
                lastFilms = m;
                begun = new Shelves(m.optJSONArray("list")).last();
                tidy(m.optJSONArray("list"));
                if (touching) waits = true;
                else if (films != null) films.set(m);
                break;
            default:
                return;
        }
        refresh();
    }

    private static byte[] bytes(String s) {
        try {
            return Base64.getDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Bitmap picture(byte[] b, boolean film) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        o.inJustDecodeBounds = false;
        o.inSampleSize = 1;
        o.inPreferredConfig = film ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888; // films are many
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 1400) o.inSampleSize *= 2;
        Bitmap p = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (film && p != null) Eye.keep(p, Eye.read(b));
        return p;
    }

    private static Bitmap icon(byte[] b, int size) {
        if (size < 1 || size > 256 || b.length != size * size * 4) return null;
        for (int i = 0; i < b.length; i += 4) { // Windows keeps blue first, Android red
            byte x = b[i];
            b[i] = b[i + 2];
            b[i + 2] = x;
        }
        Bitmap m = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        m.copyPixelsFromBuffer(ByteBuffer.wrap(b));
        return m;
    }

    private File file(String id) {
        return new File(getCacheDir(), "film-" + id.replaceAll("[^A-Za-z0-9_-]", "") + ".jpg");
    }

    /** Films that are still being downloaded. */
    private final Set<String> coming = new HashSet<>();

    /** Forgets the pictures of films that are gone. */
    private void tidy(JSONArray list) {
        if (list == null || list.length() == 0) return;
        Set<String> stay = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject f = list.optJSONObject(i);
            String id = f.optString("id");
            stay.add(file(id).getName());
            if (f.optBoolean("part")) coming.add(id);
            else if (coming.remove(id)) asked.remove(id); // complete now, so there can be a picture
        }
        disk.execute(() -> {
            File[] all = getCacheDir().listFiles((d, n) -> n.startsWith("film-") && !stay.contains(n));
            if (all != null) for (File f : all) f.delete();
        });
    }

    private void keep(String id, byte[] data) {
        try {
            Files.write(file(id).toPath(), data);
        } catch (IOException e) {
            // Only a copy; the PC still has it.
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (rest != null || woken) {
            // The touch that wakes it is for nothing else.
            woken = a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL;
            rest(false);
            touched();
            return true;
        }
        touched();
        if (a == MotionEvent.ACTION_DOWN) touching = true;
        boolean r = super.dispatchTouchEvent(e);
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            main.post(() -> { // after the tap itself, which is posted too
                touching = false;
                if (!waits) return;
                waits = false;
                if (films != null && lastFilms != null) films.set(lastFilms);
                setDesk();
                refresh();
            });
        }
        return r;
    }

    private void setDesk() {
        if (desk == null || lastDesk == null) return;
        desk.set(lastDesk);
        tiles.set(lastDesk);
        if (screen == REMOTE && !lastDesk.optBoolean("remote")) {
            leaveRemote();
            toast("Magic remote was switched off on the PC", R.drawable.ic_warn);
        }
    }

    /** Whether the PC lets this phone move its pointer; null from a PC that does not know of it. */
    Boolean hasRemote() {
        return lastDesk != null && lastDesk.has("remote") ? (Boolean) lastDesk.optBoolean("remote") : null;
    }

    /** On the TV it is one of the ways of the TV's own remote. */
    void remote() {
        if (!mayPoint()) return;
        if (Boolean.TRUE.equals(hasTv())) {
            tv.way(TvScreen.POINT);
            go(TV);
        } else go(REMOTE);
    }

    /** Whether the pointer can be moved; says what to do if not. */
    boolean mayPoint() {
        if (Boolean.TRUE.equals(hasRemote())) return true;
        if (link != null) link.desk(desk.tag()); // it may have been switched on just now
        toast("First switch it on in Red Deck on the PC", R.drawable.ic_warn);
        return false;
    }

    /** What the PC's list says of a film, or null. */
    JSONObject film(String id) {
        JSONArray a = lastFilms == null ? null : lastFilms.optJSONArray("list");
        for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i).optString("id").equals(id)) return a.optJSONObject(i);
        return null;
    }

    /** The player that has this film open, or null. */
    JSONObject playing(String film) {
        for (JSONObject p : players) if (p.optString("film").equals(film)) return p;
        return null;
    }

    private android.net.wifi.WifiManager.WifiLock[] locks;

    /** While the phone is a remote its Wi-Fi does not rest between two presses. */
    private void awake(boolean on) {
        if (on == (locks != null)) return;
        if (on) {
            android.net.wifi.WifiManager w = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int most = android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            int[] ways = Build.VERSION.SDK_INT >= 29 ? new int[] {most, android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY} : new int[] {most};
            locks = new android.net.wifi.WifiManager.WifiLock[ways.length];
            for (int i = 0; i < ways.length; i++) {
                locks[i] = w.createWifiLock(ways[i], "Red Deck remote");
                locks[i].setReferenceCounted(false);
                locks[i].acquire();
            }
        } else {
            for (android.net.wifi.WifiManager.WifiLock l : locks) l.release();
            locks = null;
        }
    }

    /** Whether TV mode fills the monitor; null from a PC that does not know of it. */
    Boolean hasTv() {
        return lastTv == null ? null : (Boolean) lastTv.optBoolean("on");
    }

    void tv() {
        if (link == null) return;
        if (!lastTv.optBoolean("on")) link.tv("open");
        go(TV);
    }

    void tv(String key) {
        if (link != null) link.tv(key);
    }

    void loud(int n) {
        if (link != null) link.loud(n);
    }

    /** A phone that is waved about must not turn its screen, and its sensors only run while they are used. */
    void pointing() {
        if (tv == null) return; // still being made
        boolean on = connected && screen == TV && tv.points(), still = on || screen == REMOTE;
        tv.aim(on && seen && rest == null);
        if (still == held) return;
        held = still;
        setRequestedOrientation(still ? ActivityInfo.SCREEN_ORIENTATION_LOCKED : ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
    }

    void type(long box, String s) {
        touched(); // the keyboard is not a part of the app, so its touches do not come by here
        if (link != null) link.type(box, s);
    }

    void enter(long box) {
        if (link != null) link.enter(box);
    }

    /** Whether the TV's remote is what this phone shows. */
    boolean onTv() {
        return connected && screen == TV;
    }

    Ui ui() {
        return ui;
    }

    /** Only the phone leaves it; the TV stays as it is. */
    void leaveTv() {
        go(tvFrom);
    }

    void leaveRemote() {
        go(remoteFrom);
    }

    /** Whether a film from the library is open on the PC. */
    private boolean film() {
        for (JSONObject p : players) if (!p.optString("film").isEmpty()) return true;
        return false;
    }

    private boolean quiet() {
        for (JSONObject p : players) if (p.optBoolean("on")) return false;
        return true;
    }

    // ---- what the screens ask ----

    boolean alone() {
        return players.size() < 2;
    }

    JSONObject current() {
        for (JSONObject p : players) if (p.optString("id").equals(chosen)) return p;
        return null;
    }

    Bitmap icon(String id) {
        return icons.get(id);
    }

    /** An app's icon, or null while it is on its way. */
    Bitmap appIcon(String id) {
        Bitmap b = icons.get(id);
        if (b == null && connected && link != null && asked.add("app " + id)) link.icon(id);
        return b;
    }

    private void forget() {
        shots.clear();
        if (desk != null) desk.forget();
    }

    Bitmap shot(String window) {
        return shots.get(window);
    }

    boolean askShot(String window) {
        if (!connected || link == null || screen != DESK) return false;
        link.shot(window);
        return true;
    }

    /** Whether the PC sent an icon, or said that there is none. */
    boolean answered(String id) {
        return icons.containsKey(id);
    }

    void desk(String action, String id) {
        if (link != null) link.desk(action, id);
    }

    void move(int x, int y) {
        if (link != null) link.move(x, y);
    }

    void wheel(int n) {
        if (link != null) link.wheel(n);
    }

    void lock() {
        if (link == null) return;
        link.lock();
        toast("Locking the PC", R.drawable.ic_lock);
    }

    void hand(String action) {
        if (link != null) link.hand(action);
    }

    /** The cover of what plays; for a film from the library its picture. */
    Bitmap art(JSONObject p) {
        if (p == null) return null;
        String film = p.optString("film");
        return film.isEmpty() ? covers.get(p.optString("id")) : picture(film);
    }

    /** A film's picture, or null while it is on its way. */
    Bitmap picture(String id) {
        Bitmap b = pictures.get(id);
        if (b == null && connected && asked.add(id)) {
            disk.execute(() -> {
                Bitmap k = null;
                try {
                    if (file(id).exists()) k = picture(Files.readAllBytes(file(id).toPath()), true);
                } catch (IOException e) {
                    // Asked from the PC instead.
                }
                Bitmap kept = k;
                main.post(() -> {
                    if (kept == null) {
                        if (link != null) link.picture(id);
                        return;
                    }
                    pictures.put(id, kept);
                    if (films != null) films.refresh();
                    refresh();
                });
            });
        }
        return b;
    }

    boolean isPlaying(String film) {
        for (JSONObject p : players) if (p.optString("film").equals(film)) return true;
        return false;
    }

    void send(String player, String action, Object value) {
        if (link != null) link.send(player, action, value);
    }

    void act(String action, Object value) {
        if (chosen != null) send(chosen, action, value);
    }

    void choose(String id) {
        touching = false;
        chosen = id;
        byHand = true;
        refresh();
    }

    /** A sideways swipe over the cover goes to the player beside this one. */
    void step(int by) {
        int i = players.indexOf(current());
        if (i < 0 || players.size() < 2) return;
        root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        choose(players.get((i + by + players.size()) % players.size()).optString("id"));
    }

    void toggle() {
        JSONObject p = current();
        if (p != null) toggle(p);
    }

    void toggle(JSONObject p) {
        touching = false;
        // Shown at once; the PC's answer corrects it if it did not work.
        long at = position(p);
        put(p, "on", !p.optBoolean("on"));
        rebase(p, at);
        refresh();
        send(p.optString("id"), "toggle", null);
    }

    void skip(int by) {
        JSONObject p = current();
        if (p == null) return;
        skip(p, by);
        playing.tick(p);
    }

    void skip(JSONObject p, int by) {
        rebase(p, Math.max(0, Math.min(position(p) + by, p.optLong("dur"))));
        send(p.optString("id"), "skip", by);
    }

    void seek(JSONObject p, long to) {
        rebase(p, to);
        send(p.optString("id"), "seek", to);
    }

    void volume(JSONObject p, int n) {
        put(p, "vol", n);
        send(p.optString("id"), "vol", n);
    }

    void open(String film, long at) {
        if (link == null) return;
        link.open(film, at);
        chosen = "vlc";
        byHand = true;
        toast("Starting on the PC", R.drawable.ic_play);
        go(PLAYING);
    }

    long position(JSONObject p) {
        long at = p.optLong("pos") + (p.optBoolean("on") ? SystemClock.elapsedRealtime() - stateAt : 0);
        return Math.max(0, Math.min(at, p.optLong("dur")));
    }

    /** Makes every position count from this moment, and this player's from the given one. */
    private void rebase(JSONObject p, long at) {
        for (JSONObject q : players) {
            // What was just switched counted, or did not, until now; its place is the one given.
            if (q != p) put(q, "pos", position(q));
        }
        put(p, "pos", at);
        stateAt = SystemClock.elapsedRealtime();
    }

    static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Keeps the player picked by hand; otherwise follows whatever plays. */
    private void follow() {
        JSONObject c = current();
        if (c != null && (byHand || c.optBoolean("on"))) return;
        if (c == null && !"vlc".equals(chosen)) byHand = false; // VLC may just be starting
        for (JSONObject p : players) {
            if (p.optBoolean("on")) {
                chosen = p.optString("id");
                return;
            }
        }
        if (c == null) chosen = players.isEmpty() ? null : players.get(0).optString("id");
    }

    /** The phone's volume keys change the player's volume while the deck is open. */
    @Override
    public boolean onKeyDown(int key, KeyEvent e) {
        JSONObject p = current();
        boolean up = key == KeyEvent.KEYCODE_VOLUME_UP, down = key == KeyEvent.KEYCODE_VOLUME_DOWN;
        JSONObject film = screen == TV ? tv.film() : null;
        if (film != null) p = film; // the line on the screen is this film's
        else if (connected && (up || down) && screen == TV) {
            link.tv(up ? "louder" : "quieter");
            return true;
        }
        if (!connected || p == null || p.isNull("vol") || !(up || down)) return super.onKeyDown(key, e);
        volume(p, Math.max(0, Math.min(p.optInt("most", 100), p.optInt("vol") + (up ? 5 : -5))));
        refresh();
        return true;
    }

    // ---- the deck ----

    private void showDeck() {
        wide = isWide(getResources().getConfiguration());
        bars();
        page.removeAllViews();
        playing = new PlayingScreen(this, ui, wide);
        films = new FilmsScreen(this, ui, wide);
        desk = new DeskScreen(this, ui, wide);
        tiles = new TilesScreen(this, ui, wide);
        if (remote != null) remote.shown(false);
        remote = new RemoteScreen(this, ui, wide);
        TvScreen old = tv;
        if (old != null) old.aim(false);
        tv = null;
        tv = new TvScreen(this, ui, wide);
        if (old != null) tv.from(old);
        FrameLayout stage = new FrameLayout(this);
        stage.setClipChildren(false);
        for (int i = 0; i <= TV; i++) stage.addView(view(i), Ui.fill());

        // The pages go dark before they get to the bar.
        foot = new View(this);
        foot.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[] {Ui.BASE, 0xd90d090a, 0}));
        stage.addView(foot, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));

        // One bar for all pages, floating: along the lower edge, sideways along the left one.
        nav = wide ? ui.column() : ui.row();
        nav.setGravity(Gravity.CENTER);
        nav.setBackground(ui.round(0xf52a2022, 32));
        nav.setElevation(ui.dp(10));
        nav.setClickable(true); // a touch beside a sign is not one for the page below
        int in = ui.dp(5);
        nav.setPadding(in, in, in, in);
        int[] signs = {R.drawable.ic_bolt, R.drawable.ic_wave, R.drawable.ic_apps, R.drawable.ic_film};
        String[] names = {"Shortcuts", "Playing", "Apps and tabs", "Films"};
        for (int i = 0; i < SCREENS; i++) {
            int to = i;
            tabs[i] = ui.button(signs[i], names[i], 52, 24, 0, Ui.INK, v -> go(to));
            tabs[i].setPadding(ui.dp(wide ? 14 : 20), ui.dp(wide ? 18 : 14), ui.dp(wide ? 14 : 20), ui.dp(wide ? 18 : 14));
            nav.addView(tabs[i], ui.margins(wide ? ui.box(52, 60) : ui.box(64, 52), wide || i == 0 ? 0 : 4, wide && i > 0 ? 4 : 0, 0, 0));
        }
        FrameLayout.LayoutParams n = new FrameLayout.LayoutParams(-2, -2, wide ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        stage.addView(nav, ui.margins(n, wide ? 16 : 0, 0, 0, wide ? 0 : 14));
        page.addView(stage, Ui.fill());
        page.addView(waiting = connecting(), Ui.fill());
        if (lastFilms != null) films.set(lastFilms);
        setDesk();
        go(screen);
    }

    private static boolean isWide(Configuration c) {
        return c.orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (playing != null && isWide(c) != wide) showDeck();
        else if (playing == null && scan == null) showStart(note);
    }

    /** Sideways there is little height, so the system's own bars stay away until one swipes. */
    private void bars() {
        int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (rest != null || isWide(getResources().getConfiguration())) {
            f = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }
        root.setSystemUiVisibility(f);
    }

    
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) bars(); // a sheet or a message of the system may have brought them back
    }

    void go(int to) {
        touching = false;
        int from = screen;
        screen = to;
        if (to == REMOTE && from != REMOTE) remoteFrom = from;
        if (to == TV && from < REMOTE) tvFrom = from;
        if (to != DESK) forget();
        refresh();
        for (int i = 0; i < SCREENS; i++) {
            int under = to == REMOTE ? remoteFrom : to;
            boolean on = i == (under == TV ? tvFrom : under);
            Ui.color(tabs[i], on ? Ui.INK : 0);
            tabs[i].setImageTintList(ColorStateList.valueOf(on ? Ui.ON_LIGHT : Ui.SOFT));
            tabs[i].setSelected(on);
        }
        if (from == to) return;
        if (connected && link != null) {
            if (to == FILMS || to == TILES) link.films(); // where films were left may have changed
            if (to == DESK || to == TILES) link.desk(desk.tag());
        }
        View v = view(to);
        v.setAlpha(0);
        v.setTranslationX(wide ? 0 : ui.dp(to > from ? 28 : -28));
        v.setTranslationY(wide ? ui.dp(to > from ? 20 : -20) : 0);
        v.animate().alpha(1).translationX(0).translationY(0).setDuration(260).setInterpolator(new android.view.animation.DecelerateInterpolator(2));
    }

    private View view(int which) {
        return which == TV ? tv.view : which == REMOTE ? remote.view : which == TILES ? tiles.view : which == FILMS ? films.view : which == DESK ? desk.view : playing.view;
    }

    /** Shows everything as the PC said it last. */
    private void refresh() {
        if (playing == null) return;
        if (touching) {
            waits = true;
            return;
        }
        follow();
        JSONObject p = current();
        if (!seen) { // only the lock screen shows anything
            if (tv != null) tv.set(lastTv);
            onAir();
            return;
        }
        Ui.show(waiting, !connected);
        Ui.show(nav, connected && screen < REMOTE);
        Ui.show(foot, connected && screen < REMOTE && !wide);
        for (int i = 0; i <= TV; i++) Ui.show(view(i), connected && screen == i);
        remote.shown(connected && screen == REMOTE && rest == null);
        awake(connected && screen >= REMOTE && rest == null);
        tv.set(lastTv);
        remote.playing(p == null ? null : (Boolean) p.optBoolean("on"));
        // Only a cover colours its page; a film's picture is large enough.
        backdrop.set(connected && screen == PLAYING && p != null && !PlayingScreen.fills(p, art(p)) ? art(p) : null);
        backdrop.glow(!connected);
        if (!connected) {
            // While pairing it helps to see each way; later only what to do matters.
            boolean pairing = pc == null || pc.code != null, other = tried.containsValue("that is another PC");
            StringBuilder s = new StringBuilder();
            if (pairing) for (Map.Entry<String, String> w : tried.entrySet()) s.append(s.length() > 0 ? "\n" : "").append(w.getKey()).append(": ").append(w.getValue());
            else s.append(!away ? "Looking for the PC" : other ? "Another PC answered instead" : "The PC is asleep or off");
            ways.setText(s);
            ways.setTextColor(away && !pairing ? Ui.INK : Ui.SOFT);
            hint.setText(pairing ? "Red Deck has to be open on the PC, and this phone on the same Wi-Fi."
                    : "Once it is awake, this phone connects by itself. If it is awake already, open Red Deck there and put this phone on the same Wi-Fi.");
            hint.setVisibility(pairing || away ? View.VISIBLE : View.INVISIBLE);
            retry.setVisibility(away && !pairing ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        onAir();
        playing.update(players, p);
        tiles.playing(p, begun, quiet());
        // Films and the remote reach behind the system's bars.
        int left = page.getPaddingLeft(), top = page.getPaddingTop(), right = page.getPaddingRight(), bottom = page.getPaddingBottom(), clock = wide ? 0 : top;
        playing.edges(left, top, bottom);
        tv.edges(left, top, bottom);
        films.above(clock);
        remote.edges(left, top, right, bottom);
        place(films.view, -1, 0, -clock, 0, 0);
        place(remote.view, -1, -left, -top, -right, -bottom);
        place(foot, ui.dp(UNDER + 10) + bottom, -left, 0, -right, -bottom);
    }

    private static void place(View v, int high, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (p.height == high && p.leftMargin == left && p.topMargin == top && p.rightMargin == right && p.bottomMargin == bottom) return;
        p.height = high;
        p.setMargins(left, top, right, bottom);
        v.setLayoutParams(p);
    }

    private View connecting() {
        LinearLayout l = ui.column();
        l.setGravity(Gravity.CENTER);
        l.setPadding(ui.dp(40), 0, ui.dp(40), 0);
        l.addView(new Pulse(this, ui), ui.box(wide ? 130 : 200, wide ? 130 : 200));
        l.addView(ui.text(pc == null || pc.code != null ? "Pairing" : pc.name, 26, Ui.INK, ui.strong, 1), ui.margins(ui.box(-2, -2), 0, 12, 0, 12));
        ways = ui.text("", 17, Ui.SOFT, ui.medium, 6);
        ways.setGravity(Gravity.CENTER);
        l.addView(ways);
        hint = ui.text("", 15, Ui.SOFT, ui.normal, 4);
        hint.setGravity(Gravity.CENTER);
        l.addView(hint, ui.margins(ui.box(wide ? 460 : -1, -2), 0, 12, 0, 0));
        TextView t = ui.text("Try again", 16, Ui.INK, ui.strong, 1);
        t.setGravity(Gravity.CENTER);
        t.setPadding(ui.dp(28), 0, ui.dp(28), 0);
        ui.press(t, Ui.GLASS_ON, 26, "Try again", v -> connect());
        retry = t;
        l.addView(t, ui.margins(ui.box(-2, 52), 0, wide ? 16 : 28, 0, 0));
        return l;
    }

    void toast(String s, int icon) {
        LinearLayout l = ui.row();
        l.setBackground(ui.round(Ui.INK, 26));
        l.setPadding(ui.dp(16), 0, ui.dp(22), 0);
        l.setElevation(ui.dp(12));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
        l.addView(i, ui.box(24, 24));
        l.addView(ui.text(s, 15, Ui.ON_LIGHT, ui.medium, 1), ui.margins(ui.box(-2, -2), 10, 0, 0, 0));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, ui.dp(52), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.addView(l, ui.margins(p, 16, isWide(getResources().getConfiguration()) ? 16 : 48, 16, 0));
        l.announceForAccessibility(s);
        l.setTranslationY(-ui.dp(110));
        l.animate().translationY(0).setDuration(280).setInterpolator(new android.view.animation.DecelerateInterpolator(2));
        main.postDelayed(() -> l.animate().translationY(-ui.dp(110)).setDuration(220).withEndAction(() -> root.removeView(l)), 2200);
    }

    // ---- pairing ----

    private void leaveDeck() {
        stopScan();
        rest(false);
        OnAir.end();
        playing = null;
        desk = null;
        tiles = null;
        if (remote != null) remote.shown(false);
        remote = null;
        if (tv != null) tv.aim(false);
        tv = null;
        held = false; // whoever comes next sets how the screen turns
        lastTv = null;
        if (screen == TV) screen = TILES;
        films = null;
        players = new ArrayList<>();
        backdrop.set(null);
        page.removeAllViews();
    }

    private void showStart(String note) {
        this.note = note;
        leaveDeck();
        backdrop.glow(true);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
        boolean wide = isWide(getResources().getConfiguration());
        FrameLayout logo = new FrameLayout(this);
        logo.setBackground(ui.round(0xff241416, 42));
        logo.setElevation(ui.dp(16));
        ImageView i = new ImageView(this);
        i.setImageResource(R.drawable.icon_front);
        i.setScaleX(1.3f);
        i.setScaleY(1.3f);
        logo.addView(i, Ui.fill());
        LinearLayout words = ui.column();
        words.setGravity(Gravity.CENTER);
        words.addView(ui.text("Red Deck", 40, Ui.INK, ui.strong, 1), ui.box(-2, -2));
        TextView t = ui.text(note != null ? note : "Press \"Pair a phone\" on the PC, then scan the code it shows", 17, note != null ? Ui.INK : Ui.SOFT, ui.normal, 6);
        t.setGravity(Gravity.CENTER);
        words.addView(t, ui.margins(ui.box(-2, -2), 0, 12, 0, 0));
        LinearLayout go = ui.row();
        go.setGravity(Gravity.CENTER);
        ui.press(go, Ui.INK, 32, "Scan the code", v -> askCamera());
        ImageView s = new ImageView(this);
        s.setImageResource(R.drawable.ic_scan);
        s.setImageTintList(ColorStateList.valueOf(Ui.ON_LIGHT));
        go.addView(s, ui.box(26, 26));
        go.addView(ui.text("Scan the code", 18, Ui.ON_LIGHT, ui.strong, 1), ui.margins(ui.box(-2, -2), 12, 0, 0, 0));

        LinearLayout l = wide ? ui.row() : ui.column();
        l.setGravity(Gravity.CENTER);
        l.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(wide ? 16 : 40));
        l.setClipToPadding(false);
        if (wide) {
            l.addView(logo, ui.box(168, 168));
            LinearLayout right = ui.column();
            right.addView(words, ui.margins(ui.box(-1, -2), 0, 0, 0, 24));
            right.addView(go, ui.box(-1, 64));
            l.addView(right, ui.margins(ui.box(330, -2), 56, 0, 0, 0));
        } else {
            l.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 9));
            l.addView(logo, ui.box(156, 156));
            l.addView(words, ui.margins(ui.box(-1, -2), 16, 36, 16, 0));
            l.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 11));
            l.addView(go, ui.box(-1, 64));
        }
        page.addView(l, Ui.fill());
    }

    private void askCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) showScan();
        else requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) showScan();
        else showStart("Red Deck needs the camera only to scan the code on the PC. You can allow it in the phone's settings.");
    }

    private void showScan() {
        leaveDeck();
        backdrop.glow(false);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); // the camera's picture is an upright one
        ScanFrame frame = new ScanFrame(this);
        ImageView sign = new ImageView(this);
        TextView head = ui.text("Opening the camera", 17, Ui.INK, ui.medium, 1), hint = ui.text("", 14, Ui.SOFT, ui.normal, 4);
        scan = new ScanView(this, new ScanView.Found() {
            private long until;

            private void say(int icon, String h, String t, int ms) {
                until = SystemClock.elapsedRealtime() + ms;
                if (h.contentEquals(head.getText())) return;
                sign.setImageResource(icon);
                head.setText(h);
                hint.setText(t);
            }

            @Override
            public void seen(QrText.Look l) {
                List<float[]> points = new ArrayList<>();
                for (float[] c : l.corners) points.add(new float[] {c[0] + scan.getLeft(), c[1] + scan.getTop()});
                frame.found(points);
                if (SystemClock.elapsedRealtime() < until) return; // long enough to be read
                if (l.error != null) say(R.drawable.ic_warn, "Error in the app", l.error, 3000);
                else if (l.bright < 6) say(R.drawable.ic_torch, "Too dark", "Point the camera at the PC's screen.", 600);
                else if (points.size() >= 3) say(R.drawable.ic_scan, "I see a code", "Hold still, or move a little closer or further away.", 900);
                else say(R.drawable.ic_scan, "Looking for the code", "Press \"Pair a phone\" on the PC and point here.", 600);
            }

            @Override
            public boolean text(String s) {
                Link.Pc p = Link.Pc.fromQr(s);
                if (p == null) {
                    say(R.drawable.ic_warn, "That is another code", "Scan the one in the Red Deck window on the PC.", 2500);
                    return false;
                }
                frame.done();
                say(R.drawable.ic_check, "Got it", "Connecting to the PC.", 5000);
                scan.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                pc = p;
                ScanView me = scan;
                main.postDelayed(() -> { // a moment to see the corners close on the code
                    if (scan != me) return;
                    stopScan();
                    showDeck();
                    connect();
                }, 450);
                return true;
            }

            @Override
            public void failed(String why) {
                showStart("The camera could not be used: " + why + ". Close other camera apps and try again.");
            }
        });
        page.addView(scan, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        page.addView(frame, Ui.fill());
        // The camera reaches behind the system's bars.
        int above = page.getPaddingTop(), below = page.getPaddingBottom();
        page.setPadding(0, 0, 0, 0);
        View back = ui.button(R.drawable.ic_back, "Back", 48, 24, 0x80000000, Ui.INK, v -> onBackPressed());
        FrameLayout.LayoutParams b = new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.START);
        b.setMargins(ui.dp(16), above + ui.dp(8), 0, 0);
        page.addView(back, b);
        boolean[] lit = new boolean[1];
        ImageView[] torch = new ImageView[1];
        torch[0] = ui.button(R.drawable.ic_torch, "Light", 48, 24, 0x80000000, Ui.INK, v -> {
            lit[0] = !lit[0];
            scan.torch(lit[0]);
            Ui.color(torch[0], lit[0] ? Ui.INK : 0x80000000);
            torch[0].setImageTintList(ColorStateList.valueOf(lit[0] ? Ui.ON_LIGHT : Ui.INK));
        });
        FrameLayout.LayoutParams t = new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.END);
        t.setMargins(0, above + ui.dp(8), ui.dp(16), 0);
        page.addView(torch[0], t);

        LinearLayout l = ui.row();
        l.setBackground(ui.round(0xe6171012, 30));
        l.setPadding(ui.dp(14), ui.dp(14), ui.dp(20), ui.dp(14));
        l.setMinimumHeight(ui.dp(84));
        sign.setImageResource(R.drawable.ic_scan);
        sign.setBackground(ui.round(Ui.GLASS, 26));
        int q = ui.dp(14);
        sign.setPadding(q, q, q, q);
        l.addView(sign, ui.box(52, 52));
        LinearLayout words = ui.column();
        head.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        words.addView(head);
        words.addView(hint, ui.margins(ui.box(-1, -2), 0, 4, 0, 0));
        l.addView(words, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 14, 0, 0, 0));
        FrameLayout.LayoutParams w = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        w.setMargins(ui.dp(16), 0, ui.dp(16), below + ui.dp(24));
        page.addView(l, w);
    }

    private void stopScan() {
        if (scan == null) return;
        scan.close();
        scan = null;
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
        page.requestApplyInsets();
    }

    @Override
    public void onBackPressed() {
        if (rest != null) {
            rest(false);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (scan != null) showStart(null);
        else if (playing == null || !connected) super.onBackPressed();
        else if (now - ui.draggedAt < 700) return; // a drag from the edge of the screen, which some phones take for Back
        else if (screen == REMOTE) leaveRemote();
        else if (screen == TV && tv.arrows()) return;
        else if (screen == TV) leaveTv();
        else if (screen != TILES) go(TILES);
        else if (now - backAt < 2500) super.onBackPressed();
        else {
            backAt = now;
            toast("Once more to leave", R.drawable.ic_back);
        }
    }
}
