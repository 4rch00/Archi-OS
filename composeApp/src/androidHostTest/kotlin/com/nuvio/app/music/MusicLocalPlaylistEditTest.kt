package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MusicLocalPlaylistEditTest {

    private fun stored(id: String, addedAt: Long = 0L) =
        StoredSong(videoId = id, title = "T $id", artist = "A", addedAt = addedAt)

    private fun playlist(vararg ids: String, name: String = "Mix") = StoredPlaylist(
        id = "p1",
        name = name,
        songs = ids.mapIndexed { i, id -> stored(id, addedAt = 1000L + i) }
    )

    private fun ids(p: StoredPlaylist) = p.songs.map { it.videoId }

    // ---------- remove ----------

    @Test
    fun removeTakesTheSongOut() {
        val result = withSongRemoved(playlist("a", "b", "c"), "b")
        assertNotNull(result)
        assertEquals(listOf("a", "c"), ids(result!!))
    }

    @Test
    fun removeOfAMissingSongChangesNothing() {
        assertNull(withSongRemoved(playlist("a", "b"), "z"))
    }

    @Test
    fun removeKeepsTheOtherSongsAddTimes() {
        val result = withSongRemoved(playlist("a", "b", "c"), "a")!!
        assertEquals(listOf(1001L, 1002L), result.songs.map { it.addedAt })
    }

    @Test
    fun removingTheLastSongLeavesAnEmptyPlaylist() {
        val result = withSongRemoved(playlist("a"), "a")!!
        assertEquals(emptyList<StoredSong>(), result.songs)
        assertEquals("Mix", result.name)
    }

    // ---------- reorder ----------

    @Test
    fun moveUpSwapsWithTheSongAbove() {
        val result = withSongMoved(playlist("a", "b", "c"), 2, 1)!!
        assertEquals(listOf("a", "c", "b"), ids(result))
    }

    @Test
    fun moveDownSwapsWithTheSongBelow() {
        val result = withSongMoved(playlist("a", "b", "c"), 0, 1)!!
        assertEquals(listOf("b", "a", "c"), ids(result))
    }

    @Test
    fun moveCanJumpSeveralPlaces() {
        assertEquals(listOf("b", "c", "d", "a"), ids(withSongMoved(playlist("a", "b", "c", "d"), 0, 3)!!))
        assertEquals(listOf("d", "a", "b", "c"), ids(withSongMoved(playlist("a", "b", "c", "d"), 3, 0)!!))
    }

    @Test
    fun movedSongKeepsItsOwnAddTime() {
        val result = withSongMoved(playlist("a", "b", "c"), 0, 2)!!
        assertEquals(listOf("b", "c", "a"), ids(result))
        assertEquals(listOf(1001L, 1002L, 1000L), result.songs.map { it.addedAt })
    }

    @Test
    fun moveOutsideTheListOrToTheSameSpotChangesNothing() {
        val p = playlist("a", "b", "c")
        assertNull(withSongMoved(p, -1, 1))
        assertNull(withSongMoved(p, 0, -1))
        assertNull(withSongMoved(p, 3, 1))
        assertNull(withSongMoved(p, 1, 3))
        assertNull(withSongMoved(p, 1, 1))
        assertNull(withSongMoved(playlist(), 0, 0))
    }

    @Test
    fun moveDoesNotTouchTheOriginalPlaylist() {
        val p = playlist("a", "b", "c")
        withSongMoved(p, 0, 2)
        assertEquals(listOf("a", "b", "c"), ids(p))
    }

    @Test
    fun movingTwiceBringsTheOrderBack() {
        val p = playlist("a", "b", "c")
        val there = withSongMoved(p, 0, 1)!!
        val back = withSongMoved(there, 1, 0)!!
        assertEquals(ids(p), ids(back))
    }

    // ---------- rename ----------

    @Test
    fun renameUsesTheTrimmedName() {
        val result = withPlaylistRenamed(playlist("a", name = "Mix"), "  Road trip  ")
        assertEquals("Road trip", result!!.name)
    }

    @Test
    fun renameToABlankNameIsRefused() {
        assertNull(withPlaylistRenamed(playlist("a"), ""))
        assertNull(withPlaylistRenamed(playlist("a"), "   "))
    }

    @Test
    fun renameToTheSameNameChangesNothing() {
        assertNull(withPlaylistRenamed(playlist("a", name = "Mix"), "Mix"))
        assertNull(withPlaylistRenamed(playlist("a", name = "Mix"), " Mix "))
    }

    @Test
    fun renameKeepsSongsAndId() {
        val p = playlist("a", "b")
        val result = withPlaylistRenamed(p, "New")!!
        assertEquals(p.id, result.id)
        assertEquals(p.songs, result.songs)
    }
}
