package com.nuvio.app.core.drive

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import com.nuvio.app.music.MusicPrefs

actual fun createDriveKeyValueStore(name: String): DriveKeyValueStore = AndroidDriveKeyValueStore(name)

private class AndroidDriveKeyValueStore(private val name: String) : DriveKeyValueStore {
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

actual fun driveDeviceName(): String =
    runCatching { Build.MODEL }.getOrNull()?.takeIf { it.isNotBlank() } ?: "phone"

actual fun openDriveUrlExternally(url: String) {
    val context = MusicPrefs.applicationContext() ?: return
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
