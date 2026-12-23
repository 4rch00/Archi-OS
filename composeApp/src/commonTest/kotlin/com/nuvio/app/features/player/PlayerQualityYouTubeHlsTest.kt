package com.nuvio.app.features.player

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerQualityYouTubeHlsTest {
    @Test
    fun youtubeHlsMasterIsLeftForMpv() = runBlocking {
        val url = "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1/id/x/file/index.m3u8"
        val headers = mapOf("User-Agent" to "com.google.ios.youtube/1.0")
        val state = PlayerQualityResolver.resolve(url, headers)
        assertEquals(url, state.sourceUrl)
        assertEquals(url, state.playbackUrlFor(null))
        assertTrue(state.variants.isEmpty())
        assertNull(state.errorMessage)
    }
}
