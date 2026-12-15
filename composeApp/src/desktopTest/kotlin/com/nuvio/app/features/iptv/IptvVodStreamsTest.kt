package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Provider copies joining a title's standard stream list: id parsing and title matching. */
class IptvVodStreamsTest {
    private fun item(
        name: String,
        kind: VodKind = VodKind.MOVIE,
        year: Int? = null,
        tmdbId: String = "",
        imdbId: String = "",
    ) = VodItem(
        key = name,
        sourceId = "pl1",
        sourceName = "Provider",
        name = name,
        logo = null,
        group = "Action",
        number = 1,
        url = "http://x/$name",
        headers = emptyMap(),
        drm = null,
        kind = kind,
        year = year,
        tmdbId = tmdbId,
        imdbId = imdbId,
    )

    @Test
    fun `ids parse out of video ids`() {
        assertEquals("tt0137523", IptvVodStreams.parseImdb("tt0137523"))
        assertEquals("tt0137523", IptvVodStreams.parseImdb("tt0137523:1:5"))
        assertEquals(null, IptvVodStreams.parseImdb("tmdb:550"))
        assertEquals(550, IptvVodStreams.parseTmdb("tmdb:550"))
        assertEquals(550, IptvVodStreams.parseTmdb("tmdb:550:1:5"))
        assertEquals(null, IptvVodStreams.parseTmdb("tt0137523"))
    }

    @Test
    fun `season and episode come from params or the id tail`() {
        assertEquals(2 to 7, IptvVodStreams.resolveSeasonEpisode("tt1:2:7", season = null, episode = null))
        assertEquals(2 to 7, IptvVodStreams.resolveSeasonEpisode("tmdb:99:2:7", season = null, episode = null))
        assertEquals(3 to 1, IptvVodStreams.resolveSeasonEpisode("tt1", season = 3, episode = 1))
        assertEquals(null, IptvVodStreams.resolveSeasonEpisode("tt1", season = null, episode = null))
        assertEquals(null, IptvVodStreams.resolveSeasonEpisode("550", season = null, episode = null))
    }

    @Test
    fun `matching prefers ids, then title with year`() {
        val byTmdb = item("Provider Name", year = 1999, tmdbId = "550")
        assertTrue(IptvVodStreams.matchesItem(byTmdb, tmdbId = 550, imdbId = null, metaName = "Other", metaYear = 2020))

        val byImdb = item("Provider Name", imdbId = "tt0137523")
        assertTrue(IptvVodStreams.matchesItem(byImdb, tmdbId = null, imdbId = "tt0137523", metaName = null, metaYear = null))
        assertFalse(IptvVodStreams.matchesItem(byImdb, tmdbId = null, imdbId = "tt9999999", metaName = null, metaYear = null))

        val byTitle = item("Fight Club (1999) 4K", year = 1999)
        assertTrue(IptvVodStreams.matchesItem(byTitle, tmdbId = null, imdbId = null, metaName = "Fight Club", metaYear = 1999))
        assertFalse(IptvVodStreams.matchesItem(byTitle, tmdbId = null, imdbId = null, metaName = "Fight Club", metaYear = 2020))
        assertFalse(IptvVodStreams.matchesItem(byTitle, tmdbId = null, imdbId = null, metaName = "Other Film", metaYear = 1999))

        // No year on either side still matches on the name alone.
        val noYear = item("Some Title")
        assertTrue(IptvVodStreams.matchesItem(noYear, tmdbId = null, imdbId = null, metaName = "some title", metaYear = null))
        // Nothing to match against never matches.
        assertFalse(IptvVodStreams.matchesItem(noYear, tmdbId = null, imdbId = null, metaName = null, metaYear = null))

        // Adult titles match by id only, never by title guess.
        val adult = item("Some Title", year = 2020).copy(group = "18+ | Adult Time")
        assertFalse(IptvVodStreams.matchesItem(adult, tmdbId = null, imdbId = null, metaName = "Some Title", metaYear = 2020))
        assertTrue(
            IptvVodStreams.matchesItem(
                adult.copy(tmdbId = "550"),
                tmdbId = 550, imdbId = null, metaName = null, metaYear = null,
            ),
        )
    }
}
