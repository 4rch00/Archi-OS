package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.ArtistRef
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun `song key collapses versions accents and featured artists`() {
        val base = MusicSettings.songKey("Midnight City", "M83")
        assertEquals(base, MusicSettings.songKey("Midnight City - Remastered 2023", "M83"))
        assertEquals(base, MusicSettings.songKey("Midnight City (Official Video)", "M83 feat. Guest"))
        assertEquals(MusicSettings.songKey("Song", "Artist"), MusicSettings.songKey("Song - Live at Wembley", "Artist"))

        assertEquals("beyonce|beyonce", MusicSettings.songKey("Beyoncé", "Beyoncé"))
        assertEquals("beyonce|beyonce", MusicSettings.songKey("Beyonce", "Beyonce"))
        assertEquals("sigur ros|sigur ros", MusicSettings.songKey("Sigur Rós", "Sigur Rós"))
        assertEquals("e", MusicMatchKeys.foldAccents("e\u0301"))
        assertEquals("Beyonce", MusicMatchKeys.foldAccents("Beyoncé"))
    }

    @Test
    fun `song key on a song falls back to credited artists`() {
        val withArtists = Song(
            videoId = "1",
            title = "Beyoncé",
            artist = "",
            thumbnailUrl = null,
            artists = listOf(ArtistRef("Beyoncé"))
        )
        assertEquals("beyonce|beyonce", MusicSettings.songKey(withArtists))
        assertEquals(MusicSettings.songKey("Beyoncé", "Beyoncé"), MusicSettings.songKey(withArtists))
    }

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
        assertTrue(songs[0].isDisliked(keys))
        assertFalse(songs[1].isDisliked(keys))
        assertEquals(songs, songs.withoutDislikedSongs(emptySet()))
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
            listOf(songCard, albumCard, playlistCard, otherSong).withoutDislikedShelfItems(keys)
        )

        val shelf = HomeShelf(title = "Row", items = listOf(songCard, albumCard, otherSong))
        assertEquals(listOf(albumCard, otherSong), shelf.withoutDisliked(keys)?.items)
        assertNull(HomeShelf(title = "Only disliked", items = listOf(songCard)).withoutDisliked(keys))
        assertEquals(
            listOf(HomeShelf(title = "Row", items = listOf(albumCard, otherSong))),
            listOf(shelf, HomeShelf("Gone", listOf(songCard))).withoutDislikedShelves(keys)
        )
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
            musicVideos = listOf(bad, good),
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
        assertEquals(listOf(good), shown.musicVideos)
        assertEquals(listOf("kept"), shown.dailyMixes.map { it.id })
        assertEquals(listOf(good), shown.dailyMixes.single().tracks)
        assertTrue(shown.onRepeat.isEmpty())
        assertEquals(listOf(good), shown.forgotten)
        assertEquals(listOf("Shown"), shown.because.map { it.title })
        assertNull(shown.discoverWeekly)
    }

    @Test
    fun `search rows drop disliked tracks and keep browse results and suggestions`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val browse = SearchResult.Browse(
            com.nuvio.app.music.engine.data.model.BrowseItem(
                browseId = "MPREb1",
                title = "Album",
                subtitle = "M83",
                thumbnailUrl = null,
                type = com.nuvio.app.music.engine.data.model.BrowseType.ALBUM
            )
        )
        val state = MusicSearchState(
            rows = listOf(SearchResult.TopTrack(bad), SearchResult.Track(good), browse),
            addonRows = listOf(SearchResult.Track(bad)),
            suggestions = listOf("Midnight City")
        )

        val shown = state.withoutDisliked(keys)

        assertEquals(listOf(SearchResult.Track(good), browse), shown.rows)
        assertEquals(listOf(good), shown.songs)
        assertTrue(shown.addonRows.isEmpty())
        assertEquals(listOf("Midnight City"), shown.suggestions)
    }

    @Test
    fun `detail explore account and home states apply the same filter`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val shelf = HomeShelf("More", listOf(item("Midnight City", "M83", "1")))
        val curation = MusicCuration(quickPicks = listOf(bad, good))
        val detail = MusicDetailState(
            songs = listOf(bad, good),
            suggested = listOf(bad),
            sections = listOf(shelf)
        )
        val explore = MusicExploreState(selectedShelves = listOf(shelf))
        val account = MusicAccountLibraryState(liked = listOf(bad, good))
        val state = MusicUiState(
            tab = MusicTab.SEARCH,
            home = MusicHomeState(shelves = listOf(shelf), curation = curation),
            search = MusicSearchState(rows = listOf(SearchResult.Track(bad), SearchResult.Track(good))),
            detail = detail,
            explore = explore,
            accountLibrary = account
        )

        val shown = state.withoutDisliked(keys)

        assertEquals(MusicTab.SEARCH, shown.tab)
        assertTrue(shown.home.shelves.isEmpty())
        assertEquals(listOf(good), shown.home.curation.quickPicks)
        assertEquals(listOf(good), shown.search.songs)
        assertEquals(listOf(good), shown.detail.songs)
        assertTrue(shown.detail.suggested.isEmpty())
        assertTrue(shown.detail.sections.isEmpty())
        assertTrue(shown.explore.selectedShelves.isEmpty())
        assertEquals(listOf(good), shown.accountLibrary.liked)
    }

    @Test
    fun `gemini state filters tracks and album songs`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val state = MusicGeminiUiState(
            tracks = listOf(bad, good),
            albums = listOf(
                GeminiAlbum("a", "Mix", "M83", null, listOf(bad)),
                GeminiAlbum("b", "Kept", "M83", null, listOf(bad, good))
            )
        )

        val shown = state.withoutDisliked(keys)

        assertEquals(listOf(good), shown.tracks)
        assertEquals(listOf("b"), shown.albums.map { it.id })
        assertEquals(listOf(good), shown.albums.single().tracks)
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
    fun `downloads and navidrome lists filter disliked songs`() {
        val keys = setOf(MusicSettings.songKey("Midnight City", "M83"))
        val bad = song("1", "Midnight City", "M83")
        val good = song("2", "Other Song", "M83")
        val items = listOf(
            MusicDownloadItem(bad, MusicDownloadStatus.COMPLETE, 1f, 10L, 10L),
            MusicDownloadItem(good, MusicDownloadStatus.COMPLETE, 1f, 10L, 10L),
            MusicDownloadItem(bad, MusicDownloadStatus.FAILED, 0f, 0L, 10L)
        )
        val downloads = MusicDownloadsState(items = items, starting = mapOf("1" to bad, "2" to good))
        val shownDownloads = downloads.withoutDisliked(keys)

        assertEquals(listOf("2"), shownDownloads.items.map { it.videoId })
        assertEquals(setOf("2"), shownDownloads.starting.keys)

        val album = NavidromeAlbum("al", "Album", "M83", null, 2)
        val albumDetail = NavidromeAlbumDetail(album, listOf(bad, good)).withoutDisliked(keys)
        assertEquals(album, albumDetail.album)
        assertEquals(listOf(good), albumDetail.songs)

        val playlist = NavidromePlaylist("pl", "Playlist", "owner", 2, null)
        val playlistDetail = NavidromePlaylistDetail(playlist, listOf(bad, good)).withoutDisliked(keys)
        assertEquals(playlist, playlistDetail.playlist)
        assertEquals(listOf(good), playlistDetail.songs)
    }
}
