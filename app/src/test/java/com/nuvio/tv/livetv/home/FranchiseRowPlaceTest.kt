package com.nuvio.tv.livetv.home

import org.junit.Assert.assertEquals
import org.junit.Test

class FranchiseRowPlaceTest {
    private val f = HomeLiveRow.FRANCHISES.key
    private val c = "curio_home_movie_foryou"
    private val d = "curio_home_series_foryou"
    private fun place(order: List<String>, saved: List<String>) = HomeLiveRow.placeFranchises(order, saved)

    @Test fun startsAboveCurio() {
        assertEquals(listOf("services", f, c, d, "a"), place(listOf("services", c, d, "a", f), listOf("services", c, d, "a")))
        assertEquals(listOf(f, c, "a"), place(listOf(c, "a", f), emptyList()))
        assertEquals(listOf(f, "a"), place(listOf("a", f), emptyList()))
    }

    @Test fun staysWhereYouPutIt() {
        val mine = listOf(c, "a", f, "b")
        assertEquals(mine, place(mine, mine))
        // A Curio row switched on later goes to the top; it doesn't pull this one up with it.
        assertEquals(listOf(d) + mine, place(listOf(d) + mine, mine))
    }

    @Test fun newCurioRowsGoUnderItWhenItLeads() {
        assertEquals(listOf(f, c, "a"), place(listOf(c, f, "a"), listOf(f, "a")))
        assertEquals(listOf("a"), place(listOf("a"), emptyList()))
    }
}
