package com.dua3.jpeg2000.imageio;

import org.jspecify.annotations.Nullable;

import javax.imageio.IIOException;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;
import java.awt.Rectangle;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.PixelInterleavedSampleModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

final class Jpeg2000Reader extends ImageReader {
    private final int workers;
    private byte @Nullable [] encoded;
    private J2k.@Nullable Size size;
    private @Nullable ImageTypeSpecifier imageType;

    Jpeg2000Reader(Jpeg2000ReaderSpi provider, int workers) {
        super(provider);
        this.workers = workers;
    }

    @Override
    public void setInput(@Nullable Object input, boolean seekForwardOnly, boolean ignoreMetadata) {
        super.setInput(input, seekForwardOnly, ignoreMetadata);
        encoded = null;
        size = null;
        imageType = null;
    }

    private void requireInput() {
        if (getInput() == null) {
            throw new IllegalStateException("No JPEG 2000 input has been set");
        }
    }

    private void checkIndex(int index) {
        requireInput();
        if (index != 0) {
            throw new IndexOutOfBoundsException("JPEG 2000 image index must be zero: " + index);
        }
    }

    private J2k.Decoder open(Arena arena) throws IOException {
        var api = J2k.api();
        var bytes = encoded;
        if (bytes == null) {
            var stream = (ImageInputStream) getInput();
            var buffer = new ByteArrayOutputStream();
            var chunk = new byte[8192];
            boolean restore = !isSeekForwardOnly();
            if (restore) {
                stream.mark();
            }
            try {
                for (int count; (count = stream.read(chunk)) >= 0;) {
                    if (count > J2k.MAX_BYTES - buffer.size()) {
                        throw new IIOException("JPEG 2000 input exceeds the decoder byte limit");
                    }
                    buffer.write(chunk, 0, count);
                }
            } finally {
                if (restore) {
                    stream.reset();
                }
            }
            bytes = buffer.toByteArray();
            encoded = bytes;
        }
        return api.open(bytes, arena, workers);
    }

    private J2k.Size size(int index) throws IOException {
        checkIndex(index);
        var cached = size;
        if (cached == null) {
            try (var arena = Arena.ofConfined(); var decoder = open(arena)) {
                cached = decoder.size(arena);
                size = cached;
            }
        }
        return cached;
    }

    @Override
    public int getNumImages(boolean allowSearch) {
        requireInput();
        if (allowSearch && isSeekForwardOnly()) {
            throw new IllegalStateException("Cannot search a seek-forward-only input");
        }
        return 1;
    }

    @Override
    public int getWidth(int imageIndex) throws IOException {
        return size(imageIndex).width();
    }

    @Override
    public int getHeight(int imageIndex) throws IOException {
        return size(imageIndex).height();
    }

    private static ImageTypeSpecifier type(J2k.Output layout) throws IIOException {
        int bands = layout.channels();
        boolean alpha = layout.alpha() != 0;
        if (!(bands == 1 && !alpha || bands == 3 && !alpha || bands == 4 && alpha)) {
            throw new IIOException("Unsupported JPEG 2000 channel layout");
        }
        var space = ColorSpace.getInstance(bands == 1 ? ColorSpace.CS_GRAY : ColorSpace.CS_sRGB);
        int dataType = switch (layout.sampleType()) {
            case J2k.U8 -> DataBuffer.TYPE_BYTE;
            case J2k.U16 -> DataBuffer.TYPE_USHORT;
            case J2k.I16 -> DataBuffer.TYPE_SHORT;
            default -> throw new IIOException("Unsupported JPEG 2000 sample type: " + layout.sampleType());
        };
        var bits = new int[bands];
        // j2k expands unsigned sub-byte samples to fill the eight-bit container.
        Arrays.fill(bits, dataType == DataBuffer.TYPE_BYTE ? 8 : layout.precision());
        var offsets = new int[bands];
        for (int i = 0; i < bands; i++) {
            offsets[i] = i;
        }
        return new ImageTypeSpecifier(
                new ComponentColorModel(space, bits, alpha, layout.alpha() == 2, alpha ? Transparency.TRANSLUCENT : Transparency.OPAQUE, dataType),
                new PixelInterleavedSampleModel(dataType, 1, 1, bands, bands, offsets));
    }

    @Override
    public Iterator<ImageTypeSpecifier> getImageTypes(int imageIndex) throws IOException {
        checkIndex(imageIndex);
        var cached = imageType;
        if (cached == null) {
            try (var arena = Arena.ofConfined(); var decoder = open(arena)) {
                cached = imageType(decoder.layout(null, arena));
            }
        }
        return List.of(cached).iterator();
    }

    private ImageTypeSpecifier imageType(J2k.Output layout) throws IIOException {
        var cached = imageType;
        if (cached == null) {
            cached = type(layout);
            imageType = cached;
        }
        return cached;
    }

    @Override
    public @Nullable IIOMetadata getStreamMetadata() {
        requireInput();
        return null;
    }

    @Override
    public @Nullable IIOMetadata getImageMetadata(int imageIndex) {
        checkIndex(imageIndex);
        return null;
    }

    @Override
    public BufferedImage read(int imageIndex, @Nullable ImageReadParam param) throws IOException {
        checkIndex(imageIndex);
        clearAbortRequest();
        try (var arena = Arena.ofConfined(); var decoder = open(arena)) {
            var dimensions = size;
            if (dimensions == null) {
                dimensions = decoder.size(arena);
                size = dimensions;
            }
            var source = new Rectangle();
            var target = new Rectangle();
            var supplied = param == null ? null : param.getDestination();
            computeRegions(param, dimensions.width(), dimensions.height(), supplied, source, target);
            var layout = decoder.layout(source, arena);
            boolean byteSamples = layout.sampleType() == J2k.U8;
            int sampleBytes = byteSamples ? 1 : 2;
            BufferedImage destination;
            if (supplied != null) {
                destination = supplied;
            } else {
                long width = (long) target.x + target.width;
                long height = (long) target.y + target.height;
                if (width * layout.channels() * sampleBytes > J2k.MAX_BYTES / height) {
                    throw new IIOException("JPEG 2000 destination exceeds the decoder byte limit");
                }
                var imageType = imageType(layout);
                var preferred = param == null ? null : param.getDestinationType();
                if (preferred != null && !preferred.equals(imageType)) {
                    throw new IIOException("Unsupported JPEG 2000 destination type");
                }
                destination = (preferred == null ? imageType : preferred).createBufferedImage((int) width, (int) height);
            }
            var raster = destination.getRaster();
            checkReadParamBandSettings(param, layout.channels(), raster.getNumBands());
            var sourceBands = param == null ? null : param.getSourceBands();
            var targetBands = param == null ? null : param.getDestinationBands();
            int channels = sourceBands == null ? layout.channels() : sourceBands.length;
            int xStep = param == null ? 1 : param.getSourceXSubsampling();
            int yStep = param == null ? 1 : param.getSourceYSubsampling();

            processImageStarted(imageIndex);
            if (!abortRequested()) {
                var pixels = decoder.decode(source, layout, arena);
                for (int y = 0; y < target.height && !abortRequested(); y++) {
                    long row = (long) y * yStep * layout.stride();
                    for (int x = 0; x < target.width; x++) {
                        long pixel = row + (long) x * xStep * layout.channels() * sampleBytes;
                        for (int c = 0; c < channels; c++) {
                            long offset = pixel + (sourceBands == null ? c : sourceBands[c]) * sampleBytes;
                            int value = byteSamples ? Byte.toUnsignedInt(pixels.get(ValueLayout.JAVA_BYTE, offset))
                                    : layout.sampleType() == J2k.U16 ? Short.toUnsignedInt(pixels.get(J2k.SHORT_LE, offset))
                                    : pixels.get(J2k.SHORT_LE, offset);
                            raster.setSample(target.x + x, target.y + y, targetBands == null ? c : targetBands[c], value);
                        }
                    }
                    processImageProgress(100f * (y + 1) / target.height);
                }
            }
            if (abortRequested()) {
                processReadAborted();
            } else {
                processImageComplete();
            }
            return destination;
        }
    }

    @Override
    public void dispose() {
        encoded = null;
        size = null;
        imageType = null;
        super.dispose();
    }
}