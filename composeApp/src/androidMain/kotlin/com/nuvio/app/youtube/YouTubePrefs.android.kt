package com.nuvio.app.youtube

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

actual object YouTubePrefs {
    private const val TAG = "YouTubePrefs"

    @Volatile
    private var appContext: Context? = null
    private val opened = HashMap<String, SharedPreferences>()

    /** Called once from the Application before any YouTube code runs. */
    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    /** The Application context, for other Android-only YouTube helpers. */
    internal fun applicationContext(): Context? = appContext

    actual fun accountName(base: String): String {
        val ctx = appContext ?: return base
        com.nuvio.app.music.MusicAccountData.init(ctx)
        return com.nuvio.app.music.MusicAccountData.name(base)
    }

    private fun prefs(name: String): SharedPreferences? {
        synchronized(opened) {
            opened[name]?.let { return it }
        }
        val ctx = appContext ?: return null
        val store = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        synchronized(opened) { opened[name] = store }
        return store
    }

    actual fun getString(name: String, key: String): String? = prefs(name)?.getString(key, null)

    actual fun putString(name: String, key: String, value: String) {
        prefs(name)?.edit()?.putString(key, value)?.apply()
    }

    actual fun getStringSet(name: String, key: String): Set<String>? =
        prefs(name)?.getStringSet(key, null)?.toSet()

    actual fun putStringSet(name: String, key: String, value: Set<String>) {
        prefs(name)?.edit()?.putStringSet(key, value)?.apply()
    }

    actual fun getBoolean(name: String, key: String, default: Boolean): Boolean =
        prefs(name)?.getBoolean(key, default) ?: default

    actual fun putBoolean(name: String, key: String, value: Boolean) {
        prefs(name)?.edit()?.putBoolean(key, value)?.apply()
    }

    actual fun getInt(name: String, key: String, default: Int): Int =
        prefs(name)?.getInt(key, default) ?: default

    actual fun putInt(name: String, key: String, value: Int) {
        prefs(name)?.edit()?.putInt(key, value)?.apply()
    }

    actual fun getLong(name: String, key: String, default: Long): Long =
        prefs(name)?.getLong(key, default) ?: default

    actual fun putLong(name: String, key: String, value: Long) {
        prefs(name)?.edit()?.putLong(key, value)?.apply()
    }

    actual fun getFloat(name: String, key: String, default: Float): Float =
        prefs(name)?.getFloat(key, default) ?: default

    actual fun putFloat(name: String, key: String, value: Float) {
        prefs(name)?.edit()?.putFloat(key, value)?.apply()
    }

    actual fun remove(name: String, key: String) {
        prefs(name)?.edit()?.remove(key)?.apply()
    }

    actual fun clear(name: String) {
        prefs(name)?.edit()?.clear()?.apply()
    }

    actual fun keys(name: String): Set<String> =
        prefs(name)?.all?.keys?.toSet().orEmpty()

    actual fun openSecure(encryptedName: String, plainName: String, legacyName: String?) {
        synchronized(opened) {
            if (encryptedName in opened) return
            val app = appContext ?: return
            val store = runCatching { createSecure(app, encryptedName) }
                .recoverCatching {
                    // A restored keyset cannot be unwrapped by this device's Keystore. The file is
                    // unreadable either way, so recreate it rather than falling back forever.
                    app.deleteSharedPreferences(encryptedName)
                    createSecure(app, encryptedName)
                }
                .getOrElse { error ->
                    Log.w(TAG, "Keystore-backed prefs unavailable for $encryptedName; using plain fallback", error)
                    opened[encryptedName] = app.getSharedPreferences(plainName, Context.MODE_PRIVATE)
                    return
                }
            if (legacyName != null) moveIn(app, store, legacyName)
            moveIn(app, store, plainName)
            opened[encryptedName] = store
        }
    }

    private fun createSecure(context: Context, name: String): SharedPreferences {
        val key = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            name,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private fun moveIn(context: Context, target: SharedPreferences, sourceName: String) {
        val source = context.getSharedPreferences(sourceName, Context.MODE_PRIVATE)
        val entries = source.all
        if (entries.isEmpty()) {
            context.deleteSharedPreferences(sourceName)
            return
        }
        val editor = target.edit()
        entries.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        if (!editor.commit()) {
            Log.w(TAG, "Could not migrate $sourceName into encrypted storage")
            return
        }
        val stored = target.all
        if (entries.any { (key, value) -> stored[key] != value }) {
            Log.w(TAG, "Migration of $sourceName didn't read back completely; keeping plain copy")
            return
        }
        context.deleteSharedPreferences(sourceName)
    }
}
