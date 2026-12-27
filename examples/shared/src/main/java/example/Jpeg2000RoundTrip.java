package example;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public final class Jpeg2000RoundTrip {
    private Jpeg2000RoundTrip() {}

    public static void main(String[] args) throws IOException {
        var original = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) {
                original.getRaster().setSample(x, y, 0, 16 * y + x);
            }
        }

        var encoded = new ByteArrayOutputStream();
        if (!ImageIO.write(original, "JPEG2000", encoded)) {
            throw new IOException("No JPEG 2000 ImageIO writer found");
        }
        var decoded = ImageIO.read(new ByteArrayInputStream(encoded.toByteArray()));
        if (decoded == null || decoded.getWidth() != original.getWidth()
                || decoded.getHeight() != original.getHeight()) {
            throw new IOException("JPEG 2000 ImageIO reader did not return the expected image");
        }
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) {
                if (decoded.getRaster().getSample(x, y, 0) != original.getRaster().getSample(x, y, 0)) {
                    throw new IOException("JPEG 2000 round trip changed pixel (" + x + ", " + y + ")");
                }
            }
        }
        System.out.println("JPEG 2000 ImageIO round trip OK (" + encoded.size() + " bytes)");
    }
}