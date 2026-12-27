package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class SosPlanTest {
    private fun channel(key: String, source: String, name: String) =
        LiveChannel(key, source, source, name, null, name, null, "Sport", 1, "https://example.test/$key", emptyMap(), null, null)

    @Test
    fun sameStationFromAnotherSourceFirstThenTheSameProgramme() {
        val playing = channel("a", "one", "DE| SKY SPORT NEWS FHD")
        val all = listOf(playing, channel("b", "one", "DE| SKY SPORT NEWS HD"), channel("c", "two", "Sky Sport News (Backup)"), channel("d", "two", "Sky Sport 1 HD"), channel("e", "two", "Arena"), channel("f", "two", "RTL"))
        val guide = mapOf("a" to listOf(EpgProgram(0, 100, "Red Town - Blue City")), "e" to listOf(EpgProgram(0, 100, "Red Town - Blue City")), "f" to listOf(EpgProgram(0, 100, "News")))
        assertEquals(listOf("c", "b", "e"), SosPlan.of(playing, all, guide, now = 50).map { it.key })
    }
}
