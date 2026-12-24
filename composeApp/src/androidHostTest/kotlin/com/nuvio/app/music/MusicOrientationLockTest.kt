package com.nuvio.app.music

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicOrientationLockTest {
    @Test
    fun aPhoneIsKeptUpright() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, musicRequestedOrientation(phone = true, videoFullScreen = false))
    }

    @Test
    fun aTabletIsLeftToTurn() {
        assertNull(musicRequestedOrientation(phone = false, videoFullScreen = false))
        assertNull(musicRequestedOrientation(phone = false, videoFullScreen = true))
    }

    @Test
    fun aFullScreenMusicVideoCanTurnOnAPhone() {
        assertNull(musicRequestedOrientation(phone = true, videoFullScreen = true))
    }
}
