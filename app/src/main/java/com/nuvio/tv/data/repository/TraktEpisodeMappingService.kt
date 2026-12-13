package com.nuvio.tv.data.repository

import android.util.Log
import com.nuvio.tv.data.remote.api.TraktApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

internal sealed interface AddonEpisodeResolution {
    data object Unchanged : AddonEpisodeResolution
    data class Mapped(val entry: EpisodeMappingEntry) : AddonEpisodeResolution
    data object Unavailable : AddonEpisodeResolution
}

@Singleton
class TraktEpisodeMappingService @Inject constructor(
    private val traktApi: TraktApi,
    private val traktAuthService: TraktAuthService,
    private val addonEpisodeListService: AddonEpisodeListService
) {
    companion object {
        private const val TAG = "TraktEpMapSvc"
    }

    internal suspend fun isTraktAuthenticated(): Boolean =
        traktAuthService.getCurrentAuthState().isAuthenticated

    private val cacheMutex = Mutex()
    private val mappingCache = mutableMapOf<String, EpisodeMappingEntry>()
    private val traktEpisodesCache = mutableMapOf<String, List<EpisodeMappingEntry>>()
    private val reverseMappingCache = mutableMapOf<String, EpisodeMappingEntry>()
    private val traktEpisodesInFlight = mutableMapOf<String, CompletableDeferred<List<EpisodeMappingEntry>>>()

    internal suspend fun prefetchEpisodeMapping(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): EpisodeMappingEntry? {
        return resolveEpisodeMapping(contentId, contentType, videoId, season, episode)
    }

    /**
     * Pre-fetches addon episode data for [contentIds] so that subsequent calls to
     * [resolveAddonEpisodeMapping] hit the cache. Limits concurrency to [concurrency].
     */
    internal suspend fun prefetchAddonEpisodes(
        contentIds: List<String>,
        concurrency: Int = 8
    ) = addonEpisodeListService.prefetch(contentIds, concurrency)

    internal suspend fun resolveAddonEpisodeMapping(
        contentId: String?,
        contentType: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String? = null
    ): EpisodeMappingEntry? =
        (resolveAddonEpisode(contentId, contentType, season, episode, episodeTitle) as? AddonEpisodeResolution.Mapped)?.entry

    internal suspend fun resolveAddonEpisode(
        contentId: String?,
        contentType: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String? = null
    ): AddonEpisodeResolution {
        if (!traktAuthService.getCurrentAuthState().isAuthenticated) return AddonEpisodeResolution.Unavailable

        val requestedSeason = season ?: return AddonEpisodeResolution.Unchanged
        val requestedEpisode = episode ?: return AddonEpisodeResolution.Unchanged
        val resolvedContentId = contentId?.takeIf { it.isNotBlank() } ?: return AddonEpisodeResolution.Unchanged
        val resolvedContentType = contentType?.takeIf { it.isNotBlank() } ?: return AddonEpisodeResolution.Unchanged
        val reverseKey = reverseCacheKey(
            contentId = resolvedContentId,
            contentType = resolvedContentType,
            season = requestedSeason,
            episode = requestedEpisode,
            title = episodeTitle
        )
        cacheMutex.withLock {
            reverseMappingCache[reverseKey]?.let { return AddonEpisodeResolution.Mapped(it) }
        }

        val addonEpisodes = getAddonEpisodes(resolvedContentId, resolvedContentType)
        if (addonEpisodes.isEmpty()) return AddonEpisodeResolution.Unavailable

        // Like the mobile app, only remap when the addon lacks this exact episode. Remapping
        // episodes the addon already has mis-maps long shows whose season counts differ
        // somewhere (e.g. The Daily Show), since the fallback is a whole-show index.
        val addonHasEpisode = addonEpisodes.any {
            it.season == requestedSeason && it.episode == requestedEpisode
        }

        val showLookupId = resolveShowLookupId(contentId = resolvedContentId, videoId = null)
            ?: return AddonEpisodeResolution.Unchanged
        val traktEpisodes = getTraktEpisodes(showLookupId)
        if (traktEpisodes.isEmpty()) return AddonEpisodeResolution.Unavailable
        if (addonHasEpisode && hasSameSeasonNumbers(addonEpisodes, traktEpisodes)) {
            return AddonEpisodeResolution.Unchanged
        }

        val mapped = reverseRemapEpisodeByTitleOrIndex(
            requestedSeason = requestedSeason,
            requestedEpisode = requestedEpisode,
            requestedTitle = episodeTitle,
            addonEpisodes = addonEpisodes,
            traktEpisodes = traktEpisodes
        ) ?: return AddonEpisodeResolution.Unchanged

        cacheMutex.withLock {
            reverseMappingCache[reverseKey] = mapped
        }
        return AddonEpisodeResolution.Mapped(mapped)
    }

    internal suspend fun getCachedEpisodeMapping(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): EpisodeMappingEntry? {
        val key = cacheKey(contentId, contentType, videoId, season, episode) ?: return null
        return cacheMutex.withLock { mappingCache[key] }
    }

    internal suspend fun resolveEpisodeMapping(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?,
        episodeTitle: String? = null
    ): EpisodeMappingEntry? {
        if (!traktAuthService.getCurrentAuthState().isAuthenticated) return null

        val key = cacheKey(contentId, contentType, videoId, season, episode) ?: return null
        cacheMutex.withLock {
            mappingCache[key]?.let { return it }
        }

        val requestedSeason = season ?: return null
        val requestedEpisode = episode ?: return null
        val resolvedContentId = contentId?.takeIf { it.isNotBlank() } ?: return null
        val resolvedContentType = contentType?.takeIf { it.isNotBlank() } ?: return null

        val addonEpisodes = getAddonEpisodes(resolvedContentId, resolvedContentType)
        if (addonEpisodes.isEmpty()) return null

        val showLookupId = resolveShowLookupId(contentId = resolvedContentId, videoId = videoId) ?: return null
        val traktEpisodes = getTraktEpisodes(showLookupId)
        if (traktEpisodes.isEmpty()) return null

        if (hasSameSeasonStructure(addonEpisodes, traktEpisodes)) {
            return null
        }

        // Writes (scrobbles, marking watched/unwatched) keep the addon's number when Trakt has
        // that exact episode, both list the same seasons and no unique title match says
        // otherwise, matching how reads keep Trakt's number when the addon has it. Episodes
        // Trakt lacks, and shows split into different seasons (anime), use the index.
        val mapped = remapEpisodeByTitleOrIndex(
            requestedSeason = requestedSeason,
            requestedEpisode = requestedEpisode,
            requestedVideoId = videoId,
            requestedTitle = episodeTitle,
            addonEpisodes = addonEpisodes,
            traktEpisodes = traktEpisodes,
            preferSameNumberOverIndex = hasSameSeasonNumbers(addonEpisodes, traktEpisodes)
        ) ?: return null

        cacheMutex.withLock {
            mappingCache[key] = mapped
        }
        return mapped
    }

    private suspend fun getAddonEpisodes(
        contentId: String,
        contentType: String
    ): List<EpisodeMappingEntry> = addonEpisodeListService.episodes(contentId, contentType)

    private suspend fun getTraktEpisodes(showLookupId: String): List<EpisodeMappingEntry> {
        cacheMutex.withLock {
            traktEpisodesCache[showLookupId]?.let { return it }
        }

        val existingDeferred = cacheMutex.withLock { traktEpisodesInFlight[showLookupId] }
        if (existingDeferred != null) {
            return try { existingDeferred.await() } catch (_: Exception) { emptyList() }
        }

        val deferred = CompletableDeferred<List<EpisodeMappingEntry>>()
        val weOwn = cacheMutex.withLock {
            traktEpisodesCache[showLookupId]?.let { return it }
            if (traktEpisodesInFlight.containsKey(showLookupId)) {
                false
            } else {
                traktEpisodesInFlight[showLookupId] = deferred
                true
            }
        }
        if (!weOwn) {
            val other = cacheMutex.withLock { traktEpisodesInFlight[showLookupId] }
            return try { other?.await() ?: emptyList() } catch (_: Exception) { emptyList() }
        }

        try {
            val seasonsResponse = traktAuthService.executeAuthorizedRequest { authHeader ->
                traktApi.getShowSeasons(
                    authorization = authHeader,
                    id = showLookupId,
                    extended = "full,episodes"
                )
            } ?: run {
                deferred.complete(emptyList())
                return emptyList()
            }
            if (!seasonsResponse.isSuccessful) {
                Log.w(
                    TAG,
                    "getTraktEpisodes: seasons request failed code=${seasonsResponse.code()} id=$showLookupId"
                )
                deferred.complete(emptyList())
                return emptyList()
            }

            val traktEpisodes = seasonsResponse.body()
                .orEmpty()
                .asSequence()
                .filter { (it.number ?: 0) > 0 }
                .sortedBy { it.number }
                .flatMap { seasonDto ->
                    seasonDto.episodes.orEmpty().asSequence()
                        .mapNotNull { episodeDto ->
                            val seasonNumber = episodeDto.season ?: seasonDto.number ?: return@mapNotNull null
                            val episodeNumber = episodeDto.number ?: return@mapNotNull null
                            EpisodeMappingEntry(
                                season = seasonNumber,
                                episode = episodeNumber,
                                title = episodeDto.title,
                                airedAtMs = parseEpisodeAiredAtMs(episodeDto.firstAired)
                            )
                        }
                }
                .toList()

            if (traktEpisodes.isNotEmpty()) {
                cacheMutex.withLock {
                    traktEpisodesCache[showLookupId] = traktEpisodes
                }
            }
            deferred.complete(traktEpisodes)
            return traktEpisodes
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // Waiters must not be left awaiting a flight whose owner went away (navigation or a
            // cancelled rating), or every later lookup for this show hangs on that deferred.
            deferred.complete(emptyList())
            throw cancelled
        } catch (error: Throwable) {
            deferred.completeExceptionally(error)
            throw error
        } finally {
            cleanupTraktFlight(showLookupId, deferred)
        }
    }

    private suspend fun cleanupTraktFlight(
        showLookupId: String,
        deferred: CompletableDeferred<List<EpisodeMappingEntry>>
    ) {
        // Cleanup runs even when the caller is being cancelled (navigation). Locking a contended
        // mutex from a cancelled coroutine throws, leaving this flight mapped to a completed
        // deferred and every later lookup for the show empty.
        withContext(kotlinx.coroutines.NonCancellable) {
            cacheMutex.withLock {
                if (traktEpisodesInFlight[showLookupId] === deferred) {
                    traktEpisodesInFlight.remove(showLookupId)
                }
            }
        }
    }

    private fun cacheKey(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): String? {
        val resolvedContentId = contentId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val resolvedContentType = contentType?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val resolvedSeason = season ?: return null
        val resolvedEpisode = episode ?: return null
        val resolvedVideoId = videoId?.trim().orEmpty()
        return "$resolvedContentType|$resolvedContentId|$resolvedVideoId|$resolvedSeason|$resolvedEpisode"
    }

    private fun reverseCacheKey(
        contentId: String,
        contentType: String,
        season: Int,
        episode: Int,
        title: String?
    ): String {
        val normalizedTitle = title?.trim()?.lowercase().orEmpty()
        return "reverse|${contentType.trim().lowercase()}|${contentId.trim()}|$season|$episode|$normalizedTitle"
    }

    private fun resolveShowLookupId(contentId: String?, videoId: String?): String? {
        val contentIds = toTraktIds(parseContentIds(contentId))
        if (contentIds.hasAnyId()) {
            return when {
                !contentIds.imdb.isNullOrBlank() -> contentIds.imdb
                contentIds.trakt != null -> contentIds.trakt.toString()
                !contentIds.slug.isNullOrBlank() -> contentIds.slug
                else -> null
            }
        }

        val videoIds = toTraktIds(parseContentIds(videoId))
        return when {
            !videoIds.imdb.isNullOrBlank() -> videoIds.imdb
            videoIds.trakt != null -> videoIds.trakt.toString()
            !videoIds.slug.isNullOrBlank() -> videoIds.slug
            else -> null
        }
    }
}
