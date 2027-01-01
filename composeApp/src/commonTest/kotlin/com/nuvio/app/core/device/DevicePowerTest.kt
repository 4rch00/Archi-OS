package com.nuvio.app.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DevicePowerTest {
    @Test
    fun theDeviceIsLookedAtAndTakesBackOneStepWhenItStutters() {
        assertEquals(DevicePower.Level.WEAK, DevicePower.rate(1_900, 8, false))
        assertEquals(DevicePower.Level.WEAK, DevicePower.rate(8_000, 8, true))
        assertEquals(DevicePower.Level.MIDDLE, DevicePower.rate(3_800, 8, false))
        assertEquals(DevicePower.Level.STRONG, DevicePower.rate(11_500, 9, false))
        // Nothing known: nobody is held back for it.
        assertEquals(DevicePower.Level.STRONG, DevicePower.rate(0, 0, false))

        var note = ""
        DevicePower.start(11_500, 9, version = "1") { note = it }
        repeat(4_000) { DevicePower.drew(late = it % 20 == 0) }
        assertEquals(DevicePower.Level.STRONG, DevicePower.level, "a little is normal")
        repeat(400) { DevicePower.drew(late = it % 3 == 0) }
        assertEquals(DevicePower.Level.MIDDLE, DevicePower.level)
        assertTrue(DevicePower.trailers)
        assertFalse(DevicePower.shine)
        DevicePower.memoryIsShort()
        DevicePower.memoryIsShort()
        assertEquals(DevicePower.Level.WEAK, DevicePower.level)
        // It is remembered, until the next version.
        DevicePower.start(11_500, 9, version = "1", saved = note)
        assertEquals(DevicePower.Level.WEAK, DevicePower.level)
        DevicePower.start(11_500, 9, version = "2", saved = note)
        assertEquals(DevicePower.Level.STRONG, DevicePower.level)
    }
}
