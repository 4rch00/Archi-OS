package com.nuvio.tv.core.player

import android.app.Application
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Constructs the real load controls for every branch shape (stock, perf-helper
 * enabled/disabled, custom buffer engine) with the OneTube cap on and off.
 * The 5.6 crash (`maxBufferMs cannot be less than minBufferMs`) came from passing
 * Media3's 50s stock minimum under a 20s cap straight into the builder; each case
 * here would have thrown against that code.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class LoadControlPolicyTest {

    private fun allocator() = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE, 64)

    @Test
    fun `stock branch with OneTube cap builds instead of throwing`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            maxBufferMs = DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            bufferForPlaybackMs = DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
            bufferForPlaybackAfterRebufferMs = DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            targetBufferBytes = 24L * 1024 * 1024,
            capMaxMs = 20_000,
            capTargetBytes = 24L * 1024 * 1024,
        )
        assertEquals(20_000, resolved.maxBufferMs)
        assertEquals(20_000, resolved.minBufferMs)
        assertNotNull(LoadControlPolicy.buildDefaultControl(resolved, backBufferMs = 1_500))
    }

    @Test
    fun `perf helper disabled branch with cap builds`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            maxBufferMs = DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            bufferForPlaybackMs = DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
            bufferForPlaybackAfterRebufferMs = 5_000,
            targetBufferBytes = 24L * 1024 * 1024,
            capMaxMs = 20_000,
            capTargetBytes = 24L * 1024 * 1024,
        )
        assertNotNull(LoadControlPolicy.buildDefaultControl(resolved, backBufferMs = 0))
    }

    @Test
    fun `perf helper enabled branch with cap builds the bitrate-aware control`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = 15_000,
            maxBufferMs = 45_000,
            bufferForPlaybackMs = 2_500,
            bufferForPlaybackAfterRebufferMs = 5_000,
            targetBufferBytes = 200L * 1024 * 1024,
            capMaxMs = 20_000,
            capTargetBytes = 24L * 1024 * 1024,
        )
        assertEquals(15_000, resolved.minBufferMs)
        assertEquals(20_000, resolved.maxBufferMs)
        assertEquals(24L * 1024 * 1024, resolved.targetBufferBytes)
        assertNotNull(
            LoadControlPolicy.buildBitrateAwareControl(
                resolved, backBufferMs = 1_500,
                prioritizeTimeOverSizeThresholds = false, allocator = allocator()
            )
        )
    }

    @Test
    fun `custom branch with cap clamps playback and rebuffer into the window`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = 30_000,
            maxBufferMs = 60_000,
            bufferForPlaybackMs = 60_000,
            bufferForPlaybackAfterRebufferMs = 60_000,
            targetBufferBytes = 200L * 1024 * 1024,
            capMaxMs = 20_000,
            capTargetBytes = 24L * 1024 * 1024,
        )
        assertEquals(20_000, resolved.maxBufferMs)
        assertEquals(20_000, resolved.bufferForPlaybackMs)
        assertEquals(20_000, resolved.bufferForPlaybackAfterRebufferMs)
        assertNotNull(
            LoadControlPolicy.buildBitrateAwareControl(
                resolved, backBufferMs = 3_000,
                prioritizeTimeOverSizeThresholds = true, allocator = allocator()
            )
        )
    }

    @Test
    fun `uncapped user settings with min above max raise the max instead`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = 60_000,
            maxBufferMs = 30_000,
            bufferForPlaybackMs = 2_500,
            bufferForPlaybackAfterRebufferMs = 5_000,
            targetBufferBytes = 200L * 1024 * 1024,
        )
        assertEquals(60_000, resolved.minBufferMs)
        assertEquals(60_000, resolved.maxBufferMs)
        assertNotNull(
            LoadControlPolicy.buildBitrateAwareControl(
                resolved, backBufferMs = 1_500,
                prioritizeTimeOverSizeThresholds = true, allocator = allocator()
            )
        )
        assertNotNull(LoadControlPolicy.buildDefaultControl(resolved, backBufferMs = 1_500))
    }

    @Test
    fun `uncapped defaults pass through unchanged`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            maxBufferMs = DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            bufferForPlaybackMs = DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
            bufferForPlaybackAfterRebufferMs = DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            targetBufferBytes = 100L * 1024 * 1024,
        )
        assertEquals(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, resolved.minBufferMs)
        assertEquals(DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, resolved.maxBufferMs)
        assertNotNull(LoadControlPolicy.buildDefaultControl(resolved, backBufferMs = 0))
    }

    @Test
    fun `playback above the minimum clamps to the minimum when capped`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            maxBufferMs = DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            bufferForPlaybackMs = 45_000,
            bufferForPlaybackAfterRebufferMs = 45_000,
            targetBufferBytes = 24L * 1024 * 1024,
            capMaxMs = 20_000,
            capTargetBytes = 24L * 1024 * 1024,
        )
        assertEquals(20_000, resolved.minBufferMs)
        assertEquals(20_000, resolved.bufferForPlaybackMs)
        assertEquals(20_000, resolved.bufferForPlaybackAfterRebufferMs)
        assertNotNull(LoadControlPolicy.buildDefaultControl(resolved, backBufferMs = 1_500))
    }

    @Test
    fun `playback above a small uncapped minimum clamps to the minimum`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = 2_000,
            maxBufferMs = 60_000,
            bufferForPlaybackMs = 30_000,
            bufferForPlaybackAfterRebufferMs = 30_000,
            targetBufferBytes = 100L * 1024 * 1024,
        )
        assertEquals(2_000, resolved.bufferForPlaybackMs)
        assertEquals(2_000, resolved.bufferForPlaybackAfterRebufferMs)
        assertNotNull(
            LoadControlPolicy.buildBitrateAwareControl(
                resolved, backBufferMs = 1_500,
                prioritizeTimeOverSizeThresholds = true, allocator = allocator()
            )
        )
    }

    @Test
    fun `zero and negative inputs still produce a constructible control`() {
        val resolved = LoadControlPolicy.resolve(
            minBufferMs = -5,
            maxBufferMs = -10,
            bufferForPlaybackMs = -1,
            bufferForPlaybackAfterRebufferMs = -1,
            targetBufferBytes = -100,
        )
        assertEquals(0, resolved.minBufferMs)
        assertEquals(0, resolved.maxBufferMs)
        assertEquals(-1L, resolved.targetBufferBytes)
        assertNotNull(LoadControlPolicy.buildDefaultControl(resolved, backBufferMs = 0))
    }
}
