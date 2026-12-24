package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.liskovsoft.youtubeapi.app.PoTokenBridge
import com.metrolist.innertubex.InnerTube
import com.nuvio.app.music.engine.data.innertube.Innertube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Looks up a song's audio stream with InnertubeX, the stream extraction library (GPL-3.0, by MetrolistGroup) that picks
 * the YouTube client for each song, solves the player's signature check and attaches the proof-of-origin tokens the web
 * clients ask for. The tokens come from the hidden web view our YouTube engine already runs for the same purpose.
 *
 * It sits in front of the engine the app has always used: any song it can't give a plain, playable link for (a
 * segmented stream the player can't read, a timeout, an error) goes on to the usual lookup, and after a couple of
 * failures in a row it rests for a while so a broken moment never slows every song.
 */
internal object MusicInnertubeXStreams {
    private const val TAG = "MusicInnertubeX"
    private const val PREFS_NAME = "music_innertubex"
    private const val KEY_ENABLED = "enabled"
    private const val BUDGET_MS = 9_000L
    private const val FAILURES_BEFORE_REST = 2
    private const val REST_MS = 2L * 60 * 1000
    private const val PLAYBACK_REST_MS = 30L * 60 * 1000
    private const val VIDEO_BUDGET_MS = 12_000L

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var enabledFlag = false

    @Volatile
    private var restUntil = 0L
    private val failures = AtomicInteger(0)

    /** Video lookups keep their own count, so a video that won't play never rests the audio lookups. */
    @Volatile
    private var videoRestUntil = 0L
    private val videoFailures = AtomicInteger(0)

    /** Off, and there is no switch for it in the settings. */
    var enabled: Boolean
        get() = enabledFlag
        set(value) {
            enabledFlag = value
            restUntil = 0L
            failures.set(0)
            playbackFailures.set(0)
            videoRestUntil = 0L
            videoFailures.set(0)
            prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
        }

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        val store = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        // there is no switch for this any more; whatever was saved while it had one is cleared
        enabledFlag = false
        if (store.getBoolean(KEY_ENABLED, false)) store.edit().putBoolean(KEY_ENABLED, false).apply()
    }

    private class Stack(val tube: InnerTube, val extractor: InnerTubeExtractor)

    /** The sign-in last handed to InnertubeX, so it is only handed over again when it changes. */
    @Volatile
    private var signedInAs: String? = null

    /** Built the first time a song needs it, so it costs nothing at start-up. Null when the library can't be set up. */
    private val stack: Stack? by lazy {
        runCatching {
            val http = HttpClient(OkHttp)
            val tube = InnerTube(httpClient = http)
            val store = RemotePlayerConfigStore(http, PlayerConfigRepository.disabled())
            val cipher = YouTubeCipherService(http, store)
            Stack(
                tube,
                InnerTubeExtractor(
                    configParser = YtConfigParserImpl(http, tube, store, cipherService = cipher),
                    cipherService = cipher,
                    innerTube = tube,
                    tokenProvider = EngineTokens(),
                )
            )
        }.onFailure { Log.w(TAG, "InnertubeX could not be set up: ${it.javaClass.simpleName}") }.getOrNull()
    }

    /**
     * A plain audio link for [videoId], or null when there isn't one the player can use: the caller then looks the
     * song up the usual way. Never throws.
     */
    suspend fun resolve(videoId: String): ResolvedMusicStream? {
        if (!enabledFlag) return null
        if (System.currentTimeMillis() < restUntil) return null
        val ready = stack ?: return null
        signInFor(ready.tube)
        var counts = true
        val resolved = try {
            withTimeoutOrNull(BUDGET_MS) {
                val hints = ContentHints().withStreamCapabilities(true, false, false)
                val stream = ready.extractor.extract(videoId, hints, audioQuality = AudioQuality.HIGH)
                toResolved(videoId, stream)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: StreamResolveException) {
            // a song YouTube itself won't give (removed, age limited) says nothing about whether the engine works
            counts = failed.reason !in SONG_SIDE
            Log.i(TAG, "no stream for $videoId: ${failed.reason}")
            MusicTrace.note("ix", "no stream $videoId: ${failed.reason}")
            null
        } catch (failed: Throwable) {
            Log.w(TAG, "lookup failed for $videoId: ${failed.javaClass.simpleName}")
            MusicTrace.note("ix", "lookup failed $videoId: ${failed.javaClass.simpleName}")
            null
        }
        if (resolved == null) MusicTrace.note("ix", "none $videoId (timed out, or a link the player can't read)")
        if (resolved != null) {
            failures.set(0)
        } else if (counts && failures.incrementAndGet() >= FAILURES_BEFORE_REST) {
            failures.set(0)
            restUntil = System.currentTimeMillis() + REST_MS
            Log.i(TAG, "resting for a while after repeated failures")
        }
        return resolved
    }

    /**
     * A music video's picture and sound for [videoId], with the picture capped at [maxHeight] when given. Null when
     * there is no stream the player can read, or the lookup fails or runs past its budget; the caller then uses the
     * usual lookup. Never throws.
     */
    suspend fun resolveVideo(videoId: String, maxHeight: Int?): MusicVideoStream? {
        if (!enabledFlag) return null
        if (System.currentTimeMillis() < videoRestUntil) return null
        val ready = stack ?: return null
        signInFor(ready.tube)
        var counts = true
        val resolved = try {
            withTimeoutOrNull(VIDEO_BUDGET_MS) {
                val hints = ContentHints(wantVideo = true, maxVideoHeight = maxHeight)
                    .withStreamCapabilities(true, false, false)
                val stream = ready.extractor.extract(videoId, hints, audioQuality = AudioQuality.HIGH)
                toVideoStream(videoId, stream)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: StreamResolveException) {
            counts = failed.reason !in SONG_SIDE
            Log.i(TAG, "no video for $videoId: ${failed.reason}")
            null
        } catch (failed: Throwable) {
            Log.w(TAG, "video lookup failed for $videoId: ${failed.javaClass.simpleName}")
            null
        }
        if (resolved != null) {
            videoFailures.set(0)
        } else if (counts && videoFailures.incrementAndGet() >= FAILURES_BEFORE_REST) {
            videoFailures.set(0)
            videoRestUntil = System.currentTimeMillis() + REST_MS
            Log.i(TAG, "resting video lookups after repeated failures")
        }
        return resolved
    }

    private fun toVideoStream(videoId: String, stream: ExtractedStream?): MusicVideoStream? {
        stream ?: return null
        // a picture the player can't read in one go (segmented, byte-ranged or SABR)
        if (stream.sabrBootstrap != null || stream.sabrVideoBootstrap != null) return null
        if (stream.requireBoundedRange || stream.useRangeChunks) return null
        val separateVideo = stream.videoUrl?.takeIf { it.isNotBlank() }
        // with one link only, that link has to carry a picture: an audio-only link would play a black screen
        if (separateVideo == null && stream.mimeType?.startsWith("audio/") == true) return null
        val video = MusicVideoStream(
            videoId = videoId,
            url = separateVideo ?: stream.audioUrl,
            audioUrl = if (separateVideo != null) stream.audioUrl else null,
            headers = stream.headers,
            height = stream.videoHeight,
        )
        val kind = musicVideoSourceKind(video)
        Log.i(
            TAG,
            "video $videoId client=${stream.clientName} itag=${stream.videoItag} height=${stream.videoHeight} kind=$kind"
        )
        return video.takeIf { kind != null }
    }

    /** The Music section's own YouTube sign-in, so a Premium account or an age limited song plays as it does in the app. */
    private fun signInFor(tube: InnerTube) {
        val cookie = Innertube.cookie.orEmpty()
        if (cookie == signedInAs.orEmpty()) return
        runCatching { tube.cookie = cookie }
            .onSuccess { signedInAs = cookie }
            .onFailure { Log.w(TAG, "could not hand over the sign-in: ${it.javaClass.simpleName}") }
    }

    private val playbackFailures = AtomicInteger(0)

    /**
     * A link InnertubeX gave stopped working while its song played. After two of those the songs go to the usual
     * lookup for a good while, since a link that dies partway is worse than one that is slow to arrive.
     */
    fun noteStreamFailed() {
        MusicTrace.note("ix", "a link failed while playing")
        if (playbackFailures.incrementAndGet() >= 2) {
            playbackFailures.set(0)
            restUntil = System.currentTimeMillis() + PLAYBACK_REST_MS
            MusicTrace.note("ix", "resting for a while: links keep failing while playing")
        }
    }

    private val SONG_SIDE = setOf(
        StreamResolveException.Reason.UNAVAILABLE,
        StreamResolveException.Reason.AGE_RESTRICTED,
        StreamResolveException.Reason.EXPLICIT_UNSUPPORTED,
        StreamResolveException.Reason.NO_MUSIC_VIDEO,
    )

    private fun toResolved(videoId: String, stream: ExtractedStream?): ResolvedMusicStream? {
        stream ?: return null
        val url = stream.audioUrl
        // a placeholder for a stream the player can't read (segmented, or one that must be fetched in pieces)
        if (!url.startsWith("http", ignoreCase = true)) return null
        if (stream.sabrBootstrap != null || stream.requireBoundedRange || stream.useRangeChunks) return null
        val mimeType = when {
            url.contains(".m3u8", ignoreCase = true) -> "application/x-mpegURL"
            else -> stream.mimeType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("audio/") }
        }
        Log.i(TAG, "resolved $videoId client=${stream.clientName} itag=${stream.itag} mime=$mimeType")
        MusicTrace.note("ix", "ok $videoId client=${stream.clientName} itag=${stream.itag} mime=$mimeType")
        return ResolvedMusicStream(videoId = videoId, url = url, headers = stream.headers, mimeType = mimeType, audioOnly = true)
    }

    /** The proof-of-origin tokens, minted by the web view our YouTube engine already runs. */
    private class EngineTokens : TokenProvider {
        override val capabilities = TokenProviderCapabilities(setOf(PoTokenProviderKind.WEB_BOTGUARD), true)

        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? =
            withContext(Dispatchers.IO) {
                val context = appContext ?: return@withContext null
                // the engine has to be set up before it can run its web view
                runCatching { LegacyAccountScopes.engine(context, LegacyAccountScope.MUSIC) }
                if (!PoTokenBridge.isSupported() || visitorData.isBlank()) return@withContext null
                // the request token is tied to the visitor and the stream token to the video
                val request = PoTokenBridge.mint(visitorData) ?: return@withContext null
                val streaming = PoTokenBridge.mint(videoId) ?: return@withContext null
                PoTokenResult(request, streaming, visitorData)
            }
    }
}
