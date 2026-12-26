package com.nuvio.app.features.sports

import com.nuvio.app.features.iptv.LiveChannel
import java.nio.file.Files
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SportsChannelLabelTest {
    @BeforeTest
    fun setUp() {
        System.setProperty("nuvio.iptv.storageDir", Files.createTempDirectory("sports-label").toString())
    }

    @Test
    fun theQualityLeavesTheName() {
        assertEquals("TNT SPORT 2", sportsChannelLabel("(FHD) : TNT SPORT 2"))
        assertEquals("UK| SPORTS ONE", sportsChannelLabel("UK| SPORTS ONE SD"))
        assertEquals("HD", sportsChannelLabel("HD"))
    }

    @Test
    fun aProgrammeThatOnlyRepeatsTheNameIsLeftOut() {
        assertNull(sportsProgramLine("(FHD) : TNT SPORT 2", "(FHD) : TNT SPORT 2"))
        assertNull(sportsProgramLine("UK| SPORTS ONE SD", "UK| Sports One"))
        assertEquals("Red v Blue", sportsProgramLine("Sports One", "Red v Blue"))
    }

    @Test
    fun channelsOfOtherGamesAreNotOffered() {
        val event = SportsEvent("e", title = "Everton v Sunderland", leagueName = "English Premier League", homeTeam = "Everton", awayTeam = "Sunderland")
        val channels = listOf("Man City vs Everton", "Sunderland vs Man Utd", "Sky Sports Premier League", "Everton vs Sunderland", "Kids TV")
            .mapIndexed { i, name -> LiveChannel("s:$i", "s", "List", name, null, null, null, "UK", i, "http://x/$i", emptyMap(), null, null) }
        assertEquals(listOf("Everton vs Sunderland", "Sky Sports Premier League"), matchSportsChannels(event, channels).map { it.name })
    }
}
