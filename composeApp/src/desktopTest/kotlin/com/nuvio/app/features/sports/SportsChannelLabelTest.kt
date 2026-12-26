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
        assertEquals("DE: SKY SPORT", sportsChannelLabel("\uD83D\uDCFA DE: SKY SPORT HD"))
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
        val channels = listOf("Man City vs Everton", "Sunderland vs Man Utd", "Sky Sports Premier League", "Everton vs Sunderland", "Kids TV", "DE: SKY REPLAY HD")
            .mapIndexed { i, name -> LiveChannel("s:$i", "s", "List", name, null, null, null, "UK", i, "http://x/$i", emptyMap(), null, null) }
        assertEquals(listOf("Everton vs Sunderland", "Sky Sports Premier League"), matchSportsChannels(event, channels).map { it.name })
    }

    @Test
    fun germanChannelsComeFirst() {
        fun channel(i: Int, name: String, group: String = "Sports") =
            LiveChannel("s:$i", "s", "List", name, null, null, null, group, i, "http://x/$i", emptyMap(), null, null)
        val list = listOf(
            channel(0, "UK| SKY SPORTS PREMIER LEAGUE SD"), channel(1, "(FHD) : TNT SPORT 2"), channel(2, "Something"),
            channel(3, "DE| SKY SPORT PREMIER LEAGUE"), channel(4, "Sky Sport 3 HD", "GERMANY SPORT"), channel(5, "FR: Canal 1"),
        )
        val sections = SportsLanguage.sections(list)
        assertEquals(listOf(SportsLanguage.GERMAN, SportsLanguage.ENGLISH, SportsLanguage.FRENCH, SportsLanguage.OTHER), sections.map { it.first })
        assertEquals(listOf("s:3", "s:4"), sections[0].second.map { it.key })
        assertEquals(listOf("s:0", "s:1"), sections[1].second.map { it.key })
    }
}
