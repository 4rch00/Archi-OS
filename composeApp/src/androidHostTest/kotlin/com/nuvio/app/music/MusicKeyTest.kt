package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class MusicKeyTest {

    // the pitch class profile of a key's own notes, as listeners hear them (the Krumhansl-Kessler ratings)
    private val major = floatArrayOf(6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f)
    private val minor = floatArrayOf(6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f)

    /** a chroma vector for a song in the key [tonic], with [wobble] of deterministic disturbance on each pitch class */
    private fun chroma(tonic: Int, isMinor: Boolean, wobble: Float = 0f): FloatArray {
        val profile = if (isMinor) minor else major
        return FloatArray(12) { pitchClass ->
            profile[Math.floorMod(pitchClass - tonic, 12)] + wobble * sin(pitchClass * 1.7f + tonic)
        }
    }

    // ---- estimator ----

    @Test
    fun everyMajorKeyIsRecognizedFromItsOwnProfile() {
        for (tonic in 0 until 12) {
            val key = MusicKeyEstimator.estimate(chroma(tonic, isMinor = false))
            assertNotNull("major $tonic", key)
            assertEquals(tonic, key!!.tonic)
            assertFalse(key.minor)
            assertEquals(1f, key.strength, 0.001f)
        }
    }

    @Test
    fun everyMinorKeyIsRecognizedFromItsOwnProfile() {
        for (tonic in 0 until 12) {
            val key = MusicKeyEstimator.estimate(chroma(tonic, isMinor = true))
            assertNotNull("minor $tonic", key)
            assertEquals(tonic, key!!.tonic)
            assertTrue(key.minor)
        }
    }

    @Test
    fun aLoudnessScaleOrOffsetDoesNotChangeTheKey() {
        val base = chroma(tonic = 7, isMinor = false)
        val louder = FloatArray(12) { base[it] * 40f + 3f }
        val key = MusicKeyEstimator.estimate(louder)
        assertEquals(7, key!!.tonic)
        assertFalse(key.minor)
    }

    @Test
    fun aKeyIsStillFoundThroughModerateNoise() {
        val gMajor = MusicKeyEstimator.estimate(chroma(tonic = 7, isMinor = false, wobble = 0.5f))
        assertEquals(7, gMajor!!.tonic)
        assertFalse(gMajor.minor)
        val aMinor = MusicKeyEstimator.estimate(chroma(tonic = 9, isMinor = true, wobble = 0.5f))
        assertEquals(9, aMinor!!.tonic)
        assertTrue(aMinor.minor)
    }

    @Test
    fun aFlatOrEmptyProfileHasNoKey() {
        assertNull(MusicKeyEstimator.estimate(FloatArray(12)))
        assertNull(MusicKeyEstimator.estimate(FloatArray(12) { 2.5f }))
    }

    @Test
    fun aProfileWithNoKeyShapeHasNoKey() {
        // a whole-tone scale is symmetric: every tonic fits it equally badly, so no key is named
        val wholeTone = FloatArray(12) { if (it % 2 == 0) 1f else 0f }
        assertNull(MusicKeyEstimator.estimate(wholeTone))
    }

    @Test
    fun aProfileOfTheWrongSizeHasNoKey() {
        assertNull(MusicKeyEstimator.estimate(FloatArray(11) { it.toFloat() }))
    }

    // ---- Camelot wheel ----

    @Test
    fun camelotCodesMatchTheWheel() {
        assertEquals("8B", MusicKey(0, minor = false, strength = 1f).camelotCode)
        assertEquals("8A", MusicKey(9, minor = true, strength = 1f).camelotCode)
        assertEquals("9B", MusicKey(7, minor = false, strength = 1f).camelotCode)
        assertEquals("9A", MusicKey(4, minor = true, strength = 1f).camelotCode)
        assertEquals("7B", MusicKey(5, minor = false, strength = 1f).camelotCode)
        assertEquals("7A", MusicKey(2, minor = true, strength = 1f).camelotCode)
        assertEquals("1B", MusicKey(11, minor = false, strength = 1f).camelotCode)
        assertEquals("12B", MusicKey(4, minor = false, strength = 1f).camelotCode)
        assertEquals("5A", MusicKey(0, minor = true, strength = 1f).camelotCode)
    }

    // ---- compatibility ----

    private fun key(tonic: Int, isMinor: Boolean) = MusicKey(tonic, isMinor, 0.8f)

    @Test
    fun theSameKeyIsCompatible() {
        assertTrue(key(0, false).isCompatibleWith(key(0, false)))
        assertTrue(key(9, true).isCompatibleWith(key(9, true)))
    }

    @Test
    fun relativeMajorAndMinorAreCompatible() {
        assertTrue(key(0, false).isCompatibleWith(key(9, true)))
        assertTrue(key(9, true).isCompatibleWith(key(0, false)))
        assertTrue(key(7, false).isCompatibleWith(key(4, true)))
    }

    @Test
    fun neighborsOnTheWheelAreCompatible() {
        // C major beside G major and F major
        assertTrue(key(0, false).isCompatibleWith(key(7, false)))
        assertTrue(key(0, false).isCompatibleWith(key(5, false)))
        // A minor beside E minor and D minor
        assertTrue(key(9, true).isCompatibleWith(key(4, true)))
        assertTrue(key(9, true).isCompatibleWith(key(2, true)))
        // the wheel closes: B major (1B) beside E major (12B)
        assertTrue(key(11, false).isCompatibleWith(key(4, false)))
        assertTrue(key(4, false).isCompatibleWith(key(11, false)))
    }

    @Test
    fun distantKeysAreNotCompatible() {
        assertFalse(key(0, false).isCompatibleWith(key(2, false)))
        assertFalse(key(0, false).isCompatibleWith(key(6, false)))
        assertFalse(key(0, false).isCompatibleWith(key(4, true)))
        assertFalse(key(9, true).isCompatibleWith(key(0, true)))
    }

    @Test
    fun aNeighborOfTheRelativeKeyIsNotCompatible() {
        // C major (8B) against E minor (9A): next to each other in number but across the letters
        assertFalse(key(0, false).isCompatibleWith(key(4, true)))
        assertFalse(key(4, true).isCompatibleWith(key(0, false)))
    }

    @Test
    fun anUnknownKeyIsNeverHeldAgainstAPair() {
        assertTrue(musicKeysCompatible(null, key(0, false)))
        assertTrue(musicKeysCompatible(key(0, false), null))
        assertTrue(musicKeysCompatible(null, null))
        assertFalse(musicKeysCompatible(key(0, false), key(6, false)))
    }
}
