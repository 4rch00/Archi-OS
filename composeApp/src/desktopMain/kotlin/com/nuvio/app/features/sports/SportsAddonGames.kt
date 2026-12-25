package com.nuvio.app.features.sports

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.iptv.IptvAddonChannels
import com.nuvio.app.features.iptv.IptvSource
import com.nuvio.app.features.iptv.IptvSourceStore
import com.nuvio.app.features.iptv.LiveChannel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Games from the installed sports addons, found the way the TV app finds them: every live game
 * catalog of every installed addon counts, whether or not it was added as a Live TV source. Movie
 * and TV-channel catalogs are left out. The channels go through [matchSportsChannels] like the
 * playlist channels do, and play through the addon's own stream lookup.
 *
 * Cached for a few minutes, since the games change through the day.
 */
internal object SportsAddonGames {
    /** How long a scan stays fresh before the next one runs. */
    const val REFRESH_MS = 5 * 60_000L

    private val gameCatalogTypes = setOf("sport", "sports", "events")
    private val mutex = Mutex()
    private var cached: List<LiveChannel> = emptyList()
    private var cachedAt = 0L

    /** The games the installed sports addons list now. Empty (and not cached) while no addon is ready. */
    suspend fun channels(): List<LiveChannel> = mutex.withLock {
        val now = System.currentTimeMillis()
        if (cachedAt > 0L && now - cachedAt < REFRESH_MS) return@withLock cached

        val catalogs = gameCatalogs()
        if (catalogs.isEmpty()) return@withLock emptyList()

        val saved = IptvSourceStore.load()
        val loaded = coroutineScope {
            catalogs.map { catalog ->
                async {
                    // One addon that fails must not stop the others.
                    runCatching { IptvAddonChannels.load(sourceOf(catalog, saved), canWait = true) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        cached = loaded.distinctBy(::sameGameKey)
        cachedAt = System.currentTimeMillis()
        cached
    }

    /** Waits (up to 20 seconds) for the installed addons to finish loading, then lists their game catalogs. */
    private suspend fun gameCatalogs(): List<IptvAddonChannels.LiveCatalog> {
        AddonRepository.initialize()
        withTimeoutOrNull(20_000) {
            AddonRepository.uiState.first { state ->
                state.addons.isNotEmpty() && state.addons.none { it.isRefreshing }
            }
        }
        return IptvAddonChannels.availableCatalogs()
            .filter { it.catalogType.trim().lowercase() in gameCatalogTypes }
    }

    /**
     * The same source shape a Live TV addon source has, so its channel keys match the Live TV ones. A
     * catalog already saved as a Live TV source (matched by add-on address, catalog id and type) keeps
     * that source's id, which can be an older "addon|<url>|<catalog>" id or one synced from the TV, so
     * its games are not listed twice.
     */
    private fun sourceOf(catalog: IptvAddonChannels.LiveCatalog, saved: List<IptvSource>): IptvSource = IptvSource(
        id = saved.firstOrNull { IptvAddonChannels.isSourceFor(it, catalog) }?.id
            ?: IptvAddonChannels.sourceId(catalog.manifestUrl, catalog.catalogId, catalog.catalogType),
        name = "${catalog.addonName} · ${catalog.catalogName}",
        url = catalog.manifestUrl,
        kind = "addon",
        catalogId = catalog.catalogId,
        catalogType = catalog.catalogType,
    )

    /**
     * What makes two channels the same game channel: for an add-on channel, the add-on's address (without
     * "/manifest.json"), the type and the item id its stream is asked for with, whatever source id it
     * came under; any other channel, its key.
     */
    fun sameGameKey(channel: LiveChannel): String {
        val manifest = channel.addonManifestUrl
        val item = channel.addonItemId
        if (manifest.isNullOrBlank() || item.isNullOrBlank()) return channel.key
        return "addon:${IptvAddonChannels.addonBaseUrl(manifest)}|${IptvAddonChannels.liveType(channel.addonType)}|$item"
    }
}
