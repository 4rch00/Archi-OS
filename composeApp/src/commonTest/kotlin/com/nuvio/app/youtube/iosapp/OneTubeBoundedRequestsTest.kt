package com.nuvio.app.youtube.iosapp

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OneTubeBoundedRequestsTest {
    private val visionOsUrl = "https://rr1---sn.googlevideo.com/videoplayback?id=o-1&c=VISIONOS&range=0-100"
    private val iosUrl = "https://rr1---sn.googlevideo.com/videoplayback?id=o-1&c=IOS"

    @Test
    fun `visionos full-range streams do not force bounded requests`() {
        assertFalse(shouldUseBoundedHttpRequests(visionOsUrl, null, "VISIONOS"))
        assertFalse(shouldUseBoundedHttpRequests(visionOsUrl, visionOsUrl, null))
    }

    @Test
    fun `capped fallback clients use bounded requests`() {
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, "IOS"))
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, "ANDROID_VR"))
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, null))
    }

    @Test
    fun `non-youtube streams keep ffmpeg defaults`() {
        assertFalse(shouldUseBoundedHttpRequests("https://provider.example/live.ts", null, null))
        assertFalse(shouldUseBoundedHttpRequests(null, null, null))
    }
}
