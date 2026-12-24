package com.nuvio.app.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** Mochy's catalog and essentials formats, compatibility, signatures and GitHub release links. */
class MusicModuleCatalogTest {

    private val mochyCatalog = """
        {
          "about": "The modules people can find",
          "modules": [
            {"name": "Glass Look", "description": "Shiny", "url": "https://github.com/maker/glass", "adds": ["look"], "author": "Maker", "icon": "https://example.com/i.png"},
            {"name": "Lyrics Plus", "url": "https://lyrics.example.com", "adds": ["lyrics", "metadata"]},
            {"name": "Plain http", "url": "http://insecure.example.com/m.zip", "adds": ["look"]},
            {"name": "No link", "adds": ["look"]},
            {"name": "Bad icon", "url": "https://example.com/b.zip", "adds": ["effects"], "icon": "http://example.com/i.png"},
            {"name": "Future", "url": "https://example.com/f.zip", "kinds": ["hologram"], "id": "Future.Mod", "version": "2.1", "category": "games", "flairs": ["new", "a-very-very-long-flair-name-here"]},
            "not an object",
            {"name": "Duplicate", "url": "https://github.com/maker/glass", "adds": ["look"]}
          ]
        }
    """.trimIndent()

    @Test
    fun mochysCatalogShapeIsRead() {
        val entries = MusicModuleCatalogParser.parseCatalog(mochyCatalog, "mochy", supported = emptySet())
        assertNotNull(entries)
        entries!!
        assertEquals(listOf("Glass Look", "Lyrics Plus", "Bad icon", "Future"), entries.map { it.name })
        val glass = entries[0]
        assertEquals("mochy", glass.sourceId)
        assertEquals(listOf("look"), glass.adds)
        assertEquals(listOf(MusicModuleKinds.LOOK), glass.kinds)
        assertEquals(MusicModuleCategories.LOOKS, glass.category)
        assertEquals("Maker", glass.author)
        assertEquals("https://example.com/i.png", glass.icon)
        assertEquals(listOf(MusicModuleKinds.LYRICS, MusicModuleKinds.INFO), entries[1].kinds)
        assertNull(entries[2].icon)
        assertEquals(listOf(MusicModuleKinds.AUDIO_FX), entries[2].kinds)
        val future = entries[3]
        assertEquals("future.mod", future.id)
        assertEquals("2.1", future.version)
        assertEquals(MusicModuleCategories.MINIGAMES, future.category)
        assertEquals(listOf("new"), future.flairs)
    }

    @Test
    fun compatibilityFollowsTheSupportedKinds() {
        val none = MusicModuleCatalogParser.parseCatalog(mochyCatalog, "mochy", supported = emptySet())!!
        assertTrue(none.all { it.compatibility == MusicModuleCompatibility.NEEDS_NEWER_APP })
        val looks = MusicModuleCatalogParser.parseCatalog(mochyCatalog, "mochy", supported = setOf(MusicModuleKinds.LOOK))!!
        assertEquals(MusicModuleCompatibility.WORKS_NOW, looks.first { it.name == "Glass Look" }.compatibility)
        // every kind has to be handled, not just one of them
        val lyricsOnly = MusicModuleCatalogParser.parseCatalog(mochyCatalog, "mochy", supported = setOf(MusicModuleKinds.LYRICS))!!
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, lyricsOnly.first { it.name == "Lyrics Plus" }.compatibility)
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, looks.first { it.name == "Future" }.compatibility)
    }

    @Test
    fun compatibilityChecksTheMinimumVersionAndCode() {
        val supported = setOf(MusicModuleKinds.LOOK)
        assertEquals(MusicModuleCompatibility.WORKS_NOW, MusicModuleCatalogParser.compatibility(listOf("look"), supported, "1.0", "1.2"))
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, MusicModuleCatalogParser.compatibility(listOf("look"), supported, "2.0", "1.2"))
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, MusicModuleCatalogParser.compatibility(emptyList(), supported))
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, MusicModuleCatalogParser.compatibility(listOf("script"), supported + "script"))
    }

    @Test
    fun anEmptyCatalogIsFineButNonsenseIsNot() {
        assertEquals(emptyList<MusicModuleCatalogEntry>(), MusicModuleCatalogParser.parseCatalog("""{"about":"x","modules":[]}""", "s", emptySet()))
        assertNull(MusicModuleCatalogParser.parseCatalog("not json", "s", emptySet()))
        assertNull(MusicModuleCatalogParser.parseCatalog("""{"items":[]}""", "s", emptySet()))
        assertNull(MusicModuleCatalogParser.parseCatalog("""[1,2]""", "s", emptySet()))
    }

    // ---- essentials ----

    private val essentials = """
        {"format":"mochy-essentials","sequence":3,"packs":[
          {"id":"core","name":"Core","author":"Mochy","description":"d","version":"1.0","link":"https://github.com/maker/core","sha256":"${"a".repeat(64)}","adds":["look"]},
          {"id":"web","name":"Not GitHub","link":"https://example.com/p.zip"},
          {"id":"core","name":"Duplicate","link":"https://github.com/maker/core2"},
          {"id":"badpin","link":"https://github.com/maker/x","sha256":"short"}
        ]}
    """.trimIndent().toByteArray()

    @Test
    fun essentialsListIsRead() {
        val packs = MusicModuleCatalogParser.parseEssentials(essentials, "mochy-essentials", setOf(MusicModuleKinds.LOOK))
        assertEquals(listOf("core", "badpin"), packs.map { it.id })
        assertEquals("a".repeat(64), packs[0].sha256)
        assertEquals(MusicModuleCompatibility.WORKS_NOW, packs[0].compatibility)
        assertNull(packs[1].sha256)
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, packs[1].compatibility)
        assertEquals(3, MusicModuleCatalogParser.essentialsSequence(essentials))
    }

    @Test
    fun essentialsInAnotherFormatReadAsEmpty() {
        assertTrue(MusicModuleCatalogParser.parseEssentials("""{"format":"other","packs":[{"id":"a","link":"https://github.com/a/b"}]}""".toByteArray(), "s", emptySet()).isEmpty())
        assertTrue(MusicModuleCatalogParser.parseEssentials("nope".toByteArray(), "s", emptySet()).isEmpty())
        assertEquals(0, MusicModuleCatalogParser.essentialsSequence("nope".toByteArray()))
    }

    @Test
    fun signaturesAreChecked() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val publicKey = Base64.getEncoder().encodeToString(pair.public.encoded)
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(essentials)
            Base64.getEncoder().encodeToString(sign())
        }
        assertTrue(MusicModuleCatalogParser.verifySignature(essentials, signature, publicKey))
        val tampered = essentials.copyOf().also { it[10] = (it[10] + 1).toByte() }
        assertFalse(MusicModuleCatalogParser.verifySignature(tampered, signature, publicKey))
        assertFalse(MusicModuleCatalogParser.verifySignature(essentials, "not base64 !!", publicKey))
        val otherKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().public.encoded)
        assertFalse(MusicModuleCatalogParser.verifySignature(essentials, signature, otherKey))
    }

    @Test
    fun base64DecoderMatchesTheJdk() {
        for (sample in listOf("", "f", "fo", "foo", "foobar", "any carnal pleasure.")) {
            val encoded = Base64.getEncoder().encodeToString(sample.toByteArray())
            assertArrayEquals(sample.toByteArray(), MusicModuleCatalogParser.base64Decode(encoded))
        }
        assertArrayEquals("foobar".toByteArray(), MusicModuleCatalogParser.base64Decode("Zm9v\nYmFy"))
    }

    @Test
    fun httpsLinksOnly() {
        assertTrue(MusicModuleCatalogParser.isHttpsLink("https://example.com/catalog.json"))
        assertFalse(MusicModuleCatalogParser.isHttpsLink("http://example.com/catalog.json"))
        assertFalse(MusicModuleCatalogParser.isHttpsLink("file:///sdcard/x.json"))
        assertFalse(MusicModuleCatalogParser.isHttpsLink("https://user@evil.com/x"))
        assertFalse(MusicModuleCatalogParser.isHttpsLink("https:///nohost"))
        assertFalse(MusicModuleCatalogParser.isHttpsLink("https://" + "a".repeat(3000)))
    }

    // ---- GitHub ----

    @Test
    fun gitHubLinksAreRead() {
        assertEquals(MusicModuleGitHub.Link("maker", "glass", null), MusicModuleGitHub.parse("https://github.com/maker/glass"))
        assertEquals(MusicModuleGitHub.Link("maker", "glass", null), MusicModuleGitHub.parse("github.com/maker/glass.git/"))
        assertEquals(MusicModuleGitHub.Link("maker", "glass", null), MusicModuleGitHub.parse("maker/glass"))
        assertEquals(MusicModuleGitHub.Link("maker", "glass", "v1.2"), MusicModuleGitHub.parse("https://github.com/maker/glass/releases/tag/v1.2"))
        assertEquals(MusicModuleGitHub.Link("maker", "glass", null), MusicModuleGitHub.parse("https://www.github.com/maker/glass/releases/latest"))
        assertNull(MusicModuleGitHub.parse("https://github.com/maker/glass/blob/main/x.zip"))
        assertNull(MusicModuleGitHub.parse("http://github.com/maker/glass"))
        assertNull(MusicModuleGitHub.parse("https://example.com/maker/glass"))
        assertNull(MusicModuleGitHub.parse("https://github.com/maker"))
        assertNull(MusicModuleGitHub.parse("../.."))
        // a tag that is a path trick is dropped, which means the newest release
        assertEquals(MusicModuleGitHub.Link("maker", "glass", null), MusicModuleGitHub.parse("https://github.com/maker/glass/releases/tag/.."))
        assertEquals(
            "https://api.github.com/repos/maker/glass/releases/tags/v1",
            MusicModuleGitHub.apiUrl(MusicModuleGitHub.Link("maker", "glass", "v1")),
        )
        assertEquals("https://api.github.com/repos/maker/glass/releases/latest", MusicModuleGitHub.apiUrl(MusicModuleGitHub.Link("maker", "glass", null)))
    }

    private fun asset(name: String, url: String = "https://github.com/maker/glass/releases/download/v1/$name", size: Long = 1000) =
        """{"id": 7, "name": "$name", "browser_download_url": "$url", "size": $size, "updated_at": "2026-01-01T00:00:00Z"}"""

    @Test
    fun theMarkedZipIsPickedFromARelease() {
        val json = """{"tag_name": "v1.0", "assets": [${asset("source.zip")}, ${asset("glass-mochyymodule.zip")}, ${asset("notes.txt")}]}"""
        val release = MusicModuleGitHub.pickRelease(json)
        assertNotNull(release)
        assertEquals("glass-mochyymodule.zip", release!!.asset)
        assertEquals("v1.0", release.tag)
        assertEquals("7:2026-01-01T00:00:00Z:1000", release.stamp)
    }

    @Test
    fun aLoneZipIsPickedButTwoUnmarkedOnesAreNot() {
        assertEquals("only.zip", MusicModuleGitHub.pickRelease("""{"tag_name":"v2","assets":[${asset("only.zip")}]}""")!!.asset)
        assertNull(MusicModuleGitHub.pickRelease("""{"tag_name":"v2","assets":[${asset("a.zip")}, ${asset("b.zip")}]}"""))
        assertNull(MusicModuleGitHub.pickRelease("""{"tag_name":"v2","assets":[]}"""))
        assertNull(MusicModuleGitHub.pickRelease("not json"))
    }

    @Test
    fun releaseFilesFromElsewhereOrTooBigAreIgnored() {
        assertNull(MusicModuleGitHub.pickRelease("""{"assets":[${asset("x-mochyymodule.zip", url = "https://evil.example.com/x.zip")}]}"""))
        assertNull(MusicModuleGitHub.pickRelease("""{"assets":[${asset("x-mochyymodule.zip", url = "http://github.com/x.zip")}]}"""))
        assertNull(MusicModuleGitHub.pickRelease("""{"assets":[${asset("x-mochyymodule.zip", size = MusicModuleSecurity.MAX_DOWNLOAD_BYTES + 1)}]}"""))
        // a compiled pack carries code, so it is never picked
        assertNull(MusicModuleGitHub.pickRelease("""{"assets":[${asset("x.mochypck")}]}"""))
    }
}
