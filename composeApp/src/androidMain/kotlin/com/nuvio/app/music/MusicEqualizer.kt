package com.nuvio.app.music

import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A five-band style equalizer attached to the music player's audio session.
 *
 * The device decides how many bands it has, so each preset is expressed as a curve over the
 * band centre frequencies rather than as fixed band indices. If the TV has no equalizer effect
 * the preset is still remembered, and it is applied if the effect becomes available later.
 *
 * A headphone correction from [MusicAutoEq] replaces the preset curve while it is set. Each device
 * band takes the average of the correction over the band's own frequency range, so the correction
 * is approximate: narrow peaks are smoothed to the band's width, and a correction whose boosts
 * exceed the device's band range is clipped at that range.
 *
 * Two more controls sit beside the presets:
 *  - a bypass: with the equalizer switched off neither the bands nor the preamp touch the sound;
 *  - a preamp from -12 to +12 dB. A boost is a [LoudnessEnhancer] on the same audio session; a cut
 *    is a plain volume factor the player multiplies in ([preampCutFactor]), because the enhancer
 *    only reliably raises the level. It is not ReplayGain, which has its own setting and tags.
 */
object MusicEqualizer {
    private const val TAG = "MusicEqualizer"

    private var effect: Equalizer? = null
    private var booster: LoudnessEnhancer? = null
    private var sessionId: Int = 0
    private var preset: MusicEqualizerPreset = MusicEqualizerPreset.OFF
    private var autoEqCurve: MusicAutoEqProfile? = null
    private var bypassed: Boolean = false
    private var preampDb: Int = 0

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    /** Whether this device lets the preamp raise the level; lowering it always works. */
    private val _boostAvailable = MutableStateFlow(false)
    val boostAvailable: StateFlow<Boolean> = _boostAvailable.asStateFlow()

    /** The largest boost or cut a band can make on this device, in dB. 12 until the effect is attached. */
    private val _bandRangeDb = MutableStateFlow(DefaultBandRangeDb)
    val bandRangeDb: StateFlow<Int> = _bandRangeDb.asStateFlow()

    @Synchronized
    fun attach(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if ((effect != null || booster != null) && sessionId == audioSessionId) return
        release()
        sessionId = audioSessionId
        runCatching { Equalizer(0, audioSessionId) }
            .onSuccess { equalizer ->
                effect = equalizer
                _available.value = true
                runCatching {
                    val range = equalizer.bandLevelRange
                    _bandRangeDb.value = (maxOf(abs(range[0].toInt()), abs(range[1].toInt())) / 100)
                        .coerceAtLeast(1)
                }
                apply(preset)
            }
            .onFailure { error ->
                Log.w(TAG, "Equalizer unavailable for session $audioSessionId", error)
                _available.value = false
            }
        runCatching { LoudnessEnhancer(audioSessionId) }
            .onSuccess { enhancer ->
                booster = enhancer
                _boostAvailable.value = true
                applyPreamp()
            }
            .onFailure { error ->
                Log.w(TAG, "Loudness enhancer unavailable for session $audioSessionId", error)
                _boostAvailable.value = false
            }
    }

    /** Sets the bypass and the preamp from the saved settings, before or after the effects attach. */
    @Synchronized
    fun configure(enabled: Boolean, preampDb: Int) {
        bypassed = !enabled
        this.preampDb = preampDb.coerceIn(MusicSettings.PREAMP_MIN_DB, MusicSettings.PREAMP_MAX_DB)
        apply(preset)
        applyPreamp()
    }

    /** Switches the equalizer and the preamp on or off without forgetting their settings. */
    @Synchronized
    fun setEnabled(enabled: Boolean) {
        bypassed = !enabled
        apply(preset)
        applyPreamp()
    }

    /** Sets the preamp in dB. A cut reaches the player through [preampCutFactor]; a boost is applied here. */
    @Synchronized
    fun setPreampDb(db: Int) {
        preampDb = db.coerceIn(MusicSettings.PREAMP_MIN_DB, MusicSettings.PREAMP_MAX_DB)
        applyPreamp()
    }

    private fun applyPreamp() {
        val enhancer = booster ?: return
        runCatching {
            val gain = preampBoostMillibels(preampDb, bypassed)
            if (gain > 0) {
                enhancer.setTargetGain(gain)
                enhancer.enabled = true
            } else {
                enhancer.enabled = false
            }
        }.onFailure { error ->
            Log.w(TAG, "Could not apply the preamp", error)
        }
    }

    /** Sets or clears the headphone correction. Clearing it restores the current preset. */
    @Synchronized
    internal fun setAutoEqCurve(profile: MusicAutoEqProfile?) {
        autoEqCurve = profile
        apply(preset)
    }

    @Synchronized
    fun apply(newPreset: MusicEqualizerPreset) {
        preset = newPreset
        val equalizer = effect ?: return
        val curve = autoEqCurve
        runCatching {
            if (bypassed || (newPreset == MusicEqualizerPreset.OFF && curve == null)) {
                equalizer.enabled = false
                return
            }
            equalizer.enabled = true
            val range = equalizer.bandLevelRange
            val min = range[0].toInt()
            val max = range[1].toInt()
            val bandCount = equalizer.numberOfBands.toInt()
            for (band in 0 until bandCount) {
                val centreHz = bandCentreHz(equalizer, band)
                val target: Float = if (curve != null) {
                    // Millibels. The band covers the frequencies halfway to each neighbouring band.
                    val lowHz = if (band == 0) centreHz / 2
                    else sqrt(bandCentreHz(equalizer, band - 1) * centreHz)
                    val highHz = if (band == bandCount - 1) centreHz * 2
                    else sqrt(centreHz * bandCentreHz(equalizer, band + 1))
                    (curve.averageGainDb(lowHz, highHz) * 100).toFloat()
                } else {
                    val frequencyHz = centreHz.toInt()
                    when (newPreset) {
                        MusicEqualizerPreset.FLAT -> 0f
                        MusicEqualizerPreset.BASS -> when {
                            frequencyHz < 250 -> max * 0.6f
                            frequencyHz < 500 -> max * 0.25f
                            else -> 0f
                        }
                        MusicEqualizerPreset.VOCAL -> when {
                            frequencyHz in 250..4_000 -> max * 0.4f
                            else -> 0f
                        }
                        MusicEqualizerPreset.ROCK -> when {
                            frequencyHz < 250 -> max * 0.45f
                            frequencyHz <= 2_000 -> -max * 0.15f
                            else -> max * 0.45f
                        }
                        MusicEqualizerPreset.OFF -> 0f
                    }
                }
                equalizer.setBandLevel(
                    band.toShort(),
                    target.toInt().coerceIn(min, max).toShort()
                )
            }
        }.onFailure { error ->
            Log.w(TAG, "Could not apply equalizer preset $newPreset", error)
        }
    }

    @Synchronized
    fun release() {
        runCatching { effect?.release() }
        runCatching { booster?.release() }
        effect = null
        booster = null
        sessionId = 0
        _available.value = false
        _boostAvailable.value = false
    }

    /** The band's centre frequency in Hz. The platform reports it in milliHertz. */
    private fun bandCentreHz(equalizer: Equalizer, band: Int): Double =
        equalizer.getCenterFreq(band.toShort()) / 1000.0

    private const val DefaultBandRangeDb = 12
}

/** The boost the loudness enhancer is asked for, in millibels: 0 when bypassed or when the preamp is not a boost. */
internal fun preampBoostMillibels(preampDb: Int, bypassed: Boolean): Int =
    if (bypassed || preampDb <= 0) 0 else preampDb * 100

/**
 * The volume factor (0 to 1) that makes a negative preamp, 1 for a boost, for a bypassed equalizer
 * and for direct USB output, which has to reach the DAC unchanged. This is separate from the
 * ReplayGain factor; the player multiplies the two.
 */
internal fun preampCutFactor(preampDb: Int, bypassed: Boolean, directOutput: Boolean): Float =
    if (bypassed || directOutput || preampDb >= 0) 1f else 10f.pow(preampDb / 20f).coerceIn(0f, 1f)

/** "+3", "0" or "-3": a dB figure with its sign, for labels. */
internal fun signedDb(db: Int): String = if (db > 0) "+$db" else "$db"
