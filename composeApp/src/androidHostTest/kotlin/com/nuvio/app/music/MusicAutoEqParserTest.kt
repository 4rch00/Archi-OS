package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicAutoEqParserTest {
    private val sample = """
        Preamp: -6.3 dB
        Filter 1: ON LSC Fc 105 Hz Gain 6.5 dB Q 0.70
        Filter 2: OFF PK Fc 125 Hz Gain -2.7 dB Q 0.55
        Filter 3: ON PK Fc 8445 Hz Gain 3.3 dB Q 1.61
        Filter 4: ON HSC Fc 10000 Hz Gain -3.1 dB Q 0.70
        Filter 5: ON LPQ Fc 50 Hz Gain 0.0 dB Q 0.70
    """.trimIndent()

    @Test
    fun readsPreampAndOnlyEnabledModelledFilters() {
        val profile = MusicAutoEqParser.parse(sample)!!

        assertEquals(-6.3, profile.preampDb, 1e-9)
        assertEquals(3, profile.filters.size)

        val lowShelf = profile.filters[0]
        assertEquals(MusicAutoEqFilterType.LOW_SHELF, lowShelf.type)
        assertEquals(105.0, lowShelf.frequencyHz, 1e-9)
        assertEquals(6.5, lowShelf.gainDb, 1e-9)
        assertEquals(0.70, lowShelf.q, 1e-9)

        assertEquals(MusicAutoEqFilterType.PEAK, profile.filters[1].type)
        assertEquals(8445.0, profile.filters[1].frequencyHz, 1e-9)
        assertEquals(MusicAutoEqFilterType.HIGH_SHELF, profile.filters[2].type)
        assertEquals(-3.1, profile.filters[2].gainDb, 1e-9)
    }

    @Test
    fun textWithoutFiltersHasNoProfile() {
        assertNull(MusicAutoEqParser.parse("Preamp: -3.0 dB\n"))
        assertNull(MusicAutoEqParser.parse(""))
    }

    @Test
    fun peakGainAtCentreIsPreampPlusFilterGain() {
        val profile = MusicAutoEqParser.parse(
            "Preamp: -3 dB\nFilter 1: ON PK Fc 1000 Hz Gain 6 dB Q 1.00"
        )!!

        assertEquals(3.0, profile.gainDbAt(1000.0), 0.01)
    }

    @Test
    fun lowShelfReachesItsGainBelowTheShelfAndNothingAbove() {
        val profile = MusicAutoEqParser.parse("Filter 1: ON LSC Fc 105 Hz Gain 6 dB Q 0.70")!!

        assertEquals(6.0, profile.gainDbAt(20.0), 0.5)
        assertEquals(0.0, profile.gainDbAt(20_000.0), 0.2)
    }

    @Test
    fun indexLinesGiveSourceRigAndDecodedFolder() {
        val entries = MusicAutoEqParser.parseIndex(
            """
            - [Sennheiser HD 600](./oratory1990/over-ear/Sennheiser%20HD%20600) by oratory1990
            - [1MORE Aero (ANC Off)](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20Off)) by HypetheSonics on GRAS RA0045
            """.trimIndent()
        )

        assertEquals(2, entries.size)
        assertEquals("Sennheiser HD 600", entries[0].name)
        assertEquals("oratory1990", entries[0].source)
        assertNull(entries[0].rig)
        assertEquals(listOf("oratory1990", "over-ear", "Sennheiser HD 600"), entries[0].folderSegments)
        assertEquals("GRAS RA0045", entries[1].rig)
        assertEquals("1MORE Aero (ANC Off)", entries[1].folderName)
    }
}
