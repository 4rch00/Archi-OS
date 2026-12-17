package com.nuvio.app.livetv.platform

import kotlinx.coroutines.flow.Flow

/** A typed key inside a [LiveTvPrefsDataStore], named like the old AndroidX DataStore preference keys. */
class LiveTvPrefsKey<T>(val name: String)

fun stringKey(name: String): LiveTvPrefsKey<String> = LiveTvPrefsKey(name)
fun booleanKey(name: String): LiveTvPrefsKey<Boolean> = LiveTvPrefsKey(name)
fun intKey(name: String): LiveTvPrefsKey<Int> = LiveTvPrefsKey(name)
fun longKey(name: String): LiveTvPrefsKey<Long> = LiveTvPrefsKey(name)
fun stringSetKey(name: String): LiveTvPrefsKey<Set<String>> = LiveTvPrefsKey(name)

/** A read-only snapshot of one stored preferences map. Values are String, Boolean, Int, Long or Set<String>. */
class LiveTvPrefsData(private val values: Map<String, Any?>) {
    @Suppress("UNCHECKED_CAST")
    operator fun <T> get(key: LiveTvPrefsKey<T>): T? = values[key.name] as? T
    val asMap: Map<String, Any?> get() = values
}

/** Multiplatform replacement for the AndroidX DataStore Preferences stores used by Live TV. */
interface LiveTvPrefsDataStore {
    val data: Flow<LiveTvPrefsData>

    /** Applies [transform] to a mutable copy of the current map and persists the differences. */
    suspend fun edit(transform: (MutableMap<String, Any?>) -> Unit)
}

/**
 * The store named [name]. On Android [name] is the DataStore file name (same files as before:
 * "live_tv" and "live_tv_device"), so saved data survives the port; on iOS it is a namespace in
 * `NSUserDefaults`.
 */
expect fun liveTvPrefsDataStore(name: String): LiveTvPrefsDataStore

// Typed key accessors for the plain maps used inside edit { } and snapshots, so call sites can keep
// writing p[Keys.playlists] = ... while the shared code stores string-keyed maps.

@Suppress("UNCHECKED_CAST")
operator fun <T> Map<String, Any?>.get(key: LiveTvPrefsKey<T>): T? = this[key.name] as? T

operator fun <T> MutableMap<String, Any?>.set(key: LiveTvPrefsKey<T>, value: T) {
    this[key.name] = value
}

@Suppress("UNCHECKED_CAST")
fun <T> MutableMap<String, Any?>.remove(key: LiveTvPrefsKey<T>): T? = remove(key.name) as? T
