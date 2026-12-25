package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.domain.model.WatchProgress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VodContinueTwinsTest {
    private val remembered = mutableListOf<VodItem>()

    @After
    fun tearDown() {
        remembered.forEach { VodHomeIds.forgetMatch(it) }
        VodContinueTwins.collapse(emptyList())
    }

    private fun vodItem(id: String, kind: VodKind = VodKind.MOVIE, name: String = "The Matrix"): VodItem =
        VodItem(
            playlistId = "pl",
            kind = kind,
            id = id,
            name = name,
            icon = "https://img/poster.jpg",
            categoryId = "cat",
            ext = null,
            tmdbId = "603",
            year = 1999,
            rating = null,
            addedSec = 0
        ).also { remembered += it }

    private fun progress(
        contentId: String,
        contentType: String,
        name: String,
        lastWatched: Long,
        season: Int? = null,
        episode: Int? = null
    ) = WatchProgress(
        contentId = contentId,
        contentType = contentType,
        name = name,
        poster = null,
        backdrop = null,
        logo = null,
        videoId = contentId,
        season = season,
        episode = episode,
        episodeTitle = null,
        position = 30_000L,
        duration = 60_000L,
        lastWatched = lastWatched
    )

    @Test
    fun `newer addon copy is shown and hides the older On Demand copy`() {
        val item = vodItem("movie-1")
        VodHomeIds.rememberReal(item, "tt0133093")
        val odId = VodHomeIds.metaId(item.uid)
        val addon = progress("tt0133093", "movie", "The Matrix", lastWatched = 200L)
        val od = progress(odId, "movie", "The Matrix (1999) 4K", lastWatched = 100L)

        val shown = VodContinueTwins.collapse(listOf(od, addon))

        assertEquals(listOf(addon), shown)
        assertEquals(listOf(odId), VodContinueTwins.twinsOf("tt0133093"))
        assertTrue(VodContinueTwins.twinsOf(odId).isEmpty())
    }

    @Test
    fun `newer On Demand copy is shown and hides the older addon copy`() {
        val item = vodItem("movie-2")
        VodHomeIds.rememberReal(item, "tt0133093")
        val odId = VodHomeIds.metaId(item.uid)
        val addon = progress("tt0133093", "movie", "The Matrix", lastWatched = 100L)
        val od = progress(odId, "movie", "The Matrix (1999)", lastWatched = 300L)

        val shown = VodContinueTwins.collapse(listOf(addon, od))

        assertEquals(listOf(od), shown)
        assertEquals(listOf("tt0133093"), VodContinueTwins.twinsOf(odId))
    }

    @Test
    fun `different titles are both kept`() {
        val item = vodItem("movie-3", name = "Another Film")
        VodHomeIds.rememberReal(item, "tt9999999")
        val odId = VodHomeIds.metaId(item.uid)
        val addon = progress("tt0133093", "movie", "The Matrix", lastWatched = 100L)
        val od = progress(odId, "movie", "Another Film", lastWatched = 200L)

        val shown = VodContinueTwins.collapse(listOf(addon, od))

        assertEquals(listOf(od, addon), shown)
        assertTrue(VodContinueTwins.twinsOf(odId).isEmpty())
        assertTrue(VodContinueTwins.twinsOf("tt0133093").isEmpty())
    }

    @Test
    fun `series copy keeps the show name from its matched addon id`() {
        val item = vodItem("series-1", kind = VodKind.SERIES, name = "Severance")
        VodHomeIds.rememberReal(item, "tt11280740")
        val odId = VodHomeIds.metaId(item.uid)
        val addonEpisode = progress(
            "tt11280740", "series", "Severance", lastWatched = 100L, season = 1, episode = 2
        )
        val odEpisode = progress(
            odId, "series", "Severance (2022)", lastWatched = 200L, season = 1, episode = 3
        )

        val shown = VodContinueTwins.collapse(listOf(addonEpisode, odEpisode))

        assertEquals(listOf(odEpisode), shown)
        assertEquals(listOf("tt11280740"), VodContinueTwins.twinsOf(odId))
    }

    @Test
    fun `clearing On Demand items clears remembered twins`() {
        val item = vodItem("movie-4")
        VodHomeIds.rememberReal(item, "tt0133093")
        val odId = VodHomeIds.metaId(item.uid)
        val addon = progress("tt0133093", "movie", "The Matrix", lastWatched = 200L)
        val od = progress(odId, "movie", "The Matrix", lastWatched = 100L)
        VodContinueTwins.collapse(listOf(addon, od))
        assertEquals(listOf(odId), VodContinueTwins.twinsOf("tt0133093"))

        VodContinueTwins.collapse(listOf(addon))

        assertTrue(VodContinueTwins.twinsOf("tt0133093").isEmpty())
    }

    @Test
    fun `On Demand copy still matches by name when no addon id was matched`() {
        val item = vodItem("movie-5")
        val odId = VodHomeIds.metaId(item.uid)
        val addon = progress("tt0133093", "movie", "The Matrix", lastWatched = 200L)
        val od = progress(odId, "movie", "The Matrix (1999)", lastWatched = 100L)

        val shown = VodContinueTwins.collapse(listOf(od, addon))

        assertEquals(listOf(addon), shown)
        assertEquals(listOf(odId), VodContinueTwins.twinsOf("tt0133093"))
    }
}
