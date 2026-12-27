package com.dua3.jpeg2000.imageio;

import java.util.Locale;

record NativeLoadConfig(String os, String arch, String filename) {
    static NativeLoadConfig current() {
        var osName = System.getProperty("os.name", "unknown").toLowerCase(Locale.ROOT);
        var os = osName.startsWith("windows") ? "windows" : osName.startsWith("mac") ? "macos" : osName;
        var archName = System.getProperty("os.arch", "unknown").toLowerCase(Locale.ROOT);
        var arch = switch (archName) {
            case "amd64", "x86_64" -> "x86_64";
            case "arm64", "aarch64" -> "aarch64";
            default -> archName;
        };
        var filename = switch (os) {
            case "linux" -> "libj2k.so.1";
            case "macos" -> "libj2k.1.dylib";
            case "windows" -> "j2k.dll";
            default -> "unavailable";
        };
        return new NativeLoadConfig(os, arch, filename);
    }

    String platform() {
        return os + "-" + arch;
    }
}