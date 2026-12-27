package com.nuvio.app.features.details

import com.nuvio.app.features.details.components.filmParts
import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals

class FilmPartsTest {
    private fun film(id: String, name: String, year: String) = MetaPreview(id = id, type = "movie", name = name, releaseInfo = year)
    private val series = listOf(film("tmdb:603", "Matrix", "1999"), film("tmdb:604", "Matrix Reloaded", "2003"), film("tmdb:624860", "Matrix Resurrections", "2021"))

    @Test
    fun findsTheFilmsBesideIt() {
        assertEquals("Matrix" to "Matrix Resurrections", filmParts("tmdb:604", "x", null, series).let { it.first?.name to it.second?.name })
        assertEquals(null to "Matrix Reloaded", filmParts("tt0133093", "matrix", "1999", series).let { it.first?.name to it.second?.name })
        // Another language: the year alone, when it is the only one.
        assertEquals("Matrix Reloaded" to null, filmParts("tt1", "Matrix 4", "2021-12-23", series).let { it.first?.name to it.second?.name })
        assertEquals(null to null, filmParts("tt2", "Something else", "1980", series))
    }
}
