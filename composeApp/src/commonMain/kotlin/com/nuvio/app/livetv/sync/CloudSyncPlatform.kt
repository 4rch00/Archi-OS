package com.nuvio.app.livetv.sync

/**
 * Key-value storage for Live TV Cloud sync (Setup Sync): per-account on/off flags, the device id,
 * the last sync time and which account the local base copy belongs to.
 *
 * [name] is the Android SharedPreferences file name ("livetv_cloud_sync"); the Android actual
 * opens that exact file with the same keys earlier builds used, so existing settings carry over.
 * On iOS each name is a namespace in NSUserDefaults.
 */
interface CloudSyncKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getLong(key: String, default: Long): Long
    fun putLong(key: String, value: Long)
    fun remove(key: String)
    fun clear()
}

expect fun createCloudSyncKeyValueStore(name: String): CloudSyncKeyValueStore

/** This device's name, sent with each save to the sync service ("Pixel 8", "iPhone", …). */
expect fun cloudSyncDeviceName(): String
