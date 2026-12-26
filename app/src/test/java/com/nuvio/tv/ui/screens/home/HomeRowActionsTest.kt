package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeRowActionsTest {
    private val order = listOf("a", "hidden", "b", "c")
    private fun move(key: String, direction: Int) = moveHomeRowKey(order, key, direction) { it != "hidden" }

    @Test
    fun `a row steps over rows that are not on show`() {
        assertEquals(listOf("b", "a", "hidden", "c"), move("b", -1))
        assertEquals(listOf("hidden", "b", "a", "c"), move("a", 1))
    }

    @Test
    fun `the ends stay where they are`() {
        assertEquals(order, move("a", -1))
        assertEquals(order, move("c", 1))
        assertEquals(listOf("c", "a", "hidden", "b"), move("c", 0))
        assertEquals(order, move("unknown", 1))
    }
}
