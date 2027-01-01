package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreHomeRowsTest {
    private fun catalog(n: Int) = HomeRow.PlaceholderCatalog(
        catalogKey = "k$n", stableCatalogKey = "s$n", addonId = "a", addonName = "A", addonBaseUrl = "u", catalogId = "$n", catalogName = "C$n", apiType = "movie", displayTitle = "C$n"
    )

    @Test
    fun onlyCatalogsAreCounted() {
        val rows = listOf(HomeRow.LiveRow("l", "Live")) + (1..9).map(::catalog) + HomeRow.LiveRow("m", "Sport")
        val (shown, more) = limitHomeRows(rows, 6)
        assertEquals(listOf("l", "k1", "k2", "k3", "k4", "k5", "k6", "m"), shown.map { (it as? HomeRow.PlaceholderCatalog)?.catalogKey ?: (it as HomeRow.LiveRow).key })
        assertTrue(more)
        assertFalse(limitHomeRows(rows, 9).second)
    }
}
