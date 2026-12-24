package com.nuvio.app.core.youtube

import android.content.Context
import android.content.SharedPreferences

internal actual object YtVisitorStore {
    private const val PREFS_NAME = "nuvio_youtube_visitors"
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    actual fun get(key: String): String? = preferences?.getString(key, null)

    actual fun put(key: String, value: String) {
        preferences?.edit()?.putString(key, value)?.apply()
    }

    actual fun remove(key: String) {
        preferences?.edit()?.remove(key)?.apply()
    }
}
