rootProject.name = "jpeg2000-imageio"

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("gradle/version.toml"))
        }
    }

    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}