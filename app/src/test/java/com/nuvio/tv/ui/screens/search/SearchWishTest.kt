package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchWishTest {
    private fun title(id: String, name: String, year: String, type: String = "movie") = MetaPreview(
        id = id,
        type = ContentType.fromString(type),
        rawType = type,
        name = name,
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = year,
        imdbRating = null,
        genres = emptyList()
    )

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
        val film = title("tt1", "Wonder Woman 1984", "2020")
        assertTrue(film.fits(SearchFilter(years = 1984..1984)))
        assertFalse(film.fits(SearchFilter(years = 1990..1999)))
        assertFalse(film.fits(SearchFilter(area = SearchArea.Series)))
    }

    @Test
    fun theTypedTitleComesFirstAndOnlyOnce() {
        val found = listOf(
            title("tt3", "Animatrix", "2003"),
            title("tt2", "Matrix Reloaded", "2003"),
            title("tt1", "Matrix", "1999"),
            title("tmdb:603", "Matrix", "1999"),
        ).bestFirst("matrix")

        assertEquals(listOf("tt1", "tt2", "tt3"), found.map { it.id })
        assertEquals(0, titleDistance("Die Brücke – Transit in den Tod".take(10), "die bruecke"))
    }

    @Test
    fun resultsOfAllAddonsBecomeFilmsSeriesAndChannels() {
        fun row(addon: String, vararg items: MetaPreview) = CatalogRow(
            addonId = addon,
            addonName = addon,
            addonBaseUrl = "https://$addon.example",
            catalogId = "search",
            catalogName = "Search",
            type = ContentType.MOVIE,
            items = items.toList()
        )
        val rows = listOf(
            row("one", title("tt1", "Dark City", "1998"), title("tt2", "Dark", "2017", "series"), title("__placeholder_1", " ", " ")),
            row("two", title("tt3", "Dark", "2019"), title("c1", "Dark TV", "", "tv"))
        )

        val all = searchSections(rows, "dark", SearchFilter())
        assertEquals(listOf("Movies", "Series", "Channels"), all.map { it.catalogId })
        assertEquals(listOf("tt3", "tt1"), all.first().items.map { it.id })
        assertEquals("https://two.example", all.first().items.first().sourceAddonBaseUrl)

        val nineties = searchSections(rows, "dark", SearchFilter(SearchArea.Movies, 1990..1999))
        assertEquals(listOf("tt1"), nineties.single().items.map { it.id })
        assertEquals(listOf("Crime"), read("Krimi 90er").listsAmong(listOf("Action", "Crime")))
        assertEquals(listOf("2012", "2010"), read("2010er").listsAmong(listOf("2020", "2012", "2010")))
        assertEquals("Matrix", searchWords("Matrix 1999"))
        assertEquals("2010er", searchWords("2010er"))
    }
}
