package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamFactsTest {
    @Test
    fun qualityAndSizeAreReadAsSourcesWriteThem() {
        assertEquals("4K", pictureQuality("Film.2160p.HDR.mkv"))
        assertEquals("1080p", pictureQuality("Film 1080p WEB"))
        assertNull(pictureQuality("Episode 1080"))
        assertEquals("18,4 GB", writtenSize("HDR 18,4 GB German"))
        assertNull(writtenSize("Dolby"))
        assertEquals("user/project", sourceOrigin("https://raw.githubusercontent.com/user/project/main/manifest.json"))
        assertEquals("git.example.org", sourceOrigin("https://git.example.org/user/project/manifest.json"))
    }
}
