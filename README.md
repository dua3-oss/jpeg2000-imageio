# JPEG 2000 ImageIO

A Java ImageIO project for JPEG 2000 decoding using Microsoft's
[`jpeg2000_rs`](https://github.com/microsoft/jpeg2000_rs) through Java's Foreign
Function & Memory (FFM) API.

This initial scaffold does not yet provide an ImageIO reader or include native
libraries. The next milestone is to build native libraries from official upstream
releases.

## Build

Install JDK 25, then run the Gradle wrapper from this directory:

```sh
./gradlew build
```

No Rust toolchain or private Maven credentials are required for this scaffold.