package com.rsevora.reddeck;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Where to look in a film's picture: the PC finds a face and writes its place into the comment of the JPEG, so that no
 * card cuts it off. Uses nothing from Android, so it is also tested on the PC.
 */
final class Eye {
    private static final float[] MIDDLE = {.5f, .42f};
    /** By the picture itself, and forgotten with it. */
    private static final Map<Object, float[]> KNOWN = new WeakHashMap<>();

    private Eye() {}

    /** From 0 to 1, across and down. */
    static float[] read(byte[] jpeg) {
        if (jpeg.length < 6 || (jpeg[2] & 255) != 0xff || (jpeg[3] & 255) != 0xfe) return MIDDLE;
        int n = (jpeg[4] & 255) << 8 | jpeg[5] & 255;
        if (n < 2 || n > 40 || jpeg.length < 4 + n) return MIDDLE;
        String[] s = new String(jpeg, 6, n - 2, StandardCharsets.US_ASCII).split(" ");
        if (s.length != 3 || !s[0].equals("eye")) return MIDDLE;
        try {
            return new float[] {part(s[1]), part(s[2])};
        } catch (NumberFormatException e) {
            return MIDDLE;
        }
    }

    private static float part(String s) {
        return Math.max(0, Math.min(1000, Integer.parseInt(s))) / 1000f;
    }

    static synchronized void keep(Object picture, float[] eye) {
        KNOWN.put(picture, eye);
    }

    static synchronized float[] of(Object picture) {
        float[] e = KNOWN.get(picture);
        return e == null ? MIDDLE : e;
    }

    /** Where a picture of this size begins in the room there is, so that the eye lies there and no edge is seen. */
    static float shift(float room, float size, float eye, float there) {
        return Math.max(room - size, Math.min(0, room * there - size * eye));
    }
}
