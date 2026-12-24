package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLinksTest {
    @Test
    fun readsWatchAndShortLinks() {
        assertEquals(
            MusicLinkTarget.SongLink("dQw4w9WgXcQ"),
            parseMusicLink("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc"),
        )
        assertEquals(MusicLinkTarget.SongLink("dQw4w9WgXcQ"), parseMusicLink("https://youtu.be/dQw4w9WgXcQ?t=4"))
        assertEquals(
            MusicLinkTarget.SongLink("dQw4w9WgXcQ"),
            parseMusicLink("listen to this https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLx."),
        )
    }

    @Test
    fun readsPlaylistAlbumAndArtist() {
        assertEquals(
            MusicLinkTarget.PlaylistLink("VLPLabc123"),
            parseMusicLink("https://music.youtube.com/playlist?list=PLabc123"),
        )
        assertEquals(
            MusicLinkTarget.AlbumLink("MPREb_1234567890a"),
            parseMusicLink("https://music.youtube.com/browse/MPREb_1234567890a"),
        )
        assertEquals(
            MusicLinkTarget.ArtistLink("UCabcdefghijklmnopqrstuv"),
            parseMusicLink("https://music.youtube.com/channel/UCabcdefghijklmnopqrstuv"),
        )
    }

    @Test
    fun ignoresOtherSitesAndText() {
        assertNull(parseMusicLink("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(parseMusicLink("just some words"))
        assertNull(parseMusicLink("https://music.youtube.com/watch?v=short"))
    }
}
