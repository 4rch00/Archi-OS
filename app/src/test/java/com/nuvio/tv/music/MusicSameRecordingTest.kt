package com.nuvio.tv.music

import com.music.bitchord.data.model.Song
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class MusicSameRecordingTest {
    private fun song(id: String, title: String, artist: String, length: String? = null) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = length)

    private val plain = song("a", "KAWASAKI", "ONE OR EIGHT", "2:41")
    private val guest = song("b", "KAWASAKI (feat. Big Sean)", "ONE OR EIGHT, Big Sean", "3:01")
    private val addon = song("addon:x:y", "Kawasaki", "ONE OR EIGHT & Big Sean")

    @Test
    fun threeListingsOfOneSongPlayOnce() {
        val other = song("c", "DSTM", "ONE OR EIGHT", "2:50")
        assertEquals(listOf("a", "c"), listOf(plain, guest, other, addon).withoutRepeats().map { it.videoId })
        // the copy that was pressed is the one that stays
        assertEquals(listOf("b", "c"), listOf(plain, guest, other, addon).withoutRepeats(guest).map { it.videoId })
    }

    @Test
    fun otherVersionsAndOtherActsStay() {
        assertFalse(sameRecording(plain, song("d", "KAWASAKI (Remix)", "ONE OR EIGHT", "2:41")))
        assertFalse(sameRecording(plain, song("e", "KAWASAKI", "Someone Else", "2:41")))
        assertFalse(sameRecording(plain, song("f", "KAWASAKI", "ONE OR EIGHT", "9:59")))
    }

    @Test
    fun aGuestInTheCreditDoesNotMakeAShortTitleAnotherSong() {
        assertTrue(MusicFilters.sameSong(plain, guest))
        assertFalse(MusicFilters.sameSong(plain, song("e", "KAWASAKI", "Someone Else")))
    }
}
