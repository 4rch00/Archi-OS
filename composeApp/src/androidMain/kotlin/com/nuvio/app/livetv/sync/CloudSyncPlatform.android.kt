package com.nuvio.app.livetv.sync

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.nuvio.app.music.MusicPrefs

actual fun createCloudSyncKeyValueStore(name: String): CloudSyncKeyValueStore =
    AndroidCloudSyncKeyValueStore(name)

/** Backed by the same SharedPreferences file ("livetv_cloud_sync") and keys earlier builds used. */
private class AndroidCloudSyncKeyValueStore(private val name: String) : CloudSyncKeyValueStore {
    @Volatile
    private var cached: SharedPreferences? = null

    private fun prefs(): SharedPreferences? {
        cached?.let { return it }
        val context = MusicPrefs.applicationContext() ?: return null
        return context.getSharedPreferences(name, Context.MODE_PRIVATE).also { cached = it }
    }

    override fun getString(key: String): String? = prefs()?.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs()?.edit()?.putString(key, value)?.apply()
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        prefs()?.getBoolean(key, default) ?: default

    override fun putBoolean(key: String, value: Boolean) {
        prefs()?.edit()?.putBoolean(key, value)?.apply()
    }

    override fun getLong(key: String, default: Long): Long =
        prefs()?.getLong(key, default) ?: default

    override fun putLong(key: String, value: Long) {
        prefs()?.edit()?.putLong(key, value)?.apply()
    }

    override fun remove(key: String) {
        prefs()?.edit()?.remove(key)?.apply()
    }

    override fun clear() {
        prefs()?.edit()?.clear()?.apply()
    }
}

actual fun cloudSyncDeviceName(): String =
    runCatching { Build.MODEL }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Phone"
