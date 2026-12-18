package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.Video

/** Stable player video id for a provider episode: `<contentId>:<season>:<episode>`. */
internal fun providerEpisodeVideoId(contentId: String, season: Int, episode: Int): String =
    "$contentId:$season:$episode"

/** Provider episodes as playable player videos, in season/episode order. */
internal fun providerEpisodeVideos(contentId: String, episodes: List<VodEpisode>): List<Video> =
    episodes
        .sortedWith(compareBy<VodEpisode> { it.season }.thenBy { it.episode })
        .map { episode ->
            Video(
                id = providerEpisodeVideoId(contentId, episode.season, episode.episode),
                title = episode.title.ifBlank { "Episode ${episode.episode}" },
                released = null,
                thumbnail = episode.image,
                season = episode.season,
                episode = episode.episode,
                overview = episode.plot,
                available = true
            )
        }

/** Finds a provider episode, including the single-season providers that number episodes only. */
internal fun findVodEpisode(
    episodes: List<VodEpisode>,
    season: Int?,
    episode: Int?
): VodEpisode? {
    val ordered = episodes.sortedWith(compareBy<VodEpisode> { it.season }.thenBy { it.episode })
    if (ordered.isEmpty()) return null
    if (season == null && episode == null) return ordered.first()
    val exact = ordered.firstOrNull { it.season == season && it.episode == episode }
    if (exact != null) return exact
    if (ordered.map { it.season }.distinct().size == 1 && episode != null) {
        return ordered.firstOrNull { it.episode == episode }
    }
    return null
}

/** The next provider episode after the watched one, skipping excluded seasons. */
internal fun nextProviderEpisode(
    episodes: List<VodEpisode>,
    watchedSeason: Int?,
    watchedEpisode: Int?,
    excludedSeasons: Set<Int> = emptySet()
): VodEpisode? {
    val ordered = episodes
        .sortedWith(compareBy<VodEpisode> { it.season }.thenBy { it.episode })
        .filterNot { it.season in excludedSeasons }
    if (watchedSeason == null || watchedEpisode == null) return ordered.firstOrNull()
    return ordered.firstOrNull { episode ->
        episode.season > watchedSeason ||
            (episode.season == watchedSeason && episode.episode > watchedEpisode)
    }
}

/** Provider episodes with no completed progress yet, for the "episodes left" badge. */
internal fun remainingProviderEpisodes(
    episodes: List<VodEpisode>,
    watchedEpisodes: Set<Pair<Int, Int>>
): Int = episodes.count { (it.season to it.episode) !in watchedEpisodes }

/** A provider-only stream for the player, in the same group as the stream cards. */
internal fun onDemandPlaybackStream(resolved: OnDemandPlay.Resolved): Stream = Stream(
    name = OnDemandStreams.GROUP_NAME,
    title = resolved.title,
    description = null,
    url = resolved.url,
    ytId = null,
    infoHash = null,
    fileIdx = null,
    externalUrl = null,
    behaviorHints = StreamBehaviorHints(
        notWebReady = null,
        bingeGroup = OnDemandStreams.BINGE_GROUP,
        countryWhitelist = null,
        proxyHeaders = null
    ),
    addonName = OnDemandStreams.GROUP_NAME,
    addonLogo = null
)
