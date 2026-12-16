package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPlaybackNetworkingYouTubeHostTest {

    @Test
    fun `YouTube stream hosts are recognised`() {
        assertTrue(PlayerPlaybackNetworking.isYouTubeHost("googlevideo.com"))
        assertTrue(PlayerPlaybackNetworking.isYouTubeHost("rr1---sn-abc.googlevideo.com"))
        assertTrue(PlayerPlaybackNetworking.isYouTubeHost("manifest.googlevideo.com"))
        assertTrue(PlayerPlaybackNetworking.isYouTubeHost("youtube.com"))
        assertTrue(PlayerPlaybackNetworking.isYouTubeHost("www.youtube.com"))
    }

    @Test
    fun `other hosts are not YouTube`() {
        assertFalse(PlayerPlaybackNetworking.isYouTubeHost("example.com"))
        assertFalse(PlayerPlaybackNetworking.isYouTubeHost("notyoutube.com"))
        assertFalse(PlayerPlaybackNetworking.isYouTubeHost("googlevideo.com.example.com"))
    }
}
