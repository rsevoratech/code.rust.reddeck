package com.rsevora.reddeck;

import android.os.SystemClock;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import org.json.JSONObject;

/** The volume of a player, or of the PC, on a line. */
final class Loudness {
    final Slide view;
    private long at;
    /** The loudest this player can be: 100, or 200 with VLC. */
    private int most = 100;

    Loudness(MainActivity app, Ui ui, boolean tells, Supplier<JSONObject> player) {
        this(ui, tells, n -> {
            JSONObject p = player.get();
            if (p != null) app.volume(p, n);
        });
    }

    /** tells: the number always stands beside the line. */
    Loudness(Ui ui, boolean tells, IntConsumer to) {
        view = new Slide(ui, true, "Volume", new Slide.Moved() {
            @Override
            public void to(float part, boolean done) {
                // A few times a second is smooth to the ear and light on the network.
                if (!done && SystemClock.elapsedRealtime() - at < 60) return;
                at = SystemClock.elapsedRealtime();
                to.accept(Math.round(part * most));
            }

            @Override
            public void back(float part) {
                to(part, true); // it was heard already, so it has to be put back
            }
        });
        view.tells(tells);
    }

    void set(JSONObject p) {
        Ui.show(view, !p.isNull("vol"));
        set(p.optInt("vol"), p.optInt("most", 100));
    }

    void set(int vol, int most) {
        if (SystemClock.elapsedRealtime() - at <= 1200) return;
        this.most = most;
        view.mark(most > 100 ? 100f / most : 0);
        view.set((float) vol / most, Ui.INK);
    }
}
