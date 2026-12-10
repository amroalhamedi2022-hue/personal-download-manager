package com.abdownloadmanager.shared.storage.appsettings

import com.abdownloadmanager.shared.util.downloadlocation.PlatformDownloadLocationProvider

actual object PlatformDefaultSettings : DefaultAppSettings() {
    override val theme: String get() = "hyperget_dark"
    override val defaultDarkTheme: String get() = "hyperget_dark"
    override val defaultLightTheme: String get() = "hyperget_light"
    override val appendExtensionToIncompleteDownloads: Boolean get() = true
    override val useSparseFileAllocation: Boolean get() = false
    override val generalNotificationSound: String get() = "hyperget://sound/mist"
    override val successNotificationSound: String get() = "hyperget://sound/bloom"
    override val errorNotificationSound: String get() = "hyperget://sound/alert"
    val startDownloadSound: String get() = "hyperget://sound/dawn"
    val queueCompleteSound: String get() = "hyperget://sound/glass"

    override val defaultDownloadFolder: String
        get() = PlatformDownloadLocationProvider.instance.getDownloadLocation()
            .resolve("HyperGet").canonicalFile.absolutePath

    val legacyDefaultDownloadFolder: String
        get() = PlatformDownloadLocationProvider.instance.getDownloadLocation()
            .resolve("ABDM").canonicalFile.absolutePath

    fun normalizeDefaultDownloadFolder(path: String): String =
        if (path == legacyDefaultDownloadFolder) defaultDownloadFolder else path

    val browserIconInLauncher: Boolean get() = false
}
