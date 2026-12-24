package com.nuvio.app.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MusicSpeedSoundTest {
    @Test
    fun pitchFollowsTheSpeedOnlyWhenItIsNotPreserved() {
        assertEquals(1f, MusicSpeedSound(speed = 1.5f).pitch, 1e-6f)
        assertEquals(0.85f, MusicSpeedPreset.SLOWED.sound.pitch, 1e-6f)
        assertEquals(1.25f, MusicSpeedPreset.NIGHTCORE.sound.pitch, 1e-6f)
    }

    @Test
    fun anOctaveDoublesOrHalvesThePitch() {
        assertEquals(2f, MusicSpeedSound(semitones = 12).pitch, 1e-5f)
        assertEquals(0.5f, MusicSpeedSound(semitones = -12).pitch, 1e-5f)
    }

    @Test
    fun everyPresetIsRecognisedAsItself() {
        MusicSpeedPreset.entries.forEach { assertEquals(it, it.sound.preset) }
        assertNull(MusicSpeedSound(speed = 0.93f).preset)
        assertNull(MusicSpeedSound(semitones = 2).preset)
    }

    @Test
    fun savedValuesOutOfRangeAreBroughtBack() {
        val safe = MusicSpeedSound(speed = 9f, semitones = 40).safe()
        assertEquals(2f, safe.speed, 0f)
        assertEquals(12, safe.semitones)
        assertEquals(1f, MusicSpeedSound(speed = Float.NaN).safe().speed, 0f)
    }

    @Test
    fun figuresKeepTwoDecimals() {
        assertEquals("1.00×", speedFigure(1f))
        assertEquals("0.85×", speedFigure(0.85f))
        assertEquals("1.05×", speedFigure(1.05f))
        assertEquals("+3", signedSemitones(3))
        assertEquals("-3", signedSemitones(-3))
    }

    private val rate = 48_000

    private fun tone(frames: Int, channels: Int = 2): ShortArray =
        ShortArray(frames * channels) { (sin(2 * PI * 440 * (it / channels) / rate) * 12_000).toInt().toShort() }

    private fun MusicRoomProcessor.start(channels: Int = 2) {
        configure(AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    private fun MusicRoomProcessor.run(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        queueInput(input)
        val out = output
        return ShortArray(out.remaining() / 2) { out.getShort() }
    }

    private fun rms(x: ShortArray): Double = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    @Test
    fun withoutReverbTheMusicIsUntouched() {
        val room = MusicRoomProcessor { false }.apply { start() }
        val samples = tone(4_800)
        assertTrue(samples.contentEquals(room.run(samples)))
    }

    @Test
    fun reverbRingsOnAfterTheSoundAndThenDies() {
        for (channels in 1..2) {
            val room = MusicRoomProcessor { true }.apply { start(channels) }
            val played = room.run(tone(rate, channels))
            assertTrue(played.all { abs(it.toInt()) < 32_000 })
            val tail = rms(room.run(ShortArray(4_800 * channels)))
            assertTrue("tail $tail", tail > 100)
            repeat(5) { room.run(ShortArray(rate * channels)) }
            assertTrue(rms(room.run(ShortArray(4_800 * channels))) < 2.0)
        }
    }

    @Test
    fun reverbComesAndGoesWithoutAJump() {
        var on = false
        val room = MusicRoomProcessor { on }.apply { start() }
        val silenceFree = tone(4_800)
        room.run(silenceFree)
        on = true
        val first = room.run(silenceFree)
        assertTrue(abs(first[2] - silenceFree[2]) < 40)
        on = false
        repeat(4) { room.run(silenceFree) }
        assertTrue(silenceFree.contentEquals(room.run(silenceFree)))
    }

    @Test
    fun aSeekLeavesNoOldEcho() {
        val room = MusicRoomProcessor { true }.apply { start() }
        room.run(tone(rate))
        room.flush()
        assertEquals(0.0, rms(room.run(ShortArray(9_600))), 0.0)
    }
}
