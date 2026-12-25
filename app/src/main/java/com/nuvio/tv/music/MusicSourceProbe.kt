package com.nuvio.tv.music

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the lookup for one song on one source has found so far. */
internal enum class SourceStatus { CHECKING, AVAILABLE, MISSING }

private const val FOUND_TTL_MS = 3 * 60 * 1000L
private const val MISS_TTL_MS = 5 * 60 * 1000L

/**
 * Whether an answer from [ageMs] ago can still be used. A found stream's link goes stale within minutes, so a
 * find is trusted for less time than a miss.
 */
internal fun probeAnswerUsable(found: Boolean, ageMs: Long): Boolean =
    ageMs in 0 until (if (found) FOUND_TTL_MS else MISS_TTL_MS)

/**
 * Looks songs up on the listener's sources once and remembers the answers, so the same lookup serves three things: the
 * "Available" mark next to each source in Choose source, the song starting from the picked source with no second
 * search, and a source that already missed being skipped on the way to the next one.
 */
internal object MusicSourceProbe {
    private class Answer(val stream: ResolvedMusicStream?, val at: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, Deferred<ResolvedMusicStream?>>()
    private val answers = ConcurrentHashMap<String, Answer>()
    private val _changes = MutableStateFlow(0)

    /** Counts up whenever an answer arrives, so a screen showing the marks knows to read them again. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private fun key(videoId: String, providerId: String) = videoId + "|" + providerId

    /** What is known about [videoId] on [providerId]; null when nothing has been asked or the answer is too old. */
    fun status(videoId: String?, providerId: String): SourceStatus? {
        if (videoId == null) return null
        val k = key(videoId, providerId)
        if (running.containsKey(k)) return SourceStatus.CHECKING
        val answer = answers[k] ?: return null
        if (!probeAnswerUsable(answer.stream != null, SystemClock.elapsedRealtime() - answer.at)) return null
        return if (answer.stream != null) SourceStatus.AVAILABLE else SourceStatus.MISSING
    }

    /** Forgets the answer for one song on one source, so the next lookup asks again. */
    fun forget(videoId: String, providerId: String) {
        answers.remove(key(videoId, providerId))
        _changes.update { it + 1 }
    }

    /** Forgets every link found for [videoId], because the player could not go on with it. */
    fun forget(videoId: String) {
        val prefix = "$videoId|"
        answers.entries.removeAll { it.key.startsWith(prefix) && it.value.stream != null }
        _changes.update { it + 1 }
    }

    /**
     * The lookup for [videoId] on [providerId]: the one already running, a stored answer, or a new run of [find]. It
     * never throws; a source that fails counts as a miss.
     */
    fun lookup(
        videoId: String,
        providerId: String,
        find: suspend () -> ResolvedMusicStream?,
    ): Deferred<ResolvedMusicStream?> {
        val k = key(videoId, providerId)
        synchronized(this) {
            running[k]?.let { return it }
            answers[k]?.let { answer ->
                if (probeAnswerUsable(answer.stream != null, SystemClock.elapsedRealtime() - answer.at)) {
                    return CompletableDeferred(answer.stream)
                }
                answers.remove(k)
            }
            if (answers.size > 96) answers.clear()
            val job = scope.async(start = CoroutineStart.LAZY) {
                val stream = try {
                    find()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    null
                }
                answers[k] = Answer(stream, SystemClock.elapsedRealtime())
                stream
            }
            job.invokeOnCompletion {
                running.remove(k)
                _changes.update { it + 1 }
            }
            running[k] = job
            _changes.update { it + 1 }
            job.start()
            return job
        }
    }
}
