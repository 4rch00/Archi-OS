package com.nuvio.tv.music

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicArtworkCropTest {
    @Test
    fun theBarsOfAVideoStillFallOutsideASquareCover() {
        // 480x360 with a 270 high picture: the picture fills the slot, not the whole still
        assertEquals(1f, BarredFrameCrop.computeScaleFactor(Size(480f, 360f), Size(270f, 270f)).scaleX, 0.001f)
        assertEquals(1f, BarredFrameCrop.computeScaleFactor(Size(480f, 360f), Size(480f, 270f)).scaleX, 0.001f)
    }

    @Test
    fun onlyStillsWithBarsAreCropped() {
        assertTrue("https://i.ytimg.com/vi/abc/hqdefault.jpg?x=1".isBarredVideoFrame())
        assertTrue("https://i.ytimg.com/vi/abc/sddefault.jpg".isBarredVideoFrame())
        assertFalse("https://i.ytimg.com/vi/abc/maxresdefault.jpg".isBarredVideoFrame())
        assertFalse("https://i.ytimg.com/vi/abc/mqdefault.jpg".isBarredVideoFrame())
        assertFalse("https://yt3.googleusercontent.com/abc=w480-h480".isBarredVideoFrame())
    }
}
