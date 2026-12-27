import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import javax.imageio.ImageIO;

/** Makes a camera image (1920x1080, a quarter turn) of the pairing picture, with a monitor's pixel lines. */
public class Frame {
    public static void main(String[] a) throws Exception {
        BufferedImage b = ImageIO.read(new File(a[0]));
        byte[] y = new byte[1920 * 1080];
        for (int r = 0; r < 1080; r++) {
            for (int c = 0; c < 1920; c++) {
                int px = (int) ((1079 - r) / 2.3), py = (int) (c / 2.3);
                int p = px < b.getWidth() && py < b.getHeight() ? b.getRGB(px, py) : 0x1e1e1e;
                int v = ((p >> 16 & 255) + (p >> 8 & 255) + (p & 255)) / 3;
                y[r * 1920 + c] = (byte) (r % 3 == 0 || c % 3 == 0 ? v * 2 / 5 : v);
            }
        }
        Files.write(Paths.get(a[1]), y);
    }
}
