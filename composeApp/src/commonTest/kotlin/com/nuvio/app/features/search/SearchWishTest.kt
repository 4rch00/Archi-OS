package com.nuvio.app.features.search

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchWishTest {
    private fun read(text: String) = readSearchWish(text, thisYear = 2026)

    @Test
    fun yearsCanSimplyBeTyped() {
        assertEquals(SearchWish("Matrix", 1999..1999), read("Matrix 1999"))
        assertEquals(SearchWish("Matrix", 1999..1999), read("Matrix (1999)"))
        assertEquals(SearchWish("Tatort", 2010..2015), read("Tatort von 2010 bis 2015"))
        assertEquals(SearchWish("Krimi", 2010..2015, SearchGenre.Crime), read("Krimi 2010-2015"))
        assertEquals(SearchWish("Komödie", 1990..1999, SearchGenre.Comedy), read("Komödie 90er"))
        assertEquals(SearchWish("Western", 1960..1969, SearchGenre.Western), read("Western aus den 60ern"))
        assertEquals(2020, read("Batman ab 2020").years?.first)
        assertEquals(1990, read("Batman vor 1990").years?.last)
        assertEquals(SearchWish("", 2010..2019), read("2010er"))
    }

    @Test
    fun numbersInTitlesStay() {
        assertEquals(SearchWish("2012"), read("2012"))
        assertEquals(SearchWish("Blade Runner 2049"), read("Blade Runner 2049"))
        assertEquals(SearchWish("Apollo 13"), read("Apollo 13"))
        val film = MetaPreview(id = "tt1", type = "movie", name = "Wonder Woman 1984", releaseInfo = "2020")
        assertTrue(film.fits(SearchFilter(years = 1984..1984)))
        assertFalse(film.fits(SearchFilter(years = 1990..1999)))
        assertFalse(film.fits(SearchFilter(area = SearchArea.Series)))
    }

    @Test
    fun theTypedTitleComesFirstAndOnlyOnce() {
        fun film(id: String, name: String, year: String) = MetaPreview(id = id, type = "movie", name = name, releaseInfo = year)
        val found = listOf(
            film("tt3", "Animatrix", "2003"),
            film("tt2", "Matrix Reloaded", "2003"),
            film("tt1", "Matrix", "1999"),
            film("tmdb:603", "Matrix", "1999"),
        ).bestFirst("matrix")

        assertEquals(listOf("tt1", "tt2", "tt3"), found.map { it.id })
        assertEquals(0, titleDistance("Die Brücke – Transit in den Tod".take(10), "die bruecke"))
        assertEquals(listOf("die brücke"), otherSpellings("die bruecke"))
    }
}
