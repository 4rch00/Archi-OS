package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Test

class SportsTimeWindowsTest {
    @Test fun matchesExhaustiveScanIncludingBoundaryAndWideEventWindows() {
        val starts = listOf(3600000L, -1500L, 1800000L, 0L, 100L, 80000000L)
        val ends = listOf(3900000L, 20L, 2000000L, 1800000L, 43200000L, 85000000L)
        val index = SportsTimeWindows(starts.size, starts::get, ends::get)
        val times = starts + ends + List(55000) { it * 1703L - 2000L }
        for (time in times) {
            fun matches(i: Int) = time >= starts[i] && time < ends[i]
            assertEquals(starts.indices.filter(::matches), index.candidates(time).filter(::matches))
        }
        assertEquals(0, index.candidates(60000000L).size)
    }

    @Test fun unusuallyLongIntervalsUseFullScan() {
        val index = SportsTimeWindows(6, { Long.MIN_VALUE }, { Long.MAX_VALUE })
        assertEquals((0..5).toList(), index.candidates(0L).toList())
    }
}
