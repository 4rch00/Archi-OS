package com.nuvio.app.features.games

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Only the PC changes the sound of its voices itself. */
class VoiceSoundTest {
    @Test
    fun theVoiceGetsHigherAndShorter() {
        // A tone of 200 Hz gets as much higher and shorter as it says.
        val rate = 22_050
        val tone = FloatArray(rate * 2) { kotlin.math.sin(2 * Math.PI * 200 * it / rate).toFloat() * 0.5f }
        val out = VoiceSound.change(tone, rate, 1.25f, 1.3f, VoiceColor.NONE)
        assertEquals(2 / 1.3, out.size.toDouble() / rate, 0.12)
        val middle = out.copyOfRange(out.size / 4, out.size * 3 / 4)
        val ups = middle.indices.drop(1).count { middle[it - 1] < 0 && middle[it] >= 0 }
        assertEquals(250.0, ups * rate.toDouble() / middle.size, 8.0)
        VoiceColor.entries.forEach { c -> assertTrue(VoiceSound.change(tone, rate, 0.9f, 0.8f, c).all { it.isFinite() && kotlin.math.abs(it) <= 1f }, c.name) }
    }
}
