# JPEG 2000 ImageIO

A Java 25 ImageIO plugin backed by the [j2k](https://github.com/frames-sg/j2k)
C ABI through Java's Foreign Function & Memory API. It reads JP2, JPH, and
raw JPEG 2000/HTJ2K codestreams and writes lossless JP2 from unsigned grayscale
or sRGB images without alpha. The reader preserves native sample precision for
ordinary inputs and uses j2k's eight-bit sRGB conversion for supported embedded
ICC profiles. ImageIO metadata objects are not exposed.

## Java dependency and native download

Use Java 25 and `com.dua3.imageio:jpeg2000-imageio:<project-version>`.
This project publishes only the Java library. There is no native Maven
dependency or BOM. Install the shared library separately for the **target**
OS and architecture, using prebuilt binaries from the public
[j2k releases](https://github.com/frames-sg/j2k/releases).

With a POSIX shell (e.g. Git Bash on Windows) and Python 3.9 or newer:

```sh
./download-j2k.sh                                           # latest release for this machine
./download-j2k.sh --j2kversion 0.15.1                        # tested release for this machine
./download-j2k.sh --os linux --arch x86_64                   # latest release for Linux x64
./download-j2k.sh --os linux --arch all                      # all available Linux architectures
./download-j2k.sh --os all --arch all                        # all available OS/architecture pairs
```

Omit either `--os` or `--arch` to use that part of the current platform. Use
`macos`, `linux`, or `windows` for the OS; `aarch64` (`arm64`) and `x86_64`
(`amd64`, `x64`) are the current release architectures. A selection with no
published binaries prints a warning and leaves any existing files untouched.
The script uses GitHub's latest release by default; pin `--j2kversion` for
repeatable deployments. This wrapper was tested with j2k `0.15.1` and checks
the C ABI version and required symbols when it loads the library.

The script verifies each archive against the SHA-256 published in GitHub's
release metadata, then installs the shared library and upstream license
notices in `bin/<platform>/` beside the script. On a download or verification
error it exits nonzero and does not install the failed archive. Use a clean
download directory when changing versions if you want to avoid retaining old
notices or platforms no longer available in the selected release.

| Platform | `<platform>` | Shared library |
| --- | --- | --- |
| macOS ARM64 | `macos-aarch64` | `libj2k.1.dylib` |
| Linux x64 | `linux-x86_64` | `libj2k.so.1` |
| Linux ARM64 | `linux-aarch64` | `libj2k.so.1` |
| Windows x64 | `windows-x86_64` | `j2k.dll` |

Upstream `0.15.1` has no macOS x64 or Windows ARM64 C package. On Windows
ARM64, an x64 JVM under emulation can use the Windows x64 binary; select
`--os windows --arch x86_64` explicitly.

### Manual download and installation

Alternatively, download the `j2k-c-<version>-<platform>` archive and its
`.sha256` file from the upstream release, verify the archive, and extract the
shared library from `lib/` (macOS and Linux) or `bin/` (Windows). Put the
library (a regular file, not a symlink) and its licenses and notices in
`bin/<platform>/` to use the examples. When packaging your own application,
copy the downloaded files to one of the runtime locations below. Neither the
archive nor its shared library belongs on the Java classpath or module path.

**The loader does not hash binaries again.** Its trust boundary is the
verified, protected installation. Keep installed files and directories
writable only by trusted deployers, and deploy upgrades separately from a
running JVM or Native Image process. On macOS, verify the upstream bytes
*before* signing; re-signing changes the SHA-256. Under Hardened Runtime
library validation, sign the embedded library with the app's own Team ID,
then sign and notarize the full app or installer.

### Runtime search order

The first native operation searches these locations in order. Within each,
`natives/<platform>/<library>` takes precedence over `<library>` directly
in that directory:

1. `jpackage` app content, inferred from the actual launcher executable:
   `Contents/app` next to `Contents/MacOS` on macOS, `../lib/app` relative to
   the launcher's `bin` directory on Linux, `app` beside the launcher on Windows.
   The app content directory must contain the launcher's `jpackage` `.cfg` file.
2. The directory of the actual process executable (e.g., a Native Image app).
3. The directory containing the wrapper's file-backed JAR (or the fat JAR
   containing the wrapper classes). For example, ship `app.jar` and
   `natives/macos-aarch64/libj2k.1.dylib` in the same distribution directory.
   If the wrapper is a separate JAR in `lib/`, put `natives/` inside `lib/`.
   If the class loader does not expose a file-backed JAR, use an executable
   location instead.

The loader never consults `jpackage.app-path`, the current directory,
arbitrary properties or environment path overrides, or Java's library path
for the j2k library. It does not extract resources or download at runtime.
If launching `jpackage` or Native Image from a shell, use the absolute
launcher path so its location can be determined without the current directory.
Missing candidates are recorded; an installed but unloadable candidate stops
the search rather than hiding a broken installation. The failure is a
`J2kNativeLoadException` with platform, filename, and probe diagnostics.
Restart after repairing the installation.

On the classpath, launch with `--enable-native-access=ALL-UNNAMED`. On the
module path, resolve `com.dua3.jpeg2000.imageio` (e.g. with `--add-modules`)
and pass `--enable-native-access=com.dua3.jpeg2000.imageio`. ImageIO discovers
the providers in both cases. The Java JAR also includes the SPI and FFM
reachability metadata for GraalVM Native Image.

### Gradle (Kotlin DSL)

```kotlin
repositories { mavenCentral() }
dependencies {
    implementation("com.dua3.imageio:jpeg2000-imageio:<project-version>")
}
```

The runnable [Gradle examples](examples/README.md) package the downloaded
files from `bin/<platform>/` into the correct runtime layouts:

- [Badass JLink and jpackage](examples/jlink-jpackage): put `natives/` in the
  app content directory before signing or building the installer.
- [GraalVM Native Build Tools](examples/native-image): ship `natives/` next
  to the compiled executable. Do not embed the sidecar in the native image.
- [Fat JAR](examples/fat-jar): merge ImageIO service descriptors and ship
  sidecars for macOS ARM64, Windows x64, and Linux x64 next to the JAR.

### Maven

Use `com.dua3.imageio:jpeg2000-imageio` as a normal Java dependency. In your
packaging build, copy the downloaded `bin/<platform>/` files to
`natives/<platform>/` in the chosen runtime layout; for example, use a
Maven Assembly file set to put them next to the JAR under that path. For a
shaded JAR, use Maven Shade's `ServicesResourceTransformer` and keep the
sidecar outside the JAR.

### Parallel readers

Keep one ImageIO reader per caller; do not share a reader or decoder handle
between concurrent operations. ImageIO discovery uses j2k's shared worker
pool. To limit workers per decoder, create your own reader with
`new Jpeg2000ReaderSpi(1).createReaderInstance()`. A value from `1` to `64`
selects a dedicated native pool of that size; `0` selects the shared pool.
Also cap concurrent PDF jobs to fit the total CPU budget. Dispose readers
after use; the native library and its downcall handles live for the process
lifetime. Native errors and warnings are reported via the Log4j 2 API.

## Build and publish

Run `./gradlew build` for the Java artifacts and tests that do not need j2k.
After downloading the host library, run `./gradlew nativeTest` for the JVM
codec integration tests, or `./gradlew nativeImageTest` for a Liberica NIK
and C-toolchain round trip. Nothing compiles or downloads j2k during a Gradle
build, and no Rust toolchain is needed.

GitHub CI builds on pushes to `main` and pull requests targeting `main`.
It runs the JVM codec tests with the pinned upstream j2k binary on Linux
(x64 and ARM64), Windows x64, and macOS ARM64. The native test libraries are
not part of the Maven publication.

To release, set `projectVersion` in `gradle/version.toml` to `X.Y.Z` and push
a matching `vX.Y.Z` tag. After the build and tests pass, CI signs and publishes
the staged Java artifacts to Maven Central. Configure these Actions secrets:

- `SONATYPE_USERNAME` and `SONATYPE_PASSWORD`: a Maven Central Portal user
  token for the `com.dua3.imageio` namespace.
- `SIGNING_SECRET_KEY`: the ASCII-armored GPG private key.
- `SIGNING_PASSWORD`: the signing key passphrase.

These are the same signing secrets as in `utility`. CI imports the private key
into a temporary GPG keyring, which also provides the public key for signature
verification. No separate public-key secret is needed, but the public key must
still be published to a Maven Central-supported keyserver.

Stage the Java artifacts for Maven Central with
`./gradlew build publishToStagingDirectory`. Start with an empty
`build/staging-deploy/<project-version>` for each release. To publish locally
instead of using CI, import the signing key with `gpg --import` and export
`SIGNING_KEY_ID` (the key fingerprint), `SIGNING_PASSWORD`, and the Sonatype
credentials. Export `JRELEASER_GPG_HOME` if you imported the key into a
non-default GPG home.
Inspect with `./gradlew --no-configuration-cache jreleaserDeploy --dryrun`
before running it without `--dryrun` to release.
