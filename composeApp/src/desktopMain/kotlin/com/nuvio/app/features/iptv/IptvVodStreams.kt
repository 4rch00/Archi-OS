package com.nuvio.app.features.iptv

import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.ExtraStreamGroups
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamProxyHeaders
import com.nuvio.app.features.tmdb.TmdbService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Your provider's own copies of a title, offered in the standard details page's stream list
 * (and the player's sources panel) as "On Demand" — the TV app's behaviour. Registered at
 * startup through [ExtraStreamGroups]; matching is by TMDB/IMDb id when the provider sends
 * them, otherwise by the matched title's name and year.
 */
internal object IptvVodStreams {
    private const val SOURCE_ID = ExtraStreamGroups.ON_DEMAND_ADDON_ID
    private const val SOURCE_NAME = "On Demand"

    fun register() {
        ExtraStreamGroups.provider = { type, videoId, season, episode ->
            groupsFor(type, videoId, season, episode)
        }
    }

    suspend fun groupsFor(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
    ): List<AddonStreamGroup> {
        // Without any enabled IPTV source there is no provider catalogue to wait for; returning
        // at once keeps details Play / player-sources loading from stalling on the 15s wait
        // below (the provider is registered globally at startup).
        if (IptvSettingsStore.load().vodShown != true) return emptyList()
        val enabledSources = IptvSourceStore.load().filter { it.enabled }
        if (enabledSources.isEmpty()) return emptyList()
        var items = IptvSession.guide.movies
        if (items.isEmpty()) {
            // The catalogue loads when Live TV opens; a details-first visit loads it now.
            IptvSession.ensureLoaded(enabledSources, Long.MAX_VALUE)
            var waitedMs = 0L
            while (items.isEmpty() && waitedMs < 15_000L) {
                delay(250L)
                waitedMs += 250L
                items = IptvSession.guide.movies
            }
        }
        if (items.isEmpty()) return emptyList()

        val isSeries = type.equals("series", true)
        val imdbId = parseImdb(videoId)
        val tmdbId = (parseTmdb(videoId)
            ?: TmdbService.ensureTmdbId(videoId.substringBefore(':'), type)?.toIntOrNull())
            ?.takeIf { it > 0 }
        val baseVideoId = when {
            tmdbId != null -> "tmdb:$tmdbId"
            imdbId != null -> imdbId
            else -> videoId.substringBefore(':')
        }
        val meta = runCatching { MetaDetailsRepository.fetch(type, baseVideoId) }.getOrNull()
        val metaName = meta?.name
        val metaYear = meta?.let {
            IptvXtreamVod.yearInText(it.released) ?: IptvXtreamVod.yearInText(it.releaseInfo)
        }
        fun matches(item: VodItem): Boolean = matchesItem(item, tmdbId, imdbId, metaName, metaYear)

        val streams = ArrayList<StreamItem>()
        if (!isSeries) {
            items.filter { it.kind == VodKind.MOVIE && matches(it) && it.url.isNotBlank() }
                .forEach { item -> streams += streamItem(item, episode = null) }
        } else {
            val (seasonNumber, episodeNumber) = resolveSeasonEpisode(videoId, season, episode)
                ?: return emptyList()
            for (item in items.filter { it.kind == VodKind.SERIES && matches(it) }) {
                val episodes = if (item.episodes.isNotEmpty()) {
                    item.episodes
                } else {
                    withContext(Dispatchers.IO) { loadEpisodes(item) }
                }
                val episode = episodes.firstOrNull {
                    it.season == seasonNumber && it.number == episodeNumber
                } ?: continue
                streams += streamItem(item, episode = episode)
            }
        }
        if (streams.isEmpty()) return emptyList()
        return listOf(AddonStreamGroup(addonName = SOURCE_NAME, addonId = SOURCE_ID, streams = streams))
    }

    private suspend fun loadEpisodes(item: VodItem): List<VodEpisode> {
        if (item.seriesId.isBlank()) return item.episodes
        val source = IptvSourceStore.load().firstOrNull { it.id == item.sourceId } ?: return item.episodes
        val episodes = IptvLoader.loadSeriesEpisodes(source, item.seriesId)
        if (episodes.isNotEmpty()) IptvSession.addEpisodes(item.key, episodes)
        return episodes
    }

    private fun streamItem(item: VodItem, episode: VodEpisode?): StreamItem {
        val headers = playbackHeaders(item.headers, item.drm)
        return StreamItem(
            name = item.name,
            title = episode?.title ?: item.name,
            description = listOfNotNull(
                vodQualityOf(item.name),
                item.sourceName.takeIf { it.isNotBlank() },
                item.group.takeIf { it.isNotBlank() },
                episode?.let { "S${it.season}E${it.number}" },
            ).joinToString(" · "),
            url = episode?.url ?: item.url,
            addonName = SOURCE_NAME,
            addonId = SOURCE_ID,
            behaviorHints = StreamBehaviorHints(
                proxyHeaders = headers.takeIf { it.isNotEmpty() }
                    ?.let { StreamProxyHeaders(request = it) },
            ),
        )
    }

    /** Whether a provider title is the title being shown (by id, else by name and year). */
    internal fun matchesItem(
        item: VodItem,
        tmdbId: Int?,
        imdbId: String?,
        metaName: String?,
        metaYear: Int?,
    ): Boolean {
        if (tmdbId != null && tmdbId > 0 && item.tmdbId.validTmdbId().toIntOrNull() == tmdbId) return true
        if (!imdbId.isNullOrBlank() && item.imdbId.equals(imdbId, ignoreCase = true)) return true
        // Adult titles join by id only — a name guess could attach the wrong copy.
        if (isAdultGroup(item.group)) return false
        if (!metaName.isNullOrBlank() &&
            IptvVodOrder.titleKey(IptvVodMetadata.cleanTitle(item.name)) ==
            IptvVodOrder.titleKey(IptvVodMetadata.cleanTitle(metaName))
        ) {
            val year = item.year ?: yearInName(item.name)
            if (year == null || metaYear == null || year == metaYear) return true
        }
        return false
    }

    internal fun parseImdb(videoId: String): String? =
        videoId.substringBefore(':').takeIf { it.startsWith("tt", ignoreCase = true) }

    internal fun parseTmdb(videoId: String): Int? =
        videoId.takeIf { it.startsWith("tmdb:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.substringBefore(':')
            ?.toIntOrNull()

    /** The season/episode being asked for, from the caller's numbers or the video id's tail. */
    internal fun resolveSeasonEpisode(videoId: String, season: Int?, episode: Int?): Pair<Int, Int>? {
        if (season != null && episode != null) return season to episode
        val numbers = videoId.split(':').mapNotNull { it.toIntOrNull() }
        return if (numbers.size >= 2) numbers[numbers.size - 2] to numbers[numbers.size - 1] else null
    }
}
