package com.nuvio.app.features.home

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.catalog.CatalogTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeRowsTest {
    private fun section(type: String, items: List<MetaPreview>) = HomeCatalogSection(
        key = "a",
        title = "a",
        subtitle = "",
        addonName = "",
        target = CatalogTarget.Addon(manifestUrl = "", contentType = type, catalogId = "a"),
        items = items,
    )

    @Test
    fun aNewSourceStartsWithFewRowsAndWithoutChannels() {
        val manifest = AddonManifest(
            id = "source",
            name = "Source",
            description = "",
            version = "1",
            resources = emptyList(),
            types = emptyList(),
            catalogs = listOf("tv", "movie", "series", "anime", "movie").mapIndexed { index, type ->
                AddonCatalog(type = type, id = "c$index", name = "C$index")
            },
            transportUrl = "",
        )

        assertEquals(5, manifest.homeRowKeys().size)
        assertEquals(setOf("source:movie:c1", "source:series:c2", "source:anime:c3"), manifest.suggestedHomeRows())
    }

    @Test
    fun channelsAreRecognisedByTypeAndByTheirEntries() {
        val film = MetaPreview(id = "tt1", type = "movie", name = "Film", releaseInfo = "1999")
        val channel = MetaPreview(id = "x:orf1", type = "movie", name = "ORF 1", posterShape = PosterShape.Square)

        assertTrue(section("tv", listOf(film)).showsChannels())
        assertTrue(section("movie", List(5) { channel }).showsChannels())
        assertFalse(section("movie", List(5) { film }).showsChannels())
        assertFalse(section("movie", listOf(film, film, channel, channel)).showsChannels())
    }
}
