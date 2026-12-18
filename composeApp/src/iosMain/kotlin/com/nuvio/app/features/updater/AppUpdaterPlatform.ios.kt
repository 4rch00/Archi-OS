package com.nuvio.app.features.updater

import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.updates_not_available
import org.jetbrains.compose.resources.getString
import platform.Foundation.NSUserDefaults

actual object AppUpdaterPlatform {
    private const val whatsNewSeenVersionKey = "nuvio_updater.whats_new_seen_version"
    private const val whatsNewCacheKey = "nuvio_updater.whats_new_cache"

    actual val isSupported: Boolean = false
    actual val isDebugBuild: Boolean = false

    actual fun getSupportedAbis(): List<String> = emptyList()

    actual fun getIgnoredTag(): String? = null

    actual fun setIgnoredTag(tag: String?) = Unit

    actual fun getUpdateChannel(): String? = null

    actual fun setUpdateChannel(channel: String) = Unit

    actual fun getWhatsNewSeenVersion(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(whatsNewSeenVersionKey)

    actual fun setWhatsNewSeenVersion(version: String?) {
        if (version == null) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(whatsNewSeenVersionKey)
        } else {
            NSUserDefaults.standardUserDefaults.setObject(version, forKey = whatsNewSeenVersionKey)
        }
    }

    actual fun deleteDownloadedApk(path: String) = Unit

    actual suspend fun downloadApk(
        assetUrl: String,
        assetName: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Result<String> = Result.failure(IllegalStateException(getString(Res.string.updates_not_available)))

    actual fun canRequestPackageInstalls(): Boolean = false

    actual fun openUnknownSourcesSettings() = Unit

    actual fun installDownloadedApk(path: String): Result<Unit> =
        Result.failure(IllegalStateException(runBlocking { getString(Res.string.updates_not_available) }))

    actual fun getWhatsNewCache(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(whatsNewCacheKey)

    actual fun setWhatsNewCache(payload: String?) {
        if (payload == null) {
            NSUserDefaults.standardUserDefaults.removeObjectForKey(whatsNewCacheKey)
        } else {
            NSUserDefaults.standardUserDefaults.setObject(payload, forKey = whatsNewCacheKey)
        }
    }
}
