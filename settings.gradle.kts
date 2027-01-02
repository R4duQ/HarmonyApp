enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipe Extractor is published only here; nothing else may come from it.
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\.(?i:teamnewpipe)") } }
    }
}

rootProject.name = "Harmony"

include(":app")
include(":core:common")
include(":core:model")
include(":core:remote")
include(":domain:playback")
include(":playback:service")
include(":core:media")
include(":domain:library")
include(":core:database")
include(":data:library")
include(":core:dsp-native")
include(":core:eq-engine")
include(":domain:analysis")
include(":data:analysis")
include(":domain:similarity")
include(":data:similarity")
include(":data:shuffle")
include(":domain:shuffle")
// Online recommendations (YouTube Music identification and radio), pure Kotlin.
include(":domain:online")
include(":core:datastore")
include(":core:ui")
include(":feature:library")
include(":feature:player")
include(":feature:playlists")
include(":feature:equalizer")
include(":feature:settings")
include(":feature:downloads")
include(":feature:home")
include(":sync:analysis-worker")
// Mornye's Rust download backend.
include(":vendor:mornye")
// Added in later phases:
// include(":core:database"), ":core:media", ":core:dsp-native", ":core:datastore",
// ":domain:library", ":domain:analysis", ":domain:similarity", ":domain:shuffle",
// ":data:*", ":feature:*", ":sync:analysis-worker"
