# JPEG 2000 ImageIO

A Java 25 ImageIO plugin backed by the [j2k](https://github.com/frames-sg/j2k)
C ABI through Java's Foreign Function & Memory API. It reads JP2, JPH, and
raw JPEG 2000/HTJ2K codestreams and writes lossless JP2 from unsigned grayscale
or sRGB images without alpha. The reader preserves native sample precision for
ordinary inputs and uses j2k's eight-bit sRGB conversion for supported embedded
ICC profiles. ImageIO metadata objects are not exposed.

## Build

Install Java, hen run the Gradle wrapper from this directory:

```sh
./gradlew build
```

Gradle downloads and checksums the upstream C packages pinned in
`gradle/version.toml` and `build.gradle.kts`. It reuses archives in
`build/j2k-downloads` that match their published SHA-256 checksums and warns
before replacing a mismatched archive. The JAR includes the shared libraries
and upstream license notices for Linux x64 and ARM64, macOS ARM64, and Windows
x64. No Rust toolchain is needed for a default build.

The pinned upstream release does not ship a Windows ARM64 DLL. On Windows ARM,
use an x64 JVM under emulation, or provide a compatible ARM64 package built
from the same release. The optional ZIP should mirror the upstream layout
(`j2k-c-<version>-windows-aarch64/bin/j2k.dll`, with license files under the
same top-level directory). Include it with:

```sh
./gradlew build -Pj2kWindowsArm64Url="$ZIP_URL" -Pj2kWindowsArm64Sha256="$ZIP_SHA256"
```

## Use

The Maven artifact is `com.dua3.imageio:jpeg2000-imageio:<version>`.

Put the JAR and its dependencies on the classpath or module path. ImageIO
discovers the providers automatically. Enable native access for
`com.dua3.jpeg2000.imageio` on the module path or `ALL-UNNAMED` on the
classpath using `--enable-native-access`.

```java
BufferedImage image = ImageIO.read(new File("input.jp2"));
ImageIO.write(image, "JP2", new File("lossless.jp2"));
```

The plugin extracts the library for the running JVM's architecture to
`java.io.tmpdir`, which must permit native library loading. Native error details
are reported in `IIOException` and at `DEBUG` through the Log4j 2 API; native
decode warning flags are logged at `WARN`. Applications choose the logging backend.

## Native Image

The Maven JAR carries the Native Image metadata for the bundled j2k libraries
and their FFM downcalls. Native consumers can use the standard ImageIO API.

Run `./gradlew nativeImageTest` on a platform with a bundled j2k library and
the C toolchain required by Liberica NIK. Gradle resolves the Java 25 NIK,
builds a shared library from a separate consumer of the publication JAR, and
links it into a C test program. The test decodes an independent JPEG 2000
codestream and checks every pixel before and after writing a lossless JP2.
On macOS, the test supplies the AWT loader marker required by Liberica NIK.

## Publishing

Set a release version in `gradle/version.toml` before preparing a Maven Central
release. Run `./gradlew build publishToStagingDirectory` to stage the POM,
library, sources, and Javadoc under `build/staging-deploy/<version>`.
Snapshots can also be staged locally. Central deployment is release-only.

Provide the Maven Central Portal token through `SONATYPE_USERNAME` and
`SONATYPE_PASSWORD`. Set `JRELEASER_GPG_SECRET_KEY` to the ASCII-armored PGP
private key and `JRELEASER_GPG_PASSPHRASE` to its passphrase. Publish the
corresponding public key to a Maven Central–supported keyserver.

Run `./gradlew --no-configuration-cache jreleaserDeploy --dryrun` to inspect
the release bundle under `build/jreleaser`. Run
`./gradlew --no-configuration-cache jreleaserDeploy` to publish the staged
release to Maven Central.
