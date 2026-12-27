# JPEG 2000 ImageIO

A Java 25 ImageIO plugin backed by the [j2k](https://github.com/frames-sg/j2k)
C ABI through Java's Foreign Function & Memory API. It reads JP2, JPH, and
raw JPEG 2000/HTJ2K codestreams and writes lossless JP2 from unsigned grayscale
or sRGB images without alpha. The reader preserves native sample precision for
ordinary inputs and uses j2k's eight-bit sRGB conversion for supported embedded
ICC profiles. ImageIO metadata objects are not exposed.

## Build

Install Java 25, then run the Gradle wrapper from this directory:

```sh
./gradlew build
```

Gradle downloads and checksums the upstream C packages pinned in
`gradle/version.toml` and `build.gradle.kts`. It reuses archives in
`build/j2k-downloads` that match their published SHA-256 checksums and warns
before replacing a mismatched archive. Build outputs are in `build/libs`.
Use `./gradlew jar` to build just the Java JAR without fetching native archives,
or `./gradlew test` to test with only the matching host resource JAR. No Rust
toolchain is needed.

## Use

Import `com.dua3.imageio:jpeg2000-imageio-bom` at the project release version,
then declare dependencies on `jpeg2000-imageio` and the native resource JAR for
the **runtime JVM's** OS and architecture. The BOM selects the compatible
Java JAR (at this project's version) and native JARs (at the upstream j2k
version). It does not install any of them on its own. The Java JAR does not
pull in any native JARs transitively.

| Runtime JVM | Native artifact (group `com.dua3.imageio`) | Native module |
| --- | --- | --- |
| macOS ARM64 | `jpeg2000-imageio-natives-macos-aarch64` | `com.dua3.jpeg2000.imageio.natives.macos.aarch64` |
| Windows x64 | `jpeg2000-imageio-natives-windows-x86_64` | `com.dua3.jpeg2000.imageio.natives.windows.x86_64` |
| Linux x64 | `jpeg2000-imageio-natives-linux-x86_64` | `com.dua3.jpeg2000.imageio.natives.linux.x86_64` |

On Windows ARM64 you can use an x64 JVM under emulation with the Windows x64
JAR. No Linux ARM64 or Windows ARM64 JAR is published. For platform-specific
distributions, include only the matching native JAR. For a shared classpath
distribution, you can include multiple native JARs; the loader selects the one
matching the running JVM.

### Gradle (Kotlin DSL)

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("com.dua3.imageio:jpeg2000-imageio-bom:<project-version>"))
    implementation("com.dua3.imageio:jpeg2000-imageio")
    runtimeOnly("com.dua3.imageio:jpeg2000-imageio-natives-macos-aarch64")
}
```

### Maven

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>com.dua3.imageio</groupId>
            <artifactId>jpeg2000-imageio-bom</artifactId>
            <version>${jpeg2000-imageio.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
<dependencies>
    <dependency>
        <groupId>com.dua3.imageio</groupId>
        <artifactId>jpeg2000-imageio</artifactId>
    </dependency>
    <dependency>
        <groupId>com.dua3.imageio</groupId>
        <artifactId>jpeg2000-imageio-natives-macos-aarch64</artifactId>
        <scope>runtime</scope>
    </dependency>
</dependencies>
```

Set `jpeg2000-imageio.version` to the project release version in your POM's
`properties`. Both examples select macOS ARM64; substitute the artifact for
your target from the table above.

### Running the application

On the classpath, include the Java JAR, its dependencies, and the selected
native JAR. Start Java with `--enable-native-access=ALL-UNNAMED`.

On the module path, include the same JARs and explicitly resolve the Java and
native modules. For example, for macOS ARM64, pass these JVM options:

```text
--add-modules=com.dua3.jpeg2000.imageio,com.dua3.jpeg2000.imageio.natives.macos.aarch64
--enable-native-access=com.dua3.jpeg2000.imageio
```

ImageIO discovers the providers automatically in both cases:

```java
BufferedImage image = ImageIO.read(new File("input.jp2"));
ImageIO.write(image, "JP2", new File("lossless.jp2"));
```

The plugin extracts the library for the running JVM's architecture to
`java.io.tmpdir`, which must permit native library loading. Native error details
are reported in `IIOException` and at `DEBUG` through the Log4j 2 API; native
decode warning flags are logged at `WARN`. Applications choose the logging backend.

## Native Image

The Java JAR carries Native Image metadata for the j2k resources and FFM
downcalls. Include the runtime target's resource JAR on the image build
classpath. Native consumers can use the standard ImageIO API.

Run `./gradlew nativeImageTest` on one of the distributed platforms with
the C toolchain required by Liberica NIK. Gradle resolves the Java 25 NIK,
builds a shared library from a separate consumer of the published JARs, and
links it into a C test program. The test decodes an independent JPEG 2000
codestream and checks every pixel before and after writing a lossless JP2.
On macOS, the test supplies the AWT loader marker required by Liberica NIK.

## Publishing

Set a release version in `gradle/version.toml` before preparing a Maven Central
release. Run `./gradlew build publishToStagingDirectory` to stage all publications
under `build/staging-deploy/<project-version>`. For local consumption, point
your build at that Maven repository or use `./gradlew publishToMavenLocal`.
Snapshots can be staged locally. Central deployment is release-only. Start
with an empty staging directory for the release. If the native artifacts for
the pinned j2k version are already on Central, stage only the Java JAR and BOM:

```sh
./gradlew build publishMavenPublicationToStagingDirectoryRepository \
    publishBomPublicationToStagingDirectoryRepository
```

Provide the Maven Central Portal token through `SONATYPE_USERNAME` and
`SONATYPE_PASSWORD`. Set `JRELEASER_GPG_SECRET_KEY` to the ASCII-armored PGP
private key and `JRELEASER_GPG_PASSPHRASE` to its passphrase. Publish the
corresponding public key to a Maven Central–supported keyserver.

Run `./gradlew --no-configuration-cache jreleaserDeploy --dryrun` to inspect
the release bundle under `build/jreleaser`. Run
`./gradlew --no-configuration-cache jreleaserDeploy` to publish the staged
release to Maven Central.
