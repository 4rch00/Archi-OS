package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.WatchProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

internal data class PlaybackProgressSample(
    val positionMs: Long,
    val durationMs: Long
)

internal enum class PlaybackSampleRejection {
    INVALID_RANGE,
    OUT_OF_RANGE,
    POSITION_AFTER_DURATION,
    DURATION_SHRANK
}

internal data class PlaybackSampleResolution(
    val sample: PlaybackProgressSample?,
    val rejection: PlaybackSampleRejection?,
    /**
     * A trustworthy position observed while no duration is known yet. It is kept for local
     * resume storage only: it must never be converted into a percentage or completion.
     */
    val positionOnly: PlaybackProgressSample? = null
) {
    val rejectedCurrentSample: Boolean
        get() = rejection != null
}

internal enum class NaturalPlaybackEndRejection {
    NOT_RENDERED,
    FATAL_ERROR,
    SHORT_PLACEHOLDER,
    MISSING_EVIDENCE,
    EARLY_END
}

internal data class NaturalPlaybackEndDecision(
    val accepted: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val rejection: NaturalPlaybackEndRejection? = null
)

/**
 * Decides once whether an ENDED/EOF event is credible completion evidence.
 *
 * [terminalSample] must be a trustworthy session sample (the accepted terminal reading or the last
 * valid session sample), never a fallback pairing a rejected duration with a new position.
 * Completion requires a known duration and a position that reaches the effective completion
 * threshold. Missing duration alone is never completion evidence.
 */
internal fun decideNaturalPlaybackEnd(
    hasRenderedFirstFrame: Boolean,
    hasFatalError: Boolean,
    reportedPositionMs: Long,
    reportedDurationMs: Long,
    terminalSample: PlaybackProgressSample?,
    trustedDurationMs: Long,
    completionThreshold: Float = WatchProgress.completionThresholdFor()
): NaturalPlaybackEndDecision {
    val safeReportedPosition = reportedPositionMs.takeIf {
        it in 0L..PlaybackProgressSampleTracker.MAX_TIME_MS
    } ?: 0L
    val safeReportedDuration = reportedDurationMs.takeIf {
        it in 0L..PlaybackProgressSampleTracker.MAX_TIME_MS
    } ?: 0L
    fun rejected(reason: NaturalPlaybackEndRejection, sample: PlaybackProgressSample?) =
        NaturalPlaybackEndDecision(
            accepted = false,
            positionMs = sample?.positionMs ?: safeReportedPosition,
            durationMs = sample?.durationMs ?: safeReportedDuration,
            rejection = reason
        )

    if (!hasRenderedFirstFrame) {
        return rejected(NaturalPlaybackEndRejection.NOT_RENDERED, terminalSample)
    }
    if (hasFatalError) {
        return rejected(NaturalPlaybackEndRejection.FATAL_ERROR, terminalSample)
    }

    val knownDuration = maxOf(
        safeReportedDuration,
        trustedDurationMs.takeIf { it in 0L..PlaybackProgressSampleTracker.MAX_TIME_MS } ?: 0L,
        terminalSample?.durationMs ?: 0L
    )
    if (isShortPlaceholderDuration(knownDuration)) {
        return rejected(NaturalPlaybackEndRejection.SHORT_PLACEHOLDER, terminalSample)
    }
    if (terminalSample == null || terminalSample.durationMs <= 0L || terminalSample.positionMs <= 0L) {
        return rejected(NaturalPlaybackEndRejection.MISSING_EVIDENCE, terminalSample)
    }
    val progressFraction = (terminalSample.positionMs.toDouble() / terminalSample.durationMs.toDouble())
        .coerceIn(0.0, 1.0)
    if (progressFraction < completionThreshold.toDouble()) {
        return rejected(NaturalPlaybackEndRejection.EARLY_END, terminalSample)
    }
    return NaturalPlaybackEndDecision(
        accepted = true,
        positionMs = terminalSample.positionMs,
        durationMs = terminalSample.durationMs
    )
}

/**
 * Keeps the latest valid position and duration sample for one playback session and media item.
 *
 * A bad player reading (zero/unknown duration, negative or impossible position, or a duration that
 * shrinks compared with the trusted one) cannot replace the last valid sample and is never accepted
 * as completion evidence by itself. A later valid sample always replaces the previous one, so an
 * intentional backward seek is kept; this is not a highest-position-ever tracker.
 */
internal class PlaybackProgressSampleTracker(
    private val durationToleranceMs: (Long) -> Long = { trusted ->
        maxOf(5_000L, trusted / 20L)
    }
) {
    private var mediaKey: String? = null
    private var latestValid: PlaybackProgressSample? = null
    private var trustedDurationMs: Long = 0L

    @Synchronized
    fun switchMedia(mediaKey: String?) {
        if (mediaKey == null || mediaKey == this.mediaKey) return
        this.mediaKey = mediaKey
        latestValid = null
        trustedDurationMs = 0L
    }

    /** Starts a fresh playback session even when the same media key is restarted. */
    @Synchronized
    fun startSession(mediaKey: String?) {
        this.mediaKey = mediaKey
        latestValid = null
        trustedDurationMs = 0L
    }

    @Synchronized
    fun reset() {
        mediaKey = null
        latestValid = null
        trustedDurationMs = 0L
    }

    @Synchronized
    fun seedTrustedDuration(mediaKey: String?, durationMs: Long) {
        if (mediaKey != null) switchMedia(mediaKey)
        if (!isReasonableDuration(durationMs)) return
        if (trustedDurationMs == 0L) trustedDurationMs = durationMs
    }

    @Synchronized
    fun trustedSample(mediaKey: String?): PlaybackProgressSample? {
        if (mediaKey != null && mediaKey != this.mediaKey) return null
        return latestValid
    }

    @Synchronized
    fun trustedDurationMs(mediaKey: String?): Long {
        if (mediaKey != null && mediaKey != this.mediaKey) return 0L
        return trustedDurationMs
    }

    /**
     * Trustworthy evidence for a terminal ENDED event. An accepted reading is used as-is; a
     * rejected reading only falls back to the last valid session sample, never to a fallback
     * pairing of the rejected reading with the old duration.
     */
    @Synchronized
    fun resolveTerminalSample(
        mediaKey: String?,
        positionMs: Long,
        durationMs: Long,
        allowOverrun: Boolean = false
    ): PlaybackProgressSample? {
        if (mediaKey == null || mediaKey != this.mediaKey) return null
        if (positionMs <= 0L) return latestValid
        val rejection = validate(positionMs, durationMs, allowOverrun)
        if (rejection == null) return PlaybackProgressSample(positionMs, durationMs)
        return latestValid
    }

    @Synchronized
    fun observe(
        mediaKey: String?,
        positionMs: Long,
        durationMs: Long,
        allowOverrun: Boolean = false
    ): PlaybackSampleResolution {
        if (mediaKey != null) switchMedia(mediaKey)
        val rejection = validate(positionMs, durationMs, allowOverrun)
        if (rejection == null) {
            val sample = PlaybackProgressSample(positionMs, durationMs)
            latestValid = sample
            trustedDurationMs = durationMs
            return PlaybackSampleResolution(sample = sample, rejection = null)
        }
        val positionOnly = if (
            rejection == PlaybackSampleRejection.INVALID_RANGE &&
            trustedDurationMs == 0L &&
            durationMs <= 0L &&
            positionMs > 0L &&
            positionMs <= MAX_TIME_MS
        ) {
            PlaybackProgressSample(positionMs, 0L)
        } else {
            null
        }
        return PlaybackSampleResolution(
            sample = fallbackSample(positionMs, allowOverrun),
            rejection = rejection,
            positionOnly = positionOnly
        )
    }

    private fun validate(
        positionMs: Long,
        durationMs: Long,
        allowOverrun: Boolean
    ): PlaybackSampleRejection? {
        if (positionMs < 0L || durationMs <= 0L) {
            return PlaybackSampleRejection.INVALID_RANGE
        }
        if (positionMs > MAX_TIME_MS || durationMs > MAX_TIME_MS) {
            return PlaybackSampleRejection.OUT_OF_RANGE
        }
        val overrunTolerance = if (allowOverrun) maxOf(1_000L, durationMs / 50L) else 0L
        if (positionMs > durationMs + overrunTolerance) {
            return PlaybackSampleRejection.POSITION_AFTER_DURATION
        }
        val trusted = trustedDurationMs
        if (trusted > 0L && durationMs < trusted - durationToleranceMs(trusted)) {
            return PlaybackSampleRejection.DURATION_SHRANK
        }
        return null
    }

    private fun fallbackSample(positionMs: Long, allowOverrun: Boolean): PlaybackProgressSample? {
        val trusted = trustedDurationMs
        if (trusted > 0L && positionMs > 0L && positionMs <= MAX_TIME_MS) {
            val overrunTolerance = if (allowOverrun) maxOf(1_000L, trusted / 50L) else 0L
            if (positionMs <= trusted + overrunTolerance) {
                // A rejected duration may still carry a useful intermediate position, but it must
                // not update the trusted session sample and must not turn that reading into a
                // completion near the end of the old duration.
                val wouldComplete = positionMs.toDouble() / trusted.toDouble() >=
                    WatchProgress.COMPLETED_THRESHOLD.toDouble()
                if (!wouldComplete) return PlaybackProgressSample(positionMs, trusted)
            }
        }
        return latestValid
    }

    companion object {
        internal const val MAX_TIME_MS = 10L * 365L * 24L * 60L * 60L * 1_000L

        private fun isReasonableDuration(durationMs: Long): Boolean =
            durationMs > 1L && durationMs <= MAX_TIME_MS
    }
}

/**
 * Serializes player progress writes per item in call order and keeps completion guards scoped to
 * the playback session/media item key that recorded them.
 */
internal class PlaybackProgressWriteCoordinator {
    private val lock = Any()
    private val tails = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val completedGuardKeys = mutableSetOf<String>()

    fun isCompletionRecorded(guardKey: String): Boolean =
        synchronized(lock) { guardKey in completedGuardKeys }

    fun markCompletionRecorded(guardKey: String) {
        synchronized(lock) { completedGuardKeys += guardKey }
    }

    fun enqueue(
        scope: CoroutineScope,
        itemKey: String,
        block: suspend () -> Unit
    ): Job {
        val gate = CompletableDeferred<Unit>()
        val previous: CompletableDeferred<Unit>?
        synchronized(lock) {
            previous = tails[itemKey]
            tails[itemKey] = gate
        }
        return scope.launch(NonCancellable) {
            try {
                previous?.join()
                block()
            } finally {
                gate.complete(Unit)
                synchronized(lock) {
                    if (tails[itemKey] === gate) tails.remove(itemKey)
                }
            }
        }
    }
}
