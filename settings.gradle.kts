pluginManagement {
}

plugins{
//    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

dependencyResolutionManagement {
    repositories {
        // AndroidX Test artifacts are published in Google's Maven repository,
        // not Central. Never let a Central 429 mask their canonical source.
        exclusiveContent {
            forRepository { google() }
            filter { includeGroupByRegex("androidx\\.test(\\..*)?") }
        }
        if (System.getenv("HYPERGET_CI_KOTLIN_MIRROR") == "1") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        } else {
            mavenCentral()
        }
        google()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
}

rootProject.name = "DownloadManager"

include("android:app")
include("desktop:app")
include("desktop:app-utils")
include("desktop:shared")
include("desktop:slf4j-impl")
include("desktop:mac_utils")
include("downloader:core")
include("downloader:monitor")
include("integration:server")
include("shared:utils")
include("shared:app")
include("shared:compose-utils")
include("shared:resources")
include("shared:resources:contracts")
include("shared:config")
include("shared:updater")
include("shared:auto-start")
includeBuild("./compositeBuilds/shared"){
    name="build-shared"
}
includeBuild("./compositeBuilds/plugins")
