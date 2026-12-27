plugins {
    id("java-library")
    id("maven-publish")
}

group = "com.dua3.jpeg2000"
version = libs.versions.projectVersion.get()
description = "JPEG 2000 ImageIO library backed by jpeg2000_rs."

val jdkVersion = libs.versions.jdkVersion.get().toInt()

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(jdkVersion)
    }
    withSourcesJar()
}

dependencyLocking {
    lockAllConfigurations()
}

dependencies {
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