package com.nuvio.app.features.player

import kotlin.math.roundToInt

internal enum class PlaybackSpeedRange(val minTick: Int, val maxTick: Int) {
    Video(25, 200),
    Music(20, 200);

    val minSpeed: Float get() = speedAt(minTick)
    val maxSpeed: Float get() = speedAt(maxTick)

    fun clamp(speed: Float): Float = (if (speed.isFinite()) speed else 1f).coerceIn(minSpeed, maxSpeed)

    fun tickFor(speed: Float): Int = (clamp(speed) * 100).roundToInt()

    fun speedAt(tick: Int): Float = tick.coerceIn(minTick, maxTick) / 100f

    fun parseInput(input: String): Float? {
        val normalized = input.trim().replace(',', '.')
        if (normalized.endsWith('.')) return null
        val speed = normalized.toFloatOrNull() ?: return null
        if (speed !in minSpeed..maxSpeed) return null
        return speedAt(tickFor(speed))
    }
}

internal fun formatPlaybackSpeedLabel(speed: Float): String {
    val hundredths = ((if (speed.isFinite() && speed > 0f) speed else 1f) * 100).roundToInt()
    val decimal = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
    val value = hundredths / 100
    return if (decimal.isEmpty()) "${value}x" else "$value.${decimal}x"
}
