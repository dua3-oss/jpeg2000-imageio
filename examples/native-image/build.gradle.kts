import java.util.Locale

plugins {
    application
    id("org.graalvm.buildtools.native") version "1.1.21"
}

apply(from = "../shared/j2k-consumer.gradle.kts")

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

application {
    mainClass.set("example.Jpeg2000RoundTrip")
}

graalvmNative {
    // Use the Native Image distribution selected through GRAALVM_HOME or JAVA_HOME.
    toolchainDetection.set(false)
    binaries.named("main") {
        imageName.set("jpeg2000-native")
        buildArgs.addAll("--no-fallback", "--enable-native-access=ALL-UNNAMED", "-Djava.awt.headless=true")
    }
}

val nativeImageHome = providers.environmentVariable("GRAALVM_HOME").orElse(providers.environmentVariable("JAVA_HOME"))
val needsAwtLoaderMarker = System.getProperty("os.name").lowercase(Locale.ROOT).startsWith("mac") &&
    nativeImageHome.orNull?.let { home ->
        val release = providers.fileContents(layout.projectDirectory.file("$home/release")).asText.orNull.orEmpty()
        release.lineSequence().any { it == "IMPLEMENTOR=\"BellSoft\"" } &&
            release.lineSequence().any { it.startsWith("GRAALVM_VERSION=") }
    } == true

val awtLoaderMarker = if (needsAwtLoaderMarker) {
    val source = layout.projectDirectory.file("src/main/c/awt_loader_marker.c")
    val marker = layout.buildDirectory.file("awt-loader/libawt_lwawt.dylib")
    val buildMarker = tasks.register<Exec>("buildAwtLoaderMarker") {
        inputs.file(source)
        outputs.file(marker)
        val output = marker.get().asFile
        doFirst { output.parentFile.mkdirs() }
        commandLine("cc", "-dynamiclib", source.asFile, "-o", output)
    }
    files(marker).builtBy(buildMarker)
} else {
    files()
}

tasks.register<Sync>("packageNative") {
    group = "distribution"
    description = "Packages the native executable with the downloaded J2K library and third-party notices."
    dependsOn("stageJ2kNative")
    from(tasks.named("nativeCompile"))
    from(awtLoaderMarker) { duplicatesStrategy = DuplicatesStrategy.EXCLUDE }
    from(layout.buildDirectory.dir("staged-j2k"))
    into(layout.buildDirectory.dir("dist"))
}