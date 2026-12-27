package com.dua3.jpeg2000.imageio;

import org.jspecify.annotations.Nullable;

import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.foreign.Arena;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;

final class Jpeg2000Writer extends ImageWriter {
    Jpeg2000Writer(Jpeg2000WriterSpi provider) {
        super(provider);
    }

    @Override
    public @Nullable IIOMetadata getDefaultStreamMetadata(@Nullable ImageWriteParam param) {
        return null;
    }

    @Override
    public @Nullable IIOMetadata getDefaultImageMetadata(ImageTypeSpecifier imageType, @Nullable ImageWriteParam param) {
        return null;
    }

    @Override
    public @Nullable IIOMetadata convertStreamMetadata(IIOMetadata inData, @Nullable ImageWriteParam param) {
        return null;
    }

    @Override
    public @Nullable IIOMetadata convertImageMetadata(IIOMetadata inData, ImageTypeSpecifier imageType,
                                                       @Nullable ImageWriteParam param) {
        return null;
    }

    @Override
    public void write(@Nullable IIOMetadata streamMetadata, @Nullable IIOImage image, @Nullable ImageWriteParam param)
            throws IOException {
        if (!(getOutput() instanceof ImageOutputStream stream)) {
            throw new IllegalStateException("No JPEG 2000 output has been set");
        }
        if (image == null || image.hasRaster()) {
            throw new IllegalArgumentException("A rendered image is required");
        }
        var source = image.getRenderedImage();
        var type = ImageTypeSpecifier.createFromRenderedImage(source);
        if (!getOriginatingProvider().canEncodeImage(type)) {
            throw new IIOException("JPEG 2000 writing requires unsigned grayscale or sRGB without alpha");
        }
        if (param != null && param.getSourceBands() != null) {
            throw new IIOException("Source band selection is not supported for JP2 writing");
        }

        var bounds = new Rectangle(source.getMinX(), source.getMinY(), source.getWidth(), source.getHeight());
        var requested = param == null ? null : param.getSourceRegion();
        var region = requested == null ? bounds : bounds.intersection(requested);
        int xStep = param == null ? 1 : param.getSourceXSubsampling();
        int yStep = param == null ? 1 : param.getSourceYSubsampling();
        int xOffset = param == null ? 0 : param.getSubsamplingXOffset();
        int yOffset = param == null ? 0 : param.getSubsamplingYOffset();
        if (region.width <= xOffset || region.height <= yOffset) {
            throw new IIOException("Empty JPEG 2000 source region");
        }
        int width = 1 + (region.width - xOffset - 1) / xStep;
        int height = 1 + (region.height - yOffset - 1) / yStep;
        int bands = type.getNumBands();
        int bits = type.getBitsPerBand(0);
        int sampleBytes = bits <= 8 ? 1 : 2;
        long rowBytes = (long) width * bands * sampleBytes;
        if (rowBytes > J2k.MAX_BYTES / height) {
            throw new IIOException("JPEG 2000 source exceeds the encoder byte limit");
        }

        clearAbortRequest();
        processImageStarted(0);
        try (var arena = Arena.ofConfined()) {
            if (!abortRequested()) {
                var bufferedRaster = source instanceof BufferedImage buffered ? buffered.getRaster() : null;
                var samples = arena.allocate(rowBytes * height, 8);
                long offset = 0;
                for (int y = 0; y < height && !abortRequested(); y++) {
                    int sourceY = region.y + yOffset + y * yStep;
                    var raster = bufferedRaster == null
                            ? source.getData(new Rectangle(region.x, sourceY, region.width, 1)) : bufferedRaster;
                    for (int x = 0; x < width; x++) {
                        for (int c = 0; c < bands; c++) {
                            int value = raster.getSample(region.x + xOffset + x * xStep, sourceY, c);
                            if (sampleBytes == 1) {
                                samples.set(JAVA_BYTE, offset, (byte) value);
                            } else {
                                samples.set(J2k.SHORT_LE, offset, (short) value);
                            }
                            offset += sampleBytes;
                        }
                    }
                    processImageProgress(90f * (y + 1) / height);
                }
                if (!abortRequested()) {
                    J2k.api().write(stream, samples, width, height, bands, bits, arena);
                }
            }
        }
        if (abortRequested()) {
            processWriteAborted();
        } else {
            processImageComplete();
        }
    }
}