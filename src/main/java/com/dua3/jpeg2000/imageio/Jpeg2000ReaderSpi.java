package com.dua3.jpeg2000.imageio;

import org.jspecify.annotations.Nullable;

import javax.imageio.ImageReader;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.util.Locale;

/** ImageIO provider for JPEG 2000 and HTJ2K input. */
public final class Jpeg2000ReaderSpi extends ImageReaderSpi {
    private static final byte[] CODESTREAM = {(byte) 0xff, 0x4f, (byte) 0xff, 0x51};
    private static final byte[] CONTAINER = {0, 0, 0, 12, 0x6a, 0x50, 0x20, 0x20, 0x0d, 0x0a, (byte) 0x87, 0x0a};
    private final int workers;

    /** Creates the JPEG 2000 reader provider using j2k's shared worker pool. */
    public Jpeg2000ReaderSpi() {
        this(0);
    }

    /**
     * Creates a reader provider with an explicit native worker count per decoder.
     * @param workers zero for j2k's shared pool, or 1–64 for a dedicated pool of that size
     */
    public Jpeg2000ReaderSpi(int workers) {
        super("dua3", "1.0", new String[]{"JPEG 2000", "JPEG2000", "JP2", "J2K", "HTJ2K", "JPH", "JHC"},
                new String[]{"jp2", "j2k", "j2c", "jph", "jhc"},
                new String[]{"image/jp2", "image/j2c", "image/jph", "image/jhc"},
                Jpeg2000Reader.class.getName(), new Class<?>[]{ImageInputStream.class},
                new String[]{Jpeg2000WriterSpi.class.getName()},
                false, null, null, null, null, false, null, null, null, null);
        if (workers < 0 || workers > 64) {
            throw new IllegalArgumentException("j2k workers must be between 0 and 64: " + workers);
        }
        this.workers = workers;
    }

    @Override
    public boolean canDecodeInput(@Nullable Object source) throws IOException {
        if (!(source instanceof ImageInputStream stream)) {
            return false;
        }
        stream.mark();
        try {
            int first = stream.read();
            byte[] signature = first == 0xff ? CODESTREAM : CONTAINER;
            if (first != Byte.toUnsignedInt(signature[0])) {
                return false;
            }
            for (int i = 1; i < signature.length; i++) {
                if (stream.read() != Byte.toUnsignedInt(signature[i])) {
                    return false;
                }
            }
            return true;
        } finally {
            stream.reset();
        }
    }

    @Override
    public ImageReader createReaderInstance(@Nullable Object extension) {
        return new Jpeg2000Reader(this, workers);
    }

    @Override
    public String getDescription(@Nullable Locale locale) {
        return "JPEG 2000 and HTJ2K reader (j2k)";
    }
}