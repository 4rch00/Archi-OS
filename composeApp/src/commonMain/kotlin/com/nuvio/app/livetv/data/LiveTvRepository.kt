package com.nuvio.app.livetv.data

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.livetv.model.AddonChannelSource
import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgChannelEntry
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.EpgSourceChannels
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvLoadReport as LIVE_REPORT
import com.nuvio.app.livetv.model.CatchupInfo
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.model.PlaylistAccount
import com.nuvio.app.livetv.model.PlaylistGroupOrder
import com.nuvio.app.livetv.platform.LiveTvBackground
import com.nuvio.app.livetv.platform.LiveTvDataReader
import com.nuvio.app.livetv.platform.LiveTvDataWriter
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.platform.LiveTvSeries
import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonObject
import com.nuvio.app.livetv.platform.jsonString
import com.nuvio.app.livetv.platform.liveTvJson
import com.nuvio.app.livetv.platform.showLiveTvNotice
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.engine.data.platformMd5Hex
import com.nuvio.app.music.engine.data.platformSha1Hex
import com.nuvio.app.music.musicRandomId
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.floor
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

data class LiveTvStatus(
    val loading: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val loadedOnce: Boolean = false,
    /** Busy, but nothing worth announcing (reading the saved channels at start-up). */
    val quiet: Boolean = false
)

class LiveTvRepository(
    private val prefs: LiveTvPreferences,
    private val guideDb: EpgStore,
    private val profile: LiveTvProfile = LiveTvProfile()
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    private fun activeProfileId(): Int =
        runCatching { profile.activeProfileId.value }.getOrDefault(1)

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    /** "used/max MB" from the platform's native memory stats (real RSS/footprint on iOS). */
    private fun memoryLabel(): String {
        val used = LiveTvPlatform.memoryUsedBytes()
        val max = LiveTvPlatform.memoryMaxBytes()
        return "${used / 1048576}/${max / 1048576} MB"
    }

    private val mutex = Mutex()

    private val http: HttpClient = HttpClient(createMusicHttpClientEngine()) {
        install(HttpTimeout) {
            connectTimeoutMillis = 20_000
            socketTimeoutMillis = 90_000
            requestTimeoutMillis = 10 * 60_000L
        }
        // Keep cookies between Live TV requests like a browser or VLC does: providers hand out
        // session/load-balancer cookies and expect them back on the next playlist or guide call.
        install(HttpCookies)
        expectSuccess = false
        // Redirects are followed explicitly in httpGetFollowingRedirects: Ktor's redirect plugin
        // refuses HTTPS -> HTTP downgrades (common on IPTV panels) and mishandles query-only
        // Location values (it resolves them against the parent directory instead of the path).
        followRedirects = false
    }

    private val _channels = MutableStateFlow<List<LiveChannel>>(emptyList())
    val channels: StateFlow<List<LiveChannel>> = _channels.asStateFlow()

    /** Programs keyed by [LiveChannel.key], sorted by start. Offset is not applied here. */
    private val _programs = MutableStateFlow<Map<String, List<EpgProgram>>>(emptyMap())
    val programs: StateFlow<Map<String, List<EpgProgram>>> = _programs.asStateFlow()

    /** Channel key -> the guide channel picked automatically (shown in Assign EPG). */
    private val _autoMatches = MutableStateFlow<Map<String, EpgAssignment>>(emptyMap())
    val autoMatches: StateFlow<Map<String, EpgAssignment>> = _autoMatches.asStateFlow()

    /** Every loaded EPG source with its channel list (for "Change EPG"). */
    private val _epgSources = MutableStateFlow<List<EpgSourceChannels>>(emptyList())
    val epgSources: StateFlow<List<EpgSourceChannels>> = _epgSources.asStateFlow()

    private val _status = MutableStateFlow(LiveTvStatus())
    val status: StateFlow<LiveTvStatus> = _status.asStateFlow()

    private var initialized = false
    /** The start-up update check has run (later checks may start). */
    @Volatile private var firstCheckDone = false

    /** Loads cached data immediately, then refreshes anything older than the configured interval. */
    fun ensureLoaded(updateCheckDelayMs: Long = 0L) {
        if (initialized) return
        initialized = true
        scope.launch {
            // Saved channels and guide first: reading them only uses the device's storage.
            loadFromCache()
            // The same add-on catalog saved twice (an old random id and the shared one): keep one.
            runCatching {
                val n = prefs.collapseAddonDuplicates()
                if (n > 0) LIVE_REPORT.add("Took out $n duplicate add-on list(s)")
            }.onFailure { InAppLogger.warn(TAG, "Duplicate add-on list clean-up failed: ${it.message}") }
            // Settings left behind by playlists deleted before this was done on delete (or deleted on another
            // device and synced here). Not with no playlists at all: a fresh install or a restore still on its way.
            runCatching {
                val ids = prefs.currentPlaylists().mapTo(HashSet()) { it.id }
                if (ids.isNotEmpty()) {
                    val n = prefs.forgetDeletedPlaylists(ids)
                    if (n > 0) LIVE_REPORT.add("Took out $n saved settings for channels and groups of deleted playlists")
                }
            }.onFailure { InAppLogger.warn(TAG, "Clean-up of deleted playlists failed: ${it.message}") }
            // A playlist running out within a week: say so (once per app start).
            runCatching {
                val names = prefs.currentPlaylists().associate { it.id to it.name }
                prefs.playlistAccounts.first().forEach { (id, a) -> names[id]?.let { warnIfExpiring(id, it, a) } }
            }
            // Groups hidden or shown since the guide was stored (and from now on).
            watchHidden()
            // Space left empty in the guide database by earlier versions or updates.
            scheduleCompact()
            // Checking for playlist / guide updates uses the network and a lot of processing,
            // so when this starts with the app it waits a little, out of Nuvio's way.
            if (updateCheckDelayMs > 0) delay(updateCheckDelayMs)
            refreshStale()
            firstCheckDone = true
            // Then keep checking while the app stays open. TV boxes keep the app running for
            // days (Home only sends it to the background), and the check used to happen only
            // when the app started: the guide ran out after a day or two and never refreshed
            // until the box restarted or someone pressed Update now.
            while (true) {
                delay(STALE_CHECK_MS)
                com.nuvio.app.core.sync.AppOnScreen.wait()
                // Playlists and guides can be big: on mobile data only when Live TV is opened or asked for.
                if (com.nuvio.app.core.sync.AppOnScreen.onMobileData()) continue
                runCatching { refreshStale() }.onFailure { InAppLogger.warn(TAG, "Update check failed: ${it.message}") }
            }
        }
    }

    /** Opening Live TV: update anything past its update time (the playlist or guide interval). */
    fun refreshIfStale() {
        // Not before the start-up check (the saved channels may not be read yet).
        if (!firstCheckDone) return
        if (mutex.isLocked) return // an update is already running
        scope.launch { runCatching { refreshStale() } }
    }

    fun refreshAll(force: Boolean = true) {
        scope.launch { refreshInternal(forcePlaylists = force, forceEpg = force) }
    }

    /**
     * Rebuilds the channel list from the saved playlist files. Hook this after changing the
     * catch-up day cap so each channel's effective catch-up days and saved cache are refreshed.
     */
    fun rebuildChannelList() {
        scope.launch {
            runCatching { rebuild() }.onFailure { InAppLogger.warn(TAG, "Channel list rebuild failed: ${it.message}") }
        }
    }

    /** Re-fetch selected installed add-on catalogs and merge them into the in-memory guide list. */
    fun refreshAddonChannels(force: Boolean = true) {
        AddonChannelRepository.invalidate()
        scope.launch {
            mutex.withLock {
                loadAddonChannels(force)
                buildPrograms(prefs.currentSettings(), collectEpgTargets())
            }
        }
    }

    /** After a restore from Google Drive: rebuild from the new sources, downloading what's missing. */
    /** After another TV's setup was applied: [changedPlaylists] get downloaded again straight away. */
    fun reloadAfterSync(changedPlaylists: Set<String> = emptySet()) {
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = changedPlaylists)
        }
    }

    fun refreshEpgOnly() {
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = true) }
    }

    // Automatic updates run at low priority, so the screen and video stay smooth meanwhile.
    private suspend fun refreshStale() = withContext(LiveTvBackground.quiet) { refreshInternal(forcePlaylists = false, forceEpg = false) }

    // ---------------------------------------------------------------- sources CRUD

    suspend fun addPlaylist(name: String, url: String, userAgent: String = ""): String {
        val id = musicRandomId()
        prefs.updatePlaylists { it + PlaylistSource(id = id, name = name.ifBlank { "Playlist" }, url = url.trim(), userAgent = userAgent.trim(), importVod = false) }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(id)) }
        return id
    }

    suspend fun addXtream(
        name: String,
        server: String,
        username: String,
        password: String,
        /** Only when asked for: most people want the channels, and without the rest they are there sooner. */
        importVod: Boolean = false,
        importLive: Boolean = true
    ): String {
        val id = musicRandomId()
        // Accept a pasted full link: keep just the server, and take the login from it if needed.
        val fromLink = PlaylistSource.credentialsFromLink(server)
        val user = username.trim().ifBlank { fromLink?.first.orEmpty() }
        val pass = password.trim().ifBlank { fromLink?.second.orEmpty() }
        prefs.updatePlaylists {
            it + PlaylistSource(
                id = id, name = name.ifBlank { "Xtream" }, url = "",
                xtreamServer = PlaylistSource.cleanXtreamServer(server),
                xtreamUsername = user, xtreamPassword = pass,
                importVod = importVod,
                importLive = importLive
            )
        }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(id)) }
        return id
    }

    /** A Stalker (Ministra) portal: its address and the MAC address it knows this device by. */
    suspend fun addStalker(name: String, portal: String, mac: String): String {
        val id = musicRandomId()
        prefs.updatePlaylists {
            it + PlaylistSource(
                id = id, name = name.ifBlank { "Portal" }, url = "",
                stalkerPortal = PlaylistSource.tidyLink(portal),
                stalkerMac = StalkerClient.normalizeMac(mac),
                importVod = false,
            )
        }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(id)) }
        return id
    }

    suspend fun updatePlaylist(input: PlaylistSource) {
        val source = if (input.isStalker) {
            input.copy(stalkerPortal = PlaylistSource.tidyLink(input.stalkerPortal), stalkerMac = StalkerClient.normalizeMac(input.stalkerMac))
        } else if (input.isXtream) {
            val fromLink = PlaylistSource.credentialsFromLink(input.xtreamServer)
            input.copy(
                xtreamServer = PlaylistSource.cleanXtreamServer(input.xtreamServer),
                xtreamUsername = input.xtreamUsername.trim().ifBlank { fromLink?.first.orEmpty() },
                xtreamPassword = input.xtreamPassword.trim().ifBlank { fromLink?.second.orEmpty() }
            )
        } else input
        // A series channel has no link or login to edit (the settings editor would show blanks):
        // only its name and on/off can change, everything else stays as it was made (as on TV).
        val savedSeries = prefs.currentPlaylists().firstOrNull { it.id == source.id && it.isSeries }
        if (savedSeries != null) {
            prefs.updatePlaylists { list ->
                list.map {
                    if (it.id == savedSeries.id) savedSeries.copy(
                        name = input.name.ifBlank { savedSeries.name },
                        enabled = input.enabled
                    ) else it
                }
            }
            if (!savedSeries.copy(enabled = input.enabled).liveEnabled) dropPlaylistNow(savedSeries.id)
            scope.launch { rebuild() }
            return
        }
        val wasLive = prefs.currentPlaylists().firstOrNull { it.id == source.id }?.liveEnabled == true
        prefs.updatePlaylists { list -> list.map { if (it.id == source.id) source else it } }
        if (!source.liveEnabled) {
            // TV channels switched off (or never on, for an On Demand-only login): take them out
            // of the guide straight away and leave Live TV alone. Nothing to download for the
            // guide, so no "Loading Live TV" bubble; On Demand imports on its own.
            dropPlaylistNow(source.id)
            if (wasLive) scope.launch { rebuild() }
            return
        }
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(source.id))
        }
    }

    suspend fun removePlaylist(id: String) {
        prefs.updatePlaylists { list -> list.filterNot { it.id == id } }
        prefs.forgetPlaylist(id)
        runCatching {
            val n = prefs.forgetDeletedPlaylists(prefs.currentPlaylists().mapTo(HashSet()) { it.id })
            if (n > 0) LIVE_REPORT.add("Playlist deleted: took out $n saved settings for its channels and groups")
        }.onFailure { InAppLogger.warn(TAG, "Clean-up of deleted playlist failed: ${it.message}") }
        LiveTvFiles.delete(playlistFile(id))
        LiveTvFiles.delete(groupOrderFile(id))
        embeddedEpgUrls.remove(id)
        dropPlaylistNow(id)
        scope.launch { rebuild() }
    }

    /**
     * A series turned into a 24/7 Live TV channel (its page's button): its episodes run in order
     * on a loop from now. The same series added again is left as it is. Returns true when the
     * channel was added. Throws when the series has no episodes to run.
     */
    suspend fun addSeriesChannelFromMeta(
        meta: com.nuvio.app.features.details.MetaDetails,
        posterOverride: String? = null
    ): Boolean {
        val seriesId = LiveTvSeries.canonicalId(meta.id, meta.imdbId)
        if (seriesId.isBlank()) return false
        if (hasSeriesChannel(setOf(seriesId))) return false
        val anchorMs = nowMs()
        val schedule = LiveTvSeries.scheduleFromMeta(meta, anchorMs)
        check(schedule.episodes.isNotEmpty()) { "No episodes" }
        val type = meta.type.ifBlank { "series" }
        return createSeriesPlaylist(
            name = meta.name,
            seriesId = seriesId,
            type = type,
            poster = posterOverride ?: meta.poster,
            anchorMs = anchorMs,
            schedule = schedule
        )
    }

    /** Whether any of [ids] already runs as a series channel on this profile (aggregate or legacy). */
    suspend fun hasSeriesChannel(ids: Set<String>): Boolean =
        prefs.currentPlaylists().any { pl ->
            pl.isSeries && (pl.seriesId in ids || LiveTvSeries.entryIds(pl).any { it in ids })
        }

    /** Takes a series channel (by any of its ids) back out of Live TV. Returns true when one was removed. */
    suspend fun removeSeriesChannel(ids: Set<String>): Boolean {
        val profileId = activeProfileId()
        var removedAny = false
        val playlists = prefs.currentPlaylists()
        // Legacy one-series playlist: removing it takes the channel out with it.
        playlists.firstOrNull { it.isSeries && it.seriesId in ids }?.let { pl ->
            removePlaylist(pl.id)
            removedAny = true
        }
        // Build-your-own 24/7 channels: take the show's entries out and remove empty channels.
        var customRemoved = false
        var customChannelsRemain = false
        withContext(musicIoDispatcher) {
            val defs = CustomChannels.load(profileId)
            customChannelsRemain = defs.any { def -> def.entries.isNotEmpty() }
            val affected = defs.filter { def -> def.entries.any { it.parentId in ids } }
            if (affected.isNotEmpty()) {
                val keptDefs = ArrayList<CustomChannelDef>()
                val scheduleUpdates = ArrayList<CustomChannelDef>()
                val removedChannelIds = HashSet<String>()
                for (def in defs) {
                    if (def.entries.none { it.parentId in ids }) {
                        keptDefs += def
                        continue
                    }
                    val kept = def.entries.filterNot { it.parentId in ids }
                    if (kept.isEmpty()) {
                        removedChannelIds += def.id
                    } else {
                        val updated = def.copy(entries = kept, anchorMs = nowMs())
                        keptDefs += updated
                        scheduleUpdates += updated
                    }
                }
                CustomChannels.save(profileId, keptDefs)
                for (def in scheduleUpdates) {
                    val key = LiveTvSeries.playlistIdFor(def.id)
                    LiveTvSeries.writeSchedule(seriesScheduleFile(key), CustomChannels.scheduleFor(def))
                    synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
                }
                for (id in removedChannelIds) {
                    val key = LiveTvSeries.playlistIdFor(id)
                    LiveTvFiles.delete(seriesScheduleFile(key))
                    synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
                }
                customRemoved = true
                customChannelsRemain = keptDefs.any { def -> def.entries.isNotEmpty() }
                if (removedChannelIds.isNotEmpty()) prefs.noteRemovedCustomChannels(removedChannelIds, profileId)
                prefs.noteCustomChannelsChanged()
            }
        }
        val aggregate = playlists.firstOrNull {
            it.id == LiveTvSeries.AGGREGATE_ID && LiveTvSeries.entryIds(it).any { id -> id in ids }
        }
        if (aggregate != null) {
            val removed = LiveTvSeries.entryIds(aggregate).filter { it in ids }
            removed.forEach { sid ->
                val key = LiveTvSeries.playlistIdFor(sid)
                LiveTvFiles.delete(seriesScheduleFile(key))
                synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
            }
            val remaining = LiveTvSeries.withoutEntries(aggregate.seriesEntries, ids)
            if (remaining == "[]" && !customChannelsRemain) {
                removePlaylist(aggregate.id)
            } else {
                prefs.updatePlaylists { list ->
                    list.map { if (it.id == aggregate.id) it.copy(seriesEntries = remaining) else it }
                }
                scope.launch { rebuildSeriesChannelsOnly() }
            }
            removedAny = true
        } else if (customRemoved) {
            // Only custom definitions matched: refresh the aggregate or drop it when empty.
            val current = prefs.currentPlaylists().firstOrNull { it.id == LiveTvSeries.AGGREGATE_ID }
            if (current != null && current.seriesId.isBlank() && LiveTvSeries.entryIds(current).isEmpty() && !customChannelsRemain) {
                removePlaylist(current.id)
            } else if (current != null) {
                scope.launch { rebuildSeriesChannelsOnly() }
            }
            removedAny = true
        }
        return removedAny
    }

    // ------------------------------------------------------------ custom 24/7 channels

    /** Build-your-own 24/7 channels for the active profile (see CustomChannels). */
    internal fun customChannels(): List<CustomChannelDef> =
        CustomChannels.load(activeProfileId())

    internal fun customChannel(id: String): CustomChannelDef? =
        customChannels().firstOrNull { it.id == id }

    /** Creates a custom channel from [entries] (films and/or whole-season episodes), anchored now. */
    suspend fun createCustomChannel(
        name: String,
        poster: String?,
        shuffle: Boolean,
        entries: List<CustomChannelEntry>
    ): CustomChannelDef? {
        val clean = entries.distinctBy { it.key() }
            .filter { it.durationMs > 0L && it.videoId.isNotBlank() && it.parentId.isNotBlank() }
        if (clean.isEmpty()) return null
        val def = CustomChannelDef(
            id = CustomChannels.newId(),
            name = name.ifBlank { "Custom 24/7" },
            poster = poster.orEmpty(),
            anchorMs = nowMs(),
            shuffle = shuffle,
            entries = clean
        )
        saveCustomChannel(def)
        return def
    }

    /** Replaces a custom channel's lineup; the loop restarts from now (see CustomChannels). */
    suspend fun updateCustomChannel(def: CustomChannelDef): Boolean {
        val clean = def.entries.distinctBy { it.key() }
            .filter { it.durationMs > 0L && it.videoId.isNotBlank() && it.parentId.isNotBlank() }
        if (clean.isEmpty()) return false
        saveCustomChannel(def.copy(entries = clean, anchorMs = nowMs()))
        return true
    }

    /** Adds entries to a custom channel (deduplicated), restarting its loop from now. */
    suspend fun addEntriesToCustomChannel(channelId: String, entries: List<CustomChannelEntry>): Boolean {
        val def = customChannel(channelId) ?: return false
        val merged = (def.entries + entries).distinctBy { it.key() }
            .filter { it.durationMs > 0L && it.videoId.isNotBlank() && it.parentId.isNotBlank() }
        if (merged.size == def.entries.size) return true
        saveCustomChannel(def.copy(entries = merged, anchorMs = nowMs()))
        return true
    }

    /** Takes a custom channel back out of Live TV (its definition and schedule file go too). */
    suspend fun removeCustomChannel(channelId: String): Boolean {
        val profileId = activeProfileId()
        val defs = CustomChannels.load(profileId)
        if (defs.none { it.id == channelId }) return false
        withContext(musicIoDispatcher) {
            CustomChannels.save(profileId, defs.filterNot { it.id == channelId })
            LiveTvFiles.delete(seriesScheduleFile(LiveTvSeries.playlistIdFor(channelId)))
            synchronized(seriesSchedulesLock) { seriesSchedules.remove(LiveTvSeries.playlistIdFor(channelId)) }
        }
        prefs.noteRemovedCustomChannels(setOf(channelId), profileId)
        prefs.noteCustomChannelsChanged()
        if (defs.size <= 1) {
            // Nothing custom left: drop the aggregate playlist when it holds no series channels either.
            val aggregate = prefs.currentPlaylists().firstOrNull { it.id == LiveTvSeries.AGGREGATE_ID }
            if (aggregate != null && aggregate.seriesId.isBlank() && LiveTvSeries.entryIds(aggregate).isEmpty()) {
                removePlaylist(aggregate.id)
                return true
            }
        }
        scope.launch { rebuildSeriesChannelsOnly() }
        return true
    }

    /** Saves one definition (its JSON file and schedule file first), then refreshes the 24/7 playlist. */
    private suspend fun saveCustomChannel(def: CustomChannelDef) {
        val profileId = activeProfileId()
        withContext(musicIoDispatcher) {
            val defs = CustomChannels.load(profileId)
                .filterNot { it.id == def.id } + def
            CustomChannels.save(profileId, defs)
            val key = LiveTvSeries.playlistIdFor(def.id)
            LiveTvSeries.writeSchedule(seriesScheduleFile(key), CustomChannels.scheduleFor(def))
            synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
        }
        prefs.noteCustomChannelsChanged()
        // The channel rides in the one aggregate playlist, created here when a custom channel is
        // the first thing in it (its generated text comes from the definitions, see downloadSeriesList).
        // When it already exists, don't write the playlists at all: an unchanged save still wakes
        // every playlists collector (sync, sessions, guide matching) for no reason. seriesEntries
        // stays "[]" so the source counts as a series playlist with no registered series yet.
        if (prefs.currentPlaylists().none { it.id == LiveTvSeries.AGGREGATE_ID }) {
            prefs.updatePlaylists { list ->
                if (list.any { it.id == LiveTvSeries.AGGREGATE_ID }) {
                    list
                } else {
                    list + PlaylistSource(
                        id = LiveTvSeries.AGGREGATE_ID,
                        name = LiveTvSeries.AGGREGATE_NAME,
                        url = "",
                        sourceType = PlaylistSource.SERIES_TYPE,
                        seriesEntries = "[]",
                        importVod = false,
                        useEmbeddedEpg = false
                    )
                }
            }
        }
        scope.launch { rebuildSeriesChannelsOnly() }
    }

    /** Recreates the aggregate 24/7 playlist record when definitions exist without it (e.g. after a sync). */
    private suspend fun ensureAggregatePlaylist(profileId: Int = activeProfileId()) {
        if (activeProfileId() != profileId) return
        if (CustomChannels.load(profileId).isEmpty()) return
        if (prefs.currentPlaylists().any { it.id == LiveTvSeries.AGGREGATE_ID }) return
        prefs.updatePlaylists { list ->
            if (list.any { it.id == LiveTvSeries.AGGREGATE_ID }) list
            else list + PlaylistSource(
                id = LiveTvSeries.AGGREGATE_ID,
                name = LiveTvSeries.AGGREGATE_NAME,
                url = "",
                sourceType = PlaylistSource.SERIES_TYPE,
                seriesEntries = "[]",
                importVod = false,
                useEmbeddedEpg = false
            )
        }
    }

    /** Drops the aggregate 24/7 playlist record once it has neither series channels nor custom channels. */
    private suspend fun pruneEmptyAggregatePlaylist(profileId: Int = activeProfileId()) {
        if (activeProfileId() != profileId) return
        val agg = prefs.currentPlaylists().firstOrNull { it.id == LiveTvSeries.AGGREGATE_ID } ?: return
        if (agg.seriesId.isNotBlank() || LiveTvSeries.entryIds(agg).isNotEmpty()) return
        if (CustomChannels.load(profileId).isNotEmpty()) return
        prefs.updatePlaylists { list -> list.filterNot { it.id == LiveTvSeries.AGGREGATE_ID } }
        val target = playlistFile(LiveTvSeries.AGGREGATE_ID, profileId)
        LiveTvFiles.delete(target)
        LiveTvFiles.delete(stampFile(target))
        LiveTvFiles.delete(aggregateDefinitionsStampFile(profileId))
    }

    private suspend fun createSeriesPlaylist(
        name: String,
        seriesId: String,
        type: String,
        poster: String?,
        anchorMs: Long,
        schedule: SeriesSchedule
    ): Boolean {
        if (hasSeriesChannel(setOf(seriesId))) return false
        // The episode order is saved with the playlist file, before the playlist itself, so the
        // channel never exists without its schedule. Keyed by the series' own deterministic id
        // (see LiveTvSeries.playlistIdFor), shared by legacy and aggregate channels alike.
        val scheduleKey = LiveTvSeries.playlistIdFor(seriesId)
        LiveTvSeries.writeSchedule(seriesScheduleFile(scheduleKey), schedule)
        LIVE_REPORT.add(
            "Series channel \"$name\" created: ${schedule.episodes.size} episodes, language=${schedule.language.ifBlank { "unknown" }}"
        )
        // Every custom series channel lives in the one "Nuvio One 24/7" playlist.
        val entry = LiveTvSeries.Entry(
            seriesId = seriesId,
            type = type.ifBlank { "series" },
            anchorMs = anchorMs,
            name = name.ifBlank { "Series channel" },
            poster = poster.orEmpty()
        )
        prefs.updatePlaylists { list ->
            val existing = list.firstOrNull { it.id == LiveTvSeries.AGGREGATE_ID }
            if (existing == null) {
                list + PlaylistSource(
                    id = LiveTvSeries.AGGREGATE_ID,
                    name = LiveTvSeries.AGGREGATE_NAME,
                    url = "",
                    sourceType = PlaylistSource.SERIES_TYPE,
                    seriesEntries = LiveTvSeries.withEntry("", entry),
                    importVod = false,
                    useEmbeddedEpg = false
                )
            } else {
                list.map {
                    if (it.id == LiveTvSeries.AGGREGATE_ID) {
                        it.copy(seriesEntries = LiveTvSeries.withEntry(it.seriesEntries, entry))
                    } else it
                }
            }
        }
        scope.launch { rebuildSeriesChannelsOnly() }
        return true
    }

    /**
     * Rebuilds only the 24/7 aggregate's channels after a create/remove, splicing them into the
     * current channel list — adding a series channel must not re-read every other playlist or
     * re-download guides, the way a full refresh would.
     */
    private suspend fun rebuildSeriesChannelsOnly() = mutex.withLock {
        rebuildSeriesChannelsOnlyLocked()
    }

    private suspend fun refreshCustomChannelsAfterChange() = mutex.withLock {
        val profileId = activeProfileId()
        pruneEmptyAggregatePlaylist(profileId)
        ensureAggregatePlaylist(profileId)
        rebuildSeriesChannelsOnlyLocked()
    }

    private suspend fun rebuildSeriesChannelsOnlyLocked() = withContext(musicIoDispatcher) {
        val pl = prefs.currentPlaylists().firstOrNull { it.id == LiveTvSeries.AGGREGATE_ID }
        val file = playlistFile(LiveTvSeries.AGGREGATE_ID)
        if (pl != null) runCatching { downloadSeriesList(pl, file) }
        val others = _channels.value.filterNot { it.sourceId == LiveTvSeries.AGGREGATE_ID }
        val oldSeriesKeys = _channels.value
            .filter { it.sourceId == LiveTvSeries.AGGREGATE_ID }
            .mapTo(HashSet()) { it.key }
        val fresh = ArrayList<LiveChannel>()
        if (pl != null && pl.liveEnabled && LiveTvFiles.exists(file)) {
            val parsed = runCatching {
                M3uParser.parse(readTextMaybeGzip(file).lineSequence()) { url -> !isVodEntry(url) }
            }.getOrNull()
            if (parsed != null) {
                val catchupCap = prefs.currentSettings().catchupDaysCap
                val multi = prefs.currentPlaylists().filter { it.liveEnabled }
                    .count { !it.isAddon && !it.isSeries } > 1
                val usedKeys = others.mapTo(HashSet()) { it.key }
                var counter = (others.maxOfOrNull { it.number } ?: 0) + 1
                for (e in parsed.entries) {
                    val groupTitle = e.group?.ifBlank { null } ?: "Uncategorized"
                    val baseKey = "${pl.id}|${e.tvgId ?: ""}|${e.name}"
                    var key = baseKey
                    var n = 2
                    while (!usedKeys.add(key)) { key = "$baseKey#${n++}" }
                    val number = e.chno ?: counter
                    counter = maxOf(counter, number) + 1
                    fresh += LiveChannel(
                        key = key,
                        sourceId = pl.id,
                        sourceName = pl.name,
                        name = e.name,
                        tvgId = e.tvgId,
                        tvgName = e.tvgName,
                        logo = e.logo,
                        groupId = if (multi) "${pl.id}::$groupTitle" else groupTitle,
                        group = groupTitle,
                        number = number,
                        url = e.url,
                        headers = e.headers,
                        catchup = applyCatchupDaysCap(e.catchup, catchupCap),
                        drm = e.drm
                    )
                }
                prefs.updatePlaylists { list ->
                    list.map { if (it.id == pl.id) it.copy(channelCount = parsed.entries.size) else it }
                }
            }
        }
        _channels.value = others + fresh
        val freshKeys = fresh.mapTo(HashSet()) { it.key }
        val (from, to) = defaultWindow()
        _programs.value = mergeSeriesPrograms(
            mutableProgramsCopy(_programs.value) { it !in oldSeriesKeys || it in freshKeys }, from, to
        )
        saveChannels()
    }

    /** A series channel's saved episode order (its playout schedule), beside its playlist file. */
    private fun seriesScheduleFile(id: String) = "playlists/$id.series"

    /** Series schedules by playlist id, with the file stamp they were read at. Guarded by its lock. */
    private val seriesSchedules = HashMap<String, Pair<Pair<Long, Long>, SeriesSchedule>>()
    private val seriesSchedulesLock = SynchronizedObject()

    init {
        // Start a fresh timing/log session now (the repository is built once per app process).
        LIVE_REPORT.beginSession()
        // Synced/imported 24/7 definitions live in their own files, so watch them explicitly.
        scope.launch {
            runCatching {
                prefs.customChannelChanges.collect {
                    if (!initialized) return@collect
                    runCatching { refreshCustomChannelsAfterChange() }.onFailure {
                        InAppLogger.warn(TAG, "Rebuilding 24/7 channels after custom changes failed: ${it.message}")
                    }
                }
            }
        }
    }

    /** A series channel's schedule as saved now (re-read when its file changed), or null. */
    internal fun seriesScheduleFor(channel: LiveChannel): SeriesSchedule? {
        val key = LiveTvSeries.scheduleKeyFor(channel)
        val name = seriesScheduleFile(key)
        if (!LiveTvFiles.exists(name)) {
            synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
            // A missing schedule file (cleaned up, or synced from a device that never had it) is
            // rebuilt from the custom definition so the guide and player agree without waiting
            // for the next playlist refresh.
            val def = LiveTvSeries.decodeCustomRef(channel.url)
                ?.let { ref -> CustomChannels.loadAll().firstOrNull { it.id == ref.channelId } }
            if (def != null) {
                val rebuilt = CustomChannels.scheduleFor(def)
                runCatching { LiveTvSeries.writeSchedule(name, rebuilt) }
                    .onFailure { InAppLogger.warn(TAG, "Couldn't save the 24/7 schedule for ${channel.name}: ${it.message}") }
                return rebuilt
            }
            return null
        }
        val stamp = LiveTvFiles.lastModified(name) to LiveTvFiles.length(name)
        synchronized(seriesSchedulesLock) {
            seriesSchedules[key]?.takeIf { it.first == stamp }?.let { return it.second }
        }
        val schedule = LiveTvSeries.readSchedule(name) ?: return null
        synchronized(seriesSchedulesLock) { seriesSchedules[key] = stamp to schedule }
        return schedule
    }

    /** The series channel a channel key belongs to is found by its playlist; these are its listings. */
    private fun seriesProgramsFor(channel: LiveChannel, fromMs: Long, toMs: Long): List<EpgProgram>? {
        val schedule = seriesScheduleFor(channel) ?: return null
        if (schedule.anchorMs <= 0L) return null
        return schedule.programsInWindow(fromMs, toMs, channel.name)
    }

    /**
     * Series channels' listings, generated from their schedules, merged into [read] for the
     * window: every guide publish path goes through here so the guide and the player agree
     * (mobile's programs are published incrementally, so generated listings are merged and
     * deduped by start rather than replacing the entry). [read] is updated in place so callers
     * that already own a fresh map (a DB range read) don't copy every channel a second time.
     */
    private fun mergeSeriesPrograms(
        read: MutableMap<String, List<EpgProgram>>,
        fromMs: Long,
        toMs: Long
    ): Map<String, List<EpgProgram>> {
        _channels.value.forEach { ch ->
            if (!LiveTvSeries.is24Ref(ch.url)) return@forEach
            val generated = seriesProgramsFor(ch, fromMs, toMs) ?: return@forEach
            val merged = (read[ch.key].orEmpty() + generated).distinctBy { it.startMs }.sortedBy { it.startMs }
            if (merged.isEmpty()) read.remove(ch.key) else read[ch.key] = merged
        }
        return read
    }

    /** A mutable copy of [source]'s entries, keeping only keys matching [keep]. */
    private fun mutableProgramsCopy(
        source: Map<String, List<EpgProgram>>,
        keep: (String) -> Boolean = { true }
    ): MutableMap<String, List<EpgProgram>> {
        val out = HashMap<String, List<EpgProgram>>(source.size)
        source.forEach { (key, list) -> if (keep(key)) out[key] = list }
        return out
    }

    /**
     * Writes a series playlist's generated channel list: one channel per registered series, each
     * carrying its placeholder link. A series whose episode schedule can't be read or fetched is
     * skipped this refresh and retried next time. Returns true when the list changed.
     */
    private suspend fun downloadSeriesList(
        pl: PlaylistSource,
        target: String,
        profileId: Int = activeProfileId(),
    ): Boolean {
        val entries = LiveTvSeries.parseEntries(pl.seriesEntries)
        // Build-your-own channels ride in the same aggregate playlist; their definitions live in
        // their own synced JSON file (see CustomChannels), schedules derived from them here.
        val customDefs = CustomChannels.load(profileId)
        // Nothing registered (e.g. entries lost to an older sync): keep the file we
        // have instead of failing the update or wiping the channels it lists. For the aggregate
        // there is nothing to keep: drop stale text so removed channels don't come back.
        if (entries.isEmpty() && customDefs.isEmpty() && pl.seriesId.isBlank()) {
            if (pl.id == LiveTvSeries.AGGREGATE_ID) {
                val existed = LiveTvFiles.exists(target)
                if (existed) {
                    LiveTvFiles.delete(target)
                    LiveTvFiles.delete(stampFile(target))
                }
                writeAggregateDefinitionsStamp(profileId, customDefs)
                return existed
            }
            if (LiveTvFiles.exists(target)) {
                LIVE_REPORT.add("24/7 playlist \"${pl.name}\" has no registered series; kept existing channels")
                return false
            }
        }
        val text: String = if (entries.isNotEmpty() || customDefs.isNotEmpty()) {
            val sb = StringBuilder("#EXTM3U\n")
            var written = 0
            for (entry in entries) {
                val key = LiveTvSeries.playlistIdFor(entry.seriesId)
                val scheduleFile = seriesScheduleFile(key)
                var schedule = LiveTvSeries.readSchedule(scheduleFile)
                if (schedule == null) {
                    schedule = LiveTvSeries.fetchSchedule(entry.type, entry.seriesId, entry.anchorMs)
                    if (schedule != null) {
                        LiveTvSeries.writeSchedule(scheduleFile, schedule)
                        LIVE_REPORT.add("Series channel \"${entry.name}\": episode schedule fetched and saved (${schedule.episodes.size} episodes)")
                    }
                }
                if (schedule == null) {
                    LIVE_REPORT.add("Series channel \"${entry.name}\": no episode schedule yet; will retry on the next update")
                    continue
                }
                if (entry.anchorMs > 0L && schedule.anchorMs != entry.anchorMs) {
                    schedule = schedule.copy(anchorMs = entry.anchorMs)
                    LiveTvSeries.writeSchedule(scheduleFile, schedule)
                }
                synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
                val link = LiveTvSeries.ref(schedule.anchorMs, entry.type, entry.seriesId)
                sb.append(LiveTvSeries.entryText(entry.name, entry.poster.takeIf { it.isNotBlank() }, link))
                written++
            }
            for (def in customDefs) {
                val key = LiveTvSeries.playlistIdFor(def.id)
                val scheduleFile = seriesScheduleFile(key)
                val wanted = CustomChannels.scheduleFor(def)
                val schedule = LiveTvSeries.readSchedule(scheduleFile)
                if (schedule != wanted) {
                    // The synced definition wins: a schedule file from an older lineup must not
                    // keep the channel on an old anchor, order mode or entry list.
                    LiveTvSeries.writeSchedule(scheduleFile, wanted)
                }
                synchronized(seriesSchedulesLock) { seriesSchedules.remove(key) }
                val link = LiveTvSeries.customRef(def.anchorMs, def.id)
                sb.append(LiveTvSeries.entryText(def.name, def.poster.takeIf { it.isNotBlank() }, link))
                written++
            }
            if (written == 0) {
                throw IOException("Couldn't get the episodes for ${pl.name}. Check your add-ons, then update the playlist again.")
            }
            sb.toString()
        } else {
            // Legacy one-series playlist (its own channel, anchor and poster on the source).
            val scheduleFile = seriesScheduleFile(pl.id)
            var schedule = LiveTvSeries.readSchedule(scheduleFile)
            if (schedule == null) {
                schedule = LiveTvSeries.fetchSchedule(pl.seriesType, pl.seriesId, pl.seriesAnchorMs)
                if (schedule != null) LiveTvSeries.writeSchedule(scheduleFile, schedule)
            }
            if (schedule == null) {
                throw IOException("Couldn't get the episodes for ${pl.name}. Check your add-ons, then update the playlist again.")
            }
            // The playlist's saved loop start wins (it syncs; the schedule file may be from before it).
            if (pl.seriesAnchorMs > 0L && schedule.anchorMs != pl.seriesAnchorMs) {
                schedule = schedule.copy(anchorMs = pl.seriesAnchorMs)
                LiveTvSeries.writeSchedule(scheduleFile, schedule)
            }
            synchronized(seriesSchedulesLock) { seriesSchedules.remove(pl.id) }
            val link = LiveTvSeries.ref(schedule.anchorMs, pl.seriesType, pl.seriesId)
            LiveTvSeries.playlistText(pl.name, pl.seriesPoster.takeIf { it.isNotBlank() }, link)
        }
        val prev = "$target.prev"
        val old = if (LiveTvFiles.exists(target)) {
            if (!LiveTvFiles.copy(target, prev)) throw IOException("Couldn't keep the old playlist")
            prev
        } else null
        if (!LiveTvFiles.write(target, text)) throw IOException("Couldn't save the series playlist")
        val unchanged = old != null && sameDecoded(old, target)
        old?.let { LiveTvFiles.delete(it) }
        if (!unchanged) markChanged(target)
        if (pl.id == LiveTvSeries.AGGREGATE_ID) writeAggregateDefinitionsStamp(profileId, customDefs)
        return !unchanged
    }

    /** Last custom-definitions hash folded into the aggregate 24/7 playlist file (per profile). */
    private fun aggregateDefinitionsStampFile(profileId: Int = activeProfileId()): String =
        if (profileId <= 1) "playlists/${LiveTvSeries.AGGREGATE_ID}.defs"
        else "playlists/${LiveTvSeries.AGGREGATE_ID}_p$profileId.defs"

    private fun writeAggregateDefinitionsStamp(profileId: Int, defs: List<CustomChannelDef>) {
        runCatching {
            LiveTvFiles.write(aggregateDefinitionsStampFile(profileId), CustomChannels.encode(defs).hashCode().toString())
        }
    }

    /**
     * Regenerates the aggregate 24/7 channel list when its saved custom definitions changed
     * (e.g. brought in by sync while this profile was inactive or before the repository started),
     * or when a custom channel's schedule file is missing. Runs from rebuildLocked (startup and
     * after Drive/cloud sync reloads), not only after an explicit save.
     */
    private suspend fun refreshAggregateIfDefinitionsChanged(profileId: Int = activeProfileId()) {
        if (activeProfileId() != profileId) return
        // Regenerate even while the aggregate playlist is switched off, so turning it back on
        // shows the current definitions straight away; disabled playlists still load no channels.
        val pl = prefs.currentPlaylists().firstOrNull { it.id == LiveTvSeries.AGGREGATE_ID } ?: return
        if (activeProfileId() != profileId) return
        val file = playlistFile(pl.id, profileId)
        val defs = CustomChannels.load(profileId)
        val stamp = CustomChannels.encode(defs).hashCode().toString()
        val saved = runCatching { LiveTvFiles.read(aggregateDefinitionsStampFile(profileId))?.trim() }.getOrNull()
        val schedulesMissing = defs.any { def ->
            !LiveTvFiles.exists(seriesScheduleFile(LiveTvSeries.playlistIdFor(def.id)))
        }
        if (LiveTvFiles.exists(file) && saved == stamp && !schedulesMissing) return
        runCatching { downloadSeriesList(pl, file, profileId) }
            .onFailure { InAppLogger.warn(TAG, "24/7 playlist regeneration failed: ${it.message}") }
    }

    /**
     * Takes a deleted or turned-off playlist's channels out of the guide straight away, without
     * waiting for the full rebuild (which can be queued behind a long guide download).
     */
    private fun dropPlaylistNow(id: String) {
        val remaining = _channels.value.filterNot { it.sourceId == id }
        if (remaining.size == _channels.value.size) return
        val keys = remaining.mapTo(HashSet()) { it.key }
        _channels.value = remaining
        _programs.value = _programs.value.filterKeys { it in keys }
    }

    suspend fun setPlaylistEnabled(id: String, enabled: Boolean) {
        // When it changed travels with it: the most recent on/off change wins across devices.
        val now = nowMs()
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(enabled = enabled, enabledAt = now) else it } }
        if (!enabled) dropPlaylistNow(id)
        // Rebuild from the cached files first (turning a playlist on or off downloads nothing,
        // so the refresh alone wouldn't rebuild the channel list), then fetch anything missing.
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false)
        }
    }

    suspend fun movePlaylist(id: String, delta: Int) {
        prefs.updatePlaylists { list ->
            val m = list.toMutableList()
            val i = m.indexOfFirst { it.id == id }
            if (i < 0) return@updatePlaylists list
            val item = m.removeAt(i)
            m.add((i + delta).coerceIn(0, m.size), item)
            m
        }
        scope.launch { rebuild() }
    }

    suspend fun addEpg(name: String, url: String): String {
        val id = musicRandomId()
        prefs.updateEpgSources { it + EpgSource(id = id, name = name.ifBlank { "EPG" }, url = url.trim()) }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(id)) }
        return id
    }

    suspend fun updateEpg(source: EpgSource) {
        prefs.updateEpgSources { list -> list.map { if (it.id == source.id) source else it } }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(source.id)) }
    }

    suspend fun removeEpg(id: String) {
        prefs.updateEpgSources { list -> list.filterNot { it.id == id } }
        LiveTvFiles.delete(epgFile(id))
        scope.launch { rebuild() }
    }

    suspend fun setEpgEnabled(id: String, enabled: Boolean) {
        prefs.updateEpgSources { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false)
        }
    }

    // ---------------------------------------------------------------- core

    private suspend fun loadFromCache() {
        if (_epgLogos.value.isEmpty()) _epgLogos.value = withContext(musicIoDispatcher) { readEpgLogos() }
        mutex.withLock { rebuildLocked() }
    }

    // ---------------------------------------------------------------- logos from the guide

    private val epgLogosFileName = "epg_logos.json"
    private val _epgLogos = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Channel key -> the logo its matched guide channel has (playlists can prefer these). */
    val epgLogos: StateFlow<Map<String, String>> = _epgLogos.asStateFlow()

    private fun readEpgLogos(): Map<String, String> = runCatching {
        if (!LiveTvFiles.exists(epgLogosFileName)) return@runCatching emptyMap<String, String>()
        val text = LiveTvFiles.read(epgLogosFileName) ?: return@runCatching emptyMap<String, String>()
        val o = liveTvJson.parseToJsonElement(text) as? JsonObject ?: return@runCatching emptyMap<String, String>()
        val out = HashMap<String, String>(o.size)
        o.keys.forEach { k -> o.jsonString(k).takeIf { it.isNotBlank() }?.let { out[k] = it } }
        out
    }.getOrDefault(emptyMap())

    // ---- The guides' channel lists (Assign EPG), kept between app starts.
    private val sourceListsFileName = "epg_channel_lists.bin"

    /** Which guide files the saved lists came from (each file's size and contents stamp). */
    private fun sourceListsStamp(targets: List<EpgTarget>): String = targets.joinToString(",") { targetStamp(it) }

    private fun saveSourceLists(targets: List<EpgTarget>, lists: List<EpgSourceChannels>) {
        runCatching {
            val out = LiveTvDataWriter()
            out.writeInt(SOURCE_LISTS_VERSION)
            out.writeUTF(sourceListsStamp(targets))
            out.writeInt(lists.size)
            lists.forEach { l ->
                out.writeUTF(l.sourceId); out.writeUTF(l.name); out.writeUTF(l.label)
                out.writeInt(l.channels.size)
                l.channels.forEach { e ->
                    out.writeUTF(e.id)
                    out.writeInt(e.names.size)
                    e.names.forEach { out.writeUTF(it.take(500)) }
                    out.writeUTF(e.icon.orEmpty().take(2000))
                }
            }
            val bytes = LiveTvPlatform.gzipBytes(out.toByteArray(), bestSpeed = false) ?: error("gzip failed")
            if (!LiveTvFiles.writeBytes(sourceListsFileName, bytes)) error("write failed")
        }.onFailure { InAppLogger.warn(TAG, "Couldn't save the guides' channel lists: ${it.message}") }
    }

    /** Loads the saved lists if they still match the guide files; marks what's in use. */
    private suspend fun loadSourceLists(targets: List<EpgTarget>) {
        if (!LiveTvFiles.exists(sourceListsFileName)) {
            LIVE_REPORT.add("Assign EPG lists: none saved yet (read when Assign EPG is first opened)")
            return
        }
        val lists = runCatching {
            val raw = LiveTvFiles.readBytes(sourceListsFileName) ?: error("missing")
            val bytes = LiveTvPlatform.gunzipBytes(raw) ?: error("not gzip")
            val input = LiveTvDataReader(bytes)
            if (input.readInt() != SOURCE_LISTS_VERSION) return@runCatching null
            if (input.readUTF() != sourceListsStamp(targets)) return@runCatching null
            val n = input.readInt()
            (0 until n).map {
                val sourceId = input.readUTF(); val name = input.readUTF(); val label = input.readUTF()
                val count = input.readInt()
                val entries = ArrayList<EpgChannelEntry>(count)
                repeat(count) {
                    val id = input.readUTF()
                    val names = (0 until input.readInt()).map { input.readUTF() }
                    val icon = input.readUTF().ifBlank { null }
                    entries += EpgChannelEntry(id, names, icon)
                }
                EpgSourceChannels(sourceId, name, label, entries)
            }
        }.onFailure { InAppLogger.warn(TAG, "Couldn't read the guides' channel lists: ${it.message}") }.getOrNull()
        if (lists == null) {
            LIVE_REPORT.add("Assign EPG lists: saved copy out of date (read when Assign EPG is first opened)")
            return
        }
        // Which guide channels already feed a playlist channel (matched or assigned).
        val overrides = prefs.userState.first().epgOverrides
        val used = HashMap<String, MutableSet<String>>()
        (_autoMatches.value.values + overrides.values).forEach { used.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        // Only if nothing filled them in the meantime (a guide update in progress wins).
        if (_epgSources.value.isEmpty()) {
            _epgSources.value = lists.map { it.copy(usedIds = used[it.sourceId].orEmpty()) }
            LIVE_REPORT.add("Assign EPG lists: ${lists.size} guide(s) ready from last time")
        }
    }

    /** Stops reading a guide once its channel list has been read (the programmes aren't needed). */
    private class ChannelListRead(val channels: Map<String, XmltvChannel>) : Error()

    private val _epgListsLoading = MutableStateFlow(false)
    /** Assign EPG's channel lists are being read (see [ensureSourceLists]). */
    val epgListsLoading: StateFlow<Boolean> = _epgListsLoading.asStateFlow()

    /**
     * Assign EPG opened with no channel lists (no saved copy yet, e.g. the first time after
     * updating, or the guides changed without being read since): reads just each guide's
     * channel list, the short part at the top of the file. No programmes, and nothing at
     * start-up: only when Assign EPG actually needs them.
     */
    fun ensureSourceLists() {
        if (_epgSources.value.isNotEmpty() || _epgListsLoading.value) return
        _epgListsLoading.value = true
        scope.launch(musicIoDispatcher) {
            try {
                readSourceLists(collectEpgTargets())
            } finally {
                _epgListsLoading.value = false
            }
        }
    }

    private suspend fun readSourceLists(targets: List<EpgTarget>) {
        if (_epgSources.value.isNotEmpty()) return
        val lists = ArrayList<EpgSourceChannels>()
        for (t in targets) {
            val file = epgFile(t.fileId)
            if (!LiveTvFiles.exists(file)) continue
            val channels: Map<String, XmltvChannel> = try {
                // Channel lists are only needed until the first programme; stop there (the parser
                // rethrows ChannelListRead instead of swallowing it) and reuse its map as-is.
                XmltvParser.parse(readTextMaybeGzip(file), 0L, 0L) { xc -> throw ChannelListRead(xc) }
                emptyMap()
            } catch (e: ChannelListRead) {
                e.channels
            } catch (e: Exception) {
                InAppLogger.warn(TAG, "Couldn't read the channel list of ${t.name}: ${e.message}")
                emptyMap()
            }
            val label = runCatching { Url(t.url.trim()).host }.getOrNull()?.removePrefix("www.")
                ?.takeIf { it.isNotBlank() } ?: t.name
            lists += EpgSourceChannels(
                t.fileId, t.name, label,
                channels.values.map { EpgChannelEntry(it.id, it.displayNames, it.icon) }.sortedBy { it.displayName.lowercase() }
            )
        }
        if (lists.isEmpty()) return
        val overrides = prefs.userState.first().epgOverrides
        val used = HashMap<String, MutableSet<String>>()
        (_autoMatches.value.values + overrides.values).forEach { used.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        if (_epgSources.value.isEmpty()) {
            _epgSources.value = lists.map { it.copy(usedIds = used[it.sourceId].orEmpty()) }
            saveSourceLists(targets, lists)
            LIVE_REPORT.add("Assign EPG lists: ${lists.size} guide(s) read for Assign EPG")
        }
    }

    private fun saveEpgLogos(map: Map<String, String>) {
        runCatching {
            val o = buildJsonObject { map.forEach { (k, v) -> put(k, v) } }
            LiveTvFiles.write(epgLogosFileName, o.toString())
        }
    }

    /** "Prefer logos from playlist / EPG" for one playlist: only the logos change, nothing reloads. */
    suspend fun setPlaylistLogoSource(id: String, logoSource: String) {
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(logoSource = logoSource) else it } }
    }

    internal suspend fun rebuild() {
        mutex.withLock { rebuildLocked() }
    }

    private suspend fun refreshInternal(
        forcePlaylists: Boolean,
        forceEpg: Boolean,
        forceIds: Set<String> = emptySet()
    ): Unit {
        val automatic = !forcePlaylists && !forceEpg && forceIds.isEmpty()
        if (!automatic) {
            // An update you asked for (Update now, a new playlist…) doesn't queue up behind an
            // automatic check that's waiting for Nuvio's player to close: that check stops
            // waiting and finishes now. (It could wait for hours, and "Update now" did nothing.)
            manualQueued.value = true
            if (mutex.isLocked) LIVE_REPORT.add("Update asked for: finishing the update already running first")
        }
        mutex.withLock { refreshLocked(forcePlaylists, forceEpg, forceIds, automatic) }
    }

    /** An update you asked for is waiting: automatic checks stop waiting for Nuvio's player. */
    private val manualQueued = MutableStateFlow(false)

    private suspend fun refreshLocked(
        forcePlaylists: Boolean,
        forceEpg: Boolean,
        forceIds: Set<String>,
        automatic: Boolean
    ) {
        if (!automatic) manualQueued.value = false
        val t0Update = nowMs()
        LIVE_REPORT.add(if (automatic) "Update check started" else "Update started")
        try { refreshBody(forcePlaylists, forceEpg, forceIds, automatic) }
        finally { LIVE_REPORT.add("Update finished in ${(nowMs() - t0Update) / 1000} s") }
        runCatching { sweepLeftoverFiles() }.onFailure { InAppLogger.warn(TAG, "Leftover file sweep failed: ${it.message}") }
    }

    /**
     * Deletes saved guide and playlist files no source uses any more. A playlist's built-in
     * guide is saved under a name made from its web address, so removing the playlist, or the
     * provider changing that address (a new domain, a new login), left the old file behind for
     * good. Guides are often 50–200 MB, and a box with little storage left slows right down.
     * Only files untouched for two weeks go, so a guide that's just turned off for a while, or
     * a source being added right now, is left alone (one turned back on is downloaded again).
     */
    private suspend fun sweepLeftoverFiles() {
        val now = nowMs()
        val oldEnough = now - 14L * 24 * HOUR
        val guideIds = collectEpgTargets().mapTo(HashSet()) { it.fileId }
        prefs.currentEpgSources().forEach { guideIds += it.id }
        val playlistIds = prefs.currentPlaylists().mapTo(HashSet()) { it.id }
        var freed = 0L
        var count = 0
        fun sweep(dir: String, idOf: (String) -> String, keep: Set<String>) {
            LiveTvFiles.listNamesIn(dir).forEach { name ->
                // 24/7 episode schedules and definition stamps are not playlists: never sweep
                // them as leftover files.
                if (name.endsWith(".series") || name.endsWith(".defs")) return@forEach
                val path = "$dir/$name"
                if (LiveTvFiles.lastModified(path) > oldEnough) return@forEach
                val id = idOf(name)
                // Keep each profile's aggregate 24/7 playlist file; inactive profiles aren't in keep.
                if (id in keep || id.startsWith(LiveTvSeries.AGGREGATE_ID + "_p")) return@forEach
                val size = LiveTvFiles.length(path)
                if (LiveTvFiles.delete(path)) { freed += size; count++ }
            }
        }
        sweep("epg", { it.substringBefore(".xml").substringBefore(".tmp") }, guideIds)
        sweep("playlists", { it.substringBefore(".m3u").substringBefore(".tmp") }, playlistIds)
        if (count > 0) LIVE_REPORT.add("Cleanup: deleted $count saved guide/playlist files no source uses (${freed / (1024 * 1024)} MB freed)")
    }

    private suspend fun refreshBody(
        forcePlaylists: Boolean,
        forceEpg: Boolean,
        forceIds: Set<String>,
        automatic: Boolean
    ) {
        val settings = prefs.currentSettings()
        val now = nowMs()
        val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
        var changed = false
        // Automatic checks wait while a movie or episode is playing in Nuvio's player (unless
        // an update you asked for is waiting behind this one).
        suspend fun outOfTheWay() {
            if (!automatic || !LiveTvBackground.nuvioPlaying.value || manualQueued.value) return
            LIVE_REPORT.add("Update check waiting while Nuvio's player is open")
            kotlinx.coroutines.flow.combine(LiveTvBackground.nuvioPlaying, manualQueued) { playing, manual -> !playing || manual }
                .first { it }
        }

        for (pl in playlists) {
            // Add-on lists have no file: their channels are read from the add-on (see loadAddonChannels).
            if (pl.isAddon) continue
            outOfTheWay()
            val file = playlistFile(pl.id)
            val stale = !LiveTvFiles.exists(file) ||
                now - LiveTvFiles.lastModified(file) > settings.playlistRefreshHours.coerceAtLeast(1) * HOUR
            // 24/7 series playlists are generated on this device: they are only re-read when
            // forced by id (create/remove) or first created, never on the automatic cycle.
            if ((forcePlaylists || stale || pl.id in forceIds) &&
                !(pl.isSeries && LiveTvFiles.exists(file) && pl.id !in forceIds)
            ) {
                LIVE_REPORT.add("Checking playlist \"${pl.name}\" for updates")
                setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_updating_playlist, pl.name))
                val before = if (LiveTvFiles.exists(file)) LiveTvFiles.length(file) to LiveTvFiles.lastModified(file) else null
                val result = runCatching {
                    if (pl.isStalker) {
                        // Rebuilt from the portal each time, like an Xtream list: unchanged if identical to before.
                        val old = copyForComparison(file)
                        downloadStalker(pl, file)
                        val unchanged = old != null && sameDecoded(old, file)
                        old?.let { LiveTvFiles.delete(it) }
                        if (!unchanged) markChanged(file)
                        LIVE_REPORT.add(if (unchanged) "Portal \"${pl.name}\": no changes" else "Portal \"${pl.name}\": new content")
                        !unchanged
                    } else if (pl.isXtream) {
                        val old = copyForComparison(file)
                        downloadXtream(pl, file)
                        // Xtream lists are rebuilt each time: unchanged if identical to before.
                        val unchanged = old != null && sameDecoded(old, file)
                        old?.let { LiveTvFiles.delete(it) }
                        if (!unchanged) markChanged(file)
                        LIVE_REPORT.add(if (unchanged) "Playlist \"${pl.name}\": no changes" else "Playlist \"${pl.name}\": new content")
                        !unchanged
                    } else if (pl.isSeries) {
                        downloadSeriesList(pl, file)
                    } else downloadM3u(pl, file)
                }
                // M3U links from Xtream providers (get.php with a login): the account's details.
                if (!pl.isXtream && !pl.isStalker && !pl.isSeries) refreshM3uAccount(pl)
                val err = result.exceptionOrNull()?.let { e ->
                    val unknownHost = unknownHostName(e)
                    when {
                        unknownHost != null -> "Couldn't find the provider's server ($unknownHost). Check the address, your internet, or try again later."
                        isTimeoutError(e) -> "The provider took too long to answer (timeout). It may be busy; try again later."
                        else -> e.message ?: e::class.simpleName
                    }
                }
                prefs.updatePlaylists { list ->
                    list.map {
                        if (it.id == pl.id) it.copy(lastUpdatedMs = if (err == null) now else it.lastUpdatedMs, lastError = err) else it
                    }
                }
                if (err == null) {
                    LIVE_REPORT.add("Playlist \"${pl.name}\": downloaded ${sizeLabel(LiveTvFiles.length(file))}")
                }
                if (err != null) {
                    InAppLogger.warn(TAG, "Playlist ${pl.name} failed: $err")
                    LIVE_REPORT.add("Playlist \"${pl.name}\" failed: $err" + if (pl.isXtream) " (Xtream login: server ${if (pl.xtreamServer.isBlank()) "missing" else "set"}, user ${if (pl.xtreamUsername.isBlank()) "missing" else "set"}, password ${if (pl.xtreamPassword.isBlank()) "missing" else "set"})" else "")
                }
                if (result.getOrNull() == true || (before == null && LiveTvFiles.exists(file))) changed = true
            }
        }

        // Build channels first so EPG matching knows which channels exist.
        if (changed || _channels.value.isEmpty()) {
            outOfTheWay()
            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_reading_channels))
            buildChannels()
            saveChannels() // so the next start uses it straight away
        }
        loadAddonChannels(force = false)

        val epgTargets = collectEpgTargets()
        // Files saved by earlier versions, unzipped: zipped once (see download()).
        (epgTargets.map { epgFile(it.fileId) } + playlists.map { playlistFile(it.id) }).forEach { zipInPlace(it) }
        for (target in epgTargets) {
            outOfTheWay()
            val file = epgFile(target.fileId)
            val stale = !LiveTvFiles.exists(file) ||
                now - LiveTvFiles.lastModified(file) > settings.epgRefreshHours.coerceAtLeast(1) * HOUR
            // A playlist saved again (its login, user agent…): its own guide is downloaded again too.
            val forcedHere = target.sourceId in forceIds || target.playlistId in forceIds
            if (forceEpg || stale || forcedHere || guideHoles || (target.sourceId == null && changed && !LiveTvFiles.exists(file))) {
                setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_downloading_guide, target.name))
                LIVE_REPORT.add("Downloading guide \"${target.name}\" (user agent: ${target.userAgent.ifBlank { "app default" }})")
                val result = runCatching {
                    download(
                        target.url, file, target.userAgent,
                        progressLabel = "Downloading guide \"${target.name}\"",
                        // Also whole when the guide has gone stale: a provider that keeps answering
                        // "not changed" to the short check left channels without listings overnight.
                        full = forceEpg || forcedHere || stale || guideHoles,
                        reportAs = target.name
                    )
                }
                if (result.getOrNull() == true) changed = true
                val err = result.exceptionOrNull()?.let { it.message ?: it::class.simpleName }
                if (target.sourceId != null) {
                    prefs.updateEpgSources { list ->
                        list.map { if (it.id == target.sourceId) it.copy(lastUpdatedMs = if (err == null) now else it.lastUpdatedMs, lastError = err) else it }
                    }
                }
                if (err != null) {
                    InAppLogger.warn(TAG, "EPG ${target.name} failed: $err")
                    LIVE_REPORT.add("Guide \"${target.name}\" failed: $err")
                }
            }
        }

        // A guide kept in the database fills in in the background (empty for a moment), so an
        // empty list then doesn't mean there's no guide: only re-match if something changed.
        // "Update guide now" always matches the guides again, even when the files came back
        // unchanged: a guide matched wrong or stored empty was otherwise kept until a file
        // changed, so pressing Update did nothing for it.
        if (changed || forceEpg || guideHoles || (_programs.value.isEmpty() && (!guideInDb || storedGuideEmpty))) {
            storedGuideEmpty = false
            guideHoles = false
            outOfTheWay()
            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_matching_guide_data))
            buildPrograms(settings, epgTargets)
        }
        _status.value = LiveTvStatus(loading = false, loadedOnce = true)
    }

    private suspend fun rebuildLocked() {
        // Reading the saved channels and guide takes a second or two and changes nothing, so no
        // "Loading channels…" bubble for it (people took it for a full reload every time). The
        // bubble only shows if the playlists really have to be read again.
        setStatus(loading = true, message = null, quiet = true)
        val profileId = activeProfileId()
        pruneEmptyAggregatePlaylist(profileId)
        ensureAggregatePlaylist(profileId)
        refreshAggregateIfDefinitionsChanged(profileId)
        // The channel list as it was last read, when no playlist has changed since: Live TV
        // (Favorites included) appears straight away instead of re-reading every playlist file.
        var t0 = nowMs()
        // The stored guide is read at the same time as the channel list (it only has to be
        // checked against the channels afterwards), so the two waits overlap.
        val guidePreRead = scope.async(musicIoDispatcher) { preReadGuide() }
        if (!loadSavedChannels()) {
            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_loading_channels))
            buildChannels()
            saveChannels()
            LIVE_REPORT.add("Channels re-read from playlists: ${_channels.value.size} in ${nowMs() - t0} ms (memory ${memoryLabel()})")
        } else {
            LIVE_REPORT.add("Saved channel list used: ${_channels.value.size} channels in ${nowMs() - t0} ms (memory ${memoryLabel()})")
        }
        loadAddonChannels(force = false)
        loadGroupOrder()
        val targets = collectEpgTargets()
        val settings = prefs.currentSettings()
        // The guide as it was last matched, if nothing it depends on has changed: the guide
        // fills in straight away instead of re-reading every guide file at each start.
        t0 = nowMs()
        if (!loadGuideFromDb(settings, targets, guidePreRead.await())) {
            if (dropRemovedPlaylistsFromGuide(settings, targets)) {
                LIVE_REPORT.add("Guide kept: turned-off playlists' channels taken out in ${nowMs() - t0} ms")
            } else {
                buildPrograms(settings, targets)
                LIVE_REPORT.add("Guide re-read from guide files in ${nowMs() - t0} ms")
            }
        } else {
            LIVE_REPORT.add("Stored guide used: ${_programs.value.size} channels with listings in ${nowMs() - t0} ms")
        }
        _status.value = LiveTvStatus(loading = false, loadedOnce = true)
    }

    /**
     * Reads the channels of the add-on lists that are switched on. Each list is a playlist (its
     * enabled flag is the switch, as on the TV app); its count and error go back onto that playlist.
     */
    private suspend fun loadAddonChannels(force: Boolean) {
        migrateAddonChannelRows()
        val lists = prefs.currentPlaylists().filter { it.isAddon }
        val sources = lists.map { pl ->
            AddonChannelSource(
                id = pl.id,
                // The list's address (the add-on's address, as the TV saves it). The loader matches it to
                // the installed add-on once they have loaded.
                manifestUrl = pl.url,
                addonName = pl.name.substringBefore(" · "),
                catalogId = pl.addonCatalog,
                catalogName = pl.name.substringAfter(" · ", pl.name),
                enabled = pl.enabled,
            )
        }
        // The status line shows that the add-on lists are being read (they can take minutes: paced requests, one per catalog page).
        if (sources.any { it.enabled }) setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_loading_channels))
        // Group ids as the other apps make them: the group's title, with the list's id in front only when more than
        // one IPTV playlist is on. Add-on lists don't count, so this matches the playlist channels' rule above.
        val multi = prefs.currentPlaylists().filter { it.liveEnabled }.count { !it.isAddon && !it.isSeries } > 1
        // The channels are shown after each page is read, so a long list fills in while it loads; then as the final list.
        fun showAddonChannels(read: List<LiveChannel>) {
            val addonChannels = read.map { c ->
                val groupId = if (multi) "${c.sourceId}::${c.group}" else c.group
                if (groupId == c.groupId) c else c.copy(groupId = groupId)
            }
            _channels.value = _channels.value.filter { it.addon == null } + addonChannels
        }
        val imported = AddonChannelRepository.load(
            sources,
            force,
            onChannels = ::showAddonChannels,
            onProgress = { source, count ->
                setStatus(loading = true, message = kotlinx.coroutines.runBlocking {
                    getString(Res.string.live_tv_ui_status_loading_channels_count, source.addonName, formatCount(count))
                })
            },
            savedFileName = "addon_channels.json",
        )
        showAddonChannels(imported.channels)
        if (lists.isNotEmpty()) {
            val now = nowMs()
            prefs.updatePlaylists { current ->
                current.map { pl ->
                    if (!pl.isAddon) pl else pl.copy(
                        channelCount = imported.counts[pl.id] ?: 0,
                        lastError = imported.errors[pl.id],
                        lastUpdatedMs = if (pl.id in imported.counts && pl.id !in imported.errors) now else pl.lastUpdatedMs,
                    )
                }
            }
        }
        InAppLogger.info(TAG, "Add-on lists on=${sources.count { it.enabled }}, imported=${imported.channels.size}, errors=${imported.errors.size}")
        LIVE_REPORT.add("Add-on Live TV catalogs: ${imported.channels.size} channels")
    }

    /**
     * Add-on lists saved the earlier way (one row per catalog, beside the playlists) become playlists,
     * once. Only switched-on rows are kept; the rows are cleared after. Waits until the add-ons are loaded,
     * so each list gets its catalog type.
     */
    private suspend fun migrateAddonChannelRows() {
        val rows = prefs.currentAddonChannelSources()
        if (rows.isEmpty()) return
        // This runs before AddonChannelRepository.load, so the add-ons are started here, and the add-on list
        // is read only once they have loaded (or failed, or 45 seconds passed), so each list gets its
        // catalog's own type. There are rows, so an empty add-on list means it has not arrived yet.
        AddonRepository.initialize()
        AddonChannelRepository.awaitAddonsSettled(expectAddons = rows.any { it.enabled })
        val installed = AddonRepository.uiState.value.addons
        if (installed.isEmpty() || installed.any { it.manifest == null && it.isRefreshing }) return
        val existing = prefs.currentPlaylists()
        var unresolved = false
        val added = rows.filter { it.enabled }.mapNotNull { row ->
            // A catalog whose add-on or catalog isn't known yet stays as a row, and is tried again later.
            val catalog = installed.firstOrNull { sameAddonAddress(it.manifestUrl, row.manifestUrl) }
                ?.manifest?.catalogs?.firstOrNull { it.id == row.catalogId }
            if (catalog == null) {
                unresolved = true
                return@mapNotNull null
            }
            val type = liveCatalogType(catalog.type)
            val base = addonBaseOf(row.manifestUrl)
            // The same check as addAddonList: same address, catalog and type.
            if (existing.any { it.isAddon && sameAddonAddress(it.url, base) && liveCatalogType(it.addonType) == type && it.addonCatalog == row.catalogId }) return@mapNotNull null
            PlaylistSource(
                id = addonListId(base, row.catalogId, type),
                name = listOf(row.addonName, row.catalogName).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Add-on channels" },
                url = base,
                sourceType = PlaylistSource.ADDON_TYPE,
                addonType = type,
                addonCatalog = row.catalogId,
                importVod = false,
            )
        }
        if (added.isNotEmpty()) prefs.updatePlaylists { it + added }
        // Rows are cleared only once every one of them has become a list.
        if (unresolved) return
        prefs.updateAddonChannelSources { emptyList() }
    }

    /**
     * An add-on's Live TV catalog added as a list (a playlist). The same catalog added again is left as
     * it is. Returns the list's id.
     */
    suspend fun addAddonList(name: String, addonUrl: String, type: String, catalogId: String): String {
        val base = addonBaseOf(addonUrl)
        val liveType = liveCatalogType(type)
        prefs.currentPlaylists().firstOrNull {
            it.isAddon && sameAddonAddress(it.url, base) && liveCatalogType(it.addonType) == liveType && it.addonCatalog == catalogId
        }?.let { return it.id }
        val id = addonListId(base, catalogId, liveType)
        prefs.updatePlaylists {
            it + PlaylistSource(
                id = id, name = name.ifBlank { "Add-on channels" }, url = base,
                sourceType = PlaylistSource.ADDON_TYPE, addonType = liveType, addonCatalog = catalogId,
                importVod = false,
            )
        }
        refreshAddonChannels(force = true)
        return id
    }

    /** An add-on list switched on or off: its channels are added to or taken out of the guide. */
    suspend fun setAddonListEnabled(id: String, enabled: Boolean) {
        // When it changed travels with it: the most recent on/off change wins across devices.
        val now = nowMs()
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(enabled = enabled, enabledAt = now) else it } }
        refreshAddonChannels(force = true)
    }

    /** Which parts of a saved copy's fingerprint differ (for the start-up report). */
    private fun fingerprintDiff(old: String, new: String): String {
        val a = old.split('|', ',').toSet()
        val b = new.split('|', ',').toSet()
        val changed = (b - a).take(4).joinToString("; ") { it.take(60) }
        return if (changed.isBlank()) "format changed" else "changed: $changed"
    }

    // ---------------------------------------------------------------- saved channel list

    private val savedChannelsFile = "channels_cache3.bin"

    /** Everything the channel list is built from; a different value means it must be re-read. */
    private suspend fun channelsFingerprint(): String {
        val catchupCap = prefs.currentSettings().catchupDaysCap
        val sb = StringBuilder().append(CHANNELS_CACHE_VERSION).append('|')
        prefs.currentPlaylists().filter { it.liveEnabled }.forEach { pl ->
            val f = playlistFile(pl.id)
            sb.append(
                playlistFingerprintSegment(
                    playlistId = pl.id,
                    nameHash = pl.name.hashCode(),
                    userAgentHash = pl.effectiveUserAgent.hashCode(),
                    fileLength = LiveTvFiles.length(f),
                    contentStamp = contentStamp(f),
                    catchupDaysCap = catchupCap,
                )
            ).append(',')
        }
        return sb.toString()
    }

    /**
     * Saved channel list, format 3: not zipped (unzipping cost more than reading a slightly
     * bigger file on TV boxes), and text that repeats across channels (playlist, group,
     * catch-up type) stored once and referred to by number. Faster to read, less memory.
     */
    private suspend fun loadSavedChannels(): Boolean = withContext(musicIoDispatcher) {
        runCatching { LiveTvFiles.delete("channels_cache.bin") } // the old zipped format
        if (!LiveTvFiles.exists(savedChannelsFile)) return@withContext false
        val expected = channelsFingerprint()
        val readStart = nowMs()
        runCatching {
            val raw = LiveTvFiles.readBytes(savedChannelsFile) ?: return@withContext false
            val rawBytes = raw.size
            LIVE_REPORT.add("Saved channel list read: ${sizeLabel(rawBytes.toLong())} in ${nowMs() - readStart} ms (memory ${memoryLabel()})")
            val input = LiveTvDataReader(raw)
            val stored = input.readUTF()
            if (stored != expected) {
                LIVE_REPORT.add("Saved channel list out of date: ${fingerprintDiff(stored, expected)}")
                return@withContext false
            }
            val epg = HashMap<String, List<String>>()
            repeat(input.readInt()) {
                val id = input.readUTF()
                epg[id] = List(input.readInt()) { input.readUTF() }
            }
            val table = Array(input.readInt()) { input.readUTF() }
            fun shared(): String = table[input.readInt()]
            fun opt(): String? = if (input.readBoolean()) input.readUTF() else null
            val count = input.readInt()
            // An empty saved list is never trusted: it can be left from a load that didn't finish (add-on lists,
            // or a slow read), and then nothing would ever read the playlists again. Read them again instead.
            if (count == 0) {
                LIVE_REPORT.add("Saved channel list is empty, reading the playlists again")
                return@withContext false
            }
            val list = ArrayList<LiveChannel>(count)
            repeat(count) {
                val key = input.readUTF()
                val sourceId = shared()
                val sourceName = shared()
                val name = input.readUTF()
                val tvgId = opt()
                val tvgName = opt()
                val logo = opt()
                val groupId = shared()
                val group = shared()
                val number = input.readInt()
                val url = input.readUTF()
                val headerCount = input.readInt()
                val headers: Map<String, String> = if (headerCount == 0) emptyMap()
                else HashMap<String, String>(headerCount * 2).apply { repeat(headerCount) { put(shared(), input.readUTF()) } }
                val catchup = if (input.readBoolean()) CatchupInfo(shared(), opt(), input.readInt(), input.readDouble()) else null
                val drm = if (input.readBoolean()) {
                    val scheme = shared()
                    val license = input.readUTF()
                    val lh = HashMap<String, String>().apply { repeat(input.readInt()) { put(input.readUTF(), input.readUTF()) } }
                    com.nuvio.app.livetv.model.DrmInfo(scheme, license, lh, opt())
                } else null
                list += LiveChannel(key, sourceId, sourceName, name, tvgId, tvgName, logo, groupId, group, number, url, headers, catchup, drm)
            }
            embeddedEpgUrls.clear()
            embeddedEpgUrls.putAll(epg)
            _channels.value = list
            LIVE_REPORT.add(
                "Saved channel list decoded: ${list.size} channels in ${nowMs() - readStart} ms (memory ${memoryLabel()})"
            )
            true
        }.getOrElse {
            InAppLogger.warn(TAG, "Saved channel list unreadable: ${it.message}")
            false
        }
    }

    private suspend fun saveChannels() = withContext(musicIoDispatcher) {
        val saveStart = nowMs()
        val fingerprint = channelsFingerprint()
        runCatching {
            val list = _channels.value
            // Text shared by many channels, stored once.
            val index = LinkedHashMap<String, Int>()
            fun id(v: String): Int = index.getOrPut(v) { index.size }
            list.forEach { c ->
                id(c.sourceId); id(c.sourceName); id(c.groupId); id(c.group)
                c.headers.keys.forEach { id(it) }
                c.catchup?.let { id(it.type) }
                c.drm?.let { id(it.scheme) }
            }
            val out = LiveTvDataWriter(256 * 1024)
            fun opt(v: String?) { out.writeBoolean(v != null); if (v != null) out.writeUTF(v) }
            out.writeUTF(fingerprint)
            out.writeInt(embeddedEpgUrls.size)
            embeddedEpgUrls.forEach { (eid, urls) -> out.writeUTF(eid); out.writeInt(urls.size); urls.forEach { out.writeUTF(it) } }
            out.writeInt(index.size)
            index.keys.forEach { out.writeUTF(it) }
            out.writeInt(list.size)
            list.forEach { c ->
                out.writeUTF(c.key)
                out.writeInt(index.getValue(c.sourceId)); out.writeInt(index.getValue(c.sourceName))
                out.writeUTF(c.name)
                opt(c.tvgId); opt(c.tvgName); opt(c.logo)
                out.writeInt(index.getValue(c.groupId)); out.writeInt(index.getValue(c.group))
                out.writeInt(c.number)
                out.writeUTF(c.url)
                out.writeInt(c.headers.size)
                c.headers.forEach { (k, v) -> out.writeInt(index.getValue(k)); out.writeUTF(v) }
                out.writeBoolean(c.catchup != null)
                c.catchup?.let { cu -> out.writeInt(index.getValue(cu.type)); opt(cu.source); out.writeInt(cu.days); out.writeDouble(cu.correctionHours) }
                out.writeBoolean(c.drm != null)
                c.drm?.let { d ->
                    out.writeInt(index.getValue(d.scheme)); out.writeUTF(d.license)
                    out.writeInt(d.licenseHeaders.size); d.licenseHeaders.forEach { (k, v) -> out.writeUTF(k); out.writeUTF(v) }
                    opt(d.manifestType)
                }
            }
            val bytes = out.toByteArray()
            if (!LiveTvFiles.writeBytes(savedChannelsFile, bytes)) error("write failed")
            LIVE_REPORT.add(
                "Channel list saved: ${list.size} channels, ${sizeLabel(bytes.size.toLong())} in ${nowMs() - saveStart} ms " +
                    "(memory ${memoryLabel()})"
            )
        }.onFailure { InAppLogger.warn(TAG, "Couldn't save the channel list: ${it.message}") }
    }

    // ---------------------------------------------------------------- saved guide

    /** Assign EPG needs the full guide-channel lists, which the saved guide skips. */
    @Volatile private var epgDetailsPending = false

    // ---------------------------------------------------------------- hidden channels

    /** The channels the stored guide left out (hidden in every profile), as last stored. */
    private val skippedFile = "guide_skipped.txt"
    @Volatile private var guideSkipped: Set<String>? = null

    private fun saveSkipped(keys: Set<String>) {
        guideSkipped = keys
        runCatching {
            val out = LiveTvDataWriter()
            out.writeInt(keys.size)
            keys.forEach { out.writeUTF(it) }
            val bytes = LiveTvPlatform.gzipBytes(out.toByteArray(), bestSpeed = false) ?: error("gzip failed")
            if (!LiveTvFiles.writeBytes(skippedFile, bytes)) error("write failed")
        }
    }

    /** Null for a guide stored before channels were left out (it has everything). */
    private fun loadSkipped(): Set<String>? = guideSkipped ?: runCatching {
        if (!LiveTvFiles.exists(skippedFile)) return@runCatching null
        val raw = LiveTvFiles.readBytes(skippedFile) ?: return@runCatching null
        val bytes = LiveTvPlatform.gunzipBytes(raw) ?: error("not gzip")
        val input = LiveTvDataReader(bytes)
        HashSet<String>().apply { repeat(input.readInt()) { add(input.readUTF()) } }
    }.getOrNull()?.also { guideSkipped = it }

    private var hiddenWatch: kotlinx.coroutines.Job? = null

    /** Follows hiding and showing groups and channels (in any profile) once the guide is loaded. */
    private fun watchHidden() {
        if (hiddenWatch != null) return
        hiddenWatch = scope.launch {
            prefs.hiddenEverywhere.collectLatest {
                delay(2_000) // a few changes in a row are handled together
                // Once started, finished (a newer change waits its turn instead of cutting it short).
                withContext(kotlinx.coroutines.NonCancellable) { mutex.withLock { syncHidden() } }
            }
        }
    }

    /**
     * Keeps the stored guide in step with what's hidden everywhere:
     *  - newly hidden channels: their listings are deleted (nothing is read);
     *  - channels shown again: the guide is read from the saved guide files, so they get listings.
     */
    private suspend fun syncHidden() = withContext(musicIoDispatcher) {
        if (!guideInDb) return@withContext
        val channels = _channels.value
        if (channels.isEmpty()) return@withContext
        val hidden = prefs.currentHiddenEverywhere()
        val nowHidden = channels.filter { hidden.hides(it.key, it.groupId, it.group) }.mapTo(HashSet()) { it.key }
        val skipped = loadSkipped() ?: emptySet() // older guides stored every channel
        val keys = channels.mapTo(HashSet()) { it.key }
        val shownAgain = skipped.filter { it in keys && it !in nowHidden }
        if (shownAgain.isNotEmpty()) {
            LIVE_REPORT.add("Guide: ${shownAgain.size} channels shown again, reading their listings")
            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_updating_guide))
            buildPrograms(prefs.currentSettings(), collectEpgTargets())
            _status.value = LiveTvStatus(loading = false, loadedOnce = true)
            return@withContext
        }
        val newlyHidden = nowHidden - skipped
        if (newlyHidden.isEmpty()) return@withContext
        runCatching { guideDb.deleteChannels(newlyHidden) }.onFailure { InAppLogger.warn(TAG, "Couldn't drop hidden listings: ${it.message}") }
        _programs.value = _programs.value - newlyHidden
        saveSkipped(skipped.filterTo(HashSet()) { it in keys } + newlyHidden)
        scheduleCompact()
    }

    private var compactJob: kotlinx.coroutines.Job? = null

    /** Gives the guide database's empty space back, a little after a big change, out of the way. */
    private fun scheduleCompact() {
        compactJob?.cancel()
        compactJob = scope.launch {
            delay(30_000)
            LiveTvBackground.awaitIdle()
            mutex.withLock { withContext(musicIoDispatcher) { guideDb.compact() } }
        }
    }

    /**
     * What Assign EPG needs when the stored guide was used: only the guides' channel lists. It
     * used to read every guide again here (minutes on big guides, "Reading guide…" as soon as
     * Assign EPG opened), but the automatic matches come from the stored guide and the channel
     * lists are saved or read on their own, which is all Assign EPG uses.
     */
    fun ensureEpgDetails() {
        if (!epgDetailsPending) return
        epgDetailsPending = false
        ensureSourceLists()
    }

    private val savedGuideFile = "guide_cache.bin"

    // ---------------------------------------------------------------- guide database

    /** The time span currently loaded from the guide database (all of it if the database isn't used). */
    @Volatile private var loadedFrom = Long.MAX_VALUE
    @Volatile private var loadedTo = Long.MIN_VALUE
    @Volatile private var guideInDb = false
    /** The stored guide turned out to have no listings around now: match the guides again. */
    @Volatile private var storedGuideEmpty = false

    /** The stored guide is missing listings for many channels that were matched (it ran out for them). */
    @Volatile private var guideHoles = false
    @Volatile private var holeRefreshTried = false
    private val rangeMutex = Mutex()

    private fun defaultWindow(now: Long = nowMs()) = (now - 3 * HOUR) to (now + 12 * HOUR + RANGE_SLACK_MS)

    /**
     * Opening Live TV: if the guide database matches the current guide and channels, read just
     * the hours around now. Instant, however big the guide is.
     */
    /** What [preReadGuide] read ahead: the stored fingerprint, and the priority channels' listings. */
    private class GuidePreRead(val fingerprint: String?, val from: Long, val to: Long, val window: Map<String, List<EpgProgram>>)

    /** Channels to fill in first: the group you were last looking at, and your Favorites. */
    private val priorityFile = "guide_priority.txt"

    private fun priorityKeys(): List<String> =
        runCatching { LiveTvFiles.read(priorityFile)?.lines()?.filter { it.isNotBlank() } }.getOrNull().orEmpty()

    /** Loads these channels' listings straight away if they aren't loaded yet (the group you open). */
    fun loadChannelsNow(keys: List<String>) {
        if (!guideInDb || keys.isEmpty()) return
        scope.launch(musicIoDispatcher) {
            val missing = keys.distinct().filter { it !in _programs.value }
            if (missing.isEmpty()) return@launch
            val got = runCatching { guideDb.range(loadedFrom, loadedTo, light = true, channels = missing) }.getOrNull() ?: return@launch
            rangeMutex.withLock {
                val cur = _programs.value
                _programs.value = cur + got.filterKeys { it !in cur }
            }
        }
    }

    /** Remembers which channels to load first next time, and loads them now if needed. */
    fun rememberPriority(keys: List<String>) {
        val list = keys.distinct().take(600)
        if (list.isEmpty()) return
        scope.launch(musicIoDispatcher) {
            runCatching { LiveTvFiles.write(priorityFile, list.joinToString("\n")) }
            if (!guideInDb) return@launch
            val missing = list.filter { it !in _programs.value }
            if (missing.isEmpty()) return@launch
            val got = runCatching { guideDb.range(loadedFrom, loadedTo, light = true, channels = missing) }.getOrNull() ?: return@launch
            rangeMutex.withLock { _programs.value = _programs.value + got }
        }
    }

    private fun preReadGuide(): GuidePreRead? = runCatching {
        val now = nowMs()
        val from = now - 60 * 60 * 1000L
        val to = now + 4 * HOUR
        val fp = guideDb.fingerprint() ?: return@runCatching null
        val keys = priorityKeys()
        val t0 = nowMs()
        val window = if (keys.isEmpty()) emptyMap() else guideDb.range(from, to, light = true, channels = keys)
        if (keys.isNotEmpty()) {
            LIVE_REPORT.add(
                "First guide read: ${keys.size} priority channels, ${window.size} with listings in ${nowMs() - t0} ms " +
                    "(memory ${memoryLabel()})"
            )
        }
        GuidePreRead(fp, from, to, window)
    }.getOrNull()

    /**
     * Opening Live TV: if the guide database matches the current guide and channels, show the
     * channels you were last looking at straight away (read ahead, short form), then fill in all
     * the others in the background. Instant, however big the guide is.
     */
    private suspend fun loadGuideFromDb(settings: LiveTvSettings, targets: List<EpgTarget>, pre: GuidePreRead?): Boolean = withContext(musicIoDispatcher) {
        if (_channels.value.isEmpty()) return@withContext false
        runCatching { LiveTvFiles.delete(savedGuideFile) } // the old single-file copy isn't used any more
        val expected = guideFingerprint(settings, targets)
        val stored = pre?.fingerprint ?: runCatching { guideDb.fingerprint() }.getOrNull()
        // Guides stored before Nuvio-created 24/7 channels were left out of matching included
        // them in the channel stamp. Adopt the new stamp instead of re-matching every guide on upgrade.
        val seriesKeys = _channels.value.asSequence()
            .filter { LiveTvSeries.is24Ref(it.url) }
            .mapTo(HashSet()) { it.key }
        val aggregatePrefix = LiveTvSeries.AGGREGATE_ID + "|"
        var adopted = false
        if (stored != expected) {
            val legacyExpected = guideFingerprint(settings, targets, include247Channels = true)
            if (stored == legacyExpected) {
                val ok = runCatching {
                    guideDb.adoptFingerprint(
                        expected,
                        guideParts(settings, targets, expected),
                        dropChannels = seriesKeys,
                        dropChannelPrefix = aggregatePrefix
                    )
                }.onFailure { InAppLogger.warn(TAG, "Couldn't adopt stored guide fingerprint: ${it.message}") }.isSuccess
                if (ok) {
                    adopted = true
                    LIVE_REPORT.add("Stored guide adopted without re-matching 24/7 channels")
                }
            }
        }
        if (stored != expected && !adopted) {
            LIVE_REPORT.add(if (stored == null) "No stored guide yet" else "Stored guide out of date: ${fingerprintDiff(stored, expected)}")
            return@withContext false
        }
        val now = nowMs()
        val from = pre?.from ?: (now - 60 * 60 * 1000L)
        val to = pre?.to ?: (now + 4 * HOUR)
        val preWindow = mutableProgramsCopy(pre?.window.orEmpty()) { it !in seriesKeys && !it.startsWith(aggregatePrefix) }
        _programs.value = mergeSeriesPrograms(preWindow, from, to)
        fullRangeChannels.clear(); _guideGeneration.value++
        val storedAuto = runCatching { guideDb.autoMatches() }.getOrDefault(emptyMap())
        _autoMatches.value = filterSeriesAutoMatches(storedAuto, _channels.value)
        loadedFrom = from
        loadedTo = to
        guideInDb = true
        lightPrograms = true
        epgDetailsPending = true
        // The guides' channel lists (for Assign EPG), saved last time the guides were read, so
        // they're ready without a Full Scan.
        if (_epgSources.value.isEmpty()) scope.launch(musicIoDispatcher) { loadSourceLists(targets) }
        LIVE_REPORT.add("First channels' listings ready: ${_programs.value.size} channels (memory ${memoryLabel()})")
        // Everything else (short form, the usual hours), in the background, in one read.
        rangeBusy.value = true
        scope.launch(LiveTvBackground.reads) {
          try {
            val t0 = nowMs()
            val (fullFrom, fullTo) = defaultWindow()
            val rest = runCatching { guideDb.range(fullFrom, fullTo, light = true) }.getOrNull()
            if (rest != null) rangeMutex.withLock {
                // The range read is already a fresh map: merge in place instead of copying all
                // 40k channels twice (HashMap(rest) plus mergeSeriesPrograms' own copy).
                val merged = when (rest) {
                    is HashMap<*, *> -> @Suppress("UNCHECKED_CAST") (rest as HashMap<String, List<EpgProgram>>)
                    else -> HashMap(rest)
                }
                _programs.value.forEach { (k, v) -> if ((merged[k]?.size ?: 0) < v.size) merged[k] = v }
                _programs.value = mergeSeriesPrograms(merged, fullFrom, fullTo)
                loadedFrom = minOf(loadedFrom, fullFrom)
                loadedTo = maxOf(loadedTo, fullTo)
            }
            LIVE_REPORT.add(
                "All channels' listings ready: ${_programs.value.size} channels in ${nowMs() - t0} ms " +
                    "(memory ${memoryLabel()})"
            )
            // The stored guide has nothing for now or the next hours (it was stored empty, or
            // all of it has run out): it was still taken as up to date, so the guide stayed
            // empty until a playlist or guide changed. Match the guide files again now (and
            // download them again if they're old too).
            // Same when it only ran out for many of the channels (not all of them): the guide
            // was used as up to date and those channels stayed empty until Update was pressed.
            val matched = _autoMatches.value.keys
            val missing = matched.count { _programs.value[it].isNullOrEmpty() }
            // At most once every 3 hours (a download, even an unchanged one, resets the file's
            // date), so a guide that simply has no listings for many channels isn't fetched at every start.
            val checkedRecently = targets.none { nowMs() - LiveTvFiles.lastModified(epgFile(it.fileId)) > 3 * HOUR }
            // And once per run of the app: a provider whose guide simply lacks many channels would
            // otherwise have the whole guide downloaded and read again every few hours, which
            // makes the app crawl while it works.
            if (!holeRefreshTried && !checkedRecently && _programs.value.isNotEmpty() && matched.size >= 20 && missing * 100 > matched.size * 15 && targets.isNotEmpty()) {
                holeRefreshTried = true
                guideHoles = true
                LIVE_REPORT.add("Stored guide has no listings now for $missing of ${matched.size} matched channels: updating the guides")
                scope.launch { runCatching { refreshStale() } }
            }
            if (_programs.value.isEmpty() && _channels.value.isNotEmpty() && targets.isNotEmpty()) {
                storedGuideEmpty = true
                // Also download the guides whole (not "only if changed"): a guide file that stopped
                // refreshing kept being matched again and again, still empty. At most every 3 hours.
                guideHoles = !checkedRecently
                LIVE_REPORT.add("Stored guide has no listings for now: reading the guides again")
                scope.launch { runCatching { refreshStale() } }
            }
          } finally {
            rangeBusy.value = false
            pendingRange?.let { (f, t) -> pendingRange = null; ensureRange(f, t) }
          }
        }
        true
    }

    /** Programs in memory may be the short form (no descriptions): see [programDetails]. */
    @Volatile var lightPrograms = false
        private set

    /** One show's full details (description, cast…), from the stored guide. */
    suspend fun programDetails(channelKey: String, startMs: Long): EpgProgram? = withContext(musicIoDispatcher) {
        _channels.value.firstOrNull { it.key == channelKey && LiveTvSeries.is24Ref(it.url) }?.let { ch ->
            return@withContext seriesProgramsFor(ch, startMs - 48 * HOUR, startMs + 48 * HOUR)
                ?.firstOrNull { it.startMs == startMs }
        }
        if (!guideInDb) null else runCatching { guideDb.program(channelKey, startMs) }.getOrNull()
    }

    /**
     * Makes sure listings for [fromMs]..[toMs] are loaded (scrolling the guide ahead or back,
     * catch-up). Reads only what's missing; does nothing when the database isn't in use.
     */
    /** A big read is running: further requests wait for it instead of starting another. */
    private val rangeBusy = atomic(false)

    /** True while the guide is being read in bulk (start-up): other big guide searches wait for it. */
    fun guideReadBusy(): Boolean = rangeBusy.value
    @Volatile private var pendingRange: Pair<Long, Long>? = null

    fun ensureRange(fromMs: Long, toMs: Long) {
        dropOldHours(fromMs)
        if (!guideInDb || (fromMs >= loadedFrom && toMs <= loadedTo)) return
        if (!rangeBusy.compareAndSet(false, true)) {
            // One read at a time (each covers every channel): remember the widest request.
            val p = pendingRange
            pendingRange = if (p == null) fromMs to toMs else minOf(p.first, fromMs) to maxOf(p.second, toMs)
            return
        }
        scope.launch(LiveTvBackground.reads) {
          try {
            // Read without holding the lock (a big read used to make everything else wait for it,
            // like a group you just opened); only the merge is locked.
            val from = minOf(fromMs, loadedFrom)
            // A few hours extra ahead: the guide asks for "12 hours from now" every 30 seconds,
            // and without slack each ask went past what was loaded by 30 seconds.
            val to = maxOf(toMs + RANGE_SLACK_MS, loadedTo)
            // Only the hours not loaded yet. It used to read everything from the earliest hour
            // loaded to the latest again, for every channel, each time the guide was scrolled
            // further ahead: the further you went, the longer each read took, so new listings
            // took up to a minute to appear at the end of what was shown.
            val haveSome = loadedFrom != Long.MAX_VALUE && loadedTo != Long.MIN_VALUE && loadedFrom < loadedTo
            val parts = if (!haveSome || to <= loadedFrom || from >= loadedTo) listOf(from to to)
            else buildList {
                if (from < loadedFrom) add(from to loadedFrom)
                if (to > loadedTo) add(loadedTo to to)
            }
            val reads = parts.map { (f, t) ->
                runCatching { guideDb.range(f, t, light = lightPrograms) }.getOrNull() ?: return@launch
            }
            rangeMutex.withLock {
                if (fromMs >= loadedFrom && toMs <= loadedTo) return@withLock
                val merged = HashMap(_programs.value)
                reads.forEach { got ->
                    got.forEach { (ch, list) ->
                        val cur = merged[ch]
                        merged[ch] = if (cur.isNullOrEmpty()) list else {
                            // Shows running across the edge come back in both reads: once each.
                            val starts = cur.mapTo(HashSet()) { it.startMs }
                            val extra = list.filter { it.startMs !in starts }
                            if (extra.isEmpty()) cur else (cur + extra).sortedBy { it.startMs }
                        }
                    }
                }
                _programs.value = mergeSeriesPrograms(merged, from, to)
                loadedFrom = minOf(from, loadedFrom)
                loadedTo = maxOf(to, loadedTo)
            }
          } finally {
            rangeBusy.value = false
            pendingRange?.let { (f, t) -> pendingRange = null; ensureRange(f, t) }
          }
        }
    }

    @Volatile private var lastDropAt = 0L

    /**
     * Lets go of listings that ended long ago. New hours were added as time passed but old ones
     * were never dropped, and TV boxes keep the app open for days: memory slowly filled with
     * days of past listings for every channel, and the app got slower the longer the box stayed
     * on. Anything older than a day before what the guide asks for goes (at most every 30
     * minutes); scrolling back for catch-up reads those hours from the guide database again.
     * Only when the guide is kept in the database, so nothing is ever lost.
     */
    private fun dropOldHours(fromMs: Long) {
        if (!guideInDb || loadedFrom == Long.MAX_VALUE) return
        val now = nowMs()
        if (now - lastDropAt < 30 * 60_000L) return
        val cutoff = minOf(fromMs - RANGE_SLACK_MS, now - 24 * HOUR)
        if (loadedFrom >= cutoff) return
        lastDropAt = now
        scope.launch(LiveTvBackground.quiet) {
            rangeMutex.withLock {
                if (loadedFrom >= cutoff) return@withLock
                val cur = _programs.value
                val needsDrop = cur.values.any { list -> list.isNotEmpty() && list[0].stopMs <= cutoff }
                if (needsDrop) {
                    val next = HashMap<String, List<EpgProgram>>(cur.size)
                    cur.forEach { (key, list) ->
                        // Lists are in start order: only ones that begin before the cutoff change
                        // (the others are kept as they are, so their guide rows needn't redraw).
                        if (list.isNotEmpty() && list[0].stopMs <= cutoff) {
                            val kept = list.filter { it.stopMs > cutoff }
                            if (kept.isNotEmpty()) next[key] = kept
                        } else next[key] = list
                    }
                    _programs.value = next
                }
                loadedFrom = cutoff
            }
        }
    }

    // ---------------------------------------------------------------- a group's full guide

    /** Channels whose listings are loaded for the whole guide (as many days ahead as set). */
    private val fullRangeChannels = LockedSet<String>()

    /**
     * Goes up each time the guide in memory is replaced with just the hours around now (a guide
     * update, a rebuild after changing Guide Days Ahead…). The guide screen then asks for its
     * group's days ahead again: before, they were only asked for when you changed group, so
     * after an update the guide ran out "tomorrow" whatever Guide Days Ahead was set to.
     */
    private val _guideGeneration = MutableStateFlow(0)
    val guideGeneration: StateFlow<Int> = _guideGeneration.asStateFlow()
    private var fullRangeJob: kotlinx.coroutines.Job? = null

    /**
     * The group on screen: its channels' listings for every day the guide keeps (Guide Days
     * Ahead), read in the background, so scrolling ahead in it never runs into the end of
     * what's loaded. Only the group's channels (at most [MAX_FULL_RANGE_CHANNELS], from the
     * top): all days for every channel of every playlist would be too much for smaller boxes.
     */
    fun ensureFullRange(channelKeys: List<String>) {
        if (!guideInDb || channelKeys.isEmpty()) return
        val todo = channelKeys.take(MAX_FULL_RANGE_CHANNELS).filter { it !in fullRangeChannels }
        if (todo.isEmpty()) return
        fullRangeJob?.cancel()
        fullRangeJob = scope.launch(LiveTvBackground.reads) {
            val settings = prefs.currentSettings()
            val now = nowMs()
            val from = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
            val to = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR
            // A batch at a time, so the first channels fill in quickly and a group change
            // stops the rest.
            for (batch in todo.chunked(60)) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val got = runCatching { guideDb.range(from, to, light = lightPrograms, channels = batch) }.getOrNull() ?: return@launch
                rangeMutex.withLock {
                    val current = _programs.value
                    val updates = ArrayList<Pair<String, List<EpgProgram>>>(batch.size)
                    batch.forEach { ch ->
                        val list = got[ch].orEmpty()
                        val cur = current[ch]
                        val next = when {
                            list.isEmpty() -> cur ?: return@forEach
                            cur.isNullOrEmpty() -> list
                            else -> {
                                val starts = cur.mapTo(HashSet()) { it.startMs }
                                val extra = list.filter { it.startMs !in starts }
                                if (extra.isEmpty()) cur else (cur + extra).sortedBy { it.startMs }
                            }
                        }
                        if (next !== cur) updates += ch to next
                    }
                    if (updates.isNotEmpty()) {
                        val merged = HashMap(current)
                        updates.forEach { (ch, list) -> merged[ch] = list }
                        _programs.value = merged
                    }
                }
                fullRangeChannels += batch
            }
        }
    }

    // ---------------------------------------------------------------- Xtream catch-up archive

    /** Channels whose archive listings were already fetched this session. */
    private val archiveFetched = LockedSet<String>()
    private val archivePermits = kotlinx.coroutines.sync.Semaphore(3)
    @Volatile private var archivePausedUntil = 0L
    @Volatile private var apiFillReported = false

    /**
     * Past listings for Xtream catch-up channels, the way TiviMate gets them: many providers'
     * guide file only covers about a day back, while the Xtream API keeps the full catch-up
     * archive (up to 7 days or more) per channel. Fetched for the channels you're looking at,
     * once per session, and stored with the rest of the guide.
     */
    fun loadXtreamArchive(channels: List<LiveChannel>, missingOnly: Boolean = false) {
        // missingOnly: channels the guide file has nothing for. Most Xtream apps read each
        // channel's listings from the provider's API by stream number, so they show a guide
        // even when the guide file's ids don't line up with the channel list; this does the same.
        val wanted = channels.filter { ch ->
            ch.key !in archiveFetched &&
                (if (missingOnly) _programs.value[ch.key].isNullOrEmpty() else ch.catchup != null)
        }
        if (wanted.isEmpty()) return

        wanted.forEach { archiveFetched += it.key }
        if (nowMs() < archivePausedUntil) {
            wanted.forEach { archiveFetched -= it.key }
            return
        }
        scope.launch {
            val playlists = prefs.currentPlaylists().associateBy { it.id }
            val settings = prefs.currentSettings()
            wanted.forEach { ch ->
                val pl = playlists[ch.sourceId]?.takeIf { it.isXtream } ?: return@forEach
                val streamId = Regex("""/(\d+)(?:\.[a-z0-9]+)?(?:\?.*)?$""", RegexOption.IGNORE_CASE)
                    .find(ch.url)?.groupValues?.get(1) ?: return@forEach
                archivePermits.withPermit {
                    // The provider said "too many requests": leave it alone for a few minutes, so
                    // these lookups never stand between you and playing something.
                    if (nowMs() < archivePausedUntil) { archiveFetched -= ch.key; return@withPermit }
                    runCatching {
                        val url = "${pl.xtreamBase()}/player_api.php?username=" +
                            urlEncode(pl.xtreamUsername.trim()) +
                            "&password=" + urlEncode(pl.xtreamPassword.trim()) +
                            "&action=get_simple_data_table&stream_id=$streamId"
                        val json = liveTvJson.parseToJsonElement(getText(url, pl.effectiveUserAgent)) as JsonObject
                        val arr = json.jsonArray("epg_listings") ?: return@runCatching
                        fun b64(v: String): String = decodeBase64Text(v)
                        val list = ArrayList<EpgProgram>()
                        for (element in arr) {
                            val o = element as? JsonObject ?: continue
                            val start = o.jsonString("start_timestamp").toLongOrNull()?.times(1000) ?: continue
                            val stop = o.jsonString("stop_timestamp").toLongOrNull()?.times(1000)
                                ?: o.jsonString("end_timestamp").toLongOrNull()?.times(1000) ?: continue
                            if (stop <= start) continue
                            val title = b64(o.jsonString("title")).trim()
                            if (title.isEmpty()) continue
                            list += EpgProgram(
                                startMs = start,
                                stopMs = stop,
                                title = title,
                                description = b64(o.jsonString("description")).trim().takeIf { it.isNotEmpty() }
                            )
                        }
                        if (list.isEmpty()) return@runCatching
                        list.sortBy { it.startMs }
                        val now = nowMs()
                        // Keep what the guide file already has from about now on; the archive
                        // fills in the past.
                        val pastEnd = minOf(now, list.last().stopMs)
                        val past = list.filter { it.startMs < pastEnd }
                        val existing = _programs.value[ch.key].orEmpty()
                        // Beyond the end of the guide file's listings, the archive's later
                        // shows are used too (some guide files only cover a day ahead).
                        val existingEnd = existing.maxOfOrNull { it.stopMs } ?: now
                        val later = list.filter { it.startMs >= maxOf(existingEnd, now) }
                        if (past.isEmpty() && later.isEmpty()) return@runCatching
                        val from = past.firstOrNull()?.startMs ?: pastEnd
                        val keep = existing.filter { it.startMs >= pastEnd || it.startMs < from }
                        val merged = (past + keep + later).sortedBy { it.startMs }
                            .fold(ArrayList<EpgProgram>()) { acc, p -> if (acc.isEmpty() || p.startMs >= acc.last().stopMs - 60_000) acc += p; acc }
                        if (guideInDb) runCatching {
                            if (past.isNotEmpty()) guideDb.putChannelRange(ch.key, from, pastEnd, past)
                            if (later.isNotEmpty()) guideDb.putChannelRange(ch.key, later.first().startMs, later.last().stopMs, later)
                        }
                        _programs.value = _programs.value + (ch.key to merged)
                        loadedFrom = minOf(loadedFrom, from)
                        if (missingOnly && !apiFillReported) {
                            apiFillReported = true
                            LIVE_REPORT.add("Guide: listings for channels the guide file doesn't cover are coming from the Xtream API (first: ${ch.name})")
                        }
                    }.onFailure {
                        InAppLogger.warn(TAG, "Catch-up archive for ${ch.name} unavailable: ${it.message}")
                        if (it.message?.contains("429") == true) {
                            archivePausedUntil = nowMs() + 5 * 60_000L
                            archiveFetched -= ch.key
                            LIVE_REPORT.add("Provider said too many requests (HTTP 429): catch-up lookups paused for 5 minutes")
                        }
                    }
                }
            }
        }
    }

    /** One channel's whole schedule (overlay mode's days, catch-up following into later shows). */
    /** A channel's listings from an hour ago to [days] ahead (series recordings look through these). */
    suspend fun upcomingListings(channelKey: String, days: Int): List<EpgProgram> = withContext(musicIoDispatcher) {
        val now = nowMs()
        _channels.value.firstOrNull { it.key == channelKey && LiveTvSeries.is24Ref(it.url) }?.let { ch ->
            return@withContext seriesProgramsFor(ch, now - HOUR, now + days * 24 * HOUR).orEmpty()
        }
        if (!guideInDb) return@withContext _programs.value[channelKey].orEmpty()
        runCatching { guideDb.channelRange(channelKey, now - HOUR, now + days * 24 * HOUR) }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: _programs.value[channelKey].orEmpty()
    }

    fun ensureChannelSchedule(channelKey: String) {
        if (!guideInDb) return
        scope.launch {
            val now = nowMs()
            val settings = prefs.currentSettings()
            val list = runCatching {
                guideDb.channelRange(channelKey, now - settings.epgPastHours.coerceAtLeast(1) * HOUR,
                    now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR)
            }.getOrNull() ?: return@launch
            val cur = _programs.value
            if ((cur[channelKey]?.size ?: 0) >= list.size) return@launch
            _programs.value = cur + (channelKey to list)
        }
    }

    /**
     * Everything the matched guide depends on; a different value means the cache is stale.
     * 24/7 channels are left out unless [include247Channels] is asked for, which is only used to
     * recognize a guide stored before they were excluded.
     */
    private suspend fun guideFingerprint(
        settings: LiveTvSettings,
        targets: List<EpgTarget>,
        include247Channels: Boolean = false
    ): String {
        val overrides = prefs.userState.first().epgOverrides
        val sb = StringBuilder()
        sb.append(GUIDE_CACHE_VERSION).append('|')
        sb.append(settings.epgPastHours).append('|').append(settings.epgFutureDays).append('|')
        targets.forEach { t ->
            val f = epgFile(t.fileId)
            sb.append(t.fileId).append(':').append(LiveTvFiles.length(f)).append(':').append(contentStamp(f)).append(',')
        }
        sb.append('|').append(overrides.hashCode())
        // Only Nuvio-created 24/7 channels (placeholder series-ref:/custom-ref: links) have no
        // guide to match. Provider channels, including their own 24/7 ones, stay in the stamp.
        val guideChannels = channelsForGuide(_channels.value, include247Channels)
        sb.append('|').append(guideChannels.size).append(':').append(guideChannels.sumOf { it.key.hashCode().toLong() })
        return sb.toString()
    }

    /** One guide file as the fingerprint sees it (also the format of the Assign EPG lists' stamp). */
    private fun targetStamp(t: EpgTarget): String {
        val f = epgFile(t.fileId)
        return t.fileId + ":" + LiveTvFiles.length(f) + ":" + contentStamp(f)
    }

    /**
     * The fingerprint's parts, stored next to it: settings and hand-picked guides ("base"), each
     * guide file in order ("targets"), and each playlist's channels ("playlists"). With these, a
     * playlist turned off or removed can be told apart from any other change (see
     * [dropRemovedPlaylistsFromGuide]).
     */
    private suspend fun guideParts(settings: LiveTvSettings, targets: List<EpgTarget>, fingerprint: String): String {
        val overrides = prefs.userState.first().epgOverrides
        val playlists = buildJsonObject {
            channelsForGuide(_channels.value).groupBy { it.sourceId }.forEach { (id, list) ->
                put(id, "${list.size}:${list.sumOf { it.key.hashCode().toLong() }}")
            }
        }
        return buildJsonObject {
            put("fp", fingerprint)
            put("base", "$GUIDE_CACHE_VERSION|${settings.epgPastHours}|${settings.epgFutureDays}|${overrides.hashCode()}")
            put("targets", buildJsonArray { targets.forEach { add(JsonPrimitive(targetStamp(it))) } })
            put("playlists", playlists)
        }.toString()
    }

    /**
     * A playlist turned off or removed changes the guide's fingerprint, which used to mean reading
     * every other guide file again from start to finish. But each channel's guide match only
     * depends on that channel and the guides, so taking a playlist away changes nothing for the
     * others: its channels' listings are simply deleted from the stored guide.
     *
     * Only when nothing else changed: same settings and hand-picked guides, every other playlist
     * with exactly the channels it had, and the remaining guide files unchanged and in the same
     * order (a playlist's built-in guide may go with it, as long as no remaining channel was
     * matched to it). Otherwise (or for a guide stored by an older version) false: read it all.
     */
    private suspend fun dropRemovedPlaylistsFromGuide(settings: LiveTvSettings, targets: List<EpgTarget>): Boolean = withContext(musicIoDispatcher) {
        val channels = _channels.value
        if (channels.isEmpty()) return@withContext false
        val stored = runCatching { guideDb.fingerprint() }.getOrNull() ?: return@withContext false
        val old = runCatching { guideDb.parts()?.let { liveTvJson.parseToJsonElement(it) as? JsonObject } }.getOrNull() ?: return@withContext false
        if (old.jsonString("fp") != stored) return@withContext false
        val fingerprint = guideFingerprint(settings, targets)
        val partsText = guideParts(settings, targets, fingerprint)
        val now = runCatching { liveTvJson.parseToJsonElement(partsText) as? JsonObject }.getOrNull() ?: return@withContext false
        if (old.jsonString("base") != now.jsonString("base")) return@withContext false

        // Guide files: the remaining ones unchanged and in the same order, the rest only taken away.
        fun list(o: JsonObject): List<String> {
            val a = o.jsonArray("targets") ?: return emptyList()
            return a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }
        val oldTargets = list(old)
        val newTargets = list(now)
        var i = 0
        for (t in oldTargets) if (i < newTargets.size && newTargets[i] == t) i++
        if (i != newTargets.size) return@withContext false
        val keptTargetIds = targets.mapTo(HashSet()) { it.fileId }
        val removedTargets = oldTargets.map { it.substringBefore(':') }.filterTo(HashSet()) { it !in keptTargetIds }

        // Playlists: every one still on has exactly the channels it had.
        val oldPl = old.jsonObject("playlists") ?: return@withContext false
        val newPl = now.jsonObject("playlists") ?: return@withContext false
        for (id in newPl.keys) if (oldPl.jsonString(id) != newPl.jsonString(id)) return@withContext false
        val removedPlaylists = oldPl.keys.filterTo(HashSet()) { it !in newPl }
        if (removedPlaylists.isEmpty()) return@withContext false

        val keys = channels.mapTo(HashSet()) { it.key }
        // A remaining channel matched to a guide that went away would need another match: read it all.
        val auto = runCatching { guideDb.autoMatches() }.getOrNull() ?: return@withContext false
        val matchedAuto = filterSeriesAutoMatches(auto, channels)
        if (matchedAuto.any { (key, a) -> key in keys && a.sourceId in removedTargets }) return@withContext false

        // Hidden channels: group ids can change with the number of playlists ("playlist::group"
        // with several, just "group" with one), so check what's hidden against the stored guide.
        val hidden = prefs.currentHiddenEverywhere()
        val nowHidden = channels.filter { hidden.hides(it.key, it.groupId, it.group) }.mapTo(HashSet()) { it.key }
        val skipped = (loadSkipped() ?: emptySet()).filterTo(HashSet()) { it in keys }
        if (keys.any { it in skipped && it !in nowHidden }) return@withContext false // shown again: needs listings
        val newlyHidden = nowHidden - skipped
        // Remaining channels hand-assigned to a guide that went away have no listings any more.
        val overrides = prefs.userState.first().epgOverrides
        val lostPinned = overrides.filter { (key, a) -> key in keys && a.sourceId in removedTargets }.keys

        runCatching { guideDb.dropPlaylists(removedPlaylists, newlyHidden + lostPinned, fingerprint, partsText) }
            .onFailure { InAppLogger.warn(TAG, "Couldn't take turned-off playlists out of the guide: ${it.message}"); return@withContext false }
        saveSkipped(skipped + newlyHidden)
        val logos = _epgLogos.value.filterKeys { it in keys && it !in lostPinned }
        if (logos.size != _epgLogos.value.size) { _epgLogos.value = logos; saveEpgLogos(logos) }
        trimSourceLists(removedTargets, oldTargets, targets)
        LIVE_REPORT.add("Guide: ${removedPlaylists.size} playlist(s) taken out without re-reading the guides")
        scheduleCompact()
        // The guide now matches its fingerprint: load it the usual way.
        loadGuideFromDb(settings, targets, preReadGuide())
    }

    /**
     * Guides that went with a turned-off playlist: taken out of Assign EPG's lists, in memory and
     * in the saved copy (re-stamped for the remaining guides, so it isn't thrown away).
     */
    private fun trimSourceLists(removed: Set<String>, oldStamps: List<String>, targets: List<EpgTarget>) {
        if (_epgSources.value.isNotEmpty()) {
            _epgSources.value = _epgSources.value.filter { it.sourceId !in removed }
        }
        if (!LiveTvFiles.exists(sourceListsFileName)) return
        val lists = runCatching {
            val raw = LiveTvFiles.readBytes(sourceListsFileName) ?: error("missing")
            val bytes = LiveTvPlatform.gunzipBytes(raw) ?: error("not gzip")
            val input = LiveTvDataReader(bytes)
            if (input.readInt() != SOURCE_LISTS_VERSION) return@runCatching null
            if (input.readUTF() != oldStamps.joinToString(",")) return@runCatching null
            List(input.readInt()) {
                val sourceId = input.readUTF(); val name = input.readUTF(); val label = input.readUTF()
                val entries = List(input.readInt()) {
                    val id = input.readUTF()
                    val names = List(input.readInt()) { input.readUTF() }
                    EpgChannelEntry(id, names, input.readUTF().ifBlank { null })
                }
                EpgSourceChannels(sourceId, name, label, entries)
            }
        }.getOrNull() ?: return
        saveSourceLists(targets, lists.filter { it.sourceId !in removed })
    }

    private fun setStatus(loading: Boolean, message: String?, quiet: Boolean = false) {
        _status.value = _status.value.copy(loading = loading, message = message, quiet = quiet)
    }

    private data class EpgTarget(
        val fileId: String,
        val sourceId: String?,
        val name: String,
        val url: String,
        val userAgent: String,
        /** A playlist's own (built-in) guide: that playlist. */
        val playlistId: String? = null
    )

    /** Named EPG sources first (they win on conflicts), then EPG URLs embedded in playlists. */
    private suspend fun collectEpgTargets(): List<EpgTarget> {
        val targets = mutableListOf<EpgTarget>()
        // A guide added on its own from the same server as a playlist (often that playlist's own
        // guide link) is asked for with that playlist's user agent, like the playlist itself:
        // some servers answer a different user agent with a different (or empty) guide.
        val allPlaylists = prefs.currentPlaylists()
        fun hostOf(u: String) = runCatching { Url(u.trim()).host.lowercase() }.getOrNull()
        prefs.currentEpgSources().filter { it.enabled && it.url.isNotBlank() }.forEach { src ->
            val host = hostOf(src.url)
            val ua = allPlaylists.firstOrNull { pl ->
                pl.effectiveUserAgent.isNotBlank() && host != null &&
                    hostOf(if (pl.isXtream) pl.xtreamBase() else pl.url) == host
            }?.effectiveUserAgent.orEmpty()
            targets += EpgTarget(src.id, src.id, src.name, src.url, ua)
        }
        val playlists = guidePlaylists(prefs.currentPlaylists())
        for (pl in playlists) {
            // Nuvio-created 24/7 series/custom channels are generated locally from schedules;
            // they never have a guide URL. Provider channels named "24/7" are not series sources.
            if (pl.isSeries) continue
            val urls = mutableListOf<String>()
            pl.xtreamEpgUrl()?.let { urls += it }
            if (pl.isStalker) urls += StalkerLinks.EPG_SCHEME + pl.id
            // An add-on list's guide is the add-on's own (as the TV app writes it), when the add-on can give one.
            if (addonGuideSourceOf(pl) != null) urls += AddonGuide.SCHEME + pl.id
            urls += embeddedEpgUrls[pl.id].orEmpty()
            urls.distinct().forEach { url ->
                if (targets.none { it.url == url }) {
                    targets += EpgTarget("auto_" + sha1(url), null, "${pl.name} (built-in)", url, pl.effectiveUserAgent, playlistId = pl.id)
                }
            }
        }
        return targets
    }

    private val embeddedEpgUrls = HashMap<String, List<String>>()

    private suspend fun buildChannels() = withContext(musicIoDispatcher) {
        loadGroupOrder()
        val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
        val catchupCap = prefs.currentSettings().catchupDaysCap
        // Category ids get the playlist's id only when more than one IPTV playlist is on. Add-on lists don't count:
        // their categories have their own fixed names, and the other apps use the same rule.
        val multi = playlists.count { !it.isAddon && !it.isSeries } > 1
        val out = ArrayList<LiveChannel>()
        val usedKeys = HashSet<String>()
        var counter = 1
        for ((plIndex, pl) in playlists.withIndex()) {
            val file = playlistFile(pl.id)
            if (!LiveTvFiles.exists(file)) continue
            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_reading_channels_from, pl.name) + (if (playlists.size > 1) getString(Res.string.live_tv_ui_status_step, plIndex + 1, playlists.size) else "") + "…")
            LIVE_REPORT.add("Reading channels from \"${pl.name}\" (${sizeLabel(LiveTvFiles.length(file))}, memory ${memoryLabel()})")
            val parsed = runCatching {
                val readStart = nowMs()
                val text = readTextMaybeGzip(file)
                LIVE_REPORT.add(
                    "Playlist \"${pl.name}\": text ready (${text.length} chars) in ${nowMs() - readStart} ms (memory ${memoryLabel()})"
                )
                val parseStart = nowMs()
                val playlist = M3uParser.parse(text.lineSequence()) { url -> !isVodEntry(url) }
                LIVE_REPORT.add(
                    "Playlist \"${pl.name}\": parsed ${playlist.entries.size} entries in ${nowMs() - parseStart} ms (memory ${memoryLabel()})"
                )
                playlist
            }
                .onFailure {
                    InAppLogger.warn(TAG, "Parse ${pl.name} failed: ${it.message}")
                    LIVE_REPORT.add("Playlist \"${pl.name}\": couldn't read: ${it.message ?: it::class.simpleName}")
                }
                .getOrNull() ?: continue
            LIVE_REPORT.add("Playlist \"${pl.name}\": ${parsed.entries.size} channels")
            embeddedEpgUrls[pl.id] = parsed.epgUrls
            for (e in parsed.entries) {
                val groupTitle = e.group?.ifBlank { null } ?: "Uncategorized"
                val baseKey = "${pl.id}|${e.tvgId ?: ""}|${e.name}"
                var key = baseKey
                var n = 2
                while (!usedKeys.add(key)) { key = "$baseKey#${n++}" }
                val number = e.chno ?: counter
                counter = maxOf(counter, number) + 1
                val playlistUa = pl.effectiveUserAgent
                val headers = if (playlistUa.isNotBlank() && e.headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    e.headers + ("User-Agent" to playlistUa)
                } else e.headers
                out += LiveChannel(
                    key = key,
                    sourceId = pl.id,
                    sourceName = pl.name,
                    name = e.name,
                    tvgId = e.tvgId,
                    tvgName = e.tvgName,
                    logo = e.logo,
                    groupId = if (multi) "${pl.id}::$groupTitle" else groupTitle,
                    // Names stay exactly as the playlist has them (the playlist is shown, if you want
                    // it, with "Group by playlist").
                    group = groupTitle,
                    number = number,
                    url = e.url,
                    headers = headers,
                    catchup = applyCatchupDaysCap(e.catchup, catchupCap),
                    drm = e.drm
                )
            }
            prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(channelCount = parsed.entries.size) else it } }
        }
        _channels.value = out
    }

    private suspend fun buildPrograms(settings: LiveTvSettings, targets: List<EpgTarget>) {
        val t0 = nowMs()
        LiveTvBackground.guideBuilding.value = true
        try { LiveTvBackground.heavy { buildProgramsInner(settings, targets) } } finally { LiveTvBackground.guideBuilding.value = false }
        LIVE_REPORT.add("Guide matched and stored: ${_programs.value.size} channels in ${nowMs() - t0} ms (memory ${memoryLabel()})")
    }

    private suspend fun buildProgramsInner(settings: LiveTvSettings, targets: List<EpgTarget>) = withContext(musicIoDispatcher) {
        val all = _channels.value
        if (all.isEmpty()) {
            _programs.value = emptyMap()
            return@withContext
        }
        // Channels no profile shows (hidden, or in a hidden group, in every profile) get no
        // listings: nobody sees them, and big providers' hidden groups made the guide database
        // many times bigger than what's watched. Showing them again reads their listings back.
        val hidden = prefs.currentHiddenEverywhere()
        val skipped = HashSet<String>()
        val channels = all.filter { c -> (!hidden.hides(c.key, c.groupId, c.group)).also { shown -> if (!shown) skipped += c.key } }
        LIVE_REPORT.add(
            "Guide matching: ${channels.size} of ${all.size} channels shown somewhere" +
                " (${channels.count { !it.tvgId.isNullOrBlank() }} with a tvg-id)"
        )
        // Nuvio-created 24/7 channels play locally saved schedules and skip EPG matching; their
        // listings are generated from those schedules (see mergeSeriesPrograms). Provider channels,
        // including ones with "24/7" names or groups, stay in matching.
        val matchChannels = channelsForGuide(channels)
        // Which playlist the channels come from (so "171,518 channels" can be told apart: one huge
        // playlist, or several), and how full the app's memory is to begin with.
        run {
            val counts = all.groupingBy { it.sourceId }.eachCount()
            LIVE_REPORT.add("Playlists: " + counts.entries.sortedByDescending { it.value }.joinToString { "${it.key.take(12)} ${it.value}" })
            LIVE_REPORT.add("Memory before matching: ${memoryLabel()}")
        }
        val now = nowMs()
        val windowStart = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val windowEnd = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR

        // Hand-picked guides (long-press > Change EPG) win over automatic matching.
        val overrides = prefs.userState.first().epgOverrides
            .filterKeys { key -> matchChannels.any { it.key == key } }

        val byTvgId = HashMap<String, MutableList<LiveChannel>>()
        val byName = HashMap<String, MutableList<LiveChannel>>()
        matchChannels.forEach { c ->
            if (c.key in overrides) return@forEach
            c.tvgId?.lowercase()?.let { byTvgId.getOrPut(it) { ArrayList() }.add(c) }
            normalize(c.tvgName ?: "").takeIf { it.isNotEmpty() }?.let { byName.getOrPut(it) { ArrayList() }.add(c) }
            normalize(c.name).takeIf { it.isNotEmpty() }?.let { byName.getOrPut(it) { ArrayList() }.add(c) }
            // The tvg-id read as a name ("GloboSP.br" ~ a guide channel called "Globo SP").
            c.tvgId?.let { idName(it) }?.takeIf { it.length >= 3 }?.let { k ->
                val l = byName.getOrPut(k) { ArrayList() }
                if (c !in l) l.add(c)
            }
        }

        // Every guide is read; each channel keeps its best candidate:
        //   1. real listings beat placeholder listings ("Programming", "No information", …)
        //   2. a tvg-id match beats a name match
        //   3. then the earlier guide in the list
        // so a guide full of placeholders can't hide real listings from another guide.
        data class Candidate(val score: Long, val sourceId: String, val xmltvId: String)
        val best = HashMap<String, Candidate>()
        val pinned = HashMap<String, List<EpgProgram>>()
        val sourceLists = ArrayList<EpgSourceChannels>()
        // The hours shown first, kept as they're read (short form): the rest of each guide goes
        // straight to the database instead of into memory.
        val (winFrom, winTo) = defaultWindow()
        val windowCopies = HashMap<String, List<EpgProgram>>()
        fun keepWindow(src: String, xid: String, list: List<EpgProgram>) {
            val w = list.filter { it.stopMs > winFrom && it.startMs < winTo }
                .map { EpgProgram(startMs = it.startMs, stopMs = it.stopMs, title = it.title, episode = it.episode, icon = it.icon) }
            if (w.isEmpty()) return
            val k = "$src\u0000$xid"
            windowCopies[k] = windowCopies[k].orEmpty() + w
        }
        // What a guide's stored copy depends on besides the file: the channels it was matched for,
        // hand-picked guides and the hours kept. Unchanged, a guide file isn't read again.
        val matchStamp = run {
            var h = matchChannels.size.toLong()
            for (c in matchChannels) h = h * 31 + c.key.hashCode() * 7L + (c.tvgId?.hashCode() ?: 0) * 3L + (c.tvgName?.hashCode() ?: 0) + c.name.hashCode()
            "$h|${overrides.hashCode()}|${settings.epgPastHours}|${settings.epgFutureDays}"
        }

        for ((order, target) in targets.withIndex()) {
            val file = epgFile(target.fileId)
            if (!LiveTvFiles.exists(file)) { LIVE_REPORT.add("Guide \"${target.name}\": no file downloaded yet"); continue }
            val src = target.fileId
            val stageStamp = targetStamp(target) + "|" + matchStamp
            // Reusing a guide read earlier (when its file hasn't changed) is switched off for now:
            // it meant keeping every guide's copy, about twice the storage.
            val reuse = false
            val step = if (targets.size > 1) " (${order + 1} of ${targets.size})" else ""
            val pinnedHere = overrides.filterValues { it.sourceId == target.fileId }
            val idHits = HashMap<String, MutableSet<LiveChannel>>()
            val nameHits = HashMap<String, MutableSet<LiveChannel>>()
            fun matchList(xmlChannels: Collection<Pair<String, List<String>>>) {
                xmlChannels.forEach { (id, names) ->
                    byTvgId[id.lowercase()]?.let { idHits.getOrPut(id) { LinkedHashSet() }.addAll(it) }
                    (names.map { normalize(it) } + normalize(id) + idName(id)).distinct().forEach { k ->
                        byName[k]?.let { nameHits.getOrPut(id) { LinkedHashSet() }.addAll(it) }
                    }
                }
            }
            val entries: List<EpgChannelEntry>
            val meta: Map<String, EpgStagedMeta>
            if (reuse) {
                val staged = runCatching { guideDb.stagedChannels(src) to guideDb.stagedMeta(src) }.getOrNull()
                if (staged == null) { LIVE_REPORT.add("Guide \"${target.name}\": stored copy couldn't be read"); continue }
                entries = staged.first.map { (id, names, icon) -> EpgChannelEntry(id, names, icon) }
                meta = staged.second
                if (entries.any { it.names.isNotEmpty() }) matchList(entries.map { it.id to it.names })
                LIVE_REPORT.add("Guide \"${target.name}\": file unchanged, used the copy read before (${meta.size} channels)")
            } else {
                // Memory nearly full (a huge playlist): reading another guide would freeze the
                // app, so it's left for later and the report says so.
                if (order > 0) {
                    val max = LiveTvPlatform.memoryMaxBytes()
                    if (max > 0L) {
                        if (LiveTvPlatform.memoryUsedBytes() > max * 0.85) LiveTvPlatform.collectGarbage()
                        val used = LiveTvPlatform.memoryUsedBytes()
                        if (used > max * 0.85) {
                            LIVE_REPORT.add("Guide \"${target.name}\" skipped: memory nearly full (${memoryLabel()})")
                            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_too_little_memory, target.name))
                            continue
                        }
                    }
                }
                // How far through each guide file it is, so a big guide doesn't look frozen.
                val fileSize = LiveTvFiles.length(file).coerceAtLeast(1L)
                var shownAt = 0L
                val showProgress: (Long) -> Unit = { done ->
                    val now = nowMs()
                    if (now - shownAt > 750) {
                        shownAt = now
                        setStatus(loading = true, message = kotlinx.coroutines.runBlocking { getString(Res.string.live_tv_ui_status_reading_guide_progress, target.name, step, (done * 100 / fileSize).coerceIn(0, 99)) } + "%")
                    }
                }
                val readStart = nowMs()
                val writer = runCatching { guideDb.startStage(src) }
                    .onFailure { InAppLogger.warn(TAG, "Couldn't start storing ${target.name}: ${it.message}") }.getOrNull()
                if (writer == null) { LIVE_REPORT.add("Guide \"${target.name}\": couldn't be stored"); continue }
                val parsed = runCatching {
                    val text = readTextMaybeGzip(file, showProgress)
                    XmltvParser.parse(
                        text, windowStart, windowEnd,
                        // No channel list in this guide: keep only shows for channels the matching
                        // below can use (the same id / name test) or picked by hand.
                        keepUnlisted = { id ->
                            byTvgId.containsKey(id.lowercase()) || byName.containsKey(normalize(id)) || byName.containsKey(idName(id)) ||
                                pinnedHere.values.any { it.xmltvId == id }
                        },
                        // Each channel's shows go to the database as soon as they're read.
                        onPrograms = { xid, list ->
                            val cleaned = cleanListings(list)
                            writer.add(xid, cleaned) { isPlaceholder(it) }
                            keepWindow(src, xid, cleaned)
                        },
                        selectChannels = { xmlChannels ->
                            matchList(xmlChannels.values.map { it.id to it.displayNames })
                            if (xmlChannels.isEmpty()) null
                            else idHits.keys + nameHits.keys + pinnedHere.values.map { it.xmltvId }
                        }
                    )
                }.onFailure {
                    writer.abort()
                    InAppLogger.warn(TAG, "EPG parse ${target.name} failed: ${it.message}")
                    val start = runCatching {
                        readTextMaybeGzip(file).take(120)
                    }.getOrDefault("").replace(Regex("\\s+"), " ").trim()
                    LIVE_REPORT.add("Guide \"${target.name}\" couldn't be read (${it.message?.take(140) ?: it::class.simpleName}); ${LiveTvFiles.length(file) / 1024} KB starting \"$start\"")
                }.getOrNull() ?: continue
                parsed.error?.let { err ->
                    LIVE_REPORT.add("Guide \"${target.name}\" is broken at $err. Kept what was read before that.")
                }
                entries = if (parsed.channels.isNotEmpty()) {
                    parsed.channels.values.map { EpgChannelEntry(it.id, it.displayNames, it.icon) }
                } else {
                    // No channel list: every channel the shows mention (kept or not), for Change EPG.
                    parsed.programChannelIds.map { EpgChannelEntry(it, emptyList(), null) }
                }
                meta = runCatching { writer.finish(stageStamp, entries.map { Triple(it.id, it.names, it.icon) }) }
                    .onFailure { writer.abort(); InAppLogger.warn(TAG, "Couldn't store ${target.name}: ${it.message}") }
                    .getOrNull() ?: run { LIVE_REPORT.add("Guide \"${target.name}\": couldn't be stored"); continue }
                LIVE_REPORT.add(
                    "Guide \"${target.name}\": read and set aside in ${(nowMs() - readStart) / 1000} s " +
                        "(${meta.values.sumOf { it.count }} listings, memory ${memoryLabel()})"
                )
            }
            // A reused guide's window copies come from its stored copy.
            if (reuse) runCatching {
                guideDb.stagedWindow(src, winFrom, winTo).forEach { (xid, list) -> keepWindow(src, xid, list) }
            }

            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_matching_guide, target.name, step))
            val label = runCatching { Url(target.url.trim()).host }.getOrNull()?.removePrefix("www.")
                ?.takeIf { it.isNotBlank() } ?: target.name
            // Keep this guide's channel list for Assign EPG right away (sorted copy only once).
            sourceLists += EpgSourceChannels(target.fileId, target.name, label, entries.sortedBy { it.displayName.lowercase() })
            // How far ahead this guide's listings actually go (the file's own last show), so a
            // guide that stops early can be told apart from the app cutting it short.
            run {
                val lastStop = meta.values.maxOfOrNull { it.lastStop } ?: 0L
                // A guide whose listings have all run out: the next download asks for the whole
                // file (not "only if changed"), in case a cache keeps answering "not changed".
                if (lastStop in 1 until nowMs()) {
                    runCatching { LiveTvFiles.delete("$file.meta") }
                }
                if (lastStop > 0) {
                    val hours = ((lastStop - nowMs()) / HOUR).coerceAtLeast(0)
                    LIVE_REPORT.add(
                        "Guide \"${target.name}\": listings until ${formatGuideLastStop(lastStop)} " +
                            "(about $hours hours ahead; set to ${settings.epgFutureDays} days)"
                    )
                }
            }

            if (pinnedHere.isNotEmpty()) {
                val lists = runCatching { guideDb.stagedProgramsFor(src, pinnedHere.values.map { it.xmltvId }) }.getOrDefault(emptyMap())
                pinnedHere.forEach { (key, a) -> pinned[key] = lists[a.xmltvId].orEmpty() }
            }

            if (idHits.isEmpty() && nameHits.isEmpty()) {
                // Guide had no <channel> list before programs: match program channel ids directly.
                meta.keys.forEach { id ->
                    byTvgId[id.lowercase()]?.let { idHits.getOrPut(id) { LinkedHashSet() }.addAll(it) }
                    (byName[normalize(id)] ?: byName[idName(id)])?.let { nameHits.getOrPut(id) { LinkedHashSet() }.addAll(it) }
                }
            }
            var count = 0
            fun offer(xmlId: String, chans: Set<LiveChannel>, idMatch: Boolean) {
                val m = meta[xmlId] ?: return
                if (m.count <= 0) return
                count += m.count
                val real = m.placeholders * 10 < m.count * 8
                // Higher is better; then more days ahead, then the guide's position.
                val score = guideRank(real, idMatch, m.lastStop, order)
                chans.forEach { c ->
                    val cur = best[c.key]
                    if (cur == null || score > cur.score) best[c.key] = Candidate(score, target.fileId, xmlId)
                }
            }
            idHits.forEach { (xmlId, chans) -> offer(xmlId, chans, idMatch = true) }
            nameHits.forEach { (xmlId, chans) -> offer(xmlId, chans, idMatch = false) }
            // What this guide matched, and when it's nothing, a few ids from each side, so a
            // "0 programs matched" can be told apart: ids that don't line up, a guide with no
            // listings for these days, or no channels left to match.
            run {
                LIVE_REPORT.add("  memory after reading \"${target.name}\": ${memoryLabel()}")
            }
            val matchedChannels = (idHits.values.flatten() + nameHits.values.flatten()).mapTo(HashSet()) { it.key }.size
            LIVE_REPORT.add(
                "Guide \"${target.name}\": ${entries.size} guide channels, ${meta.size} with listings kept; " +
                    "matched ${idHits.size} by id, ${nameHits.size} by name → $matchedChannels channels, $count listings"
            )
            // Most of the guide left unmatched: a few names from each side, so it's clear why.
            if (count > 0 && entries.size >= 20 && idHits.size + nameHits.size < entries.size / 5) {
                val hit = idHits.keys + nameHits.keys
                val guideSide = entries.filter { it.id !in hit }.take(4).joinToString { e -> e.id + (e.names.firstOrNull()?.let { " ($it)" } ?: "") }
                val ourSide = matchChannels.filter { it.tvgId?.isNotBlank() == true }.take(4).joinToString { "${it.tvgId} (${it.name})" }
                LIVE_REPORT.add("Guide \"${target.name}\" mostly unmatched: guide has [$guideSide], playlist has [$ourSide]")
            }
            if (count == 0) {
                val guideIds = entries.take(3).joinToString { it.id }
                val ourIds = matchChannels.mapNotNull { it.tvgId?.takeIf { id -> id.isNotBlank() } }.take(3).joinToString()
                val totalListings = meta.values.sumOf { it.count }
                LIVE_REPORT.add(
                    "Guide \"${target.name}\" matched nothing: guide ids like [$guideIds], playlist tvg-ids like [$ourIds], " +
                        "$totalListings listings in the guide between ${settings.epgPastHours} h ago and ${settings.epgFutureDays} days ahead"
                )
            }
            if (target.sourceId != null) {
                prefs.updateEpgSources { l -> l.map { if (it.id == target.sourceId) it.copy(programCount = count) else it } }
            }
        }

        val auto = HashMap<String, EpgAssignment>()
        best.forEach { (key, c) -> auto[key] = EpgAssignment(c.sourceId, c.xmltvId) }
        // Unassigned in Assign EPG: no guide for these channels, automatic match included.
        val unassigned = overrides.filterValues { it.isNone }.keys
        unassigned.forEach { key -> auto.remove(key); pinned.remove(key) }
        // Which guide channels ended up feeding a playlist channel (for "Unassigned" in Assign EPG).
        val usedBySource = HashMap<String, MutableSet<String>>()
        auto.values.forEach { usedBySource.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        overrides.values.forEach { usedBySource.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        val sourceListsWithUsed = sourceLists.map { s ->
            s.copy(usedIds = usedBySource[s.sourceId].orEmpty())
        }
        _autoMatches.value = auto
        _epgSources.value = sourceListsWithUsed
        saveSourceLists(targets, sourceListsWithUsed)
        // Each channel's logo in the guide it's matched to (or assigned), for playlists that
        // prefer the guide's logos, and for channels whose playlist has none. Work one source's
        // channels at a time so all guides' icon maps aren't held together in memory.
        val logos = HashMap<String, String>()
        val assignmentsBySource = HashMap<String, MutableList<Pair<String, String>>>()
        (auto + overrides).forEach { (key, a) ->
            assignmentsBySource.getOrPut(a.sourceId) { ArrayList() } += key to a.xmltvId
        }
        sourceLists.forEach { source ->
            val assignments = assignmentsBySource[source.sourceId] ?: return@forEach
            val wanted = assignments.mapTo(HashSet()) { it.second }
            val iconById = HashMap<String, String>()
            source.channels.forEach { e ->
                if (e.id in wanted) e.icon?.takeIf { it.isNotBlank() }?.let { iconById[e.id] = it }
            }
            assignments.forEach { (key, xmltvId) -> iconById[xmltvId]?.let { logos[key] = it } }
        }
        _epgLogos.value = logos
        saveEpgLogos(logos)
        epgDetailsPending = false
        // The guide shown: from the staged guides, the chosen one for each channel (hand-picked
        // ones as given), all in one step.
        val choice = auto.filterKeys { it !in pinned }
        val storeStart = nowMs()
        val stored = runCatching {
            val fp = guideFingerprint(settings, targets)
            guideDb.replaceAllFromStage(fp, choice, pinned, auto, guideParts(settings, targets, fp), windowStart, windowEnd)
        }.onFailure { InAppLogger.warn(TAG, "Couldn't store the guide: ${it.message}") }.isSuccess
        LIVE_REPORT.add("Guide: best guide per channel stored in ${(nowMs() - storeStart) / 1000} s (memory ${memoryLabel()})")
        // The guides' working copies aren't kept once the guide is built (they'd double the storage).
        runCatching { guideDb.dropStagesExcept(emptyList()) }
        // The hours around now, in memory (short form: details come from the database).
        val window = HashMap<String, List<EpgProgram>>()
        choice.forEach { (key, a) ->
            windowCopies["${a.sourceId}\u0000${a.xmltvId}"]?.sortedBy { it.startMs }?.let { window[key] = it }
        }
        pinned.forEach { (key, list) ->
            val w = list.filter { it.stopMs > winFrom && it.startMs < winTo }
            if (w.isNotEmpty()) window[key] = w
        }
        windowCopies.clear()
        _programs.value = mergeSeriesPrograms(window, winFrom, winTo)
        if (stored) {
            lightPrograms = true
            fullRangeChannels.clear(); _guideGeneration.value++
            loadedFrom = winFrom
            loadedTo = winTo
            guideInDb = true
            saveSkipped(skipped)
            if (skipped.isNotEmpty()) LIVE_REPORT.add("Guide: ${skipped.size} hidden channels left out")
            scheduleCompact()
        } else {
            // Not stored: only the hours around now are available until the next update.
            LIVE_REPORT.add("Guide couldn't be stored: only the hours around now are shown")
            guideInDb = false
            loadedFrom = Long.MIN_VALUE
            loadedTo = Long.MAX_VALUE
        }
    }

    /**
     * How good a guide's listings for a channel are, higher is better: real listings over
     * placeholders, then a tvg-id match over a name match, then the one that goes further ahead
     * (in half-days, so a few hours either way don't count), and only then the guide higher in
     * the list. Before, the guide higher in the list won even with a day of listings against
     * another guide's week, so the same provider showed "until Saturday" on one TV and "until
     * Monday" on another depending on the order of their guides.
     */
    private fun guideRank(real: Boolean, idMatch: Boolean, listings: List<EpgProgram>, order: Int): Long =
        guideRank(real, idMatch, listings.maxOfOrNull { it.stopMs } ?: 0L, order)

    private fun guideRank(real: Boolean, idMatch: Boolean, lastStop: Long, order: Int): Long {
        val halfDaysAhead = ((lastStop - nowMs()).coerceAtLeast(0L) / (12 * HOUR)).coerceAtMost(999L)
        return (if (real) 4_000_000L else 0L) + (if (idMatch) 2_000_000L else 0L) + halfDaysAhead * 1_000L - order
    }

    /**
     * Some guides add a long placeholder ("Programming", "No information") that overlaps the real
     * listings for the same time. Keep the real ones wherever they overlap.
     */
    private fun cleanListings(list: List<EpgProgram>): List<EpgProgram> {
        if (list.size < 2) return list
        val real = list.filter { !isPlaceholder(it.title) }
        val kept = if (real.isEmpty() || real.size == list.size) list else {
            // The real shows' time spans, merged into separate stretches, so each placeholder is
            // checked against them with a quick search (every placeholder against every real show
            // took minutes on big guides).
            val spans = ArrayList<LongArray>()
            for (r in real.sortedBy { it.startMs }) {
                val last = spans.lastOrNull()
                if (last != null && r.startMs <= last[1]) { if (r.stopMs > last[1]) last[1] = r.stopMs }
                else spans += longArrayOf(r.startMs, r.stopMs)
            }
            fun overlapsReal(p: EpgProgram): Boolean {
                var lo = 0; var hi = spans.size - 1; var idx = -1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (spans[mid][0] < p.stopMs) { idx = mid; lo = mid + 1 } else hi = mid - 1
                }
                return idx >= 0 && spans[idx][1] > p.startMs
            }
            list.filter { p -> !isPlaceholder(p.title) || !overlapsReal(p) }
        }
        return resolveOverlaps(kept)
    }

    /**
     * Makes sure only one program covers any moment. When a long entry (often a "Programming"
     * filler) runs across later shows, it's cut off where the next show starts. Otherwise the
     * filler, having started earlier, is what counts as "on now" even while a real show is airing.
     */
    private fun resolveOverlaps(list: List<EpgProgram>): List<EpgProgram> {
        val sorted = list.sortedWith(compareBy<EpgProgram>({ it.startMs }, { isPlaceholder(it.title) }, { it.stopMs - it.startMs }))
        val out = ArrayList<EpgProgram>(sorted.size)
        for (p in sorted) {
            val last = out.lastOrNull()
            if (last != null && last.stopMs > p.startMs) {
                if (last.startMs == p.startMs) continue // same start: keep the one sorted first
                out[out.lastIndex] = last.copy(stopMs = p.startMs)
            }
            if (p.stopMs > p.startMs) out += p
        }
        return out
    }

    /** True when (almost) everything in a channel's listings is a placeholder. */
    private fun isPlaceholderListing(list: List<EpgProgram>): Boolean {
        val placeholders = list.count { isPlaceholder(it.title) }
        return placeholders * 10 >= list.size * 8
    }

    // Guides repeat the same few titles a million times: each is checked once.
    private val placeholderCacheLock = SynchronizedObject()
    private val placeholderCache = HashMap<String, Boolean>()

    private fun isPlaceholder(title: String): Boolean {
        synchronized(placeholderCacheLock) {
            if (placeholderCache.size > 50_000) placeholderCache.clear()
            placeholderCache[title]?.let { return it }
        }
        val result = PLACEHOLDER_TITLES.matches(title.trim().lowercase())
        synchronized(placeholderCacheLock) { placeholderCache[title] = result }
        return result
    }

    /**
     * Assign EPG changes applied straight to the stored guide instead of reading every guide
     * file again (which took as long as a full guide update, just to change one channel):
     *  - Unassign: the channel's listings are simply dropped. Nothing is read.
     *  - A guide channel picked by hand: only that one guide file is read, for just that channel.
     *  - Back to automatic: the guides' channel lists (already in memory, the ones Assign EPG
     *    shows) say which guide channels could match; only the guides that have one are read,
     *    for just those channels, and the best is picked the same way a full update picks.
     * Only if those lists aren't loaded yet does it fall back to reading every guide.
     * [changes]: channel key -> its new assignment (null = back to automatic).
     */
    fun applyEpgChanges(changes: Map<String, EpgAssignment?>) {
        if (changes.isEmpty()) return
        scope.launch {
            mutex.withLock {
                val quick = runCatching { applyEpgChangesQuick(changes) }
                    .onFailure { InAppLogger.warn(TAG, "Quick EPG change failed; full re-match: ${it.message}") }
                    .getOrDefault(false)
                if (!quick) {
                    LIVE_REPORT.add("Assign EPG: guide channel lists not ready, so every guide was read")
                    setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_updating_guide))
                    buildPrograms(prefs.currentSettings(), collectEpgTargets())
                }
                _status.value = LiveTvStatus(loading = false, loadedOnce = true)
            }
        }
    }

    private suspend fun applyEpgChangesQuick(changes: Map<String, EpgAssignment?>): Boolean = withContext(musicIoDispatcher) {
        val settings = prefs.currentSettings()
        val targets = collectEpgTargets()
        val now = nowMs()
        val windowStart = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val windowEnd = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR
        // Nuvio-created 24/7 channels play local schedules: guide assignments don't apply to them.
        val guideChanges = changes.filterKeys { key ->
            _channels.value.none { it.key == key && LiveTvSeries.is24Ref(it.url) } &&
                !key.startsWith(LiveTvSeries.AGGREGATE_ID + "|")
        }
        if (guideChanges.isEmpty()) return@withContext true
        val assigned = guideChanges.filterValues { it != null && !it.isNone }.mapValues { it.value!! }

        // Back to automatic: possible matches, from the guides' channel lists.
        data class Cand(val order: Int, val sourceId: String, val xmltvId: String, val idMatch: Boolean)
        val autoBack = guideChanges.filterValues { it == null }.keys
        val cands = HashMap<String, MutableList<Cand>>()
        if (autoBack.isNotEmpty()) {
            val lists = _epgSources.value
            if (lists.isEmpty()) return@withContext false
            val chans = channelsForGuide(_channels.value).filter { it.key in autoBack }
            targets.forEachIndexed { order, t ->
                val list = lists.firstOrNull { it.sourceId == t.fileId } ?: return@forEachIndexed
                chans.forEach { c ->
                    val tvg = c.tvgId?.lowercase()?.takeIf { it.isNotBlank() }
                    val names = listOfNotNull(c.tvgName, c.name).map { normalize(it) }.filter { it.isNotEmpty() }.toSet()
                    list.channels.forEach { e ->
                        val idMatch = tvg != null && e.id.lowercase() == tvg
                        val nameMatch = !idMatch && names.isNotEmpty() && (e.names + e.id).any { normalize(it) in names }
                        if (idMatch || nameMatch) cands.getOrPut(c.key) { ArrayList() } += Cand(order, t.fileId, e.id, idMatch)
                    }
                }
            }
        }

        // Each guide file read once, for just the channels needed from it.
        val wantedBySource = HashMap<String, MutableSet<String>>()
        assigned.values.forEach { wantedBySource.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        cands.values.flatten().forEach { wantedBySource.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        val programsBySource = HashMap<String, Map<String, List<EpgProgram>>>()
        val iconsBySource = HashMap<String, Map<String, String>>()
        for ((sourceId, wanted) in wantedBySource) {
            val target = targets.firstOrNull { it.fileId == sourceId } ?: continue
            val file = epgFile(target.fileId)
            if (!LiveTvFiles.exists(file)) continue
            setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_reading_guide, target.name))
            val parsed = XmltvParser.parse(readTextMaybeGzip(file), windowStart, windowEnd) { wanted }
            programsBySource[sourceId] = parsed.programs
            iconsBySource[sourceId] = parsed.channels.mapNotNull { (id, ch) -> ch.icon?.takeIf { it.isNotBlank() }?.let { id to it } }.toMap()
        }

        val newPrograms = HashMap<String, List<EpgProgram>>()
        val newIcons = HashMap<String, String>()
        assigned.forEach { (key, a) ->
            newPrograms[key] = cleanListings(programsBySource[a.sourceId]?.get(a.xmltvId).orEmpty())
            iconsBySource[a.sourceId]?.get(a.xmltvId)?.let { newIcons[key] = it }
        }
        // Automatic: the same choice a full update makes (real listings first, then a tvg-id
        // match over a name match, then the guide higher in the list).
        val newAuto = HashMap<String, EpgAssignment>()
        cands.forEach { (key, list) ->
            var bestScore = Long.MIN_VALUE
            var best: Pair<Cand, List<EpgProgram>>? = null
            list.forEach { c ->
                val listings = cleanListings(programsBySource[c.sourceId]?.get(c.xmltvId).orEmpty())
                if (listings.isEmpty()) return@forEach
                val score = guideRank(!isPlaceholderListing(listings), c.idMatch, listings, c.order)
                if (score > bestScore) { bestScore = score; best = c to listings }
            }
            best?.let { (c, listings) ->
                newPrograms[key] = listings
                newAuto[key] = EpgAssignment(c.sourceId, c.xmltvId)
                iconsBySource[c.sourceId]?.get(c.xmltvId)?.let { newIcons[key] = it }
            }
        }

        val changed = guideChanges.keys
        // Stored guide first (when the guide is kept in the database), then what's on screen.
        if (guideInDb) {
            val fp = guideFingerprint(settings, targets)
            guideDb.replaceChannels(fp, changed, newPrograms, newAuto, guideParts(settings, targets, fp))
        }
        _programs.value = HashMap(_programs.value).apply {
            changed.forEach { remove(it) }
            newPrograms.forEach { (k, l) ->
                val shown = if (guideInDb) l.filter { it.stopMs > loadedFrom && it.startMs < loadedTo } else l
                if (shown.isNotEmpty()) put(k, shown)
            }
        }
        _autoMatches.value = (_autoMatches.value - changed) + newAuto
        fullRangeChannels.removeAll(changed)
        val logos = HashMap(_epgLogos.value).apply { changed.forEach { remove(it) }; putAll(newIcons) }
        _epgLogos.value = logos
        saveEpgLogos(logos)
        // Keep the "already used" marks in Assign EPG up to date.
        val used = (assigned.values + newAuto.values).groupBy({ it.sourceId }, { it.xmltvId })
        if (used.isNotEmpty()) {
            _epgSources.value = _epgSources.value.map { s ->
                used[s.sourceId]?.let { ids -> s.copy(usedIds = s.usedIds + ids) } ?: s
            }
        }
        LIVE_REPORT.add(
            "Assign EPG: ${changed.size} channel(s) updated, " +
                (if (programsBySource.isEmpty()) "no guide read" else "read ${programsBySource.size} of ${targets.size} guide(s)")
        )
        true
    }

    fun rematchEpg() {
        scope.launch {
            mutex.withLock {
                setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_updating_guide))
                buildPrograms(prefs.currentSettings(), collectEpgTargets())
                _status.value = LiveTvStatus(loading = false, loadedOnce = true)
            }
        }
    }

    // ---------------------------------------------------------------- IO helpers

    private fun playlistFile(id: String, profileId: Int = activeProfileId()): String =
        if (id == LiveTvSeries.AGGREGATE_ID && profileId > 1) "playlists/${id}_p$profileId.m3u"
        else "playlists/$id.m3u"

    /** The downloaded playlist file, for the On Demand importer. */
    fun m3uFilePath(id: String): String? = LiveTvFiles.path(playlistFile(id))

    /** The M3U series' episode index, written by the On Demand importer. */
    fun m3uEpisodesFilePath(id: String): String? = LiveTvFiles.path("playlists/$id.episodes")

    /** An Xtream login's group names in the provider's order (see [PlaylistGroupOrder]). */
    private fun groupOrderFile(id: String) = "playlists/$id.groups"

    /** The providers' own group order, for the guide's group list. */
    private suspend fun loadGroupOrder() {
        PlaylistGroupOrder.ranks = runCatching {
            val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
            // The same rule as buildChannels: add-on lists don't count.
            val multi = playlists.count { !it.isAddon && !it.isSeries } > 1
            val ranks = HashMap<String, Int>()
            for (pl in playlists) {
                val name = groupOrderFile(pl.id)
                if (!LiveTvFiles.exists(name)) continue
                LiveTvFiles.read(name)?.lines()?.filter { it.isNotBlank() }?.forEachIndexed { i, group ->
                    val key = if (multi) "${pl.id}::$group" else group
                    if (key !in ranks) ranks[key] = i
                }
            }
            ranks
        }.getOrDefault(emptyMap())
    }

    private fun epgFile(id: String) = "epg/$id.xml"

    /**
     * Downloads [url] to [target]. Returns false when nothing changed: the server said "not
     * modified" (we send the ETag / Last-Modified from last time), or the new file is identical.
     * Unchanged files skip the re-reading and re-matching that follows a download.
     */
    /**
     * Downloads an M3U link. With no explicit user agent: if the link refuses the app's default
     * browser agent (or answers with a web page / video instead of channels), try a media player
     * agent, like other IPTV apps. The one that worked is remembered on this device for the
     * playlist; its channels and embedded guide then use the same agent.
     */
    private suspend fun downloadM3u(pl: PlaylistSource, target: String): Boolean {
        val url = pl.resolvedUrl()
        val progressLabel = "Downloading playlist \"${pl.name}\""
        if (pl.userAgent.isNotBlank()) {
            return download(url, target, pl.userAgent, progressLabel = progressLabel, checkPlaylist = true)
        }
        val attempts = playlistAgentAttempts(
            fallbackUserAgent = pl.fallbackUserAgent,
            defaultUserAgent = DEFAULT_UA,
            playerUserAgent = PLAYER_UA,
        )
        val first = attempts[0]
        val second = attempts[1]
        fun nameOf(agent: String) = if (agent == DEFAULT_UA) "the app's user agent" else "a media player's user agent"
        val firstProblem = try {
            val changed = download(url, target, first.userAgent, progressLabel = progressLabel, checkPlaylist = true)
            rememberPlaylistFallbackAgent(pl.id, first.fallbackUserAgent)
            return changed || pl.fallbackUserAgent != first.fallbackUserAgent
        } catch (e: NotAPlaylistException) {
            e.what
        }
        LIVE_REPORT.add("Playlist \"${pl.name}\": ${nameOf(first.userAgent)} got $firstProblem, not channels; trying ${nameOf(second.userAgent)}")
        val changed = try {
            download(url, target, second.userAgent, progressLabel = progressLabel, checkPlaylist = true)
        } catch (e: NotAPlaylistException) {
            LIVE_REPORT.add("Playlist \"${pl.name}\": ${nameOf(second.userAgent)} got ${e.what} too")
            error("The link sent $firstProblem instead of a channel list. If the provider asks for a specific user agent, enter it in this playlist's settings.")
        }
        rememberPlaylistFallbackAgent(pl.id, second.fallbackUserAgent)
        LIVE_REPORT.add("Playlist \"${pl.name}\": loaded with ${nameOf(second.userAgent)}; using it for this playlist from now on")
        return changed || pl.fallbackUserAgent != second.fallbackUserAgent
    }

    private suspend fun rememberPlaylistFallbackAgent(playlistId: String, userAgent: String) {
        if (prefs.currentPlaylists().firstOrNull { it.id == playlistId }?.fallbackUserAgent == userAgent) return
        prefs.updatePlaylists { list -> list.map { if (it.id == playlistId) it.copy(fallbackUserAgent = userAgent) else it } }
    }

    private suspend fun download(
        url: String,
        target: String,
        userAgent: String,
        progressLabel: String? = null,
        /** Ask for the whole file, not "only if changed" (Update now: a cache that wrongly
         *  answers "not changed" otherwise keeps an old guide forever). */
        full: Boolean = false,
        /** Name for the Start-Up Report line saying what came back (guides only). */
        reportAs: String? = null,
        /** Reject an HTML page or a media file instead of saving it as a playlist. */
        checkPlaylist: Boolean = false
    ): Boolean = withContext(musicIoDispatcher) {
        require(url.isNotBlank()) { "No URL set" }
        val downloadStartedAt = nowMs()
        val downloadLabel = reportAs?.let { "Guide \"$it\"" } ?: if (checkPlaylist) "Playlist" else null
        downloadLabel?.let { LIVE_REPORT.add("$it download: connecting to ${safeHost(url)} (memory ${memoryLabel()})") }
        // A Stalker portal's guide isn't a file on a server: it's asked for and written as XMLTV.
        if (url.startsWith(StalkerLinks.EPG_SCHEME)) {
            return@withContext downloadStalkerGuide(url.removePrefix(StalkerLinks.EPG_SCHEME), target)
        }
        // An add-on list's guide is asked for from its add-on and written as XMLTV, as the TV app does.
        if (url.startsWith(AddonGuide.SCHEME)) {
            return@withContext downloadAddonGuide(url.removePrefix(AddonGuide.SCHEME), target)
        }
        val meta = "$target.meta"
        val (etag, lastModified) = if (!full && LiveTvFiles.exists(target) && LiveTvFiles.exists(meta)) {
            (LiveTvFiles.read(meta)?.lines() ?: emptyList()).let { it.getOrNull(0).orEmpty() to it.getOrNull(1).orEmpty() }
        } else "" to ""
        val response = httpGetFollowingRedirects(url) {
            header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
            header("Accept", "*/*")
            if (etag.isNotBlank()) header("If-None-Match", etag)
            if (lastModified.isNotBlank()) header("If-Modified-Since", lastModified)
        }
        downloadLabel?.let {
            val size = response.contentLength()?.takeIf { len -> len > 0 }?.let { len -> sizeLabel(len) } ?: "size unknown"
            LIVE_REPORT.add("$it download: HTTP ${response.status.value}, $size, headers in ${nowMs() - downloadStartedAt} ms (memory ${memoryLabel()})")
        }
        if (response.status.value == 304 && LiveTvFiles.exists(target)) {
            LiveTvFiles.setLastModified(target, nowMs()) // checked again after the usual interval
            reportAs?.let { LIVE_REPORT.add("Guide \"$it\": server said not changed since last time; kept the copy we have") }
            return@withContext false
        }
        if (!response.status.isSuccess()) {
            val code = response.status.value
            // A playlist link that blocks this agent often answers 403/406/428; let the caller
            // retry as a media player when no explicit user agent was set.
            if (checkPlaylist && code in setOf(403, 406, 428)) {
                throw NotAPlaylistException("an error (${httpError(code)})")
            }
            throw HttpStatusException(code, httpError(code))
        }
        // With a label: how much has come in so far, so a big download doesn't look frozen.
        val total = response.contentLength()?.takeIf { it > 0 }
        val channel = response.bodyAsChannel()
        val buf = ByteArray(64 * 1024)
        var read = 0L
        var shownAt = 0L
        suspend fun showProgress() {
            if (progressLabel == null) return
            val now = nowMs()
            if (now - shownAt <= 750) return
            shownAt = now
            setStatus(
                loading = true,
                message = getString(Res.string.live_tv_ui_status_progress, progressLabel) +
                    sizeLabel(read) +
                    (total?.let { getString(Res.string.live_tv_ui_status_of, sizeLabel(it)) } ?: "")
            )
        }

        // iOS streams the download straight to its file (plain bytes): no multi-copy memory
        // build-up for large playlists/guides (the old in-memory buffer grew by doubling).
        if (LiveTvPlatform.streamsDownloadsToDisk) {
            downloadLabel?.let { LIVE_REPORT.add("$it download: streaming body to disk") }
            val tempName = "$target.download"
            LiveTvFiles.delete(tempName)
            val prefix = ByteArray(16 * 1024)
            var prefixLen = 0
            try {
                while (true) {
                    val n = channel.readAvailable(buf, 0, buf.size)
                    if (n == -1) break
                    if (n == 0) {
                        if (!channel.awaitContent()) break
                        continue
                    }
                    if (prefixLen < prefix.size) {
                        val copy = minOf(n, prefix.size - prefixLen)
                        buf.copyInto(prefix, prefixLen, 0, copy)
                        prefixLen += copy
                    }
                    if (!LiveTvFiles.appendBytes(tempName, buf, 0, n)) error("Couldn't save the download")
                    read += n
                    showProgress()
                }
                downloadLabel?.let {
                    LIVE_REPORT.add("$it download: body read ${sizeLabel(read)} in ${nowMs() - downloadStartedAt} ms (memory ${memoryLabel()})")
                }
                if (read <= 0L) error("Empty response")
                val head = prefix.copyOf(prefixLen)
                if (checkPlaylist) {
                    if (isGzipBytes(head)) {
                        // Decode before checking; if decompression itself fails let the normal
                        // read path report that instead of mistaking gzip data for media.
                        val all = LiveTvFiles.readBytes(tempName) ?: error("Couldn't read the download")
                        LiveTvPlatform.gunzipBytes(all)?.let { decoded ->
                            notAPlaylistReason(decoded)?.let { throw NotAPlaylistException(it) }
                        }
                    } else {
                        notAPlaylistReason(head)?.let { throw NotAPlaylistException(it) }
                    }
                }
                runCatching {
                    LiveTvFiles.write(meta, response.headers["ETag"].orEmpty() + "\n" + response.headers["Last-Modified"].orEmpty())
                }
                val same = LiveTvFiles.exists(target) &&
                    LiveTvFiles.length(target) == read &&
                    sameDecoded(target, tempName)
                val serverDate = response.headers["Last-Modified"]?.let { " (server's date: $it)" }.orEmpty()
                if (same) {
                    LiveTvFiles.setLastModified(target, nowMs())
                    reportAs?.let { LIVE_REPORT.add("Guide \"$it\": downloaded ${sizeLabel(read)}, same as the copy we had$serverDate") }
                    return@withContext false
                }
                reportAs?.let { LIVE_REPORT.add("Guide \"$it\": downloaded, new copy ${sizeLabel(read)}$serverDate") }
                if (!LiveTvFiles.replace(tempName, target)) error("Couldn't save the download")
                markChanged(target)
                return@withContext true
            } finally {
                LiveTvFiles.delete(tempName)
            }
        }
        downloadLabel?.let { LIVE_REPORT.add("$it download: buffering body in memory") }
        val raw = LiveTvDataWriter(64 * 1024)
        while (true) {
            val n = channel.readAvailable(buf, 0, buf.size)
            if (n == -1) break
            if (n == 0) {
                if (!channel.awaitContent()) break
                continue
            }
            raw.write(buf, 0, n)
            read += n
            showProgress()
        }
        downloadLabel?.let {
            LIVE_REPORT.add("$it download: body read ${sizeLabel(read)} in ${nowMs() - downloadStartedAt} ms (memory ${memoryLabel()})")
        }
        val bodyBytes = raw.toByteArray()
        if (checkPlaylist) {
            if (isGzipBytes(bodyBytes)) {
                // Decode before checking; if decompression itself fails let the normal read path
                // report that instead of mistaking the compressed body for media.
                LiveTvPlatform.gunzipBytes(bodyBytes)?.let { decoded ->
                    notAPlaylistReason(decoded)?.let { throw NotAPlaylistException(it) }
                }
            } else {
                notAPlaylistReason(bodyBytes)?.let { throw NotAPlaylistException(it) }
            }
        }
        // Saved zipped: guide files (XMLTV) and big playlists shrink to about a tenth,
        // and plain guides of several hundred MB made the app take up close to 1 GB.
        // Ones that already arrive zipped (.xml.gz) are kept as they are.
        val stored = if (isGzipBytes(bodyBytes)) bodyBytes else (LiveTvPlatform.gzipBytes(bodyBytes, bestSpeed = true) ?: error("Couldn't compress the download"))
        if (stored.isEmpty()) error("Empty response")
        runCatching {
            LiveTvFiles.write(meta, response.headers["ETag"].orEmpty() + "\n" + response.headers["Last-Modified"].orEmpty())
        }
        val same = LiveTvFiles.exists(target) && (
            if (isGzipFile(target) == isGzipBytes(stored)) LiveTvFiles.length(target) == stored.size.toLong() && sameContent(target, stored)
            else sameDecoded(target, stored)
        )
        val serverDate = response.headers["Last-Modified"]?.let { " (server's date: $it)" }.orEmpty()
        if (same) {
            LiveTvFiles.setLastModified(target, nowMs())
            reportAs?.let { LIVE_REPORT.add("Guide \"$it\": downloaded ${sizeLabel(LiveTvFiles.length(target))} zipped, same as the copy we had$serverDate") }
            return@withContext false
        }
        reportAs?.let { LIVE_REPORT.add("Guide \"$it\": downloaded, new copy ${sizeLabel(stored.size.toLong())} zipped$serverDate") }
        if (!LiveTvFiles.writeBytes(target, stored)) error("Couldn't save the download")
        markChanged(target)
        true
    }

    /**
     * When a downloaded file last really changed. The saved channel list and guide are checked
     * against this, not the file's date: the date is also bumped every time an update finds
     * nothing new, which used to make every restart re-read all playlists and guides.
     */
    private fun stampFile(f: String) = "$f.stamp"

    private fun contentStamp(f: String): String =
        runCatching { LiveTvFiles.read(stampFile(f))?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: LiveTvFiles.length(f).toString()

    private fun markChanged(f: String) {
        runCatching { LiveTvFiles.write(stampFile(f), nowMs().toString()) }
    }

    private fun isGzipFile(f: String): Boolean {
        val prefix = LiveTvFiles.readPrefix(f, 2) ?: return false
        return isGzipBytes(prefix)
    }

    private fun isGzipBytes(bytes: ByteArray): Boolean =
        bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0x1f && (bytes[1].toInt() and 0xFF) == 0x8b

    private fun maybeGunzip(bytes: ByteArray): ByteArray =
        if (isGzipBytes(bytes)) (LiveTvPlatform.gunzipBytes(bytes) ?: throw IOException("Couldn't unzip"))
        else bytes

    /**
     * Same content once unzipped. A saved copy is zipped to save space after each update, so a
     * fresh plain download never matched it byte for byte: a playlist that hadn't changed at all
     * was reported as "new content" at every start, redoing every guide and the Sports search.
     */
    private fun sameDecoded(a: String, b: String): Boolean {
        val other = LiveTvFiles.readBytes(b) ?: return false
        return sameDecoded(a, other)
    }

    private fun sameDecoded(a: String, b: ByteArray): Boolean {
        return runCatching {
            val left = maybeGunzip(LiveTvFiles.readBytes(a) ?: return false)
            val right = maybeGunzip(b)
            platformMd5Hex(left) == platformMd5Hex(right)
        }.getOrDefault(false)
    }

    private fun sameContent(a: String, b: ByteArray): Boolean {
        return runCatching {
            val left = LiveTvFiles.readBytes(a) ?: return false
            platformMd5Hex(left) == platformMd5Hex(b)
        }.getOrDefault(false)
    }

    /** Keeps the current file under `<name>.prev` for an "unchanged?" comparison after a re-download. */
    private fun copyForComparison(file: String): String? {
        if (!LiveTvFiles.exists(file)) return null
        val prev = "$file.prev"
        if (!LiveTvFiles.copy(file, prev)) throw IOException("Couldn't keep the old copy")
        return prev
    }

    // ---------------------------------------------------------------- Xtream Codes API

    /**
     * Loads an Xtream login through the Xtream API (player_api.php), the way TiviMate does:
     * account check, categories, then live streams, written out as an M3U file so the rest of
     * Live TV treats it like any playlist. Much lighter for the provider than the one-shot
     * get.php playlist, which many panels time out on (HTTP 502) or switch off. Falls back to
     * get.php if the API isn't available.
     */
    private suspend fun downloadXtream(pl: PlaylistSource, target: String) = withContext(musicIoDispatcher) {
        require(pl.xtreamBase().isNotBlank()) { "No server set" }
        require(pl.xtreamUsername.isNotBlank() && pl.xtreamPassword.isNotBlank()) { "Username and password are required" }
        val api = pl.xtreamApiUrl()
        val apiResult = runCatching {
            // 1. Account
            val info = liveTvJson.parseToJsonElement(getText(api, pl.effectiveUserAgent)) as? JsonObject
                ?: error("Not an Xtream API response")
            // Which stream formats this account may use (some panels turn off .ts and only
            // allow .m3u8; asking for .ts then fails on every channel with "bad http status").
            allowedFormats = info.jsonObject("user_info")?.jsonArray("allowed_output_formats")?.let { arr ->
                arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase() }.toSet()
            } ?: emptySet()
            // Catch-up links are in the server's local time. When the server's time zone differs
            // from the phone's (say the server runs on UTC and the phone is in London in summer),
            // every replay started an hour off. Remember the server's zone for catch-up.
            val zone = ZoneFinder.fromServerInfo(info.jsonObject("server_info"))
                ?: runCatching {
                    // The server names no zone: read it from the provider's own guide instead.
                    val login = "username=" + urlEncode(pl.xtreamUsername.trim()) +
                        "&password=" + urlEncode(pl.xtreamPassword.trim())
                    probeText("${pl.xtreamBase()}/xmltv.php?$login", pl.effectiveUserAgent)?.let { ZoneFinder.fromGuide(it) }
                }.getOrNull()
            zone?.let { (tz, why) ->
                if (tz != pl.serverTimezone) {
                    prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(serverTimezone = tz) else it } }
                }
                LIVE_REPORT.add("Server time zone for \"${pl.name}\": $tz ($why)")
            }
            info.jsonObject("user_info")?.let { ui ->
                accountOf(ui)?.let { saveAccount(pl, it) }
                if (ui.jsonString("auth") == "0") throw XtreamLoginError("Login failed: check the username and password")
                val status = ui.jsonString("status")
                if (status.isNotBlank() && !status.equals("Active", ignoreCase = true)) {
                    throw XtreamLoginError("Account $status")
                }
                ui.jsonString("exp_date").toLongOrNull()?.let { exp ->
                    if (exp > 0 && exp * 1000 < nowMs()) {
                        val date = formatExpiryDate(exp * 1000)
                        throw XtreamLoginError("Account expired on $date")
                    }
                }
            } ?: if (info.containsKey("user_info")) Unit else error("Not an Xtream API response")

            // 2. Categories (in the provider's order, kept for the guide's group list)
            val categories = HashMap<String, String>()
            val categoryOrder = ArrayList<String>()
            runCatching {
                val parsed = runCatching {
                    liveTvJson.parseToJsonElement(getText("$api&action=get_live_categories", pl.effectiveUserAgent))
                }.getOrNull() as? JsonArray ?: return@runCatching
                for (element in parsed) {
                    val c = element as? JsonObject ?: continue
                    categories[c.jsonString("category_id")] = c.jsonString("category_name")
                    c.jsonString("category_name").ifBlank { null }?.let { categoryOrder += it }
                }
            }
            if (categoryOrder.isNotEmpty()) runCatching {
                LiveTvFiles.write(groupOrderFile(pl.id), categoryOrder.joinToString("\n") { it.replace("\n", " ").replace("\"", "'").trim() })
            }

            // 3. Live streams, written straight into an M3U file
            writeXtreamPlaylist(pl, "$api&action=get_live_streams", categories, target)
        }
        val error = apiResult.exceptionOrNull() ?: return@withContext
        if (error is XtreamLoginError) throw error
        InAppLogger.warn(TAG, "Xtream API failed for ${pl.name}, trying get.php: ${error.message}")
        // Fallback: the classic one-shot playlist (with the media-player user-agent retry when
        // no explicit agent was set). If that fails too, report the API error.
        runCatching { downloadM3u(pl, target) }
            .onFailure { throw IllegalStateException(error.message ?: it.message, it) }
    }

    /** The channels of the portals loaded this run, so the guide doesn't have to ask for them again. */
    private val stalkerChannelsLock = SynchronizedObject()
    private val stalkerChannels = HashMap<String, List<StalkerChannel>>()

    /**
     * A Stalker portal's channels, written as an M3U file like any other source. Each channel's link is a
     * stalker:// address that only turns into a real (temporary) stream link when it plays.
     */
    private suspend fun downloadStalker(pl: PlaylistSource, target: String) = withContext(musicIoDispatcher) {
        require(pl.stalkerPortal.isNotBlank()) { "No portal address set" }
        require(StalkerClient.isValidMac(pl.stalkerMac)) { "The MAC address should look like 00:1A:79:AB:CD:EF" }
        StalkerLinks.configure(prefs.currentPlaylists())
        val client = StalkerLinks.client(pl.id) ?: error("Portal not set up")
        setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_signing_in, pl.name))
        val genres = runCatching { client.genres() }.getOrDefault(emptyMap())
        setStatus(loading = true, message = getString(Res.string.live_tv_ui_status_loading_channels_from, pl.name))
        val channels = client.channels()
        if (channels.isEmpty()) error("The portal returned no channels. Check that this MAC address is registered with your provider.")
        synchronized(stalkerChannelsLock) { stalkerChannels[pl.id] = channels }
        // What the streams are (HLS or MPEG-TS) is learned once, from the first channel's link, so the
        // player knows how to open them without asking the portal first.
        val format = runCatching { StalkerClient.formatOf(client.createLink(channels.first().cmd)) }.getOrDefault("auto")
        val sb = StringBuilder("#EXTM3U\n")
        for (ch in channels) {
            val title = ch.name
            val group = genres[ch.genreId]?.takeIf { it.isNotBlank() && it != "*" } ?: "Uncategorized"
            fun attr(k: String, v: String?) = if (v.isNullOrBlank()) "" else " $k=\"${v.replace("\"", "'")}\""
            sb.append("#EXTINF:-1" + attr("tvg-id", StalkerClient.tvgId(ch)) + attr("tvg-name", title) + attr("tvg-logo", ch.logo) +
                attr("group-title", group) + attr("tvg-chno", ch.number.toString()) + ",$title\n")
            sb.append("#EXTVLCOPT:http-user-agent=${StalkerClient.STB_USER_AGENT}\n")
            sb.append(StalkerClient.channelUrl(pl.id, ch, format) + "\n")
        }
        val gz = LiveTvPlatform.gzipBytes(sb.toString().encodeToByteArray(), bestSpeed = true) ?: error("Couldn't compress the playlist")
        if (!LiveTvFiles.writeBytes(target, gz)) error("Couldn't save the playlist")
    }

    /** A portal's programme guide as an XMLTV file. Returns whether it changed. */
    private suspend fun downloadStalkerGuide(sourceId: String, target: String): Boolean = withContext(musicIoDispatcher) {
        StalkerLinks.configure(prefs.currentPlaylists())
        val client = StalkerLinks.client(sourceId) ?: error("Portal not set up")
        val channels = synchronized(stalkerChannelsLock) { stalkerChannels[sourceId] }
            ?: client.channels().also { list -> synchronized(stalkerChannelsLock) { stalkerChannels[sourceId] = list } }
        val guide = client.guide(hours = 48)
        if (guide.isEmpty()) error("The portal doesn't offer a guide")
        val xml = StalkerClient.xmltv(channels.map { StalkerClient.tvgId(it) to it }, guide)
        val gz = LiveTvPlatform.gzipBytes(xml.encodeToByteArray(), bestSpeed = true) ?: error("Couldn't compress the guide")
        val same = LiveTvFiles.exists(target) && sameDecoded(target, gz)
        if (same) {
            LiveTvFiles.setLastModified(target, nowMs())
            return@withContext false
        }
        if (!LiveTvFiles.writeBytes(target, gz)) error("Couldn't save the guide")
        markChanged(target)
        true
    }

    /**
     * The add-on and catalog behind an add-on list, when the add-on is installed and its catalog can give a
     * guide (it can be asked for a day). The first is the add-on's transport address, as the list is read.
     */
    private fun addonGuideSourceOf(pl: PlaylistSource): Pair<String, com.nuvio.app.features.addons.AddonCatalog>? {
        if (!pl.isAddon) return null
        val addon = AddonRepository.uiState.value.addons.firstOrNull {
            it.enabled && it.manifest != null && sameAddonAddress(it.manifestUrl, pl.url)
        } ?: return null
        val manifest = addon.manifest ?: return null
        val catalog = manifest.catalogs.firstOrNull { isLiveCatalogType(it.type) && it.id == pl.addonCatalog } ?: return null
        if (!AddonGuide.hasGuide(catalog)) return null
        return manifest.transportUrl to catalog
    }

    /**
     * An add-on list's guide as XMLTV: the days from the guide settings' past hours to its future days, as the TV app
     * writes them. Returns whether it changed.
     */
    private suspend fun downloadAddonGuide(playlistId: String, target: String): Boolean = withContext(musicIoDispatcher) {
        val pl = prefs.currentPlaylists().firstOrNull { it.id == playlistId } ?: error("List not found")
        val (transportUrl, catalog) = addonGuideSourceOf(pl) ?: error("The add-on isn't installed or can't give a guide")
        val settings = prefs.currentSettings()
        val now = nowMs()
        val text = StringBuilder()
        val shows = AddonGuide.write(
            manifestUrl = transportUrl,
            catalog = catalog,
            listName = pl.name,
            fromMs = now - settings.epgPastHours * HOUR,
            toMs = now + settings.epgFutureDays * 24L * HOUR,
            out = { chunk -> text.append(chunk) },
        )
        if (shows == 0) error("The add-on gave no shows for the guide")
        val gz = LiveTvPlatform.gzipBytes(text.toString().encodeToByteArray(), bestSpeed = true) ?: error("Couldn't compress the guide")
        val same = LiveTvFiles.exists(target) && sameDecoded(target, gz)
        if (same) {
            LiveTvFiles.setLastModified(target, nowMs())
            return@withContext false
        }
        if (!LiveTvFiles.writeBytes(target, gz)) error("Couldn't save the guide")
        markChanged(target)
        LIVE_REPORT.add("Add-on guide \"${pl.name}\": $shows shows")
        true
    }

    private class XtreamLoginError(message: String) : Exception(message)

    /** Stream formats the provider allows for the account being loaded (from user_info). */
    @Volatile private var allowedFormats: Set<String> = emptySet()

    private fun xtreamExtension(pl: PlaylistSource): String = when (pl.streamFormat) {
        "ts" -> "ts"
        "m3u8" -> "m3u8"
        // Auto: .ts unless the provider only allows HLS.
        else -> if (allowedFormats.isNotEmpty() && "ts" !in allowedFormats && "m3u8" in allowedFormats) "m3u8" else "ts"
    }

    private suspend fun writeXtreamPlaylist(pl: PlaylistSource, url: String, categories: Map<String, String>, target: String) {
        val ext = xtreamExtension(pl)
        val base = pl.xtreamBase()
        val user = urlEncode(pl.xtreamUsername.trim())
        val pass = urlEncode(pl.xtreamPassword.trim())
        var count = 0
        val response = httpGetFollowingRedirects(url) {
            header("User-Agent", pl.effectiveUserAgent.ifBlank { DEFAULT_UA })
            header("Accept", "*/*")
        }
        if (!response.status.isSuccess()) error(httpError(response.status.value))
        val body = response.bodyAsText()
        val root = liveTvJson.parseToJsonElement(body)
        // Most panels send a list; some send the channels keyed by number instead
        // ({"0": {...}, "1": {...}}), which failed with "Expected BEGIN_ARRAY but was
        // BEGIN_OBJECT". Both are read.
        val objects: List<JsonObject> = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> root.values.mapNotNull { it as? JsonObject }
            else -> error("Unexpected Xtream response")
        }
        val sb = StringBuilder("#EXTM3U\n")
        for (o in objects) {
            val f = HashMap<String, String>()
            for ((name, value) in o) {
                if (value is JsonNull) continue
                val primitive = value as? JsonPrimitive ?: continue
                f[name] = primitive.content
            }
            val streamId = f["stream_id"]
            if (streamId.isNullOrBlank()) continue
            val title = (f["name"] ?: "Channel $streamId").replace("\n", " ").trim()
            val attrs = buildString {
                fun attr(k: String, v: String?) {
                    if (!v.isNullOrBlank()) append(" $k=\"${v.replace("\"", "'")}\"")
                }
                attr("tvg-id", f["epg_channel_id"])
                attr("tvg-name", title)
                attr("tvg-logo", f["stream_icon"])
                attr("group-title", categories[f["category_id"]] ?: "Uncategorized")
                attr("tvg-chno", f["num"])
                if (f["tv_archive"] == "1") {
                    attr("catchup", "xc")
                    attr("catchup-days", f["tv_archive_duration"]?.takeIf { it != "0" } ?: "1")
                }
            }
            sb.append("#EXTINF:-1$attrs,$title\n")
            sb.append("$base/live/$user/$pass/$streamId.$ext\n")
            count++
            if (count % 500 == 0) setStatus(loading = true, message = kotlinx.coroutines.runBlocking { getString(Res.string.live_tv_ui_status_loading_channels_count, pl.name, formatCount(count)) })
        }
        if (count == 0) error("The provider returned no live channels")
        // Written zipped straight away (like downloads), instead of saved plain and zipped
        // again afterwards, which read and wrote the whole list a second time.
        val gz = LiveTvPlatform.gzipBytes(sb.toString().encodeToByteArray(), bestSpeed = true) ?: error("Couldn't compress the playlist")
        if (!LiveTvFiles.writeBytes(target, gz)) error("Couldn't save the playlist")
    }

    /** Playlists whose server time zone was already looked up this session. */
    private val zoneTried = LockedSet<String>()

    /**
     * M3U playlists from Xtream servers: the server's time zone, learned from the server the
     * channel links point to (its player_api.php, with the username and password in the link),
     * once. Catch-up links are in server time; without it, replays could start hours off or be
     * refused. Xtream logins already learn it when they load.
     */
    suspend fun learnServerZone(channel: LiveChannel): String? = withContext(musicIoDispatcher) {
        val pl = prefs.currentPlaylists().firstOrNull { it.id == channel.sourceId } ?: return@withContext null
        pl.serverTimezone.takeIf { it.isNotBlank() }?.let { return@withContext it }
        if (!zoneTried.add(pl.id)) return@withContext null
        val m = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[a-z0-9]+)?(\?.*)?$""", RegexOption.IGNORE_CASE)
            .find(channel.url) ?: return@withContext null
        val (host, user, pass) = m.destructured
        var tz = runCatching {
            val url = "$host/player_api.php?username=" + urlEncode(user) +
                "&password=" + urlEncode(pass)
            val parsed = liveTvJson.parseToJsonElement(getText(url, pl.effectiveUserAgent)) as? JsonObject
            ZoneFinder.fromServerInfo(parsed?.jsonObject("server_info"))?.first
        }.getOrNull()
        if (tz == null) {
            // The server names no zone: work it out from the provider's own guide.
            tz = runCatching {
                val guide = "$host/xmltv.php?username=" + urlEncode(user) +
                    "&password=" + urlEncode(pass)
                probeText(guide, pl.effectiveUserAgent)?.let { ZoneFinder.fromGuide(it)?.first }
            }.getOrNull()
        }
        LIVE_REPORT.add(if (tz != null) "Server time zone for \"${pl.name}\": $tz" else "Server time zone for \"${pl.name}\": unknown")
        if (tz != null) prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(serverTimezone = tz) else it } }
        tz
    }

    /** Xtream user_info → the account details worth showing. */
    private fun accountOf(ui: JsonObject): PlaylistAccount? {
        if (ui.jsonString("auth") == "0") return null
        val exp = ui.jsonString("exp_date").toLongOrNull()?.takeIf { it > 0 }?.times(1000) ?: 0L
        return PlaylistAccount(
            expiresAtMs = exp,
            status = ui.jsonString("status"),
            maxConnections = ui.jsonString("max_connections").toIntOrNull() ?: 0,
            activeConnections = ui.jsonString("active_cons").toIntOrNull() ?: 0,
            checkedAtMs = nowMs()
        )
    }

    private suspend fun saveAccount(pl: PlaylistSource, a: PlaylistAccount) {
        prefs.setPlaylistAccount(pl.id, a)
        a.expiryLabel()?.let { LIVE_REPORT.add("Account for \"${pl.name}\": expires $it") }
        warnIfExpiring(pl.id, pl.name, a)
    }

    private val expiryWarned = LockedSet<String>()

    private fun warnIfExpiring(id: String, name: String, a: PlaylistAccount) {
        if (!a.expiringSoon() || !expiryWarned.add(id)) return
        val days = a.daysLeft() ?: return
        showLiveTvNotice(
            when {
                a.expiresAtMs <= nowMs() -> "\"$name\" has expired"
                days == 0L -> "\"$name\" expires today"
                days == 1L -> "\"$name\" expires tomorrow"
                else -> "\"$name\" expires in $days days"
            }
        )
    }

    /**
     * An M3U link from an Xtream provider (…/get.php?username=…&password=…): the same server's
     * player_api.php has the account's expiry date and connections.
     */
    private suspend fun refreshM3uAccount(pl: PlaylistSource) = withContext(musicIoDispatcher) {
        val api = m3uAccountUrl(pl.url) ?: return@withContext
        runCatching {
            val ui = (liveTvJson.parseToJsonElement(getText(api, pl.effectiveUserAgent)) as? JsonObject)
                ?.jsonObject("user_info")
                ?: return@runCatching
            accountOf(ui)?.let { saveAccount(pl, it) }
        }
    }

    private fun m3uAccountUrl(url: String): String? = runCatching {
        val t = url.trim()
        val schemeEnd = t.indexOf("://")
        if (schemeEnd <= 0) return@runCatching null
        val scheme = t.substring(0, schemeEnd)
        val rest = t.substring(schemeEnd + 3)
        val pathStart = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, pathStart)
        val pathAndQuery = rest.substring(pathStart)
        val path = pathAndQuery.substringBefore('?').substringBefore('#')
        if (!path.endsWith("get.php", ignoreCase = true)) return@runCatching null
        val query = pathAndQuery.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return@runCatching null
        val q = query.split('&').associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
        val user = q["username"]?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val pass = q["password"] ?: return@runCatching null
        "$scheme://$authority/player_api.php?username=$user&password=$pass"
    }.getOrNull()

    private suspend fun getText(url: String, userAgent: String): String {
        val response = httpGetFollowingRedirects(url) {
            header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
            header("Accept", "*/*")
        }
        if (!response.status.isSuccess()) error(httpError(response.status.value))
        return response.bodyAsText()
    }

    /**
     * GET with explicit 301/302/303/307/308 handling. The Live TV client has Ktor's own redirect
     * plugin switched off so every redirect is resolved here: HTTPS-to-HTTP downgrades (common on
     * IPTV panels, refused by Ktor's plugin), relative and query-only Location values, and
     * `<...>` or space-containing Location headers all work, and cookies from redirect responses
     * are kept by the HttpCookies plugin for the next hop.
     */
    private suspend fun httpGetFollowingRedirects(
        url: String,
        configure: HttpRequestBuilder.() -> Unit
    ): HttpResponse {
        var current = url
        var hops = 0
        while (true) {
            val (address, login) = splitLogin(current)
            // The login goes to the server it was written for and to nobody it sends us on to.
            val response = http.get(address) {
                configure()
                if (login != null) header("Authorization", login)
            }
            val code = response.status.value
            if (code !in REDIRECT_CODES) return response
            val location = response.headers["Location"]
            if (location.isNullOrBlank()) return response
            if (hops >= MAX_REDIRECT_HOPS) error("Too many redirects")
            // Drain redirect responses (normally tiny) so the connection can be reused.
            runCatching { response.bodyAsText() }
            val next = resolveHttpRedirect(current, location)
            if (next == current) return response
            if (hops == 0) {
                LIVE_REPORT.add(
                    "Redirect: HTTP $code from ${safeHost(current)} to ${safeHost(next)}"
                )
            }
            current = next
            hops++
        }
    }

    /** Host-only label for reports (never the path or query, which often carry a login). */
    private fun safeHost(url: String): String =
        runCatching { Url(url.trim()).host.lowercase().ifBlank { "unknown server" } }.getOrDefault("unknown server")

    /** The first [maxBytes] of [url], for a quick look at a big guide without downloading it all. */
    private suspend fun probeText(url: String, userAgent: String, maxBytes: Int = 16 * 1024): String? = runCatching {
        val response = httpGetFollowingRedirects(url) {
            header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
            header("Accept", "*/*")
            header("Range", "bytes=0-${maxBytes - 1}")
        }
        if (!response.status.isSuccess()) {
            runCatching { response.bodyAsText() }
            return@runCatching null
        }
        val channel = response.bodyAsChannel()
        val buf = ByteArray(maxBytes)
        var n = 0
        while (n < maxBytes) {
            val k = channel.readAvailable(buf, n, maxBytes - n)
            if (k == -1) break
            if (k == 0) {
                if (!channel.awaitContent()) break
                continue
            }
            n += k
        }
        // The response may carry much more than the probe window: stop it instead of leaving it open.
        runCatching { channel.cancel(null) }
        buf.decodeToString(0, n)
    }.getOrNull()

    /** Plain-English reasons for the HTTP errors people actually hit. */
    private fun httpError(code: Int): String = when (code) {
        401, 403 -> "HTTP $code: the provider refused the request (wrong login, or it blocks this app; try setting a user agent)"
        404 -> "HTTP 404: nothing at that address (check the server, port and link)"
        429 -> "HTTP 429: too many requests, try again in a few minutes"
        // Not standard codes: Xtream panels use these when an account is over its connection
        // limit, expired, or blocked for the moment.
        456, 458, 461 -> "HTTP $code: the provider refused this login for now (too many connections, expired, or blocked). Close other apps using it and try again later."
        502, 503, 504, 520, 521, 522, 523, 524 -> "HTTP $code: the provider's server didn't respond, try again later"
        884 -> "HTTP 884: the provider blocked this app (try setting a user agent)"
        else -> "HTTP $code"
    }

    /**
     * Zips a saved guide or playlist that isn't zipped yet. Its "last changed" stamp is kept, so
     * this doesn't count as new content (the saved guide is read again once, as its size changed).
     */
    private fun zipInPlace(file: String) {
        runCatching {
            if (!LiveTvFiles.exists(file) || LiveTvFiles.length(file) < 1024 * 1024) return
            if (isGzipFile(file)) return
            val bytes = LiveTvFiles.readBytes(file) ?: return
            val zipped = LiveTvPlatform.gzipBytes(bytes, bestSpeed = true) ?: return
            val modified = LiveTvFiles.lastModified(file)
            if (!LiveTvFiles.exists(stampFile(file))) markChanged(file)
            if (!LiveTvFiles.writeBytes(file, zipped)) return
            LiveTvFiles.setLastModified(file, modified)
            LIVE_REPORT.add("Saved \"${file.substringAfterLast('/')}\" zipped to save space")
        }.onFailure { InAppLogger.warn(TAG, "Couldn't zip ${file.substringAfterLast('/')}: ${it.message}") }
    }

    /** Reads a saved guide or playlist file as UTF-8 text, unzipping it when it is gzip-compressed. */
    private fun readTextMaybeGzip(file: String, onProgress: ((Long) -> Unit)? = null): String {
        val raw = LiveTvFiles.readBytes(file) ?: throw IOException("Couldn't read ${file.substringAfterLast('/')}")
        onProgress?.invoke(raw.size.toLong())
        val bytes = if (isGzipBytes(raw)) {
            LiveTvPlatform.gunzipBytes(raw) ?: throw IOException("Couldn't unzip ${file.substringAfterLast('/')}")
        } else raw
        return bytes.decodeToString()
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> oneDecimal(bytes / (1024.0 * 1024 * 1024)) + " GB"
        bytes >= 1024L * 1024 -> oneDecimal(bytes / (1024.0 * 1024)) + " MB"
        else -> "${bytes / 1024} KB"
    }

    /** One decimal place, like String.format(Locale.US, "%.1f", value). */
    private fun oneDecimal(value: Double): String {
        val scaled = floor(value * 10.0 + 0.5).toLong()
        return "${scaled / 10}.${scaled % 10}"
    }

    private fun sha1(s: String): String = platformSha1Hex(s.encodeToByteArray()).take(16)

    /** "%,d" style thousands separators for counts. */
    private fun formatCount(value: Int): String {
        val s = value.toString()
        val negative = s.startsWith("-")
        val digits = if (negative) s.substring(1) else s
        val out = StringBuilder()
        for ((i, ch) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(ch)
        }
        return if (negative) "-$out" else out.toString()
    }

    /** URL-friendly encoding for query values (Java URLEncoder style: spaces as "+"). */
    private fun urlEncode(value: String): String = value.encodeURLParameter(spaceToPlus = true)

    @OptIn(ExperimentalEncodingApi::class)
    private fun decodeBase64Text(value: String): String = runCatching {
        val cleaned = value.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return@runCatching ""
        val padded = if (cleaned.length % 4 == 0) cleaned else cleaned.padEnd(cleaned.length + (4 - cleaned.length % 4), '=')
        Base64.Default.decode(padded).decodeToString()
    }.getOrDefault(value)

    /** The host of a "Couldn't find the server" error, or null when [error] is something else. */
    private fun unknownHostName(error: Throwable): String? {
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth++ < 8) {
            val simple = cause::class.simpleName.orEmpty()
            if (simple.contains("UnknownHost", ignoreCase = true) || simple.contains("UnresolvedAddress", ignoreCase = true)) {
                val message = cause.message?.takeIf { it.isNotBlank() }
                return message?.substringAfter('"')?.substringBefore('"')?.takeIf { it.isNotBlank() } ?: "address"
            }
            cause = cause.cause
        }
        return null
    }

    private fun isTimeoutError(error: Throwable): Boolean {
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth++ < 8) {
            if (cause::class.simpleName.orEmpty().contains("Timeout", ignoreCase = true)) return true
            cause = cause.cause
        }
        return false
    }

    private val shortWeekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val shortMonths = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "Thu 17 Dec, 3:05 PM" (the old SimpleDateFormat "EEE d MMM, h:mm a"). */
    private fun formatGuideLastStop(epochMs: Long): String {
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
        val weekday = shortWeekdays.getOrElse(dt.date.dayOfWeek.ordinal) { "" }
        val month = shortMonths.getOrElse(dt.month.ordinal) { "" }
        val hour12 = if (dt.hour % 12 == 0) 12 else dt.hour % 12
        val ampm = if (dt.hour < 12) "AM" else "PM"
        val minute = dt.minute.toString().padStart(2, '0')
        return "$weekday ${dt.day} $month, $hour12:$minute $ampm"
    }

    /** "Dec 17, 2026" (the old DateFormat.getDateInstance() default). */
    private fun formatExpiryDate(epochMs: Long): String {
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
        val month = shortMonths.getOrElse(dt.month.ordinal) { "" }
        return "$month ${dt.day}, ${dt.year.toString().padStart(4, '0')}"
    }

    companion object {
        private const val TAG = "LiveTvRepository"
        private const val HOUR = 60L * 60L * 1000L
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val MAX_REDIRECT_HOPS = 8
        /** How often to look for playlists and guides past their update time while the app is open. */
        private const val STALE_CHECK_MS = 30L * 60L * 1000L
        /** Extra guide hours read ahead, so the window moves along a few times a day, not constantly. */
        /** The most channels of one group whose listings are loaded for every day ahead. */
        private const val MAX_FULL_RANGE_CHANNELS = 400
        // Hours read ahead of what's asked for (each read only adds the hours not loaded yet).
        private const val RANGE_SLACK_MS = 6 * HOUR
        // 2: guides compared by how far ahead they go (matched again once after updating).
        private const val GUIDE_CACHE_VERSION = 2
        // 7: channels saved by older versions are read once more, so they pick up what it
        // couldn't read (quoted #EXTVLCOPT values, newer Kodi DRM lines). As on TV.
        // 8: series channels' placeholder links were filtered out as VOD entries; read once more.
        private const val CHANNELS_CACHE_VERSION = 8
        /** Titles guides use when they have no real listing. */
        private val PLACEHOLDER_TITLES = Regex(
            """(programming|program|programme|no information|no info|no program information|no programme information|""" +
                """to be announced|tba|tbd|n/?a|off air|no data|no epg|not available|information not available|""" +
                """regular programming|scheduled programming|paid programming|coming soon|no program guide available|""" +
                """aktuell keine uhd.sendung.*|derzeit keine sendung.*|keine (programm)?informationen?( verfügbar)?|sendepause)\.?"""
        )
        private val VOD_EXTENSIONS = arrayOf("mp4", "mkv", "avi", "mov", "wmv", "m4v", "webm", "flv")

        /**
         * Channels that take part in guide matching and the guide fingerprint: Nuvio-created 24/7
         * channels play local schedules and are left out unless [include247Channels] is asked for
         * (only to recognize a guide stored before they were excluded).
         */
        internal fun channelsForGuide(
            channels: List<LiveChannel>,
            include247Channels: Boolean = false
        ): List<LiveChannel> = if (include247Channels) channels
        else channels.filterNot { LiveTvSeries.is24Ref(it.url) }

        /** Playlists that can bring a guide URL: 24/7 playlists are local schedules, not guide consumers. */
        internal fun guidePlaylists(playlists: List<PlaylistSource>): List<PlaylistSource> =
            playlists.filter { it.liveEnabled && it.useEmbeddedEpg && !it.isSeries }

        /**
         * Drops automatic matches for Nuvio-created 24/7 channels and the aggregate playlist:
         * those channels use locally generated listings, never a guide match.
         */
        internal fun filterSeriesAutoMatches(
            auto: Map<String, EpgAssignment>,
            channels: List<LiveChannel>
        ): Map<String, EpgAssignment> {
            val seriesKeys = channels.asSequence()
                .filter { LiveTvSeries.is24Ref(it.url) }
                .mapTo(HashSet()) { it.key }
            val aggregatePrefix = LiveTvSeries.AGGREGATE_ID + "|"
            return auto.filterKeys { it !in seriesKeys && !it.startsWith(aggregatePrefix) }
        }

        /** A movie or episode in an M3U (by its link), not a live channel. A series channel's
         * placeholder link contains "/series/" too, but it is a live channel (as on TV). */
        fun isVodEntry(url: String): Boolean {
            if (LiveTvSeries.is24Ref(url)) return false
            // Same tests as the former regexes (`/(movie|movies|series|vod)/` and
            // `\.(mp4|mkv|avi|mov|wmv|m4v|webm|flv)(\?|$)`), written without regex for iOS speed.
            if (url.contains("/movie/", ignoreCase = true) ||
                url.contains("/movies/", ignoreCase = true) ||
                url.contains("/series/", ignoreCase = true) ||
                url.contains("/vod/", ignoreCase = true)
            ) return true
            var dot = url.indexOf('.')
            while (dot >= 0) {
                val start = dot + 1
                for (ext in VOD_EXTENSIONS) {
                    val end = start + ext.length
                    if (end <= url.length && url.regionMatches(start, ext, 0, ext.length, ignoreCase = true)) {
                        if (end == url.length || url[end] == '?') return true
                    }
                }
                dot = url.indexOf('.', start)
            }
            return false
        }

        /** "Programming", "No information", "To Be Announced"… (no real show to show a poster for). */
        fun isPlaceholderTitle(title: String): Boolean = PLACEHOLDER_TITLES.matches(title.trim().lowercase())

        const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
        /** Media-player agent tried when a link blocks the app's default browser-style agent. */
        const val PLAYER_UA = "VLC/3.0.20 LibVLC/3.0.20"

        private val qualityTokens = Regex("""\b(fhd|uhd|hd|sd|4k|8k|hevc|h265|h264|1080p|720p|backup|raw)\b""")
        private val prefixToken = Regex("""^[a-z]{2,3}\s*[:|]\s*""")
        private val bracketed = Regex("""\[.*?]|\(.*?\)""")

        private const val SOURCE_LISTS_VERSION = 1

        private val countryEnd = Regex("""(\.(com|co|net|tv))?\.[a-z]{2}$""", RegexOption.IGNORE_CASE)

        /** A guide or tvg-id as a name: "GloboSP.br" -> "globosp". */
        internal fun idName(id: String): String = normalize(id.trim().replace(countryEnd, ""))

        internal fun normalize(name: String): String {
            var n = name.lowercase().trim()
            n = n.replace(prefixToken, "")
            n = n.replace(bracketed, " ")
            n = n.replace(qualityTokens, " ")
            return n.filter { it.isLetterOrDigit() }
        }
    }
}

/** Caps a channel's catch-up days when [cap] is above 0; null/0/unchanged stay as they are. */
internal fun applyCatchupDaysCap(catchup: CatchupInfo?, cap: Int): CatchupInfo? {
    if (catchup == null) return null
    return if (cap > 0 && catchup.days > cap) catchup.copy(days = cap) else catchup
}

/** One enabled playlist's part of [LiveTvRepository.channelsFingerprint]; the cap is added only when set. */
internal fun playlistFingerprintSegment(
    playlistId: String,
    nameHash: Int,
    userAgentHash: Int,
    fileLength: Long,
    contentStamp: String,
    catchupDaysCap: Int
): String {
    val sb = StringBuilder()
    sb.append(playlistId).append(':').append(nameHash).append(':').append(userAgentHash)
        .append(':').append(fileLength).append(':').append(contentStamp)
    if (catchupDaysCap > 0) sb.append(":cucap=").append(catchupDaysCap)
    return sb.toString()
}

/** A small thread-safe set used for the repository's in-memory bookkeeping sets. */
private class LockedSet<T> {
    private val lock = SynchronizedObject()
    private val items = HashSet<T>()

    operator fun contains(value: T): Boolean = synchronized(lock) { value in items }

    operator fun plusAssign(value: T) { synchronized(lock) { items.add(value) } }

    operator fun plusAssign(values: Collection<T>) { synchronized(lock) { items.addAll(values) } }

    operator fun minusAssign(value: T) { synchronized(lock) { items.remove(value) } }

    fun add(value: T): Boolean = synchronized(lock) { items.add(value) }

    fun removeAll(values: Collection<T>) { synchronized(lock) { items.removeAll(values.toSet()) } }

    fun clear() { synchronized(lock) { items.clear() } }
}
