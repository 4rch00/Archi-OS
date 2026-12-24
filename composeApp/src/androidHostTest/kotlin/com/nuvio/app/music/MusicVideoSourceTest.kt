package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicVideoSourceTest {
    private fun stream(url: String, audioUrl: String? = null) =
        MusicVideoStream(videoId = "abc", url = url, audioUrl = audioUrl)

    @Test
    fun separateTracksAreJoined() {
        val kind = musicVideoSourceKind(stream("https://video.example/v.mp4", "https://audio.example/a.m4a"))
        assertEquals(MusicVideoSourceKind.SEPARATE_TRACKS, kind)
    }

    @Test
    fun hlsManifestUsesTheHlsSource() {
        val kind = musicVideoSourceKind(stream("https://example.com/master.m3u8?x=1"))
        assertEquals(MusicVideoSourceKind.HLS, kind)
    }

    @Test
    fun plainFileUsesTheDefaultSource() {
        val kind = musicVideoSourceKind(stream("https://video.example/muxed"))
        assertEquals(MusicVideoSourceKind.PROGRESSIVE, kind)
    }

    @Test
    fun manifestWithSeparateSoundCannotBeJoined() {
        assertNull(musicVideoSourceKind(stream("https://example.com/master.m3u8", "https://audio.example/a.m4a")))
    }

    @Test
    fun linksThePlayerCannotReadAreRefused() {
        assertNull(musicVideoSourceKind(stream("/placeholder")))
        assertNull(musicVideoSourceKind(stream("")))
        assertNull(musicVideoSourceKind(stream("https://video.example/v.mp4", "not-a-url")))
    }

    @Test
    fun webAddressCheckIgnoresCase() {
        assertTrue(musicVideoUrlPlayable("HTTPS://video.example/v.mp4"))
        assertTrue(musicVideoUrlPlayable("http://video.example/v.mp4"))
        assertFalse(musicVideoUrlPlayable(null))
        assertFalse(musicVideoUrlPlayable("ftp://video.example/v.mp4"))
    }
}
