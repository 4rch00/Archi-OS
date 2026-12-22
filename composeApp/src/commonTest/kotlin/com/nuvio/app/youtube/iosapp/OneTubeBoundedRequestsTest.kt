package com.nuvio.app.youtube.iosapp

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OneTubeBoundedRequestsTest {
    private val visionOsUrl = "https://rr1---sn.googlevideo.com/videoplayback?id=o-1&c=VISIONOS&range=0-100"
    private val iosUrl = "https://rr1---sn.googlevideo.com/videoplayback?id=o-1&c=IOS"

    @Test
    fun `visionos googlevideo streams also use bounded requests`() {
        // VISIONOS throttles open-ended requests too; 10 MB ranges run at full speed.
        assertTrue(shouldUseBoundedHttpRequests(visionOsUrl, null, "VISIONOS"))
        assertTrue(shouldUseBoundedHttpRequests(visionOsUrl, visionOsUrl, null))
    }

    @Test
    fun `all onetube clients use bounded requests`() {
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, "IOS"))
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, "ANDROID_VR"))
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, "ANDROID"))
        assertTrue(shouldUseBoundedHttpRequests(iosUrl, null, null))
    }

    @Test
    fun `hls streams and non-youtube streams keep ffmpeg defaults`() {
        assertFalse(shouldUseBoundedHttpRequests("https://manifest.googlevideo.com/api/manifest/hls_variant/x", null, "HLS"))
        assertFalse(shouldUseBoundedHttpRequests("https://provider.example/live.ts", null, null))
        assertFalse(shouldUseBoundedHttpRequests(null, null, null))
    }
}
