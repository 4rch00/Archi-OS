package com.nuvio.app.features.downloads

import platform.Foundation.NSUserDefaults

actual object DownloadsSettingsStorage {
    private const val allowMobileDataDownloadsKey = "allow_mobile_data_downloads"
    private const val showDownloadButtonKey = "show_download_button"

    private val preferences = NSUserDefaults(suiteName = "nuvio_downloads_settings")

    actual fun loadAllowMobileDataDownloads(): Boolean? = loadBoolean(allowMobileDataDownloadsKey)

    actual fun saveAllowMobileDataDownloads(enabled: Boolean) {
        preferences.setBool(enabled, allowMobileDataDownloadsKey)
    }

    actual fun loadShowDownloadButton(): Boolean? = loadBoolean(showDownloadButtonKey)

    actual fun saveShowDownloadButton(enabled: Boolean) {
        preferences.setBool(enabled, showDownloadButtonKey)
    }

    private fun loadBoolean(key: String): Boolean? =
        if (preferences.objectForKey(key) != null) {
            preferences.boolForKey(key)
        } else {
            null
        }
}
