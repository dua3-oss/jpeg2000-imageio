package com.dua3.jpeg2000.imageio;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import javax.imageio.IIOException;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Rectangle;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Locale;

final class J2k {
    static final int MAX_BYTES = 512 * 1024 * 1024;
    static final int U8 = 1;
    static final int U16 = 2;
    static final int I16 = 3;
    static final ValueLayout.OfShort SHORT_LE = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private static final Logger LOGGER = LogManager.getLogger(J2k.class);
    private static final int ABI_VERSION = 1;
    private static final int ERROR_BYTES = 260;

    private final MethodHandle open;
    private final MethodHandle close;
    private final MethodHandle imageInfo;
    private final MethodHandle colorInfo;
    private final MethodHandle outputInfo;
    private final MethodHandle decode;
    private final MethodHandle planRegion;
    private final MethodHandle decodeRegion;
    private final MethodHandle encode;
    private final MethodHandle free;

    private J2k(SymbolLookup library) throws IIOException {
        int abi = call(bind(library, "j2k_abi_version", FunctionDescriptor.of(ValueLayout.JAVA_INT)));
        if (abi != ABI_VERSION) {
            throw new IIOException("Unsupported j2k C ABI version: " + abi);
        }

        // All packaged targets use 64-bit size_t, including Windows (LLP64).
        open = bind(library, "j2k_decoder_open", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        close = bind(library, "j2k_decoder_close", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        imageInfo = bind(library, "j2k_decoder_info", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        colorInfo = bind(library, "j2k_decoder_color_info", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        outputInfo = bind(library, "j2k_decoder_output_info", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        decode = bind(library, "j2k_decoder_decode_into", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
        planRegion = bind(library, "j2k_decoder_plan_region", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        decodeRegion = bind(library, "j2k_decoder_decode_region_into",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        encode = bind(library, "j2k_encode_lossless", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        free = bind(library, "j2k_buffer_free", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
    }

    private static final class Library {
        private static final Loaded RESULT = load();

        private static Loaded load() {
            var os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            var arch = switch (System.getProperty("os.arch", "").toLowerCase(Locale.ROOT)) {
                case "amd64", "x86_64" -> "x86_64";
                case "arm64", "aarch64" -> "aarch64";
                default -> "unsupported";
            };
            var platform = os.startsWith("windows") ? "windows" : os.startsWith("mac") ? "macos" : os;
            var target = platform + "-" + arch;
            var name = switch (target) {
                case "windows-x86_64" -> "j2k.dll";
                case "macos-aarch64" -> "libj2k.1.dylib";
                case "linux-x86_64" -> "libj2k.so.1";
                default -> "";
            };
            if (name.isEmpty()) {
                return new Loaded(null, new IIOException("Unsupported j2k platform: " + target));
            }
            try (var resource = J2k.class.getClassLoader().getResourceAsStream("META-INF/j2k/" + target + "/" + name)) {
                if (resource == null) {
                    throw new IIOException("Missing j2k native library for " + target
                            + "; add jpeg2000-imageio-natives-" + target + " to the runtime classpath or resolve it on the module path");
                }
                var dir = Files.createTempDirectory("jpeg2000-imageio-");
                var file = dir.resolve(name);
                dir.toFile().deleteOnExit();
                file.toFile().deleteOnExit();
                Files.copy(resource, file);
                return new Loaded(new J2k(SymbolLookup.libraryLookup(file, Arena.global())), null);
            } catch (IOException | IllegalArgumentException | IllegalCallerException | LinkageError e) {
                return new Loaded(null, e);
            }
        }
    }

    private record Loaded(@Nullable J2k api, @Nullable Throwable error) {}

    static J2k api() throws IIOException {
        var loaded = Library.RESULT;
        if (loaded.api() == null) {
            throw new IIOException("Cannot load j2k: " + loaded.error(), loaded.error());
        }
        return loaded.api();
    }

    private static MethodHandle bind(SymbolLookup library, String name, FunctionDescriptor desc) throws IIOException {
        return Linker.nativeLinker().downcallHandle(library.find(name)
                .orElseThrow(() -> new IIOException("Missing j2k C ABI symbol: " + name)), desc);
    }

    private static int call(MethodHandle method, Object... args) {
        try {
            return (int) method.invokeWithArguments(args);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    private static MemorySegment struct(Arena arena, int bytes) {
        var segment = arena.allocate(bytes, 8);
        segment.set(ValueLayout.JAVA_INT, 0, bytes);
        segment.set(ValueLayout.JAVA_INT, 4, ABI_VERSION);
        return segment;
    }

    private static void check(int code, MemorySegment error, String operation) throws IIOException {
        if (code != 0) {
            var message = error.getString(4);
            LOGGER.debug("j2k {} failed ({}): {}", operation, code, message);
            throw new IIOException("j2k " + operation + " failed (" + code + "): " + message);
        }
    }

    private static void logWarnings(MemorySegment info) {
        int warnings = info.get(ValueLayout.JAVA_INT, 56);
        if (warnings != 0) {
            LOGGER.warn("j2k decode warnings: 0x{}", () -> Integer.toHexString(warnings));
        }
    }

    Decoder open(byte[] data, Arena arena) throws IIOException {
        var handle = arena.allocate(ValueLayout.ADDRESS);
        var error = arena.allocate(ERROR_BYTES, 4);
        try (var input = Arena.ofConfined()) {
            var bytes = input.allocateFrom(ValueLayout.JAVA_BYTE, data);
            check(call(open, bytes, bytes.byteSize(), MemorySegment.NULL, handle, error), error, "open");
        }
        return new Decoder(handle, error);
    }

    record Size(int width, int height) {}

    record Output(int channels, int sampleType, int precision, int alpha, long stride, long bytes, boolean convertColor) {}

    final class Decoder implements AutoCloseable {
        private final MemorySegment handle;
        private final MemorySegment error;

        private Decoder(MemorySegment handle, MemorySegment error) {
            this.handle = handle;
            this.error = error;
        }

        private MemorySegment pointer() {
            return handle.get(ValueLayout.ADDRESS, 0);
        }

        Size size(Arena arena) throws IIOException {
            var info = struct(arena, 56); // j2k_image_info
            check(call(imageInfo, pointer(), info, error), error, "image info");
            int width = info.get(ValueLayout.JAVA_INT, 8);
            int height = info.get(ValueLayout.JAVA_INT, 12);
            if (width <= 0 || height <= 0) {
                throw new IIOException("Image dimensions are outside the ImageIO range");
            }
            return new Size(width, height);
        }

        private boolean needsColorConversion(Arena arena) throws IIOException {
            var info = struct(arena, 32); // j2k_color_info
            check(call(colorInfo, pointer(), info, error), error, "color info");
            return info.get(ValueLayout.JAVA_INT, 8) == 2; // J2K_COLOR_ICC
        }

        private MemorySegment options(@Nullable Rectangle region, boolean convertColor, Arena arena) {
            if (region == null && !convertColor) {
                return MemorySegment.NULL;
            }
            var options = struct(arena, convertColor ? 56 : 32); // j2k_operation_options or j2k_decode_options
            if (region != null) {
                options.set(ValueLayout.JAVA_INT, 8, region.x);
                options.set(ValueLayout.JAVA_INT, 12, region.y);
                options.set(ValueLayout.JAVA_INT, 16, region.width);
                options.set(ValueLayout.JAVA_INT, 20, region.height);
            }
            if (convertColor) {
                options.set(ValueLayout.JAVA_INT, 28, 1); // J2K_INTERPRETATION_SRGB8
            }
            return options;
        }

        Output layout(@Nullable Rectangle region, Arena arena) throws IIOException {
            boolean convertColor = needsColorConversion(arena);
            var options = options(region, convertColor, arena);
            MemorySegment info;
            if (convertColor) {
                var plan = struct(arena, 104); // j2k_region_plan with embedded j2k_output_info
                info = plan.asSlice(8, 64);
                info.set(ValueLayout.JAVA_INT, 0, 64);
                info.set(ValueLayout.JAVA_INT, 4, ABI_VERSION);
                check(call(planRegion, pointer(), options, plan, error), error, "color conversion plan");
            } else {
                info = struct(arena, 64); // j2k_output_info
                check(call(outputInfo, pointer(), options, info, error), error, "output info");
                logWarnings(info);
            }
            return new Output(info.get(ValueLayout.JAVA_INT, 24), info.get(ValueLayout.JAVA_INT, 28), info.get(ValueLayout.JAVA_INT, 32),
                    info.get(ValueLayout.JAVA_INT, 36), info.get(ValueLayout.JAVA_LONG, 40), info.get(ValueLayout.JAVA_LONG, 48), convertColor);
        }

        MemorySegment decode(Rectangle region, Output layout, Arena arena) throws IIOException {
            if (layout.bytes() <= 0 || layout.bytes() > MAX_BYTES) {
                throw new IIOException("JPEG 2000 output exceeds the decoder byte limit");
            }
            var output = arena.allocate(layout.bytes(), 8);
            var options = options(region, layout.convertColor(), arena);
            if (layout.convertColor()) {
                var info = struct(arena, 64);
                check(call(decodeRegion, pointer(), options, output, layout.bytes(), layout.stride(), info, error), error, "decode to sRGB");
                logWarnings(info);
            } else {
                check(call(decode, pointer(), options, output, layout.bytes(), layout.stride(), error), error, "decode");
            }
            return output;
        }

        @Override
        public void close() throws IIOException {
            check(call(close, handle, error), error, "close");
        }
    }

    void write(ImageOutputStream stream, MemorySegment samples, int width, int height, int bands, int bits, Arena arena)
            throws IOException {
        var options = struct(arena, 32); // j2k_encode_options
        options.set(ValueLayout.JAVA_INT, 8, width);
        options.set(ValueLayout.JAVA_INT, 12, height);
        options.set(ValueLayout.JAVA_INT, 16, bands);
        options.set(ValueLayout.JAVA_INT, 20, bits);
        options.set(ValueLayout.JAVA_INT, 24, 4); // J2K_ENCODE_FILE (JP2)
        var output = arena.allocate(ValueLayout.ADDRESS);
        var outputLength = arena.allocate(ValueLayout.JAVA_LONG);
        var error = arena.allocate(ERROR_BYTES, 4);
        check(call(encode, samples, samples.byteSize(), options, output, outputLength, error), error, "encode");
        var pointer = output.get(ValueLayout.ADDRESS, 0);
        long length = outputLength.get(ValueLayout.JAVA_LONG, 0);
        try {
            var bytes = pointer.reinterpret(length);
            var chunk = new byte[8192];
            var target = MemorySegment.ofArray(chunk);
            for (long offset = 0; offset < length;) {
                int count = (int) Math.min(chunk.length, length - offset);
                MemorySegment.copy(bytes, offset, target, 0, count);
                stream.write(chunk, 0, count);
                offset += count;
            }
        } finally {
            try {
                free.invokeExact(pointer, length);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
        }
    }
}