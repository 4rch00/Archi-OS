package com.nuvio.tv.data.mediaserver

import android.content.Context
import android.content.SharedPreferences

/** Which film has which number on which server, also after a restart. Numbers only, no names and no sign-ins. */
internal object ServerMemory {
    private const val MOST = 600
    @Volatile private var store: SharedPreferences? = null

    @Volatile var passes: SharedPreferences? = null
        private set

    val ready: Boolean get() = store != null

    fun init(context: Context) {
        passes = context.applicationContext.getSharedPreferences("title_passes", Context.MODE_PRIVATE)
        store = context.applicationContext.getSharedPreferences("server_titles", Context.MODE_PRIVATE)
    }

    /** When it was found, and the numbers. */
    fun find(key: String): Pair<Long, List<String>>? {
        val raw = store?.getString(key, null) ?: return null
        val at = raw.substringBefore(';').toLongOrNull() ?: return null
        val ids = raw.substringAfter(';', "").split(',').filter { it.isNotEmpty() }
        return if (ids.isEmpty()) null else at to ids
    }

    fun keep(key: String, at: Long, ids: List<String>) {
        val store = store ?: return
        val edit = store.edit()
        if (ids.isEmpty()) {
            if (store.contains(key)) edit.remove(key).apply()
            return
        }
        val all = store.all
        if (all.size >= MOST) all.entries.sortedBy { (it.value as? String)?.substringBefore(';')?.toLongOrNull() ?: 0L }.take(MOST / 4).forEach { edit.remove(it.key) }
        edit.putString(key, "$at;${ids.joinToString(",")}").apply()
    }
}
