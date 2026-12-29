package com.nuvio.app.features.servers

import com.nuvio.app.features.seerr.SeerrStorage
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Which film has which number on which server, also after a restart. Numbers only, no names and no sign-ins. */
internal object ServerMemory {
    private const val KEY = "server_titles"
    private const val MOST = 400
    private val format = MapSerializer(String.serializer(), String.serializer())
    private val lock = SynchronizedObject()
    private var all: LinkedHashMap<String, String>? = null

    private fun read(): LinkedHashMap<String, String> = all ?: LinkedHashMap(
        runCatching { SeerrStorage.loadShared(KEY)?.let { Json.decodeFromString(format, it) } }.getOrNull().orEmpty(),
    ).also { all = it }

    /** When it was found, and the numbers. */
    fun find(key: String): Pair<Long, List<String>>? = synchronized(lock) {
        val raw = read()[key] ?: return@synchronized null
        val at = raw.substringBefore(';').toLongOrNull() ?: return@synchronized null
        val ids = raw.substringAfter(';', "").split(',').filter { it.isNotEmpty() }
        if (ids.isEmpty()) null else at to ids
    }

    fun keep(key: String, at: Long, ids: List<String>) {
        synchronized(lock) {
            val known = read()
            val old = known.remove(key)
            if (ids.isEmpty() && old == null) return@synchronized
            if (ids.isNotEmpty()) known[key] = "$at;${ids.joinToString(",")}"
            while (known.size > MOST) known.remove(known.keys.first())
            runCatching { SeerrStorage.saveShared(KEY, Json.encodeToString(format, known)) }
        }
    }
}
