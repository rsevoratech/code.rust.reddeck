package com.rsevora.reddeck;

/** The arithmetic of pointing. Uses nothing from Android, so it is also tested on the PC. */
final class Aim {
    private Aim() {}

    /**
     * From how the phone turns (radians a second around its own axes) and where up is, to how the pointer goes: right
     * and down are positive. `side` is how often the screen was turned by a quarter against the clock.
     */
    static float[] turn(float[] w, float[] up, int side) {
        // The way the screen's right edge lies, made level.
        float[] r = {side == 0 ? 1 : side == 2 ? -1 : 0, side == 1 ? -1 : side == 3 ? 1 : 0, 0};
        float along = dot(r, up);
        for (int i = 0; i < 3; i++) r[i] -= up[i] * along;
        float n = (float) Math.sqrt(dot(r, r));
        // Lying on its edge the phone has no level right; then only left and right count.
        return new float[] {-dot(w, up), n < .2f ? 0 : -dot(w, r) / n};
    }

    /**
     * A hand is never quite still: trembling is held back, slow is exact, quick goes further. `fast` is the speed left
     * after averaging the direction too, so that shaking to and fro counts as standing still.
     */
    static float gain(float fast) {
        if (fast < .02f) return 0;
        return Math.min(1.35f, .3f + fast * 1.1f) * Math.min(1, (fast - .02f) / .02f);
    }

    /** How many steps to zoom when two fingers went from one distance to another and `done` steps are made already. */
    static int zoom(float from, float to, int done) {
        double much = Math.log(to / from) / Math.log(1.15); // twice as far is five steps: 100 to 200 % in a browser
        return (int) (much - done); // a whole step from where it stands, so it never flutters between two
    }

    private static float dot(float[] a, float[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }
}
