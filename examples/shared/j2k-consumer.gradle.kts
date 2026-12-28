import org.gradle.work.DisableCachingByDefault
import java.util.Locale
import javax.inject.Inject

@DisableCachingByDefault(because = "Copies local files into the application's staging directory")
abstract class StageJ2kNative @Inject constructor(
    private val fileSystemOperations: FileSystemOperations
) : DefaultTask() {
    @get:Internal abstract val downloadDirectory: DirectoryProperty
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val downloadedFiles: FileTree get() = downloadDirectory.get().asFileTree.matching {
        include(libraries.get().keys.map { "$it/**" })
    }
    @get:Input abstract val libraries: MapProperty<String, String>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun stage() {
        val downloads = downloadDirectory.get()
        val targets = libraries.get()
        for ((platform, filename) in targets) {
            val binary = downloads.file("$platform/$filename").asFile
            if (!binary.isFile) {
                val (os, arch) = platform.split('-', limit = 2)
                throw GradleException("Missing J2K library at $binary. Run ./download-j2k.sh --j2kversion 0.15.1 --os $os --arch $arch from the jpeg2000-imageio root, then retry.")
            }
        }

        fileSystemOperations.sync {
            for ((platform, filename) in targets) {
                val source = downloads.dir(platform)
                val nativeDir = "natives/$platform"
                from(source.file(filename)) { into(nativeDir) }
                from(source) {
                    include("LICENSE*", "NOTICE*", "licenses/**")
                    into("$nativeDir/notices")
                }
                from(source.dir("notices")) { into("$nativeDir/notices") }
            }
            into(destination)
        }
    }
}

val architecture = when (System.getProperty("os.arch").lowercase(Locale.ROOT)) {
    "arm64", "aarch64" -> "aarch64"
    "x86_64", "amd64" -> "x86_64"
    else -> System.getProperty("os.arch").lowercase(Locale.ROOT)
}
val os = System.getProperty("os.name").lowercase(Locale.ROOT)
val system = when {
    os.startsWith("mac") -> "macos"
    os.startsWith("linux") -> "linux"
    os.startsWith("windows") -> "windows"
    else -> os
}
val platform = "$system-$architecture"
val libraryNames = mapOf("macos" to "libj2k.1.dylib", "linux" to "libj2k.so.1", "windows" to "j2k.dll")

val imageIoVersion = providers.gradleProperty("jpeg2000Version").orElse("0.1.0-SNAPSHOT")

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    add("implementation", "com.dua3.imageio:jpeg2000-imageio:${imageIoVersion.get()}")
}

val projectDir = layout.projectDirectory
extensions.configure<SourceSetContainer> {
    named("main") { java.srcDir(projectDir.dir("../shared/src/main/java")) }
}

tasks.withType<StageJ2kNative>().configureEach {
    group = "build"
    downloadDirectory.set(projectDir.dir("../../bin"))
}

tasks.register<StageJ2kNative>("stageJ2kNative") {
    description = "Stages the downloaded host J2K library and third-party notices."
    libraries.put(platform, libraryNames[system] ?: error("No J2K library filename is defined for OS '$os'"))
    destination.set(layout.buildDirectory.dir("staged-j2k"))
}

tasks.register<StageJ2kNative>("stageFatJarJ2kNatives") {
    description = "Stages J2K for macOS ARM64, Windows x64 and Linux x64."
    libraries.set(mapOf(
        "macos-aarch64" to libraryNames.getValue("macos"),
        "windows-x86_64" to libraryNames.getValue("windows"),
        "linux-x86_64" to libraryNames.getValue("linux")
    ))
    destination.set(layout.buildDirectory.dir("staged-fat-jar-j2k"))
}