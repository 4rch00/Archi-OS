package com.nuvio.app.features.home

import com.nuvio.app.features.catalog.CatalogTarget
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class FairHeroTest {
    private fun list(name: String, size: Int = 20) = List(size) { MetaPreview(id = "$name$it", type = "movie", name = "$name $it") }

    @Test
    fun aCatalogThatLoadsLaterStillGetsItsShare() {
        val first = fairHero(listOf(list("a")), emptyList(), Random(1))
        assertEquals(8, first.size)
        val both = fairHero(listOf(list("a"), list("b")), first, Random(1))
        assertEquals(4, both.count { it.id.startsWith("b") })
        assertEquals(first.take(4), both.take(4), "what was on show stays")
        assertEquals(both, fairHero(listOf(list("a"), list("b")), both, Random(2)))
    }

    @Test
    fun aShortCatalogLeavesItsPlacesToTheOthers() = assertEquals(8, fairHero(listOf(list("a", 1), list("b")), emptyList(), Random(1)).size)

    @Test
    fun onlyTheVerySameRowIsLeftOut() {
        fun row(addon: String, items: List<MetaPreview>) = HomeCatalogSection(addon + items.first().id, "Popular", "", addon, CatalogTarget.Server(addon, "x", "movie"), items)
        val rows = listOf(row("One", list("a")), row("Two", list("a")), row("Two", list("a").reversed()), row("Two", list("b")), row("One", list("a", 3)), row("Two", list("a", 3)))
        assertEquals(rows - rows[1], rows.withoutCopies())
    }
}
