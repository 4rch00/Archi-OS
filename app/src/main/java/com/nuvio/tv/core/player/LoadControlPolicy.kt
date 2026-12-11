package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

/** Buffer durations/target after sanitization: always a combination Media3 accepts. */
internal data class ResolvedBufferDurations(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val targetBufferBytes: Long,
)

/**
 * Single place that turns raw buffer settings (user preferences, engine defaults,
 * feature caps) into load-control values Media3's constructor validation accepts.
 *
 * Media3 requires max >= min and playback/rebuffer within [0, min]; its stock
 * minimum is 50s, so a naive "cap the maximum at 20s" throws on every start in the
 * branches that pass the stock minimum through. Two regimes:
 * - Uncapped: user/engine values win — the maximum is *raised* to at least the
 *   minimum, so a misconfigured pair still buffers.
 * - Capped (a feature cap is in force, e.g. OneTube): the cap wins — the maximum
 *   clamps down to the cap and the minimum is *lowered* to fit under it, so the
 *   capped window actually holds instead of reverting to the stock minimum.
 */
internal object LoadControlPolicy {

    fun resolve(
        minBufferMs: Int,
        maxBufferMs: Int,
        bufferForPlaybackMs: Int,
        bufferForPlaybackAfterRebufferMs: Int,
        targetBufferBytes: Long,
        capMaxMs: Int? = null,
        capTargetBytes: Long? = null,
    ): ResolvedBufferDurations {
        val rawMin = minBufferMs.coerceAtLeast(0)
        val effectiveMax = if (capMaxMs != null) {
            minOf(maxBufferMs, capMaxMs).coerceAtLeast(0)
        } else {
            maxOf(maxBufferMs, rawMin)
        }
        val effectiveMin = if (capMaxMs != null) minOf(rawMin, effectiveMax) else rawMin
        // Media3 also requires the start-playback values to fit under the *minimum*
        // buffer, not just the maximum — clamp to effectiveMin, or construction throws
        // and the caller falls back to stock buffering (losing any cap in force).
        val playback = bufferForPlaybackMs.coerceIn(0, effectiveMin)
        val rebuffer = bufferForPlaybackAfterRebufferMs.coerceIn(0, effectiveMin)
        // A non-positive target means "decide for me" (Media3's LENGTH_UNSET), not a
        // 1-byte budget that would stop loading as soon as the minimum is reached.
        val target = if (targetBufferBytes <= 0L) {
            C.LENGTH_UNSET.toLong()
        } else if (capTargetBytes != null) {
            minOf(targetBufferBytes, capTargetBytes)
        } else {
            targetBufferBytes
        }
        return ResolvedBufferDurations(
            minBufferMs = effectiveMin,
            maxBufferMs = effectiveMax,
            bufferForPlaybackMs = playback,
            bufferForPlaybackAfterRebufferMs = rebuffer,
            targetBufferBytes = target,
        )
    }

    /** Stock control for a resolved set. Construction is itself the validity proof. */
    fun buildDefaultControl(resolved: ResolvedBufferDurations, backBufferMs: Int): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                resolved.minBufferMs,
                resolved.maxBufferMs,
                resolved.bufferForPlaybackMs,
                resolved.bufferForPlaybackAfterRebufferMs
            )
            .setTargetBufferBytes(
                resolved.targetBufferBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            )
            .setBackBuffer(backBufferMs.coerceAtLeast(0), /* retainBackBufferFromKeyframe = */ true)
            .build()

    /** Byte-budgeted control for a resolved set. */
    fun buildBitrateAwareControl(
        resolved: ResolvedBufferDurations,
        backBufferMs: Int,
        prioritizeTimeOverSizeThresholds: Boolean,
        allocator: DefaultAllocator,
    ): BitrateAwareLoadControl = BitrateAwareLoadControl(
        minBufferMs = resolved.minBufferMs,
        maxBufferMs = resolved.maxBufferMs,
        bufferForPlaybackMs = resolved.bufferForPlaybackMs,
        bufferForPlaybackAfterRebufferMs = resolved.bufferForPlaybackAfterRebufferMs,
        prioritizeTimeOverSizeThresholds = prioritizeTimeOverSizeThresholds,
        backBufferDurationMs = backBufferMs.coerceAtLeast(0),
        retainBackBufferFromKeyframe = true,
        budgetBytes = resolved.targetBufferBytes,
        allocator = allocator,
    )
}
