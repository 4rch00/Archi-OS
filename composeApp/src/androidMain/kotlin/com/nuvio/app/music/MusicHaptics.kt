package com.nuvio.app.music

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/** The small touches the Music section gives back: a different feel for each kind of action. */
internal enum class MusicHapticCue { TAP, PLAY, PAUSE, SKIP, LIKE, UNLIKE, SHEET_OPEN, TOGGLE }

/**
 * A short, gentle vibration for taps on the controls (play, pause, skip, like, opening the player), shaped for the
 * phone's own motor when it has the fine-grained effects, with plain fallbacks on older phones. It does nothing when
 * the haptics switch in Music settings is off or the phone has no vibrator.
 */
internal class MusicHaptics(private val view: View?) {
    private val vibrator: Vibrator? = view?.context?.applicationContext?.let(::resolveVibrator)
    private val hasVibrator = vibrator?.hasVibrator() == true
    private val hasPrimitives = hasVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && runCatching {
        vibrator?.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_TICK,
        ) == true
    }.getOrDefault(false)
    private val hasAmplitude = hasVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        runCatching { vibrator?.hasAmplitudeControl() == true }.getOrDefault(false)

    @Volatile private var lastAt = 0L
    @Volatile private var lastCue: MusicHapticCue? = null

    fun play(cue: MusicHapticCue) {
        if (!MusicSettings.hapticsEnabled.value) return
        val now = SystemClock.uptimeMillis()
        // a tap that reaches two nested handlers is felt once
        if (now - lastAt < 40L && lastCue == cue) return
        lastAt = now
        lastCue = cue
        val vib = vibrator
        if (hasVibrator && vib != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val played = runCatching {
                val effect = effectFor(cue) ?: return@runCatching false
                vibrate(vib, effect)
                true
            }.getOrDefault(false)
            if (played) return
        }
        fallback(cue)
    }

    private fun effectFor(cue: MusicHapticCue): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        if (hasPrimitives && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val click = VibrationEffect.Composition.PRIMITIVE_CLICK
            val tick = VibrationEffect.Composition.PRIMITIVE_TICK
            val comp = VibrationEffect.startComposition()
            when (cue) {
                MusicHapticCue.TAP -> comp.addPrimitive(tick, 0.28f)
                // a light tick into a click, like a switch going home
                MusicHapticCue.PLAY -> {
                    comp.addPrimitive(tick, 0.22f)
                    comp.addPrimitive(click, 0.48f, 18)
                }
                MusicHapticCue.PAUSE -> comp.addPrimitive(click, 0.40f)
                // a click and a lighter tick after it
                MusicHapticCue.SKIP -> {
                    comp.addPrimitive(click, 0.38f)
                    comp.addPrimitive(tick, 0.24f, 24)
                }
                // two beats, like a heart
                MusicHapticCue.LIKE -> {
                    comp.addPrimitive(tick, 0.34f)
                    comp.addPrimitive(click, 0.58f, 54)
                }
                MusicHapticCue.UNLIKE -> comp.addPrimitive(tick, 0.26f)
                MusicHapticCue.SHEET_OPEN -> comp.addPrimitive(click, 0.36f)
                MusicHapticCue.TOGGLE -> comp.addPrimitive(tick, 0.30f)
            }
            return comp.compose()
        }
        if (hasAmplitude) {
            return when (cue) {
                MusicHapticCue.PLAY -> VibrationEffect.createWaveform(longArrayOf(0, 6, 16, 11), intArrayOf(0, 36, 0, 88), -1)
                MusicHapticCue.SKIP -> VibrationEffect.createWaveform(longArrayOf(0, 9, 22, 6), intArrayOf(0, 64, 0, 36), -1)
                MusicHapticCue.LIKE -> VibrationEffect.createWaveform(longArrayOf(0, 9, 54, 15), intArrayOf(0, 62, 0, 110), -1)
                MusicHapticCue.PAUSE -> VibrationEffect.createOneShot(10L, 68)
                MusicHapticCue.SHEET_OPEN -> VibrationEffect.createOneShot(11L, 54)
                MusicHapticCue.UNLIKE, MusicHapticCue.TOGGLE -> VibrationEffect.createOneShot(7L, 38)
                MusicHapticCue.TAP -> VibrationEffect.createOneShot(7L, 40)
            }
        }
        return VibrationEffect.createOneShot(
            when (cue) {
                MusicHapticCue.TAP, MusicHapticCue.TOGGLE, MusicHapticCue.UNLIKE -> 7L
                else -> 11L
            },
            VibrationEffect.DEFAULT_AMPLITUDE
        )
    }

    private fun vibrate(vibrator: Vibrator, effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // marked as a touch effect, so the phone's touch-feedback setting is respected
            val attrs = VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build()
            vibrator.vibrate(effect, attrs)
        } else {
            vibrator.vibrate(effect)
        }
    }

    private fun fallback(cue: MusicHapticCue) {
        val target = view ?: return
        val constant = when (cue) {
            MusicHapticCue.PLAY, MusicHapticCue.PAUSE, MusicHapticCue.SKIP, MusicHapticCue.LIKE ->
                HapticFeedbackConstants.KEYBOARD_TAP
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        @Suppress("DEPRECATION")
        target.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    private companion object {
        fun resolveVibrator(context: Context): Vibrator? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }
}

@Composable
internal fun rememberMusicHaptics(): MusicHaptics {
    val view = LocalView.current
    return remember(view) { MusicHaptics(view) }
}
