package com.nuvio.tv.franchise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FranchiseProgressTest {
    private fun eps(season: Int, r: IntRange) = r.mapTo(HashSet()) { season to it }

    @Test fun movies() {
        val m = node("1")
        assertEquals(StopStatus.NOT_STARTED, FranchiseProgress.resolve(m, WatchedSnapshot()).status)
        assertEquals(StopStatus.WATCHED, FranchiseProgress.resolve(m, WatchedSnapshot(movies = setOf("tt1"))).status)
        val half = FranchiseProgress.resolve(m, WatchedSnapshot(startedMovies = mapOf("tt1" to .5f)))
        assertEquals(StopStatus.IN_PROGRESS, half.status)
        assertEquals(.5f, half.fraction, 0f)
    }

    @Test fun seasonNeedsItsEpisodeCount() {
        val n = node("2", tv = true, seasons = listOf(2))
        val seen = WatchedSnapshot(episodes = mapOf("tt2" to eps(2, 1..8) + eps(1, 1..3)))
        assertTrue(FranchiseProgress.needsEpisodeCounts(n, seen))
        val unknown = FranchiseProgress.resolve(n, seen)
        assertEquals(StopStatus.IN_PROGRESS, unknown.status)
        assertNull(unknown.totalEpisodes)
        assertEquals("S2 E9", unknown.episodeLabel)
        assertEquals(StopStatus.WATCHED, FranchiseProgress.resolve(n, seen, mapOf(1 to 10, 2 to 8)).status)
        assertEquals("tt2:2:9", FranchiseProgress.resolve(n, seen, mapOf(1 to 10, 2 to 10)).videoId)
    }

    @Test fun onlyEpisodesInTheStopCount() {
        val n = node("3", tv = true, seasons = listOf(4), from = 5, to = 8)
        val before = WatchedSnapshot(episodes = mapOf("tt3" to eps(4, 1..4)))
        assertFalse(FranchiseProgress.needsEpisodeCounts(n, before))
        val s = FranchiseProgress.resolve(n, before)
        assertEquals(StopStatus.NOT_STARTED, s.status)
        assertEquals("S4 E5", s.episodeLabel)
        val two = FranchiseProgress.resolve(n, WatchedSnapshot(episodes = mapOf("tt3" to eps(4, 1..6))))
        assertEquals(2, two.watchedEpisodes)
        assertEquals(4, two.totalEpisodes)
        assertEquals(StopStatus.WATCHED, FranchiseProgress.resolve(n, WatchedSnapshot(episodes = mapOf("tt3" to eps(4, 5..8)))).status)
    }

    @Test fun watchedUnderAnotherId() {
        val n = node("4", tv = true, seasons = listOf(1), to = 2, from = 1)
        val w = WatchedSnapshot(episodes = mapOf("trakt:9" to eps(1, 1..2)), siblings = mapOf("tt4" to setOf("trakt:9")))
        assertEquals(StopStatus.WATCHED, FranchiseProgress.resolve(n, w).status)
    }

    @Test fun nextUpPrefersStarted() {
        fun stop(k: String, s: StopStatus) = FranchiseStop(node(k), s)
        val list = listOf(stop("a", StopStatus.WATCHED), stop("c", StopStatus.NOT_STARTED), stop("d", StopStatus.IN_PROGRESS))
        assertEquals("d", FranchiseProgress.nextUp(list)?.node?.key)
        assertEquals("c", FranchiseProgress.nextUp(list.dropLast(1))?.node?.key)
        assertNull(FranchiseProgress.nextUp(list.take(1)))
    }

    @Test
    fun ownOrderCountsAndNewOnesFollow() {
        val all = listOf("a", "b", "c", "d")
        assertEquals(all, FranchiseOrder.sorted(all, emptyList()) { it })
        assertEquals(listOf("c", "a", "b", "d"), FranchiseOrder.sorted(all, listOf("c", "gone", "a")) { it })
        assertEquals(listOf("c", "a"), FranchiseOrder.of(FranchiseOrder.textOf(listOf("c", "a"))))
        assertEquals(emptyList<String>(), FranchiseOrder.of(FranchiseOrder.textOf(emptyList())))
    }
}
