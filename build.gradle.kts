import com.dua3.cabe.processor.Configuration
import org.gradle.internal.extensions.stdlib.toDefaultLowerCase
import java.io.OutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("java-library")
    id("jvm-test-suite")
    id("maven-publish")
    id("version-catalog")
    id("signing")
    id("idea")
    alias(libs.plugins.jdk)
    alias(libs.plugins.test.logger)
    alias(libs.plugins.spotbugs)
    alias(libs.plugins.cabe)
}

group = "com.dua3.jpeg2000"
version = libs.versions.projectVersion.get()
description = "JPEG 2000 ImageIO library backed by j2k."

val jdkVersion = libs.versions.jdkVersion.get().toInt()

@UntrackedTask(because = "The local archive is reused only after checking its SHA-256 digest")
abstract class DownloadJ2k : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputFile abstract val archive: RegularFileProperty

    @TaskAction
    fun download() {
        val output = archive.get().asFile.toPath()
        val expected = sha256.get()
        if (Files.exists(output)) {
            val actual = sha256Of(output)
            if (actual.equals(expected, ignoreCase = true)) {
                return
            }
            logger.warn("SHA-256 mismatch for $output: expected $expected, got $actual; re-downloading")
        }

        val source = URI.create(url.get()).toURL().openConnection().apply {
            connectTimeout = 15_000
            readTimeout = 60_000
        }
        Files.createDirectories(output.parent)
        val partial = Files.createTempFile(output.parent, "j2k-", ".part")
        try {
            source.getInputStream().use { input ->
                Files.copy(input, partial, StandardCopyOption.REPLACE_EXISTING)
            }
            val actual = sha256Of(partial)
            check(actual.equals(expected, ignoreCase = true)) {
                "SHA-256 mismatch for ${url.get()}: expected $expected, got $actual"
            }
            Files.move(partial, output, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(partial)
        }
    }

    private fun sha256Of(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(path), digest).use { input ->
            input.transferTo(OutputStream.nullOutputStream())
        }
        return HexFormat.of().formatHex(digest.digest())
    }
}

data class J2kPackage(val platform: String, val library: String, val sha256: String, val url: String? = null)

val j2kVersion = libs.versions.j2k.get()
// Digests from the GitHub release assets for the version above.
val j2kPackages = mutableListOf(
    J2kPackage("linux-x86_64", "lib/libj2k.so.1", "0db5049ea306edc0fec71a6a19dd0686cad93046f1c8c83f6e00ea000a62f6ec"),
    J2kPackage("linux-aarch64", "lib/libj2k.so.1", "c678c8388c983c11d0bfe1856c4ef5caef0832fc145828bcf555f537be9e27c8"),
    J2kPackage("macos-aarch64", "lib/libj2k.1.dylib", "decdbccda0af61f8c8e2b6fd9dcb81c7d89631374ffb58a6ebfe7631a08b38bb"),
    J2kPackage("windows-x86_64", "bin/j2k.dll", "0e9395c6ecdbe82f58f7cededfb823e59113d4a2e32b8d1e40a9ce32fef5d0e2"),
)

// Upstream does not publish a Windows ARM64 package in this release.
val windowsArmUrl = providers.gradleProperty("j2kWindowsArm64Url").orNull
val windowsArmDigest = providers.gradleProperty("j2kWindowsArm64Sha256").orNull
require((windowsArmUrl == null) == (windowsArmDigest == null)) {
    "Set both j2kWindowsArm64Url and j2kWindowsArm64Sha256 to package Windows ARM64."
}
if (windowsArmUrl != null && windowsArmDigest != null) {
    require(windowsArmDigest.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid j2kWindowsArm64Sha256" }
    j2kPackages += J2kPackage("windows-aarch64", "bin/j2k.dll", windowsArmDigest, windowsArmUrl)
}

val nativePaths = j2kPackages.map { "META-INF/j2k/${it.platform}/${it.library.substringAfterLast('/')}" }
val nativeResources = tasks.register<Sync>("packageJ2kNatives") {
    group = "native"
    description = "Packages the J2K native libraries and license notices as JAR resources."
    into(layout.buildDirectory.dir("generated/j2k-resources"))
    includeEmptyDirs = false
    val paths = nativePaths
    val outputDir = destinationDir
    doLast {
        for (path in paths) {
            check(outputDir.resolve(path).isFile) { "Missing j2k release library: $path" }
        }
    }
}

for ((platform, library, sha256, url) in j2kPackages) {
    val windows = platform.startsWith("windows-")
    val packageName = "j2k-c-$j2kVersion-$platform"
    val filename = "$packageName.${if (windows) "zip" else "tar.gz"}"
    val download = tasks.register<DownloadJ2k>("downloadJ2k-$platform") {
        group = "native"
        description = "Verifies or downloads the J2K native archive for $platform."
        this.url.set(url ?: "https://github.com/frames-sg/j2k/releases/download/v$j2kVersion/$filename")
        this.sha256.set(sha256)
        archive.set(layout.buildDirectory.file("j2k-downloads/$filename"))
    }
    val archive = download.flatMap { it.archive }
    val contents = if (windows) zipTree(archive) else tarTree(archive)
    nativeResources.configure {
        dependsOn(download)
        from(contents) {
            include("*/$library", "*/LICENSE*", "*/NOTICES.md", "*/licenses/**")
            eachFile {
                val entry = relativePath.segments.drop(1).joinToString("/")
                val target = if (entry == library) library.substringAfterLast('/') else entry
                path = "META-INF/j2k/$platform/$target"
            }
        }
    }
}

tasks.processResources {
    from(nativeResources)
}

fun isDevelopmentVersion(versionString: String): Boolean {
    val v = versionString.toDefaultLowerCase()
    val markers = listOf("snapshot", "alpha", "beta")
    return markers.any { marker -> v.contains("-$marker") || v.contains(".$marker") }
}

val isReleaseVersion = !isDevelopmentVersion(project.version.toString())
val isSnapshot = project.version.toString().toDefaultLowerCase().contains("snapshot")

jdk {
    version = rootProject.libs.versions.jdkVersion.get().toInt()
    langVersion = rootProject.libs.versions.jdkVersion.get().toInt()
    vendor = JvmVendorSpec.BELLSOFT
}

java {
    dependencyLocking {
        lockAllConfigurations()
    }

    withJavadocJar()
    withSourcesJar()
}

cabe {
    if (isReleaseVersion) {
        config.set(Configuration.parse("publicApi=THROW_NPE:privateApi=ASSERT:strict=true"))
    } else {
        config.set(Configuration.DEVELOPMENT.withStrict(true))
    }
}

dependencies {
    implementation(rootProject.libs.jspecify)
    implementation(platform(rootProject.libs.log4j.bom))
    implementation(rootProject.libs.log4j.api)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<JavaCompile>().configureEach {
    group = group ?: "build"
    options.encoding = "UTF-8"
    options.release.set(jdkVersion)
}

tasks.withType<ProcessResources>().configureEach {
    group = group ?: "build"
}

tasks.compileJava {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:-module"))
    options.javaModuleVersion.set(project.version.toString())
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("-ea", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
}

for ((component, extension) in mapOf("Module" to "iml", "Project" to "ipr", "Workspace" to "iws")) {
    tasks.named("idea$component") {
        group = "IDE"
    }
    tasks.named("cleanIdea$component") {
        group = "IDE"
        description = "Deletes the generated IntelliJ IDEA .$extension file."
    }
}

tasks.named("prepareKotlinBuildScriptModel") {
    group = "IDE"
    description = "Prepares the Kotlin build script model for IDE import."
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            pom {
                name.set(project.name)
                description.set(project.description)
            }
        }
    }
}
