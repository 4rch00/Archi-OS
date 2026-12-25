package com.nuvio.tv.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneTubeRecoveryGateTest {

    @Test
    fun `only one recovery may be in flight for a playback session`() {
        val gate = OneTubeStreamRefresh.RecoveryGate()
        assertFalse(gate.isActive())
        val first = gate.begin()
        assertNotNull(first)
        assertTrue(gate.isActive())
        assertTrue(gate.isCurrent(first!!))
        assertNull(gate.begin())

        gate.finish(first)
        assertFalse(gate.isActive())
        assertFalse(gate.isCurrent(first))
        assertNotNull(gate.begin())
    }

    @Test
    fun `invalidation rejects a late result and its finish cannot clear the next session`() {
        val gate = OneTubeStreamRefresh.RecoveryGate()
        val old = gate.begin()!!
        gate.invalidate()
        assertFalse(gate.isActive())
        assertFalse(gate.isCurrent(old))

        val next = gate.begin()!!
        assertNotNull(next)
        gate.finish(old)
        assertTrue(gate.isCurrent(next))
        assertTrue(gate.isActive())
    }
}
