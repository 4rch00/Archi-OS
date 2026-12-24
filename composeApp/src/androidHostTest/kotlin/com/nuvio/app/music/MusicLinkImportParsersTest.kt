package com.nuvio.app.music

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Apple Music and Tidal playlist readers, run on trimmed copies of the public pages as the two
 * services serve them (only the parts the readers use are kept).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicLinkImportParsersTest {
    private val applePage = """
        <!DOCTYPE html><html><head><title>Today’s Hits - Playlist - Apple Music</title>
        <script id=schema:music-playlist type="application/ld+json">{"@context":"http://schema.org","@type":"MusicPlaylist","name":"Today’s Hits","numTracks":50,"track":[{"@type":"MusicRecording","name":"Housewife","url":"https://music.apple.com/us/song/housewife/6822497774"},{"@type":"MusicRecording","name":"Nicole Kidman","url":"https://music.apple.com/us/song/nicole-kidman/6792884088"}]}</script>
        <script type="application/json" id="serialized-server-data">{"data":[{"intent":{"${'$'}kind":"PlaylistDetailPageIntent"},"data":{"sections":[
          {"id":"playlist-detail-header-section - pl.f4d1","itemKind":"containerDetailHeaderLockup","items":[{"id":"playlist-detail-header - pl.f4d1","title":"Today’s Hits","trackCount":50}]},
          {"id":"track-list - pl.f4d1","itemKind":"trackLockup","items":[
            {"id":"track-lockup - 1","title":"Housewife","artistName":"Tate McRae","subtitleLinks":[{"title":"Tate McRae"}],"duration":208810},
            {"id":"track-lockup - 2","title":"Solar Eclipse","artistName":"Drake & Don Toliver","subtitleLinks":[{"title":"Drake"},{"title":"Don Toliver"}],"duration":218389},
            {"id":"track-lockup - 3","title":"No Name Field","subtitleLinks":[{"title":"Ashe"},{"title":"Dominic Fike"}]},
            {"id":"track-lockup - 4","title":"  ","artistName":"Nobody"}
          ]},
          {"id":"artist - featured-artists","itemKind":"bubbleLockup","items":[{"title":"Tate McRae"}]}
        ]}}],"userTokenHash":"x"}</script>
        </head><body></body></html>
    """.trimIndent()

    private val tidalEmbed = """
        <!DOCTYPE html><html><head><title>TIDAL Embed Player</title></head><body>
        <header><h1 class="media-album" title="Album: Pop Hits"><a href="https://tidal.com/playlist/36ea71a8-445e-41a4-82ab-6628c581535d" target="_blank">Pop Hits</a></h1></header>
        <media-item-list role="list"><list-item tabindex="1" role="listitem" product-id="570268437" product-type="track" >
          <span slot="index">1</span>
          <span slot="title">Housewife</span>
          <span slot="artist"><a href="https://tidal.com/artist/9380062" target="_blank">Tate McRae</a></span>
          <time slot="duration">3:29</time>
        </list-item><list-item tabindex="1" role="listitem" product-id="1" product-type="track" >
          <span slot="index">2</span>
          <span slot="explicit-badge"><i class="badge explicit" title="Explicit"></i></span>
          <span slot="title">I Knew It, I Knew You (Acoustic Version (From &quot;Toy Story 5&quot;))</span>
          <span slot="artist"><a href="https://tidal.com/artist/5237820" target="_blank">KAROL G</a><a href="https://tidal.com/artist/17359658" target="_blank">Judeline</a></span>
        </list-item><list-item tabindex="1" role="listitem" product-id="2" product-type="video" >
          <span slot="title">A Music Video</span>
          <span slot="artist"><a href="https://tidal.com/artist/1">Someone</a></span>
        </list-item><list-item tabindex="1" role="listitem" product-id="3" product-type="track" >
          <span slot="title">Choosin&#39; Texas</span>
          <span slot="artist"><a href="https://tidal.com/artist/2">Ella Langley &amp; Friends</a></span>
        </list-item></media-item-list></body></html>
    """.trimIndent()

    @Test
    fun appleLinksBecomeCanonicalPageAddresses() {
        val full = "https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb?l=en"
        assertEquals(
            "https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb",
            AppleMusicPlaylistParser.pageUrl(full)
        )
        assertEquals(
            "https://music.apple.com/gb/playlist/playlist/pl.u-abc123",
            AppleMusicPlaylistParser.pageUrl("  music.apple.com/GB/playlist/pl.u-abc123 ")
        )
    }

    @Test
    fun otherLinksAreNotAppleMusicPlaylists() {
        assertNull(AppleMusicPlaylistParser.pageUrl("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(AppleMusicPlaylistParser.pageUrl("https://music.apple.com/us/album/housewife/6822497770"))
        assertNull(AppleMusicPlaylistParser.pageUrl("https://evil.example/music.apple.com/us/playlist/x/pl.abc"))
        assertNull(AppleMusicPlaylistParser.pageUrl(""))
    }

    @Test
    fun appleTracksAndNameComeFromTheServerData() {
        val playlist = AppleMusicPlaylistParser.parse(applePage)
        assertEquals("Today’s Hits", playlist.name)
        assertEquals(
            listOf(
                LinkImportTrack("Housewife", "Tate McRae"),
                LinkImportTrack("Solar Eclipse", "Drake & Don Toliver"),
                LinkImportTrack("No Name Field", "Ashe, Dominic Fike")
            ),
            playlist.tracks
        )
        // The header says 50 songs but the page shows 3, so the rest are reported as out of reach.
        assertEquals(50, playlist.declaredTotal)
    }

    @Test
    fun appleFallsBackToTheStructuredDataWhenServerDataIsMissing() {
        val ldOnly = applePage.replace(Regex("""<script type="application/json" id="serialized-server-data">.*?</script>""", RegexOption.DOT_MATCHES_ALL), "")
        val playlist = AppleMusicPlaylistParser.parse(ldOnly)
        assertEquals("Today’s Hits", playlist.name)
        assertEquals(listOf(LinkImportTrack("Housewife", ""), LinkImportTrack("Nicole Kidman", "")), playlist.tracks)
    }

    @Test
    fun aPageWithNoPlaylistDataGivesNoTracks() {
        val playlist = AppleMusicPlaylistParser.parse("<html><body>Not found</body></html>")
        assertEquals(emptyList<LinkImportTrack>(), playlist.tracks)
    }

    @Test
    fun tidalLinksYieldThePlaylistId() {
        val id = "36ea71a8-445e-41a4-82ab-6628c581535d"
        listOf(
            "https://tidal.com/playlist/$id",
            "https://tidal.com/browse/playlist/$id",
            "https://listen.tidal.com/playlist/$id",
            "https://embed.tidal.com/playlists/$id",
            "https://tidal.com/us/playlist/${id.uppercase()}?u",
            "tidal://playlist/$id"
        ).forEach { assertEquals(it, id, TidalPlaylistParser.playlistId(it)) }
    }

    @Test
    fun otherLinksAreNotTidalPlaylists() {
        assertNull(TidalPlaylistParser.playlistId("https://tidal.com/album/435396634"))
        assertNull(TidalPlaylistParser.playlistId("https://tidal.com/playlist/not-a-uuid"))
        assertNull(TidalPlaylistParser.playlistId("https://music.apple.com/us/playlist/x/pl.abc"))
    }

    @Test
    fun tidalTracksComeInPlaylistOrderWithAllArtistsAndDecodedText() {
        val playlist = TidalPlaylistParser.parse(tidalEmbed)
        assertEquals("Pop Hits", playlist.name)
        assertEquals(
            listOf(
                LinkImportTrack("Housewife", "Tate McRae"),
                LinkImportTrack("I Knew It, I Knew You (Acoustic Version (From \"Toy Story 5\"))", "KAROL G, Judeline"),
                LinkImportTrack("Choosin' Texas", "Ella Langley & Friends")
            ),
            playlist.tracks
        )
        assertNull(playlist.declaredTotal)
    }

    @Test
    fun tidalReportsSongsOutOfReachWhenThePageSaysThereAreMore() {
        val declared = TidalPlaylistParser.declaredTotal("""{"@type":"MusicPlaylist","name":"Pop Hits","numTracks":120}""")
        assertEquals(120, declared)
        assertEquals(120, TidalPlaylistParser.parse(tidalEmbed, declared).declaredTotal)
        assertNull(TidalPlaylistParser.parse(tidalEmbed, 3).declaredTotal)
        assertNull(TidalPlaylistParser.declaredTotal("<html></html>"))
    }

    @Test
    fun htmlEntitiesAreDecoded() {
        assertEquals("Rock & Roll", decodeHtmlEntities("Rock &amp; Roll"))
        assertEquals("It's \"fine\" <ok>", decodeHtmlEntities("It&#39;s &quot;fine&quot; &lt;ok&gt;"))
        assertEquals("Aé", decodeHtmlEntities("A&#xE9;"))
        assertEquals("a &unknown; b", decodeHtmlEntities("a &unknown; b"))
        assertEquals("plain", decodeHtmlEntities("plain"))
    }

    @Test
    fun theSearchTextIsTitleThenArtist() {
        assertEquals("Housewife Tate McRae", linkImportSearchQuery(LinkImportTrack("Housewife", "Tate McRae")))
        assertEquals("Housewife", linkImportSearchQuery(LinkImportTrack("Housewife", "")))
        assertNull(linkImportSearchQuery(LinkImportTrack("", "Tate McRae")))
    }
}
