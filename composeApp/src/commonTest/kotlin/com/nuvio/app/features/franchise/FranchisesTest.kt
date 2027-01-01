package com.nuvio.app.features.franchise

import com.nuvio.app.features.watched.WatchedItem
import kotlin.test.Test
import kotlin.test.assertEquals

class FranchisesTest {
    private fun film(id: String) = WatchedItem(id = id, type = "movie", name = "", markedAtEpochMs = 1)
    private fun episode(id: String, season: Int, episode: Int) = WatchedItem(id = id, type = "series", name = "", season = season, episode = episode, markedAtEpochMs = 1)

    @Test
    fun whatSomebodyHasSeenIsKnownBySeason() {
        val seen = Seen(listOf(film("tt1"), episode("tt2", 1, 1), episode("tt2", 2, 1), episode("tt3", 1, 2)), setOf("series:tt4"))
        fun state(imdb: String, movie: Boolean = false, vararg seasons: Int) = seen.of(FranchiseNode(imdb, imdb, movie = movie, title = "x", seasons = seasons.toList()))
        assertEquals(StopState.SEEN, state("tt1", true))
        assertEquals(StopState.NEW, state("tt9", true))
        assertEquals(StopState.SEEN, state("tt2", false, 1), "who is in season two is through with the first")
        assertEquals(StopState.STARTED, state("tt2", false, 2))
        assertEquals(StopState.NEW, state("tt2", false, 3))
        assertEquals(StopState.SEEN, state("tt4"))
    }

    @Test
    fun theOrderOfTheStoryComesFirstAndTheOneOfTheReleasesIsThereToo() {
        val own = FranchiseRepository.own("Saw", listOf(FranchiseFind("tt2", true, "B", 2010), FranchiseFind("tt1", true, "A", 2004)), "own-1")
        assertEquals(listOf("B", "A"), own.stops(own.route(null)).map { it.title })
        assertEquals(listOf("A", "B"), own.stops(own.route("release")).map { it.title })
    }

    @Test
    fun ownOrderCountsAndNewOnesFollow() {
        val all = listOf("a", "b", "c", "d")
        assertEquals(all, FranchiseRepository.sorted(all, emptyList()) { it })
        assertEquals(listOf("c", "a", "b", "d"), FranchiseRepository.sorted(all, listOf("c", "gone", "a")) { it })
        assertEquals(listOf("c", "a"), FranchiseRepository.orderOf(FranchiseRepository.textOf(listOf("c", "a"))))
        assertEquals(emptyList(), FranchiseRepository.orderOf(FranchiseRepository.textOf(emptyList())))
    }
}
