package com.nuvio.tv.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MusicPlaylistMoveTest {
    private val list = StoredPlaylist(
        id = "p",
        name = "List",
        songs = listOf("a", "b", "c", "d").map { StoredSong(videoId = it, title = it, artist = "x") }
    )

    private fun moved(song: String, target: String) =
        MusicLibrary.withSongMoved(list, song, target).songs.joinToString("") { it.videoId }

    @Test
    fun `one step down swaps with the next song`() = assertEquals("acbd", moved("b", "c"))

    @Test
    fun `one step up swaps with the song before`() = assertEquals("acbd", moved("c", "b"))

    @Test
    fun `to the top moves the others down`() = assertEquals("dabc", moved("d", "a"))

    @Test
    fun `a song that is not there changes nothing`() {
        assertSame(list, MusicLibrary.withSongMoved(list, "z", "a"))
        assertSame(list, MusicLibrary.withSongMoved(list, "a", "a"))
    }
}
