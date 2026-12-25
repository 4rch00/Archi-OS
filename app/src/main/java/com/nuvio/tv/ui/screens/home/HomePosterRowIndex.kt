package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.domain.model.stableKey
import java.lang.ref.WeakReference

internal data class HomePosterIds(val movies: Map<String, String>, val series: Map<String, String>)

/** Main-thread only. Cache derived keys for current rows without retaining evicted posters. */
internal class HomePosterRowIndex {
    private class Entry(items: List<MetaPreview>) {
        val source = WeakReference(items)
        val movies = mutableMapOf<String, String>()
        val series = mutableMapOf<String, String>()

        init {
            for (item in items) {
                val type = item.apiType
                val target = when {
                    !isSeriesLikeType(type) -> movies
                    type.equals("tv", true) || type.equals("series", true) -> series
                    else -> continue
                }
                target[homeItemStatusKey(item.id, type)] = item.id
            }
        }
    }

    private var entries = mutableMapOf<String, Entry>()
    private var ids = HomePosterIds(emptyMap(), emptyMap())

    fun resolve(rows: List<CatalogRow>): HomePosterIds {
        val next = HashMap<String, Entry>(rows.size)
        var changed = rows.size != entries.size
        for (row in rows) {
            val key = row.stableKey()
            val old = entries[key]
            val entry = if (old != null && old.source.get() === row.items) old else Entry(row.items)
            next[key] = entry
            if (old == null || entry !== old && (entry.movies != old.movies || entry.series != old.series)) {
                changed = true
            }
        }
        entries = next
        if (changed) {
            val movies = mutableMapOf<String, String>()
            val series = mutableMapOf<String, String>()
            for (entry in next.values) {
                movies.putAll(entry.movies)
                series.putAll(entry.series)
            }
            // Observers capture these snapshots. Never mutate them on later updates.
            ids = HomePosterIds(movies, series)
        }
        return ids
    }
}
