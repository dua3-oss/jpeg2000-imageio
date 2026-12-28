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
import org.jreleaser.model.Signing
import java.nio.file.Files
import java.time.Duration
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
    else -> providers.systemProperty("os.arch").get()
}
val hostPlatform = "$hostOs-$hostArch"
val libraryName = when (hostOs) {
    "macos" -> "libj2k.1.dylib"
    "linux" -> "libj2k.so.1"
    "windows" -> "j2k.dll"
    else -> "unavailable"
}
val downloadedLibrary = layout.projectDirectory.file("bin/$hostPlatform/$libraryName")
val sidecarDirectory = "natives/$hostPlatform"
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

fun installTestFixture(task: String, includeNative: Boolean) = tasks.register<Sync>("install${task}Fixture") {
    val library = downloadedLibrary.asFile
    val downloadHint = "Missing $library. Run ./download-j2k.sh --j2kversion $j2kVersion first."
    val sidecars = sidecarDirectory
    group = "verification"
    description = "Installs the Java JAR${if (includeNative) " and the pre-downloaded j2k library" else ""} for $task."
    from(libraryJar)
    into(layout.buildDirectory.dir("jvm-test/$task"))
    if (includeNative) {
        from(library) { into(sidecars) }
        doFirst { check(library.isFile) { downloadHint } }
    }
}

fun Test.useTestInstallation(install: TaskProvider<Sync>) {
    val installation = install.map { it.destinationDir }
    dependsOn(install, tasks.testClasses)
    inputs.dir(installation)
    val testJar = libraryJar.flatMap { jar -> installation.map { it.resolve(jar.asFile.name) } }
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = files(sourceSets.test.get().output, testJar, configurations.testRuntimeClasspath)
    jvmArgs("-ea", "-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED")
}

val unitFixture = installTestFixture("Test", includeNative = false)
val nativeFixture = installTestFixture("NativeTest", includeNative = true)

tasks.test {
    useJUnitPlatform { excludeTags("native") }
    useTestInstallation(unitFixture)
}

tasks.register<Test>("nativeTest") {
    group = "verification"
    description = "Runs JVM codec tests with the pre-downloaded j2k library for the current platform."
    useJUnitPlatform { includeTags("native") }
    useTestInstallation(nativeFixture)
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
    @get:InputFile abstract val nativeLibrary: RegularFileProperty
    @get:Input abstract val nativeDirectory: Property<String>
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
        fileSystemOperations.copy {
            from(nativeLibrary)
            into(output.resolve(nativeDirectory.get()))
        }

        execOperations.exec {
            commandLine(nikBin.resolve(javac), "--add-modules", "org.graalvm.nativeimage",
                "-d", classes, javaSource.get().asFile)
        }
        execOperations.exec {
            workingDir(output)
            val classpath = "$classes${File.pathSeparator}${consumerClasspath.asPath}"
            commandLine(nikBin.resolve(nativeImage), "--shared", "--no-fallback", "-Ob", "--enable-native-access=ALL-UNNAMED",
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
    consumerClasspath.from(libraryJar, configurations.runtimeClasspath)
    nativeLibrary.set(downloadedLibrary)
    nativeDirectory.set(sidecarDirectory)
    outputDirectory.set(layout.buildDirectory.dir("native-test/consumer"))
}

tasks.register<Exec>("nativeImageTest") {
    group = "verification"
    description = "Verifies JPEG 2000 round tripping from a Liberica NIK shared library with an installed sidecar."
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
    }
}

tasks.register("publishToStagingDirectory") {
    group = "publishing"
    description = "Publishes the ImageIO Java artifacts to a local staging repository for JReleaser."
    dependsOn("publishMavenPublicationToStagingDirectoryRepository")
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
            mode.set(Signing.Mode.COMMAND)
            armored.set(true)
            passphrase.set(providers.environmentVariable("SIGNING_PASSWORD"))
            verify.set(true)
            command {
                homeDir.set(providers.environmentVariable("JRELEASER_GPG_HOME"))
                keyName.set(providers.environmentVariable("SIGNING_KEY_ID"))
                defaultKeyring.set(true)
            }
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
