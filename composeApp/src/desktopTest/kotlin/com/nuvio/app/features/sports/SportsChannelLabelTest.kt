package com.nuvio.app.features.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SportsChannelLabelTest {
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
}
