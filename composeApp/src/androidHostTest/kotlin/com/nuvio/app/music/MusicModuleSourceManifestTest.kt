package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a source module's manifest may say, and what happens to the parts that are not allowed. */
class MusicModuleSourceManifestTest {

    private fun parse(
        text: String,
        kinds: List<String> = listOf(MusicModuleKinds.SOURCE),
    ): MusicSourceParse = MusicSourceManifestParser.parse("web.my-flac", "My FLAC", kinds, text)

    private fun ok(text: String, kinds: List<String> = listOf(MusicModuleKinds.SOURCE)): MusicSourceService {
        val result = parse(text, kinds)
        assertTrue("expected a service, got $result", result is MusicSourceParse.Ok)
        return (result as MusicSourceParse.Ok).service
    }

    private fun invalid(text: String): MusicSourceInvalid {
        val result = parse(text)
        assertTrue("expected a refusal, got $result", result is MusicSourceParse.Invalid)
        return (result as MusicSourceParse.Invalid).reason
    }

    @Test
    fun aFullServiceManifestIsRead() {
        val s = ok(
            """
            {
              "id": "my-flac", "name": "My FLAC", "version": "1.2",
              "url": "https://my-flac.example",
              "resources": ["search", "stream", "album", "artist"],
              "domains": ["audio.example.org", "ART.example.org"],
              "allowDownloads": false, "checkValidLossless": true,
              "settings": [
                { "key": "quality", "default": "lossless", "options": ["lossless", {"value": "hires"}, "high"] },
                { "key": "region", "default": "us", "options": ["us", "jp"] }
              ]
            }
            """.trimIndent()
        )
        assertEquals("https://my-flac.example", s.base)
        assertEquals(listOf("my-flac.example", "audio.example.org", "art.example.org"), s.hosts.toList())
        assertEquals(setOf("search", "stream", "album", "artist"), s.resources)
        assertTrue(s.playsSongs)
        assertFalse(s.hasLyrics)
        assertFalse(s.allowDownloads)
        assertTrue(s.requiresLossless)
        assertEquals(listOf("lossless", "hires", "high"), s.qualityOptions)
        // the module's own settings travel; the one the app sets itself does not
        assertEquals(mapOf("region" to "us"), s.defaults)
        assertEquals(MusicSourcePlacement.AFTER_ADDONS, s.placement)
    }

    @Test
    fun theServiceLinkLosesItsFileNameSlashesQueryAndCase() {
        assertEquals("https://host.example", ok("""{"url": "https://HOST.example/manifest.json"}""").base)
        assertEquals("https://host.example/api/v1", ok("""{"url": "https://host.example/api/v1/manifest.json?x=1#y"}""").base)
        assertEquals("https://host.example/api", ok("""{"url": "https://host.example/api//"}""").base)
        // a bare name means https
        assertEquals("https://host.example", ok("""{"url": "host.example"}""").base)
    }

    @Test
    fun aServiceThatIsNotHttpsOrNotPublicIsRefused() {
        assertEquals(MusicSourceInvalid.NOT_HTTPS, invalid("""{"url": "http://host.example"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://192.168.1.20"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://127.0.0.1"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://[::1]"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://localhost"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://server.local"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://user:pw@host.example"}"""))
        assertEquals(MusicSourceInvalid.BAD_HOST, invalid("""{"url": "https://host.example:8443"}"""))
    }

    @Test
    fun aListedSiteThatIsNotAPlainPublicNameRefusesTheWholeModule() {
        for (bad in listOf("*.example.org", "localhost", "10.0.0.1", "cdn.example.org:8080", "https://cdn.example.org", "cdn.example.org/x", "nas.lan")) {
            assertEquals(bad, MusicSourceInvalid.BAD_DOMAIN, invalid("""{"url": "https://host.example", "domains": ["cdn.example.org", "$bad"]}"""))
        }
    }

    @Test
    fun tooManySitesAreRefused() {
        val names = (1..70).joinToString(",") { "\"h$it.example.org\"" }
        assertEquals(MusicSourceInvalid.TOO_MANY_DOMAINS, invalid("""{"url": "https://host.example", "domains": [$names]}"""))
    }

    @Test
    fun noLinkOrNoJsonIsRefused() {
        assertEquals(MusicSourceInvalid.NO_SERVICE_LINK, invalid("""{"id": "x", "resources": ["search"]}"""))
        assertEquals(MusicSourceInvalid.NOT_JSON, invalid("this is not json"))
        assertEquals(MusicSourceInvalid.NOT_JSON, invalid("[1, 2]"))
    }

    @Test
    fun theKindsOfAModuleDecideWhatItIsAskedFor() {
        val text = """{"url": "https://host.example", "resources": ["search", "stream", "lyrics", "metadata"]}"""
        val all = ok(text, listOf(MusicModuleKinds.SOURCE, MusicModuleKinds.LYRICS, MusicModuleKinds.INFO))
        assertTrue(all.playsSongs && all.hasLyrics && all.hasInfo)
        val lyricsOnly = ok(text, listOf(MusicModuleKinds.LYRICS))
        assertFalse(lyricsOnly.playsSongs)
        assertTrue(lyricsOnly.hasLyrics)
        assertFalse(lyricsOnly.hasInfo)
        // a manifest that lists nothing is a song source, as in Mochy
        val bare = ok("""{"url": "https://host.example"}""")
        assertTrue(bare.playsSongs)
        // listing resources without search means it does not play songs
        val noSearch = ok("""{"url": "https://host.example", "resources": ["lyrics"]}""", listOf(MusicModuleKinds.SOURCE))
        assertFalse(noSearch.playsSongs)
    }

    @Test
    fun placementFollowsTheManifestAndDefaultsToTheAddonTier() {
        fun placement(value: String?) = ok("""{"url": "https://host.example"${value?.let { ", \"placement\": \"$it\"" }.orEmpty()}}""").placement
        assertEquals(MusicSourcePlacement.AFTER_ADDONS, placement(null))
        assertEquals(MusicSourcePlacement.AFTER_ADDONS, placement("nonsense"))
        assertEquals(MusicSourcePlacement.FIRST, placement("first"))
        assertEquals(MusicSourcePlacement.FIRST, placement("before_youtube"))
        assertEquals(MusicSourcePlacement.FALLBACK, placement("fallback"))
        assertEquals(MusicSourcePlacement.FALLBACK, placement("after-youtube"))
    }

    @Test
    fun settingsCannotSmuggleTheAppsOwnParameters() {
        val s = ok(
            """
            {"url": "https://host.example", "settings": [
              {"key": "q", "default": "x"}, {"key": "Title", "default": "x"}, {"key": "videoId", "default": "x"},
              {"key": "quality", "default": "x"}, {"key": "bad key!", "default": "x"}, {"key": "region", "default": "us"},
              {"key": "no_default"}
            ]}
            """.trimIndent()
        )
        assertEquals(mapOf("region" to "us"), s.defaults)
    }

    @Test
    fun aSitesOwnWebManifestIsNotAModule() {
        fun root(text: String) = Json.parseToJsonElement(text) as JsonObject
        assertTrue(MusicSourceManifestParser.isWebsiteManifest(root("""{"name": "Site", "start_url": "/", "display": "standalone", "icons": []}""")))
        assertFalse(MusicSourceManifestParser.isWebsiteManifest(root("""{"name": "Site", "start_url": "/", "url": "https://host.example"}""")))
        assertFalse(MusicSourceManifestParser.isWebsiteManifest(root("""{"name": "Mod", "resources": ["search"]}""")))
    }

    @Test
    fun theServiceKindsAreTheThreeThisStageHandles() {
        assertEquals(
            setOf(MusicModuleKinds.SOURCE, MusicModuleKinds.LYRICS, MusicModuleKinds.INFO),
            MusicSourceManifestParser.SERVICE_KINDS,
        )
        assertNull(MusicModuleKinds.normalize(""))
    }
}
