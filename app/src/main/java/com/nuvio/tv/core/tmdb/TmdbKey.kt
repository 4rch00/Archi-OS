package com.nuvio.tv.core.tmdb

import android.content.Context
import com.nuvio.tv.BuildConfig

/** The key for TMDB: the user's own one, for every profile on this device, or the one built in, if there is any. */
object TmdbKey {
    private const val PREFERENCES = "tmdb_key"
    private const val KEY = "own"

    @Volatile
    var own: String = ""
        private set

    val value: String get() = own.ifBlank { BuildConfig.TMDB_API_KEY }

    fun init(context: Context) {
        com.nuvio.tv.livetv.sync.SharedAccounts.app = context.applicationContext
        own = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null).orEmpty()
    }

    /** True for a key as TMDB gives it out: 32 characters, 0-9 and a-f. Empty takes the own key away. */
    fun save(context: Context, typed: String): Boolean {
        val key = typed.trim().lowercase()
        if (key.isNotEmpty() && !Regex("[0-9a-f]{32}").matches(key)) return false
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY, key).apply()
        own = key
        com.nuvio.tv.livetv.sync.SharedAccounts.changes.value++
        return true
    }

    /** For the other devices of the account; null while no key was ever entered here. */
    internal fun entered(context: Context): String? = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)

    /** The key another device of the account entered, or null to forget it. */
    internal fun take(context: Context, key: String?) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY, key).apply()
        own = key.orEmpty()
    }
}
