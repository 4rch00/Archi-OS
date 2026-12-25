package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideMemoryGateTest {
    private val mb = 1L shl 20
    private var used = 0L
    private var afterCleanUp = 0L
    private var cleanUps = 0
    private val reports = ArrayList<String>()
    private val gate = GuideMemoryGate(384 * mb, { used }, { cleanUps++; used = afterCleanUp }, { reports += it })

    @Test fun `plenty of room needs no clean-up`() {
        used = 200 * mb
        assertTrue(gate.roomToStart())
        assertTrue(gate.roomToContinue())
        assertEquals(0, cleanUps)
    }

    @Test fun `uncollected garbage does not skip a guide`() {
        used = 363 * mb
        afterCleanUp = 210 * mb
        assertTrue(gate.roomToStart())
        assertEquals(1, cleanUps)
        assertTrue(reports.single().contains("363 -> 210 of 384 MB"))
    }

    @Test fun `memory really in use skips the guide`() {
        used = 363 * mb
        afterCleanUp = 340 * mb
        assertFalse(gate.roomToStart())
    }

    @Test fun `reading stops only when a clean-up frees too little`() {
        used = 340 * mb
        assertTrue(gate.roomToContinue())
        assertEquals(0, cleanUps)
        used = 354 * mb
        afterCleanUp = 250 * mb
        assertTrue(gate.roomToContinue())
        used = 354 * mb
        afterCleanUp = 345 * mb
        assertFalse(gate.roomToContinue())
    }

    @Test fun `clean-ups are limited for each guide`() {
        afterCleanUp = 250 * mb
        repeat(GuideMemoryGate.MAX_CLEAN_UPS) {
            used = 360 * mb
            assertTrue(gate.roomToContinue())
        }
        used = 360 * mb
        assertFalse(gate.roomToContinue())
        assertEquals(GuideMemoryGate.MAX_CLEAN_UPS, cleanUps)
    }
}
