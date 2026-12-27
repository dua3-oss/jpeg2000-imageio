package com.dua3.jpeg2000.imageio;

import org.apache.logging.log4j.LogManager;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.*;

@NullMarked
class Jpeg2000ImageIoTest {
    // Raw codestream extracted from the lossless JP2 produced by macOS sips for an 8 x 6 RGB gradient.
    private static final byte[] CODESTREAM = loadCodestream();

    private static byte[] loadCodestream() {
        try (var resource = Objects.requireNonNull(Jpeg2000ImageIoTest.class.getResourceAsStream("gradient.j2k"))) {
            return resource.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void probesRawAndBoxedSignaturesWithoutConsumingInput() throws IOException {
        var spi = new Jpeg2000ReaderSpi();
        assertFalse(spi.canDecodeInput("not a stream"));
        try (var stream = input(new byte[]{1, (byte) 0xff, 0x4f, (byte) 0xff, 0x51})) {
            stream.seek(1);
            stream.setBitOffset(3);
            stream.setByteOrder(ByteOrder.LITTLE_ENDIAN);
            assertTrue(spi.canDecodeInput(stream));
            assertEquals(1, stream.getStreamPosition());
            assertEquals(3, stream.getBitOffset());
            assertEquals(ByteOrder.LITTLE_ENDIAN, stream.getByteOrder());
        }
        try (var stream = input(new byte[]{0, 0, 0, 12, 0x6a, 0x50, 0x20, 0x20, 0x0d, 0x0a, (byte) 0x87, 0x0a})) {
            assertTrue(spi.canDecodeInput(stream));
            assertEquals(0, stream.getStreamPosition());
        }
        try (var stream = input(new byte[]{(byte) 0xff, 0x4f})) {
            assertFalse(spi.canDecodeInput(stream));
            assertEquals(0, stream.getStreamPosition());
        }
    }

    @Test
    @Tag("native")
    void decodesIndependentCodestreamThroughImageIo() throws IOException {
        var image = ImageIO.read(new ByteArrayInputStream(CODESTREAM));
        assertNotNull(image);
        assertEquals(8, image.getWidth());
        assertEquals(6, image.getHeight());
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                assertArrayEquals(expectedPixel(x, y), image.getRaster().getPixel(x, y, (int[]) null));
            }
        }
    }

    @Test
    @Tag("native")
    void readsRegionWithSubsamplingAndBandMappingIntoSuppliedDestination() throws IOException {
        var reader = new Jpeg2000ReaderSpi().createReaderInstance();
        try (var stream = input(CODESTREAM)) {
            reader.setInput(stream, true);
            assertEquals(1, reader.getNumImages(false));
            assertEquals(8, reader.getWidth(0));
            assertEquals(6, reader.getHeight(0));
            assertEquals(3, reader.getImageTypes(0).next().getNumBands());
            var dest = new BufferedImage(5, 4, BufferedImage.TYPE_BYTE_GRAY);
            var param = reader.getDefaultReadParam();
            param.setSourceRegion(new Rectangle(1, 1, 6, 5));
            param.setSourceSubsampling(2, 2, 1, 0);
            param.setDestinationOffset(new Point(1, 1));
            param.setDestination(dest);
            param.setSourceBands(new int[]{2});
            assertSame(dest, reader.read(0, param));
            assertEquals(expectedPixel(2, 1)[2], dest.getRaster().getSample(1, 1, 0));
            assertEquals(expectedPixel(6, 5)[2], dest.getRaster().getSample(3, 3, 0));
            assertEquals(0, dest.getRaster().getSample(0, 0, 0));
        } finally {
            reader.dispose();
        }
    }

    @Test
    @Tag("native")
    void convertsEmbeddedIccProfileAndAcceptsAdvertisedType() throws IOException {
        var profile = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();
        var jp2 = ByteBuffer.allocate(12 + 20 + 8 + 22 + 11 + profile.length + 8 + CODESTREAM.length);
        jp2.putInt(12).putInt(0x6a502020).putInt(0x0d0a870a); // signature
        jp2.putInt(20).putInt(0x66747970).putInt(0x6a703220).putInt(0).putInt(0x6a703220); // ftyp
        jp2.putInt(8 + 22 + 11 + profile.length).putInt(0x6a703268); // jp2h
        jp2.putInt(22).putInt(0x69686472).putInt(6).putInt(8).putShort((short) 3).putInt(0x07070000); // ihdr
        jp2.putInt(11 + profile.length).putInt(0x636f6c72).put((byte) 2).putShort((short) 0).put(profile); // colr
        jp2.putInt(8 + CODESTREAM.length).putInt(0x6a703263).put(CODESTREAM); // jp2c

        var reader = new Jpeg2000ReaderSpi().createReaderInstance();
        try (var stream = input(jp2.array())) {
            reader.setInput(stream);
            var param = reader.getDefaultReadParam();
            param.setDestinationType(reader.getImageTypes(0).next());
            var image = reader.read(0, param);
            assertTrue(image.getColorModel().getColorSpace().isCS_sRGB());
            var pixel = image.getRaster().getPixel(7, 5, (int[]) null);
            var linear = expectedPixel(7, 5);
            var expected = ColorSpace.getInstance(ColorSpace.CS_LINEAR_RGB)
                    .toRGB(new float[]{linear[0] / 255f, linear[1] / 255f, linear[2] / 255f});
            for (int c = 0; c < 3; c++) {
                assertEquals(expected[c] * 255, pixel[c], 1.5);
            }
        } finally {
            reader.dispose();
        }
    }

    @Test
    @Tag("native")
    void rejectsBadInputAndCanBeReused() throws IOException {
        var reader = new Jpeg2000ReaderSpi().createReaderInstance();
        try (var broken = input(new byte[]{(byte) 0xff, 0x4f, (byte) 0xff, 0x51}); var valid = input(CODESTREAM)) {
            assertThrows(IllegalStateException.class, () -> reader.getWidth(0));
            reader.setInput(broken);
            assertThrows(IndexOutOfBoundsException.class, () -> reader.getWidth(1));
            var error = assertThrows(IIOException.class, () -> reader.read(0));
            assertTrue(error.getMessage().startsWith("j2k open failed"), error::getMessage);
            assertEquals(0, broken.getStreamPosition());
            reader.setInput(valid);
            assertEquals(8, reader.read(0).getWidth());
        } finally {
            reader.dispose();
        }
    }

    @Test
    @Tag("native")
    void roundTripsRgbAndSixteenBitGrayLosslessly() throws IOException {
        for (int type : new int[]{BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_USHORT_GRAY}) {
            var source = new BufferedImage(21, 13, type);
            var raster = source.getRaster();
            for (int y = 0; y < source.getHeight(); y++) {
                for (int x = 0; x < source.getWidth(); x++) {
                    if (type == BufferedImage.TYPE_USHORT_GRAY) {
                        raster.setSample(x, y, 0, (x * 3011 + y * 7937) & 0xffff);
                    } else {
                        source.setRGB(x, y, (x * 0xc333 + y * 0x19b8d) & 0xffffff);
                    }
                }
            }
            var encoded = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(source, "JP2", encoded));
            var decoded = ImageIO.read(new ByteArrayInputStream(encoded.toByteArray()));
            assertNotNull(decoded);
            assertEquals(source.getWidth(), decoded.getWidth());
            assertEquals(source.getHeight(), decoded.getHeight());
            assertEquals(raster.getNumBands(), decoded.getRaster().getNumBands());
            for (int y = 0; y < source.getHeight(); y++) {
                for (int x = 0; x < source.getWidth(); x++) {
                    assertArrayEquals(raster.getPixel(x, y, (int[]) null), decoded.getRaster().getPixel(x, y, (int[]) null));
                }
            }
        }
    }

    @Test
    @Tag("native")
    void writerSupportsCroppingAndRejectsAlpha() throws IOException {
        var spi = new Jpeg2000WriterSpi();
        assertFalse(spi.canEncodeImage(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_ARGB)));
        var source = ImageIO.read(new ByteArrayInputStream(CODESTREAM));
        assertNotNull(source);
        var writer = spi.createWriterInstance();
        var bytes = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(stream);
            var param = writer.getDefaultWriteParam();
            param.setSourceRegion(new Rectangle(2, 1, 6, 5));
            param.setSourceSubsampling(2, 2, 0, 1);
            writer.write(null, new IIOImage(source, null, null), param);
        } finally {
            writer.dispose();
        }
        var decoded = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
        assertNotNull(decoded);
        assertEquals(3, decoded.getWidth());
        assertEquals(2, decoded.getHeight());
        assertArrayEquals(expectedPixel(6, 4), decoded.getRaster().getPixel(2, 1, (int[]) null));
    }

    @Test
    void javaJarDoesNotBundleNativeResources() throws IOException, URISyntaxException {
        var location = Jpeg2000ReaderSpi.class.getProtectionDomain().getCodeSource().getLocation();
        try (var jar = new JarFile(Path.of(location.toURI()).toFile())) {
            assertFalse(jar.stream().anyMatch(entry -> entry.getName().startsWith("META-INF/j2k/")));
        }
    }

    @Test
    void missingSidecarFailsClosed(@TempDir Path directory) throws Exception {
        var config = NativeLoadConfig.current();
        var failure = isolatedLoadFailure(directory);
        assertTrue(failure.contains(directory.toString()), () -> failure);
        assertTrue(failure.contains(config.platform()), () -> failure);
        assertTrue(failure.contains(config.filename()), () -> failure);
        assertTrue(failure.contains("missing"), () -> failure);
        assertTrue(failure.contains("download-j2k.sh"), () -> failure);
        assertTrue(failure.contains("--enable-native-access"), () -> failure);
    }

    @Test
    @Tag("native")
    void invalidFirstSidecarDoesNotFallBack(@TempDir Path directory) throws Exception {
        var config = NativeLoadConfig.current();
        var relative = Path.of("natives", config.platform(), config.filename());
        var bad = directory.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(bad.getParent()));
        Files.writeString(bad, "Not a shared library");
        var fixture = Path.of(Jpeg2000ReaderSpi.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Files.copy(fixture.resolveSibling(relative), directory.resolve(config.filename()));
        var failure = isolatedLoadFailure(directory);
        assertTrue(failure.contains(bad + ": permission denied or unloadable"), () -> failure);
        assertTrue(failure.contains("refusing fallback"), () -> failure);
    }

    private static String isolatedLoadFailure(Path directory) throws Exception {
        var source = Jpeg2000ReaderSpi.class.getProtectionDomain().getCodeSource().getLocation();
        var jar = directory.resolve("wrapper.jar");
        Files.copy(Path.of(source.toURI()), jar);
        URL[] classpath = {jar.toUri().toURL(), LogManager.class.getProtectionDomain().getCodeSource().getLocation()};
        try (var loader = new URLClassLoader(classpath, ClassLoader.getPlatformClassLoader());
             var stream = input(CODESTREAM)) {
            var spi = (ImageReaderSpi) loader.loadClass(Jpeg2000ReaderSpi.class.getName()).getConstructor().newInstance();
            var reader = spi.createReaderInstance();
            try {
                reader.setInput(stream);
                var failure = assertThrows(IIOException.class, () -> reader.read(0));
                assertEquals("J2kNativeLoadException", failure.getClass().getSimpleName());
                return failure.getMessage();
            } finally {
                reader.dispose();
            }
        }
    }

    @Test
    @Tag("native")
    void decodesConcurrentlyWithOneWorkerPerDecoder() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new Jpeg2000ReaderSpi(-1));
        assertThrows(IllegalArgumentException.class, () -> new Jpeg2000ReaderSpi(65));
        var spi = new Jpeg2000ReaderSpi(1);
        var decodes = new ArrayList<Callable<int[]>>();
        for (int i = 0; i < 12; i++) {
            decodes.add(() -> {
                var reader = spi.createReaderInstance();
                try (var stream = input(CODESTREAM)) {
                    reader.setInput(stream);
                    return reader.read(0).getRaster().getPixel(7, 5, (int[]) null);
                } finally {
                    reader.dispose();
                }
            });
        }
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var result : pool.invokeAll(decodes)) {
                assertArrayEquals(expectedPixel(7, 5), result.get());
            }
        }
    }

    private static MemoryCacheImageInputStream input(byte[] bytes) {
        return new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
    }

    private static int[] expectedPixel(int x, int y) {
        return new int[]{30 * x, 45 * y, 64 + 8 * (x + y)};
    }
}
