package com.nuvio.app.livetv.platform

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import platform.Foundation.NSUserDefaults

private const val PREFS_SCOPE = "nuvio_livetv_prefs."

private val storesLock = SynchronizedObject()
private val stores = HashMap<String, LiveTvPrefsDataStore>()

actual fun liveTvPrefsDataStore(name: String): LiveTvPrefsDataStore =
    synchronized(storesLock) {
        stores.getOrPut(name) { IosLiveTvPrefsDataStore(name) }
    }

/**
 * `NSUserDefaults`-backed store for Live TV: each store name is a key namespace
 * (`nuvio_livetv_prefs.<name>.<key>`). Every value is saved as a small tagged string
 * ("s:text", "b:1", "i:42", "l:1700000000000", "set:[\"a\",\"b\"]") so the type survives a
 * relaunch and the stored keys can be listed with `dictionaryRepresentation()`.
 */
private class IosLiveTvPrefsDataStore(private val name: String) : LiveTvPrefsDataStore {
    private val prefix = "$PREFS_SCOPE$name."
    private val state = MutableStateFlow(load())
    private val mutex = Mutex()
    override val data: Flow<LiveTvPrefsData> = state

    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    private fun fullKey(key: String): String = prefix + key

    private fun load(): LiveTvPrefsData {
        val out = HashMap<String, Any?>()
        val store = defaults()
        val all = store.dictionaryRepresentation()
        for (key in all.keys) {
            val full = key as? String ?: continue
            if (!full.startsWith(prefix)) continue
            val raw = store.stringForKey(full) ?: continue
            val value = decodeTagged(raw) ?: continue
            out[full.removePrefix(prefix)] = value
        }
        return LiveTvPrefsData(out)
    }

    override suspend fun edit(transform: (MutableMap<String, Any?>) -> Unit) = mutex.withLock {
        val before = state.value.asMap
        val next = before.toMutableMap()
        transform(next)
        val store = defaults()
        for (key in before.keys) {
            if (key !in next || next[key] == null) store.removeObjectForKey(fullKey(key))
        }
        for ((key, value) in next) {
            if (value == null) continue
            if (before[key] == value) continue
            val tagged = encodeTagged(value) ?: continue
            store.setObject(tagged, forKey = fullKey(key))
        }
        state.value = LiveTvPrefsData(next.filterValues { it != null })
    }

    private fun decodeTagged(raw: String): Any? = when {
        raw.startsWith("s:") -> raw.substring(2)
        raw == "b:1" -> true
        raw == "b:0" -> false
        raw.startsWith("i:") -> raw.substring(2).toIntOrNull()
        raw.startsWith("l:") -> raw.substring(3).toLongOrNull()
        raw.startsWith("set:") -> runCatching {
            val arr = Json.parseToJsonElement(raw.substring(4)) as? JsonArray ?: return@runCatching null
            arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        }.getOrNull()
        else -> null
    }

    private fun encodeTagged(value: Any): String? = when (value) {
        is String -> "s:$value"
        is Boolean -> if (value) "b:1" else "b:0"
        is Int -> "i:$value"
        is Long -> "l:$value"
        is Set<*> -> "set:" + buildJsonArray {
            value.forEach { item -> add(JsonPrimitive(item.toString())) }
        }.toString()
        else -> null
    }
}
