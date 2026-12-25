package com.nuvio.tv.music

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class MusicCachedSongsTest {
    private fun address(id: String, itag: Int, sign: String, clen: Int = 1000) =
        "https://r1.googlevideo.com/videoplayback?id=$id&itag=$itag&clen=$clen&lmt=5&sig=$sign"

    private fun format(url: String) =
        "<Representation id=\"1\"><BaseURL>${url.replace("&", "&amp;")}</BaseURL></Representation>"

    private fun manifest(vararg sets: String) =
        "<MPD><Period>" + sets.joinToString("") { "<AdaptationSet>$it</AdaptationSet>" } + "</Period></MPD>"

    @Test
    fun `a stream keeps its name when its address is signed anew`() {
        MusicCachedSongs.note("song1", manifest(format(address("s1", 140, "x")), format(address("s2", 140, "y"))).toByteArray())
        val first = MusicCachedSongs.youTubeKey(Uri.parse(address("s1", 140, "x")))
        assertEquals(first, MusicCachedSongs.youTubeKey(Uri.parse(address("s2", 140, "y"))))
        assertNotEquals(first, MusicCachedSongs.youTubeKey(Uri.parse(address("s1", 251, "x"))))
    }

    @Test
    fun `an address of an unknown song or another server gets no name`() {
        assertNull(MusicCachedSongs.youTubeKey(Uri.parse(address("never seen", 140, "x"))))
        assertNull(MusicCachedSongs.youTubeKey(Uri.parse("https://example.com/a?id=s1&itag=1&clen=5&lmt=5")))
    }

    @Test
    fun `only complete formats stay in a manifest played without a connection`() {
        val mpd = manifest(format(address("s1", 140, "x")) + format(address("s1", 251, "x")), format(address("s1", 137, "x")))
        val kept = MusicCachedSongs.onlyWhole(mpd) { it.getQueryParameter("itag") == "251" }.orEmpty()
        assertTrue("itag=251" in kept)
        assertFalse("itag=140" in kept)
        assertEquals(1, Regex("<AdaptationSet").findAll(kept).count())
        assertNull(MusicCachedSongs.onlyWhole(mpd) { false })
    }

    @Test
    fun `an addon's file is named by song and source, a manifest is not`() {
        assertEquals("music:file:abc|Tidal", MusicCachedSongs.fileKey("abc", "Tidal", "audio/flac"))
        assertNull(MusicCachedSongs.fileKey("abc", "Tidal", "application/dash+xml"))
        assertNull(MusicCachedSongs.fileKey("abc", null, "audio/mp4"))
    }
}
