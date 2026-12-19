// Songs for Android. Two modules:
//   :core  plain Kotlin (no Android): API client, models, device sync, offline queue, update checks. Unit tested
//          on any JVM, including against a real Songs server in CI.
//   :app   the Android app: Compose screens, the Media3 player service, downloads, uploads and the updater.
// Build only :core with -Psongs.coreOnly=true (useful where the Android SDK is not installed).
val coreOnly = providers.gradleProperty("songs.coreOnly").orNull == "true"

pluginManagement {
    repositories {
        if (providers.gradleProperty("songs.coreOnly").orNull != "true") google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.1.0"
        id("org.jetbrains.kotlin.jvm") version "2.1.0"
        id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0"
        id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (!coreOnly) google()
        mavenCentral()
    }
}

rootProject.name = "songs-android"
include(":core")
if (!coreOnly) include(":app")
