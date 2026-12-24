package com.nuvio.app.music

import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** What one module said to one question. Only [Failed] counts against it. */
internal sealed interface MusicModuleAnswer<out T> {
    class Found<T>(val value: T) : MusicModuleAnswer<T>

    /** It answered, but has nothing for this song. */
    data object NoMatch : MusicModuleAnswer<Nothing>

    class Failed(
        val failure: MusicSourceFailure,
        val detail: String? = null,
        val retryAfterMs: Long? = null,
    ) : MusicModuleAnswer<Nothing>
}

internal data class MusicSourceStreamHit(
    val service: MusicSourceService,
    val stream: MusicAddonStream,
    val row: MusicAddonTrack,
)

internal data class MusicLyricsHit(val service: MusicSourceService, val lyrics: MusicLyricsText)

/**
 * Asks source modules for a stream, lyrics or song facts. Pure logic over a fetcher, a health book and a clock, so
 * the rules can be tested without a network or a phone.
 *
 * - Every module call has [callLimitMs] (12 seconds) to answer. The caller never waits longer than that in total,
 *   whatever the number of modules, because they are asked at the same time.
 * - A module that failed, timed out or is paused is skipped; the song plays another way.
 * - Modules are asked in the order given (the listener's module order); the first usable answer in that order wins.
 * - A module only ever receives a [MusicSourceQuery]. Its requests go through [MusicSafeFetcher].
 */
internal class MusicModuleSourceEngine(
    private val fetcher: MusicSafeFetcher,
    val health: MusicModuleSourceHealth,
    private val now: () -> Long,
    private val callLimitMs: Long = CALL_LIMIT_MS,
    private val graceMs: Long = GRACE_MS,
) {
    /** The first module (in order) with a playable stream for [query], or null. */
    suspend fun stream(
        services: List<MusicSourceService>,
        query: MusicSourceQuery,
        saving: Boolean,
        losslessOutput: Boolean,
    ): MusicSourceStreamHit? {
        val callable = services
            .filter { it.playsSongs && !health.isPaused(it.moduleId) && (!it.requiresLossless || losslessOutput) }
            .take(MAX_PARALLEL)
        if (callable.isEmpty()) return null
        val target = TrackMatcher.Target(query.title, query.artist, query.durationSec, query.album)
        val texts = TrackMatcher.queries(target).take(MAX_QUERIES)
        if (texts.isEmpty()) return null
        return askInOrder(callable) { service -> streamOne(service, query, target, texts, saving) }
    }

    /** The first module (in order) that has lyrics for [query], or null. */
    suspend fun lyrics(services: List<MusicSourceService>, query: MusicSourceQuery): MusicLyricsHit? {
        val callable = services.filter { it.hasLyrics && !health.isPaused(it.moduleId) }.take(MAX_PARALLEL)
        if (callable.isEmpty()) return null
        return askInOrder(callable) { service -> lyricsOne(service, query) }
    }

    /** What the song-info modules know, each fact from the first module in order that knew it. */
    suspend fun info(services: List<MusicSourceService>, query: MusicSourceQuery): MusicSongInfo? {
        val callable = services.filter { it.hasInfo && !health.isPaused(it.moduleId) }.take(MAX_PARALLEL)
        if (callable.isEmpty()) return null
        val answers = coroutineScope {
            callable.map { service -> service to async { guarded(service) { infoOne(service, query) } } }
                .map { (service, job) -> service to job.await() }
        }
        return MusicSongInfo.merge(
            answers.mapNotNull { (service, answer) ->
                if (answer is MusicModuleAnswer.Found) service.name to answer.value else null
            }
        )
    }

    // ---- the shared race ----

    private suspend fun <R : Any> askInOrder(
        services: List<MusicSourceService>,
        ask: suspend (MusicSourceService) -> MusicModuleAnswer<R>,
    ): R? = coroutineScope {
        val started = now()
        // a timeout counts once per module, whichever of the two places below notices it first
        val timedOut = services.associate { it.moduleId to java.util.concurrent.atomic.AtomicBoolean(false) }
        val jobs = services.map { service ->
            service.moduleId to async { guarded(service, timedOut.getValue(service.moduleId)) { ask(service) } }
        }
        try {
            firstUsableInOrder(jobs, callLimitMs, graceMs, now) { _, answer ->
                if (answer is MusicModuleAnswer.Found) answer.value else null
            }
        } finally {
            // a module still working when the limit passed is one that did not answer in time
            if (now() - started >= callLimitMs) {
                jobs.forEach { (id, job) ->
                    if (!job.isCompleted && timedOut.getValue(id).compareAndSet(false, true)) {
                        health.recordFailure(id, MusicSourceFailure.TIMEOUT)
                    }
                }
            }
            jobs.forEach { (_, job) -> job.cancel() }
        }
    }

    /** Runs one module's work inside its time limit and records how it went. */
    private suspend fun <T> guarded(
        service: MusicSourceService,
        timedOut: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(false),
        block: suspend () -> MusicModuleAnswer<T>,
    ): MusicModuleAnswer<T> {
        val answer: MusicModuleAnswer<T>? = try {
            withTimeoutOrNull(callLimitMs) { block() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            MusicModuleAnswer.Failed(MusicSourceFailure.BAD_ANSWER, failed.javaClass.simpleName)
        }
        if (answer == null) {
            if (timedOut.compareAndSet(false, true)) health.recordFailure(service.moduleId, MusicSourceFailure.TIMEOUT)
            return MusicModuleAnswer.Failed(MusicSourceFailure.TIMEOUT)
        }
        if (answer is MusicModuleAnswer.Failed) {
            health.recordFailure(service.moduleId, answer.failure, answer.detail, answer.retryAfterMs)
        } else {
            health.recordSuccess(service.moduleId)
        }
        return answer
    }

    // ---- one module, one question ----

    private suspend fun streamOne(
        service: MusicSourceService,
        query: MusicSourceQuery,
        target: TrackMatcher.Target,
        texts: List<String>,
        saving: Boolean,
    ): MusicModuleAnswer<MusicSourceStreamHit> {
        val quality = MusicModuleSourceQuality.pick(service.qualityOptions, saving)
        for (text in texts) {
            val url = MusicModuleSourceRequests.searchUrl(service, query, text, quality)
            val body = when (val fetched = fetcher.get(url, service.hosts, MusicSafeFetcher.MAX_JSON_BYTES)) {
                is MusicFetchResult.Failed -> return failedAnswer(fetched)
                is MusicFetchResult.Ok -> fetched.body
            }
            val rows = MusicModuleSourceAnswers.tracks(body, service)
            if (rows.isEmpty()) continue
            val byId = rows.associateBy { it.id }
            val ranked = TrackMatcher.ranked(rows.map { it.toMatchSong() }, target).take(MAX_PROBES)
            for (candidate in ranked) {
                val row = byId[candidate.videoId] ?: continue
                val stream = when (val got = streamFor(service, row, quality)) {
                    is MusicStreamStep.Got -> got.stream
                    MusicStreamStep.Skip -> continue
                    is MusicStreamStep.Fail -> return got.answer
                }
                // a lossless file is far larger than the Low tier Data saver holds streaming to
                if (saving && looksLossless(stream)) continue
                return MusicModuleAnswer.Found(MusicSourceStreamHit(service, stream, row))
            }
        }
        return MusicModuleAnswer.NoMatch
    }

    private sealed interface MusicStreamStep {
        class Got(val stream: MusicAddonStream) : MusicStreamStep
        data object Skip : MusicStreamStep
        class Fail(val answer: MusicModuleAnswer.Failed) : MusicStreamStep
    }

    private suspend fun streamFor(service: MusicSourceService, row: MusicAddonTrack, quality: String): MusicStreamStep {
        row.streamUrl?.let { direct ->
            return MusicStreamStep.Got(
                MusicAddonStream(
                    url = direct, format = row.format, quality = row.quality, manifest = null, mimeType = null,
                    sourceName = service.name,
                )
            )
        }
        val url = MusicModuleSourceRequests.streamUrl(service, row.id, quality)
        return when (val fetched = fetcher.get(url, service.hosts, MusicSafeFetcher.MAX_JSON_BYTES)) {
            is MusicFetchResult.Failed ->
                // the service does not hold this one: try the next row, it is not the module's fault
                if (fetched.isMissing) MusicStreamStep.Skip else MusicStreamStep.Fail(failedAnswer(fetched))
            is MusicFetchResult.Ok -> when (val answer = MusicModuleSourceAnswers.stream(fetched.body, service)) {
                is MusicStreamAnswer.Got -> MusicStreamStep.Got(answer.stream)
                MusicStreamAnswer.None -> MusicStreamStep.Skip
                is MusicStreamAnswer.Refused -> MusicStreamStep.Fail(MusicModuleAnswer.Failed(answer.failure, answer.detail))
            }
        }
    }

    private suspend fun lyricsOne(service: MusicSourceService, query: MusicSourceQuery): MusicModuleAnswer<MusicLyricsHit> {
        val url = MusicModuleSourceRequests.lyricsUrl(service, query)
        return when (val fetched = fetcher.get(url, service.hosts, MusicSafeFetcher.MAX_TEXT_BYTES)) {
            is MusicFetchResult.Failed -> if (fetched.isMissing) MusicModuleAnswer.NoMatch else failedAnswer(fetched)
            is MusicFetchResult.Ok -> MusicModuleSourceAnswers.lyrics(fetched.body)
                ?.let { MusicModuleAnswer.Found(MusicLyricsHit(service, it)) }
                ?: MusicModuleAnswer.NoMatch
        }
    }

    private suspend fun infoOne(service: MusicSourceService, query: MusicSourceQuery): MusicModuleAnswer<MusicSongInfo> {
        val url = MusicModuleSourceRequests.infoUrl(service, query)
        return when (val fetched = fetcher.get(url, service.hosts, MusicSafeFetcher.MAX_TEXT_BYTES)) {
            is MusicFetchResult.Failed -> if (fetched.isMissing) MusicModuleAnswer.NoMatch else failedAnswer(fetched)
            is MusicFetchResult.Ok -> MusicModuleSourceAnswers.info(fetched.body, service)
                ?.let { MusicModuleAnswer.Found(it) }
                ?: MusicModuleAnswer.NoMatch
        }
    }

    private fun failedAnswer(failed: MusicFetchResult.Failed): MusicModuleAnswer.Failed =
        MusicModuleAnswer.Failed(failed.failure, failed.detail, failed.retryAfterMs)

    private fun looksLossless(stream: MusicAddonStream): Boolean {
        val text = listOfNotNull(stream.format, stream.quality, stream.mimeType).joinToString(" ").lowercase()
        return listOf("lossless", "flac", "alac", "wav", "aiff", "hi-res", "hires", "24-bit", "24bit").any { it in text } ||
            stream.url.substringBefore('?').lowercase().let { it.endsWith(".flac") || it.endsWith(".wav") || it.endsWith(".alac") }
    }

    companion object {
        /** The most a module gets to answer, and the most the player waits for modules in all. */
        const val CALL_LIMIT_MS = 12_000L

        /** How long a usable answer waits for modules above it in the list to beat it. */
        const val GRACE_MS = 550L

        /** At most this many modules are asked at once; the rest of a long list is left alone. */
        const val MAX_PARALLEL = 4
        const val MAX_QUERIES = 2
        const val MAX_PROBES = 3
    }
}
