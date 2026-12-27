package com.dua3.jpeg2000.imageio;

import org.jspecify.annotations.Nullable;

import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.spi.ImageWriterSpi;
import javax.imageio.stream.ImageOutputStream;
import java.awt.color.ColorSpace;
import java.awt.image.DataBuffer;
import java.util.Arrays;
import java.util.Locale;

/** ImageIO provider for lossless JPEG 2000 (JP2) output. */
public final class Jpeg2000WriterSpi extends ImageWriterSpi {
    /** Creates the JPEG 2000 writer provider. */
    public Jpeg2000WriterSpi() {
        super("dua3", "1.0", new String[]{"JPEG 2000", "JPEG2000", "JP2"}, new String[]{"jp2"},
                new String[]{"image/jp2"}, Jpeg2000Writer.class.getName(), new Class<?>[]{ImageOutputStream.class},
                new String[]{Jpeg2000ReaderSpi.class.getName()},
                false, null, null, null, null, false, null, null, null, null);
    }

    @Override
    public boolean canEncodeImage(ImageTypeSpecifier type) {
        var color = type.getColorModel();
        var model = type.getSampleModel();
        var space = color.getColorSpace();
        int bands = model.getNumBands();
        int bits = model.getSampleSize(0);
        int dataType = model.getDataType();
        return !color.hasAlpha() && (bands == 1 && space == ColorSpace.getInstance(ColorSpace.CS_GRAY)
                || bands == 3 && space.isCS_sRGB())
                && (dataType == DataBuffer.TYPE_BYTE || dataType == DataBuffer.TYPE_USHORT || dataType == DataBuffer.TYPE_INT)
                && bits >= 1 && bits <= 16 && Arrays.stream(model.getSampleSize()).allMatch(n -> n == bits);
    }

    @Override
    public ImageWriter createWriterInstance(@Nullable Object extension) {
        return new Jpeg2000Writer(this);
    }

    @Override
    public String getDescription(@Nullable Locale locale) {
        return "Lossless JPEG 2000 (JP2) writer (j2k)";
    }
}