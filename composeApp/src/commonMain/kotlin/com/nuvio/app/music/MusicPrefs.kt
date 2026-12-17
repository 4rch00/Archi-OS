package com.nuvio.app.music

/**
 * Key-value storage for the Music section, shared by Android and iOS.
 *
 * [name] is the Android preferences file name (e.g. `nuvio_music_settings`). On iOS each name
 * is a namespace in `NSUserDefaults`. Android keeps the existing `SharedPreferences` files, so
 * data saved by earlier builds stays readable.
 */
internal expect object MusicPrefs {
    fun getString(name: String, key: String): String?
    fun putString(name: String, key: String, value: String)
    fun getStringSet(name: String, key: String): Set<String>?
    fun putStringSet(name: String, key: String, value: Set<String>)
    fun getBoolean(name: String, key: String, default: Boolean): Boolean
    fun putBoolean(name: String, key: String, value: Boolean)
    fun getInt(name: String, key: String, default: Int): Int
    fun putInt(name: String, key: String, value: Int)
    fun getLong(name: String, key: String, default: Long): Long
    fun putLong(name: String, key: String, value: Long)
    fun getFloat(name: String, key: String, default: Float): Float
    fun putFloat(name: String, key: String, value: Float)
    fun remove(name: String, key: String)
    fun clear(name: String)

    /**
     * Marks [encryptedName] as sensitive. On Android its values move into Keystore-backed
     * encrypted preferences (migrating [plainName] and [legacyName] once); on iOS the same
     * namespace is used.
     */
    fun openSecure(encryptedName: String, plainName: String, legacyName: String? = null)
}

/** A short random identifier, safe for playlist ids on every target. */
internal fun musicRandomId(): String {
    val bytes = kotlin.random.Random.nextBytes(16)
    val sb = StringBuilder(32)
    for (b in bytes) {
        val v = b.toInt() and 0xFF
        sb.append(HEX[v ushr 4])
        sb.append(HEX[v and 0x0F])
    }
    return sb.toString()
}

private const val HEX = "0123456789abcdef"
