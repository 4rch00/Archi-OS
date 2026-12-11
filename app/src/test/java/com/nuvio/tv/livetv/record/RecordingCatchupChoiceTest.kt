package com.nuvio.tv.livetv.record

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingCatchupChoiceTest {
    @Test
    fun `catch-up available and setting on uses catch-up`() {
        assertTrue(recordingUseCatchup(canCatchup = true, recordFromCatchup = true, programEnded = false))
        assertTrue(recordingUseCatchup(canCatchup = true, recordFromCatchup = true, programEnded = true))
    }

    @Test
    fun `setting off records future and current shows live`() {
        assertFalse(recordingUseCatchup(canCatchup = true, recordFromCatchup = false, programEnded = false))
    }

    @Test
    fun `already-aired shows still save from catch-up when the setting is off`() {
        assertTrue(recordingUseCatchup(canCatchup = true, recordFromCatchup = false, programEnded = true))
    }

    @Test
    fun `no catch-up offered always records live`() {
        assertFalse(recordingUseCatchup(canCatchup = false, recordFromCatchup = true, programEnded = false))
        assertFalse(recordingUseCatchup(canCatchup = false, recordFromCatchup = false, programEnded = true))
    }
}
