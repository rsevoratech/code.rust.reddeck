package com.rsevora.reddeck;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** The panel to choose subtitles, their timing, and the audio track. */
final class Tracks {
    /** Subtitles are moved in steps small enough to meet the lips. */
    private static final int STEP = 250, MOST = 60000;

    private Tracks() {
    }

    static void show(MainActivity app, Ui ui, JSONObject p, int color, boolean subs, boolean audio) {
        subs &= any(p, "subs");
        audio &= any(p, "audio");
        if (!subs && !audio) return;
        Sheet s = new Sheet(ui, subs ? "Subtitles" : "Audio");
        if (subs) {
            lines(app, s, p, "subs", color);
            s.body.addView(timing(app, ui, p), ui.margins(ui.box(-1, -2), 16, 12, 0, 4));
        }
        if (audio) {
            if (subs) s.body.addView(ui.text("Audio", 23, Ui.INK, ui.strong, 1), ui.margins(ui.box(-1, -2), 12, 16, 12, 12));
            lines(app, s, p, "audio", color);
        }
        s.show();
    }

    private static void lines(MainActivity app, Sheet s, JSONObject p, String action, int color) {
        JSONArray a = p.optJSONArray(action);
        String id = p.optString("id");
        // VLC does not say which one is on; only a choice made here is known.
        int is = p.isNull(action + "On") ? Integer.MIN_VALUE : p.optInt(action + "On");
        if (action.equals("subs")) s.line("Off", is == -1, color, () -> app.send(id, action, -1));
        for (int i = 0; i < a.length(); i++) {
            int n = a.optJSONArray(i).optInt(0);
            s.line(a.optJSONArray(i).optString(1), is == n, color, () -> app.send(id, action, n));
        }
    }

    private static LinearLayout timing(MainActivity app, Ui ui, JSONObject p) {
        LinearLayout l = ui.row(), words = ui.column();
        TextView says = ui.text("", 15, Ui.SOFT, ui.normal, 1);
        int[] now = {p.optInt("delay")};
        says.setText(said(now[0]));
        words.addView(ui.text("Subtitle timing", 17, Ui.INK, ui.medium, 1));
        words.addView(says, ui.margins(ui.box(-1, -2), 0, 3, 0, 0));
        l.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        for (int by : new int[] {-STEP, STEP}) {
            TextView b = ui.text(by < 0 ? "\u2212" : "+", 26, Ui.INK, ui.medium, 1);
            b.setGravity(Gravity.CENTER);
            ui.press(b, Ui.GLASS, 18, by < 0 ? "Subtitles sooner" : "Subtitles later", v -> {
                now[0] = Math.max(-MOST, Math.min(MOST, now[0] + by));
                says.setText(said(now[0]));
                app.send(p.optString("id"), "delay", now[0]);
            });
            l.addView(b, ui.margins(ui.box(60, 50), 10, 0, 0, 0));
        }
        return l;
    }

    static String said(int ms) {
        if (ms == 0) return "As in the film";
        String s = String.format(Locale.ROOT, "%.2f", Math.abs(ms) / 1000f).replaceAll("0$", "");
        return s + " s " + (ms > 0 ? "later" : "sooner");
    }

    /** The name of the one that is on, as far as it is known. */
    static String chosen(JSONObject p, String list) {
        if (!any(p, list)) return "None";
        if (p.isNull(list + "On")) return "Choose";
        JSONArray a = p.optJSONArray(list);
        for (int i = 0; i < a.length(); i++) if (a.optJSONArray(i).optInt(0) == p.optInt(list + "On")) return a.optJSONArray(i).optString(1);
        return "Off";
    }

    static boolean any(JSONObject p, String list) {
        return p.optJSONArray(list) != null && p.optJSONArray(list).length() > 0;
    }
}
