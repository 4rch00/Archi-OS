package com.nuvio.tv.livetv.record

import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingResumeCanonicalTest {
    private val now = 1_000_000L

    @Test
    fun `a wildly future stamp is pulled back to now`() {
        val day = 24L * 60 * 60 * 1000
        assertEquals("W,$now", RecordingResume.canonical("W,${now + day}", now))
        assertEquals("X,$now", RecordingResume.canonical("X,${now + day}", now))
        assertEquals("5000,60000,$now", RecordingResume.canonical("5000,60000,${now + day}", now))
    }

    @Test
    fun `normal, slightly future and legacy values are left alone`() {
        assertEquals("W,$now", RecordingResume.canonical("W,$now", now))
        assertEquals("5000,60000,${now + 60_000}", RecordingResume.canonical("5000,60000,${now + 60_000}", now))
        // Saved before times were kept: no stamp to rewrite.
        assertEquals("5000,60000", RecordingResume.canonical("5000,60000", now))
        assertEquals("W", RecordingResume.canonical("W", now))
    }
}
