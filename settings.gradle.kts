rootProject.name = "PhoneWallpaperEngineSearch"

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

// steam-core: the Steam layer (login, token logon, Workshop download). Plain JVM
//             Kotlin so the future Android `app/` module can depend on it.
// cli:        prototype 1, a command-line front end packaged as a fat jar for Termux.
// app:        prototype 2, the Android app (Jetpack Compose) on top of steam-core.
// mpkg-core: the Scene -> .mpkg converter (pure JVM Kotlin, used by app and cli).
include("steam-core", "mpkg-core", "cli", "app")
