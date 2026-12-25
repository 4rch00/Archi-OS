package com.nuvio.tv.music

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData
import com.nuvio.tv.youtube.AccountScope
import com.nuvio.tv.youtube.YouTubeAccountScopes
import com.nuvio.tv.youtube.OneTubeStreamRefresh
import com.nuvio.tv.youtube.YouTubeMpdServer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

/** YouTube says a song cannot be played. [lasting] when asking again would not change that. */
internal class MusicUnplayable(message: String, val lasting: Boolean) : IllegalStateException(message)

/** A stream URL for one track, resolved through the YouTube engine this app already ships. */
data class ResolvedMusicStream(
    val videoId: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    /** The addon that served this stream, when it came from one; null for YouTube. */
    val sourceName: String? = null,
    /** The name its sound is stored under in the stream cache, when it is one file. */
    val cacheKey: String? = null,
    val lookedUpAt: Long = SystemClock.elapsedRealtime()
) {
    /** Has the video in all its sizes, rather than one small file. */
    val hasEverySize: Boolean get() = mimeType == "application/dash+xml"

    /** YouTube's stream links stop working after a few hours. */
    val isFresh: Boolean get() = SystemClock.elapsedRealtime() - lookedUpAt < 20 * 60 * 1000L
}

/**
 * Resolves audio streams for the Music section.
 *
 * The section's catalogue and search results come from BitChord's InnerTube client (the files
 * under `com.music.bitchord`, ported under GPL-3.0). Playback stays on Nuvio's own YouTube
 * engine so the app keeps one sign-in, one set of client fallbacks and the same stream handling
 * as the YouTube section.
 */
object MusicStreamResolver {
    private const val TAG = "MusicStream"
    private const val MAX_CLIENT_SWITCHES = 4
    /** One format lookup may not hang the player; the whole lookup has its own budget. */
    private const val LOOKUP_TIMEOUT_MS = 25_000L
    private const val LOOKUP_BUDGET_MS = 45_000L
    private const val KEEP_CLIENT_MS = 10 * 60 * 1000L
    /** How long a lookup that already has usable links may go on looking for longer-lasting ones. */
    private const val BETTER_CLIENT_BUDGET_MS = 6_000L

    /** Clients whose links YouTube usually refuses, at once or about a minute in. */
    private val SHORT_LIVED_CLIENTS = setOf(
        "WEB", "WEB_CREATOR", "WEB_REMIX", "WEB_EMBEDDED_PLAYER", "MWEB",
        "ANDROID_VR", "iOS", "TVHTML5_SIMPLY_EMBEDDED_PLAYER"
    )
    /** Addon URLs are signed by their server; assume a shorter life than YouTube's. */
    private const val ADDON_STREAM_TTL_MS = 4 * 60 * 1000L

    private val cache = ConcurrentHashMap<String, ResolvedMusicStream>()

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        // MediaServiceCore reads its prefs through this singleton, so it must exist first.
        GlobalPreferences.instance(app)
        runCatching { com.nuvio.tv.youtube.YouTubeContentRegion.apply(app) }
        runCatching {
            // VLC's adaptive HLS path crashes on YouTube manifests; same guard as the YouTube tab.
            MediaServiceData.instance().setFormatEnabled(MediaServiceData.FORMATS_EXTENDED_HLS, false)
        }
        YouTubeMpdServer.attach(app.cacheDir)
        MusicTrace.init(app)
        initialized = true
    }

    /** A cached, still-valid stream for [videoId], if there is one. */
    fun cached(videoId: String): ResolvedMusicStream? =
        cache[videoId]?.takeIf { stream ->
            val ttl = if (MusicAddonRegistry.isAddonTrack(videoId)) {
                ADDON_STREAM_TTL_MS
            } else {
                20 * 60 * 1000L
            }
            SystemClock.elapsedRealtime() - stream.lookedUpAt < ttl
        }

    private val lookupLocks = ConcurrentHashMap<String, Any>()

    /** Until then the engine keeps the client that worked, because the one it starts with had its links refused. */
    @Volatile
    private var keepClientUntil = 0L

    /** Until then no better client is searched for, because the last search found none. */
    @Volatile
    private var acceptAnyUntil = 0L

    /**
     * Blocking; call from an IO dispatcher. A song already being looked up is waited for, never asked for twice.
     *
     * A music video asks with [withVideo]. Some of YouTube's clients only give one small file with picture and sound
     * together, which is fine for a song but never sharper than 360p, so a video goes on to a client that has every size.
     */
    fun resolve(videoId: String, withVideo: Boolean = false): ResolvedMusicStream {
        fun cached(videoId: String) = this.cached(videoId)?.takeIf { !withVideo || it.hasEverySize }
        cached(videoId)?.let { return it }
        val lock = lookupLocks.getOrPut(videoId) { Any() }
        return try {
            synchronized(lock) { cached(videoId) ?: lookUp(videoId, withVideo) }
        } finally {
            lookupLocks.remove(videoId, lock)
        }
    }

    /**
     * Gets a music video's links ready before anyone asks for its picture. YouTube's first answer is sometimes only
     * the small file, which a video doesn't use, so it is asked once more then. True when the links are ready.
     */
    fun prepareVideo(videoId: String): Boolean {
        repeat(2) {
            if (runCatching { resolve(videoId, withVideo = true).hasEverySize }.getOrDefault(false)) return true
        }
        return false
    }

    private fun lookUp(videoId: String, withVideo: Boolean): ResolvedMusicStream {
        if (MusicAddonRegistry.isAddonTrack(videoId)) return resolveAddon(videoId)
        val context = appContext ?: error("MusicStreamResolver.init() has not been called")
        // Music has its own YouTube sign-in. Make the engine hold Music's profiles before asking
        // for the stream; otherwise it resolves with whichever profile OneTube used last.
        val manager = YouTubeAccountScopes.engine(context, AccountScope.MUSIC)

        // The engine keeps the last video's links too; after a refusal they must not come back.
        val refused = forgotten.remove(videoId)
        // Nor may the small file a song made do with, when the video is wanted.
        val known = cached(videoId)
        if (refused || (withVideo && known != null)) runCatching { manager.invalidatePlaybackCache() }
        // Starting over drops the client and its tokens, so it is skipped while that would only repeat a refused lookup.
        if (refused || SystemClock.elapsedRealtime() >= keepClientUntil) runCatching { manager.resetPlaybackClient() }
        val startedAt = SystemClock.elapsedRealtime()
        val deadline = startedAt + LOOKUP_BUDGET_MS
        fun remainingMs() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        fun nextInfo(): MediaItemFormatInfo {
            val remaining = remainingMs()
            if (remaining <= 0L) error("This track took too long to load. Try again.")
            return lookupFormatInfo(
                manager = manager,
                videoId = videoId,
                timeoutMs = minOf(LOOKUP_TIMEOUT_MS, remaining),
                elapsedMs = { SystemClock.elapsedRealtime() - startedAt }
            )
        }
        var info = nextInfo()
        var attempts = 0
        val firstWasPoor = OneTubeStreamRefresh.isRefused(info.clientInfo?.clientName) || isShortLived(info)
        // Links that tend to be refused a minute in are kept only in case no other client has any.
        var fallback: MediaItemFormatInfo? = null
        // When every client has been refused at some point, one of them is still better than no sound at all.
        var lastResort: MediaItemFormatInfo? = null
        while (attempts++ < MAX_CLIENT_SWITCHES && remainingMs() > 0L) {
            if (!info.isUnplayable && hasStreams(info)) lastResort = info
            if (playable(info)) {
                val sharp = !withVideo || info.containsDashFormats()
                if (sharp && (!isShortLived(info) || startedAt < acceptAnyUntil)) break
                if (fallback == null || (withVideo && sharp && !fallback.containsDashFormats())) fallback = info
                val hasSharp = !withVideo || fallback.containsDashFormats()
                if (hasSharp && SystemClock.elapsedRealtime() - startedAt > BETTER_CLIENT_BUDGET_MS) break
            }
            Log.i(TAG, "client ${info.clientInfo?.clientName} is not a good one for $videoId; switching")
            runCatching { manager.switchNextClientNow() }
            info = try {
                nextInfo()
            } catch (failed: Exception) {
                fallback ?: lastResort ?: throw failed
            }
        }
        val small = withVideo && !info.containsDashFormats()
        if (fallback != null && (!playable(info) || isShortLived(info) || small)) {
            info = fallback
            if (isShortLived(info)) acceptAnyUntil = SystemClock.elapsedRealtime() + KEEP_CLIENT_MS
        }
        if (fallback == null && !playable(info)) lastResort?.let { info = it }
        if (info.isUnplayable) {
            MusicTrace.note("lookup", "refused $videoId client=${info.clientInfo?.clientName}: ${info.playabilityReason.orEmpty().take(120)}")
            throw unplayable(info.playabilityReason)
        }
        if (!hasStreams(info)) {
            error("The music service didn't return a playable audio stream for this track. Try again.")
        }
        Log.i(
            TAG,
            "lookup $videoId client=${info.clientInfo?.clientName} after ${SystemClock.elapsedRealtime() - startedAt}ms " +
                "dash=${info.containsDashFormats()} hls=${!info.hlsManifestUrl.isNullOrBlank()} " +
                "urls=${info.urlFormats?.size ?: 0} refused=${OneTubeStreamRefresh.isRefused(info.clientInfo?.clientName)}"
        )

        if (firstWasPoor && !isShortLived(info)) keepClientUntil = SystemClock.elapsedRealtime() + KEEP_CLIENT_MS

        val localDashUrl = dashUrl(videoId, info)
        val hlsUrl = if (localDashUrl == null) info.hlsManifestUrl else null
        val url = localDashUrl
            ?: hlsUrl
            ?: info.dashManifestUrl
            ?: info.urlFormats?.firstOrNull()?.url
            ?: error("The music service didn't return an audio stream for this track.")
        val mimeType = when {
            localDashUrl != null || url == info.dashManifestUrl -> "application/dash+xml"
            hlsUrl != null || url.contains(".m3u8", ignoreCase = true) -> "application/x-mpegURL"
            url.contains(".m4a", ignoreCase = true) || url.contains(".mp4", ignoreCase = true) ->
                "audio/mp4"
            url.contains(".webm", ignoreCase = true) -> "audio/webm"
            else -> null
        }

        val headers = clientHeaders(info)

        Log.i(
            TAG,
            "resolved $videoId client=${info.clientInfo?.clientName} " +
                "dash=${info.containsDashFormats()} hls=${info.containsHlsUrl()}"
        )
        OneTubeStreamRefresh.noteClient(videoId, info.clientInfo?.clientName)
        if (withVideo) {
            MusicTrace.note("video", "$videoId client=${info.clientInfo?.clientName} every size=${mimeType == "application/dash+xml"}")
        }
        val resolved = ResolvedMusicStream(videoId, url, headers, mimeType)
        if (cache.size >= 64) cache.clear()
        cache[videoId] = resolved
        return resolved
    }

    /**
     * [resolve] for a song someone is waiting for. YouTube at times says no for a few minutes to songs it plays the
     * rest of the day, so unless its reason is a lasting one the song is quietly asked for again. [enough] ends that
     * early, when there is another way to play the song. What went wrong is noted.
     */
    suspend fun resolvePatiently(videoId: String, enough: () -> Boolean = { false }): ResolvedMusicStream {
        val tries = if (MusicAddonRegistry.isAddonTrack(videoId)) 2 else 3
        var attempt = 0
        while (true) {
            attempt++
            try {
                return withContext(Dispatchers.IO) { resolve(videoId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                MusicTrace.note("lookup", "failed $videoId, try $attempt of $tries: ${traceReason(failed)}")
                if (attempt >= tries || (failed as? MusicUnplayable)?.lasting == true || failed is MusicAddonTrackMissing || enough()) throw failed
            }
            delay(if (attempt == 1) 1_500L else 4_000L)
            forget(videoId)
        }
    }

    /** What failed, without anything that could be an address. */
    internal fun traceReason(error: Throwable): String {
        val message = error.message.orEmpty().lineSequence().firstOrNull().orEmpty()
        return if (message.isBlank() || "://" in message) error.javaClass.simpleName
        else "${error.javaClass.simpleName} ${message.take(120)}"
    }

    /** Drops every cached stream; used when playback keeps failing. */
    fun clearCache() = cache.clear()

    private val forgotten: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Drops [videoId]'s links (here and in the engine), so the next [resolve] looks it up anew. */
    fun forget(videoId: String) {
        cache.remove(videoId)
        forgotten += videoId
    }

    /**
     * Asks the addon that produced this row for its stream. The addon owns the URL and we cache
     * it exactly like a YouTube resolution, so repeated plays of the same row are free.
     */
    private fun resolveAddon(videoId: String): ResolvedMusicStream {
        val stream = MusicAddonRegistry.resolveStream(videoId).getOrThrow()
        val resolved = ResolvedMusicStream(
            videoId = videoId,
            url = stream.url,
            mimeType = stream.resolvedMimeType(),
            sourceName = stream.sourceName
        )
        if (cache.size >= 64) cache.clear()
        cache[videoId] = resolved
        return resolved
    }

    /**
     * Calls the blocking engine lookup on its own short-lived thread instead of Rx's shared
     * cached pool. Cancelling an Rx subscription interrupts that pool's thread, which poisons
     * OkHttp's connection setup for every later lookup on it ("fromNullable result is null").
     * Here a timeout interrupts only this throwaway thread and leaves the engine usable.
     */
    private fun lookupFormatInfo(
        manager: com.liskovsoft.mediaserviceinterfaces.ServiceManager,
        videoId: String,
        timeoutMs: Long,
        elapsedMs: () -> Long
    ): MediaItemFormatInfo {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MusicFormatLookup").apply { isDaemon = true }
        }
        try {
            val future = executor.submit<MediaItemFormatInfo?> {
                manager.mediaItemService.getFormatInfo(videoId)
            }
            val info = try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                future.cancel(true)
                Log.w(TAG, "lookup timed out for $videoId after ${elapsedMs()}ms")
                error("This track took too long to load. Try again.")
            } catch (e: ExecutionException) {
                val cause = e.cause ?: e
                if (cause.isTimeout()) {
                    Log.w(TAG, "lookup timed out for $videoId after ${elapsedMs()}ms")
                    error("This track took too long to load. Try again.")
                }
                throw IllegalStateException(friendlyLookupFailure(cause), cause)
            }
            return info ?: error("The music service didn't return an audio stream for this track. Try again.")
        } finally {
            executor.shutdownNow()
        }
    }

    private fun friendlyLookupFailure(error: Throwable): String {
        val name = error.javaClass.simpleName
        val message = error.message.orEmpty()
        val interrupted = error is InterruptedException ||
            error.cause is InterruptedException ||
            message.contains("Interrupted", ignoreCase = true)
        return when {
            interrupted -> "The music lookup was interrupted. Try again."
            message.contains("fromNullable", ignoreCase = true) || name.contains("NullPointer", ignoreCase = true) ->
                "The music service didn't return an audio stream for this track. Try again."
            message.isNotBlank() && message.none { it == '\n' } && message.length <= 140 && !message.startsWith("java.") -> message
            else -> "Couldn't load this track right now. Try again."
        }
    }

    private fun isShortLived(info: MediaItemFormatInfo): Boolean =
        !info.isLive && info.clientInfo?.clientName in SHORT_LIVED_CLIENTS

    private fun clientHeaders(info: MediaItemFormatInfo): Map<String, String> =
        info.clientInfo?.userAgent?.takeIf { it.isNotBlank() }?.let { mapOf("User-Agent" to it) }.orEmpty()

    private fun playable(info: MediaItemFormatInfo): Boolean {
        if (info.isUnplayable) return false
        // A client whose links YouTube refused this session (here or in OneTube's player).
        if (!info.isLive && OneTubeStreamRefresh.isRefused(info.clientInfo?.clientName)) return false
        return hasStreams(info)
    }

    private fun hasStreams(info: MediaItemFormatInfo): Boolean {
        // Any playable format counts for a guest (not signed in) account: DASH is preferred,
        // then HLS/DASH manifest or progressive URL formats. Clients that usually return 403
        // are still tried as a last resort; a refusal marks them and the bounded retry moves on.
        return info.containsDashFormats() ||
            info.containsHlsUrl() ||
            !info.dashManifestUrl.isNullOrBlank() ||
            !info.urlFormats.isNullOrEmpty()
    }

    private fun Throwable.isTimeout(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is TimeoutException) return true
            current = current.cause
        }
        return false
    }

    /**
     * Nuvio's local DASH manifest: it is generated by the engine, held by [YouTubeMpdServer] and
     * served over loopback, which is the only way to hand ExoPlayer a manifest too large for a
     * route.
     */
    private fun dashUrl(videoId: String, info: MediaItemFormatInfo): String? {
        if (!info.containsDashFormats()) return null
        val mpd = runCatching { info.createMpdStream()?.use { it.readBytes() } }.getOrNull()
        if (mpd == null || mpd.isEmpty()) return null
        // A dynamic manifest needs an availability time the DASH engine doesn't get; leave live
        // audio to HLS.
        if (mpd.toString(Charsets.UTF_8).contains("type=\"dynamic\"")) return null
        MusicCachedSongs.note(videoId, mpd, clientHeaders(info))
        // The player keeps manifests by address, so each lookup gets its own: with one address for all, a second lookup
        // would be answered with the first one's refused links.
        return runCatching { YouTubeMpdServer.publish(videoId, mpd, info.visitorCookie) + "?t=" + System.currentTimeMillis() }
            .getOrNull()
    }

    private fun unplayable(reason: String?): MusicUnplayable {
        val r = reason.orEmpty().lowercase()
        val lasting = listOf("age", "inappropriate", "country", "region", "private", "copyright", "removed", "terminated")
            .any { Regex("\\b$it").containsMatchIn(r) }
        return MusicUnplayable(friendlyReason(reason), lasting)
    }

    private fun friendlyReason(reason: String?): String {
        val r = reason.orEmpty().lowercase()
        return when {
            "age" in r || "confirm your age" in r || "inappropriate" in r ->
                "This track is age-restricted and can't be played here."
            "country" in r || "region" in r || "location" in r ->
                "This track isn't available in your country."
            "private" in r -> "This track is private."
            "copyright" in r -> "This track was removed over a copyright claim."
            "removed" in r || "terminated" in r ->
                "This track has been removed."
            "available" in r -> "YouTube isn't playing this track right now. Try again in a few minutes."
            "sign in" in r -> "Sign in to play this track."
            reason.isNullOrBlank() -> "This track can't be played."
            else -> reason
        }
    }
}
