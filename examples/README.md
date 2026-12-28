# JPEG 2000 ImageIO packaging examples

Each directory is a standalone Gradle Kotlin DSL build. All three run the same
headless smoke test: write a lossless JP2 with `ImageIO`, read it back through
SPI discovery, and compare every pixel. Success prints
`JPEG 2000 ImageIO round trip OK`.

Use Java 25 and Gradle 9.9.4 (or the producer's wrapper as shown below).
For jpackage and Native Image, build on the OS and architecture you plan to
distribute for, with a matching JDK and, for Native Image, a matching C
toolchain. The host `<platform>` names
the OS and architecture (for example, `macos-aarch64` or `linux-x86_64`). The
library filename depends only on the OS; the selected J2K release must provide
a native library for your platform.

| OS | Library |
| --- | --- |
| macOS | `libj2k.1.dylib` |
| Linux | `libj2k.so.1` |
| Windows | `j2k.dll` |

## Dependencies and local development

The Java dependency is `com.dua3.imageio:jpeg2000-imageio:0.1.0-SNAPSHOT`.
The examples look in Maven Local and Maven Central. Set
`-Pjpeg2000Version=<version>` to select another compatible Java release.

To install the current Java wrapper and get the matching native files, run
from the `jpeg2000-imageio` project root:

```sh
./gradlew publishMavenPublicationToMavenLocal
./download-j2k.sh --j2kversion 0.15.1
```

`./download-j2k.sh` without a version selects the latest release for the host.
The script verifies the official upstream archive digest before placing the
shared library and upstream notices in `bin/<platform>/`. On Windows, run the
download script in a Bash shell and use `gradlew.bat` in place of `./gradlew`
when running Gradle from Command Prompt or PowerShell.

Gradle copies each selected library into `natives/<platform>/` and keeps
the upstream notices alongside it in
`natives/<platform>/notices/`. Gradle does not download, extract, or verify
the native assets. Keep the shipped sidecar in a trusted installation
directory; do not make the installation writable by untrusted users or
substitute a library through the working directory or a search path.

To copy one example out of this repository, keep the relative layout. Copy the
chosen example, `examples/shared`, and the downloaded `bin/<platform>/` tree:

```text
consumer/
  bin/<platform>/
  examples/shared/
  examples/<chosen-example>/
```

Run `gradle -p examples/<chosen-example> <task>` from `consumer/`, or generate a
wrapper for the copied example and use it instead. There is no build dependency
on the producer project itself.

## Badass JLink + jpackage

Use a full JDK with `jlink` and `jpackage`. From the producer root:

```sh
./gradlew -p examples/jlink-jpackage jpackageImage
# macOS
"$PWD/examples/jlink-jpackage/build/jpackage/jpeg2000-jpackage.app/Contents/MacOS/jpeg2000-jpackage"
```

Use an absolute path to run the launcher from the generated application image:

| Host | Launcher relative to `examples/jlink-jpackage/build/jpackage/` | Native sidecar location relative to the launcher |
| --- | --- | --- |
| macOS | `jpeg2000-jpackage.app/Contents/MacOS/jpeg2000-jpackage` | `../app/natives/<platform>/libj2k.1.dylib` |
| Linux | `jpeg2000-jpackage/bin/jpeg2000-jpackage` | `../lib/app/natives/<platform>/libj2k.so.1` |
| Windows | `jpeg2000-jpackage/jpeg2000-jpackage.exe` | `app/natives/<platform>/j2k.dll` |

The launcher uses `--enable-native-access=com.dua3.jpeg2000.imageio` on
the module path. `jpackageImage` stages the sidecar before building the
application image. To build an installer instead, use `jpackage`: this
example selects DMG on macOS, DEB on Linux, and MSI on Windows. Install the
packaging tools required by your JDK for that format (for example, WiX for
MSI). The examples do not configure release signing. On macOS, sign the
final app bundle (including its native code), sign the installer as applicable,
and notarize and staple the final distributable before shipping. macOS
`jpackage` may ad-hoc sign its copy of the native library. Do not modify the
bundle after signing.

## GraalVM Native Build Tools

Select a Java 25 Native Image distribution with AWT and FFM support (for
example, Liberica Native Image Kit). Set `JAVA_HOME` to that distribution
before calling Gradle, and have the platform's C toolchain available (on
Windows, use the Visual Studio developer shell). The Java artifact supplies
its own ImageIO reachability and FFM metadata. From the producer root:

```sh
./gradlew -p examples/native-image packageNative
"$PWD/examples/native-image/build/dist/jpeg2000-native"
```

On Windows run `examples\native-image\build\dist\jpeg2000-native.exe` using its
absolute path.
Ship the whole `build/dist` directory: the executable finds the sidecar
under its own `natives/<platform>/` directory. `nativeCompile` alone only
builds the executable; it is not the distribution task. Native Image is built
on the classpath with `--enable-native-access=ALL-UNNAMED`.

On macOS with Liberica NIK, the example also builds a small
`libawt_lwawt.dylib` loader marker with `cc`: AWT is statically linked into
the executable, but this toolchain still opens that name. The marker does
not implement AWT and is only for this headless setup; don't copy it into
unrelated applications. Sign and notarize the final macOS distribution as
appropriate for how you ship it.

## Fat / uber JAR

Shadow merges `META-INF/services/*`, including both ImageIO providers. The
fat JAR does **not** contain the native libraries. Its distribution requires
and ships sidecars for macOS ARM64, Windows x64, and Linux x64 regardless of
the build host. From the producer root:

```sh
./download-j2k.sh --j2kversion 0.15.1 --os macos --arch aarch64
./download-j2k.sh --j2kversion 0.15.1 --os windows --arch x86_64
./download-j2k.sh --j2kversion 0.15.1 --os linux --arch x86_64
./gradlew -p examples/fat-jar packageFatJar
java --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -jar examples/fat-jar/build/dist/jpeg2000-all.jar
```

Ship the whole `build/dist` directory. The loader finds the matching sidecar under
`natives/<platform>/` next to the JAR, relative to the wrapper's code source,
not the process working directory.