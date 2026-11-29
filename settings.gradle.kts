rootProject.name = "PhoneWallpaperEngineSearch"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

// steam-core: the Steam layer (login, token logon, Workshop download). Plain JVM
//             Kotlin so the future Android `app/` module can depend on it.
// cli:        prototype 1, a command-line front end packaged as a fat jar for Termux.
include("steam-core", "cli")
