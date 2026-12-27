import com.dua3.cabe.processor.Configuration
import org.gradle.internal.extensions.stdlib.toDefaultLowerCase

plugins {
    id("java-library")
    id("jvm-test-suite")
    id("maven-publish")
    id("version-catalog")
    id("signing")
    id("idea")
    alias(libs.plugins.jdk)
    alias(libs.plugins.test.logger)
//    alias(libs.plugins.spotbugs)
    alias(libs.plugins.cabe)
}

group = "com.dua3.jpeg2000"
version = libs.versions.projectVersion.get()
description = "JPEG 2000 ImageIO library backed by jpeg2000_rs."

val jdkVersion = libs.versions.jdkVersion.get().toInt()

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
    options.encoding = "UTF-8"
    options.release.set(jdkVersion)
}

tasks.compileJava {
    options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:-module"))
    options.javaModuleVersion.set(project.version.toString())
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("-ea", "-Djava.awt.headless=true")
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
