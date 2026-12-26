package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class BrowserPlaceTest {
    @Test
    fun aPlaceSurvivesBeingSaved() {
        listOf(BrowserPlace.Start, BrowserPlace.Groups("pl:1"), BrowserPlace.Channels("pl1"), BrowserPlace.Channels(null))
            .forEach { assertEquals(it, BrowserPlace.restore(it.save())) }
        assertEquals<BrowserPlace>(BrowserPlace.Start, BrowserPlace.restore(""))
    }

    @Test
    fun theSizeGoesAround() {
        assertEquals(ChannelListSize.MEDIUM, ChannelListSize.of("?"))
        assertEquals(ChannelListSize.SMALL, ChannelListSize.LARGE.next())
    }
}
