package com.nuvio.app.features.iptv

import com.nuvio.app.features.iptv.sync.LiveTvSyncLocal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files

/**
 * Favourites in the TV app's form, so a channel starred on a TV is starred here and the other
 * way round (they travel as the shared setup's "favorites").
 *
 * The TV names a channel "<playlist id>|<tvg-id>|<name>" (plus "#2"… when a playlist has the same
 * channel twice); the desktop's own keys are "<playlist id>:<hash>". Both know the playlist, the
 * tvg-id and the name, which is what [matches] compares.
 */
internal object IptvTvFavorites {
    private val json = Json { ignoreUnknownKeys = true }
    private fun path(profile: Int) = IptvSourceStore.dataDir().resolve(IptvFavoriteLists.fileName("tv-favorites", profile))

    /** In the TV's order (its Favourites group keeps the order they were added). */
    fun load(profile: Int = IptvFavoriteLists.activeProfile): List<String> = runCatching {
        val f = path(profile)
        // First run with this feature: start from the favourites already in the synced setup.
        if (!Files.isRegularFile(f)) LiveTvSyncLocal.sharedFavorites(profile)
        else json.parseToJsonElement(Files.readString(f)).jsonArray.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.map(com.nuvio.app.core.sync.SharedSources::favorite).distinct()
    }.getOrDefault(emptyList())

    /** Whether the list was ever kept here: an empty one was emptied on purpose. */
    fun isSaved(profile: Int): Boolean = Files.isRegularFile(path(profile))

    fun save(keys: List<String>, profile: Int = IptvFavoriteLists.activeProfile) {
        runCatching {
            val f = path(profile)
            Files.createDirectories(f.parent)
            Files.writeString(f, JsonArray(keys.distinct().map(::JsonPrimitive)).toString())
            IptvSourceStore.setOwnerOnly(f)
        }
        LiveTvSyncLocal.noteChanged()
    }

    /** This channel as the TV would name it. */
    fun keyFor(channel: LiveChannel): String =
        // An add-on's channel has no guide id there; written with one, no TV and no phone found the favourite.
        if (channel.addonManifestUrl.isNullOrBlank()) "${channel.sourceId}|${channel.tvgId.orEmpty()}|${channel.name}"
        else "${channel.sourceId}||${channel.name.replace('\n', ' ').replace('\r', ' ')}"

    private data class Parts(val playlist: String, val tvgId: String, val name: String)

    private fun parts(key: String): Parts? {
        val p = key.split('|', limit = 3)
        if (p.size < 3) return null
        return Parts(p[0], p[1], p[2])
    }

    /** The desktop keys of [channels] that [tvKeys] name. */
    fun matching(channels: List<LiveChannel>, tvKeys: List<String>): Set<String> =
        orderedMatches(channels, tvKeys).toSet()

    /**
     * The desktop keys of [channels] that [tvKeys] name, in the TVs' order (the order of [tvKeys]).
     * A channel named by several entries appears at its first one.
     */
    fun orderedMatches(channels: List<LiveChannel>, tvKeys: List<String>): List<String> {
        if (tvKeys.isEmpty() || channels.isEmpty()) return emptyList()
        val byExact = HashMap<String, MutableList<String>>()
        val byName = HashMap<String, MutableList<String>>()
        for (c in channels) {
            byExact.getOrPut("${c.sourceId}|${c.tvgId.orEmpty()}|${c.name}") { mutableListOf() } += c.key
            byName.getOrPut("${c.sourceId}|${c.name}") { mutableListOf() } += c.key
        }
        val result = LinkedHashSet<String>()
        for (key in tvKeys) {
            // "Name#2": the TV's second copy of the same channel; also try without it.
            for (k in listOf(key, key.replace(Regex("#\\d+$"), ""))) {
                val p = parts(k) ?: continue
                byExact["${p.playlist}|${p.tvgId}|${p.name}"]?.let(result::addAll)
                byName["${p.playlist}|${p.name}"]?.let(result::addAll)
            }
        }
        return result.toList()
    }

    /**
     * [tvKeys] after the favourites were edited here: [chosen] in this order, then the entries that name
     * no channel loaded now (a playlist that is off, or still loading), which the edit could not see.
     */
    fun reordered(channels: List<LiveChannel>, tvKeys: List<String>, chosen: List<LiveChannel>): List<String> {
        val loaded = channels.mapTo(HashSet()) { "${it.sourceId}|${it.name}" }
        val unseen = tvKeys.filter { key ->
            listOf(key, key.replace(Regex("#\\d+$"), "")).none { k -> parts(k)?.let { "${it.playlist}|${it.name}" in loaded } == true }
        }
        val names = tvNames(channels, chosen)
        return (chosen.map { names[it.key] ?: keyFor(it) } + unseen).distinct()
    }

    /**
     * How the TV names each of [wanted], with the "#2", "#3"… it gives the further copies of a channel
     * that is in the playlist [channels] more than once: without it, the TV finds only the first.
     */
    fun tvNames(channels: List<LiveChannel>, wanted: Collection<LiveChannel>): Map<String, String> {
        val bases = wanted.mapTo(HashSet(), ::keyFor)
        val copies = HashMap<String, Int>()
        val names = HashMap<String, String>()
        for (channel in channels) {
            val base = keyFor(channel)
            if (base !in bases) continue
            val copy = copies.merge(base, 1, Int::plus)!!
            names.putIfAbsent(channel.key, if (copy == 1) base else "$base#$copy")
        }
        return names
    }

    /** [tvKeys] without the entries that name [channel]. */
    fun without(tvKeys: List<String>, channel: LiveChannel): List<String> =
        tvKeys.filterNot { key -> matching(listOf(channel), listOf(key)).isNotEmpty() }
}
