package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicGenresTest {
    private val grid = listOf("R&B & soul", "Hip-hop", "Pop", "Rock", "K-pop", "Classical & opera")

    @Test
    fun anAmpersandGenreMatchesItsTileWithAndWithoutTheSymbol() {
        assertEquals("R&B & soul", MusicGenres.matchTile("R&B/Soul", grid))
        assertEquals("R&B & soul", MusicGenres.matchTile("R&B and Soul", grid))
        assertEquals("R&B & soul", MusicGenres.matchTile("r&b & soul", grid))
    }

    @Test
    fun aSlashGenreMatchesTheTileOfItsPart() {
        assertEquals("Hip-hop", MusicGenres.matchTile("Hip-Hop/Rap", grid))
    }

    @Test
    fun caseHyphensAndPluralsDoNotMatter() {
        assertEquals("Hip-hop", MusicGenres.matchTile("HIP HOP", grid))
        assertEquals("Hip-hop", MusicGenres.matchTile("Hip-Hops", grid))
        assertEquals("Rock", MusicGenres.matchTile("rocks", grid))
        assertEquals("Classical & opera", MusicGenres.matchTile("Classical", grid))
    }

    @Test
    fun anExactTileIsPreferredOverOtherTilesThatOnlyContainTheWord() {
        assertEquals("Pop", MusicGenres.matchTile("Pop", grid))
        assertEquals("K-pop", MusicGenres.matchTile("K-Pop", grid))
    }

    @Test
    fun aTileThatOnlyHasTheWordInTheMiddleIsNotAGuess() {
        // "K-pop" holds the word "pop" but does not open with it, so a Pop genre must not land there.
        assertNull(MusicGenres.matchTile("Pop", listOf("K-pop", "Rock")))
    }

    @Test
    fun aTileThatOpensWithTheGenreIsTheFallbackWhenNothingIsExact() {
        assertEquals("Alternative & punk", MusicGenres.matchTile("Alternative", listOf("Alternative & punk", "Rock")))
        assertEquals("Hip-hop & rap", MusicGenres.matchTile("Hip-Hop", listOf("Hip-hop & rap", "Pop")))
    }

    @Test
    fun twoTilesThatFitMeanUnsureSoNull() {
        assertNull(MusicGenres.matchTile("Alternative", listOf("Alternative & punk", "Alternative & indie")))
        assertNull(MusicGenres.matchTile("Pop", listOf("Pop", "Pop")))
    }

    @Test
    fun aGenreWithNoTileIsNull() {
        assertNull(MusicGenres.matchTile("Polka", grid))
        assertNull(MusicGenres.matchTile("Other", grid))
        assertNull(MusicGenres.matchTile("", grid))
        assertNull(MusicGenres.matchTile("Rock", emptyList()))
    }

    @Test
    fun theGenreWordsAreOrderedAndDropConnectingWords() {
        assertEquals(listOf("r", "b", "soul"), MusicGenres.genreWords("R&B & Soul"))
        assertEquals(listOf("singer", "songwriter"), MusicGenres.genreWords("Singer/Songwriter"))
        assertEquals(listOf("classical", "opera"), MusicGenres.genreWords("The Classical and Opera"))
    }

    @Test
    fun genresAreRankedByTheSummedWeightOfTheirArtists() {
        val ranked = MusicGenres.rankByWeight(
            listOf("Pop" to 1.0, "R&B" to 3.0, "Pop" to 2.5, "Rock" to 0.5),
            limit = 3
        )
        assertEquals(listOf("Pop", "R&B", "Rock"), ranked)
    }

    @Test
    fun theRankingKeepsTheTopGenresOnlyAndDropsZeroWeights() {
        assertEquals(listOf("Pop"), MusicGenres.rankByWeight(listOf("Pop" to 4.0, "Rock" to 1.0), limit = 1))
        assertEquals(listOf("B"), MusicGenres.rankByWeight(listOf("A" to 0.0, "B" to 1.0), limit = 3))
        assertEquals(emptyList<String>(), MusicGenres.rankByWeight(emptyList<Pair<String, Double>>(), limit = 3))
    }

    @Test
    fun equalWeightsKeepTheFirstSeen() {
        assertEquals(listOf("X", "Y"), MusicGenres.rankByWeight(listOf("X" to 1.0, "Y" to 1.0), limit = 3))
    }

    @Test
    fun theItunesAnswerCountsOnlyForTheArtistAsked() {
        val body = """{"resultCount":1,"results":[{"wrapperType":"artist","artistName":"Frank Ocean","primaryGenreName":"R&B/Soul"}]}"""
        assertEquals("R&B/Soul", MusicGenres.parseItunesGenre(body, "Frank Ocean"))
        assertEquals("R&B/Soul", MusicGenres.parseItunesGenre(body, "frank ocean"))
        assertNull(MusicGenres.parseItunesGenre(body, "Someone Else"))
    }

    @Test
    fun aMissingOrBlankItunesAnswerIsNull() {
        assertNull(MusicGenres.parseItunesGenre("""{"resultCount":0,"results":[]}""", "Nobody"))
        assertNull(
            MusicGenres.parseItunesGenre(
                """{"results":[{"artistName":"Nobody","primaryGenreName":" "}]}""",
                "Nobody"
            )
        )
        assertNull(MusicGenres.parseItunesGenre("not json at all", "Nobody"))
    }

    @Test
    fun lookupsAreRefusedBeforeTheAppContextIsKnown() {
        assertEquals(false, MusicGenres.lookupsAllowed())
    }
}
