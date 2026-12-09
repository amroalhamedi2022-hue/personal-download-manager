
plugins {
    id(MyPlugins.kotlinMultiplatform)
    id(Plugins.Kotlin.serialization)
    id(Plugins.Android.multiplatformLibrary)
}
kotlin {
    jvm("desktop")
    android {
        compileSdk = libs.versions.androidCompileSdk.get().toInt()
        namespace = "ir.amirab.downloader.core"
        minSdk = 26
    }
    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.kotlin.stdlib)
                implementation(libs.kotlin.serialization.json)
                implementation(libs.kotlin.datetime)
                implementation(libs.kotlin.coroutines.core)
                api(libs.okio.okio)
                api(libs.okhttp.okhttp)
                api(libs.okhttp.coroutines)
                implementation(project(":shared:utils"))
                api("io.lindstrom:m3u8-parser:0.29")
            }
        }
        // One physical implementation, compiled for both JVM targets.
        // Windows credential storage remains desktop-only.
        getByName("desktopMain") {
            kotlin.srcDir("src/jvmFtpMain/kotlin")
            dependencies {
                implementation("commons-net:commons-net:3.13.0")
                implementation(libs.jna.platform)
            }
        }
        getByName("androidMain") {
            kotlin.srcDir("src/jvmFtpMain/kotlin")
            dependencies {
                implementation("commons-net:commons-net:3.13.0")
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        getByName("desktopTest").dependencies {
            implementation("org.apache.ftpserver:ftpserver-core:1.2.1")
        }
    }
}
