package com.nuvio.app.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MusicModuleCommunityCatalogTest {
    private val catalog = """
        {
          "version": 1,
          "entries": [
            {
              "repo": "a/theme-one", "name": "Theme One", "kind": "theme", "author": "a",
              "description": "A theme", "avatar": "https://avatars.example.com/a.png", "available": true,
              "assets": [
                {"name": "theme-one.mochypck", "url": "https://github.com/a/theme-one/releases/download/1/theme-one.mochypck", "format": "mochypck"},
                {"name": "theme-one.zip", "url": "https://github.com/a/theme-one/releases/download/1/theme-one.zip", "format": "zip"}
              ]
            },
            {"repo": "b/source", "name": "Web Source", "kind": "source", "available": true,
             "assets": [{"name": "web.zip", "url": "https://github.com/b/source/releases/download/2/web.zip", "format": "zip"}]},
            {"repo": "c/pack", "name": "Pack Only", "kind": "other", "available": true,
             "assets": [{"name": "pack.mochypck", "url": "https://github.com/c/pack/releases/download/1/pack.mochypck", "format": "mochypck"}]},
            {"repo": "d/bridge", "name": "Bridge App", "kind": "other", "available": false, "assets": []},
            {"repo": "e/insecure", "name": "Insecure", "kind": "theme", "available": true,
             "assets": [{"name": "x.zip", "url": "http://example.com/x.zip", "format": "zip"}]}
          ]
        }
    """.trimIndent()

    @Test
    fun onlyAvailableEntriesWithAnHttpsZipAreListed() {
        val entries = MusicModuleCatalogParser.parseCatalog(catalog, "community", supported = emptySet())
        assertNotNull(entries)
        assertEquals(listOf("Theme One", "Web Source"), entries.map { it.name })
    }

    @Test
    fun theZipIsWhatInstallsEvenWhenAPackComesFirst() {
        val entry = MusicModuleCatalogParser.parseCatalog(catalog, "community", supported = emptySet())!!.first()
        assertEquals("https://github.com/a/theme-one/releases/download/1/theme-one.zip", entry.url)
        assertEquals("community", entry.sourceId)
        assertEquals("a", entry.author)
    }

    @Test
    fun aThemeIsALookAndWorksOnlyOnceLooksAreSupported() {
        val none = MusicModuleCatalogParser.parseCatalog(catalog, "community", supported = emptySet())!!.first()
        assertEquals(listOf(MusicModuleKinds.LOOK), none.kinds)
        assertEquals(MusicModuleCompatibility.NEEDS_NEWER_APP, none.compatibility)
        val looks = MusicModuleCatalogParser.parseCatalog(catalog, "community", supported = setOf(MusicModuleKinds.LOOK))!!.first()
        assertEquals(MusicModuleCompatibility.WORKS_NOW, looks.compatibility)
    }

    @Test
    fun anOrdinaryCatalogStillReadsAsBefore() {
        val plain = """{"modules": [{"name": "X", "url": "https://example.com/x.zip", "adds": ["theme"]}]}"""
        val entries = MusicModuleCatalogParser.parseCatalog(plain, "src", supported = emptySet())
        assertNotNull(entries)
        assertTrue(entries.size == 1 && entries[0].url == "https://example.com/x.zip")
    }
}
