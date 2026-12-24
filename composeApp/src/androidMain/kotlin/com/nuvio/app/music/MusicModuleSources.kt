package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.nuvio.app.music.engine.data.lyrics.LrcLib
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal enum class MusicSourceRole { SOURCE, LYRICS, INFO }

internal enum class MusicSourceState {
    /** The module's description cannot be used (a bad link or site). */
    BROKEN,

    /** The listener has not yet looked at the sites it can reach and allowed them. */
    NEEDS_REVIEW,

    /** Switched off in the Modules list. */
    OFF,

    /** Failed repeatedly, or was asked to wait; skipped until the pause ends. */
    PAUSED,

    /** Wants an output that can carry lossless audio, and the current one cannot. */
    WAITING_FOR_LOSSLESS,

    READY,
}

/** Everything the module's details need to show about how its service is doing. */
internal data class MusicSourceStatus(
    val moduleId: String,
    val state: MusicSourceState,
    val roles: List<MusicSourceRole>,
    /** The exact sites the module may reach, sorted. */
    val hosts: List<String>,
    /** The listener allowed this module before, and an update now reaches a site they have not seen. */
    val hostsChanged: Boolean,
    val lastAnswerAt: Long?,
    val lastFailure: MusicSourceFailure?,
    val lastDetail: String?,
    val lastFailureAt: Long?,
    val pausedUntil: Long?,
    val pauseReason: MusicSourceFailure?,
    val invalid: MusicSourceInvalid?,
)

/**
 * Source modules: web services a module points at, called for songs, lyrics and song facts. Everything goes through
 * the same pieces the add-on system uses ([MusicAddonStream], [MusicAddonTrack], [TrackMatcher], the resolver's
 * [ResolvedMusicStream]) so a song from a module plays like any other.
 *
 * The listener's module order decides who is asked first. A module is only called when it is switched on in the
 * Modules list, it was allowed once ([approveHosts], from the status view), and it is not paused. A call never
 * waits more than 12 seconds, and a module can only ever be told a song's title, artist, album, length and id.
 */
internal object MusicModuleSources {
    private const val TAG = "MusicModuleSources"
    private const val PREFS = "music_module_sources"
    private const val STREAM_TTL_MS = 4 * 60 * 1000L
    private const val MISS_TTL_MS = 2 * 60 * 1000L
    private const val MEMO_LIMIT = 128

    val kinds: Set<String> = MusicSourceManifestParser.SERVICE_KINDS

    /** Modules that ask to go before Monochrome and the add-ons. */
    val FIRST: Set<MusicSourcePlacement> = setOf(MusicSourcePlacement.FIRST)

    /** The default: with the add-ons, before YouTube while "prefer add-on sources" is on. */
    val WITH_ADDONS: Set<MusicSourcePlacement> = setOf(MusicSourcePlacement.AFTER_ADDONS)

    /** Modules that only play a song once every other way has failed. */
    val ONLY_FALLBACK: Set<MusicSourcePlacement> = setOf(MusicSourcePlacement.FALLBACK)

    /** After YouTube failed with no add-on tier before it: the default modules and the fallback ones together, in order. */
    val WITH_ADDONS_OR_FALLBACK: Set<MusicSourcePlacement> = setOf(MusicSourcePlacement.AFTER_ADDONS, MusicSourcePlacement.FALLBACK)

    private val started = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    /** How each module has been doing. */
    val health = MusicModuleSourceHealth(System::currentTimeMillis)

    private val engine = MusicModuleSourceEngine(MusicSafeFetcher(MusicModuleSourceHttp), health, System::currentTimeMillis)

    @Volatile
    private var review = MusicSourceReview(MusicMemoryReviewStore())

    private val _reviewChanges = MutableStateFlow(0L)

    /** Goes up when a module's sites are allowed. */
    val reviewChanges: StateFlow<Long> = _reviewChanges.asStateFlow()

    private class Cached(val updatedAt: Long, val kinds: List<String>, val name: String, val parse: MusicSourceParse)

    private val parsed = ConcurrentHashMap<String, Cached>()

    private class Memo(val revision: Long, val at: Long, val stream: ResolvedMusicStream?)

    private val memos = ConcurrentHashMap<String, Memo>()

    /**
     * Registers the kinds this stage handles with the module manager and opens the list of sites the listener has
     * allowed. Safe to call from any thread, any number of times; [MusicModuleHost.init] calls it.
     */
    fun init(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        appContext = app
        review = MusicSourceReview(PrefsReviewStore(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)))
        MusicModuleHost.registerKinds(kinds)
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            MusicModuleHost.installed.collect { list ->
                val ids = list.map { it.id }.toSet()
                parsed.keys.filter { it !in ids }.forEach { parsed.remove(it); health.forget(it) }
            }
        }
    }

    // ---- songs ----

    /**
     * A stream for [song] from the modules whose manifest places them in [placements], in the listener's module
     * order, or null. Never for a video, a local file or a song from WebDAV, Navidrome or an add-on: a module is not
     * a way to play the listener's own files. Waits at most 12 seconds.
     */
    suspend fun resolve(song: Song, placements: Set<MusicSourcePlacement>): ResolvedMusicStream? {
        if (!started.get() || song.isVideo || song.title.isBlank()) return null
        if (song.localUri != null || song.localPath != null || isElsewhere(song.videoId)) return null
        val services = servicesFor(MusicModuleKinds.SOURCE).filter { it.placement in placements && it.playsSongs }
        if (services.isEmpty() || !online()) return null

        val revision = MusicModuleHost.revision.value
        val key = "${song.videoId}|${placements.sorted().joinToString(",")}"
        val now = System.currentTimeMillis()
        memos[key]?.let { memo ->
            val ttl = if (memo.stream != null) STREAM_TTL_MS else MISS_TTL_MS
            if (memo.revision == revision && now - memo.at < ttl) return memo.stream
        }

        val hit = engine.stream(
            services = services,
            query = MusicSourceQuery.of(song),
            saving = MusicSettings.dataSaverActive.value,
            losslessOutput = MusicLosslessOutput.capable,
        )
        val stream = hit?.let {
            Log.i(TAG, "playing from module ${it.service.moduleId}")
            ResolvedMusicStream(
                videoId = song.videoId,
                url = it.stream.url,
                mimeType = it.stream.resolvedMimeType(),
                sourceName = it.service.name,
            )
        }
        if (memos.size >= MEMO_LIMIT) memos.clear()
        memos[key] = Memo(revision, System.currentTimeMillis(), stream)
        return stream
    }

    /** Lyrics from the lyrics modules, the source's name and the lines, or null. Asked after Nuvio's own providers found nothing. */
    suspend fun lyrics(song: Song): Pair<String, List<LyricLine>>? {
        if (!started.get() || song.title.isBlank()) return null
        val services = servicesFor(MusicModuleKinds.LYRICS).filter { it.hasLyrics }
        if (services.isEmpty() || !online()) return null
        val hit = engine.lyrics(services, MusicSourceQuery.of(song)) ?: return null
        val lines = linesOf(hit.lyrics) ?: return null
        return hit.service.name to lines
    }

    /** Facts about [song] from the song-info modules, each from the first module that knew it, or null. */
    suspend fun songInfo(song: Song): MusicSongInfo? {
        if (!started.get() || song.title.isBlank()) return null
        val services = servicesFor(MusicModuleKinds.INFO).filter { it.hasInfo }
        if (services.isEmpty() || !online()) return null
        return engine.info(services, MusicSourceQuery.of(song))
    }

    // ---- status for the module's details ----

    fun isSourceModule(module: InstalledModule): Boolean = module.kinds.any { it in kinds }

    /** How a source module is doing, or null for a module that is not a source, lyrics or song-info module. */
    fun statusOf(module: InstalledModule): MusicSourceStatus? {
        if (!isSourceModule(module)) return null
        val snapshot = health.snapshot(module.id)
        val roles = rolesOf(module)
        val common = MusicSourceStatus(
            moduleId = module.id,
            state = MusicSourceState.READY,
            roles = roles,
            hosts = emptyList(),
            hostsChanged = false,
            lastAnswerAt = snapshot.lastAnswerAt,
            lastFailure = snapshot.lastFailure,
            lastDetail = snapshot.lastDetail,
            lastFailureAt = snapshot.lastFailureAt,
            pausedUntil = health.pausedUntil(module.id),
            pauseReason = snapshot.pauseReason,
            invalid = null,
        )
        return when (val result = parseOf(module)) {
            null -> common.copy(state = MusicSourceState.BROKEN, invalid = MusicSourceInvalid.NOT_JSON)
            is MusicSourceParse.Invalid -> common.copy(state = MusicSourceState.BROKEN, invalid = result.reason)
            is MusicSourceParse.Ok -> {
                val service = result.service
                val approved = review.isApproved(module.id, service.hosts)
                val state = when {
                    !approved -> MusicSourceState.NEEDS_REVIEW
                    !module.enabled -> MusicSourceState.OFF
                    health.isPaused(module.id) -> MusicSourceState.PAUSED
                    service.playsSongs && service.requiresLossless && !MusicLosslessOutput.capable -> MusicSourceState.WAITING_FOR_LOSSLESS
                    else -> MusicSourceState.READY
                }
                common.copy(
                    state = state,
                    roles = roles,
                    hosts = service.hosts.sorted(),
                    hostsChanged = review.hostsChanged(module.id, service.hosts),
                )
            }
        }
    }

    /** The listener looked at the sites a module can reach and allowed them. */
    fun approveHosts(moduleId: String) {
        val module = MusicModuleHost.find(moduleId) ?: return
        val service = (parseOf(module) as? MusicSourceParse.Ok)?.service ?: return
        review.approve(moduleId, service.hosts)
        _reviewChanges.value = _reviewChanges.value + 1
    }

    /** The listener asked to try a paused module again now. */
    fun retryNow(moduleId: String) {
        health.resume(moduleId)
        memos.clear()
    }

    // ---- internals ----

    private fun rolesOf(module: InstalledModule): List<MusicSourceRole> = buildList {
        if (MusicModuleKinds.SOURCE in module.kinds) add(MusicSourceRole.SOURCE)
        if (MusicModuleKinds.LYRICS in module.kinds) add(MusicSourceRole.LYRICS)
        if (MusicModuleKinds.INFO in module.kinds) add(MusicSourceRole.INFO)
    }

    /** The switched-on modules of [kind], in the listener's order, that describe a usable service and were allowed. */
    private fun servicesFor(kind: String): List<MusicSourceService> =
        MusicModuleHost.enabledOfKind(kind).mapNotNull { module ->
            val service = (parseOf(module) as? MusicSourceParse.Ok)?.service ?: return@mapNotNull null
            if (!review.isApproved(module.id, service.hosts)) return@mapNotNull null
            service
        }

    private fun parseOf(module: InstalledModule): MusicSourceParse? {
        parsed[module.id]?.let { cached ->
            if (cached.updatedAt == module.updatedAt && cached.kinds == module.kinds && cached.name == module.name) return cached.parse
        }
        val bytes = MusicModuleHost.readFile(module.id, "manifest.json") ?: return null
        val result = MusicSourceManifestParser.parse(module.id, module.name, module.kinds, bytes.toString(Charsets.UTF_8))
        parsed[module.id] = Cached(module.updatedAt, module.kinds, module.name, result)
        return result
    }

    private fun isElsewhere(videoId: String): Boolean =
        videoId.startsWith("local:") || videoId.startsWith("webdav:") || videoId.startsWith("navidrome:") ||
            MusicAddonRegistry.isAddonTrack(videoId)

    /** False while the phone has no network at all; modules are then left alone, and their health is not touched. */
    private fun online(): Boolean {
        val manager = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        return runCatching {
            val caps = manager.getNetworkCapabilities(manager.activeNetwork)
            caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private val TimeMark = Regex("\\[[^\\]]*]")

    /** Timed lyrics when they parse, otherwise the text line by line with no timing. */
    private fun linesOf(lyrics: MusicLyricsText): List<LyricLine>? {
        if (lyrics.synced) {
            LrcLib.parseLrc(lyrics.text).takeIf { lines -> lines.any { it.text.isNotBlank() } }?.let { return it }
        }
        val plain = lyrics.text.lineSequence()
            .map { TimeMark.replace(it, "").trim() }
            .filter { it.isNotEmpty() }
            .map { LyricLine(0L, it) }
            .toList()
        return plain.takeIf { it.isNotEmpty() }
    }

    private class PrefsReviewStore(private val prefs: SharedPreferences) : MusicSourceReviewStore {
        override fun read(moduleId: String): Set<String>? = prefs.getStringSet("approved:$moduleId", null)?.toSet()

        override fun write(moduleId: String, hosts: Set<String>) {
            prefs.edit().putStringSet("approved:$moduleId", hosts.toSet()).apply()
        }
    }
}
