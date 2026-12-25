package com.nuvio.tv.livetv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkPacerTest {
    private var clock = 0L
    private var rested = 0L
    private val pacer = WorkPacer(20L, 80L, { clock }, { rested += it; clock += it })

    @Test
    fun workIsSpreadOutWhilePaced() {
        repeat(200) { clock += 1; pacer.step(true) }
        // 200 ms of work, resting about 80 ms after every 20
        assertEquals(720.0, rested.toDouble(), 80.0)
    }

    @Test
    fun workIsNeverHeldUpOtherwise() {
        repeat(200) { clock += 1; pacer.step(false) }
        assertEquals(0L, rested)
    }
}
