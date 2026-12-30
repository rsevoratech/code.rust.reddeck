package com.rsevora.reddeck;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Rect;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Only in the test copy of the app: tells test/ui.ps1 what stands where on the screen. Android's own tool takes
 * seconds for that and cannot read a screen on which something moves. A provider, because Android starts it with the
 * app, so the app itself knows nothing of it. Only the PC at the cable is answered.
 */
public final class Probe extends ContentProvider {
    private static final int SHELL = 2000;
    private static android.content.Context app;

    @Override
    public boolean onCreate() {
        app = getContext();
        for (boolean pinch : new boolean[] {false, true}) {
            Thread t = new Thread(() -> serve(pinch));
            t.setDaemon(true);
            t.start();
        }
        return true;
    }

    private void serve(boolean pinch) {
        try (LocalServerSocket s = new LocalServerSocket("com.rsevora.reddeck.preview" + (pinch ? ".pinch" : ""))) {
            while (true) {
                try (LocalSocket c = s.accept()) {
                    int who = c.getPeerCredentials().getUid();
                    if (who != SHELL && who != Process.ROOT_UID) continue;
                    if (pinch) pinch(new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8)).readLine().split(" "));
                    c.getOutputStream().write((pinch ? "done" : screen()).getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // The PC left; the next one is waited for.
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Two fingers, which Android's own tool cannot do: the middle, how far apart at first and at the end, in pixels. */
    private static void pinch(String[] a) {
        if (a[0].equals("rest")) { // so that a test need not wait as long as a hand would
            MainActivity.restAfter = Integer.parseInt(a[1]);
            return;
        }
        if (a[0].equals("card")) {
            app.startService(new android.content.Intent(app, OnAir.class).setAction(a[1]));
            return;
        }
        if (a[0].equals("turn")) { // what the sensor would say while a hand turns the phone: to the right, up, for how long
            turn(Float.parseFloat(a[1]), Float.parseFloat(a[2]), Integer.parseInt(a[3]));
            return;
        }
        float x = Float.parseFloat(a[0]), y = Float.parseFloat(a[1]), from = Float.parseFloat(a[2]), to = Float.parseFloat(a[3]);
        long start = SystemClock.uptimeMillis();
        touch(start, MotionEvent.ACTION_DOWN, x, y, from, 1);
        touch(start, MotionEvent.ACTION_POINTER_DOWN | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, x, y, from, 2);
        for (int i = 0; i <= 20; i++) {
            SystemClock.sleep(16);
            touch(start, MotionEvent.ACTION_MOVE, x, y, from + (to - from) * i / 20, 2);
        }
        touch(start, MotionEvent.ACTION_POINTER_UP | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, x, y, to, 2);
        // The finger that is left slides on a little, as it would.
        touch(start, MotionEvent.ACTION_MOVE, x + 90, y, to, 1);
        touch(start, MotionEvent.ACTION_UP, x + 90, y, to, 1);
    }

    private static void turn(float right, float up, int ms) {
        for (int t = 0; t < ms; t += 8) {
            long at = SystemClock.elapsedRealtimeNanos();
            // The phone lies on its back in this test.
            new Handler(Looper.getMainLooper()).post(() -> {
                for (View v : WindowInspector.getGlobalWindowViews()) {
                    View pad = find(v);
                    if (pad != null) ((PointPad) pad.getTag()).turned(new float[] {up, 0, -right}, at);
                }
            });
            SystemClock.sleep(8);
        }
    }

    private static View find(View v) {
        if (v.isShown() && v.getTag() instanceof PointPad) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = find(((ViewGroup) v).getChildAt(i));
            if (f != null) return f;
        }
        return null;
    }

    private static void touch(long start, int action, float x, float y, float apart, int fingers) {
        MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[fingers];
        MotionEvent.PointerCoords[] c = new MotionEvent.PointerCoords[fingers];
        for (int i = 0; i < fingers; i++) {
            p[i] = new MotionEvent.PointerProperties();
            p[i].id = i;
            p[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            c[i] = new MotionEvent.PointerCoords();
            c[i].x = x + (i == 0 ? -apart : apart) / 2;
            c[i].y = y;
            c[i].pressure = c[i].size = 1;
        }
        MotionEvent e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, fingers, p, c, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        CountDownLatch done = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            for (View v : WindowInspector.getGlobalWindowViews()) if (v.hasWindowFocus()) v.dispatchTouchEvent(e);
            e.recycle();
            done.countDown();
        });
        try {
            done.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException x2) {
            Thread.currentThread().interrupt();
        }
    }

    /** "front" with the width and height, then a line for each part that can be seen: left, top, right, bottom, name, text. Else nothing. */
    private static String screen() {
        StringBuilder out = new StringBuilder();
        CountDownLatch done = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            // The window one would touch: a panel has its own. None has the focus while something else lies on top.
            for (View v : WindowInspector.getGlobalWindowViews()) {
                if (!v.hasWindowFocus()) continue;
                out.append("front\t").append(v.getResources().getDisplayMetrics().widthPixels).append('\t').append(v.getResources().getDisplayMetrics().heightPixels).append('\n');
                list(v, out);
                break;
            }
            done.countDown();
        });
        try {
            return done.await(3, TimeUnit.SECONDS) ? out.toString() : "";
        } catch (InterruptedException e) {
            return "";
        }
    }

    private static void list(View v, StringBuilder out) {
        Rect r = new Rect();
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() <= .01f || !v.getGlobalVisibleRect(r)) return;
        String name = clean(v.getContentDescription()), text = v instanceof TextView ? clean(((TextView) v).getText()) : "";
        if (!name.isEmpty() || !text.isEmpty()) {
            int[] on = new int[2], in = new int[2];
            v.getLocationOnScreen(on);
            v.getLocationInWindow(in);
            r.offset(on[0] - in[0], on[1] - in[1]);
            out.append(r.left).append('\t').append(r.top).append('\t').append(r.right).append('\t').append(r.bottom)
                    .append('\t').append(name).append('\t').append(text).append('\n');
        }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) list(((ViewGroup) v).getChildAt(i), out);
    }

    private static String clean(CharSequence s) {
        return s == null ? "" : s.toString().replaceAll("[\\t\\r\\n]+", " ");
    }

    @Override
    public Cursor query(Uri u, String[] a, String b, String[] c, String d) { return null; }
    @Override
    public String getType(Uri u) { return null; }
    @Override
    public Uri insert(Uri u, ContentValues v) { return null; }
    @Override
    public int delete(Uri u, String a, String[] b) { return 0; }
    @Override
    public int update(Uri u, ContentValues v, String a, String[] b) { return 0; }
}
