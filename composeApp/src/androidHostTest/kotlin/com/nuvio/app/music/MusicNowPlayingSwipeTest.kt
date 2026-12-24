package com.nuvio.app.music

import kotlin.test.Test
import kotlin.test.assertEquals

class MusicNowPlayingSwipeTest {
    private val threshold = 200f

    @Test
    fun aLongSwipeLeftPlaysTheNextSong() {
        assertEquals(NpSwipeSkip.NEXT, npSwipeSkipFor(-260f, threshold))
        assertEquals(NpSwipeSkip.NEXT, npSwipeSkipFor(-200f, threshold))
    }

    @Test
    fun aLongSwipeRightPlaysThePreviousSong() {
        assertEquals(NpSwipeSkip.PREVIOUS, npSwipeSkipFor(260f, threshold))
        assertEquals(NpSwipeSkip.PREVIOUS, npSwipeSkipFor(200f, threshold))
    }

    @Test
    fun aShortSwipeDoesNothing() {
        assertEquals(NpSwipeSkip.NONE, npSwipeSkipFor(-199f, threshold))
        assertEquals(NpSwipeSkip.NONE, npSwipeSkipFor(150f, threshold))
        assertEquals(NpSwipeSkip.NONE, npSwipeSkipFor(0f, threshold))
    }
}
