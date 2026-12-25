package com.nuvio.tv.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OneTubeRowOrderTest {
    private data class Card(val id: String?, val playable: Boolean = true)

    private fun next(row: List<Card>, current: String) =
        nextInRow(row, current, { it.id }, { it.playable })?.id

    @Test
    fun `plays the card to the right, then the one after`() {
        val row = listOf(Card("a"), Card("b"), Card("c"))
        assertEquals("b", next(row, "a"))
        assertEquals("c", next(row, "b"))
        assertNull(next(row, "c"))
    }

    @Test
    fun `starts from the picked card, not the start of the row`() {
        assertEquals("c", next(listOf(Card("a"), Card("b"), Card("c")), "b"))
    }

    @Test
    fun `passes over live streams and cards without a video`() {
        assertEquals("c", next(listOf(Card("a"), Card("live", playable = false), Card(null), Card("c")), "a"))
    }

    @Test
    fun `a repeated video does not loop the row`() {
        val row = listOf(Card("a"), Card("b"), Card("a"), Card("c"))
        assertEquals("b", next(row, "a"))
        assertEquals("c", next(row, "b"))
    }

    @Test
    fun `a video from somewhere else has no next in this row`() {
        assertNull(next(listOf(Card("a"), Card("b")), "z"))
    }
}
