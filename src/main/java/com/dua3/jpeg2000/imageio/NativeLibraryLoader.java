package com.dua3.jpeg2000.imageio;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.SymbolLookup;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class NativeLibraryLoader {
    private NativeLibraryLoader() {
    }

    static J2k load(NativeLoadConfig config) throws J2kNativeLoadException {
        var probes = new ArrayList<String>();
        if (config.filename().equals("unavailable")) {
            throw failure(config, "Unsupported operating system", probes, null);
        }

        var candidates = new LinkedHashSet<Path>();
        ProcessHandle.current().info().command().map(Path::of).filter(Path::isAbsolute)
                .ifPresent(executable -> addExecutableCandidates(candidates, executable.normalize(), config));
        try {
            var source = NativeLibraryLoader.class.getProtectionDomain().getCodeSource();
            var location = source == null ? null : source.getLocation();
            if (location != null && "file".equals(location.getProtocol())) {
                var jar = Path.of(location.toURI()).normalize();
                var directory = jar.getParent();
                if (jar.isAbsolute() && directory != null && Files.isRegularFile(jar)) {
                    addCandidates(candidates, directory, config);
                }
            }
        } catch (IllegalArgumentException | URISyntaxException e) {
            probes.add("Java JAR location unavailable: " + e.getMessage());
        }

        for (var file : candidates) {
            try {
                var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile()) {
                    throw new IOException("not a regular file (symbolic links are not accepted)");
                }
                return new J2k(SymbolLookup.libraryLookup(file, Arena.global()));
            } catch (NoSuchFileException e) {
                probes.add(file + ": missing");
            } catch (IOException | RuntimeException | LinkageError e) {
                probes.add(file + ": permission denied or unloadable: " + e);
                throw failure(config, "First installed candidate could not be loaded; refusing fallback", probes, e);
            }
        }
        throw failure(config, "No installed candidate found", probes, null);
    }

    private static void addExecutableCandidates(Set<Path> candidates, Path executable, NativeLoadConfig config) {
        var directory = executable.getParent();
        var basename = executable.getFileName();
        if (directory == null || basename == null) {
            return;
        }
        var app = (switch (config.os()) {
            case "macos" -> directory.resolve("../app");
            case "linux" -> directory.resolve("../lib/app");
            case "windows" -> directory.resolve("app");
            default -> throw new AssertionError(config.os());
        }).normalize();
        var launcher = basename.toString();
        if (config.os().equals("windows") && launcher.toLowerCase(Locale.ROOT).endsWith(".exe")) {
            launcher = launcher.substring(0, launcher.length() - 4);
        }
        if (Files.isRegularFile(app.resolve(launcher + ".cfg"), LinkOption.NOFOLLOW_LINKS)) {
            addCandidates(candidates, app, config);
        }
        addCandidates(candidates, directory, config);
    }

    private static void addCandidates(Set<Path> candidates, Path directory, NativeLoadConfig config) {
        candidates.add(directory.resolve("natives").resolve(config.platform()).resolve(config.filename()));
        candidates.add(directory.resolve(config.filename()));
    }

    private static J2kNativeLoadException failure(NativeLoadConfig config, String problem, List<String> probes,
                                                 @Nullable Throwable cause) {
        return new J2kNativeLoadException("Cannot load j2k for " + config.platform() + ": " + problem
                + "; expected " + config.filename() + "."
                + "\nProbes: " + (probes.isEmpty() ? "none" : "\n  " + String.join("\n  ", probes))
                + "\nInstall a compatible upstream library (see download-j2k.sh) and enable native access with"
                + " --enable-native-access=com.dua3.jpeg2000.imageio (module path)"
                + " or --enable-native-access=ALL-UNNAMED (classpath).", cause);
    }
}