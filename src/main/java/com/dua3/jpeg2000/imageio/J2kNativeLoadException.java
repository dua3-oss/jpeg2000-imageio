package com.dua3.jpeg2000.imageio;

import org.jspecify.annotations.Nullable;

import javax.imageio.IIOException;
import java.io.Serial;

/** The JPEG 2000 native library could not be loaded from the application's installation. */
public final class J2kNativeLoadException extends IIOException {
    @Serial
    private static final long serialVersionUID = 1L;

    J2kNativeLoadException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}