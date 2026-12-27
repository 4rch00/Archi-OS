package com.nuvio.tv.core.streams

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceChoiceTest {
    @Test
    fun withoutAChoiceNothingMoves() {
        assertEquals(listOf("B", "A"), SourceChoice().sorted(listOf("B", "A"), { it }))
        assertEquals(listOf("B", "A"), SourceChoice().ranking(listOf("B", "A")))
    }

    @Test
    fun chosenSourcesLeadAndNewOnesFollow() {
        val choice = SourceChoice(order = listOf("Plugin", "Jellyfin", "Addon"))
        assertEquals(listOf("Ready", "Plugin", "Jellyfin", "Addon", "New"), choice.sorted(listOf("New", "Jellyfin", "Addon", "Ready", "Plugin"), { it }, { it == "Ready" }))
        assertEquals(listOf("Plugin", "Jellyfin", "Addon", "New"), choice.ranking(listOf("Addon", "New")))
    }

    @Test
    fun anEmptyNameFallsBackToTheOwnOne() {
        val choice = SourceChoice(names = mapOf("A" to "Mein Server", "B" to " "))
        assertEquals("Mein Server", choice.nameOf("A"))
        assertEquals("B", choice.nameOf("B"))
    }
}
