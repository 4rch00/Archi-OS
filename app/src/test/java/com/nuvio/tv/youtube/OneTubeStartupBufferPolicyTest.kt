package com.nuvio.tv.youtube

import org.junit.Assert.assertEquals
import org.junit.Test

class OneTubeStartupBufferPolicyTest {
    @Test fun `caps only values above the normal player startup threshold`() {
        assertEquals(2_500, OneTubeStartupBufferPolicy.initialBufferMs(5_000))
        assertEquals(2_000, OneTubeStartupBufferPolicy.initialBufferMs(2_000))
    }

    @Test fun `keeps configured values in a safe positive range`() {
        assertEquals(1, OneTubeStartupBufferPolicy.initialBufferMs(0))
        assertEquals(1, OneTubeStartupBufferPolicy.initialBufferMs(-10))
    }

    @Test fun `caps the steady-state buffer window and byte target`() {
        assertEquals(20_000, OneTubeStartupBufferPolicy.maxBufferMs(50_000))
        assertEquals(15_000, OneTubeStartupBufferPolicy.maxBufferMs(15_000))
        assertEquals(1, OneTubeStartupBufferPolicy.maxBufferMs(0))
        assertEquals(
            OneTubeStartupBufferPolicy.MAX_TARGET_BUFFER_BYTES.toLong(),
            OneTubeStartupBufferPolicy.targetBufferBytes(200L * 1024 * 1024)
        )
        assertEquals(1_000_000L, OneTubeStartupBufferPolicy.targetBufferBytes(1_000_000L))
        assertEquals(1L, OneTubeStartupBufferPolicy.targetBufferBytes(0L))
    }
}
