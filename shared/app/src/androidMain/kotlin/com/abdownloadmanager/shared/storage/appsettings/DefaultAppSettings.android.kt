package com.abdownloadmanager.shared.storage.appsettings

actual object PlatformDefaultSettings : DefaultAppSettings() {
    override val theme: String get() = "hyperget_dark"
    override val defaultDarkTheme: String get() = "hyperget_dark"
    override val defaultLightTheme: String get() = "hyperget_light"
    override val appendExtensionToIncompleteDownloads: Boolean get() = true
    override val useSparseFileAllocation: Boolean get() = false

    val browserIconInLauncher: Boolean get() = false
}
