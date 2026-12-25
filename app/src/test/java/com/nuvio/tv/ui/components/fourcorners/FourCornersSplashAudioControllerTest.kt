package com.nuvio.tv.ui.components.fourcorners

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FourCornersSplashAudioControllerTest {
    private class FakeEngine : FourCornersAudioEngine {
        val calls = mutableListOf<String>()
        val volumes = mutableListOf<Pair<Float, Float>>()
        var seekPosition: Int? = null
        var prepareCount = 0
        var startCount = 0
        var stopCount = 0
        var releaseCount = 0
        var onPrepared: (() -> Unit)? = null
        var onCompleted: (() -> Unit)? = null
        var onError: (() -> Unit)? = null
        var throwOnPrepare = false

        override fun setVolume(left: Float, right: Float) {
            volumes += left to right
            calls += "volume($left,$right)"
        }

        override fun prepareAsync(onPrepared: () -> Unit, onCompleted: () -> Unit, onError: () -> Unit) {
            prepareCount++
            calls += "prepare"
            if (throwOnPrepare) error("prepare failure")
            this.onPrepared = onPrepared
            this.onCompleted = onCompleted
            this.onError = onError
        }

        override fun seekTo(positionMs: Int) {
            seekPosition = positionMs
            calls += "seek($positionMs)"
        }

        override fun start() {
            startCount++
            calls += "start"
        }

        override fun stop() {
            stopCount++
            calls += "stop"
        }

        override fun release() {
            releaseCount++
            calls += "release"
        }
    }

    private fun controller(
        engine: FakeEngine,
        clockMs: () -> Long,
        allowed: Boolean = true,
        volume: Float = 0.7f,
        muted: Boolean = false,
        otherAudio: Boolean = false,
        factoryCalls: IntArray? = null,
        maxLateMs: Long = 1_500L
    ) = FourCornersSplashAudioController(
        engineFactory = {
            if (factoryCalls != null) factoryCalls[0]++
            engine
        },
        clockNanos = { clockMs() * 1_000_000L },
        soundAllowed = { allowed },
        appVolume = { volume },
        systemMuted = { muted },
        otherAudioActive = { otherAudio },
        maxLateSyncMs = maxLateMs
    )

    @Test
    fun `default silent when app sound is not consented and one-shot stays consumed`() {
        val engine = FakeEngine()
        val factoryCalls = intArrayOf(0)
        val c = controller(engine, clockMs = { 1_000L }, allowed = false, factoryCalls = factoryCalls)
        c.startOnce(1_000_000_000L)
        c.startOnce(1_000_000_000L)
        assertEquals(0, factoryCalls[0])
        assertEquals(0, engine.prepareCount)
        assertTrue(engine.calls.isEmpty())
    }

    @Test
    fun `muted device zero volume and existing other audio skip without preparing`() {
        val mutedEngine = FakeEngine()
        controller(mutedEngine, clockMs = { 1_000L }, muted = true).startOnce(1_000_000_000L)
        assertEquals(0, mutedEngine.prepareCount)
        assertTrue(mutedEngine.calls.isEmpty())

        val zeroEngine = FakeEngine()
        controller(zeroEngine, clockMs = { 1_000L }, volume = 0f).startOnce(1_000_000_000L)
        assertEquals(0, zeroEngine.prepareCount)
        assertTrue(zeroEngine.calls.isEmpty())

        val otherEngine = FakeEngine()
        controller(otherEngine, clockMs = { 1_000L }, otherAudio = true).startOnce(1_000_000_000L)
        assertEquals(0, otherEngine.prepareCount)
        assertTrue(otherEngine.calls.isEmpty())
    }

    @Test
    fun `prepared audio seeks to the synchronized visual position and starts once`() {
        val engine = FakeEngine()
        var clockMs = 1_120L
        val c = controller(engine, clockMs = { clockMs }, volume = 0.7f)
        c.startOnce(1_000_000_000L)
        assertEquals(1, engine.prepareCount)
        assertEquals(listOf(0.7f to 0.7f), engine.volumes)

        engine.calls.clear()
        engine.onPrepared?.invoke()
        assertEquals(120, engine.seekPosition)
        assertEquals(1, engine.startCount)
        assertTrue(engine.calls.contains("seek(120)"))
        assertTrue(engine.calls.contains("start"))
        assertEquals(1, engine.prepareCount)

        // Requesting playback again is ignored (one-shot).
        c.startOnce(1_000_000_000L)
        assertEquals(1, engine.startCount)
        assertEquals(1, engine.prepareCount)

        // Completion releases resources once.
        engine.onCompleted?.invoke()
        assertEquals(1, engine.releaseCount)
        engine.onCompleted?.invoke()
        assertEquals(1, engine.releaseCount)
    }

    @Test
    fun `small preparation delay starts immediately without seeking`() {
        val engine = FakeEngine()
        var clockMs = 1_020L
        val c = controller(engine, clockMs = { clockMs })
        c.startOnce(1_000_000_000L)
        engine.onPrepared?.invoke()
        assertEquals(null, engine.seekPosition)
        assertEquals(1, engine.startCount)
    }

    @Test
    fun `late cue is skipped rather than restarted and resources are released`() {
        val engine = FakeEngine()
        var clockMs = 3_000L
        val c = controller(engine, clockMs = { clockMs })
        c.startOnce(1_000_000_000L)
        engine.onPrepared?.invoke()
        assertEquals(0, engine.startCount)
        assertEquals(null, engine.seekPosition)
        assertEquals(1, engine.releaseCount)
        // Even if the visual clock passes, no retry occurs.
        c.startOnce(1_000_000_000L)
        assertEquals(0, engine.startCount)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun `prepare error releases and never starts`() {
        val engine = FakeEngine().apply { throwOnPrepare = true }
        val c = controller(engine, clockMs = { 0L })
        c.startOnce(1_000_000_000L)
        assertEquals(1, engine.releaseCount)
        engine.onPrepared?.invoke()
        assertEquals(0, engine.startCount)
    }

    @Test
    fun `cancel while preparing prevents a later prepared callback from starting`() {
        val engine = FakeEngine()
        val c = controller(engine, clockMs = { 0L })
        c.startOnce(1_000_000_000L)
        c.cancel()
        assertEquals(0, engine.startCount)
        assertEquals(1, engine.releaseCount)
        engine.onPrepared?.invoke()
        assertEquals(0, engine.startCount)
        assertEquals(1, engine.releaseCount)
    }

    @Test
    fun `early dismissal fades sound out then stops and releases`() = runTest {
        val engine = FakeEngine()
        val c = controller(engine, clockMs = { 0L }, volume = 0.8f)
        c.startOnce(1_000_000_000L)
        engine.onPrepared?.invoke()
        assertEquals(1, engine.startCount)
        engine.volumes.clear()
        c.fadeOutAndCancel(120L)
        assertEquals(4, engine.volumes.size)
        assertEquals(0.6f, engine.volumes.first().first, 1e-4f)
        assertEquals(0f, engine.volumes.last().first, 1e-4f)
        assertEquals(1, engine.stopCount)
        assertEquals(1, engine.releaseCount)
        // No late callback or second dismissal can restart the cue.
        engine.onPrepared?.invoke()
        c.fadeOutAndCancel(120L)
        assertEquals(1, engine.startCount)
        assertEquals(1, engine.releaseCount)
    }

    @Test
    fun `cancel while already playing stops and releases immediately`() {
        val engine = FakeEngine()
        val c = controller(engine, clockMs = { 0L })
        c.startOnce(1_000_000_000L)
        engine.onPrepared?.invoke()
        c.cancel()
        c.cancel()
        assertEquals(1, engine.stopCount)
        assertEquals(1, engine.releaseCount)
    }
}
