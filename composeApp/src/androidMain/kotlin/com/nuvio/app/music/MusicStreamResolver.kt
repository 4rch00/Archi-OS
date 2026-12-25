package com.nuvio.app.music

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MimeTypes
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData
import com.nuvio.app.music.LegacyAccountScope
import com.nuvio.app.music.LegacyAccountScopes
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.OneTubeStreamRefresh
import com.nuvio.app.youtube.YouTubeMpdServer
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay

/** YouTube says a song cannot be played. [lasting] when asking again would not change that. */
internal class MusicUnplayable(message: String, val lasting: Boolean) : IllegalStateException(message)

/** A stream URL for one track, resolved through the YouTube engine this app already ships. */
data class ResolvedMusicStream(
    val videoId: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    /** The container also holds video, so export must keep only the audio track. */
    val carriesVideo: Boolean = false,
    /**
     * Cache span key of the completed download. Set when the stream is the one the download
     * actually stored, so export reads it off disk instead of asking the network again.
     */
    val cacheKey: String? = null,
    /** The addon that served this stream, when it came from one; null for YouTube. */
    val sourceName: String? = null,
    val lookedUpAt: Long = SystemClock.elapsedRealtime(),
    /** A plain audio link: it has no picture, so a music video must not be handed it. */
    val audioOnly: Boolean = false,
) {
    /** YouTube's stream links stop working after a few hours. */
    val isFresh: Boolean get() = SystemClock.elapsedRealtime() - lookedUpAt < 20 * 60 * 1000L
}

/**
 * Resolves audio streams for the Music section.
 *
 * The section's catalogue and search results come from BitChord's InnerTube client (the files
 * under `com.nuvio.app.music.engine`, ported under GPL-3.0). Playback stays on Nuvio's own YouTube
 * engine so the app keeps one sign-in, one set of client fallbacks and the same stream handling
 * as the YouTube section.
 */
object MusicStreamResolver {
    private const val TAG = "MusicStream"
    private const val MAX_CLIENT_SWITCHES = 5
    /** Addon URLs are signed by their server; assume a shorter life than YouTube's. */
    private const val ADDON_STREAM_TTL_MS = 4 * 60 * 1000L

    /**
     * Clients whose plain stream URLs usually answer 403. The engine steps through the others
     * when one of these comes back without playable formats.
     */
    private val BROKEN_CLIENTS = setOf(
        "WEB", "WEB_CREATOR", "WEB_REMIX", "WEB_EMBEDDED_PLAYER", "MWEB",
        "ANDROID_VR", "iOS", "TVHTML5_SIMPLY_EMBEDDED_PLAYER"
    )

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
        MusicTrace.init(app)
        pickPrefs = app.getSharedPreferences(PICK_PREFS, Context.MODE_PRIVATE)
        sticky = pickPrefs?.getString(PICK_KEY, null)?.takeIf { it.isNotBlank() }
        // MediaServiceCore reads its prefs through this singleton, so it must exist first.
        GlobalPreferences.instance(app)
        runCatching { com.nuvio.app.youtube.YouTubeContentRegion.apply() }
        runCatching {
            // VLC's adaptive HLS path crashes on YouTube manifests; same guard as the YouTube tab.
            MediaServiceData.instance().setFormatEnabled(MediaServiceData.FORMATS_EXTENDED_HLS, false)
        }
        MusicMonochrome.init(app)
        MusicInnertubeXStreams.init(app)
        initialized = true
    }

    /**
     * A lossless Monochrome stream for [song], or null when the source is off or has nothing. Also null while
     * Data saver is saving on mobile data: a lossless file is many times the size of the Low tier, and a null
     * here sends the player on to the normal stream, which the Data saver quality cap holds to Low.
     */
    suspend fun resolveLossless(song: com.nuvio.app.music.engine.data.model.Song): ResolvedMusicStream? {
        if (!MusicMonochrome.enabled) return null
        if (MusicSettings.dataSaverActive.value) return null
        cached(song.videoId)?.takeIf { it.sourceName == "Monochrome" }?.let { return it }
        val stream = MusicMonochrome.resolve(
            videoId = song.videoId,
            title = song.title,
            artist = song.artist,
            durationMs = com.nuvio.app.music.engine.data.sources.TrackMatcher
                .secondsOf(song.durationText)?.let { it * 1000L },
            album = song.albumName,
        ) ?: return null
        if (cache.size >= 64) cache.clear()
        cache[song.videoId] = stream
        return stream
    }

    // ---- one song from a source the listener picked ----

    @Volatile
    private var forced: ForcedProvider? = null

    /**
     * The source the listener last picked, for any song: the next songs try it first too, and a song it has nothing
     * for plays from the usual source without losing the choice. It lasts until they pick another.
     */
    @Volatile
    private var sticky: String? = null

    private const val PICK_PREFS = "music_source_pick"
    private const val PICK_KEY = "picked"
    private var pickPrefs: android.content.SharedPreferences? = null

    /** The source the listener last picked, kept across songs and across launches; null when none was picked. */
    val pickedProviderId: String? get() = sticky

    private val _missed = MutableStateFlow<SourceMiss?>(null)

    /** Set when the picked source had nothing for a song, so the screens and the player can say so. */
    internal val missed: StateFlow<SourceMiss?> = _missed.asStateFlow()

    /** The miss recorded for [videoId], or null. */
    internal fun missFor(videoId: String): SourceMiss? = _missed.value?.takeIf { it.videoId == videoId }

    /**
     * How long a source that was not the listener's pick is waited for once the pick has missed. Lossless lookups can
     * take ten seconds or more, and giving up early plays the lossy copy of a song that a lossless source has.
     */
    private const val FALLBACK_WAIT_MS = 15_000L

    private fun isLosslessSource(providerId: String): Boolean =
        providerId == MusicProviderIds.MONOCHROME ||
            MusicProviderIds.addonConfigId(providerId)
                ?.let { id -> MusicAddonRegistry.configs.value.firstOrNull { it.id == id }?.requiresLossless } == true

    /** [song] on [providerId]: the lookup already running or answered, or a new one. Never throws. */
    private fun lookupFrom(song: Song, providerId: String) =
        MusicSourceProbe.lookup(song.videoId, providerId) {
            try {
                withContext(Dispatchers.IO) { resolveFrom(providerId, song) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Log.w(TAG, "source $providerId failed for ${song.videoId}: ${failed.javaClass.simpleName}")
                null
            }
        }

    /** Starts looking [song] up on each of [providerIds] but YouTube, for the marks next to the sources. */
    fun checkSources(song: Song, providerIds: List<String>) {
        providerIds.filter { it != MusicProviderIds.YOUTUBE }.forEach { lookupFrom(song, it) }
    }

    private fun dropPick() {
        sticky = null
        forced = null
        _missed.value = null
        pickPrefs?.edit()?.remove(PICK_KEY)?.apply()
    }

    private fun addonsForPick(): List<ProviderAddon> =
        MusicAddonRegistry.configs.value.map { ProviderAddon(it.id, it.displayName, it.enabled, it.requiresLossless) }

    private fun labelOf(providerId: String): String = when {
        providerId == MusicProviderIds.YOUTUBE -> MusicProviderIds.YOUTUBE_LABEL
        providerId == MusicProviderIds.MONOCHROME -> MusicProviderIds.MONOCHROME_LABEL
        else -> addonsForPick().firstOrNull { MusicProviderIds.addon(it.id) == providerId }?.name ?: providerId
    }

    /** Streams resolved for a forced choice. Kept apart from [cache] so downloads and prefetch never pick them up. */
    private val forcedStreams = ConcurrentHashMap<String, ResolvedMusicStream>()

    /**
     * The sources [song] can be played from, for Stream Info's "Try another source". Empty when there is
     * nothing to switch between: a local, downloaded, WebDAV or Navidrome song, or a song with only
     * one possible source.
     */
    fun providerOptionsFor(song: Song): List<MusicStreamProvider> {
        val downloaded = MusicDownloads.state.value.entry(song.videoId)?.status == MusicDownloadStatus.COMPLETE
        return streamProviderOptions(
            videoId = song.videoId,
            isVideo = song.isVideo,
            isLocal = song.localUri != null || downloaded,
            monochromeOn = MusicMonochrome.enabled,
            dataSaverActive = MusicSettings.dataSaverActive.value,
            addons = addonsForPick(),
        )
    }

    /**
     * Plays [videoId] from [providerId] the next time it is resolved, and the songs after it too, until another source is
     * picked.
     */
    fun forceProvider(videoId: String, providerId: String) {
        forced?.takeIf { it.videoId != videoId }?.let { forcedStreams.remove(it.videoId) }
        forced = ForcedProvider(videoId, providerId)
        sticky = providerId
        _missed.value = null
        pickPrefs?.edit()?.putString(PICK_KEY, providerId)?.apply()
        MusicSourceProbe.forget(videoId, providerId)
        forcedStreams.remove(videoId)
    }

    /** The provider forced for [videoId], or null when none is. */
    fun forcedProviderId(videoId: String): String? = forcedProviderFor(forced, videoId)

    /** Drops a forced choice made for a song other than [playingVideoId]; the song moved on. */
    fun releaseForcedExcept(playingVideoId: String) {
        val stale = forced?.takeIf { forcedProviderIsStale(it, playingVideoId) } ?: return
        forced = null
        forcedStreams.remove(stale.videoId)
    }

    /**
     * The stream [song] plays from when a source was forced for it, or null when none was (the caller then
     * resolves as usual) or the forced source had nothing. A source that fails is dropped, so the song plays
     * from wherever it would have.
     */
    suspend fun resolveForced(song: Song): ResolvedMusicStream? {
        releaseForcedExcept(song.videoId)
        val providerId = pickedProviderFor(forced, sticky, song.videoId) ?: return null
        when (pickState(providerId, MusicMonochrome.enabled, MusicSettings.dataSaverActive.value, addonsForPick())) {
            PickState.GONE -> {
                dropPick()
                return null
            }
            PickState.PAUSED -> return null
            PickState.READY -> Unit
        }
        val chain = pickChain(
            providerId,
            MusicMonochrome.enabled && !MusicSettings.dataSaverActive.value,
            addonsForPick(),
        )
        // Every source in the chain is asked at once and the answers are read in order, the pick first: a miss
        // then costs only as long as the slowest answer needed, not all of them added up.
        val pending = chain.map { id -> id to if (id == MusicProviderIds.YOUTUBE) null else lookupFrom(song, id) }
        var stream: ResolvedMusicStream? = null
        var playedFrom: String? = null
        for ((id, lookup) in pending) {
            val found = try {
                when {
                    lookup == null -> withContext(Dispatchers.IO) { resolveFrom(id, song) }
                    id == providerId -> lookup.await()
                    else -> withTimeoutOrNull(FALLBACK_WAIT_MS) { lookup.await() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Log.w(TAG, "forced source $id failed for ${song.videoId}: ${failed.javaClass.simpleName}")
                null
            }
            if (found != null) {
                stream = found
                playedFrom = id
                break
            }
        }
        if (stream == null || playedFrom == null) {
            Log.i(TAG, "forced source $providerId had nothing for ${song.videoId}; using the usual one")
            forced = null
            // an addon's song that YouTube has no copy of plays from its addon, which is worth saying too
            if (providerId != MusicProviderIds.YOUTUBE || MusicAddonRegistry.isAddonTrack(song.videoId)) {
                _missed.value = SourceMiss(song.videoId, providerId, labelOf(providerId), isLosslessSource(providerId))
            }
            return null
        }
        _missed.value = if (playedFrom == providerId) {
            null
        } else {
            Log.i(TAG, "$providerId had nothing for ${song.videoId}; playing from $playedFrom")
            SourceMiss(song.videoId, providerId, labelOf(providerId), isLosslessSource(providerId), labelOf(playedFrom))
        }
        forcedStreams.clear()
        forcedStreams[song.videoId] = stream
        return stream
    }

    private suspend fun resolveFrom(providerId: String, song: Song): ResolvedMusicStream? {
        val videoId = song.videoId
        return when {
            providerId == MusicProviderIds.YOUTUBE && MusicAddonRegistry.isAddonTrack(videoId) -> {
                // YouTube does not know an addon's id: its copy is found by title and artist and played under the song's
                // own id, named so the player shows where it really comes from
                val copy = YtMusicRepository.songOnYouTube(song) ?: return null
                forget(copy.videoId)
                resolve(copy.videoId).takeIf { it.sourceName == null }
                    ?.copy(videoId = videoId, sourceName = MusicProviderIds.YOUTUBE_LABEL)
            }
            providerId == MusicProviderIds.YOUTUBE -> {
                // the cache may hold a lossless link from before; ask YouTube anew
                forget(videoId)
                resolve(videoId).takeIf { it.sourceName == null }
            }
            providerId == MusicProviderIds.MONOCHROME -> {
                if (!MusicMonochrome.enabled) return null
                MusicMonochrome.resolve(
                    videoId = videoId,
                    title = song.title,
                    artist = song.artist,
                    durationMs = com.nuvio.app.music.engine.data.sources.TrackMatcher
                        .secondsOf(song.durationText)?.let { it * 1000L },
                    album = song.albumName,
                    patient = true,
                )
            }
            else -> {
                val configId = MusicProviderIds.addonConfigId(providerId) ?: return null
                // the addon the song came from is asked for that very track, not searched for one like it
                val own = MusicAddonRegistry.parseTrackKey(videoId)?.first == configId
                val stream = if (own) {
                    MusicAddonRegistry.resolveStream(videoId, ignoreOutputCheck = true).getOrNull()
                } else {
                    MusicAddonRegistry.substitute(song, onlyConfigId = configId)
                } ?: return null
                ResolvedMusicStream(
                    videoId = videoId,
                    url = stream.url,
                    mimeType = stream.resolvedMimeType(),
                    sourceName = stream.sourceName,
                    audioOnly = true,
                )
            }
        }
    }

    /**
     * The stream the song is playing from right now, for Stream Info: the forced one when there is one,
     * otherwise the cached lookup. Null once the link has expired.
     */
    fun activeStream(videoId: String): ResolvedMusicStream? =
        forcedStreams[videoId]?.takeIf { it.isFresh } ?: cached(videoId)

    /** A cached, still-valid stream for [videoId], if there is one. */
    fun cached(videoId: String): ResolvedMusicStream? =
        cache[videoId]?.takeIf { stream ->
            // Monochrome links expire fast, like addon links.
            val ttl = if (MusicAddonRegistry.isAddonTrack(videoId) || stream.sourceName == "Monochrome") {
                ADDON_STREAM_TTL_MS
            } else {
                20 * 60 * 1000L
            }
            SystemClock.elapsedRealtime() - stream.lookedUpAt < ttl
        }

    /**
     * Blocking; call from an IO dispatcher. A music video asks with [withVideo]: it needs the engine's own manifest, which
     * carries the picture, and never the plain audio link a song is played from.
     */
    fun resolve(videoId: String, withVideo: Boolean = false): ResolvedMusicStream {
        // the small file with picture and sound together is fine for a song, but it is never sharper than 360p
        val known = cached(videoId)
        known?.takeIf { !withVideo || it.mimeType == "application/dash+xml" }?.let { return it }
        if (MusicAddonRegistry.isAddonTrack(videoId)) return resolveAddon(videoId)
        val context = appContext ?: error("MusicStreamResolver.init() has not been called")
        // InnertubeX first; a song it can't give a plain link for, or one the player just refused, goes on to the usual lookup
        if (!withVideo && MusicInnertubeXStreams.enabled && videoId !in forgotten) {
            val viaInnertubeX = runCatching { runBlocking(Dispatchers.IO) { MusicInnertubeXStreams.resolve(videoId) } }.getOrNull()
            if (viaInnertubeX != null) {
                if (cache.size >= 64) cache.clear()
                cache[videoId] = viaInnertubeX
                return viaInnertubeX
            }
        }
        // Music has its own YouTube sign-in. Make the engine hold Music's profiles before asking
        // for the stream; otherwise it resolves with whichever profile OneTube used last.
        val manager = LegacyAccountScopes.engine(context, LegacyAccountScope.MUSIC)

        // The engine keeps the last video's links too; after a refusal they must not come back.
        if (forgotten.remove(videoId) || (withVideo && known != null)) runCatching { manager.invalidatePlaybackCache() }
        runCatching { manager.resetPlaybackClient() }
        var info = manager.mediaItemService.getFormatInfoObserve(videoId).blockingFirst()
        var attempts = 0
        while (!playable(info) && attempts++ < MAX_CLIENT_SWITCHES) {
            Log.i(TAG, "client ${info.clientInfo?.clientName} gave no playable formats for $videoId; switching")
            runCatching { manager.switchNextClientNow() }
            info = manager.mediaItemService.getFormatInfoObserve(videoId).blockingFirst()
        }
        if (info.isUnplayable) {
            MusicTrace.note("lookup", "refused $videoId client=${info.clientInfo?.clientName}: ${info.playabilityReason.orEmpty().take(120)}")
            throw unplayable(info.playabilityReason)
        }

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
        MusicTrace.note("classic", "ok $videoId client=${info.clientInfo?.clientName}")
        if (withVideo) MusicTrace.note("video", "$videoId every size=${mimeType == "application/dash+xml"}")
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
     * A single progressive audio stream suitable for writing to a file, or null when the track
     * only offers segmented formats. Export uses this: the download cache holds DASH byte ranges,
     * which cannot be reassembled into a playable file.
     */
    fun resolveFileStream(videoId: String): ResolvedMusicStream? {
        if (MusicAddonRegistry.isAddonTrack(videoId)) {
            val stream = MusicAddonRegistry.resolveStream(videoId).getOrNull() ?: return null
            val mimeType = stream.resolvedMimeType()
            if (mimeType?.startsWith("audio/") != true) return null
            return ResolvedMusicStream(
                videoId = videoId,
                url = stream.url,
                mimeType = mimeType,
                sourceName = stream.sourceName ?: MusicAddonRegistry.sourceName(videoId)
            )
        }
        val context = appContext ?: return null
        val manager = LegacyAccountScopes.engine(context, LegacyAccountScope.MUSIC)
        runCatching { manager.resetPlaybackClient() }
        var info = manager.mediaItemService.getFormatInfoObserve(videoId).blockingFirst()
        var attempts = 0
        while (!info.containsUrlFormats() && attempts++ < MAX_CLIENT_SWITCHES) {
            runCatching { manager.switchNextClientNow() }
            info = manager.mediaItemService.getFormatInfoObserve(videoId).blockingFirst()
        }
        val headers = info.clientInfo?.userAgent?.takeIf { it.isNotBlank() }
            ?.let { mapOf("User-Agent" to it) }
            .orEmpty()

        MusicExporter.ExportAttempt.note(
            "formats: url=${info.urlFormats?.size ?: 0} " +
                "adaptive=${info.adaptiveFormats?.size ?: 0} " +
                "dash=${info.dashManifestUrl != null} hls=${info.hlsManifestUrl != null} " +
                "unplayable=${info.isUnplayable} client=${info.clientInfo?.clientName}"
        )

        val progressive = info.urlFormats
            .orEmpty()
            .firstOrNull { !it.url.isNullOrBlank() }
        if (progressive != null) {
            MusicExporter.ExportAttempt.note("chose urlFormat ${progressive.mimeType} (may carry video)")
            return ResolvedMusicStream(
                videoId = videoId,
                url = progressive.url!!,
                headers = headers,
                mimeType = progressive.mimeType,
                carriesVideo = progressive.mimeType?.startsWith("video/") == true,
            )
        }

        // No combined stream: YouTube offers the audio as an adaptive track. It is one URL with
        // byte ranges (the DASH profile is isoff-on-demand), so the whole file can be fetched with
        // a plain GET — that is what export needs.
        val adaptive = bestAdaptiveAudio(info.adaptiveFormats.orEmpty())
        MusicExporter.ExportAttempt.note(
            "adaptive pick: ${adaptive?.mimeType} bitrate=${adaptive?.bitrate} otf=${adaptive?.isOtf} " +
                "candidates=" + info.adaptiveFormats.orEmpty()
                    .joinToString { "${it.mimeType}/${it.bitrate}/otf=${it.isOtf}/url=${!it.url.isNullOrBlank()}" }
                    .take(600)
        )
        if (adaptive == null) return null
        return ResolvedMusicStream(
            videoId = videoId,
            url = adaptive.url!!,
            headers = headers,
            mimeType = adaptive.mimeType
        )
    }

    /** The highest-bitrate audio-only adaptive track, ignoring video and post-live streams. */
    private fun bestAdaptiveAudio(formats: List<MediaFormat>): MediaFormat? =
        formats
            .filter { info ->
                !info.url.isNullOrBlank() &&
                    (info.mimeType ?: "").startsWith("audio/") &&
                    info.formatType != MediaFormat.FORMAT_TYPE_SABR &&
                    !info.isOtf
            }
            .maxByOrNull { it.bitrate?.toIntOrNull() ?: 0 }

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
            sourceName = stream.sourceName ?: MusicAddonRegistry.sourceName(videoId)
        )
        if (cache.size >= 64) cache.clear()
        cache[videoId] = resolved
        return resolved
    }

    private fun clientHeaders(info: MediaItemFormatInfo): Map<String, String> =
        info.clientInfo?.userAgent?.takeIf { it.isNotBlank() }?.let { mapOf("User-Agent" to it) }.orEmpty()

    private fun playable(info: MediaItemFormatInfo): Boolean {
        if (info.isUnplayable) return false
        if (!info.isLive && info.clientInfo?.clientName in BROKEN_CLIENTS) return false
        // A client whose links YouTube refused this session (here or in OneTube's player).
        if (!info.isLive && OneTubeStreamRefresh.isRefused(info.clientInfo?.clientName)) return false
        if (info.isLive) {
            return info.containsHlsUrl() || !info.dashManifestUrl.isNullOrBlank() || info.containsUrlFormats()
        }
        return info.containsDashFormats()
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
        val manifest = mpd.toString(Charsets.UTF_8)
        if (manifest.contains("type=\"dynamic\"")) return null
        MusicSongCache.note(videoId, MusicSongCache.addressesIn(manifest), clientHeaders(info))
        return runCatching { YouTubeMpdServer.publish(videoId, mpd) }.getOrNull()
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
