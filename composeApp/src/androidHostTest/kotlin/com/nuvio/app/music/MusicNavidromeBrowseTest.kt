package com.nuvio.app.music

import android.app.Application
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.SearchFilter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicNavidromeBrowseTest {
    private val config = NavidromeConfig(
        url = "https://music.example.com/",
        username = "sam",
        token = "tok123",
        salt = "salt456",
    )

    private fun root(json: String): JSONObject =
        JSONObject(json).getJSONObject("subsonic-response")

    private val searchJson = """
        {"subsonic-response":{"status":"ok","version":"1.16.1","searchResult3":{
          "artist":[
            {"id":"ar1","name":"Daft Punk","albumCount":2,"coverArt":"ar-ar1"},
            {"id":"ar2","name":"Daft Hands"},
            {"name":"No id"}
          ],
          "album":[
            {"id":"al1","name":"Discovery","artist":"Daft Punk","artistId":"ar1","coverArt":"al-al1","songCount":14,"year":2001},
            {"id":"al2","title":"Homework","artist":"Daft Punk"},
            {"name":"No id either"}
          ],
          "song":[
            {"id":"s1","title":"One More Time","artist":"Daft Punk","artistId":"ar1","album":"Discovery","albumId":"al1","coverArt":"mf-s1","duration":320},
            {"title":"No id"}
          ]}}}
    """.trimIndent()

    @Test
    fun searchResultReadsSongsAlbumsAndArtists() {
        val result = MusicNavidromeParser.searchResult(root(searchJson), config)
        assertEquals(1, result.songs.size)
        assertEquals(2, result.albums.size)
        assertEquals(2, result.artists.size)
    }

    @Test
    fun songsKeepTheirPlayAddressAndLinkToNavidromePages() {
        val song = MusicNavidromeParser.searchResult(root(searchJson), config).songs.single()
        assertEquals("navidrome:s1", song.videoId)
        assertEquals("One More Time", song.title)
        assertEquals("5:20", song.durationText)
        assertEquals("navidrome:album:al1", song.albumId)
        assertEquals("navidrome:artist:ar1", song.artistId)
        assertEquals("Discovery", song.albumName)
        val stream = song.localUri.orEmpty()
        assertTrue(stream.startsWith("https://music.example.com/rest/stream?"))
        assertTrue(stream.contains("id=s1"))
        assertTrue(stream.contains("t=tok123"))
        assertTrue(stream.contains("s=salt456"))
        assertFalse(stream.contains("p="))
    }

    @Test
    fun albumRowsOpenTheNavidromeAlbumPageWithSignedCovers() {
        val albums = MusicNavidromeParser.searchResult(root(searchJson), config).albums
        val first = albums[0]
        assertEquals("navidrome:album:al1", first.browseId)
        assertEquals("Discovery", first.title)
        assertEquals("Daft Punk · 2001", first.subtitle)
        assertEquals(BrowseType.ALBUM, first.type)
        val cover = first.thumbnailUrl.orEmpty()
        assertTrue(cover.startsWith("https://music.example.com/rest/getCoverArt?"))
        assertTrue(cover.contains("id=al-al1"))
        assertTrue(cover.contains("t=tok123"))
        // An album with only a title and no year or cover still gets a row.
        val second = albums[1]
        assertEquals("Homework", second.title)
        assertEquals("Daft Punk", second.subtitle)
        assertNull(second.thumbnailUrl)
    }

    @Test
    fun artistRowsOpenTheNavidromeArtistPage() {
        val artists = MusicNavidromeParser.searchResult(root(searchJson), config).artists
        assertEquals("navidrome:artist:ar1", artists[0].browseId)
        assertEquals("Daft Punk", artists[0].title)
        assertEquals("2 albums", artists[0].subtitle)
        assertEquals(BrowseType.ARTIST, artists[0].type)
        assertTrue(artists[0].thumbnailUrl.orEmpty().contains("id=ar-ar1"))
        assertEquals("", artists[1].subtitle)
    }

    @Test
    fun anEmptySearchResultIsEmpty() {
        val result = MusicNavidromeParser.searchResult(
            root("""{"subsonic-response":{"status":"ok","searchResult3":{}}}"""),
            config
        )
        assertTrue(result.songs.isEmpty() && result.albums.isEmpty() && result.artists.isEmpty())
    }

    @Test
    fun artistPageReadsAlbumsAndFallsBackToTheirCount() {
        val parsed = MusicNavidromeParser.artistWithAlbums(
            root(
                """
                {"subsonic-response":{"status":"ok","artist":{"id":"ar1","name":"Daft Punk","coverArt":"ar-ar1",
                  "album":[
                    {"id":"al1","name":"Discovery","artist":"Daft Punk","year":2001,"songCount":14},
                    {"id":"al2","name":"Homework","artist":"Daft Punk","year":1997,"songCount":16}
                  ]}}}
                """.trimIndent()
            )
        )
        assertNotNull(parsed)
        val (artist, albums) = parsed!!
        assertEquals("Daft Punk", artist.name)
        assertEquals(2, artist.albumCount)
        assertEquals(listOf("Discovery", "Homework"), albums.map { it.name })
        assertEquals(listOf(2001, 1997), albums.map { it.year })
    }

    @Test
    fun anArtistResponseWithoutAnArtistIsNull() {
        assertNull(MusicNavidromeParser.artistWithAlbums(root("""{"subsonic-response":{"status":"ok"}}""")))
    }

    @Test
    fun topSongsReadTheTopSongsList() {
        val songs = MusicNavidromeParser.topSongs(
            root(
                """
                {"subsonic-response":{"status":"ok","topSongs":{"song":[
                  {"id":"s9","title":"Around the World","artist":"Daft Punk","artistId":"ar1"}]}}}
                """.trimIndent()
            ),
            config
        )
        assertEquals(listOf("navidrome:s9"), songs.map { it.videoId })
        assertEquals("navidrome:artist:ar1", songs.single().artistId)
        // A server with no top songs answers with an empty object.
        assertTrue(
            MusicNavidromeParser.topSongs(root("""{"subsonic-response":{"status":"ok","topSongs":{}}}"""), config)
                .isEmpty()
        )
    }

    @Test
    fun browseIdsRoundTrip() {
        assertEquals("navidrome:album:al1", MusicNavidromeIds.albumBrowseId("al1"))
        assertEquals("navidrome:artist:ar1", MusicNavidromeIds.artistBrowseId("ar1"))
        assertEquals("al1", MusicNavidromeIds.albumIdOf("navidrome:album:al1"))
        assertEquals("ar1", MusicNavidromeIds.artistIdOf("navidrome:artist:ar1"))
        assertNull(MusicNavidromeIds.albumIdOf("navidrome:artist:ar1"))
        assertNull(MusicNavidromeIds.albumIdOf("navidrome:album:"))
        assertNull(MusicNavidromeIds.artistIdOf("MPREb_x"))
        assertEquals(BrowseType.ALBUM, MusicNavidromeIds.typeOf("navidrome:album:al1"))
        assertEquals(BrowseType.ARTIST, MusicNavidromeIds.typeOf("navidrome:artist:ar1"))
        assertNull(MusicNavidromeIds.typeOf("account:playlist:1"))
        // A song id is never mistaken for a page id.
        assertFalse(MusicNavidromeIds.isNavidromeBrowseId("navidrome:s1"))
        assertTrue(MusicNavidromeIds.isNavidromeBrowseId("navidrome:album:al1"))
    }

    @Test
    fun subtitlesHandleMissingParts() {
        assertEquals("Daft Punk · 2001", MusicNavidromeParser.albumSubtitle("Daft Punk", 2001))
        assertEquals("Daft Punk", MusicNavidromeParser.albumSubtitle(" Daft Punk ", 0))
        assertEquals("2001", MusicNavidromeParser.albumSubtitle("", 2001))
        assertEquals("", MusicNavidromeParser.albumSubtitle("", 0))
        assertEquals("", MusicNavidromeParser.artistSubtitle(0))
        assertEquals("1 album", MusicNavidromeParser.artistSubtitle(1))
        assertEquals("7 albums", MusicNavidromeParser.artistSubtitle(7))
    }

    // ---- which filters ask Navidrome for what ----

    @Test
    fun navidromeAnswersAlbumsAndArtistsButNotPlaylists() {
        assertTrue(MusicSearchScope.extraSourceAnswers(MusicSearchSource.NAVIDROME, SearchFilter.ALBUMS))
        assertTrue(MusicSearchScope.extraSourceAnswers(MusicSearchSource.NAVIDROME, SearchFilter.ARTISTS))
        assertTrue(MusicSearchScope.extraSourceAnswers(MusicSearchSource.NAVIDROME, SearchFilter.ALL))
        assertFalse(MusicSearchScope.extraSourceAnswers(MusicSearchSource.NAVIDROME, SearchFilter.PLAYLISTS))
        assertFalse(MusicSearchScope.extraSourceAnswers(MusicSearchSource.NAVIDROME, SearchFilter.VIDEOS))
    }

    @Test
    fun otherExtraSourcesStayOnSongs() {
        listOf(
            MusicSearchSource.LIBRARY,
            MusicSearchSource.THIS_PHONE,
            MusicSearchSource.WEBDAV,
            MusicSearchSource.ADDONS,
        ).forEach { source ->
            assertTrue(MusicSearchScope.extraSourceAnswers(source, SearchFilter.SONGS))
            assertTrue(MusicSearchScope.extraSourceAnswers(source, SearchFilter.ALL))
            assertFalse(MusicSearchScope.extraSourceAnswers(source, SearchFilter.ALBUMS))
            assertFalse(MusicSearchScope.extraSourceAnswers(source, SearchFilter.ARTISTS))
        }
        assertFalse(MusicSearchScope.extraSourceAnswers(MusicSearchSource.ONLINE, SearchFilter.ALL))
    }

    @Test
    fun navidromeCountsFollowTheFilter() {
        assertEquals(NavidromeSearchCounts(4, 4, 4), MusicSearchScope.navidromeCounts(SearchFilter.ALL, 4))
        assertEquals(NavidromeSearchCounts(40, 0, 0), MusicSearchScope.navidromeCounts(SearchFilter.SONGS, 40))
        assertEquals(NavidromeSearchCounts(0, 40, 0), MusicSearchScope.navidromeCounts(SearchFilter.ALBUMS, 40))
        assertEquals(NavidromeSearchCounts(0, 0, 40), MusicSearchScope.navidromeCounts(SearchFilter.ARTISTS, 40))
        assertEquals(NavidromeSearchCounts(0, 0, 0), MusicSearchScope.navidromeCounts(SearchFilter.PLAYLISTS, 40))
    }

    @Test
    fun webDavJoinsTheSourcesAfterNavidrome() {
        val available = listOf(
            MusicSearchSource.EVERYWHERE,
            MusicSearchSource.ONLINE,
            MusicSearchSource.WEBDAV,
            MusicSearchSource.NAVIDROME,
            MusicSearchSource.LIBRARY,
        )
        assertEquals(
            listOf(MusicSearchSource.LIBRARY, MusicSearchSource.NAVIDROME, MusicSearchSource.WEBDAV),
            MusicSearchScope.extraSources(MusicSearchSource.EVERYWHERE, available)
        )
        assertEquals(
            listOf(MusicSearchSource.WEBDAV),
            MusicSearchScope.extraSources(MusicSearchSource.WEBDAV, available)
        )
    }
}
