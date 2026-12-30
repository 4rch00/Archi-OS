package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

class SameNameTest {
    @Test
    fun twoOfTheSameNameGetTheSameNumberOnEveryDevice() {
        val a = "https://a.example/x/manifest.json" to "German Providers"
        val b = "https://b.example/x/manifest.json" to "German Providers"
        val expected = mapOf(a.first to "German Providers", b.first to "German Providers 2")
        for (list in listOf(listOf(a, b), listOf(b, a))) assertEquals(expected, numbered(list, { it.second }, { it.first }).associate { (it, own) -> it.first to own })
    }
}
