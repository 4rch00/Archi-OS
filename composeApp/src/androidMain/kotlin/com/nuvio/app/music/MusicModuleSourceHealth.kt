package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What went wrong with a call to a source module's service. Each one has a plain sentence the listener can read. */
internal enum class MusicSourceFailure {
    /** No answer within the 12-second limit. */
    TIMEOUT,

    /** The service could not be reached at all. */
    UNREACHABLE,

    /** The service answered with an error status. */
    HTTP_ERROR,

    /** The service asked to be left alone for a while. */
    RATE_LIMITED,

    /** The answer was not what the module's protocol says. */
    BAD_ANSWER,

    /** The answer was bigger than the size cap. */
    TOO_BIG,

    /** The module asked for something it may not reach: a site it never declared, or http. */
    BLOCKED_REQUEST,

    /** The service tried to send Nuvio to another site. */
    REDIRECT_REFUSED,
}

/**
 * How each source module has been doing, with a clock that tests can move. A module that fails [FAILURES_BEFORE_PAUSE]
 * times in a row is paused for a while, longer each time it comes back and fails again; one that asks for forbidden
 * things is paused at once; one that is rate limited is left alone for as long as it asked. A success clears all of it.
 * Nothing here is saved: a restart gives every module a fresh start.
 */
internal class MusicModuleSourceHealth(private val clock: () -> Long) {

    data class Snapshot(
        val lastAnswerAt: Long? = null,
        val lastFailureAt: Long? = null,
        val lastFailure: MusicSourceFailure? = null,
        val lastDetail: String? = null,
        val consecutiveFailures: Int = 0,
        /** Times in a row the module was paused without a success in between; sets how long the next pause lasts. */
        val pauseCount: Int = 0,
        val pausedUntil: Long? = null,
        val pauseReason: MusicSourceFailure? = null,
    )

    private val states = HashMap<String, Snapshot>()
    private val _changes = MutableStateFlow(0L)

    /** Goes up on every change, so a screen showing a module's status knows to redraw. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    @Synchronized
    fun snapshot(moduleId: String): Snapshot = states[moduleId] ?: Snapshot()

    @Synchronized
    fun isPaused(moduleId: String): Boolean = pausedUntil(moduleId) != null

    /** When the pause ends, or null when the module is not paused right now. */
    @Synchronized
    fun pausedUntil(moduleId: String): Long? =
        states[moduleId]?.pausedUntil?.takeIf { it > clock() }

    @Synchronized
    fun recordSuccess(moduleId: String) {
        val old = snapshot(moduleId)
        states[moduleId] = old.copy(
            lastAnswerAt = clock(),
            consecutiveFailures = 0,
            pauseCount = 0,
            pausedUntil = null,
            pauseReason = null,
        )
        changed()
    }

    @Synchronized
    fun recordFailure(moduleId: String, failure: MusicSourceFailure, detail: String? = null, retryAfterMs: Long? = null) {
        val now = clock()
        val old = snapshot(moduleId)
        val clean = detail?.filterNot { it.isISOControl() }?.trim()?.take(MAX_DETAIL)?.takeIf { it.isNotEmpty() }
        var next = old.copy(
            lastFailureAt = now,
            lastFailure = failure,
            lastDetail = clean,
            consecutiveFailures = old.consecutiveFailures + 1,
        )
        when {
            failure == MusicSourceFailure.RATE_LIMITED -> {
                val wait = (retryAfterMs ?: DEFAULT_RETRY_AFTER_MS).coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
                next = next.copy(pausedUntil = maxOf(old.pausedUntil ?: 0L, now + wait), pauseReason = failure)
            }
            failure == MusicSourceFailure.BLOCKED_REQUEST || failure == MusicSourceFailure.REDIRECT_REFUSED ||
                next.consecutiveFailures >= FAILURES_BEFORE_PAUSE -> {
                val step = PAUSE_STEPS_MS[next.pauseCount.coerceAtMost(PAUSE_STEPS_MS.lastIndex)]
                next = next.copy(pauseCount = next.pauseCount + 1, pausedUntil = now + step, pauseReason = failure)
            }
        }
        states[moduleId] = next
        changed()
    }

    /** The listener asked to try again now: the pause ends, the failure count starts over. */
    @Synchronized
    fun resume(moduleId: String) {
        val old = states[moduleId] ?: return
        states[moduleId] = old.copy(consecutiveFailures = 0, pausedUntil = null, pauseReason = null)
        changed()
    }

    @Synchronized
    fun forget(moduleId: String) {
        if (states.remove(moduleId) != null) changed()
    }

    private fun changed() {
        _changes.value = _changes.value + 1
    }

    companion object {
        const val FAILURES_BEFORE_PAUSE = 3
        const val MAX_DETAIL = 80
        const val DEFAULT_RETRY_AFTER_MS = 60_000L
        const val MIN_RETRY_AFTER_MS = 1_000L
        const val MAX_RETRY_AFTER_MS = 60L * 60 * 1000

        /** How long each pause lasts, first to last; the last one repeats. */
        val PAUSE_STEPS_MS: List<Long> = listOf(2L * 60_000, 10L * 60_000, 30L * 60_000, 2L * 60 * 60_000)
    }
}
