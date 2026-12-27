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
    val downloadedFiles: FileTree get() = downloadDirectory.get().asFileTree
    @get:Input abstract val targetPlatform: Property<String>
    @get:Input abstract val library: Property<String>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    @TaskAction
    fun stage() {
        val source = downloadDirectory.get()
        val filename = library.get()
        val binary = source.file(filename).asFile
        if (!binary.isFile) {
            throw GradleException("Missing J2K library at $binary. Run ./download-j2k.sh from the repository root, then retry.")
        }

        val nativeDir = "natives/${targetPlatform.get()}"
        fileSystemOperations.sync {
            from(binary) { into(nativeDir) }
            from(downloadedFiles) {
                exclude(filename, "notices/**")
                into("$nativeDir/notices")
            }
            from(source.dir("notices")) { into("$nativeDir/notices") }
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
val libraryName = when (system) {
    "macos" -> "libj2k.1.dylib"
    "linux" -> "libj2k.so.1"
    "windows" -> "j2k.dll"
    else -> error("No J2K library filename is defined for OS '$os'")
}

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

tasks.register<StageJ2kNative>("stageJ2kNative") {
    group = "build"
    description = "Stages the downloaded host J2K library and third-party notices."
    downloadDirectory.set(projectDir.dir("../../bin/$platform"))
    targetPlatform.set(platform)
    library.set(libraryName)
    destination.set(layout.buildDirectory.dir("staged-j2k"))
}