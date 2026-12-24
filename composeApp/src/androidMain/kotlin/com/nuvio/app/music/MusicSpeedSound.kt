package com.nuvio.app.music

import com.nuvio.app.features.player.PlaybackSpeedRange
import kotlin.math.pow
import kotlin.math.roundToInt

/** How fast the music plays and what that does to its sound: the pitch, and the room around it. */
internal data class MusicSpeedSound(
    val speed: Float = 1f,
    /** On: the voice keeps its height at any speed. Off: slower is deeper and faster is higher, like a record. */
    val preservePitch: Boolean = true,
    /** Moves the key up or down; only heard while [preservePitch] is on. */
    val semitones: Int = 0,
    val reverb: Boolean = false,
) {
    val pitch: Float
        get() = if (preservePitch) 2f.pow(semitones / 12f) else speed

    val isNormal: Boolean get() = this == MusicSpeedSound()

    val preset: MusicSpeedPreset?
        get() = MusicSpeedPreset.entries.firstOrNull { it.sound == copy(semitones = if (preservePitch) semitones else 0) }

    fun safe(): MusicSpeedSound = copy(
        speed = PlaybackSpeedRange.Music.clamp(speed),
        semitones = semitones.coerceIn(-MaxSemitones, MaxSemitones),
    )

    companion object {
        const val MaxSemitones = 12
    }
}

internal enum class MusicSpeedPreset(val sound: MusicSpeedSound) {
    NORMAL(MusicSpeedSound()),
    SLOWED(MusicSpeedSound(speed = 0.85f, preservePitch = false)),
    SLOWED_REVERB(MusicSpeedSound(speed = 0.85f, preservePitch = false, reverb = true)),
    NIGHTCORE(MusicSpeedSound(speed = 1.25f, preservePitch = false)),
    HALF(MusicSpeedSound(speed = 0.5f)),
    THREE_QUARTERS(MusicSpeedSound(speed = 0.75f)),
    FASTER(MusicSpeedSound(speed = 1.25f)),
    ONE_AND_A_HALF(MusicSpeedSound(speed = 1.5f)),
    DOUBLE(MusicSpeedSound(speed = 2f)),
}

/** Always two decimals, so the figure does not change width while the slider moves: 0.85×. */
internal fun speedFigure(speed: Float): String {
    val hundredths = (speed * 100).roundToInt()
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}×"
}

internal fun signedSemitones(value: Int): String = if (value > 0) "+$value" else value.toString()
