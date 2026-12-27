package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AddonOverlapTest {
    private fun addon(id: String, catalogs: Set<String> = emptySet(), details: Set<String> = emptySet(), subtitles: Boolean = false) =
        AddonOverlap.Facts(id, id.uppercase(), catalogs, details, subtitles)

    @Test
    fun severalStreamAddonsAreFine() = assertTrue(AddonOverlap.find(listOf(addon("a"), addon("b"), addon("c"))).isEmpty())

    @Test
    fun whatDoesTheSameJobIsNamed() {
        val found = AddonOverlap.find(
            listOf(
                addon("a", setOf("1", "2", "3"), setOf("movie"), subtitles = true),
                addon("a", subtitles = true),
                addon("b", setOf("2", "3", "9"), setOf("movie", "series"), subtitles = true),
                addon("c", setOf("3"), setOf("series"), subtitles = true),
            ),
        )
        assertEquals(
            listOf(
                AddonOverlap(AddonOverlap.Kind.TWICE, listOf("A"), 2),
                AddonOverlap(AddonOverlap.Kind.CATALOGS, listOf("A", "B"), 2),
                AddonOverlap(AddonOverlap.Kind.DETAILS, listOf("A", "B", "C"), 3),
                AddonOverlap(AddonOverlap.Kind.SUBTITLES, listOf("A", "B", "C"), 3),
            ),
            found,
        )
    }

    @Test
    fun animeDetailsAreNoOverlap() {
        assertTrue(AddonOverlap.details(listOf("series"), listOf("kitsu:")).isEmpty())
        assertEquals(setOf("movie"), AddonOverlap.details(listOf("movie", "tv"), listOf("tt", "tmdb:")))
    }
}
