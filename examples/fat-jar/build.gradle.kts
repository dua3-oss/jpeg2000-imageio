import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    application
    id("com.gradleup.shadow") version "9.6.1"
}

apply(from = "../shared/j2k-consumer.gradle.kts")

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

application {
    mainClass.set("example.Jpeg2000RoundTrip")
}

val shadowJar = tasks.named<ShadowJar>("shadowJar") {
    archiveFileName.set("jpeg2000-all.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    filesMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    mergeServiceFiles()
}

tasks.register<Sync>("packageFatJar") {
    group = "distribution"
    description = "Packages the fat JAR with the downloaded J2K library and third-party notices."
    dependsOn("stageJ2kNative")
    from(shadowJar.flatMap { it.archiveFile })
    from(layout.buildDirectory.dir("staged-j2k"))
    into(layout.buildDirectory.dir("dist"))
}