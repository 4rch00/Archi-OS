package com.nuvio.app.youtube

import platform.Foundation.NSUserDefaults

/**
 * `NSUserDefaults`-backed YouTube preferences. Each Android preferences file name is a key
 * namespace so call sites keep using the same preference names.
 */
actual object YouTubePrefs {
    private const val SCOPE = "nuvio_youtube_prefs."

    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    private fun generation(name: String): String =
        defaults().stringForKey("$SCOPE$name.__gen") ?: "0"

    private fun fullKey(name: String, key: String): String =
        "$SCOPE$name.g${generation(name)}.$key"

    actual fun accountName(base: String): String = base

    actual fun getString(name: String, key: String): String? =
        defaults().stringForKey(fullKey(name, key))

    actual fun putString(name: String, key: String, value: String) {
        defaults().setObject(value, forKey = fullKey(name, key))
    }

    actual fun getStringSet(name: String, key: String): Set<String>? {
        val list = defaults().arrayForKey(fullKey(name, key)) as? List<*> ?: return null
        return list.mapNotNull { it as? String }.toSet()
    }

    actual fun putStringSet(name: String, key: String, value: Set<String>) {
        defaults().setObject(value.toList(), forKey = fullKey(name, key))
    }

    actual fun getBoolean(name: String, key: String, default: Boolean): Boolean {
        val full = fullKey(name, key)
        val store = defaults()
        if (store.objectForKey(full) == null) return default
        return store.boolForKey(full)
    }

    actual fun putBoolean(name: String, key: String, value: Boolean) {
        defaults().setBool(value, forKey = fullKey(name, key))
    }

    actual fun getInt(name: String, key: String, default: Int): Int =
        defaults().stringForKey(fullKey(name, key))?.toIntOrNull() ?: default

    actual fun putInt(name: String, key: String, value: Int) {
        defaults().setObject(value.toString(), forKey = fullKey(name, key))
    }

    actual fun getLong(name: String, key: String, default: Long): Long =
        defaults().stringForKey(fullKey(name, key))?.toLongOrNull() ?: default

    actual fun putLong(name: String, key: String, value: Long) {
        defaults().setObject(value.toString(), forKey = fullKey(name, key))
    }

    actual fun getFloat(name: String, key: String, default: Float): Float =
        defaults().stringForKey(fullKey(name, key))?.toFloatOrNull() ?: default

    actual fun putFloat(name: String, key: String, value: Float) {
        defaults().setObject(value.toString(), forKey = fullKey(name, key))
    }

    actual fun remove(name: String, key: String) {
        defaults().removeObjectForKey(fullKey(name, key))
    }

    actual fun clear(name: String) {
        val store = defaults()
        val genKey = "$SCOPE$name.__gen"
        val next = (store.stringForKey(genKey)?.toIntOrNull() ?: 0) + 1
        store.setObject(next.toString(), forKey = genKey)
    }

    actual fun keys(name: String): Set<String> {
        val prefix = "$SCOPE$name.g${generation(name)}."
        val all = defaults().dictionaryRepresentation()
        return all.keys.mapNotNull { it as? String }
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix) }
            .toSet()
    }

    actual fun openSecure(encryptedName: String, plainName: String, legacyName: String?) {
        // iOS uses the same NSUserDefaults namespace for now.
    }
}
