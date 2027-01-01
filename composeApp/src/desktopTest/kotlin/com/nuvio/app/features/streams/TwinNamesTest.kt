package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

class TwinNamesTest {
    @Test
    fun twoAddonsWithOneNameAreToldApartTheSameWayEverywhere() {
        val b = "https://b.example/manifest.json" to "AIOStreams"
        val a = "https://A.example/x/manifest.json" to "AIOStreams"
        val c = "https://c.example/manifest.json" to "Torrentio"
        val expected = mapOf(a.first to "AIOStreams", b.first to "AIOStreams (2)")
        assertEquals(expected, twinNames(listOf(b, a, c)))
        assertEquals(expected, twinNames(listOf(c, a, b)))
    }
}
