package com.nuvio.app.features.franchise

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FranchiseFactsTest {
    private class A(val id: Int, val name: String, val format: String, val year: Int, val people: Int, vararg val links: Pair<String, Int>)

    private val titan = listOf(
        A(16498, "Attack on Titan", "TV", 2013, 900_000, "SEQUEL" to 20958, "SIDE_STORY" to 18397, "PREQUEL" to 20811, "SPIN_OFF" to 20992, "SUMMARY" to 19775),
        A(20958, "Attack on Titan Season 2", "TV", 2017, 700_000, "PREQUEL" to 16498, "SEQUEL" to 99147),
        A(99147, "Attack on Titan Season 3", "TV", 2018, 700_000, "PREQUEL" to 20958, "SEQUEL" to 104578),
        A(104578, "Attack on Titan Season 3 Part 2", "TV", 2019, 700_000, "PREQUEL" to 99147, "SEQUEL" to 110277),
        A(110277, "Attack on Titan Final Season", "TV", 2020, 700_000, "PREQUEL" to 104578),
        A(18397, "Attack on Titan OVA", "OVA", 2013, 90_000, "PARENT" to 16498),
        A(20811, "Attack on Titan: No Regrets", "OVA", 2014, 90_000, "SEQUEL" to 16498),
        A(20992, "Attack on Titan: Junior High", "TV", 2015, 90_000, "PARENT" to 16498),
        A(7, "Titan Attack", "TV", 2001, 50),
    )
    private val ids = mapOf(
        16498 to ("tt2560140" to 1), 20958 to ("tt2560140" to 2), 99147 to ("tt2560140" to 3), 104578 to ("tt2560140" to 3), 110277 to ("tt2560140" to 4),
        18397 to ("tt2560140" to 0), 20811 to ("tt4028464" to null)
    )

    private fun page(list: List<A>) = """{"data":{"Page":{"media":[${list.joinToString(",") { a ->
        """{"id":${a.id},"format":"${a.format}","popularity":${a.people},"synonyms":["AoT"],"title":{"romaji":"x${a.id}","english":"${a.name}","native":null},"startDate":{"year":${a.year},"month":4,"day":null},"relations":{"edges":[${
            a.links.joinToString(",") { """{"relationType":"${it.first}","node":{"id":${it.second},"type":"ANIME"}}""" }}]}}"""
    }}]}}}"""

    private val facts = FranchiseFacts { url, body ->
        when {
            "anilist" in url && "search" in body!! -> page(titan.filter { it.id in listOf(7, 16498, 20992) })
            "anilist" in url -> page(titan.filter { "${it.id}" in body!!.substringAfter("variables") })
            "haglund" in url -> Regex("\\d+").findAll(body!!).joinToString(",", "[", "]") { m ->
                ids[m.value.toInt()]?.let { (imdb, season) -> """{"imdb":"$imdb","thetvdb-season":$season}""" } ?: "null"
            }
            else -> null
        }
    }

    @Test
    fun anAnimeIsOnlyWhatIsConnectedToItInTheOrderOfTheStory() = runTest {
        val found = facts.find("attack on titan", "de")!!
        assertEquals(listOf("tt4028464", "tt2560140:1", "tt2560140:2", "tt2560140:3", "tt2560140:4"), found.map { it.id })
        assertEquals(2014, found.first().year, "what happened before comes first, though it was made later")
    }

    @Test
    fun aNameNobodyKnowsFindsNothing() = runTest { assertNull(facts.find("titan", "de")) }

    @Test
    fun aSeriesOfFilmsComesInItsOrder() {
        fun row(s: String, i: String, title: String, imdb: String, date: String, prev: String? = null, movie: Int = 1) =
            """{"s":{"value":"http://w/entity/$s"},"i":{"value":"$i"},"iLabel":{"value":"$title"},"imdb":{"value":"$imdb"},"movie":{"value":"$movie"},"d":{"value":"${date}T00:00:00Z"}${prev?.let { ""","prev":{"value":"$it"}""" }.orEmpty()}}"""
        val rows = listOf(
            row("Q1", "a", "Teil 2", "tt0000002", "2005-01-01", "b"), row("Q1", "b", "Teil 1", "tt0000001", "2006-02-02"), row("Q1", "b", "Teil 1", "tt0000001", "2004-10-01"),
            row("Q1", "c", "Die Serie", "tt0000003", "2010-01-01", movie = 0), row("Q1", "d", "Q12345", "tt0000004", "2011-01-01"), row("Q2", "a", "Teil 2", "tt0000002", "2005-01-01"),
        )
        val found = facts.collect("""{"results":{"bindings":[${rows.joinToString(",")}]}}""")!!
        assertEquals(listOf("Teil 1", "Teil 2", "Die Serie"), found.map { it.title })
        assertEquals(listOf(true, true, false), found.map { it.movie })
        assertEquals(2004, found.first().year)
    }

    @Test
    fun twoThatClaimToFollowEachOtherDoNotStopIt() =
        assertEquals(listOf(1, 2, 3), FranchiseFacts.inOrder(listOf(3, 2, 1), { it }, { it }, mapOf(1 to setOf(2), 2 to setOf(1))))
}
