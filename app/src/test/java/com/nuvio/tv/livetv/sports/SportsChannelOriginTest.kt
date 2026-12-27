package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsChannelOriginTest {
    private fun channel(name: String, group: String) = LiveChannel(name + group, "p", "Playlist", name, null, null, null, group, group, 1, "https://example.test/1")

    @Test
    fun theGroupSaysWhereAChannelIsFrom() {
        listOf("DE | SPORT", "DE SPORT", "SPORT DE", "|DE| SPORT VIP", "Germany Sports", "[DE] Sky", "DE-SPORT", "VIP DE HD").forEach { group ->
            assertEquals(group, "lang:de", SportsMatcher.channelRegionCode(channel("Sky Sport 1 HD", group)))
        }
        assertEquals("lang:de", SportsMatcher.channelRegionCode(channel("DE Sky Sport 1", "VIP")))
        assertEquals("lang:de", SportsMatcher.channelRegionCode(channel("Sky Sport Bundesliga 1", "VIP")))
        assertEquals("UK", SportsMatcher.channelRegionCode(channel("Sky Sports 1", "UK | SPORT")))
        assertEquals("UK", SportsMatcher.channelRegionCode(channel("UK: Sky Sports 1", "SPORT")))
        assertEquals(null, SportsMatcher.channelRegionCode(channel("Sports at home", "Sport it up")))
    }

    @Test
    fun aFilmChannelShowsNoSports() {
        assertFalse(SportsChannelOrigin.showsSports(channel("Max Prime", "MOVIES")))
        assertTrue(SportsChannelOrigin.showsSports(channel("ESPN", "USA")))
    }
}
