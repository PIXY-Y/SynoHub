pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "SynoHub"

include(
    ":app",
    ":core:network",
    ":core:dsm",
    ":core:player",
    ":feature:dashboard",
    ":feature:files",
    ":feature:photos",
    ":feature:downloads",
    ":feature:dsmweb"
)
