package com.nuvio.tv.ui.components

import org.junit.Test
import org.junit.Assert.assertEquals

class PosterServicesTest {
    private val answer = """{"results":{"AT":{"flatrate":[{"logo_path":"/b.jpg","display_priority":9},{"logo_path":"/a.jpg","display_priority":2}],"buy":[{"logo_path":"/c.jpg","display_priority":0}]},"US":{"buy":[{"logo_path":"/c.jpg"}]}}}"""

    @Test
    fun onlyWhatASubscriptionIncludes() {
        assertEquals("/a.jpg", PosterServices.read(answer, "AT"))
        assertEquals("", PosterServices.read(answer, "US"))
        assertEquals("", PosterServices.read(answer, "DE"))
        assertEquals("", PosterServices.read("not json", "AT"))
        assertEquals("", PosterServices.read(answer.replace("/a.jpg", "//evil.example/a"), "AT"))
    }
}
