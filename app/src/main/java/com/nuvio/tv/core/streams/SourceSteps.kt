package com.nuvio.tv.core.streams

import com.nuvio.tv.domain.model.ScraperInfo
import java.util.Collections

/** Sources that have not been asked yet: their [names] in the row and how many they are. */
data class SourcesLeft(val names: Set<String> = emptySet(), val count: Int = 0)

/**
 * The media servers and the first few sources in the chosen order are asked at once, the rest only when somebody
 * wants more.
 */
object SourceSteps {
    private const val FIRST = 5
    /** A single collection can hold hundreds of plugins. Each has its own places, and a pinned one is asked as a whole. */
    private const val PLUGINS = 20
    private val wide = Collections.synchronizedSet(HashSet<String>())

    fun isWide(type: String, videoId: String): Boolean = "${type.lowercase()}|$videoId" in wide

    fun widen(type: String, videoId: String) {
        wide += "${type.lowercase()}|$videoId"
    }

    class First(val addons: Set<String>, val scrapers: Set<String>, val left: SourcesLeft)

    /** [nameOf]: what a plugin is called in the row; [wanted]: the source of the last episode, always among the first. */
    fun of(servers: Int, addons: List<String>, scrapers: List<ScraperInfo>, wanted: String?, nameOf: (ScraperInfo) -> String): First {
        val always = SourceOrder.current().always
        val place = SourceOrder.current().order.withIndex().associate { it.value to it.index }
        // The plugins of one collection count as one source, also when they are listed one by one.
        val collections = scrapers.groupBy { it.repositoryId }
        val units = addons.map { ("a" + it) to (place[it] ?: Int.MAX_VALUE) } +
            collections.map { (id, all) -> ("p" + id) to all.minOf { place[nameOf(it)] ?: Int.MAX_VALUE } }
        val chosen = units.sortedBy { it.second }.take((FIRST - servers).coerceAtLeast(2)).map { it.first }.toSet() +
            addons.filter { it in always }.map { "a$it" }
        val ownAddons = addons.filter { ("a" + it) in chosen }.toSet()
        val ownPlugins = collections.filterKeys { ("p" + it) in chosen }.values.flatMap { all -> all.sortedBy { place[nameOf(it)] ?: Int.MAX_VALUE }.take(PLUGINS) }.map { it.id }.toMutableSet()
        if (always.isNotEmpty()) scrapers.filter { nameOf(it) in always }.forEach { ownPlugins += it.id }
        if (!wanted.isNullOrEmpty()) scrapers.firstOrNull { it.id in wanted }?.let { ownPlugins += it.id }
        val asked = scrapers.filter { it.id in ownPlugins }.map(nameOf).toSet()
        val rest = scrapers.filter { it.id !in ownPlugins }
        val names = (addons.filter { it !in ownAddons } + rest.map(nameOf)).toSet() - asked - ownAddons
        return First(ownAddons, ownPlugins, SourcesLeft(names, addons.size - ownAddons.size + rest.size))
    }
}
