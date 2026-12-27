package com.dua3.jpeg2000.nativetest;

import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

final class NativeImageRoundTrip {
    @CEntryPoint(name = "jpeg2000_roundtrip")
    public static int roundTrip(IsolateThread thread, CCharPointer input, CCharPointer output) {
        try {
            System.setProperty("java.awt.headless", "true");
            var source = new File(CTypeConversion.toJavaString(input));
            var target = new File(CTypeConversion.toJavaString(output));
            BufferedImage image = ImageIO.read(source);
            verify(image, source);
            if (!ImageIO.write(image, "JP2", target)) {
                throw new AssertionError("No JP2 ImageIO writer found");
            }
            verify(ImageIO.read(target), target);
            return 0;
        } catch (Throwable failure) {
            failure.printStackTrace(System.err);
            return 1;
        }
    }

    private static void verify(BufferedImage image, File file) {
        if (image == null || image.getWidth() != 8 || image.getHeight() != 6) {
            throw new AssertionError("Expected an 8 x 6 JPEG 2000 image from " + file);
        }
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int expected = 0xff000000 | ((30 * x) << 16) | ((45 * y) << 8) | (64 + 8 * (x + y));
                if (image.getRGB(x, y) != expected) {
                    throw new AssertionError("Unexpected pixel at " + x + ", " + y + " in " + file);
                }
            }
        }
    }
}
