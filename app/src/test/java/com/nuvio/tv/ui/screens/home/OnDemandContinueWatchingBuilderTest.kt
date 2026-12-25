package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.livetv.ondemand.VodEpisode
import com.nuvio.tv.livetv.ondemand.VodHomeIds
import com.nuvio.tv.livetv.ondemand.VodInfo
import com.nuvio.tv.livetv.ondemand.VodItem
import com.nuvio.tv.livetv.ondemand.VodKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDemandContinueWatchingBuilderTest {
    private val series = VodItem(
        playlistId = "pl",
        kind = VodKind.SERIES,
        id = "show-1",
        name = "Show",
        icon = "https://img/poster.jpg",
        categoryId = "cat",
        ext = null,
        tmdbId = null,
        year = 2024,
        rating = null,
        addedSec = 0
    )
    private val movie = series.copy(kind = VodKind.MOVIE, id = "movie-1", name = "Movie")
    private val seriesContentId = VodHomeIds.metaId(series.uid)
    private val movieContentId = VodHomeIds.metaId(movie.uid)

    private fun episode(season: Int, number: Int) = VodEpisode(
        season = season,
        episode = number,
        id = "e-$season-$number",
        ext = "mp4",
        title = "Episode $number",
        plot = "Plot $number",
        image = "https://img/e-$number.jpg",
        url = "https://cdn/e-$number.mp4"
    )

    private fun progress(
        contentId: String,
        contentType: String,
        season: Int? = null,
        episode: Int? = null,
        position: Long = 30_000L,
        duration: Long = 60_000L,
        lastWatched: Long = 100L,
        videoId: String = contentId,
        episodeTitle: String? = null
    ) = WatchProgress(
        contentId = contentId,
        contentType = contentType,
        name = "Saved",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = videoId,
        season = season,
        episode = episode,
        episodeTitle = episodeTitle,
        position = position,
        duration = duration,
        lastWatched = lastWatched
    )

    @Test
    fun inProgressProviderSeriesStaysInProgress() = runBlocking {
        val items = buildOnDemandContinueWatchingItems(
            progressList = listOf(
                progress(
                    seriesContentId, "series", season = 1, episode = 2,
                    episodeTitle = "Episode 2"
                )
            ),
            dismissedNextUpKeys = emptySet(),
            itemForUid = { if (it == series.uid) series else null },
            infoForItem = { null }
        )

        val item = items.single() as ContinueWatchingItem.InProgress
        assertEquals(seriesContentId, item.progress.contentId)
        assertEquals("series", item.progress.contentType)
        assertEquals("Show", item.progress.name)
        assertEquals("https://img/poster.jpg", item.progress.poster)
        assertEquals("Episode 2", item.episodeDescription)
    }

    @Test
    fun completedProviderEpisodeTurnsIntoNextUpForNextProviderEpisode() = runBlocking {
        val items = buildOnDemandContinueWatchingItems(
            progressList = listOf(
                progress(
                    seriesContentId, "series", season = 1, episode = 1,
                    position = 60_000L, duration = 60_000L
                )
            ),
            dismissedNextUpKeys = emptySet(),
            itemForUid = { if (it == series.uid) series else null },
            infoForItem = { info -> VodInfo(null, null, null, null, null, null, listOf(episode(1, 1), episode(1, 2), episode(2, 1))) }
        )

        val item = items.single() as ContinueWatchingItem.NextUp
        assertEquals(seriesContentId, item.info.contentId)
        assertEquals("series", item.info.contentType)
        assertEquals("Show", item.info.name)
        assertEquals("$seriesContentId:1:2", item.info.videoId)
        assertEquals(1, item.info.season)
        assertEquals(2, item.info.episode)
        assertEquals("Episode 2", item.info.episodeTitle)
        assertEquals("https://img/e-2.jpg", item.info.thumbnail)
        assertEquals(1, item.info.seedSeason)
        assertEquals(1, item.info.seedEpisode)
        assertEquals(2, item.info.remainingEpisodes)
        assertTrue(item.info.hasAired)
    }

    @Test
    fun completedMovieAndFinishedSeriesDropOff() = runBlocking {
        val items = buildOnDemandContinueWatchingItems(
            progressList = listOf(
                progress(movieContentId, "movie", position = 60_000L, duration = 60_000L),
                progress(
                    seriesContentId, "series", season = 2, episode = 1,
                    position = 60_000L, duration = 60_000L
                )
            ),
            dismissedNextUpKeys = emptySet(),
            itemForUid = { uid ->
                when (uid) {
                    movie.uid -> movie
                    series.uid -> series
                    else -> null
                }
            },
            infoForItem = { VodInfo(null, null, null, null, null, null, listOf(episode(1, 1), episode(2, 1))) }
        )

        assertTrue(items.isEmpty())
    }

    @Test
    fun dismissedOrMissingNextUpIsLeftOut() = runBlocking {
        val done = progress(
            seriesContentId, "series", season = 1, episode = 1,
            position = 60_000L, duration = 60_000L
        )
        val dismissed = buildOnDemandContinueWatchingItems(
            progressList = listOf(done),
            dismissedNextUpKeys = setOf(seriesContentId),
            itemForUid = { series },
            infoForItem = { VodInfo(null, null, null, null, null, null, listOf(episode(1, 1), episode(1, 2))) }
        )
        assertTrue(dismissed.isEmpty())

        val missingItem = buildOnDemandContinueWatchingItems(
            progressList = listOf(done),
            dismissedNextUpKeys = emptySet(),
            itemForUid = { null },
            infoForItem = { VodInfo(null, null, null, null, null, null, listOf(episode(1, 1), episode(1, 2))) }
        )
        assertTrue(missingItem.isEmpty())
    }

    @Test
    fun providerCardHiddenWhenNewerAddonCopyIsShowing() = runBlocking {
        VodHomeIds.rememberReal(movie, "tt0133093")
        try {
            val onDemand = progress(VodHomeIds.metaId(movie.uid), "movie", lastWatched = 100L)
            val addon = progress("tt0133093", "movie", lastWatched = 200L)
            val items = buildOnDemandContinueWatchingItems(
                progressList = listOf(onDemand, addon),
                dismissedNextUpKeys = emptySet(),
                itemForUid = { if (it == movie.uid) movie else null },
                infoForItem = { null }
            )
            assertTrue(items.isEmpty())
        } finally {
            VodHomeIds.forgetMatch(movie)
        }
    }

    @Test
    fun latestProgressEntryWinsForEachProviderTitle() = runBlocking {
        val items = buildOnDemandContinueWatchingItems(
            progressList = listOf(
                progress(
                    seriesContentId, "series", season = 1, episode = 1,
                    position = 60_000L, duration = 60_000L, lastWatched = 100L
                ),
                progress(
                    seriesContentId, "series", season = 1, episode = 2,
                    position = 20_000L, duration = 60_000L, lastWatched = 200L
                )
            ),
            dismissedNextUpKeys = emptySet(),
            itemForUid = { series },
            infoForItem = { VodInfo(null, null, null, null, null, null, listOf(episode(1, 1), episode(1, 2), episode(1, 3))) }
        )

        val item = items.single() as ContinueWatchingItem.InProgress
        assertEquals(2, item.progress.episode)
    }
}
