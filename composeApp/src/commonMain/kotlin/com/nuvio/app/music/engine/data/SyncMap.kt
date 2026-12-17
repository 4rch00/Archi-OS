package com.nuvio.app.music.engine.data

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Small thread-safe map for engine caches (common stand-in for ConcurrentHashMap). */
internal class SyncMap<K, V> {
    private val lock = SynchronizedObject()
    private val map = mutableMapOf<K, V>()

    operator fun get(key: K): V? = synchronized(lock) { map[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) { map[key] = value }
    }

    fun putIfAbsent(key: K, value: V): V? = synchronized(lock) {
        val existing = map[key]
        if (existing == null) map[key] = value
        existing
    }

    fun remove(key: K): V? = synchronized(lock) { map.remove(key) }

    fun clear() {
        synchronized(lock) { map.clear() }
    }
}
