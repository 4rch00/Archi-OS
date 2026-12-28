package com.nuvio.app.features.sports

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StallWatchTest {
    @Test
    fun oneShortHiccupChangesNothing() {
        val watch = StallWatch()
        assertFalse(watch.note(true, 0))
        assertFalse(watch.note(true, 4_000))
        assertFalse(watch.note(false, 7_000))
        assertFalse(watch.note(true, 40_000))
    }

    @Test
    fun aLongStandstillOrThreeInAMinuteAreEnough() {
        val long = StallWatch()
        assertFalse(long.note(true, 0))
        assertTrue(long.note(true, 5_000))

        val often = StallWatch()
        for (at in listOf(0L, 20_000L)) {
            assertFalse(often.note(true, at))
            assertFalse(often.note(false, at + 2_000))
        }
        assertTrue(often.note(true, 45_000))
    }

    @Test
    fun oldHiccupsAreForgotten() {
        val watch = StallWatch()
        for (minute in 0..5) {
            assertFalse(watch.note(true, minute * 91_000L))
            assertFalse(watch.note(false, minute * 91_000L + 1_000))
        }
    }

    @Test
    fun afterThreeHopsItStaysCalm() {
        for (at in listOf(0L, 20_000L, 40_000L)) StallWatch.left(at)
        val watch = StallWatch()
        assertFalse(watch.note(true, 50_000))
        assertFalse(watch.note(true, 60_000))
        assertTrue(watch.note(true, 70_000))
        StallWatch.calm()
    }
}
