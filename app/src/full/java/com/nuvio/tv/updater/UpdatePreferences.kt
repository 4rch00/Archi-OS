package com.nuvio.tv.updater

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.nuvio.tv.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.updateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "update_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { ex ->
        android.util.Log.e("UpdatePreferences", "DataStore corrupted: ${ex.message} — resetting to empty")
        emptyPreferences()
    }
)

data class DownloadedUpdate(
    val tag: String,
    val apkPath: String,
    val sha256: String?
)

internal fun Context.updateStoreForSetupSync(): DataStore<Preferences>? = updateDataStore

@Singleton
class UpdatePreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.updateDataStore

    private val ignoredTagKey = stringPreferencesKey("ignored_release_tag")
    private val lastCheckAtKey = longPreferencesKey("last_check_at_ms")
    private val updateBannerEnabledKey = booleanPreferencesKey("update_banner_enabled")
    private val updateChannelKey = stringPreferencesKey("update_channel")
    private val autoInstallEnabledKey = booleanPreferencesKey("auto_install_enabled")
    private val downloadedTagKey = stringPreferencesKey("downloaded_release_tag")
    private val downloadedApkPathKey = stringPreferencesKey("downloaded_apk_path")
    private val downloadedSha256Key = stringPreferencesKey("downloaded_apk_sha256")
    private val autoInstalledTagKey = stringPreferencesKey("auto_installed_release_tag")
    private val autoInstallNoticeEnabledKey = booleanPreferencesKey("auto_install_notice_enabled")
    private val optimizeDuringInstallKey = booleanPreferencesKey("optimize_during_install")
    private val whatsNewSeenVersionKey = stringPreferencesKey("whats_new_seen_version")

    val ignoredTag: Flow<String?> = dataStore.data.map { prefs ->
        prefs[ignoredTagKey]
    }

    val lastCheckAtMs: Flow<Long> = dataStore.data.map { prefs ->
        prefs[lastCheckAtKey] ?: 0L
    }

    val updateBannerEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[updateBannerEnabledKey] ?: true
    }

    val updateChannel: Flow<UpdateChannel> = dataStore.data.map { prefs ->
        UpdateChannel.fromStoredValue(prefs[updateChannelKey])
            ?: UpdateChannel.defaultForVersion(BuildConfig.VERSION_NAME)
    }

    val autoInstallEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[autoInstallEnabledKey] ?: false
    }

    /** Release tag, APK path and trusted digest of the update already downloaded, if any. */
    val downloadedUpdate: Flow<DownloadedUpdate?> = dataStore.data.map { prefs ->
        val tag = prefs[downloadedTagKey]
        val path = prefs[downloadedApkPathKey]
        if (tag != null && path != null) {
            DownloadedUpdate(tag, path, prefs[downloadedSha256Key])
        } else {
            null
        }
    }

    /** Release the idle job last installed without asking, so the next launch can say the app was updated. */
    val autoInstalledTag: Flow<String?> = dataStore.data.map { prefs ->
        prefs[autoInstalledTagKey]
    }

    val autoInstallNoticeEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[autoInstallNoticeEnabledKey] ?: true
    }

    /** The app version whose release notes were last shown, so they appear once per update. */
    val whatsNewSeenVersion: Flow<String?> = dataStore.data.map { prefs -> prefs[whatsNewSeenVersionKey] }

    /** Whether updates the user installs carry dex metadata, or go through the system installer screen instead. */
    val optimizeDuringInstall: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[optimizeDuringInstallKey] ?: false
    }

    suspend fun setOptimizeDuringInstall(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[optimizeDuringInstallKey] = enabled
        }
    }

    suspend fun setWhatsNewSeenVersion(version: String) {
        dataStore.edit { prefs -> prefs[whatsNewSeenVersionKey] = version }
    }

    suspend fun getOrInitializeUpdateChannel(): UpdateChannel {
        val defaultChannel = UpdateChannel.defaultForVersion(BuildConfig.VERSION_NAME)
        var resolvedChannel = defaultChannel
        dataStore.edit { prefs ->
            resolvedChannel = UpdateChannel.fromStoredValue(prefs[updateChannelKey])
                ?: defaultChannel
            prefs[updateChannelKey] = resolvedChannel.storedValue
        }
        return resolvedChannel
    }

    suspend fun setIgnoredTag(tag: String?) {
        dataStore.edit { prefs ->
            if (tag == null) prefs.remove(ignoredTagKey) else prefs[ignoredTagKey] = tag
        }
    }

    suspend fun setLastCheckAtMs(value: Long) {
        dataStore.edit { prefs ->
            prefs[lastCheckAtKey] = value
        }
    }

    suspend fun setUpdateBannerEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[updateBannerEnabledKey] = enabled
        }
    }

    suspend fun setAutoInstallEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[autoInstallEnabledKey] = enabled
        }
    }

    suspend fun setDownloadedUpdate(tag: String?, apkPath: String?, sha256: String? = null) {
        dataStore.edit { prefs ->
            if (tag == null || apkPath == null) {
                prefs.remove(downloadedTagKey)
                prefs.remove(downloadedApkPathKey)
                prefs.remove(downloadedSha256Key)
            } else {
                prefs[downloadedTagKey] = tag
                prefs[downloadedApkPathKey] = apkPath
                if (sha256 == null) prefs.remove(downloadedSha256Key) else prefs[downloadedSha256Key] = sha256
            }
        }
    }

    suspend fun setAutoInstallNoticeEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[autoInstallNoticeEnabledKey] = enabled
        }
    }

    suspend fun setAutoInstalledTag(tag: String?) {
        dataStore.edit { prefs ->
            if (tag == null) prefs.remove(autoInstalledTagKey) else prefs[autoInstalledTagKey] = tag
        }
    }

    suspend fun setUpdateChannel(channel: UpdateChannel) {
        dataStore.edit { prefs ->
            prefs[updateChannelKey] = channel.storedValue
            prefs.remove(ignoredTagKey)
        }
    }
}
