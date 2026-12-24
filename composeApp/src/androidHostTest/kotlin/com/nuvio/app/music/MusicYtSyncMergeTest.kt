package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicYtSyncMergeTest {
    @Test
    fun aSongAddedOnEachSideIsKeptOnBoth() {
        val merge = mergePlaylistSongs(
            snapshot = listOf("a", "b"),
            local = listOf("a", "b", "x"),
            remote = listOf("a", "b", "y"),
        )
        assertEquals(listOf("a", "b", "x", "y"), merge.finalIds)
        assertEquals(listOf("x"), merge.addToRemote)
        assertTrue(merge.removeFromRemote.isEmpty())
    }

    @Test
    fun aSongTakenOutHereIsTakenOutThere() {
        val merge = mergePlaylistSongs(
            snapshot = listOf("a", "b", "c"),
            local = listOf("a", "c"),
            remote = listOf("a", "b", "c"),
        )
        assertEquals(listOf("a", "c"), merge.finalIds)
        assertEquals(listOf("b"), merge.removeFromRemote)
        assertTrue(merge.addToRemote.isEmpty())
    }

    @Test
    fun aSongTakenOutThereIsTakenOutHere() {
        val merge = mergePlaylistSongs(
            snapshot = listOf("a", "b", "c"),
            local = listOf("a", "b", "c"),
            remote = listOf("a", "c"),
        )
        assertEquals(listOf("a", "c"), merge.finalIds)
        assertTrue(merge.removeFromRemote.isEmpty())
        assertTrue(merge.addToRemote.isEmpty())
    }

    @Test
    fun theFirstMergeOfTwoPlaylistsWithTheSameNameIsTheirUnion() {
        val merge = mergePlaylistSongs(
            snapshot = emptyList(),
            local = listOf("a", "b"),
            remote = listOf("b", "c"),
        )
        assertEquals(listOf("a", "b", "c"), merge.finalIds)
        assertEquals(listOf("a"), merge.addToRemote)
    }

    @Test
    fun anOrderChangedOnlyHereIsKept() {
        val merge = mergePlaylistSongs(
            snapshot = listOf("a", "b", "c"),
            local = listOf("c", "a", "b"),
            remote = listOf("a", "b", "c"),
        )
        assertEquals(listOf("c", "a", "b"), merge.finalIds)
    }

    @Test
    fun anOrderChangedOnYouTubeIsTaken() {
        val merge = mergePlaylistSongs(
            snapshot = listOf("a", "b", "c"),
            local = listOf("a", "b", "c"),
            remote = listOf("b", "c", "a"),
        )
        assertEquals(listOf("b", "c", "a"), merge.finalIds)
    }

    @Test
    fun nothingChangedChangesNothing() {
        val ids = listOf("a", "b")
        val merge = mergePlaylistSongs(ids, ids, ids)
        assertEquals(ids, merge.finalIds)
        assertTrue(merge.addToRemote.isEmpty())
        assertTrue(merge.removeFromRemote.isEmpty())
    }

    @Test
    fun aRenameOnYouTubeWinsAndARenameHereIsSent() {
        assertEquals(NameMerge("New", false), mergePlaylistName("Old", "Old", "New"))
        assertEquals(NameMerge("Mine", true), mergePlaylistName("Old", "Mine", "Old"))
        assertEquals(NameMerge("Theirs", false), mergePlaylistName("Old", "Mine", "Theirs"))
        assertEquals(NameMerge("Same", false), mergePlaylistName("Same", "Same", "Same"))
    }

    @Test
    fun aDeletionPassIsRefusedWhenTheRemoteListLooksEmptiedOut() {
        assertFalse(deletionsLookSafe(linked = 10, remoteNow = 0))
        assertFalse(deletionsLookSafe(linked = 10, remoteNow = 3))
        assertTrue(deletionsLookSafe(linked = 10, remoteNow = 9))
        assertTrue(deletionsLookSafe(linked = 0, remoteNow = 2))
    }

    @Test
    fun unlikesOnYouTubeAreFoundOnlyAgainstAKnownSnapshot() {
        assertEquals(setOf("a"), likesRemovedOnRemote(listOf("a", "b"), true, setOf("b")))
        assertTrue(likesRemovedOnRemote(listOf("a", "b"), false, setOf("b")).isEmpty())
        assertTrue(likesRemovedOnRemote(listOf("a", "b"), true, emptySet()).isEmpty())
        val big = (1..100).map { "s$it" }
        // sixty songs vanishing at once is a failed load, not sixty unlikes
        assertTrue(likesRemovedOnRemote(big, true, big.drop(60).toSet()).isEmpty())
    }
}
