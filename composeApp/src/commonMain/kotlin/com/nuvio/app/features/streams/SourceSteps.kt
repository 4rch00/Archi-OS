package com.nuvio.app.features.streams

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The media servers and the first few sources in the chosen order are asked at once, the rest only when somebody
 * wants more.
 */
internal object SourceSteps {
    private const val FIRST = 5
    /** A single collection can hold hundreds of plugins. Each has its own places, and a pinned one is asked as a whole. */
    private const val PLUGINS = 20
    private val wide = MutableStateFlow(emptySet<String>())

    fun isWide(type: String, videoId: String): Boolean = "$type|$videoId" in wide.value

    fun widen(type: String, videoId: String) = wide.update { it + "$type|$videoId" }

    class First(val addons: List<InstalledStreamAddonTarget>, val plugins: List<PluginProviderGroup>, val left: Int)

    fun of(type: String, videoId: String, servers: Int, addons: List<InstalledStreamAddonTarget>, plugins: List<PluginProviderGroup>): First {
        if (isWide(type, videoId)) return First(addons, plugins, 0)
        val choice = SourceOrder.current()
        val place = choice.order.withIndex().associate { it.value to it.index }
        // The plugins of one collection count as one source, also when they are listed one by one.
        val collections = plugins.groupBy { it.scrapers.firstOrNull()?.repositoryUrl ?: it.addonId }
        val units = addons.map { it.addonId to listOf(it.addonId) } + collections.map { (key, groups) -> key to groups.map { it.addonId } }
        val chosen = units.sortedBy { (_, ids) -> ids.minOf { place[it] ?: Int.MAX_VALUE } }.take((FIRST - servers).coerceAtLeast(2)).map { it.first }.toSet() + units.filter { (_, ids) -> ids.any { it in choice.always } }.map { it.first }
        val kept = collections.filterKeys { it in chosen }.values.flatMap { groups ->
            var room = PLUGINS
            groups.sortedBy { place[it.addonId] ?: Int.MAX_VALUE }.mapNotNull { group ->
                if (group.addonId in choice.always) return@mapNotNull group
                val scrapers = group.scrapers.take(room)
                room -= scrapers.size
                if (scrapers.isEmpty()) null else group.copy(scrapers = scrapers)
            }
        }
        val own = addons.filter { it.addonId in chosen }
        return First(own, kept, addons.size - own.size + plugins.sumOf { it.scrapers.size } - kept.sumOf { it.scrapers.size })
    }
}
