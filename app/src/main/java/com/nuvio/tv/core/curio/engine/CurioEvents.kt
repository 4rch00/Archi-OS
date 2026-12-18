package com.nuvio.tv.core.curio.engine

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.curio.contract.CurioHealth
import java.io.File

/** One thing that happened to a pick: it was `shown`, `opened`, `rated` or `hidden`. */
data class CurioEvent(val type: String, val key: String, val at: Long, val source: String? = null)

/**
 * The impressions log for one profile (`curio/events_<profile>.json`), rolling 90 days.
 *
 * It answers three questions: how often was this title shown and not opened (so it can tire out), which
 * titles were shown over and over and never opened (so they count as ignored), and how Curio did in the
 * last 30 days (the "How Curio is doing" card).
 */
class CurioEvents(
    private val file: File?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val gson = Gson()
    private val events = ArrayList<CurioEvent>()
    private var loaded = false
    private var dirty = false

    @Synchronized
    fun add(type: String, key: String, source: String? = null) {
        ensureLoaded()
        events += CurioEvent(type, key, clock(), source)
        dirty = true
    }

    @Synchronized
    fun addAll(type: String, keys: Collection<String>, source: String? = null) {
        if (keys.isEmpty()) return
        ensureLoaded()
        val now = clock()
        keys.forEach { events += CurioEvent(type, it, now, source) }
        dirty = true
    }

    /** Per title: times shown minus nothing, but zero for any title that was ever opened. */
    @Synchronized
    fun impressions(): ImpressionCounts {
        ensureLoaded()
        val opened = events.filter { it.type == OPENED }.mapTo(HashSet()) { it.key }
        val counts = HashMap<String, Int>()
        events.filter { it.type == SHOWN && it.key !in opened }.forEach { counts[it.key] = (counts[it.key] ?: 0) + 1 }
        return ImpressionCounts(counts)
    }

    /** Titles shown at least [CurioWeights.IGNORED_AFTER_SHOWS] times and never opened. */
    @Synchronized
    fun ignored(): Set<String> =
        impressions().shownNotOpened.filterValues { it >= CurioWeights.IGNORED_AFTER_SHOWS }.keys

    /** The last 30 days. [playedKeys] and [finishedKeys] come from the watch history, since the page cannot see those. */
    @Synchronized
    fun health(playedKeys: Set<String> = emptySet(), finishedKeys: Set<String> = emptySet()): CurioHealth {
        ensureLoaded()
        val since = clock() - 30L * TasteProfile.DAY_MS
        val recent = events.filter { it.at >= since }
        val opened = recent.filter { it.type == OPENED }.mapTo(HashSet()) { it.key }
        return CurioHealth(
            shown = recent.count { it.type == SHOWN },
            opened = opened.size,
            played = opened.count { it in playedKeys },
            finished = opened.count { it in finishedKeys },
            rated = recent.count { it.type == RATED },
            hidden = recent.count { it.type == HIDDEN },
        )
    }

    @Synchronized
    fun flush() {
        val f = file ?: return
        if (!dirty) return
        runCatching {
            trim()
            f.parentFile?.mkdirs()
            f.writeText(gson.toJson(events))
            dirty = false
        }
    }

    /** Drops events older than 90 days and caps the log, so it never grows without bound. */
    private fun trim() {
        val cutoff = clock() - KEEP_DAYS * TasteProfile.DAY_MS
        events.removeAll { it.at < cutoff }
        if (events.size > MAX_EVENTS) repeat(events.size - MAX_EVENTS) { events.removeAt(0) }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val f = file ?: return
        runCatching {
            if (!f.exists()) return
            val type = object : TypeToken<List<CurioEvent>>() {}.type
            val rows: List<CurioEvent>? = gson.fromJson(f.readText(), type)
            rows?.let { events.addAll(it) }
        }
    }

    companion object {
        const val SHOWN = "shown"
        const val OPENED = "opened"
        const val RATED = "rated"
        const val HIDDEN = "hidden"
        private const val KEEP_DAYS = 90L
        private const val MAX_EVENTS = 20_000
    }
}
