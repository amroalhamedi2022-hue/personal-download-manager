import buildlogic.CiUtils
import buildlogic.versioning.convertToVersionCode
import buildlogic.versioning.getAppName
import buildlogic.versioning.getAppVersion
import buildlogic.versioning.getAppVersionString
import buildlogic.versioning.getApplicationPackageName
import com.android.build.api.artifact.SingleArtifact
import com.mikepenz.aboutlibraries.plugin.DuplicateMode
import com.mikepenz.aboutlibraries.plugin.DuplicateRule
import ir.amirab.installer.InstallerTargetFormat
import ir.amirab.plugin.common_android.task.SignApkTask
import ir.amirab.plugin.common_android.task.androidEnableFileTypesGeneratorForManifest
import org.gradle.kotlin.dsl.support.uppercaseFirstChar
import java.util.Properties
import java.util.Base64
import java.security.MessageDigest

plugins {
    id(Plugins.Android.application)
    id(MyPlugins.androidBase)
    id(MyPlugins.composeAndroid)
    id(Plugins.ksp)
    id(Plugins.Kotlin.serialization)
    id(Plugins.aboutLibraries)
    id(Plugins.aboutLibrariesAndroid)
}
// Restore the owner's exact approved icon resources on every Android build.
// Versioned text bundle; no network or external file dependency.
run {
    val archive = rootProject.file("scripts/ci/hyperget-approved-icon.hgdata")
    val lines = archive.readLines()
    val paths = mutableSetOf<String>()
    var index = 0
    while (index < lines.size) {
        if (lines[index].isBlank()) { index++; continue }
        val fields = lines[index++].split(' ')
        require(fields.size == 4 && fields[0] == "HGFILE")
        val name = fields[1]
        require(name.matches(Regex("android/app/src/main/res/(drawable(-nodpi)?|values|mipmap-(mdpi|hdpi|xhdpi|xxhdpi|xxxhdpi))/ic_[a-z_]+\\.(xml|webp)")))
        require(paths.add(name))
        val encoded = StringBuilder()
        while (index < lines.size && lines[index] != "HGEND") {
            require(lines[index].startsWith("HGDATA "))
            encoded.append(lines[index++].removePrefix("HGDATA "))
        }
        require(index < lines.size && lines[index++] == "HGEND")
        val bytes = Base64.getDecoder().decode(encoded.toString())
        require(bytes.size == fields[3].toInt())
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(("blob " + bytes.size + "\u0000").toByteArray(Charsets.UTF_8))
        val hash = digest.digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        require(hash == fields[2]) { "Approved icon resource checksum mismatch: " + name }
        val target = rootProject.file(name)
        if (!target.isFile || !target.readBytes().contentEquals(bytes)) {
            target.parentFile.mkdirs()
            target.writeBytes(bytes)
        }
    }
    require(paths.size == 14) { "Approved icon archive is incomplete" }
}

android {
    val compileSdkVersion = libs.versions.androidCompileSdk.get().toInt()
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = compileSdkVersion
        applicationId = getApplicationPackageName()
        // Owner release numbering: 2.0, 2.1, 2.2, ...; each update must
        // increase Android's internal code. Preserve the existing package/signer.
        val releaseMajor = 2
        val releaseMinor = 5
        versionCode = (releaseMajor shl 19) or (releaseMinor shl 9)
        versionName = "$releaseMajor.$releaseMinor"
    }
    compileSdk = compileSdkVersion
    namespace = "com.abdownloadmanager.android"
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_short_name", "HyperGet - Debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

dependencies {
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.decompose.jbCompose)
    implementation(libs.aboutLibraries.core)
    implementation(project(":shared:app"))
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("junit:junit:4.13.2")
    ksp(libs.arrow.opticKsp)
}

aboutLibraries {
    export {
        prettyPrint = true
    }
    library {
        mergePlatformArtifacts = true
        duplicationMode = DuplicateMode.MERGE
        duplicationRule = DuplicateRule.SIMPLE
    }
}

androidEnableFileTypesGeneratorForManifest(
    targetActivityClass = ".pages.add.AddDownloadActivity",
    fileTypesFile = project.layout.projectDirectory.file("filetypes.txt")
)


// ======= begin of GitHub action stuff
val ciDir = CiUtils.getCiDir(project)
androidComponents.onVariants { variant ->
    tasks.register(
        "createReleaseSignedBinary${variant.name.uppercaseFirstChar()}",
        SignApkTask::class
    ) {
        inputDir.set(variant.artifacts.get(SingleArtifact.APK))
        outputDIr.set(project.layout.buildDirectory.dir("generatedSignedApks"))
        platformToolsVersion.set("36.1.0")
        keystoreUri.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_FILE")
        })
        keystorePassword.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_FILE_PASSWORD")
        })
        keyPassword.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_KEY_PASSWORD")
        })
        keyAlias.set(provider {
            getFromEnvOrProperties("ABDM_KEYSTORE_KEY_ALIAS")
        })
    }
}

val androidBinaries = tasks.register("androidBinaries") {
    val signedApks = tasks.named("createReleaseSignedBinaryRelease")
        .map { task ->
            task.outputs.files.singleFile
        }
    inputs.dir(signedApks)
    outputs.dir(ciDir.binariesDir)
    doLast {
        // at the moment we only have one apk
        // if I decided to add multiple targets (arm64 x64 etc..)
        // ... I need to extract arch and use forEach instead of first
        val signedApk = requireNotNull(signedApks.get().listFiles()) {
            "No items found inside folder"
        }.first { it.name.endsWith(".apk") }
        val outputFileName = CiUtils.getTargetFileName(
            getAppName(),
            getAppVersion(),
            InstallerTargetFormat.Apk,
            null,
        )
        CiUtils.copyAndHashToDestination(
            src = signedApk,
            destinationFolder = ciDir.binariesDir.get().asFile,
            name = outputFileName,
        )
    }
}

tasks.register(CiUtils.getCreateBinaryFolderForCiTaskName()) {
    dependsOn(androidBinaries)
}


private val localProperties by lazy {
    val file = project.rootProject.projectDir.resolve("local.properties")
    Properties().apply {
        if (file.isFile) file.inputStream().use { load(it) }
    }
}

fun getFromEnvOrProperties(key: String): String? {
    val string = (System.getenv(key)?.takeIf { it.isNotEmpty() }
        ?: localProperties.getProperty(key))
    return string
}
