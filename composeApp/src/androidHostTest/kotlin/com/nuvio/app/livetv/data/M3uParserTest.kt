package com.nuvio.app.livetv.data

import java.io.BufferedReader
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class M3uParserTest {
    @Test
    fun filtersEntriesBeforeReturningThePlaylist() {
        val text = """
            #EXTM3U
            #EXTINF:-1,Live News
            https://streams.example/live.m3u8|User-Agent=player
            #EXTINF:-1,Movie
            https://streams.example/movie.mp4|User-Agent=player
        """.trimIndent()
        val checked = mutableListOf<String>()

        val playlist = M3uParser.parse(BufferedReader(StringReader(text))) { url ->
            checked += url
            !url.endsWith(".mp4")
        }

        assertEquals(listOf("https://streams.example/live.m3u8", "https://streams.example/movie.mp4"), checked)
        assertEquals(listOf("Live News"), playlist.entries.map { it.name })
    }

    private fun parse(text: String): M3uPlaylist =
        M3uParser.parse(text.trimIndent().lineSequence())

    @Test
    fun `drm_legacy clearkey with a Kodi keyids JSON becomes pairs`() {
        val playlist = parse(
            """
            #EXTM3U
            #KODIPROP:inputstream.adaptive.drm_legacy=clearkey
            #KODIPROP:inputstream.adaptive.license_key={"org.w3.clearkey":{"license":{"keyids":{"AAECAwQFBgcICQoLDA0ODw":"AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="}}}}
            #EXTINF:-1,Channel
            https://stream.test/movie.mpd
            """,
        )

        val drm = playlist.entries.single().drm
        assertEquals("clearkey", drm?.scheme)
        assertEquals(
            "AAECAwQFBgcICQoLDA0ODw:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
            drm?.license,
        )
    }

    @Test
    fun `new Kodi drm JSON clearkey keyids plays`() {
        val playlist = parse(
            """
            #EXTM3U
            #KODIPROP:inputstream.adaptive.drm={"org.w3.clearkey":{"license":{"keyids":{"e4cce7421f2843fe94915343372ba185":"a55effc1eb5ccf1af1c4f09abbb1cd39"}}}}
            #EXTINF:-1,Channel
            https://stream.test/index.mpd
            """,
        )

        val drm = playlist.entries.single().drm
        assertEquals("clearkey", drm?.scheme)
        assertEquals(
            "e4cce7421f2843fe94915343372ba185:a55effc1eb5ccf1af1c4f09abbb1cd39",
            drm?.license,
        )
    }

    @Test
    fun `drm_legacy with scheme and key pairs in one property plays`() {
        val playlist = parse(
            """
            #EXTM3U
            #KODIPROP:inputstream.adaptive.drm_legacy=org.w3.clearkey|AAECAwQFBgcICQoLDA0ODw:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=
            #EXTINF:-1,Channel
            https://stream.test/movie.mpd
            """,
        )

        val drm = playlist.entries.single().drm
        assertEquals("clearkey", drm?.scheme)
        assertEquals(
            "AAECAwQFBgcICQoLDA0ODw:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
            drm?.license,
        )
    }

    @Test
    fun `blank drm_legacy line does not hide a valid drm value`() {
        val playlist = parse(
            """
            #EXTM3U
            #KODIPROP:inputstream.adaptive.drm_legacy=
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #KODIPROP:inputstream.adaptive.license_key=https://license.test|Authorization=Bearer%ZZ
            #EXTINF:-1,Channel
            https://stream.test/index.mpd
            """,
        )

        val drm = playlist.entries.single().drm
        assertEquals("widevine", drm?.scheme)
        assertEquals("Bearer%ZZ", drm?.licenseHeaders?.get("Authorization"))
    }

    @Test
    fun `attributes parse quoted and unquoted values`() {
        val attrs = M3uParser.attributes(
            """#EXTINF:-1 tvg-id = "abc" tvg-name=News group-title="World, News" tvg-logo="https://x/logo.png" catchup-days=7,Channel"""
        )

        assertEquals("abc", attrs["tvg-id"])
        assertEquals("News", attrs["tvg-name"])
        assertEquals("World, News", attrs["group-title"])
        assertEquals("https://x/logo.png", attrs["tvg-logo"])
        assertEquals("7", attrs["catchup-days"])
        assertEquals(false, "extinf" in attrs)
    }

    @Test
    fun `attributes let quoted values win and keep the first unquoted one`() {
        // Same precedence as the two former regex passes: quoted values first (last one wins),
        // then unquoted values only where the key is still missing (first one wins).
        val attrs = M3uParser.attributes("""a=1 a=2 b="quoted" a="3"""")
        assertEquals("3", attrs["a"])
        assertEquals("quoted", attrs["b"])
    }

    @Test
    fun `vod entry check matches the old patterns without regex`() {
        assertEquals(true, LiveTvRepository.isVodEntry("https://provider.test/movies/123"))
        assertEquals(true, LiveTvRepository.isVodEntry("https://provider.test/VOD/title"))
        assertEquals(true, LiveTvRepository.isVodEntry("https://provider.test/file.MP4?token=x"))
        assertEquals(false, LiveTvRepository.isVodEntry("https://provider.test/live/channel.m3u8"))
        assertEquals(false, LiveTvRepository.isVodEntry("series-ref:1/series/abc"))
        assertEquals(false, LiveTvRepository.isVodEntry("https://provider.test/file.mp4#fragment"))
    }
}
