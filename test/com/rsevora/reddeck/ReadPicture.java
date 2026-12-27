package com.rsevora.reddeck;

import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Reads the pairing picture with the phone's reader: as it is, and as a sharp camera sees a monitor. */
public final class ReadPicture {
    static boolean reads(BufferedImage b, float zoom, boolean lines) {
        int w = Math.round(b.getHeight() * zoom), h = Math.round(b.getWidth() * zoom), row = w + 16;
        byte[] y = new byte[row * h];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) { // a quarter turn, as the camera delivers it
                int p = b.getRGB(Math.min(b.getWidth() - 1, (int) ((h - 1 - r) / zoom)), Math.min(b.getHeight() - 1, (int) (c / zoom)));
                int v = ((p >> 16 & 255) + (p >> 8 & 255) + (p & 255)) / 3;
                y[r * row + c] = (byte) (lines && (r % 3 == 0 || c % 3 == 0) ? v * 2 / 5 : v);
            }
        }
        String s = QrText.look(y, row, w, h).text;
        Link.Pc pc = s == null ? null : Link.Pc.fromQr(s);
        return pc != null && pc.code.length() == 22;
    }

    public static void main(String[] a) throws Exception {
        BufferedImage b = ImageIO.read(new File(a[0]));
        int bad = 0;
        for (float zoom : new float[] {.6f, 1, 1.7f, 2.5f}) {
            for (boolean lines : new boolean[] {false, true}) {
                if (zoom < 1 && lines) continue; // from afar no camera sees the lines
                boolean ok = reads(b, zoom, lines);
                if (!ok) bad++;
                System.out.println((ok ? "ok    " : "WRONG ") + "picture is read, size " + zoom + (lines ? ", with the monitor's pixel lines" : ""));
            }
        }
        System.exit(bad);
    }
}
