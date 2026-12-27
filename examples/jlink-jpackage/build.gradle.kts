import java.util.Locale

plugins {
    application
    id("org.beryx.jlink") version "4.2.0"
}

apply(from = "../shared/j2k-consumer.gradle.kts")

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

application {
    mainModule.set("example.jpeg2000")
    mainClass.set("example.Jpeg2000RoundTrip")
    applicationDefaultJvmArgs = listOf("--enable-native-access=com.dua3.jpeg2000.imageio", "-Djava.awt.headless=true")
}

val stagedNative = layout.buildDirectory.dir("staged-j2k")
val os = System.getProperty("os.name").lowercase(Locale.ROOT)
val windows = os.startsWith("windows")

jlink {
    jpackage {
        imageName = "jpeg2000-jpackage"
        installerName = imageName
        appVersion = "1.0.0"
        installerType = when {
            windows -> "msi"
            os.startsWith("mac") -> "dmg"
            else -> "deb"
        }
        imageOptions.addAll("--input", stagedNative.get().asFile.absolutePath)
        if (windows) {
            imageOptions.add("--win-console")
        }
    }
}

tasks.named("jpackageImage") {
    dependsOn("stageJ2kNative")
    inputs.dir(stagedNative)
}