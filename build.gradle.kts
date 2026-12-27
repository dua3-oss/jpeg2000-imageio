import com.dua3.cabe.processor.Configuration
import com.dua3.gradle.jdkprovider.resolver.JdkResolver
import com.dua3.gradle.jdkprovider.types.JdkQuery
import com.dua3.gradle.jdkprovider.types.JdkQueryBuilder
import com.dua3.gradle.jdkprovider.types.VersionSpec
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.internal.extensions.stdlib.toDefaultLowerCase
import org.gradle.nativeplatform.platform.internal.DefaultNativePlatform
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import org.jreleaser.model.Active
import java.io.OutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.zip.ZipFile
import javax.inject.Inject

plugins {
    id("java-library")
    id("jvm-test-suite")
    id("maven-publish")
    id("version-catalog")
    id("idea")
    alias(libs.plugins.jdk)
    alias(libs.plugins.test.logger)
    alias(libs.plugins.spotbugs)
    alias(libs.plugins.cabe)
    alias(libs.plugins.jreleaser)
}

object Meta {
    const val GROUP = "com.dua3.imageio"
    const val DESCRIPTION = "JPEG 2000 ImageIO library backed by j2k."
    const val SCM = "https://github.com/dua3-oss/jpeg2000-imageio"
    const val INCEPTION_YEAR = "2026"
    const val LICENSE_NAME = "The Apache Software License, Version 2.0"
    const val LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0.txt"
    const val DEVELOPER_ID = "axh"
    const val DEVELOPER_NAME = "Axel Howind"
    const val DEVELOPER_EMAIL = "axh@dua3.com"
    const val ORGANIZATION_NAME = "dua3"
    const val ORGANIZATION_URL = "https://www.dua3.com"
}

val projectVersion = libs.versions.projectVersion.get()
val j2kVersion = libs.versions.j2k.get()
group = Meta.GROUP
version = projectVersion
description = Meta.DESCRIPTION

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

data class J2kPackage(val platform: String, val library: String, val sha256: String)

// Digests from the GitHub release assets for the version above.
val j2kPackages = listOf(
    J2kPackage("linux-x86_64", "lib/libj2k.so.1", "0db5049ea306edc0fec71a6a19dd0686cad93046f1c8c83f6e00ea000a62f6ec"),
    J2kPackage("macos-aarch64", "lib/libj2k.1.dylib", "decdbccda0af61f8c8e2b6fd9dcb81c7d89631374ffb58a6ebfe7631a08b38bb"),
    J2kPackage("windows-x86_64", "bin/j2k.dll", "0e9395c6ecdbe82f58f7cededfb823e59113d4a2e32b8d1e40a9ce32fef5d0e2"),
)

fun nativeArtifactId(platform: String) = "${project.name}-natives-$platform"

val nativeJars = j2kPackages.associate { (platform, library, sha256) ->
    val windows = platform.startsWith("windows-")
    val packageName = "j2k-c-$j2kVersion-$platform"
    val filename = "$packageName.${if (windows) "zip" else "tar.gz"}"
    val download = tasks.register<DownloadJ2k>("downloadJ2k-$platform") {
        group = "native"
        description = "Verifies or downloads the J2K native archive for $platform."
        url.set("https://github.com/frames-sg/j2k/releases/download/v$j2kVersion/$filename")
        this.sha256.set(sha256)
        archive.set(layout.buildDirectory.file("j2k-downloads/$filename"))
    }
    val archive = download.flatMap { it.archive }
    val contents = if (windows) zipTree(archive) else tarTree(archive)
    val resourceDir = "META-INF/j2k/$platform"
    val libraryName = library.substringAfterLast('/')
    val jar = tasks.register<Jar>("packageJ2kNatives-$platform") {
        group = "native"
        description = "Packages the J2K library and license notices for $platform in a resource JAR."
        archiveBaseName.set(nativeArtifactId(platform))
        archiveVersion.set(j2kVersion)
        includeEmptyDirs = false
        // Cabe adds instrumented Java classes to Jar tasks in this project.
        exclude("**/*.class")
        manifest.attributes("Automatic-Module-Name" to "com.dua3.jpeg2000.imageio.natives.${platform.replace('-', '.')}")
        dependsOn(download)
        from(contents) {
            include("*/$library", "*/LICENSE*", "*/NOTICES.md", "*/licenses/**")
            eachFile {
                val entry = relativePath.segments.drop(1).joinToString("/")
                val target = if (entry == library) libraryName else entry
                path = "$resourceDir/$target"
            }
        }
        doLast {
            ZipFile(archiveFile.get().asFile).use {
                check(it.getEntry("$resourceDir/$libraryName") != null) {
                    "Missing j2k release library for $platform: $library"
                }
                check(it.entries().asSequence().none { entry -> entry.name.endsWith(".class") }) {
                    "Native resource JAR for $platform contains Java classes"
                }
            }
        }
    }
    platform to jar
}

val packageJ2kNatives = tasks.register("packageJ2kNatives") {
    group = "native"
    description = "Builds the resource JARs for all distributed J2K platforms."
    dependsOn(nativeJars.values)
}

tasks.assemble {
    dependsOn(packageJ2kNatives)
}

val nativeTestHost = DefaultNativePlatform.getCurrentOperatingSystem()
val hostOs = when {
    nativeTestHost.isMacOsX -> "macos"
    nativeTestHost.isWindows -> "windows"
    nativeTestHost.isLinux -> "linux"
    else -> "unsupported"
}
val hostArch = when (providers.systemProperty("os.arch").orNull) {
    "amd64", "x86_64" -> "x86_64"
    "arm64", "aarch64" -> "aarch64"
    else -> "unsupported"
}
val hostNativeJar = nativeJars["$hostOs-$hostArch"]?.flatMap { it.archiveFile }
val libraryJar = tasks.jar.flatMap { it.archiveFile }

fun isDevelopmentVersion(versionString: String): Boolean {
    val v = versionString.toDefaultLowerCase()
    val markers = listOf("snapshot", "alpha", "beta")
    return markers.any { marker -> v.contains("-$marker") || v.contains(".$marker") }
}

val isReleaseVersion = !isDevelopmentVersion(projectVersion)
val isSnapshot = projectVersion.contains("snapshot", ignoreCase = true)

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

tasks.javadoc {
    (options as StandardJavadocDocletOptions).addBooleanOption("-no-fonts", true)
}

tasks.named<Jar>("javadocJar") {
    exclude("**/*.class")
}

tasks.withType<Jar>().configureEach {
    from(layout.projectDirectory.file("LICENSE")) {
        into("META-INF")
    }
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
    options.javaModuleVersion.set(projectVersion)
}

tasks.test {
    useJUnitPlatform()
    classpath = files(sourceSets.test.get().output, libraryJar, configurations.testRuntimeClasspath)
    hostNativeJar?.let { classpath += files(it) }
    jvmArgs("-ea", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
}

@DisableCachingByDefault(because = "The build uses the host C toolchain and system libraries")
abstract class BuildNativeTestConsumer @Inject constructor(
    private val execOperations: ExecOperations,
    private val fileSystemOperations: FileSystemOperations
) : DefaultTask() {
    @get:Internal abstract val nikHome: DirectoryProperty
    @get:InputFile val nikRelease: Provider<RegularFile> get() = nikHome.file("release")
    @get:InputFile abstract val javaSource: RegularFileProperty
    @get:InputFile abstract val runnerSource: RegularFileProperty
    @get:Optional @get:InputFile abstract val awtMarkerSource: RegularFileProperty
    @get:Classpath abstract val consumerClasspath: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun build() {
        val host = DefaultNativePlatform.getCurrentOperatingSystem()
        val nikBin = nikHome.dir("bin").get().asFile
        val output = outputDirectory.get().asFile
        val classes = output.resolve("classes")
        val imageName = "jpeg2000_probe"
        val javac = if (host.isWindows) "javac.exe" else "javac"
        val nativeImage = if (host.isWindows) "native-image.cmd" else "native-image"

        fileSystemOperations.delete { delete(output) }
        Files.createDirectories(classes.toPath())

        execOperations.exec {
            commandLine(nikBin.resolve(javac), "--add-modules", "org.graalvm.nativeimage",
                "-d", classes, javaSource.get().asFile)
        }
        execOperations.exec {
            workingDir(output)
            val classpath = "$classes${File.pathSeparator}${consumerClasspath.asPath}"
            commandLine(nikBin.resolve(nativeImage), "--shared", "--no-fallback", "-Ob",
                "-cp", classpath, "-o", imageName)
        }

        val source = runnerSource.get().asFile
        execOperations.exec {
            workingDir(output)
            if (host.isWindows) {
                commandLine("cl", "/nologo", "/W4", "/I.", source, "$imageName.lib", "/Fe:roundtrip.exe")
            } else {
                val library = if (host.isMacOsX) "$imageName.dylib" else "$imageName.so"
                commandLine("cc", "-std=c11", "-Wall", "-Wextra", "-Werror", "-I", output,
                    source, output.resolve(library), "-Xlinker", "-rpath", "-Xlinker", output, "-o", "roundtrip")
            }
        }

        awtMarkerSource.orNull?.let { marker ->
            val loaderMarker = output.resolve("libawt_lwawt.dylib")
            if (!loaderMarker.exists()) {
                execOperations.exec {
                    commandLine("cc", "-dynamiclib", marker.asFile, "-o", loaderMarker)
                }
            }
        }
    }
}

// Use the same Liberica NIK Standard selection as doc-app's native editor build.
val offline = gradle.startParameter.isOffline
val libericaNikHome = layout.dir(providers.provider {
    val query = JdkQueryBuilder.builder()
        .versionSpec(VersionSpec.parse(jdkVersion.toString()))
        .vendorSpec(JvmVendorSpec.BELLSOFT)
        .nativeImageCapable(true)
        .javaFxBundled(false)
        .build()
    val resolver = object : JdkResolver() {
        override fun findDiscoPackages(query: JdkQuery) = super.findDiscoPackages(query)
            .filter { it.filename().startsWith("bellsoft-liberica-vm-openjdk") }
    }
    resolver.resolve(query, offline).orElseThrow {
        GradleException("No matching BellSoft Liberica NIK Standard installation for Java $jdkVersion")
    }.jdkHome().toFile()
})

val nativeTestSource = layout.projectDirectory.dir("src/nativeTest")
val buildNativeTestConsumer = tasks.register<BuildNativeTestConsumer>("buildNativeTestConsumer") {
    group = "verification"
    description = "Builds the native ImageIO round-trip test consumer for the host platform."
    nikHome.set(libericaNikHome)
    nikHome.finalizeValueOnRead()
    javaSource.set(nativeTestSource.file("java/com/dua3/jpeg2000/nativetest/NativeImageRoundTrip.java"))
    runnerSource.set(nativeTestSource.file("c/roundtrip.c"))
    if (nativeTestHost.isMacOsX) {
        awtMarkerSource.set(nativeTestSource.file("c/awt_lwawt_stub.c"))
    }
    // Use the same split JARs as a Maven consumer.
    consumerClasspath.from(libraryJar, configurations.runtimeClasspath)
    hostNativeJar?.let { consumerClasspath.from(it) }
    outputDirectory.set(layout.buildDirectory.dir("native-test/consumer"))
}

tasks.register<Exec>("nativeImageTest") {
    group = "verification"
    description = "Links the Java and host resource JARs into a Liberica NIK shared library and verifies JPEG 2000 round tripping."
    dependsOn(buildNativeTestConsumer)

    val consumer = buildNativeTestConsumer.flatMap { it.outputDirectory }
    val input = layout.projectDirectory.file("src/test/resources/com/dua3/jpeg2000/imageio/gradient.j2k").asFile
    val output = layout.buildDirectory.file("native-test/roundtrip.jp2").get().asFile
    val runner = consumer.get().file(if (nativeTestHost.isWindows) "roundtrip.exe" else "roundtrip").asFile
    inputs.dir(consumer)
    inputs.file(input)
    outputs.file(output)
    outputs.upToDateWhen { false }
    timeout.set(Duration.ofMinutes(1))

    workingDir(consumer.get().asFile)
    commandLine(runner, input, output)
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

val stagingDirectory = layout.buildDirectory.dir("staging-deploy/$projectVersion")

// Maven Central expects sources and Javadoc JARs even for resource-only artifacts.
val nativeDocumentation = listOf("sources", "javadoc").map { classifier ->
    tasks.register<Jar>("native-${classifier}Jar") {
        group = "build"
        description = "Packages the README for the native resource publications' $classifier artifact."
        archiveBaseName.set("${project.name}-natives")
        archiveVersion.set(j2kVersion)
        archiveClassifier.set(classifier)
        exclude("**/*.class")
        from("README.md")
    }
}

fun MavenPom.describe(artifact: String, summary: String) {
    name.set(artifact)
    description.set(summary)
    url.set(Meta.SCM)
    inceptionYear.set(Meta.INCEPTION_YEAR)

    licenses {
        license {
            name.set(Meta.LICENSE_NAME)
            url.set(Meta.LICENSE_URL)
        }
    }

    developers {
        developer {
            id.set(Meta.DEVELOPER_ID)
            name.set(Meta.DEVELOPER_NAME)
            email.set(Meta.DEVELOPER_EMAIL)
            organization.set(Meta.ORGANIZATION_NAME)
            organizationUrl.set(Meta.ORGANIZATION_URL)
        }
    }

    scm {
        connection.set("scm:git:${Meta.SCM}")
        developerConnection.set("scm:git:${Meta.SCM}")
        url.set(Meta.SCM)
    }
}

class BomDependencyManagement(private val groupId: String, private val versions: Map<String, String>) : Action<XmlProvider> {
    override fun execute(xml: XmlProvider) {
        val dependencies = xml.asNode().appendNode("dependencyManagement").appendNode("dependencies")
        for ((artifact, version) in versions) {
            val dependency = dependencies.appendNode("dependency")
            dependency.appendNode("groupId", groupId)
            dependency.appendNode("artifactId", artifact)
            dependency.appendNode("version", version)
        }
    }
}

val managedVersions = mapOf(project.name to projectVersion) +
    nativeJars.keys.associate { nativeArtifactId(it) to j2kVersion }

publishing {
    repositories {
        maven {
            name = "stagingDirectory"
            url = stagingDirectory.get().asFile.toURI()
        }
    }

    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            pom.describe(artifactId, Meta.DESCRIPTION)
        }
        for ((platform, jar) in nativeJars) {
            create<MavenPublication>("natives-$platform") {
                artifactId = nativeArtifactId(platform)
                version = j2kVersion
                artifact(jar)
                nativeDocumentation.forEach { artifact(it) }
                pom.describe(artifactId, "J2K native library and license notices for $platform.")
            }
        }
        create<MavenPublication>("bom") {
            artifactId = "${project.name}-bom"
            version = projectVersion
            pom.describe(artifactId, "Compatible versions of the JPEG 2000 ImageIO Java and native artifacts.")
            pom.packaging = "pom"
            pom.withXml(BomDependencyManagement(Meta.GROUP, managedVersions))
        }
    }
}

tasks.register("publishToStagingDirectory") {
    group = "publishing"
    description = "Publishes the Java JAR, native resource JARs, and BOM to a local staging repository for JReleaser."
    dependsOn("publishAllPublicationsToStagingDirectoryRepository")
}

jreleaser {
    project {
        name.set(rootProject.name)
        version.set(projectVersion)
        description.set(Meta.DESCRIPTION)
        inceptionYear.set(Meta.INCEPTION_YEAR)
        authors.set(listOf(Meta.DEVELOPER_NAME))
        license.set("Apache-2.0")
        links {
            homepage.set(Meta.SCM)
        }
    }

    release {
        github {
            repoOwner.set("dua3-oss")
        }
    }

    signing {
        active.set(Active.RELEASE)
        pgp {
            armored.set(true)
        }
    }

    if (!isSnapshot) {
        deploy {
            maven {
                mavenCentral {
                    create("release-deploy") {
                        active.set(Active.RELEASE)
                        url.set("https://central.sonatype.com/api/v1/publisher")
                        stagingRepository(stagingDirectory.get())
                        username.set(providers.environmentVariable("SONATYPE_USERNAME"))
                        password.set(providers.environmentVariable("SONATYPE_PASSWORD"))
                    }
                }
            }
        }
    }
}

if (isSnapshot) {
    tasks.named("jreleaserDeploy") {
        enabled = false
    }
}
