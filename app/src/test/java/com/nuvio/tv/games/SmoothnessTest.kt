package com.nuvio.tv.games

import com.nuvio.tv.core.device.Smoothness
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothnessTest {
    @Test
    fun onlyLongStutteringCounts() {
        Smoothness.reset()
        repeat(5_000) { Smoothness.frame(it % 10 == 0) }
        repeat(500) { Smoothness.frame(true) }
        repeat(500) { Smoothness.frame(false) }
        assertFalse(Smoothness.tired.value)
        repeat(1_000) { Smoothness.frame(it % 3 == 0) }
        assertTrue(Smoothness.tired.value)
        Smoothness.reset()
    }
}
