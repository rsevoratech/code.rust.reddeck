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
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.TextView;
import java.io.IOException;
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

    @Override
    public boolean onCreate() {
        Thread t = new Thread(this::serve);
        t.setDaemon(true);
        t.start();
        return true;
    }

    private void serve() {
        try (LocalServerSocket s = new LocalServerSocket("com.rsevora.reddeck.preview")) {
            while (true) {
                try (LocalSocket c = s.accept()) {
                    int who = c.getPeerCredentials().getUid();
                    if (who != SHELL && who != Process.ROOT_UID) continue;
                    c.getOutputStream().write(screen().getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // The PC left; the next one is waited for.
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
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
