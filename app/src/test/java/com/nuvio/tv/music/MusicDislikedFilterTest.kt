package com.nuvio.tv.music

import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicDislikedFilterTest {

    private fun song(
        videoId: String,
        title: String,
        artist: String = "Artist"
    ) = Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = null
    )

    private fun item(
        title: String,
        subtitle: String = "Artist",
        videoId: String? = "v1",
        browseId: String? = null
    ) = ShelfItem(
        title = title,
        subtitle = subtitle,
        thumbnailUrl = null,
        videoId = videoId,
        browseId = browseId
    )

    @Test
    fun `disliked songs disappear across versions and stay out of play order`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val songs = listOf(
            song("1", "Midnight City - Remastered 2023", "M83"),
            song("2", "Other Song", "M83"),
            song("3", "Midnight City (Official Video)", "M83 feat. Guest")
        )

        val kept = songs.withoutDislikedSongs(keys)

        assertEquals(listOf("2"), kept.map { it.videoId })
    }

    @Test
    fun `song cards disappear but album and playlist cards stay`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val songCard = item("Midnight City", "M83", videoId = "1")
        val albumCard = item("Midnight City", "M83", videoId = "1", browseId = "MPREb")
        val playlistCard = item("Midnight City", "M83", videoId = null, browseId = "PL1")
        val otherSong = item("Other Song", "M83", videoId = "2")

        assertTrue(songCard.isDisliked(keys))
        assertNull(songCard.withoutDisliked(keys))
        assertFalse(albumCard.isDisliked(keys))
        assertFalse(playlistCard.isDisliked(keys))
        assertEquals(
            listOf(albumCard, playlistCard, otherSong),
            listOf(songCard, albumCard, playlistCard, otherSong)
                .withoutDislikedShelfItems(keys)
        )

        val shelf = HomeShelf(title = "Row", items = listOf(songCard, albumCard, otherSong))
        assertEquals(listOf(albumCard, otherSong), shelf.withoutDisliked(keys)?.items)
        assertNull(HomeShelf(title = "Only disliked", items = listOf(songCard)).withoutDisliked(keys))
    }

    @Test
    fun `curation drops disliked tracks and empty mixes and feeds`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val curated = MusicCuration(
            quickPicks = listOf(bad, good),
            dailyMixes = listOf(
                MusicCuratedMix("empty", "Empty", listOf("M83"), listOf(bad)),
                MusicCuratedMix("kept", "Kept", listOf("M83"), listOf(bad, good))
            ),
            onRepeat = listOf(bad),
            forgotten = listOf(bad, good),
            because = listOf(
                MusicCuratedFeed("Gone", listOf(bad)),
                MusicCuratedFeed("Shown", listOf(good))
            ),
            discoverWeekly = MusicCuratedMix("weekly", "Weekly", listOf("M83"), listOf(bad))
        )

        val shown = curated.withoutDisliked(keys)

        assertEquals(listOf(good), shown.quickPicks)
        assertEquals(listOf("kept"), shown.dailyMixes.map { it.id })
        assertEquals(listOf(good), shown.dailyMixes.single().tracks)
        assertTrue(shown.onRepeat.isEmpty())
        assertEquals(listOf(good), shown.forgotten)
        assertEquals(listOf("Shown"), shown.because.map { it.title })
        assertNull(shown.discoverWeekly)
    }

    @Test
    fun `search rows drop disliked tracks and keep browse results`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val browse = SearchResult.Browse(
            BrowseItem("MPREb1", "Album", "M83", null, BrowseType.ALBUM)
        )
        val state = MusicSearchState(
            rows = listOf(SearchResult.TopTrack(bad), SearchResult.Track(good), browse),
            addonRows = listOf(SearchResult.Track(bad)),
            typeahead = listOf(SearchResult.Track(bad))
        )

        val shown = state.withoutDisliked(keys)

        assertEquals(listOf(SearchResult.Track(good), browse), shown.rows)
        assertEquals(listOf(good), shown.songs)
        assertTrue(shown.addonRows.isEmpty())
        assertTrue(shown.typeahead.isEmpty())
    }

    @Test
    fun `local playlist hides disliked entries without changing the stored copy`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val stored = StoredPlaylist(
            id = "p1",
            name = "Mix",
            songs = listOf(
                StoredSong("1", "Midnight City", "M83"),
                StoredSong("2", "Other Song", "M83")
            )
        )

        val shown = stored.withoutDisliked(keys)

        assertEquals(listOf("2"), shown.songs.map { it.videoId })
        assertEquals(2, stored.songs.size)
    }

    @Test
    fun `music ui and gemini states apply the same filter`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val state = MusicUiState(
            search = MusicSearchState(rows = listOf(SearchResult.Track(bad), SearchResult.Track(good))),
            detail = MusicDetailState(
                songs = listOf(bad, good),
                suggested = listOf(bad),
                sections = listOf(HomeShelf("More", listOf(item("Midnight City", "M83", "1"))))
            ),
            explore = MusicExploreState(
                charts = listOf(HomeShelf("Charts", listOf(item("Midnight City", "M83", "1")))),
                releases = listOf(HomeShelf("New", listOf(item("Midnight City", "M83", "1"))))
            ),
            accountLibrary = MusicAccountLibraryState(liked = listOf(bad, good))
        )

        val shown = state.withoutDisliked(keys)
        val gemini = MusicGeminiUiState(
            tracks = listOf(bad, good),
            albums = listOf(MusicCuratedMix("m", "Mix", listOf("M83"), listOf(bad)))
        ).withoutDisliked(keys)

        assertEquals(listOf(good), shown.search.songs)
        assertEquals(listOf(good), shown.detail.songs)
        assertTrue(shown.detail.suggested.isEmpty())
        assertTrue(shown.detail.sections.isEmpty())
        assertTrue(shown.explore.charts.isEmpty())
        assertTrue(shown.explore.releases.isEmpty())
        assertEquals(listOf(good), shown.accountLibrary.liked)
        assertEquals(listOf(good), gemini.tracks)
        assertTrue(gemini.albums.isEmpty())
    }
}
