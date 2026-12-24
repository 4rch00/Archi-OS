package com.nuvio.app.music

import kotlin.math.sqrt

/**
 * The musical key of a song: the tonic as a pitch class (0 is C, 1 is C sharp, up to 11 for B), major
 * or minor, and how well the song's pitches fit that key (a correlation, 0..1).
 */
data class MusicKey(
    val tonic: Int,
    val minor: Boolean,
    val strength: Float,
) {
    /** the number on the Camelot wheel, 1..12; a key and its relative major or minor share it */
    val camelotNumber: Int
        get() {
            // the major key that shares this key's notes: the relative major of a minor key is three semitones up
            val majorTonic = if (minor) (tonic + 3) % 12 else tonic
            return (majorTonic * 7 + 7) % 12 + 1
        }

    /** the Camelot code, for example 8B for C major and 8A for A minor */
    val camelotCode: String
        get() = "$camelotNumber${if (minor) 'A' else 'B'}"

    /**
     * Whether a blend between songs in this key and [other] sounds natural: the same key, the
     * relative major or minor, or a neighbor one step round the Camelot wheel (a fifth up or down).
     */
    fun isCompatibleWith(other: MusicKey): Boolean {
        if (camelotNumber == other.camelotNumber) return true
        if (minor != other.minor) return false
        val gap = Math.floorMod(camelotNumber - other.camelotNumber, 12)
        return gap == 1 || gap == 11
    }
}

/**
 * Whether two songs' keys allow a blend. When either key is unknown there is nothing to hold
 * against the pair, so it counts as compatible and the tempo alone decides.
 */
fun musicKeysCompatible(first: MusicKey?, second: MusicKey?): Boolean =
    first == null || second == null || first.isCompatibleWith(second)

/** Estimates a key from a 12-bin pitch class profile with the Krumhansl-Schmuckler key profiles. */
object MusicKeyEstimator {
    /** the probe-tone ratings for a major key, index 0 being the tonic */
    private val MajorProfile = floatArrayOf(
        6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f,
    )

    /** the probe-tone ratings for a minor key, index 0 being the tonic */
    private val MinorProfile = floatArrayOf(
        6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f,
    )

    /** a best fit weaker than this is not a key: the song is atonal, noisy or too sparse to say */
    const val MinStrength = 0.5f

    /**
     * The key whose profile the [chroma] (energy per pitch class, C first) correlates with best, or
     * null when the profile is flat or no key fits well enough.
     */
    fun estimate(chroma: FloatArray): MusicKey? {
        if (chroma.size != 12) return null
        val mean = chroma.sum() / 12f
        var spread = 0f
        for (value in chroma) spread += (value - mean) * (value - mean)
        // a flat profile (silence, or noise) has no key, and would divide by zero below
        if (!(spread > 1e-12f)) return null
        val centered = FloatArray(12) { chroma[it] - mean }

        var best: MusicKey? = null
        for (minor in booleanArrayOf(false, true)) {
            val profile = centeredProfile(if (minor) MinorProfile else MajorProfile)
            val profileSpread = sumOfSquares(profile)
            for (tonic in 0 until 12) {
                var dot = 0f
                for (pitchClass in 0 until 12) dot += centered[pitchClass] * profile[Math.floorMod(pitchClass - tonic, 12)]
                val correlation = dot / sqrt(spread * profileSpread)
                if (best == null || correlation > best.strength) best = MusicKey(tonic, minor, correlation)
            }
        }
        return best?.takeIf { it.strength >= MinStrength }?.let { it.copy(strength = it.strength.coerceAtMost(1f)) }
    }

    private fun centeredProfile(profile: FloatArray): FloatArray {
        val mean = profile.sum() / profile.size
        return FloatArray(profile.size) { profile[it] - mean }
    }

    private fun sumOfSquares(values: FloatArray): Float {
        var sum = 0f
        for (value in values) sum += value * value
        return sum
    }
}
