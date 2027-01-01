package com.nuvio.tv.ui.screens.search

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverChoiceTest {
    @Test
    fun severalCatalogsTakeTurns() {
        assertEquals(listOf(1, 10, 2, 20, 3), mixed(listOf(listOf(1, 2, 3), listOf(10, 1, 20).filter { it != 1 })) { it })
        assertEquals(listOf(1, 2), mixed(listOf(listOf(1, 2), listOf(1, 2))) { it })
        assertEquals(emptyList<Int>(), mixed(emptyList<List<Int>>()) { it })
    }

    @Test
    fun oneCatalogAlwaysStays() {
        assertEquals(listOf("a", "b"), toggledCatalog(listOf("a"), "b"))
        assertEquals(listOf("b"), toggledCatalog(listOf("a", "b"), "a"))
        assertEquals(listOf("b"), toggledCatalog(listOf("b"), "b"))
        assertEquals(6, toggledCatalog(listOf("1", "2", "3", "4", "5", "6"), "7").size)
    }
}
