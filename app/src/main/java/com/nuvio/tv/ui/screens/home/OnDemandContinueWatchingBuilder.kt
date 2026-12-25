package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.livetv.ondemand.OnDemandDatabase
import com.nuvio.tv.livetv.ondemand.VodContinueTwins
import com.nuvio.tv.livetv.ondemand.VodHomeIds
import com.nuvio.tv.livetv.ondemand.VodInfo
import com.nuvio.tv.livetv.ondemand.VodItem
import com.nuvio.tv.livetv.ondemand.VodKind
import com.nuvio.tv.livetv.ondemand.nextProviderEpisode
import com.nuvio.tv.livetv.ondemand.providerEpisodeVideoId
import com.nuvio.tv.livetv.ondemand.remainingProviderEpisodes

/**
 * Builds the On Demand Continue Watching row from saved provider progress, one card per title:
 * the latest in-progress episode stays In Progress, and a completed series episode turns into
 * Next Up for the provider's next episode. Completed movies and finished series drop off.
 */
internal suspend fun buildOnDemandContinueWatchingItems(
    progressList: List<WatchProgress>,
    dismissedNextUpKeys: Set<String>,
    itemForUid: suspend (String) -> VodItem?,
    infoForItem: suspend (VodItem) -> VodInfo?
): List<ContinueWatchingItem> {
    // A newer addon copy hides the provider card, keeping one card across both Home rows.
    val hiddenTwins = VodContinueTwins.hiddenIds(progressList)
    val onDemandProgress = progressList
        .asSequence()
        .filter { VodHomeIds.isOnDemandContentId(it.contentId) && it.contentId !in hiddenTwins }
        .filter { it.isCompleted() || it.position > 0L || (it.progressPercent ?: 0f) > 0f }
        .sortedByDescending { it.lastWatched }
        .toList()
    if (onDemandProgress.isEmpty()) return emptyList()

    val entriesByContent = LinkedHashMap<String, MutableList<WatchProgress>>()
    for (entry in onDemandProgress) {
        entriesByContent.getOrPut(entry.contentId) { mutableListOf() }.add(entry)
    }

    val items = ArrayList<ContinueWatchingItem>(entriesByContent.size)
    for ((contentId, entries) in entriesByContent) {
        val latest = entries.first()
        val uid = VodHomeIds.uidOfProgress(contentId) ?: continue
        val item = itemForUid(uid) ?: continue
        val type = if (item.kind == VodKind.SERIES) "series" else "movie"
        val displayTitle = OnDemandDatabase.displayTitle(item.name)

        if (!latest.isCompleted()) {
            items += ContinueWatchingItem.InProgress(
                progress = latest.copy(
                    name = displayTitle,
                    poster = latest.poster ?: item.icon,
                    contentType = type
                ),
                episodeDescription = latest.episodeTitle,
                originalPoster = item.icon
            )
            continue
        }

        if (item.kind != VodKind.SERIES) continue
        if (nextUpDismissKey(contentId, latest.season, latest.episode) in dismissedNextUpKeys) continue

        val info = infoForItem(item) ?: continue
        val episodes = info.episodes
        if (episodes.isEmpty()) continue
        val next = nextProviderEpisode(
            episodes = episodes,
            watchedSeason = latest.season,
            watchedEpisode = latest.episode,
            excludedSeasons = latest.excludedNextUpSeasons
        ) ?: continue
        val watchedKeys = entries
            .filter { it.isCompleted() }
            .mapNotNull { entry ->
                val season = entry.season ?: return@mapNotNull null
                val episode = entry.episode ?: return@mapNotNull null
                season to episode
            }
            .toSet()

        items += ContinueWatchingItem.NextUp(
            info = NextUpInfo(
                contentId = contentId,
                contentType = "series",
                name = displayTitle,
                poster = latest.poster ?: item.icon,
                backdrop = latest.backdrop,
                logo = latest.logo,
                videoId = providerEpisodeVideoId(contentId, next.season, next.episode),
                season = next.season,
                episode = next.episode,
                episodeTitle = next.title,
                episodeDescription = next.plot,
                thumbnail = next.image,
                released = null,
                hasAired = true,
                lastWatched = latest.lastWatched,
                sortTimestamp = latest.lastWatched,
                seedSeason = latest.season,
                seedEpisode = latest.episode,
                remainingEpisodes = remainingProviderEpisodes(episodes, watchedKeys)
            ),
            originalPoster = item.icon
        )
    }
    return items
}
