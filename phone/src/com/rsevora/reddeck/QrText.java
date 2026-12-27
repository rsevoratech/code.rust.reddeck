package com.rsevora.reddeck;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.ResultPointCallback;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Reads a QR picture from the brightness values of a camera image. Uses nothing from Android. */
final class QrText {
    /** What one camera image showed. */
    static final class Look {
        String text;
        /** Set when the reading itself broke, which is a fault of the app and not of the picture. */
        String error;
        /** Average brightness, 0 to 255. */
        int bright;
        /** Corners of something like a QR picture: x and y as parts of the image's width and height. */
        final List<float[]> corners = new ArrayList<>();
    }

    /**
     * A sharp camera also sees the fine lines between a monitor's pixels, and those spoil the
     * reading. So softened copies come first, and the full image last, for a picture far away.
     */
    static Look look(byte[] y, int row, int w, int h) {
        Look l = new Look();
        for (int n : new int[] {2, 3, 1}) {
            byte[] d = n == 1 ? y : smaller(y, row, w, h, n);
            int nw = w / n, nh = h / n;
            if (n == 2) {
                l.bright = average(d);
                if (l.bright < 6) return l; // lying on the table
            }
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.TRY_HARDER, true);
            if (n == 2) {
                ResultPointCallback c = p -> l.corners.add(new float[] {p.getX() / nw, p.getY() / nh});
                hints.put(DecodeHintType.NEED_RESULT_POINT_CALLBACK, c);
            }
            PlanarYUVLuminanceSource s = new PlanarYUVLuminanceSource(d, n == 1 ? row : nw, nh, 0, 0, nw, nh, false);
            try {
                l.text = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(s)), hints).getText();
                return l;
            } catch (ReaderException e) {
                // Not readable like this; the next size may be.
            }
        }
        return l;
    }

    private static int average(byte[] d) {
        long sum = 0;
        for (byte b : d) sum += b & 255;
        return (int) (sum / Math.max(1, d.length));
    }

    /** Each new point is the average of n by n old ones. */
    private static byte[] smaller(byte[] y, int row, int w, int h, int n) {
        int nw = w / n, nh = h / n;
        byte[] o = new byte[nw * nh];
        for (int r = 0; r < nh; r++) {
            for (int c = 0; c < nw; c++) {
                int sum = 0;
                for (int j = 0; j < n; j++) {
                    int at = (r * n + j) * row + c * n;
                    for (int i = 0; i < n; i++) sum += y[at + i] & 255;
                }
                o[r * nw + c] = (byte) (sum / (n * n));
            }
        }
        return o;
    }
}
