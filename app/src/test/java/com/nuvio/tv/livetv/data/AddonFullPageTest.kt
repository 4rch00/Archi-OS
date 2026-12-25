package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AddonFullPageTest {
    @Test fun onlyAPageFarFromFullIsTheLast() {
        val full = AddonChannels.FullPage()
        assertEquals(false, full.isLast(200)) // nothing to compare with yet
        assertEquals(false, full.isLast(190)) // the add-on dropped a few entries of a full page
        assertEquals(true, full.isLast(40))
        assertEquals(false, full.isLast(200))
    }
}
