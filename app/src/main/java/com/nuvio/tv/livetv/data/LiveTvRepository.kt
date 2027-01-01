package com.nuvio.tv.livetv.data

import io.ktor.http.encodeURLParameter

import android.content.Context
import com.nuvio.tv.R
import com.nuvio.stalker.streamUsableGuide
import com.nuvio.tv.core.util.withAppLocale
import android.util.Log
import com.nuvio.tv.livetv.model.ChannelPlacement
import com.nuvio.tv.livetv.model.EpgAssignment
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.model.EpgChannelEntry
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.EpgSourceChannels
import com.nuvio.tv.livetv.model.EpgSource
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvLoadReport as LIVE_REPORT
import com.nuvio.tv.livetv.model.CatchupInfo
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.model.directStreamLink
import com.nuvio.tv.livetv.model.resolvePlaylistEntry
import com.nuvio.tv.livetv.model.streamFile
import com.nuvio.tv.livetv.model.streamPrefix
import com.nuvio.tv.livetv.model.PlaylistGroupOrder
import com.nuvio.tv.livetv.model.PlaylistAccount
import com.nuvio.vpn.android.VpnHttpClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

data class LiveTvStatus(
    val loading: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val loadedOnce: Boolean = false,
    /** Busy, but nothing worth announcing (reading the saved channels at start-up). */
    val quiet: Boolean = false,
    /** A routine update (scheduled check, start-up): no "working on it" pill; failures still get their own. */
    val silent: Boolean = false
)

private const val TAG_ADDON = "LiveTvAddon"

/** Strictly increasing on/off stamp for a playlist; an explicit user action is always newer than the last one. */
internal fun nextPlaylistEnabledAt(previousAt: Long, now: Long = System.currentTimeMillis()): Long {
    val clock = maxOf(now, 1L)
    return when {
        clock > previousAt -> clock
        previousAt == Long.MAX_VALUE -> Long.MAX_VALUE
        else -> previousAt + 1L
    }
}

@Singleton
class LiveTvRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: LiveTvPreferences,
    private val guideDb: EpgDatabase,
    private val stalker: com.nuvio.tv.livetv.stalker.StalkerGateway,
    private val metaRepository: com.nuvio.tv.domain.repository.MetaRepository
) {
    private fun activeProfileId(): Int =
        runCatching { prefs.activeProfileId }.getOrDefault(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Declared before anything that starts work on [scope] (a playlist update reads them).
    /** Server time zone lookups in progress, per playlist (shared, so a second replay doesn't ask again). */
    private val zoneLookups = HashMap<String, kotlinx.coroutines.Deferred<String?>>()

    /** Playlist id -> when its server time zone lookup last failed (asked again after [ZONE_RETRY_MS]). */
    private val zoneFailedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Playlist id -> when its time zone was last found (this session), for the background re-check. */
    private val zoneCheckedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val mutex = Mutex()

    private val playlistClient = ForkHttp.builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        // A provider that trickles data forever would otherwise hold up every other update
        // (deleting a playlist, turning one off) until the app is restarted.
        .callTimeout(10, TimeUnit.MINUTES)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .dns(ForkDns.provider)
        .apply { ForgivingTls.trustManager?.let { tm -> ForgivingTls.socketFactory?.let { sslSocketFactory(it, tm) } } }
        .build()

    private val http = VpnHttpClient.wrapForRefresh(playlistClient)

    /** Guide files: a busy provider can take minutes to start sending one (playlists keep 90 s). */
    private val guideHttp by lazy {
        VpnHttpClient.wrapForRefresh(playlistClient.newBuilder().readTimeout(4, TimeUnit.MINUTES).build())
    }

    private val baseDir = File(context.filesDir, "livetv")
    private val playlistDir = File(baseDir, "playlists")
    private val epgDir = File(baseDir, "epg")

    private val _channels = MutableStateFlow<List<LiveChannel>>(emptyList())
    val channels: StateFlow<List<LiveChannel>> = _channels.asStateFlow()

    /** Programs keyed by [LiveChannel.key], sorted by start. Offset is not applied here. */
    private val _programs = MutableStateFlow<Map<String, List<EpgProgram>>>(emptyMap())
    val programs: StateFlow<Map<String, List<EpgProgram>>> = _programs.asStateFlow()
    private val storedGuideMode = MutableStateFlow(false)
    /** Guide/archive/remap writes, excluding now/next and viewport-cache publication. */
    internal val guideContentChanges = programs.guideContentChanges(
        guideDb.writeEvents.storedGuideRevisions(storedGuideMode, BackgroundWork.guideBuilding) {
            runCatching { guideDb.revision() }.getOrElse { guideDb.changes }
        }.flowOn(Dispatchers.IO)
    )

    /** Channel key -> the guide channel picked automatically (shown in Assign EPG). */
    private val _autoMatches = MutableStateFlow<Map<String, EpgAssignment>>(emptyMap())
    val autoMatches: StateFlow<Map<String, EpgAssignment>> = _autoMatches.asStateFlow()

    /** Every loaded EPG source with its channel list (for "Change EPG"). */
    private val _epgSources = MutableStateFlow<List<EpgSourceChannels>>(emptyList())
    val epgSources: StateFlow<List<EpgSourceChannels>> = _epgSources.asStateFlow()

    private val _status = MutableStateFlow(LiveTvStatus())
    val status: StateFlow<LiveTvStatus> = _status.asStateFlow()

    @Volatile private var initialized = false
    /** The start-up update check has run (later checks may start). */
    @Volatile private var firstCheckDone = false

    /** Loads cached data immediately, then refreshes anything older than the configured interval. */
    @Synchronized
    fun ensureLoaded(updateCheckDelayMs: Long = 0L) {
        if (initialized) return
        initialized = true
        val requestedAt = System.nanoTime()
        scope.launch {
            // The guides' channel lists used to be saved in a file of their own; they're in the
            // stored guide now.
            withContext(Dispatchers.IO) { runCatching { File(baseDir, "epg_channel_lists.bin").delete() } }
            // Saved channels and guide first: reading them only uses the device's storage. When they
            // are out of date this rebuilds them, so it runs as an automatic update: low priority,
            // and paused while a movie or episode plays (see BackgroundWork.awaitIfAutomatic).
            withContext(BackgroundWork.startupCache) { loadFromCache(requestedAt) }
            // The same add-on catalog saved twice (an old random id and the shared one): keep one.
            runCatching {
                val n = prefs.collapseAddonDuplicates()
                if (n > 0) LIVE_REPORT.add("Took out $n duplicate add-on list(s)")
            }.onFailure { Log.w(TAG, "Duplicate add-on list clean-up failed", it) }
            // Settings left behind by playlists deleted before this was done on delete (or deleted
            // on another TV and synced here). Not with no playlists at all: a fresh install or a
            // restore still on its way.
            runCatching {
                // Playlists are per profile and the settings cleanup runs over every profile:
                // only playlists gone from every profile are deleted playlists.
                val ids = prefs.allProfilePlaylists().mapTo(HashSet()) { it.id }
                if (ids.isNotEmpty()) {
                    val n = prefs.forgetDeletedPlaylists(ids)
                    if (n > 0) LIVE_REPORT.add("Took out $n saved settings for channels and groups of deleted playlists")
                }
            }.onFailure { Log.w(TAG, "Clean-up of deleted playlists failed", it) }
            // The servers channels play from get the player's automatic DNS retry.
            scope.launch { channels.collect { ForkDns.addProviderHosts(it) } }
            // A playlist running out within a week: say so (once per app start).
            runCatching {
                val names = prefs.currentPlaylists().associate { it.id to it.name }
                prefs.playlistAccounts.first().forEach { (id, a) -> names[id]?.let { warnIfExpiring(id, it, a) } }
            }
            // Groups hidden or shown since the guide was stored (and from now on).
            watchHidden()
            // Add-on lists are playlists only now. The old per-catalog rows are read by nothing, so they are
            // cleared at start-up; otherwise they keep syncing to the other devices.
            prefs.currentAddonChannelSources().takeIf { it.isNotEmpty() }?.let { prefs.updateAddonChannelSources { emptyList() } }
            // Space left empty in the guide database by earlier versions or updates.
            scheduleCompact()
            // Checking for playlist / guide updates uses the network and a lot of processing,
            // so when this starts with the app it waits a little, out of Nuvio's way.
            if (updateCheckDelayMs > 0 && _channels.value.isNotEmpty()) delay(updateCheckDelayMs)
            try {
                refreshStale()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "Initial check failed, retaining scheduled retries", e)
            }
            firstCheckDone = true
            // Then keep checking while the app stays open. TV boxes keep the app running for
            // days (Home only sends it to the background), and the check used to happen only
            // when the app started: the guide ran out after a day or two and never refreshed
            // until the box restarted or someone pressed Update now.
            while (true) {
                delay(STALE_CHECK_MS)
                runCatching { refreshStale() }.onFailure { Log.w(TAG, "Update check failed", it) }
            }
        }
    }

    /** Opening Live TV: update anything past its update time (the playlist or guide interval). */
    fun refreshIfStale() {
        // Not before the start-up check (the saved channels may not be read yet).
        if (!firstCheckDone) return
        if (mutex.isLocked) return // an update is already running
        // Just checked (the start-up check, or Live TV opened a moment ago): nothing can be due yet.
        if (recentAutoCheck()) return
        scope.launch { runCatching { refreshStale(onReopen = true) } }
    }

    fun refreshAll(force: Boolean = true) {
        scope.launch { refreshInternal(forcePlaylists = force, forceEpg = force) }
    }

    /** After a restore from Google Drive: rebuild from the new sources, downloading what's missing. */
    /** After another TV's setup was applied: [changedPlaylists] get downloaded again straight away. */
    fun reloadAfterSync(changedPlaylists: Set<String> = emptySet()) {
        scope.launch {
            rebuild()
            // Brought in from the other TV in the background: no bubble while this TV already has
            // channels to show (a new TV restoring its setup still shows what it's doing).
            refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = changedPlaylists, quiet = _channels.value.isNotEmpty())
        }
    }

    /** Loads the lists again that owe a favorite its channel. */
    fun reloadFavorites() {
        waitingFavoritesTried = false
        waitingFavoritesShown = false
        scope.launch { reportWaitingFavorites(_channels.value) }
    }

    fun refreshEpgOnly() {
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = true) }
    }

    /** The countries this TV fills its guide in from (kept on this device, not synced). */
    internal fun fallbackCountries(): Set<String> = CountryGuides.selected(context)

    /** Saves this TV's fill-in countries, then reads the guides again. */
    internal fun setFallbackCountries(codes: Set<String>) {
        CountryGuides.setSelected(context, codes)
        refreshEpgOnly()
    }

    /** The countries the fill-in database holds, for the settings list. Throws when it can't be reached. */
    internal suspend fun fallbackIndex(): List<CountryGuides.Country> = CountryGuides.index(http)

    // Automatic updates run at low priority, so the screen and video stay smooth meanwhile.
    private fun recentAutoCheck(): Boolean {
        val check = lastAutoCheck ?: return false
        return check.profile == activeProfileId() && check.epoch == prefs.accountEpoch.toLong() &&
            System.currentTimeMillis() - check.at in 0L until RECHECK_GAP_MS
    }

    private suspend fun refreshStale(onReopen: Boolean = false) = withContext(BackgroundWork.quietUpdate) {
        // Several screens can request refresh before the first coroutine acquires the mutex.
        // Recheck inside it. Explicit updates and guide recovery bypass this debounce.
        mutex.withLock {
            if (!onReopen || !recentAutoCheck()) refreshLocked(false, false, emptySet(), true)
        }
    }

    // ---------------------------------------------------------------- sources CRUD

    suspend fun addPlaylist(name: String, url: String, userAgent: String = "", epgUrl: String = "", importVod: Boolean = false): String {
        val id = UUID.randomUUID().toString()
        prefs.updatePlaylists {
            it + PlaylistSource(
                id = id, name = name.ifBlank { "Playlist" }, url = url.trim(), userAgent = userAgent.trim(),
                importVod = importVod, vodSwitchSet = !importVod
            )
        }
        val guideId = addGuideForNewPlaylist(id, name.ifBlank { "Playlist" }, epgUrl)
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOfNotNull(id, guideId)) }
        return id
    }

    /**
     * The guide link typed in while adding a playlist: added as a guide that's switched on for
     * that playlist only (switched off in every other playlist's Guides settings). Null when no
     * link was given. The same link as a guide already added: that guide is switched on for the
     * new playlist (it is already, unless every other playlist has it off) and no copy is made.
     */
    private suspend fun addGuideForNewPlaylist(playlistId: String, playlistName: String, epgUrl: String): String? {
        val url = PlaylistSource.tidyLink(epgUrl)
        if (url.isBlank()) return null
        // The same link written a little differently (http/https, a trailing slash, letter case in
        // the server name) is still the same guide: making a second copy switched it off for the
        // playlists that were already getting their listings from it.
        fun sameLink(u: String): String {
            val t = PlaylistSource.tidyLink(u).trimEnd('/')
            val rest = t.substringAfter("://", t)
            val host = rest.substringBefore('/').lowercase()
            return host + rest.removePrefix(rest.substringBefore('/'))
        }
        val key = sameLink(url)
        prefs.currentEpgSources().firstOrNull { it.url.trim() == url || sameLink(it.url) == key }?.let { existing ->
            prefs.updatePlaylists { list -> list.map { if (it.id == playlistId) it.copy(guidesOff = it.guidesOff - existing.id) else it } }
            if (!existing.enabled) prefs.updateEpgSources { l -> l.map { if (it.id == existing.id) it.copy(enabled = true) else it } }
            return existing.id
        }
        val guideId = UUID.randomUUID().toString()
        prefs.updateEpgSources { it + EpgSource(id = guideId, name = "$playlistName guide", url = url) }
        prefs.updatePlaylists { list -> list.map { if (it.id == playlistId) it else it.copy(guidesOff = it.guidesOff + guideId) } }
        return guideId
    }

    /**
     * A playlist's Guides switch: [guideKey] (an added guide's id, or another playlist's
     * [PlaylistSource.builtInGuideKey]) on or off for playlist [playlistId]. The guide is matched
     * again; a guide that wasn't used by any playlist before is downloaded now.
     */
    suspend fun setPlaylistGuide(playlistId: String, guideKey: String, on: Boolean) {
        prefs.updatePlaylists { list ->
            list.map { if (it.id == playlistId) it.copy(guidesOff = if (on) it.guidesOff - guideKey else it.guidesOff + guideKey) else it }
        }
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false)
        }
    }

    /**
     * An add-on's channel list added as a playlist (Settings › Add channels from an add-on). The
     * same list added again is left as it is, except a disabled row is turned back on with a fresh
     * timestamp. Returns the playlist's id.
     */
    suspend fun addAddonList(name: String, addonUrl: String, type: String, catalogId: String): String {
        val id = setAddonCatalogEnabled(name, addonUrl, type, catalogId, enabled = true)
        return id ?: addonListId(addonListBase(addonUrl), catalogId, liveCatalogType(type))
    }

    /**
     * Atomically adds or switches one add-on catalog's Live TV playlist for the active profile.
     * An enable always gets an explicit timestamp newer than its previous state (including a fresh
     * creation), so sync cannot resurrect an older off mark. Existing rows keep their order, guide
     * links and other settings; re-adding clears only this profile's removal tombstone.
     */
    suspend fun setAddonCatalogEnabled(
        name: String,
        addonUrl: String,
        type: String,
        catalogId: String,
        enabled: Boolean
    ): String? {
        val base = addonListBase(addonUrl)
        val liveType = liveCatalogType(type)
        val fallbackId = addonListId(base, catalogId, liveType)
        val profileId = activeProfileId()
        var resolvedId: String? = null
        var changed = false
        var created = false
        val after = prefs.updatePlaylistsFor(
            profileId = profileId,
            clearRemovedAfter = { if (enabled) setOfNotNull(resolvedId, fallbackId) else emptySet() }
        ) { list ->
            val existingIndex = list.indexOfFirst {
                isSameAddonCatalog(it, addonUrl, type, catalogId)
            }
            if (existingIndex >= 0) {
                val existing = list[existingIndex]
                resolvedId = existing.id
                when {
                    existing.enabled != enabled -> {
                        changed = true
                        list.mapIndexed { index, item ->
                            if (index == existingIndex) {
                                item.copy(enabled = enabled, enabledAt = nextPlaylistEnabledAt(item.enabledAt))
                            } else item
                        }
                    }
                    // A legacy row already on with no timestamp still needs an explicit stamp so a
                    // stale older remote off mark cannot win after this user action.
                    enabled && existing.enabledAt <= 0L -> {
                        changed = true
                        list.mapIndexed { index, item ->
                            if (index == existingIndex) {
                                item.copy(enabled = true, enabledAt = nextPlaylistEnabledAt(item.enabledAt))
                            } else item
                        }
                    }
                    else -> list
                }
            } else if (enabled) {
                created = true
                changed = true
                resolvedId = fallbackId
                list + PlaylistSource(
                    id = fallbackId,
                    name = name.ifBlank { "Add-on channels" },
                    url = base,
                    enabled = true,
                    enabledAt = nextPlaylistEnabledAt(0L),
                    sourceType = PlaylistSource.ADDON_TYPE,
                    addonType = liveType,
                    addonCatalog = catalogId,
                    importVod = false,
                    vodSwitchSet = true
                )
            } else {
                list
            }
        }
        val id = resolvedId ?: run {
            Log.i(TAG_ADDON, "toggle id=$fallbackId profile=$profileId type=$liveType enabled=$enabled result=absent-disabled")
            return null
        }
        val final = after.firstOrNull { it.id == id }
        Log.i(
            TAG_ADDON,
            "toggle id=$id profile=$profileId type=$liveType enabled=$enabled created=$created " +
                "changed=$changed persisted=${final?.enabled} enabledAt=${final?.enabledAt}"
        )
        if (changed && activeProfileId() == profileId) {
            if (!enabled) dropPlaylistNow(id)
            scope.launch {
                if (created) {
                    refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(id))
                } else {
                    rebuild()
                    refreshInternal(forcePlaylists = false, forceEpg = false)
                }
            }
        }
        return id
    }

    /**
     * A series turned into a 24/7 Live TV channel (its page's button, the poster menu): its episodes
     * run in order on a loop from now. The same series added again is left as it is. Returns true
     * when the channel was added. Throws when the series has no episodes to run.
     */
    suspend fun addSeriesChannelFromMeta(meta: com.nuvio.tv.domain.model.Meta): Boolean {
        val seriesId = SeriesChannels.canonicalId(meta.id, meta.imdbId)
        if (seriesId.isBlank()) return false
        if (hasSeriesChannel(setOf(seriesId))) return false
        val anchorMs = System.currentTimeMillis()
        val schedule = SeriesChannels.scheduleFromMeta(meta, anchorMs)
        check(schedule.episodes.isNotEmpty()) { "No episodes" }
        val type = meta.apiType.ifBlank { "series" }
        return createSeriesPlaylist(
            name = meta.name,
            seriesId = seriesId,
            type = type,
            poster = meta.poster ?: meta.backdropUrl,
            anchorMs = anchorMs,
            schedule = schedule
        )
    }

    /** Whether any of [ids] already runs as a series channel on this profile (aggregate or legacy). */
    suspend fun hasSeriesChannel(ids: Set<String>): Boolean =
        prefs.currentPlaylists().any { pl ->
            pl.isSeries && (pl.seriesId in ids || SeriesChannels.entryIds(pl).any { it in ids })
        }

    /** Takes a series channel (by any of its ids) back out of Live TV. Returns true when one was removed. */
    suspend fun removeSeriesChannel(ids: Set<String>): Boolean {
        val profileId = activeProfileId()
        val epoch = prefs.accountEpoch
        var removedAny = false
        val playlists = prefs.currentPlaylists()
        // Legacy one-series playlist: removing it takes the channel out with it.
        playlists.firstOrNull { it.isSeries && it.seriesId in ids }?.let { pl ->
            removePlaylist(pl.id)
            removedAny = true
        }
        // Build-your-own 24/7 channels: take the show's entries out and remove empty channels.
        // Load and save under the account file lock, so a concurrent save or sync can't be
        // overwritten by a stale read.
        var customRemoved = false
        var keptDefsResult: List<CustomChannelDef> = emptyList()
        val removedChannelIds = HashSet<String>()
        val customResult = prefs.withAccountFiles(epoch) {
            withContext(Dispatchers.IO) {
                val defs = CustomChannels.load(context.filesDir, profileId)
                keptDefsResult = defs
                val affected = defs.filter { def -> def.entries.any { it.parentId in ids } }
                if (affected.isEmpty()) return@withContext false
                val keptDefs = ArrayList<CustomChannelDef>()
                val scheduleUpdates = ArrayList<CustomChannelDef>()
                for (def in defs) {
                    if (def.entries.none { it.parentId in ids }) {
                        keptDefs += def
                        continue
                    }
                    val kept = def.entries.filterNot { it.parentId in ids }
                    if (kept.isEmpty()) {
                        removedChannelIds += def.id
                    } else {
                        val updated = def.copy(entries = kept, anchorMs = System.currentTimeMillis())
                        keptDefs += updated
                        scheduleUpdates += updated
                    }
                }
                CustomChannels.save(context.filesDir, profileId, keptDefs)
                for (def in scheduleUpdates) {
                    val key = SeriesChannels.playlistIdFor(def.id)
                    SeriesChannels.writeSchedule(seriesScheduleFile(key), CustomChannels.scheduleFor(def))
                    synchronized(seriesSchedules) { seriesSchedules.remove(key) }
                }
                for (id in removedChannelIds) {
                    val key = SeriesChannels.playlistIdFor(id)
                    seriesScheduleFile(key).delete()
                    synchronized(seriesSchedules) { seriesSchedules.remove(key) }
                }
                keptDefsResult = keptDefs
                true
            }
        }
        if (customResult == null) return removedAny
        if (customResult) {
            customRemoved = true
            removedAny = true
        }
        // The aggregate playlist record is still needed while any custom channel keeps an entry.
        val customChannelsRemain = keptDefsResult.any { def -> def.entries.isNotEmpty() }
        val aggregate = playlists.firstOrNull {
            it.id == SeriesChannels.AGGREGATE_ID && SeriesChannels.entryIds(it).any { id -> id in ids }
        }
        if (aggregate != null) {
            val removed = SeriesChannels.entryIds(aggregate).filter { it in ids }
            removed.forEach { sid ->
                val key = SeriesChannels.playlistIdFor(sid)
                seriesScheduleFile(key).delete()
                synchronized(seriesSchedules) { seriesSchedules.remove(key) }
            }
            val remaining = SeriesChannels.withoutEntries(aggregate.seriesEntries, ids)
            if (remaining == "[]" && !customChannelsRemain) {
                removePlaylist(aggregate.id)
            } else {
                prefs.updatePlaylists { list ->
                    list.map { if (it.id == aggregate.id) it.copy(seriesEntries = remaining) else it }
                }
                scope.launch {
                    refreshAggregateOnly()
                }
            }
            removedAny = true
        }
        if (customRemoved) {
            if (removedChannelIds.isNotEmpty()) prefs.noteRemovedCustomChannels(removedChannelIds, profileId)
            prefs.noteCustomChannelsChanged()
            if (activeProfileId() == profileId) {
                val current = prefs.currentPlaylists()
                val agg = current.firstOrNull { it.id == SeriesChannels.AGGREGATE_ID }
                if (keptDefsResult.isEmpty() && agg != null && agg.seriesId.isBlank() &&
                    SeriesChannels.entryIds(agg).isEmpty()
                ) removePlaylist(agg.id)
                else scope.launch { refreshAggregateOnly() }
            }
        }
        return removedAny
    }

    // ------------------------------------------------------------ custom 24/7 channels

    /** Build-your-own 24/7 channels for the active profile (see CustomChannels). */
    internal fun customChannels(): List<CustomChannelDef> =
        CustomChannels.load(context.filesDir, activeProfileId())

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
            anchorMs = System.currentTimeMillis(),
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
        saveCustomChannel(def.copy(entries = clean, anchorMs = System.currentTimeMillis()))
        return true
    }

    /** Adds entries to a custom channel (deduplicated), restarting its loop from now. */
    suspend fun addEntriesToCustomChannel(channelId: String, entries: List<CustomChannelEntry>): Boolean {
        val def = customChannel(channelId) ?: return false
        val merged = (def.entries + entries).distinctBy { it.key() }
            .filter { it.durationMs > 0L && it.videoId.isNotBlank() && it.parentId.isNotBlank() }
        if (merged.size == def.entries.size) return true
        saveCustomChannel(def.copy(entries = merged, anchorMs = System.currentTimeMillis()))
        return true
    }

    /** Takes a custom channel back out of Live TV (its definition and schedule file go too). */
    suspend fun removeCustomChannel(channelId: String): Boolean {
        val profileId = activeProfileId()
        val epoch = prefs.accountEpoch
        var remainingCount = 0
        val saved = prefs.withAccountFiles(epoch) {
            withContext(Dispatchers.IO) {
                val defs = CustomChannels.load(context.filesDir, profileId)
                if (defs.none { it.id == channelId }) return@withContext false
                remainingCount = defs.size - 1
                CustomChannels.save(context.filesDir, profileId, defs.filterNot { it.id == channelId })
                seriesScheduleFile(SeriesChannels.playlistIdFor(channelId)).delete()
                synchronized(seriesSchedules) { seriesSchedules.remove(SeriesChannels.playlistIdFor(channelId)) }
                true
            }
        }
        if (saved != true || prefs.accountEpoch != epoch) return false
        prefs.noteRemovedCustomChannels(setOf(channelId), profileId)
        prefs.noteCustomChannelsChanged()
        if (activeProfileId() != profileId) return true
        if (remainingCount <= 0) {
            // Nothing custom left: drop the aggregate playlist when it holds no series channels either.
            val playlists = prefs.currentPlaylists()
            val aggregate = playlists.firstOrNull { it.id == SeriesChannels.AGGREGATE_ID }
            if (aggregate != null && aggregate.seriesId.isBlank() && SeriesChannels.entryIds(aggregate).isEmpty()) {
                removePlaylist(aggregate.id)
                return true
            }
        }
        scope.launch {
            refreshAggregateOnly()
        }
        return true
    }

    /** Saves one definition (its JSON file and schedule file first), then refreshes the 24/7 playlist. */
    private suspend fun saveCustomChannel(def: CustomChannelDef) {
        val profileId = activeProfileId()
        val epoch = prefs.accountEpoch
        val saved = prefs.withAccountFiles(epoch) {
            withContext(Dispatchers.IO) {
                val defs = CustomChannels.load(context.filesDir, profileId)
                    .filterNot { it.id == def.id } + def
                CustomChannels.save(context.filesDir, profileId, defs)
                val key = SeriesChannels.playlistIdFor(def.id)
                SeriesChannels.writeSchedule(seriesScheduleFile(key), CustomChannels.scheduleFor(def))
                synchronized(seriesSchedules) { seriesSchedules.remove(key) }
            }
            true
        }
        if (saved == null || prefs.accountEpoch != epoch) return
        prefs.noteCustomChannelsChanged()
        // The channel rides in the one aggregate playlist, created here when a custom channel is
        // the first thing in it (its generated text comes from the definitions, see downloadSeriesList).
        // When it already exists, don't write the playlists at all: an unchanged save still wakes
        // every playlists collector (sync, sessions, guide matching) for no reason.
        if (activeProfileId() != profileId) return
        if (prefs.currentPlaylists().none { it.id == SeriesChannels.AGGREGATE_ID }) {
            prefs.updatePlaylists { list ->
                if (list.any { it.id == SeriesChannels.AGGREGATE_ID }) {
                    list
                } else {
                    list + PlaylistSource(
                        id = SeriesChannels.AGGREGATE_ID,
                        name = SeriesChannels.AGGREGATE_NAME,
                        url = "",
                        sourceType = PlaylistSource.SERIES_TYPE,
                        importVod = false, vodSwitchSet = true, useEmbeddedEpg = false
                    )
                }
            }
        }
        if (prefs.accountEpoch == epoch) scope.launch {
            refreshAggregateOnly()
        }
    }

    /** Drops the aggregate 24/7 playlist record once it has neither series channels nor custom channels. */
    private suspend fun pruneEmptyAggregatePlaylist(profileId: Int) {
        if (activeProfileId() != profileId) return
        val agg = prefs.currentPlaylists().firstOrNull { it.id == SeriesChannels.AGGREGATE_ID } ?: return
        if (agg.seriesId.isNotBlank() || SeriesChannels.entryIds(agg).isNotEmpty()) return
        if (CustomChannels.load(context.filesDir, profileId).isNotEmpty()) return
        if (activeProfileId() != profileId) return
        prefs.updatePlaylists { list -> list.filterNot { it.id == SeriesChannels.AGGREGATE_ID } }
        playlistFile(agg.id, profileId).delete()
        aggregateStampFile(profileId).delete()
    }

    /** Recreates the aggregate 24/7 playlist record when definitions exist without it (e.g. after a sync). */
    private suspend fun ensureAggregatePlaylist(profileId: Int) {
        if (activeProfileId() != profileId) return
        if (CustomChannels.load(context.filesDir, profileId).isEmpty()) return
        if (prefs.currentPlaylists().any { it.id == SeriesChannels.AGGREGATE_ID }) return
        prefs.updatePlaylists { list ->
            if (list.any { it.id == SeriesChannels.AGGREGATE_ID }) list
            else list + PlaylistSource(
                id = SeriesChannels.AGGREGATE_ID,
                name = SeriesChannels.AGGREGATE_NAME,
                url = "",
                sourceType = PlaylistSource.SERIES_TYPE,
                importVod = false, vodSwitchSet = true, useEmbeddedEpg = false
            )
        }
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
        // (see SeriesChannels.playlistIdFor), shared by legacy and aggregate channels alike.
        val scheduleKey = SeriesChannels.playlistIdFor(seriesId)
        SeriesChannels.writeSchedule(seriesScheduleFile(scheduleKey), schedule)
        LIVE_REPORT.add(
            "Series channel \"$name\" created: ${schedule.episodes.size} episodes, language=${schedule.language.ifBlank { "unknown" }}"
        )
        // Every custom series channel lives in the one "Nuvio One 24/7" playlist.
        val entry = SeriesChannels.Entry(
            seriesId = seriesId,
            type = type.ifBlank { "series" },
            anchorMs = anchorMs,
            name = name.ifBlank { "Series channel" },
            poster = poster.orEmpty()
        )
        prefs.updatePlaylists { list ->
            val existing = list.firstOrNull { it.id == SeriesChannels.AGGREGATE_ID }
            if (existing == null) {
                list + PlaylistSource(
                    id = SeriesChannels.AGGREGATE_ID,
                    name = SeriesChannels.AGGREGATE_NAME,
                    url = "",
                    sourceType = PlaylistSource.SERIES_TYPE,
                    seriesEntries = SeriesChannels.withEntry("", entry),
                    importVod = false, vodSwitchSet = true, useEmbeddedEpg = false
                )
            } else {
                list.map {
                    if (it.id == SeriesChannels.AGGREGATE_ID) {
                        it.copy(seriesEntries = SeriesChannels.withEntry(it.seriesEntries, entry))
                    } else it
                }
            }
        }
        scope.launch {
            refreshAggregateOnly()
        }
        return true
    }

    /** One playlist downloaded again now (the guide's playlist heading menu). */
    fun updatePlaylistNow(playlistId: String) {
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(playlistId)) }
    }

    /**
     * Guide matching by channel name for an add-on list switched on or off (its channels have no
     * guide ids, so names are all there is to go on). The guide is matched again.
     */
    suspend fun setGuideNameMatch(playlistId: String, on: Boolean) {
        prefs.updatePlaylists { list -> list.map { if (it.id == playlistId) it.copy(guideNameMatch = on) else it } }
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false)
        }
    }

    suspend fun addXtream(
        name: String,
        server: String,
        username: String,
        password: String,
        /** Only when asked for: most people want the channels, and without the rest they are there sooner. */
        importVod: Boolean = false,
        importLive: Boolean = true,
        epgUrl: String = ""
    ): String {
        val id = UUID.randomUUID().toString()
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
        val guideId = addGuideForNewPlaylist(id, name.ifBlank { "Xtream" }, epgUrl)
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOfNotNull(id, guideId)) }
        return id
    }

    suspend fun addStalker(name: String, config: com.nuvio.stalker.StalkerConfig, importVod: Boolean = false, importLive: Boolean = true, useEmbeddedEpg: Boolean = true, epgUrl: String = ""): String {
        val id = UUID.randomUUID().toString()
        prefs.updatePlaylists { it + PlaylistSource(id, name.ifBlank { "Stalker portal" }, "",
            sourceType = "stalker", stalkerConfig = config, importVod = importVod, importLive = importLive, useEmbeddedEpg = useEmbeddedEpg) }
        val guideId = addGuideForNewPlaylist(id, name.ifBlank { "Stalker portal" }, epgUrl)
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOfNotNull(id, guideId)) }
        return id
    }

    suspend fun updatePlaylist(input: PlaylistSource) {
        val source = if (input.isXtream) {
            val fromLink = PlaylistSource.credentialsFromLink(input.xtreamServer)
            input.copy(
                xtreamServer = PlaylistSource.cleanXtreamServer(input.xtreamServer),
                xtreamUsername = input.xtreamUsername.trim().ifBlank { fromLink?.first.orEmpty() },
                xtreamPassword = input.xtreamPassword.trim().ifBlank { fromLink?.second.orEmpty() }
            )
        } else input
        val saved = prefs.currentPlaylists().firstOrNull { it.id == source.id }
        // A series channel has no link or login to edit (the settings editor would show blanks):
        // only its name can change, everything else stays as it was made.
        if (saved != null && saved.isSeries) {
            var after: PlaylistSource? = null
            prefs.updatePlaylists { list ->
                list.map {
                    if (it.id == source.id && it.isSeries) {
                        it.copy(name = source.name.ifBlank { it.name }).also { changed -> after = changed }
                    } else it
                }
            }
            val result = after ?: return
            if (!result.liveEnabled) dropPlaylistNow(saved.id)
            scope.launch { rebuild() }
            return
        }
        // Edits other than a toggle keep the stored on/off value and its timestamp: a stale edit
        // dialog must not overwrite a newer switch made elsewhere or while it was open.
        val preserved = if (saved != null) source.copy(enabled = saved.enabled, enabledAt = saved.enabledAt) else source
        // Only the name changed: nothing to download again (an add-on list was asked for again
        // and could fail with "no longer offers" while its channels were fine).
        if (saved != null && saved.name != preserved.name && sameSetup(saved, preserved)) {
            renamePlaylist(source.id, preserved.name)
            return
        }
        val wasLive = saved?.liveEnabled == true
        var after: PlaylistSource? = null
        prefs.updatePlaylists { list ->
            list.map { item ->
                if (item.id != preserved.id) item
                else if (item.isSeries) item.copy(name = preserved.name.ifBlank { item.name }).also { after = it }
                else preserved.copy(enabled = item.enabled, enabledAt = item.enabledAt).also { after = it }
            }
        }
        val stored = after ?: run {
            // Series rows handled above; unknown ids are ignored as before.
            return
        }
        stalker.invalidate(stored.id)
        if (!stored.liveEnabled) {
            // TV channels switched off (or never on, for an On Demand-only login): take them out
            // of the guide straight away and leave Live TV alone. Nothing to download for the
            // guide, so no "Loading Live TV" bubble; On Demand imports on its own.
            dropPlaylistNow(stored.id)
            if (wasLive) scope.launch { rebuild() }
            return
        }
        scope.launch {
            rebuild()
            refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(stored.id))
        }
    }

    /**
     * A playlist's name changed (Settings › Edit, or holding OK on its heading in the guide).
     * The channel list is made again from the saved playlist so the new name shows everywhere;
     * nothing is downloaded.
     */
    suspend fun renamePlaylist(id: String, name: String) {
        val clean = name.trim()
        if (clean.isBlank()) return
        var changed = false
        prefs.updatePlaylists { list ->
            list.map { if (it.id == id && it.name != clean) { changed = true; it.copy(name = clean) } else it }
        }
        if (changed) scope.launch { rebuild() }
    }

    /** The same playlist apart from its name and what the app notes about it after each update. */
    private fun sameSetup(a: PlaylistSource, b: PlaylistSource): Boolean {
        fun PlaylistSource.setup() = copy(name = "", lastUpdatedMs = 0L, lastError = null, channelCount = 0,
            fallbackUserAgent = "", serverTimezone = "")
        return a.setup() == b.setup()
    }

    suspend fun removePlaylist(id: String) {
        prefs.updatePlaylists { list -> list.filterNot { it.id == id } }
        stalker.invalidate(id)
        playlistFile(id).delete()
        groupOrderFile(id).delete()
        addonGuideFile(id).delete()
        seriesScheduleFile(id).delete()
        synchronized(seriesSchedules) { seriesSchedules.remove(id) }
        embeddedEpgUrls.remove(id)
        dropPlaylistNow(id)
        // Its hidden groups, favorites, custom groups' channels, reminders and so on go with it,
        // unless the same playlist is still used by another profile.
        runCatching {
            val n = prefs.forgetDeletedPlaylists(prefs.allProfilePlaylists().mapTo(HashSet()) { it.id })
            if (n > 0) LIVE_REPORT.add("Playlist deleted: took out $n saved settings for its channels and groups")
        }.onFailure { Log.w(TAG, "Clean-up of deleted playlist failed", it) }
        scope.launch { rebuild() }
    }

    /**
     * Takes a deleted or turned-off playlist's channels out of the guide straight away, without
     * waiting for the full rebuild (which can be queued behind a long guide download).
     */
    private fun dropPlaylistNow(id: String) {
        builtSegments = builtSegments - id
        val before = _channels.value
        val remaining = before.filterNot { it.sourceId == id }
        if (remaining.size == before.size) return
        val keys = remaining.mapTo(HashSet()) { it.key }
        val removed = before.asSequence().map { it.key }.filter { it !in keys }.toList()
        clearRecentGuideDemand()
        _channels.value = remaining
        _programs.value = _programs.value.filterKeys { it in keys }
        seriesChannelIndex = null
        scope.launch {
            rangeMutex.withLock {
                guideNowNext.removeAll(removed)
                guideNowNext.retainKeys(keys)
                guideRangeCache.removeAll(removed)
                fullRangeChannels.removeAll(removed)
                publishGuideBase(guideNowNext.programs())
            }
        }
    }

    suspend fun setPlaylistEnabled(id: String, enabled: Boolean) {
        // When it changed travels with it: the most recent on/off change wins across devices.
        // Stamp under the mutation lock, after any prior change to the same row.
        val profileId = activeProfileId()
        var changed = false
        val after = prefs.updatePlaylistsFor(
            profileId = profileId,
            clearRemovedAfter = { list ->
                if (enabled && list.any { it.id == id }) setOf(id) else emptySet()
            }
        ) { list ->
            list.map {
                if (it.id == id && it.enabled != enabled) {
                    changed = true
                    it.copy(enabled = enabled, enabledAt = nextPlaylistEnabledAt(it.enabledAt))
                } else it
            }
        }
        if (activeProfileId() != profileId) return
        if (!enabled && after.any { it.id == id }) dropPlaylistNow(id)
        // Rebuild from the cached files first (turning a playlist on or off downloads nothing,
        // so the refresh alone wouldn't rebuild the channel list), then fetch anything missing.
        if (changed) {
            scope.launch {
                rebuild()
                refreshInternal(forcePlaylists = false, forceEpg = false)
            }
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

    suspend fun addEpg(name: String, url: String, userAgent: String = ""): String {
        val id = UUID.randomUUID().toString()
        prefs.updateEpgSources { it + EpgSource(id = id, name = name.ifBlank { "EPG" }, url = url.trim(), userAgent = userAgent.trim()) }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(id)) }
        return id
    }

    suspend fun updateEpg(source: EpgSource) {
        prefs.updateEpgSources { list ->
            list.map { old ->
                if (old.id != source.id) old
                // A new link or user agent: the remembered fallback is worked out again.
                else if (old.url.trim() != source.url.trim() || old.userAgent.trim() != source.userAgent.trim())
                    source.copy(url = source.url.trim(), userAgent = source.userAgent.trim(), fallbackUserAgent = "")
                else source
            }
        }
        scope.launch { refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(source.id)) }
    }

    suspend fun removeEpg(id: String) {
        prefs.updateEpgSources { list -> list.filterNot { it.id == id } }
        epgFile(id).delete()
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

    internal fun stationCacheFile() = com.nuvio.tv.livetv.ui.GuideStationCache.fileIn(context.cacheDir)

    private suspend fun loadFromCache(requestedAt: Long) {
        val entered = System.nanoTime()
        if (_epgLogos.value.isEmpty()) _epgLogos.value = withContext(Dispatchers.IO) { readEpgLogos() }
        val logosDone = System.nanoTime()
        mutex.withLock {
            val acquired = System.nanoTime()
            LIVE_REPORT.add("Startup channel phases: dispatchMs=" + (entered - requestedAt) / 1_000_000 +
                " logosMs=" + (logosDone - entered) / 1_000_000 + " lockMs=" + (acquired - logosDone) / 1_000_000)
            rebuildLocked(requestedAt)
        }
    }

    // ---------------------------------------------------------------- logos from the guide

    private val epgLogosFile get() = File(baseDir, "epg_logos.json")
    private val _epgLogos = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Channel key -> the logo its matched guide channel has (playlists can prefer these). */
    val epgLogos: StateFlow<Map<String, String>> = _epgLogos.asStateFlow()

    private fun readEpgLogos(): Map<String, String> = runCatching {
        val f = epgLogosFile
        if (!f.exists()) return@runCatching emptyMap<String, String>()
        val out = HashMap<String, String>()
        android.util.JsonReader(f.bufferedReader()).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                if (reader.peek() == android.util.JsonToken.STRING) {
                    reader.nextString().takeIf { it.isNotBlank() }?.let { out[key] = it }
                } else reader.skipValue()
            }
            reader.endObject()
        }
        out
    }.getOrDefault(emptyMap())

    // ---- The guides' channel lists (Assign EPG and the logo picker), only while one of them is open.
    /** A picker that shows the lists is open: only then are they kept in memory. */
    @Volatile private var listsWanted = false

    /** Stops reading a guide once its channel list has been read (the programmes aren't needed). */
    private class ChannelListRead(val channels: Map<String, XmltvChannel>) : RuntimeException()

    /** Short label shown under each guide channel in the picker, e.g. "github.com". */
    private fun guideLabel(t: EpgTarget): String =
        runCatching { java.net.URI(t.url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: t.name

    /** Just a guide file's channel list (the short part at the top of the file), for a guide not stored yet. */
    private fun readChannelList(t: EpgTarget): List<EpgChannelEntry> {
        val channels: Map<String, XmltvChannel> = try {
            openMaybeGzip(epgFile(t.fileId)).use { input ->
                XmltvParser.parse(input, 0L, 0L) { xc -> throw ChannelListRead(LinkedHashMap(xc)) }
            }
            emptyMap()
        } catch (e: ChannelListRead) {
            e.channels
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the channel list of ${t.name}", e)
            emptyMap()
        }
        return channels.values.map { EpgChannelEntry(it.id, it.displayNames, it.icon) }
    }

    /**
     * The guides' channel lists, as the last guide update left them: from the stored guide (each
     * file's own list), or for a guide not stored yet, read from the top of its file. Marked with
     * the guide channels already feeding a playlist channel (matched or assigned).
     */
    private suspend fun sourceListsFromDb(targets: List<EpgTarget>): List<EpgSourceChannels> {
        // Hand-picked guides of channels that are shown, as a guide update counts them.
        val hidden = prefs.currentHiddenEverywhere()
        val shown = _channels.value.filter { !hidden.hides(it.key, it.groupId, it.group) }.mapTo(HashSet()) { it.key }
        val overrides = prefs.userState.first().epgOverrides.filterKeys { it in shown }
        val used = HashMap<String, MutableSet<String>>()
        (_autoMatches.value.values + overrides.values).forEach { used.getOrPut(it.sourceId) { HashSet() } += it.xmltvId }
        val lists = ArrayList<EpgSourceChannels>()
        var fromFiles = 0
        for (t in targets) {
            if (!epgFile(t.fileId).exists()) continue
            val stored = runCatching { guideDb.sourceChannels(t.fileId) }.getOrNull().orEmpty()
            val entries = if (stored.isNotEmpty() || runCatching { guideDb.sourceState(t.fileId) }.getOrNull() != null) {
                stored.map { (id, names, icon) -> EpgChannelEntry(id, names, icon) }
            } else {
                fromFiles++
                readChannelList(t)
            }
            lists += EpgSourceChannels(t.fileId, t.name, guideLabel(t), entries.sortedBy { it.displayName.lowercase() }, used[t.fileId].orEmpty(), guideUsers[t.fileId])
        }
        if (fromFiles > 0) LIVE_REPORT.add("Assign EPG lists: $fromFiles guide(s) not stored yet, their channel lists read from the files")
        return lists
    }

    private val _epgListsLoading = MutableStateFlow(false)
    /** Assign EPG's channel lists are being read (see [ensureSourceLists]). */
    val epgListsLoading: StateFlow<Boolean> = _epgListsLoading.asStateFlow()

    /**
     * Assign EPG or the logo picker opened: the guides' channel lists, from the stored guide.
     * Kept in memory until [releaseSourceLists] (both pickers closed).
     */
    fun ensureSourceLists() {
        listsWanted = true
        if (_epgSources.value.isNotEmpty() || _epgListsLoading.value) return
        _epgListsLoading.value = true
        scope.launch(Dispatchers.IO) {
            try {
                val lists = sourceListsFromDb(collectEpgTargets())
                // Only if still wanted, and nothing filled them in the meantime (a guide update wins).
                if (listsWanted && _epgSources.value.isEmpty()) _epgSources.value = lists
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't get the guides' channel lists", e)
            } finally {
                _epgListsLoading.value = false
            }
        }
    }

    /** Both pickers closed: the lists aren't kept in memory (they're read again next time, in a moment). */
    fun releaseSourceLists() {
        listsWanted = false
        _epgSources.value = emptyList()
    }

    private fun saveEpgLogos(map: Map<String, String>) {
        runCatching {
            baseDir.mkdirs()
            val tmp = File.createTempFile("logos-", ".tmp", baseDir)
            try {
                android.util.JsonWriter(tmp.bufferedWriter()).use { out ->
                    out.beginObject()
                    map.forEach { (key, url) -> out.name(key).value(url) }
                    out.endObject()
                }
                check(tmp.renameTo(epgLogosFile))
            } finally { tmp.delete() }
        }
    }

    /** Catch-up time zone picked for one playlist ("" = Automatic): only replay links change, nothing reloads. */
    suspend fun setPlaylistCatchupZone(id: String, zone: String) {
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(catchupTimezone = zone) else it } }
    }

    /**
     * Catch-up format picked for one playlist ("" Automatic, "hls", "ts"). Also forgets what the
     * app had learned there, so the pick (or Automatic starting fresh) counts from the next replay.
     */
    suspend fun setPlaylistCatchupFormat(id: String, format: String) {
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(catchupFormat = format) else it } }
        prefs.forgetLearnedCatchupHls(id)
    }

    /** "Prefer HLS for Catch-Up" switched on: every playlist tries HLS again on its next replay. */
    suspend fun forgetLearnedCatchupHls() = prefs.forgetLearnedCatchupHls(null)

    /** "Prefer logos from playlist / EPG" for one playlist: only the logos change, nothing reloads. */
    suspend fun setPlaylistLogoSource(id: String, logoSource: String) {
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(logoSource = logoSource) else it } }
    }

    /** A playlist's built-in guide time shift: the guide is matched and stored again with it. */
    suspend fun setPlaylistGuideShift(id: String, minutes: Int) {
        val before = prefs.currentPlaylists().firstOrNull { it.id == id }?.guideShiftMinutes ?: return
        if (before == minutes) return
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(guideShiftMinutes = minutes) else it } }
        restoreShiftedGuide()
    }

    /** A playlist's catch-up time shift: only the next catch-up link changes, nothing reloads. */
    suspend fun setPlaylistCatchupShift(id: String, minutes: Int) {
        prefs.updatePlaylists { list -> list.map { if (it.id == id) it.copy(catchupShiftMinutes = minutes) else it } }
    }

    /** A guide source's time shift: the guide is matched and stored again with it. */
    suspend fun setEpgShift(id: String, minutes: Int) {
        val before = prefs.currentEpgSources().firstOrNull { it.id == id }?.shiftMinutes ?: return
        if (before == minutes) return
        prefs.updateEpgSources { list -> list.map { if (it.id == id) it.copy(shiftMinutes = minutes) else it } }
        restoreShiftedGuide()
    }

    private fun restoreShiftedGuide() {
        // Past listings from the Xtream API are fetched again (with the new shift) as you browse.
        archiveFetched.clear()
        rematchEpg()
    }

    private suspend fun rebuild() {
        mutex.withLock { rebuildLocked() }
    }

    /** "Hide stray entries" switched: the channel list is made again from the downloaded playlists. */
    fun rebuildChannelList() {
        scope.launch { rebuild() }
    }

    private suspend fun refreshInternal(
        forcePlaylists: Boolean,
        forceEpg: Boolean,
        forceIds: Set<String> = emptySet(),
        quiet: Boolean = false
    ): Unit {
        val automatic = !forcePlaylists && !forceEpg && forceIds.isEmpty()
        val profile = activeProfileId()
        val epoch = prefs.accountEpoch
        if (largeGuideWork() && fullPlaybackBusy()) {
            LIVE_REPORT.add("Live TV update waiting for playback to finish")
            awaitFullPlaybackIdle()
        }
        if (activeProfileId() != profile || prefs.accountEpoch != epoch) return
        if (!automatic) {
            // An update you asked for (Update now, a new playlist…) doesn't queue up behind an
            // automatic check that's waiting for Nuvio's player to close: that check stops
            // waiting and finishes now. (It could wait for hours, and "Update now" did nothing.)
            manualQueued.value = true
            if (mutex.isLocked) LIVE_REPORT.add("Update asked for: finishing the update already running first")
        }
        mutex.withLock {
            if (activeProfileId() != profile || prefs.accountEpoch != epoch) {
                if (!automatic) manualQueued.value = false
                return@withLock
            }
            refreshLocked(forcePlaylists, forceEpg, forceIds, automatic, quiet)
        }
    }

    /** When the last automatic check finished (see [refreshIfStale]). */
    private data class AutoCheck(val profile: Int, val epoch: Long, val at: Long)
    @Volatile private var lastAutoCheck: AutoCheck? = null

    /** An update you asked for is waiting: automatic checks stop waiting for Nuvio's player. */
    private val manualQueued = MutableStateFlow(false)

    private suspend fun refreshLocked(
        forcePlaylists: Boolean,
        forceEpg: Boolean,
        forceIds: Set<String>,
        automatic: Boolean,
        quiet: Boolean = false
    ) {
        if (!automatic) manualQueued.value = false
        val t0Update = System.currentTimeMillis()
        val checkProfile = activeProfileId()
        val checkEpoch = prefs.accountEpoch.toLong()
        LIVE_REPORT.add(if (automatic) "Update check started" else "Update started")
        // A scheduled check works without a pill; an update you asked for (or a new playlist) shows it.
        routineRun = automatic || quiet
        runCatching { sweepStrayTempFiles() }.onFailure { Log.w(TAG, "Temp file sweep failed", it) }
        try {
            refreshBody(forcePlaylists, forceEpg, forceIds, automatic)
            if (automatic) lastAutoCheck = AutoCheck(checkProfile, checkEpoch, System.currentTimeMillis())
        } finally {
            routineRun = false
            LIVE_REPORT.add("Update finished in ${(System.currentTimeMillis() - t0Update) / 1000} s")
        }
        runCatching { sweepLeftoverFiles() }.onFailure { Log.w(TAG, "Leftover file sweep failed", it) }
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
        val now = System.currentTimeMillis()
        val oldEnough = now - 14L * 24 * HOUR
        // Files are named by the id made file-safe (see fileNameForId), so the names kept are those.
        val guideIds = collectEpgTargets().mapTo(HashSet()) { fileNameForId(it.fileId) }
        prefs.currentEpgSources().forEach { guideIds += fileNameForId(it.id) }
        val playlistIds = prefs.allProfilePlaylists().mapTo(HashSet()) { fileNameForId(it.id) }
        // Each profile's aggregate 24/7 playlist file lives beside the others (same base id).
        for (id in 1..com.nuvio.tv.core.profile.ProfileManager.MAX_PROFILES) {
            playlistIds += "${fileNameForId(SeriesChannels.AGGREGATE_ID)}_p$id"
        }
        var freed = 0L
        var count = 0
        fun sweep(dir: File, idOf: (String) -> String, keep: Set<String>) {
            dir.listFiles()?.forEach { f ->
                if (!f.isFile || f.lastModified() > oldEnough) return@forEach
                if (idOf(f.name) in keep) return@forEach
                val size = f.length()
                if (f.delete()) { freed += size; count++ }
            }
        }
        sweep(epgDir, { it.substringBefore(".xml").substringBefore(".tmp") }, guideIds)
        // A playlist's ".m3u", and its ".groups" (Xtream group order), ".addonguide" (add-on list)
        // and ".series" (series channel schedule) beside it.
        sweep(playlistDir, { name ->
            val n = name.removeSuffix(".tmp")
            listOf(".m3u", ".groups", ".addonguide", ".series", ".defs").firstOrNull { n.contains(it) }?.let { n.substringBefore(it) } ?: n
        }, playlistIds)
        if (count > 0) LIVE_REPORT.add("Cleanup: deleted $count saved guide/playlist files no source uses (${freed / (1024 * 1024)} MB freed)")
    }

    /**
     * Half-written download files (".tmp") left by an update that was cut off when the app was
     * closed or the box lost power. A big guide's can be 100 MB or more, and on a box that is
     * nearly full that space is what the next update needs. Only ones untouched for an hour go,
     * so nothing being written right now is touched.
     */
    private fun sweepStrayTempFiles() {
        val cutoff = System.currentTimeMillis() - HOUR
        var freed = 0L
        var count = 0
        listOf(epgDir, playlistDir, baseDir).forEach { dir ->
            dir.listFiles()?.forEach { f ->
                if (!f.isFile || !f.name.endsWith(".tmp") || f.lastModified() > cutoff) return@forEach
                val size = f.length()
                if (f.delete()) { freed += size; count++ }
            }
        }
        if (count > 0) LIVE_REPORT.add("Cleanup: deleted $count unfinished download file(s) from an update that was cut off (${freed / (1024 * 1024)} MB freed)")
    }

    /**
     * Regenerates only the aggregate 24/7 playlist after a channel was added, edited or removed:
     * its file is local text, so no provider playlist is re-read and the stored guide is not
     * re-matched (24/7 listings come from schedules when read). Unchanged playlist segments are
     * reused by [buildChannels], so this is just the aggregate segment plus a save.
     */
    private suspend fun refreshAggregateOnly() {
        val epoch = prefs.accountEpoch
        mutex.withLock {
            if (prefs.accountEpoch != epoch) return@withLock
            val profileId = activeProfileId()
            val pl = prefs.currentPlaylists()
                .firstOrNull { it.id == SeriesChannels.AGGREGATE_ID && it.liveEnabled } ?: return@withLock
            // No loading status toggles and no per-playlist status: flipping loading would wake
            // the sports matcher and guide collectors, which then re-match everything. The
            // aggregate file is local text; guide listings for these channels are computed from
            // schedules when read, so the stored guide needs no rematch either.
            val file = playlistFile(pl.id, profileId)
            val wrote = prefs.withAccountFiles(epoch) {
                runCatching { downloadSeriesList(pl, file, profileId) }
                    .onFailure { error ->
                        Log.w(TAG, "24/7 playlist regeneration failed", error)
                        LIVE_REPORT.add("24/7 playlist \"${pl.name}\" could not be regenerated: ${error.message}")
                    }
                true
            } ?: return@withLock
            // Switched profile or signed out meanwhile: leave the new profile's list alone.
            if (activeProfileId() != profileId || prefs.accountEpoch != epoch) return@withLock
            buildChannels(fixedMessage = "", profileId = profileId)
            if (activeProfileId() != profileId || prefs.accountEpoch != epoch) return@withLock
            saveChannels(profileId)
        }
    }

    private val playlistRetries by lazy {
        context.getSharedPreferences("live_playlist_retries", Context.MODE_PRIVATE)
    }

    private fun retryKey(profile: Int, source: PlaylistSource): String {
        // No provider text in preferences. Editing the source bypasses the old cooldown.
        val identity = source.copy(name = "", lastUpdatedMs = 0L, lastError = null, channelCount = 0,
            fallbackUserAgent = "", serverTimezone = "")
        return "$profile/" + java.util.UUID.nameUUIDFromBytes(identity.toString().toByteArray())
    }

    private fun coolingDown(key: String, now: Long): Boolean {
        return PlaylistRetryPolicy.active(playlistRetries.getLong(key, 0L),
            playlistRetries.getInt("$key/min", 0), now)
    }

    private fun recordPlaylistResult(key: String, success: Boolean) {
        val minutes = playlistRetries.getInt("$key/min", 0).coerceIn(0, 60)
        if (success && minutes == 0) return
        val edit = playlistRetries.edit()
        if (success) edit.remove(key).remove("$key/min")
        else edit.putLong(key, System.currentTimeMillis()).putInt("$key/min", PlaylistRetryPolicy.nextMinutes(minutes))
        edit.apply()
    }

    /**
     * A provider in trouble sometimes answers with only part of its channels, and the rest was gone
     * here too, favorites included. So a list that suddenly lost more than a third is not taken over:
     * the one we have stays, until the short one has been the answer for a day ([trusted]: at once,
     * for an update asked for by hand).
     */
    private suspend fun guardAgainstLoss(pl: PlaylistSource, file: File, trusted: Boolean, download: suspend () -> Boolean): Boolean {
        val shortSince = "short/" + pl.id
        if (trusted || !file.exists()) {
            playlistRetries.edit().remove(shortSince).apply()
            return download()
        }
        val safe = File(file.parentFile, file.name + ".safe")
        try {
            file.copyTo(safe, overwrite = true)
            if (!download()) return false
            val before = liveEntries(safe)
            val now = liveEntries(file)
            val since = playlistRetries.getLong(shortSince, 0L)
            if (!PlaylistRetryPolicy.lostTooMuch(before, now) || since > 0 && System.currentTimeMillis() - since > 24 * HOUR) {
                if (since > 0) playlistRetries.edit().remove(shortSince).apply()
                return true
            }
            if (since == 0L) playlistRetries.edit().putLong(shortSince, System.currentTimeMillis()).apply()
            safe.copyTo(file, overwrite = true)
            // Without these the next check would hear "not changed" about the short list.
            File(file.parentFile, file.name + ".meta").delete()
            markChanged(file)
            error(statusText(R.string.playlist_kept_short_answer, now, before))
        } finally {
            safe.delete()
        }
    }

    /** Live channels in a saved playlist file, without the movies and episodes some lists carry. */
    private fun liveEntries(file: File): Int = runCatching {
        openMaybeGzip(file).bufferedReader().useLines { lines ->
            lines.count { it.isNotBlank() && !it.startsWith("#") && PlaylistLinks.classify(it.trim()) != PlaylistLinks.Kind.VOD }
        }
    }.getOrDefault(0)

    private suspend fun refreshBody(
        forcePlaylists: Boolean,
        forceEpg: Boolean,
        forceIds: Set<String>,
        automatic: Boolean
    ) {
        val profileId = activeProfileId()
        val epoch = prefs.accountEpoch
        fun stale() = prefs.accountEpoch != epoch || activeProfileId() != profileId
        val settings = prefs.currentSettings()
        val now = System.currentTimeMillis()
        val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
        var changed = false
        // Playlists downloaded for the first time (just added): the channel list is still read
        // from every saved playlist, but the message only names these.
        val newlyAdded = ArrayList<String>()
        // Automatic checks wait while a movie or episode is playing in Nuvio's player (unless
        // an update you asked for is waiting behind this one).
        suspend fun outOfTheWay() {
            if (!automatic || manualQueued.value) return
            if (_channels.value.isNotEmpty()) {
                BackgroundWork.awaitLiveTune(manualQueued)
                BackgroundWork.awaitRemoteIdle(manualQueued)
            }
            val holdFullscreen = largeGuideWork()
            if (manualQueued.value || (!BackgroundWork.nuvioPlaying.value && !BackgroundWork.liveHold.value &&
                    !(holdFullscreen && com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.value))) return
            LIVE_REPORT.add("Update check waiting while a channel is playing full screen or Nuvio's player is open")
            combine(
                BackgroundWork.nuvioPlaying,
                BackgroundWork.liveHold,
                com.nuvio.tv.livetv.ui.LiveTvFullscreen.active,
                manualQueued
            ) { playing, hold, fullscreen, manual ->
                manual || (!playing && !hold && !(holdFullscreen && fullscreen))
            }.first { it }
        }

        outOfTheWay()
        for (pl in playlists) {
            if (stale()) return
            val file = playlistFile(pl.id, profileId)
            val stale = !file.exists() ||
                now - file.lastModified() > settings.playlistRefreshHours.coerceAtLeast(1) * HOUR
            if (forcePlaylists || stale || pl.id in forceIds) {
                val retry = if (!pl.isSeries) retryKey(profileId, pl) else null
                if (automatic && retry != null && file.length() > 0L && coolingDown(retry, now)) {
                    LIVE_REPORT.add("Automatic playlist retry deferred, keeping cached channels")
                    continue
                }
                // Nuvio-created 24/7 series playlists are generated on this device (schedules saved at
                // creation) and managed under Custom 24/7 settings, not the playlist
                // updates: regenerating them here fetches episode lists one by one
                // (30s each when schedules are missing) and looks stuck endlessly.
                // Only creating/removing a series channel (forced by id) or first
                // generation (no file yet) runs. They are local text, not provider
                // playlists, so don't show them in the playlist loading status either.
                if (pl.isSeries && file.exists() && pl.id !in forceIds) {
                    LIVE_REPORT.add("Playlist \"${pl.name}\": 24/7 series kept as-is on update")
                    continue
                }
                if (pl.isSeries) {
                    LIVE_REPORT.add("Updating local 24/7 channels \"${pl.name}\"")
                } else {
                    LIVE_REPORT.add("Checking playlist \"${pl.name}\" for updates")
                    setStatus(loading = true, message = statusText(R.string.iptv_repository_status_updating_playlist, pl.name))
                }
                val before = if (file.exists()) file.length() to file.lastModified() else null
                val result = runCatching {
                    guardAgainstLoss(pl, file, trusted = pl.isSeries || forcePlaylists || pl.id in forceIds) {
                    if (pl.hasCatalog || pl.isAddon || pl.isSeries) {
                        val old = if (file.exists()) File(file.parentFile, file.name + ".prev").also { file.copyTo(it, overwrite = true) } else null
                        when {
                            pl.isSeries -> downloadSeriesList(pl, file, profileId)
                            pl.isAddon -> downloadAddonList(pl, file)
                            pl.isStalker -> downloadStalker(pl, file)
                            else -> downloadXtream(pl, file)
                        }
                        // Xtream lists are rebuilt each time: unchanged if identical to before.
                        val unchanged = old != null && sameDecoded(old, file)
                        old?.delete()
                        if (file.exists() && !unchanged) markChanged(file)
                        LIVE_REPORT.add(if (unchanged) "Playlist \"${pl.name}\": no changes" else "Playlist \"${pl.name}\": new content")
                        file.exists() && !unchanged
                    } else downloadM3u(pl, file, full = forcePlaylists || pl.id in forceIds)
                    }
                }
                result.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                if (stale()) return
                if (retry != null) recordPlaylistResult(retry, result.isSuccess)
                // M3U links from Xtream providers (get.php with a login): the account's details.
                if (!pl.hasCatalog && !pl.isAddon && !pl.isSeries) refreshM3uAccount(pl)
                val err = result.exceptionOrNull()?.let { e ->
                    if (pl.isStalker) com.nuvio.tv.livetv.stalker.StalkerGateway.safeUpdateError(e) else when (e) {
                        is java.net.UnknownHostException -> "Couldn't find the provider's server (${e.message?.substringAfter("\"")?.substringBefore("\"") ?: "address"}). Check the address, your internet, or try again later."
                        is java.net.SocketTimeoutException -> "The provider took too long to answer (timeout). It may be busy; try again later."
                        else -> e.message ?: e.javaClass.simpleName
                    }
                }
                if (stale()) return
                prefs.updatePlaylists { list ->
                    list.map {
                        if (it.id == pl.id) it.copy(lastUpdatedMs = if (err == null) now else it.lastUpdatedMs, lastError = err) else it
                    }
                }
                if (err != null) {
                    LiveTvNotice.show(statusText(R.string.iptv_repository_status_playlist_update_failed, pl.name, if (pl.isStalker || pl.isAddon) err else result.exceptionOrNull()?.let { playlistNoticeError(it) }.orEmpty()))
                    Log.w(TAG, "Playlist ${pl.name} failed: $err")
                    LIVE_REPORT.add("Playlist \"${pl.name}\" failed: $err" + if (pl.isXtream) " (Xtream login: server ${if (pl.xtreamServer.isBlank()) "missing" else "set"}, user ${if (pl.xtreamUsername.isBlank()) "missing" else "set"}, password ${if (pl.xtreamPassword.isBlank()) "missing" else "set"})" else "")
                }
                if (!pl.isSeries && before == null && file.exists()) newlyAdded += pl.name
                if (result.getOrNull() == true || (before == null && file.exists())) changed = true
            } else if (!pl.hasCatalog && !pl.isAddon && !pl.isSeries && pl.m3uLogin == null && !pl.vodInPlaylist && file.exists() && linkLoginChecked.add(pl.id)) {
                // Playlists saved before movies, series and logins were read from their links:
                // looked at once per start, so On Demand doesn't wait for the next playlist update.
                refreshM3uAccount(pl)
            }
        }

        // Build channels first so EPG matching knows which channels exist.
        if (stale()) return
        if (changed || _channels.value.isEmpty()) {
            outOfTheWay()
            setStatus(loading = true, message = addingMessage(newlyAdded) ?: statusText(R.string.iptv_repository_status_reading_channels))
            buildChannels(addingMessage(newlyAdded), profileId = profileId)
            if (stale()) return
            saveChannels(profileId) // so the next start uses it straight away
        }

        val epgTargets = collectEpgTargets()
        // Files saved by earlier versions, unzipped: zipped once (see download()).
        (epgTargets.map { epgFile(it.fileId) } + playlists.map { playlistFile(it.id, profileId) }).forEach { zipInPlace(it) }
        for (target in epgTargets) {
            if (stale()) return
            outOfTheWay()
            val file = epgFile(target.fileId)
            val stale = !file.exists() ||
                now - file.lastModified() > settings.epgRefreshHours.coerceAtLeast(1) * HOUR
            // A playlist saved again (its login, user agent…): its own guide is downloaded again too.
            val forcedHere = target.sourceId in forceIds || target.playlistId in forceIds
            // A fill-in country guide checks the database's index on every refresh (a small file); its
            // data is only downloaded when the index shows it changed.
            if (forceEpg || stale || forcedHere || guideHoles || target.fallbackCountry != null || (target.sourceId == null && changed && !file.exists())) {
                setStatus(loading = true, message = statusText(R.string.iptv_repository_status_downloading_guide, target.name))
                LIVE_REPORT.add("Downloading guide \"${target.name}\" (user agent: ${target.userAgent.ifBlank { "app default" }})")
                val result = runCatching {
                    if (target.url.startsWith("stalker:")) {
                        val source = playlists.firstOrNull { it.id == target.playlistId }
                            ?: throw com.nuvio.stalker.StalkerException(com.nuvio.stalker.StalkerError.STALE_SESSION)
                        downloadStalkerGuide(source, file, settings)
                    } else if (target.url.startsWith("addon:")) {
                        val source = playlists.firstOrNull { it.id == target.playlistId }
                            ?: throw AddonChannels.AddonLinkException("This add-on list was removed.")
                        downloadAddonGuide(source, file, settings)
                    } else downloadGuide(
                        target, file,
                        // Also whole when the guide has gone stale: a provider that keeps answering
                        // "not changed" to the short check left channels without listings overnight.
                        full = forceEpg || forcedHere || stale || guideHoles
                    )
                }
                if (result.getOrNull() == true) changed = true
                val isStalkerGuide = target.url.startsWith("stalker:")
                val isAddonGuide = target.url.startsWith("addon:")
                val err = result.exceptionOrNull()?.let {
                    if (isStalkerGuide) com.nuvio.tv.livetv.stalker.StalkerGateway.safeUpdateError(it) else it.message ?: it.javaClass.simpleName
                }
                if (stale()) return
                if (target.sourceId != null) {
                    prefs.updateEpgSources { list ->
                        list.map { if (it.id == target.sourceId) it.copy(lastUpdatedMs = if (err == null) now else it.lastUpdatedMs, lastError = err) else it }
                    }
                }
                if (err != null) {
                    LiveTvNotice.show(statusText(R.string.iptv_repository_status_guide_update_failed, target.name, if (isStalkerGuide || isAddonGuide) err else result.exceptionOrNull()?.let { plainDownloadError(it) }.orEmpty()))
                    Log.w(TAG, "EPG ${target.name} failed: $err")
                    LIVE_REPORT.add("Guide \"${target.name}\" failed: $err")
                }
            }
        }

        // A guide kept in the database fills in in the background (empty for a moment), so an
        // empty list then doesn't mean there's no guide: only re-match if something changed.
        // "Update guide now" always matches the guides again, even when the files came back
        // unchanged: a guide matched wrong or stored empty was otherwise kept until a file
        // changed, so pressing Update did nothing for it.
        if (stale()) return
        if (changed || forceEpg || guideHoles || (_programs.value.isEmpty() && (!guideInDb || storedGuideEmpty))) {
            storedGuideEmpty = false
            guideHoles = false
            outOfTheWay()
            setStatus(loading = true, message = statusText(R.string.iptv_repository_status_matching_data))
            // An update you asked for by hand reads every guide file again, whatever is stored.
            buildPrograms(settings, epgTargets, forceRead = forceEpg)
        }
        _status.value = LiveTvStatus(loading = false, loadedOnce = true)
    }

    private suspend fun rebuildLocked(requestedAt: Long? = null) {
        // Reading the saved channels and guide takes a second or two and changes nothing, so no
        // "Loading channels…" bubble for it (people took it for a full reload every time). The
        // bubble only shows if the playlists really have to be read again.
        setStatus(loading = true, message = null, quiet = true)
        val profileId = activeProfileId()
        ensureAggregatePlaylist(profileId)
        pruneEmptyAggregatePlaylist(profileId)
        refreshAggregateIfDefinitionsChanged(profileId)
        // The channel list as it was last read, when no playlist has changed since: Live TV
        // (Favorites included) appears straight away instead of re-reading every playlist file.
        var t0 = System.currentTimeMillis()
        // Give the first playable lineup priority on constrained devices. Keep the
        // parallel read for other devices and for updates to an already visible list.
        val channelsFirst = requestedAt != null && memoryLimits().lowHeap && _channels.value.isEmpty()
        val guidePreRead = scope.async(Dispatchers.IO, start = if (channelsFirst)
            kotlinx.coroutines.CoroutineStart.LAZY else kotlinx.coroutines.CoroutineStart.DEFAULT) {
            preReadGuide(profileId)
        }
        try {
        val readAt = System.nanoTime()
        val savedUsed = loadSavedChannels(profileId)
        val publishedAt = System.nanoTime()
        if (savedUsed || _channels.value.isNotEmpty()) guidePreRead.start()
        if (requestedAt != null) {
            val elapsed = (publishedAt - requestedAt) / 1_000_000L
            LIVE_REPORT.add("Startup channel phases: requestToReadMs=" + (readAt - requestedAt) / 1_000_000 +
                " readToPublishMs=" + (publishedAt - readAt) / 1_000_000 + " channelsFirst=" + channelsFirst)
            LIVE_REPORT.add("Startup channel cache: ${_channels.value.size} channels after $elapsed ms from request, current=$savedUsed")
        }
        // The saved list was out of date but is on screen anyway (see loadSavedChannels).
        val shownOutdated = !savedUsed && _channels.value.isNotEmpty()
        // Channels are already there: bringing them and the guide up to date isn't announced.
        // (Only a first setup, with nothing to show yet, says what it's doing.)
        if (savedUsed || shownOutdated) routineRun = true
        var guideShown = false
        val pre = if (shownOutdated) guidePreRead.await() else null
        if (pre?.fingerprint != null) {
            // The stored guide too, as it was, while the changed playlists are read again.
            guideShown = showStoredGuide(pre, checkGaps = false, targets = emptyList())
            if (guideShown) LIVE_REPORT.add("Saved channels and stored guide shown while the channel list is brought up to date")
        }
        if (!savedUsed) {
            // No bubble here: buildChannels says so itself for each playlist it has to read.
            buildChannels(profileId = profileId)
            saveChannels(profileId)
            LIVE_REPORT.add("Channel list updated: ${_channels.value.size} in ${System.currentTimeMillis() - t0} ms")
        } else {
            LIVE_REPORT.add("Saved channel list used: ${_channels.value.size} channels in ${System.currentTimeMillis() - t0} ms")
            carryOverRenamedChannels(null, _channels.value)
        }
        val targets = collectEpgTargets()
        val settings = prefs.currentSettings()
        // The guide as it was last matched, if nothing it depends on has changed: the guide
        // fills in straight away instead of re-reading every guide file at each start.
        t0 = System.currentTimeMillis()
        if (!loadGuideFromDb(settings, targets, guidePreRead.await(), alreadyShown = guideShown)) {
            if (dropRemovedPlaylistsFromGuide(settings, targets)) {
                LIVE_REPORT.add("Guide kept: turned-off playlists' channels taken out in ${System.currentTimeMillis() - t0} ms")
            } else {
                buildPrograms(settings, targets)
                LIVE_REPORT.add("Guide re-read from guide files in ${System.currentTimeMillis() - t0} ms")
            }
        } else {
            LIVE_REPORT.add("Stored guide used: ${_programs.value.size} channels with listings in ${System.currentTimeMillis() - t0} ms")
        }
        } finally {
            guidePreRead.cancel()
            routineRun = false
        }
        _status.value = LiveTvStatus(loading = false, loadedOnce = true)
    }

    /** Which parts of a saved copy's fingerprint differ (for the start-up report). */
    private fun fingerprintDiff(old: String, new: String): String {
        val a = old.split('|', ',').toSet()
        val b = new.split('|', ',').toSet()
        val changed = (b - a).take(4).joinToString("; ") { it.take(60) }
        return if (changed.isBlank()) "format changed" else "changed: $changed"
    }

    // ---------------------------------------------------------------- saved channel list

    private fun LiveChannel.isLocalSeries() = !compactHttpLink && SeriesChannels.is24Ref(url)

    private suspend fun compactHidden(count: Int): HiddenEverywhere? =
        if (count >= LiveTvMemoryPolicy.LARGE_PLAYLIST_CHANNELS && memoryLimits().lowHeap)
            prefs.currentHiddenEverywhere() else null

    private fun savedChannelsFile(profileId: Int = activeProfileId()): File =
        File(baseDir, if (profileId <= 1) "channels_cache3.bin" else "channels_cache3_p$profileId.bin")

    /** Last custom-definitions stamp folded into this profile's aggregate 24/7 playlist file. */
    private fun aggregateStampFile(profileId: Int): File =
        File(playlistDir, "${fileNameForId(SeriesChannels.AGGREGATE_ID)}_p$profileId.defs")

    private fun customDefinitionsStamp(profileId: Int): String =
        CustomChannels.encode(CustomChannels.load(context.filesDir, profileId)).hashCode().toString()

    /**
     * Regenerates the active profile's aggregate 24/7 channel list when its saved custom
     * definitions changed (e.g. brought in by sync while this profile was inactive).
     */
    private suspend fun refreshAggregateIfDefinitionsChanged(profileId: Int) {
        if (activeProfileId() != profileId) return
        val pl = prefs.currentPlaylists()
            .firstOrNull { it.id == SeriesChannels.AGGREGATE_ID && it.liveEnabled } ?: return
        if (activeProfileId() != profileId) return
        val epoch = prefs.accountEpoch
        val file = playlistFile(pl.id, profileId)
        val stamp = customDefinitionsStamp(profileId)
        val saved = runCatching { aggregateStampFile(profileId).takeIf { it.exists() }?.readText() }.getOrNull()
        if (file.exists() && saved == stamp) return
        prefs.withAccountFiles(epoch) {
            runCatching { downloadSeriesList(pl, file, profileId) }
                .onFailure { error -> Log.w(TAG, "24/7 playlist regeneration failed", error) }
            true
        }
    }

    /** Everything the channel list is built from; a different value means it must be re-read. */
    private suspend fun channelsFingerprint(
        playlists: List<PlaylistSource>? = null,
        profileId: Int = activeProfileId(),
    ): String {
        val sb = StringBuilder().append(CHANNELS_CACHE_VERSION).append('|')
        val channelSettings = prefs.currentSettings()
        (playlists ?: prefs.currentPlaylists().filter { it.liveEnabled }).forEach { pl ->
            sb.append(playlistSegment(pl, profileId, channelSettings)).append(',')
        }
        return sb.toString()
    }

    /** One playlist's part of [channelsFingerprint]: the same value means its channels are unchanged. */
    private fun playlistSegment(pl: PlaylistSource, profileId: Int, channelSettings: LiveTvSettings): String {
        val f = playlistFile(pl.id, profileId)
        val sb = StringBuilder()
        sb.append(pl.id).append(':').append(pl.name.hashCode()).append(':').append(pl.effectiveUserAgent.hashCode())
            .append(':').append(f.length()).append(':').append(contentStamp(f))
        // M3U links: the chosen stream format changes the channel links (Auto adds nothing,
        // so lists saved before this setting existed stay valid).
        if (!pl.hasCatalog && pl.streamFormat != "auto") sb.append(":fmt=").append(pl.streamFormat)
        if (pl.isStalker) sb.append(":stalker=").append(pl.stalkerConfig?.let { com.nuvio.tv.livetv.stalker.StalkerGateway.configIdentity(it) } ?: "invalid")
        // Stray entries are left out unless that's switched off. Only "off" is added, so lists
        // saved before this setting existed stay valid (they're cleaned at the next update).
        if (!pl.isStalker && !channelSettings.hideStrayEntries) sb.append(":stray=off")
        // The catch-up cap changes each channel's effective catch-up days, so it is part of
        // what the saved list was read with (only when set, like the other optional parts).
        val catchupCap = channelSettings.catchupDaysCap
        if (catchupCap > 0) sb.append(":cucap=").append(catchupCap)
        // Playlist reading version: changing it makes each playlist read once more after an
        // update, so channels saved by an older version pick up what it couldn't read (the
        // newer Kodi DRM lines). The saved list still shows right away while that happens.
        if (!pl.isStalker) sb.append(":read=2")
        return sb.toString()
    }

    /**
     * Saved channel list, format 3: not zipped (unzipping cost more than reading a slightly
     * bigger file on TV boxes), and text that repeats across channels (playlist, group,
     * catch-up type) stored once and referred to by number. Faster to read, less memory.
     */
    private suspend fun loadSavedChannels(profileId: Int = activeProfileId()): Boolean = withContext(Dispatchers.IO) {
        if (activeProfileId() != profileId) return@withContext false
        runCatching { File(baseDir, "channels_cache.bin").delete() } // the old zipped format
        // Every profile has the same playlists: one that was not here yet starts with the list another one left.
        val file = savedChannelsFile(profileId).takeIf { it.exists() } ?: savedChannelsFile(1)
        if (!file.exists()) return@withContext false
        val livePlaylists = prefs.currentPlaylists().filter { it.liveEnabled }
        val expected = channelsFingerprint(livePlaylists, profileId)
        runCatching {
            val platformDecoder = com.nuvio.tv.BuildConfig.PLATFORM_CHANNEL_CACHE_DECODER
            ChannelCacheInput(file.inputStream()).use { cache ->
                val input = cache.reader(platformDecoder)
                val stored = input.nextUTF()
                // Out of date: only the playlists that changed are read again (see
                // [buildChannels]); the others' channels are taken from here as they are.
                val outdated = stored != expected
                if (outdated) {
                    LIVE_REPORT.add("Saved channel list out of date: ${fingerprintDiff(stored, expected)}")
                    if (stored.substringBefore('|').toIntOrNull() !in 8..CHANNELS_CACHE_VERSION) return@withContext false
                }
                val storedVersion = stored.substringBefore('|').toInt()
                val epg = HashMap<String, List<String>>()
                repeat(input.nextInt()) {
                    val id = input.nextUTF()
                    epg[id] = List(input.nextInt()) { input.nextUTF() }
                }
                val table = Array(input.nextInt()) { input.nextUTF() }
                fun shared(): String = table[input.nextInt()]
                fun opt(): String? = if (input.nextBoolean()) input.nextUTF() else null
                val count = input.nextInt()
                val links = ChannelLinkStorage(compactHidden(count), cache = cache)
                val textPool = ChannelTextPool()
                val decodeStart = System.nanoTime()
                val list = ArrayList<LiveChannel>(count)
                // Channels from a playlist that's turned off (a list saved while one was being
                // switched off): left out, and the saved copy is put right.
                val liveIds = livePlaylists.mapTo(HashSet()) { it.id }
                var strayFound = false
                repeat(count) {
                    val key = input.nextUTF()
                    val sourceId = shared()
                    val sourceName = shared()
                    val name = input.nextUTF()
                    val tvgId = opt()
                    val tvgName = opt()?.let { if (it == name) name else it }
                    val logo = opt()
                    val groupId = shared()
                    val group = shared()
                    val number = input.nextInt()
                    val autoNumber = input.nextBoolean()
                    val url = links.store(key, groupId, group, input.nextUTF())
                    val headerCount = input.nextInt()
                    val headers: Map<String, String> = if (headerCount == 0) emptyMap()
                    else HashMap<String, String>(headerCount * 2).apply { repeat(headerCount) { put(shared(), textPool.share(input.nextUTF())) } }
                    val catchup = if (input.nextBoolean()) CatchupInfo(shared(), opt(), input.nextInt(), input.nextDouble()) else null
                    val drm = if (input.nextBoolean()) {
                        val scheme = shared()
                        val license = input.nextUTF()
                        val lh = HashMap<String, String>().apply { repeat(input.nextInt()) { put(input.nextUTF(), input.nextUTF()) } }
                        com.nuvio.tv.livetv.model.DrmInfo(scheme, license, lh, opt())
                    } else null
                    val tvgShift = input.nextInt()
                    val stalkerRef = if (storedVersion >= 9) opt()?.let(com.nuvio.stalker.StalkerStreamRef::decode) else null
                    val guideLanguage = if (storedVersion >= 10) opt()?.let(textPool::share) else null
                    if (sourceId !in liveIds) strayFound = true
                    else list += LiveChannel(key, sourceId, sourceName, name, tvgId, tvgName, logo, groupId, group,
                        number, url, headers, catchup, drm, tvgShift, autoNumber, stalkerRef, guideLanguage = guideLanguage)
                }
                links.finish()
                LIVE_REPORT.add("Channel cache decode: count=" + count + " ms=" +
                    (System.nanoTime() - decodeStart) / 1_000_000 +
                    " reader=" + if (platformDecoder) "platform" else "custom")
                embeddedEpgUrls.clear()
                embeddedEpgUrls.putAll(epg.filterKeys { it in liveIds })
                if (activeProfileId() != profileId) return@withContext false
                val shown = fitting(list)
                if (outdated || strayFound) {
                    if (strayFound && !outdated) LIVE_REPORT.add("Saved channel list had channels from a turned-off playlist: taking them out")
                    // Kept for [buildChannels] (it reuses the playlists that haven't changed and
                    // lets go of this straight after), stream links included for renamed channels.
                    // Older rows are still displayed, but their cached playlist files need
                    // parsing once more to populate the newly stored metadata.
                    val savedSegments = if (storedVersion >= 10) segmentsOf(stored) else emptyMap()
                    reusable = Reusable(shown, savedSegments)
                    // Shown as it is in the meantime: the channels (and the stored guide) are on
                    // screen straight away while the playlists that changed are read again,
                    // instead of an empty Live TV until that's done. (An update cut short, for
                    // one, left the saved list out of date and every start looked like a reload.)
                    if (list.isNotEmpty()) {
                        loadGroupOrder()
                        _channels.value = shown
                        builtSegments = savedSegments
                    }
                    return@withContext false
                }
                loadGroupOrder()
                _channels.value = shown
                builtSegments = segmentsOf(stored)
                true
            }
        }.getOrElse {
            Log.w(TAG, "Saved channel list unreadable", it)
            reusable = null
            false
        }
    }

    /** Channels from the saved list kept for [buildChannels], with each playlist's fingerprint part. */
    private class Reusable(val channels: List<LiveChannel>, val segments: Map<String, String>)
    @Volatile private var reusable: Reusable? = null

    /** Each playlist's part of the fingerprint the current channel list was read with. */
    @Volatile private var builtSegments: Map<String, String> = emptyMap()

    /** Splits a fingerprint into each playlist's part, by playlist id. */
    private fun segmentsOf(fingerprint: String): Map<String, String> =
        fingerprint.substringAfter('|').split(',').filter { it.isNotBlank() }.associateBy { it.substringBefore(':') }

    private suspend fun saveChannels(profileId: Int = activeProfileId()) = withContext(BackgroundWork.cpu()) {
        // A profile switch while this list was being read: leave that profile's cache for the
        // reload that follows instead of writing this list under the wrong profile.
        if (activeProfileId() != profileId) return@withContext
        // Labelled with the playlists the list was actually read from, not the ones on now: a
        // playlist switched on or off while it was being read makes the next start read again.
        val target = savedChannelsFile(profileId)
        val fingerprint = CHANNELS_CACHE_VERSION.toString() + "|" + builtSegments.values.joinToString("") { "$it," }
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
            val tmp = File(baseDir, "channels_cache3_p$profileId.tmp")
            java.io.DataOutputStream(java.io.BufferedOutputStream(tmp.outputStream(), 256 * 1024)).use { out ->
                out.writeUTF(fingerprint)
                out.writeInt(embeddedEpgUrls.size)
                embeddedEpgUrls.forEach { (eid, urls) -> out.writeUTF(eid); out.writeInt(urls.size); urls.forEach { out.writeUTF(it) } }
                out.writeInt(index.size)
                index.keys.forEach { out.writeUTF(it) }
                out.writeInt(list.size)
                val groups = if (list.size >= 1_000) SavedChannelIndex.Builder() else null
                list.forEach { c ->
                    groups?.record(index.getValue(c.groupId), out.size())
                    writeSavedChannel(out, c, index)
                }
                groups?.write(out)
            }
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        }.onFailure { Log.w(TAG, "Couldn't save the channel list", it) }
    }

    // ---------------------------------------------------------------- saved guide

    /** Assign EPG needs the full guide-channel lists, which the saved guide skips. */
    @Volatile private var epgDetailsPending = false

    // ---------------------------------------------------------------- hidden channels

    /** The channels the stored guide left out (hidden in every profile), as last stored. */
    private val skippedFile get() = File(baseDir, "guide_skipped.txt")
    @Volatile private var guideSkipped: Set<String>? = null

    private fun saveSkipped(keys: Set<String>) {
        guideSkipped = keys
        runCatching {
            val tmp = File(baseDir, skippedFile.name + ".tmp")
            java.io.DataOutputStream(java.io.BufferedOutputStream(java.util.zip.GZIPOutputStream(tmp.outputStream()))).use { out ->
                out.writeInt(keys.size)
                keys.forEach { out.writeUTF(it) }
            }
            if (!tmp.renameTo(skippedFile)) { tmp.copyTo(skippedFile, overwrite = true); tmp.delete() }
        }
    }

    /** Null for a guide stored before channels were left out (it has everything). */
    private fun loadSkipped(): Set<String>? = guideSkipped ?: runCatching {
        if (!skippedFile.exists()) return@runCatching null
        java.io.DataInputStream(java.io.BufferedInputStream(java.util.zip.GZIPInputStream(skippedFile.inputStream()))).use { input ->
            HashSet<String>().apply { repeat(input.readInt()) { add(input.readUTF()) } }
        }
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
    private suspend fun syncHidden() = withContext(Dispatchers.IO) {
        if (!guideInDb) return@withContext
        val channels = _channels.value
        if (channels.isEmpty()) return@withContext
        val hidden = prefs.currentHiddenEverywhere()
        val nowHidden = HashSet<String>()
        val skipped = loadSkipped() ?: emptySet() // older guides stored every channel
        var shownAgain = 0
        for (channel in channels) {
            if (hidden.hides(channel.key, channel.groupId, channel.group)) nowHidden.add(channel.key)
            else if (channel.key in skipped) shownAgain++
        }
        if (shownAgain > 0) {
            LIVE_REPORT.add("Guide: $shownAgain channels shown again, reading their listings")
            setStatus(loading = true, message = statusText(R.string.iptv_repository_status_updating_guide))
            buildPrograms(prefs.currentSettings(), collectEpgTargets())
            _status.value = LiveTvStatus(loading = false, loadedOnce = true)
            return@withContext
        }
        val newlyHidden = nowHidden - skipped
        if (newlyHidden.isEmpty()) return@withContext
        runCatching { guideDb.deleteChannels(newlyHidden) }.onFailure { Log.w(TAG, "Couldn't drop hidden listings", it) }
        rangeMutex.withLock {
            guideShowing.incrementAndGet()
            rangeBusy.set(0)
            guideNowNext.removeAll(newlyHidden)
            guideRangeCache.removeAll(newlyHidden)
            fullRangeChannels.removeAll(newlyHidden)
            syncConfirmedEmptyUnderLock()
            _programs.value = _programs.value - newlyHidden
        }
        _guideGeneration.value++
        saveSkipped(nowHidden)
        scheduleCompact()
    }

    private var compactJob: kotlinx.coroutines.Job? = null

    /** Gives the guide database's empty space back, a little after a big change, out of the way. */
    private fun scheduleCompact() {
        compactJob?.cancel()
        compactJob = scope.launch {
            delay(30_000)
            BackgroundWork.awaitIdle()
            mutex.withLock { withContext(Dispatchers.IO) { guideDb.compact() } }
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

    private val savedGuideFile get() = File(baseDir, "guide_cache.bin")

    // ---------------------------------------------------------------- guide database

    /** Now/next is a pair of rows, not proof that a contiguous time window was read. */
    private val noBaseWindow = GuideRangeCache.Window(Long.MAX_VALUE, Long.MIN_VALUE)
    @Volatile private var guideInDb = false
    /** The stored guide turned out to have no listings around now: match the guides again. */
    @Volatile private var storedGuideEmpty = false

    /** The stored guide is missing listings for many channels that were matched (it ran out for them). */
    @Volatile private var guideHoles = false
    @Volatile private var holeRefreshTried = false
    private val rangeMutex = Mutex()
    private var windowedGuide = com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
    private var guideNowNext = GuideNowNext(windowedGuide)

    // An intentionally partial display projection is independent of the guide's
    // persisted fingerprint, matching state and public content generation.
    private val partialGuide = MutableStateFlow(false)
    internal val guideIsPartial = partialGuide.asStateFlow()
    private val completeGuideOwners = MutableStateFlow(0)
    private var expandingGuide = false // guarded by rangeMutex

    // Absence of a grid during startup is not a request for all channels. Only
    // filters whose answer depends on programme text/absence need a complete view.
    internal fun useCompleteGuide(): () -> Unit {
        completeGuideOwners.update { it + 1 }
        val released = java.util.concurrent.atomic.AtomicBoolean()
        return { if (released.compareAndSet(false, true)) completeGuideOwners.update { it - 1 } }
    }

    private fun needsAllPairs() = PlaybackMemory.destination.value == PlaybackMemory.Destination.GUIDE &&
        (!windowedGuide || completeGuideOwners.value > 0)

    /**
     * Goes up each time the guide baseline is replaced (a guide
     * update, a rebuild after changing Guide Days Ahead…). The guide screen then asks for its
     * group's days ahead again: before, they were only asked for when you changed group, so
     * after an update the guide ran out "tomorrow" whatever Guide Days Ahead was set to.
     */
    private val _guideGeneration = MutableStateFlow(0)
    val guideGeneration: StateFlow<Int> = _guideGeneration.asStateFlow()

    @Volatile private var mappedGuideCache: Triple<Long, Set<String>, List<LiveChannel>>? = null
    private val _confirmedEmptyGuideKeys = MutableStateFlow<Set<String>>(emptySet())
    /** Keys whose successful baseline read returned no listings (distinct from mapped-but-unloaded). */
    val confirmedEmptyGuideKeys: StateFlow<Set<String>> = _confirmedEmptyGuideKeys.asStateFlow()
    private fun syncConfirmedEmptyUnderLock() {
        val next = guideNowNext.emptyKeys()
        if (_confirmedEmptyGuideKeys.value != next) _confirmedEmptyGuideKeys.value = next
    }

    // Demand for the in-memory guide on a low-heap box with a huge playlist. The persisted
    // priority file is loaded off the main thread; only a bounded selection is kept in memory.
    @Volatile private var playingChannelKey: String? = null
    @Volatile private var focusedGuideKey: String? = null
    private val recentGuideLock = Any()
    private val recentGuideKeys = LinkedHashSet<String>()
    @Volatile private var priorityKeysCache: List<String>? = null

    fun notePlayingChannel(key: String?) {
        playingChannelKey = key?.takeIf { it.isNotBlank() }
    }

    fun noteGuideFocus(key: String?) {
        focusedGuideKey = key?.takeIf { it.isNotBlank() }
    }

    private fun noteRecentGuideKeys(keys: Collection<String>) {
        val limit = memoryLimits().backgroundGuideChannels
        if (limit == Int.MAX_VALUE || keys.isEmpty()) return
        synchronized(recentGuideLock) {
            keys.forEach { key ->
                if (key.isNotBlank()) {
                    recentGuideKeys.remove(key)
                    recentGuideKeys.add(key)
                }
            }
            while (recentGuideKeys.size > limit) {
                val iterator = recentGuideKeys.iterator()
                iterator.next()
                iterator.remove()
            }
        }
    }

    private fun recentGuideSnapshot(): List<String> =
        synchronized(recentGuideLock) { recentGuideKeys.toList().asReversed() }

    private fun clearRecentGuideDemand() = synchronized(recentGuideLock) { recentGuideKeys.clear() }

    private fun clearGuideDemand() {
        playingChannelKey = null
        focusedGuideKey = null
        priorityKeysCache = null
        clearRecentGuideDemand()
    }

    /** Reads the persisted priority list on IO, never from inside [rangeMutex]. */
    private fun readPriorityKeys(): List<String> {
        priorityKeysCache?.let { return it }
        val loaded = runCatching {
            priorityFile.readLines().filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        priorityKeysCache = loaded
        return loaded
    }

    private fun cachedPriorityKeys(fallback: List<String>): List<String> = priorityKeysCache ?: fallback

    /**
     * One selection rule for every baseline read. Caller passes the persisted priority snapshot
     * loaded off-lock. Order: playing, visible rows, focused, pinned consumers, current
     * Home/favourite priorities, explicit caller keys, then recent requests newest first.
     */
    private fun selectionOrder(
        live: Set<String>,
        priority: List<String>,
        extraPriority: Collection<String> = emptyList()
    ): List<String> {
        val limit = memoryLimits().backgroundGuideChannels
        if (limit == Int.MAX_VALUE) return live.toList()
        val out = LinkedHashSet<String>(minOf(live.size, limit) * 2)
        fun add(keys: Iterable<String>) {
            for (key in keys) {
                if (out.size >= limit) break
                if (key in live) out += key
            }
        }
        playingChannelKey?.let { add(listOf(it)) }
        add(guideViewport.keys)
        focusedGuideKey?.let { add(listOf(it)) }
        add(pinnedGuideWindows().keys)
        add(priority)
        add(extraPriority)
        add(recentGuideSnapshot())
        return out.toList()
    }

    /** Selected demand plus in-flight keys, bounded by the same baseline limit. */
    private fun activeUnderLock(live: Set<String>, ordered: Collection<String>): Set<String> {
        val limit = memoryLimits().backgroundGuideChannels
        // Only an explicit whole-guide filter may expand a windowed baseline.
        if (limit == Int.MAX_VALUE || (windowedGuide && needsAllPairs())) return live
        val out = LinkedHashSet<String>(minOf(live.size, limit) * 2)
        for (key in ordered) {
            if (out.size >= limit) break
            if (key in live) out += key
        }
        if (out.size < limit) {
            for (key in guideNowNext.pendingKeys()) {
                if (out.size >= limit) break
                if (key in live && key !in out) out += key
            }
        }
        return out
    }

    /** Recomputes the selection from live demand under [rangeMutex]; only in-memory reads. */
    private fun currentActiveUnderLock(
        live: Set<String>,
        priorityFallback: List<String>,
        extra: Collection<String> = emptyList()
    ): Set<String> = if (memoryLimits().backgroundGuideChannels == Int.MAX_VALUE) live
        else activeUnderLock(live, selectionOrder(live, cachedPriorityKeys(priorityFallback), extra))

    /** Removes only this request's in-flight keys when a read fails or is cancelled. */
    private suspend fun failNowNext(request: GuideNowNext.Request) =
        withContext(kotlinx.coroutines.NonCancellable) {
            rangeMutex.withLock { guideNowNext.fail(request) }
        }

    private suspend fun readNowNext(
        request: GuideNowNext.Request,
        at: Long,
        pre: GuidePreRead? = null,
        generation: Int? = null
    ): Map<String, List<EpgProgram>>? {
        if (request.keys.isEmpty()) return emptyMap()
        return try {
            browsingNowNext(at, request.keys, pre, generation).also { if (it == null) failNowNext(request) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            failNowNext(request)
            throw cancelled
        }
    }

    /** The shown channels' keys that have a guide; kept until the channels or the guide change. */
    @Volatile private var liveGuideKeysCache: Triple<List<LiveChannel>, Set<String>, Set<String>>? = null

    private fun liveGuideKeys(): Set<String> {
        val chans = _channels.value
        val mapped = mappedGuideKeys()
        liveGuideKeysCache?.let { (c, m, live) -> if (c === chans && m === mapped) return live }
        // Scan the channel list instead of first building a key set of every channel: a
        // 197k-channel playlist made that temporary set as big as the guide cache itself.
        val live = HashSet<String>(minOf(mapped.size, chans.size) * 2)
        for (channel in chans) if (channel.key in mapped) live += channel.key
        if (!PlaybackMemory.compact.value) liveGuideKeysCache = Triple(chans, mapped, live)
        return live
    }

    private fun mappedGuideKeys(): Set<String> {
        val revision = guideDb.changes
        val chans = _channels.value
        mappedGuideCache?.takeIf { it.first == revision && it.third === chans }?.let { return it.second }
        val keys = guideDb.mappedChannels().toMutableSet()
        // Series channels have no guide file: their listings are generated from their schedule
        // (see withSeriesPrograms), so they count as mapped like any matched channel. Use the
        // compact series index instead of rescanning a huge playlist on each guide write.
        keys += seriesChannelMap().keys
        if (guideDb.changes == revision && !PlaybackMemory.compact.value) mappedGuideCache = Triple(revision, keys, chans)
        return keys
    }
    internal var testMemoryLimits: LiveTvMemoryPolicy.Limits? = null
    private fun memoryLimits(): LiveTvMemoryPolicy.Limits {
        testMemoryLimits?.let { return it }
        val budget = com.nuvio.tv.ui.screens.settings.MemoryBudget
        return LiveTvMemoryPolicy.limits(budget.heapMb, _channels.value.size)
    }

    /** Test-only setup helpers; they do not run network or change production policy. */
    internal fun seedStateForTest(channels: List<LiveChannel>, guideInDb: Boolean = true) {
        guideShowing.incrementAndGet()
        _channels.value = channels
        _programs.value = emptyMap()
        _autoMatches.value = emptyMap()
        mappedGuideCache = null
        liveGuideKeysCache = null
        seriesChannelIndex = null
        this.guideInDb = guideInDb
        storedGuideMode.value = false
        guideNowNext.clear()
        guideRangeCache.clear()
        fullRangeChannels.clear()
        clearGuideDemand()
        guideViewport = GuideViewport(emptySet(), null)
        expandingGuide = false
        partialGuide.value = false
        _confirmedEmptyGuideKeys.value = emptySet()
    }

    internal fun useWindowedGuideForTest(windowed: Boolean) {
        windowedGuide = windowed
        guideNowNext = GuideNowNext(windowed)
    }

    internal fun seedPriorityForTest(keys: List<String>) {
        val list = keys.distinct()
        savePriorityKeys(list)
        runCatching {
            baseDir.mkdirs()
            priorityFile.writeText(list.joinToString("\n"))
        }
    }

    internal fun seedRecentDemandForTest(keys: List<String>) = noteRecentGuideKeys(keys)

    internal fun seedGuideViewportForTest(keys: List<String>, fromMs: Long = 0L, toMs: Long = 1L) {
        guideViewport = GuideViewport(keys.toSet(), GuideRangeCache.Window(fromMs, toMs))
    }

    internal fun selectionForTest(
        live: Set<String>,
        priority: List<String>,
        extra: Collection<String> = emptyList()
    ): List<String> = selectionOrder(live, priority, extra)

    internal fun activeSelectionForTest(live: Set<String>, ordered: Collection<String>): Set<String> =
        activeUnderLock(live, ordered)

    internal fun publishedProgramsForTest(): Map<String, List<EpgProgram>> = _programs.value
    internal fun liveGuideKeysForTest(): Set<String> = liveGuideKeys()
    internal fun mappedGuideKeysForTest(): Set<String> = mappedGuideKeys()
    internal fun storedGuideEmptyForTest(): Boolean = storedGuideEmpty
    internal fun guideHolesForTest(): Boolean = guideHoles
    internal fun holeRefreshTriedForTest(): Boolean = holeRefreshTried
    internal fun priorityKeysForTest(): List<String> = readPriorityKeys()
    internal fun pendingBaselineKeysForTest(): Set<String> = rangeMutex.tryLock().let { locked ->
        val keys = if (locked) guideNowNext.pendingKeys() else emptySet()
        if (locked) rangeMutex.unlock()
        keys
    }

    internal suspend fun showStoredGuideForTest(
        checkGaps: Boolean = false,
        targetFileIds: List<String> = emptyList()
    ) {
        val targets = targetFileIds.map { EpgTarget(it, null, it, "", "") }
        showStoredGuide(pre = null, checkGaps = checkGaps, targets = targets)
    }

    internal suspend fun showStoredGuideWithPreForTest(
        preKeys: List<String>,
        preWindow: Map<String, List<EpgProgram>>,
        checkGaps: Boolean = false,
        targetFileIds: List<String> = emptyList()
    ) {
        val at = guideClock()
        val pre = GuidePreRead(guideDb.fingerprint(), at, preKeys, guideDb.changes, preWindow)
        val targets = targetFileIds.map { EpgTarget(it, null, it, "", "") }
        showStoredGuide(pre = pre, checkGaps = checkGaps, targets = targets)
    }

    internal suspend fun saveChannelsForTest(profileId: Int = activeProfileId()) = saveChannels(profileId)
    internal suspend fun loadSavedChannelsForTest(profileId: Int = activeProfileId()): Boolean =
        loadSavedChannels(profileId)
    internal suspend fun buildChannelsForTest(fixedMessage: String? = null, profileId: Int = activeProfileId()) =
        buildChannels(fixedMessage = fixedMessage, profileId = profileId)

    internal suspend fun awaitGuideIdleForTest(timeoutMs: Long = 5_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while ((guideReadBusy() || browseRangeJob?.isActive == true) && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(10L)
        }
    }

    internal suspend fun dropProfileStateForTest() = dropLoadedProfileState()
    internal suspend fun releaseOffScreenGuideForTest() = releaseOffScreenGuide()
    internal fun cancelScopeForTest() { scope.cancel() }

    private val guidePrefetchLimit: Int
        get() = memoryLimits().guidePrefetchChannels
    private val guideRangeCache = if (com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier) {
        GuideRangeCache(maxChannels = LiveTvMemoryPolicy.LOW_HEAP_GUIDE_CHANNELS, maxPrograms = LiveTvMemoryPolicy.LOW_HEAP_GUIDE_PROGRAMS)
    } else {
        GuideRangeCache(maxChannels = LiveTvMemoryPolicy.NORMAL_GUIDE_CHANNELS, maxPrograms = LiveTvMemoryPolicy.NORMAL_GUIDE_PROGRAMS)
    }

    private var browseRangeJob: kotlinx.coroutines.Job? = null
    private data class GuideViewport(val keys: Set<String>, val window: GuideRangeCache.Window?)
    @Volatile private var guideViewport = GuideViewport(emptySet(), null)
    private val scheduleWindow = GuideWindowLease()
    private var scheduleReadJob: kotlinx.coroutines.Job? = null
    private val catchupWindow = GuideWindowLease()
    private var catchupReadJob: kotlinx.coroutines.Job? = null
    @Volatile private var catchupLoadedRequest = -1L
    @Volatile private var catchupLoadedGeneration = -1
    @Volatile private var catchupLoadedRevision = -1L

    private fun pinnedGuideWindows(): Map<String, List<GuideRangeCache.Window>> = buildMap {
        listOfNotNull(scheduleWindow.current(), catchupWindow.current()).forEach { selection ->
            put(selection.channel, get(selection.channel).orEmpty() + selection.window)
        }
    }

    /** Called under [rangeMutex], after changing the baseline or optional browsed hours. */
    private fun retainGuideRanges(programs: Map<String, List<EpgProgram>>, trimBase: Boolean = false): Map<String, List<EpgProgram>> {
        val viewport = guideViewport
        val limits = memoryLimits()
        val kept = guideRangeCache.retain(programs, noBaseWindow,
            viewport.keys, viewport.window, trimBase, guideNowNext.programs(), pinnedGuideWindows(),
            maxChannels = limits.guideRangeChannels, maxPrograms = limits.guideRangePrograms)
        fullRangeChannels.removeAll(kept.incomplete)
        return kept.programs
    }

    /** A complete now/next projection, merged with valid extra hours; called under [rangeMutex]. */
    private fun publishGuideBase(read: Map<String, List<EpgProgram>>, keep: Map<String, List<EpgProgram>> = _programs.value) {
        val viewport = guideViewport
        val limits = memoryLimits()
        val retained = guideRangeCache.mergeBase(read, keep, noBaseWindow,
            viewport.keys, viewport.window, read, pinnedGuideWindows(),
            maxChannels = limits.guideRangeChannels, maxPrograms = limits.guideRangePrograms)
        fullRangeChannels.removeAll(retained.incomplete)
        _programs.value = retained.programs
        syncConfirmedEmptyUnderLock()
    }

    private suspend fun guideClock() = System.currentTimeMillis() - prefs.currentSettings().epgOffsetMinutes * 60_000L

    /**
     * Opening Live TV reads only current/next programme models; schedules stay in SQLite.
     */
    /** What [preReadGuide] read ahead: the stored fingerprint, and the priority channels' listings. */
    private class GuidePreRead(val fingerprint: String?, val at: Long, val keys: List<String>,
        val revision: Long, val window: Map<String, List<EpgProgram>>)

    /** Channels to fill in first: the group you were last looking at, and your Favorites. */
    private val priorityFile get() = File(baseDir, "guide_priority.txt")

    private fun savePriorityKeys(keys: List<String>) {
        priorityKeysCache = keys
    }

    /** Optional browsing reads release their cursor if a movie starts, then retry on return. */
    private suspend fun browsingRange(
        fromMs: Long,
        toMs: Long,
        light: Boolean,
        channels: Collection<String>? = null
    ): Map<String, List<EpgProgram>>? {
        val read = try {
            BackgroundWork.browsingRead { checkpoint ->
                guideDb.range(fromMs, toMs, light = light, channels = channels, checkpoint = checkpoint)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Couldn't read browsing listings", failure)
            null
        } ?: return null
        return withSeriesPrograms(read, fromMs, toMs, channels)
    }

    private suspend fun browsingNowNext(
        at: Long,
        keys: Collection<String>,
        pre: GuidePreRead? = null,
        generation: Int? = null
    ): Map<String, List<EpgProgram>>? {
        val read = try {
            val reusable = if (pre == null || at < pre.at || at - pre.at >= 5 * 60_000L) emptyList()
                else pre.keys.filter { key -> pre.window[key]?.firstOrNull()?.let { it.stopMs > at } ?: true }
            BackgroundWork.browsingRead(discardOnTrim = true) { checkpoint ->
                guideDb.nowNext(at, channels = keys, reusableChannels = reusable,
                    reuse = pre?.window.orEmpty(), reuseRevision = pre?.revision ?: -1) {
                    if (generation != null && generation != guideShowing.get()) {
                        throw BackgroundWork.ProjectionReleased()
                    }
                    checkpoint()
                }
            }
        } catch (_: BackgroundWork.ProjectionReleased) {
            // Discard just this read. Home's clock and selection collectors still own their jobs.
            return null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Couldn't read now and next", failure)
            null
        } ?: return null
        // Only current + next are kept for a 24/7 series channel's baseline (the schedule itself
        // stays untouched; explicit browsing still asks for full days).
        return withSeriesNowNext(read, at, keys)
    }

    /**
     * Series channels' listings, generated from their schedules, in place of whatever the guide
     * database has for them (nothing, normally). Every read path (now/next, browsing ranges,
     * schedules) goes through here so the guide and the player always agree.
     */
    private fun withSeriesPrograms(
        read: Map<String, List<EpgProgram>>,
        fromMs: Long,
        toMs: Long,
        keys: Collection<String>?
    ): Map<String, List<EpgProgram>> {
        val out = HashMap(read)
        val series = if (keys == null) seriesChannelsAll() else seriesChannelsFor(keys)
        for (ch in series) {
            val programs = seriesProgramsFor(ch, fromMs, toMs) ?: continue
            if (programs.isEmpty()) out.remove(ch.key) else out[ch.key] = programs
        }
        return out
    }

    /** A compact index of 24/7 series channels by key, rebuilt only when the channel list changes. */
    @Volatile private var seriesChannelIndex: Pair<List<LiveChannel>, Map<String, LiveChannel>>? = null

    private fun seriesChannelMap(): Map<String, LiveChannel> {
        val chans = _channels.value
        return seriesChannelIndex?.takeIf { it.first === chans }?.second ?: buildMap {
            for (channel in chans) if (channel.isLocalSeries()) put(channel.key, channel)
        }.also { seriesChannelIndex = chans to it }
    }

    private fun seriesChannelsFor(keys: Collection<String>): List<LiveChannel> {
        val index = seriesChannelMap()
        if (keys.isEmpty()) return emptyList()
        val out = ArrayList<LiveChannel>(minOf(keys.size, index.size))
        val seen = HashSet<String>(minOf(keys.size, index.size) * 2)
        for (key in keys) if (seen.add(key)) index[key]?.let { out += it }
        return out
    }

    private fun seriesChannelsAll(): List<LiveChannel> = seriesChannelMap().values.toList()

    /** Baseline now/next for series channels only: current and next showing, never a whole day. */
    private fun withSeriesNowNext(
        read: Map<String, List<EpgProgram>>,
        at: Long,
        keys: Collection<String>
    ): Map<String, List<EpgProgram>> {
        val series = seriesChannelsFor(keys)
        if (series.isEmpty()) return read
        val out = HashMap(read)
        for (channel in series) {
            val programs = seriesNowNextFor(channel, at) ?: continue
            if (programs.isEmpty()) out.remove(channel.key) else out[channel.key] = programs
        }
        return out
    }

    private suspend fun loadBaseChannels(keys: List<String>, token: Int = guideShowing.get()) {
        if (!guideInDb || keys.isEmpty() || PlaybackMemory.compact.value) return
        val profile = prefs.activeProfileId
        val revision = guideDb.changes
        if (token != guideShowing.get()) return
        val at = guideClock()
        val priority = readPriorityKeys()
        val limit = memoryLimits().backgroundGuideChannels
        val maxKeys = minOf(if (limit == Int.MAX_VALUE) MAX_DIRECT_BASE_KEYS else limit, MAX_DIRECT_BASE_KEYS)
        if (keys.isEmpty() || maxKeys <= 0) return
        val requested = keys.asSequence().filter { it.isNotBlank() }.distinct().take(maxKeys).toList()
        if (requested.isEmpty()) return
        // A row request after eviction must not scan or rebuild the entire channel map.
        val partial = partialGuide.value
        val live = if (partial) {
            val mapped = guideDb.mappedChannels(requested).toHashSet()
            val series = seriesChannelMap()
            for (key in requested) if (key in series) mapped += key
            mapped
        } else liveGuideKeys()
        // Register/read in small batches. The active set is always the complete bounded demand
        // selection (never only this caller's subset), evictions republish even with no due key,
        // and the request ownership token keeps late results from resurrecting evicted keys.
        for (batch in requested.chunked(60)) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val request = rangeMutex.withLock {
                if (token != guideShowing.get()) return@withLock null
                val active = currentActiveUnderLock(live, priority, requested)
                val pruned = if (partial) false else guideNowNext.retainKeys(active)
                val eligible = batch.filter { it in active }
                val due = if (eligible.isEmpty()) emptyList() else guideNowNext.due(eligible, at)
                val req = if (due.isEmpty()) null else guideNowNext.request(due, at).takeIf { it.keys.isNotEmpty() }
                if (pruned) publishGuideBase(guideNowNext.programs())
                req
            } ?: continue
            var finished = false
            try {
                val got = readNowNext(request, at, generation = token) ?: return
                var stale = false
                rangeMutex.withLock {
                    if (token != guideShowing.get()) {
                        stale = true
                        return@withLock
                    }
                    if (PlaybackMemory.compact.value || profile != prefs.activeProfileId || revision != guideDb.changes) {
                        stale = true
                        return@withLock
                    }
                    val liveNow = if (partial) live else liveGuideKeys()
                    val activeNow = currentActiveUnderLock(liveNow, priority, requested)
                    val pruned = if (partial) false else guideNowNext.retainKeys(activeNow)
                    guideNowNext.record(request, got)
                    finished = true
                    val trimmed = if (windowedGuide && !needsAllPairs() &&
                        PlaybackMemory.destination.value != PlaybackMemory.Destination.HOME
                    ) {
                        // Quick Channels, search results (up to 200), and the playing station can
                        // coexist. A long series of channel changes must not grow this indefinitely.
                        guideNowNext.trim(256, keys)
                    } else false
                    if (pruned || trimmed || request.keys.isNotEmpty()) publishGuideBase(guideNowNext.programs())
                }
                if (stale) return
            } finally {
                if (!finished) withContext(kotlinx.coroutines.NonCancellable) {
                    rangeMutex.withLock { guideNowNext.cancel(request) }
                }
            }
        }
    }

    /** Owned by a list on screen. Scrolling away cancels even a queued read. */
    internal suspend fun loadChannelWindow(keys: List<String>) {
        if (!guideInDb || keys.isEmpty() || BackgroundWork.onDemandPlaying.value) return
        val token = guideShowing.get()
        val profile = prefs.activeProfileId
        withContext(BackgroundWork.reads) {
            if (profile == prefs.activeProfileId) loadBaseChannels(guideKeysFor(keys), token)
        }
    }

    /** Prioritize the first cards. Ending order and hidden placeholders also
     * need the remainder of the selected row. Never run that pass behind Details. */
    internal suspend fun loadHomeGuide(keys: List<String>) {
        if (keys.isEmpty() || !guideInDb || BackgroundWork.onDemandPlaying.value) return
        val profile = prefs.activeProfileId
        val token = guideShowing.get()
        fun visible() = profile == prefs.activeProfileId && token == guideShowing.get() &&
            !BackgroundWork.onDemandPlaying.value &&
            (!partialGuide.value || PlaybackMemory.destination.value == PlaybackMemory.Destination.HOME)
        if (!visible()) return
        withContext(Dispatchers.IO) {
            loadBaseChannels(keys.take(200), token)
            if (keys.size > 200 && visible() && partialGuide.value) {
                loadBaseChannels(keys.drop(200).take(MAX_DIRECT_BASE_KEYS), token)
            }
        }
    }

    /** Loads these channels' listings straight away if they aren't loaded yet (the group you open). */
    fun loadChannelsNow(keys: List<String>) {
        if (!guideInDb || keys.isEmpty() || BackgroundWork.onDemandPlaying.value) return
        val token = guideShowing.get()
        val profile = prefs.activeProfileId
        // Copy only a bounded slice here; callers may hand over an entire group or row.
        val cap = minOf(keys.size, MAX_DIRECT_BASE_KEYS)
        val snapshot = keys.subList(0, cap).toList()
        scope.launch(Dispatchers.IO) {
            if (profile != prefs.activeProfileId) return@launch
            val limit = memoryLimits().backgroundGuideChannels
            val bound = minOf(cap, if (limit == Int.MAX_VALUE) MAX_DIRECT_BASE_KEYS else limit)
            val requested = snapshot.asSequence().filter { it.isNotBlank() }.distinct().take(bound).toList()
            if (requested.isEmpty()) return@launch
            // Callers pass priority order (first displayed card first). Recent history is stored
            // oldest-to-newest, so reverse only when recording it; reads stay in priority order.
            noteRecentGuideKeys(requested.asReversed())
            loadBaseChannels(requested, token)
        }
    }

    /** Remembers which channels to load first next time, and loads them now if needed. */
    fun rememberPriority(keys: List<String>) {
        if (keys.isEmpty()) return
        val cap = minOf(keys.size, 600)
        val snapshot = keys.subList(0, cap).toList()
        scope.launch(Dispatchers.IO) {
            val list = snapshot.asSequence().filter { it.isNotBlank() }.distinct().take(600).toList()
            if (list.isEmpty()) return@launch
            savePriorityKeys(list)
            runCatching { priorityFile.writeText(list.joinToString("\n")) }
            if (!guideInDb || BackgroundWork.onDemandPlaying.value || partialGuide.value) return@launch
            loadBaseChannels(list)
        }
    }

    /**
     * Current/next listings for these channels (and generated 24/7 schedules) from the stored
     * guide, without retaining anything. Used by secondary screens such as the Multiview picker.
     */
    suspend fun nowNextForChannels(keys: Collection<String>): Map<String, List<EpgProgram>> =
        withContext(Dispatchers.IO) {
            if (keys.isEmpty()) return@withContext emptyMap()
            val live = keys.asSequence().filter { it.isNotBlank() }.distinct().take(MAX_DIRECT_BASE_KEYS).toList()
            if (live.isEmpty()) return@withContext emptyMap()
            val at = guideClock()
            val read = if (guideInDb) runCatching { guideDb.nowNext(at, channels = live) }.getOrDefault(emptyMap())
            else emptyMap()
            withSeriesNowNext(read, at, live)
        }

    // Use only keys for an early now/next read. Never publish a partial lineup or bypass
    // hidden groups, channel edits, parental controls or the compact stream-link reader.
    private suspend fun indexedGuideKeys(profileId: Int): List<String> {
        val file = savedChannelsFile(profileId)
        if (!file.isFile || !prefs.currentSettings().rememberLastGroup) return emptyList()
        val user = prefs.userState.first()
        val group = user.lastGroupId ?: return emptyList()
        if (group.startsWith("__") || group.startsWith("custom:") ||
            group in user.hiddenGroups || group in user.lockedGroups) return emptyList()
        val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
        val expected = channelsFingerprint(playlists, profileId)
        val settings = prefs.currentSettings()
        val keys = ArrayList<String>(40)
        var generation: String? = null
        for (offset in 0 until 320 step 64) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val page = SavedChannelIndex.readGroup(file, group, generation, expected, offset, 64)
                ?: return emptyList()
            generation = page.generation
            val visible = com.nuvio.tv.livetv.ui.liveTvChannelVisibility(page.rows, user, settings).visible
            for (channel in visible) {
                keys.add(channel.key)
                if (keys.size == 40) break
            }
            if (keys.size == 40 || page.rows.size < 64) break
        }
        return if (activeProfileId() == profileId) keys else emptyList()
    }

    private suspend fun preReadGuide(profileId: Int? = null): GuidePreRead? = runCatching {
        val at = guideClock()
        val fp = guideDb.fingerprint() ?: return@runCatching null
        if (windowedGuide) {
            return@runCatching GuidePreRead(fp, at, emptyList(), guideDb.changes, emptyMap())
        }
        val priority = readPriorityKeys()
        // Startup pre-read obeys the same priority order and bound, limited to persisted
        // priorities plus current demand so normal-tier startup only reads the first screen.
        val raw = LinkedHashSet<String>()
        fun addRaw(keys: Iterable<String>) {
            for (key in keys) if (key.isNotBlank()) raw += key
        }
        playingChannelKey?.let { addRaw(listOf(it)) }
        addRaw(guideViewport.keys)
        focusedGuideKey?.let { addRaw(listOf(it)) }
        addRaw(pinnedGuideWindows().keys)
        addRaw(priority)
        addRaw(recentGuideSnapshot())
        val series = seriesChannelMap()
        fun mappedOf(keys: Iterable<String>): Set<String> {
            val list = keys.filter { it.isNotBlank() }.distinct()
            if (list.isEmpty()) return emptySet()
            // Check saved priority/demand channels without scanning the guide's entire channel map.
            val mapped = guideDb.mappedChannels(list).toMutableSet()
            for (key in list) if (key in series) mapped += key
            return mapped
        }
        fun keepMapped(keys: Iterable<String>): LinkedHashSet<String> {
            val list = keys.toList()
            val mapped = mappedOf(list)
            val out = LinkedHashSet<String>()
            for (key in list) if (key in mapped) out += key
            return out
        }
        var candidates = keepMapped(raw)
        if (profileId != null && candidates.isEmpty()) {
            val indexed = try {
                kotlinx.coroutines.withTimeoutOrNull(400L) { indexedGuideKeys(profileId) }.orEmpty()
            }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { emptyList() }
            noteRecentGuideKeys(indexed.asReversed())
            if (indexed.isNotEmpty()) candidates = keepMapped(indexed)
        }
        val keys = selectionOrder(candidates, priority)
        val revision = guideDb.changes
        val window = if (keys.isEmpty()) emptyMap() else
            withSeriesNowNext(guideDb.nowNext(at, channels = keys), at, keys)
        GuidePreRead(fp, at, keys, revision, window)
    }.getOrNull()

    /**
     * Opening Live TV: if the guide database matches the current guide and channels, show the
     * channels you were last looking at straight away (read ahead, now/next), then fill in all
     * the others in the background. Instant, however big the guide is.
     *
     * When it doesn't match (a guide file or playlist changed since it was stored, often an update
     * cut short when the app was closed), the stored guide is still shown as it was, and false
     * tells the caller to bring it up to date in the background. It used to be left out until
     * then, so the guide stayed empty for minutes and every start looked like a full reload.
     * [alreadyShown]: the stored guide is on screen already (see [rebuildLocked]).
     */
    private suspend fun loadGuideFromDb(settings: LiveTvSettings, targets: List<EpgTarget>, pre: GuidePreRead?, alreadyShown: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (_channels.value.isEmpty()) return@withContext false
        runCatching { savedGuideFile.delete() } // the old single-file copy isn't used any more
        val expected = guideFingerprint(settings, targets)
        val stored = pre?.fingerprint ?: runCatching { guideDb.fingerprint() }.getOrNull()
        // Guides stored before Nuvio-created 24/7 channels were left out of matching included
        // them in the channel stamp. Adopt the new stamp instead of re-matching every guide on upgrade.
        var adopted = false
        if (stored != expected) {
            val legacyExpected = guideFingerprint(settings, targets, include247Channels = true)
            if (stored == legacyExpected) {
                val seriesKeys = _channels.value.asSequence()
                    .filter { it.isLocalSeries() }
                    .mapTo(HashSet()) { it.key }
                val ok = runCatching {
                    guideDb.adoptFingerprint(
                        expected,
                        guideParts(settings, targets, expected),
                        dropChannels = seriesKeys,
                        dropChannelPrefix = SeriesChannels.AGGREGATE_ID + "|"
                    )
                }.onFailure { Log.w(TAG, "Couldn't adopt stored guide fingerprint", it) }.isSuccess
                if (ok) {
                    adopted = true
                    LIVE_REPORT.add("Stored guide adopted without re-matching 24/7 channels")
                }
            }
        }
        if ((stored != expected && !adopted) || guideDb.hasPendingTitleMigration()) {
            LIVE_REPORT.add(when (stored) {
                null -> "No stored guide yet"
                expected -> "Stored guide has XMLTV titles still to read"
                else -> "Stored guide out of date: ${fingerprintDiff(stored, expected)}"
            })
            if (stored != null && !alreadyShown && showStoredGuide(pre, checkGaps = false, targets = targets)) {
                LIVE_REPORT.add("Stored guide shown as it was while it's brought up to date")
            }
            return@withContext false
        }
        if (!alreadyShown) showStoredGuide(pre, checkGaps = true, targets = targets)
        true
    }

    /** Bumped each time a different guide goes on screen, so a slower read of the one before is dropped. */
    private val guideShowing = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Publish the new guide generation so the current screen can request its own rows.
     * On low-memory devices there is no implicit all-channel pass. [checkGaps]: the stored
     * guide is up to date, so look out for one that ran out (see below).
     */
    private suspend fun showStoredGuide(pre: GuidePreRead?, checkGaps: Boolean, targets: List<EpgTarget>): Boolean = withContext(Dispatchers.IO) {
        if (_channels.value.isEmpty()) return@withContext false
        val at = pre?.at ?: guideClock()
        // A guide already on screen (shown out of date a moment ago) stays until the new one is
        // read, rather than dropping to just the first channels for a moment.
        val replacing = _programs.value.isNotEmpty()
        val first = pre?.window.orEmpty()
        val token = rangeMutex.withLock {
            val next = guideShowing.incrementAndGet()
            rangeBusy.set(if (windowedGuide) 0 else next)
            if (windowedGuide) {
                pendingRange = null
                partialGuide.value = true
            }
            if (!replacing || windowedGuide) _programs.value = first
            browseRangeJob?.cancel()
            fullRangeJob?.cancel()
            guideRangeCache.clear()
            guideNowNext.clear()
            expandingGuide = false
            if (pre != null) guideNowNext.record(pre.keys, first, at)
            syncConfirmedEmptyUnderLock()
            fullRangeChannels.clear()
            if (!windowedGuide) partialGuide.value = false
            next
        }
        val storedAuto = runCatching { guideDb.autoMatches() }.getOrDefault(_autoMatches.value)
        val seriesKeys = _channels.value.asSequence()
            .filter { it.isLocalSeries() }
            .mapTo(HashSet()) { it.key }
        val aggregatePrefix = SeriesChannels.AGGREGATE_ID + "|"
        _autoMatches.value = storedAuto.filterKeys { it !in seriesKeys && !it.startsWith(aggregatePrefix) }
        guideInDb = true
        storedGuideMode.value = true
        lightPrograms = true
        epgDetailsPending = true
        _guideGeneration.value++
        if (PlaybackMemory.compact.value) {
            releasePlaybackGuide()
            if (token != guideShowing.get()) return@withContext true
        }
        if (windowedGuide) {
            if (checkGaps && targets.isNotEmpty()) checkStoredCoverage(token, targets)
            return@withContext true
        }
        LIVE_REPORT.add("First channels' listings ready: ${first.size} channels")
        // Everything else (short form), in the background.
        scope.launch(BackgroundWork.reads) {
          try {
            BackgroundWork.awaitLiveTune()
            val t0 = System.currentTimeMillis()
            val priority = readPriorityKeys()
            // A viewport can arrive just after the saved priority read. Give it the head
            // start too, without turning the background pass into one read per alias.
            val visible = guideViewport.keys.toList()
            if (!replacing && pre != null && visible.isNotEmpty()) loadBaseChannels(visible, token)
            BackgroundWork.awaitRemoteIdle()
            val live = liveGuideKeys()
            val queryAt = guideClock()
            val request = rangeMutex.withLock {
                if (token != guideShowing.get()) return@launch
                val active = activeUnderLock(live, selectionOrder(live, priority))
                val pruned = guideNowNext.retainKeys(active)
                val due = guideNowNext.due(active, queryAt)
                val req = if (due.isEmpty()) null else guideNowNext.request(due, queryAt).takeIf { it.keys.isNotEmpty() }
                if (pruned || (replacing && req == null)) {
                    val extraKeys = guideRangeCache.channels()
                    val keep = if (replacing) first + _programs.value.filterKeys { it in extraKeys } else _programs.value
                    publishGuideBase(guideNowNext.programs(), keep)
                }
                req
            }
            if (request == null && pre == null) return@launch
            // Priority aliases reuse the first read, including an empty result. Every other
            // selected key is read once; on constrained devices only the bounded active set is read.
            val near = if (request == null) emptyMap() else readNowNext(request, queryAt, pre, generation = token) ?: return@launch
            var current = false
            var programsEmpty = false
            rangeMutex.withLock {
                // A newer guide went on screen meanwhile (an update finished): this read is old.
                if (token != guideShowing.get()) {
                    if (request != null) guideNowNext.fail(request)
                    return@withLock
                }
                // Reconcile demand so a visible channel that appeared during the read survives a
                // stale startup selection; evicted keys are dropped before publishing.
                val liveNow = liveGuideKeys()
                val activeNow = currentActiveUnderLock(liveNow, priority)
                guideNowNext.retainKeys(activeNow)
                if (request != null) guideNowNext.record(request, near)
                // Replacing an out-of-date guide: only what was read from this one is kept.
                val extraKeys = guideRangeCache.channels()
                val keep = if (replacing) first + _programs.value.filterKeys { it in extraKeys } else _programs.value
                publishGuideBase(guideNowNext.programs(), keep)
                partialGuide.value = false
                programsEmpty = _programs.value.isEmpty()
                current = true
            }
            if (!current || token != guideShowing.get()) return@launch
            // The initial read can cover all demand. A later empty result supersedes an earlier hit.
            val fresh = request?.keys.orEmpty().toHashSet()
            val requestKeys = if (pre == null || pre.keys.isEmpty()) fresh
                else pre.keys.filterNot { it in fresh } + fresh
            fun hasListings(key: String) = !(if (key in fresh) near[key] else first[key]).isNullOrEmpty()
            val returnedCount = requestKeys.count { hasListings(it) }
            LIVE_REPORT.add(
                "Now and next ready: $returnedCount of ${requestKeys.size} requested channels had listings" +
                    " in ${System.currentTimeMillis() - t0} ms"
            )
            if (!checkGaps) return@launch
            // Measure missing listings only among matched keys that were actually queried and
            // read successfully in this generation, using the read result before eviction.
            val matchedKeys = requestKeys.filter { it in _autoMatches.value }
            val missing = matchedKeys.count { !hasListings(it) }
            val nearHasListings = returnedCount > 0
            // At most once every 3 hours (a download, even an unchanged one, resets the file's
            // date), so a guide that simply has no listings for many channels isn't fetched at every start.
            val checkedRecently = targets.none { System.currentTimeMillis() - epgFile(it.fileId).lastModified() > 3 * HOUR }
            // And once per run of the app: a provider whose guide simply lacks many channels would
            // otherwise have the whole guide downloaded and read again every few hours, which
            // makes the app crawl while it works.
            if (!holeRefreshTried && !checkedRecently && nearHasListings &&
                matchedKeys.size >= 20 && missing * 100 > matchedKeys.size * 15 && targets.isNotEmpty()
            ) {
                holeRefreshTried = true
                guideHoles = true
                LIVE_REPORT.add("Stored guide has no listings now for $missing of ${matchedKeys.size} queried matched channels: updating the guides")
                scope.launch { runCatching { refreshStale() } }
            }
            // The stored guide has nothing for now or the next hours: confirm against the database
            // before treating a partial sample as proof that the whole stored guide is empty.
            if (programsEmpty && _channels.value.isNotEmpty() && targets.isNotEmpty() && requestKeys.isNotEmpty() &&
                token == guideShowing.get()
            ) {
                val hasRelevant = runCatching { guideDb.hasRelevantListings(queryAt) }.getOrDefault(true)
                if (!hasRelevant && token == guideShowing.get()) {
                    storedGuideEmpty = true
                    // Also download the guides whole (not "only if changed"): a guide file that stopped
                    // refreshing kept being matched again and again, still empty. At most every 3 hours.
                    guideHoles = !checkedRecently
                    LIVE_REPORT.add("Stored guide has no listings for now: reading the guides again")
                    scope.launch { runCatching { refreshStale() } }
                }
            }
          } finally {
            if (rangeBusy.compareAndSet(token, 0)) {
                pendingRange?.let { (f, t) -> pendingRange = null; ensureRange(f, t) }
            }
          }
        }
        true
    }

    private fun checkedRecently(targets: List<EpgTarget>) =
        targets.none { System.currentTimeMillis() - epgFile(it.fileId).lastModified() > 3 * HOUR }

    private fun checkStoredCoverage(token: Int, targets: List<EpgTarget>) {
        val profile = prefs.activeProfileId
        val revision = guideDb.changes
        fun current() = token == guideShowing.get() && revision == guideDb.changes &&
            profile == prefs.activeProfileId
        scope.launch(BackgroundWork.quiet) {
            // Give the first viewport and any immediately requested station priority.
            delay(2_000)
            BackgroundWork.awaitRemoteIdle()
            if (!current()) return@launch
            val recent = checkedRecently(targets)
            val matched = _autoMatches.value.size
            val count = !recent && !holeRefreshTried && matched >= 20
            val at = guideClock()
            val coverage = try {
                BackgroundWork.browsingRead(discardOnTrim = true) { checkpoint ->
                    guideDb.storedCoverage(at, count) {
                        checkpoint()
                        if (!current()) throw BackgroundWork.ProjectionReleased()
                    }
                }
            } catch (_: BackgroundWork.ProjectionReleased) {
                null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Could not check stored guide coverage", failure)
                null
            } ?: return@launch
            if (!current()) return@launch
            val missing = if (count) matched - coverage.matchedWithListings else 0
            checkStoredGaps(targets, !coverage.hasListings, matched, missing, recent)
        }
    }

    // Absence of a display row is never evidence of a gap on a windowed guide.
    private fun checkStoredGaps(
        targets: List<EpgTarget>, empty: Boolean, matched: Int, missing: Int, checkedRecently: Boolean
    ) {
        // Once per run of the app: a provider whose guide simply lacks many channels would
        // otherwise have the whole guide downloaded and read again every few hours, which
        // makes the app crawl while it works.
        if (!holeRefreshTried && !checkedRecently && !empty && matched >= 20 && missing * 100 > matched * 15 && targets.isNotEmpty()) {
            holeRefreshTried = true
            guideHoles = true
            LIVE_REPORT.add("Stored guide has no listings now for $missing of $matched matched channels: updating the guides")
            scope.launch { runCatching { refreshStale() } }
        }
        if (empty && _channels.value.isNotEmpty() && targets.isNotEmpty()) {
            storedGuideEmpty = true
            // Also download the guides whole (not "only if changed"): a guide file that stopped
            // refreshing kept being matched again and again, still empty. At most every 3 hours.
            guideHoles = !checkedRecently
            LIVE_REPORT.add("Stored guide has no listings for now: reading the guides again")
            scope.launch { runCatching { refreshStale() } }
        }
    }

    /** Programs in memory may be the short form (no descriptions): see [programDetails]. */
    @Volatile var lightPrograms = false
        private set

    /** One show's full details (description, cast…), from the stored guide. */
    suspend fun programDetails(channelKey: String, startMs: Long): EpgProgram? = withContext(Dispatchers.IO) {
        if (!guideInDb) null else runCatching { guideDb.program(channelKey, startMs) }.getOrNull()
    }

    /** A calendar recording can have just the title and times, including with an in-memory guide. */
    internal suspend fun recordingProgramDetails(channelKey: String, startMs: Long): EpgProgram? =
        if (guideInDb) programDetails(channelKey, startMs) else withContext(Dispatchers.Default) {
            _programs.value[channelKey]?.firstOrNull { it.startMs == startMs }
        }

    /** Search reads its full requested window from SQLite, independent of the browsing cache. */
    /** Every airing of shows whose title contains [query] (see EpgDatabase.titleAirings). */
    suspend fun searchAirings(query: String, channelKeys: List<String>, fromMs: Long, toMs: Long, limit: Int): List<Pair<String, EpgProgram>> =
        withContext(Dispatchers.IO) {
            if (query.isBlank() || channelKeys.isEmpty()) return@withContext emptyList()
            if (guideInDb) try {
                return@withContext BackgroundWork.browsingRead { checkpoint ->
                    guideDb.titleAirings(fromMs, toMs, query, channelKeys, limit, checkpoint)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Couldn't search stored listings", failure)
            }
            val loaded = _programs.value
            channelKeys.asSequence().flatMap { key ->
                loaded[key].orEmpty().asSequence()
                    .filter { it.stopMs > fromMs && it.startMs < toMs && it.title.contains(query, ignoreCase = true) }
                    .map { key to it }
            }.sortedBy { it.second.startMs }.take(limit).toList()
        }

    suspend fun searchListings(query: String, channelKeys: Collection<String>, fromMs: Long, toMs: Long): Map<String, EpgProgram> =
        withContext(Dispatchers.IO) {
            if (query.isBlank() || channelKeys.isEmpty()) return@withContext emptyMap()
            if (guideInDb) try {
                return@withContext BackgroundWork.browsingRead { checkpoint ->
                    guideDb.titleMatches(fromMs, toMs, query, channelKeys, checkpoint)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Couldn't search stored listings", failure)
            }
            buildMap {
                channelKeys.forEach { key ->
                    _programs.value[key]?.firstOrNull {
                        it.stopMs > fromMs && it.startMs < toMs && it.title.contains(query, ignoreCase = true)
                    }?.let { put(key, it) }
                }
            }
        }

    /**
     * Replenishes due now/next pairs, and loads [fromMs]..[toMs] for supplied visible channels.
     * Browse windows remain bounded; no time span is retained for all channels.
     */
    /** A big read is running: further requests wait for it instead of starting another. */
    private val rangeBusy = java.util.concurrent.atomic.AtomicInteger(0)

    /** True while the guide is being read in bulk (start-up): other big guide searches wait for it. */
    fun guideReadBusy(): Boolean = rangeBusy.get() != 0
    @Volatile private var pendingRange: Pair<Long, Long>? = null

    /**
     * Fills due baseline keys from the current bounded selection, one small batch at a time.
     * Re-checks generation and demand per batch so a late result cannot publish evicted keys.
     */
    private suspend fun fillDueBaseline(token: Int, at: Long, priority: List<String>) {
        var retained: Set<String>? = null
        val firstDue = rangeMutex.withLock {
            if (token != guideShowing.get() || (windowedGuide && !needsAllPairs())) return@withLock null
            expandingGuide = windowedGuide
            val live = liveGuideKeys()
            val active = activeUnderLock(live, selectionOrder(live, priority))
            retained = active
            val pruned = guideNowNext.retainKeys(active)
            if (pruned) publishGuideBase(guideNowNext.programs())
            val due = guideNowNext.due(active, at)
            if (due.isEmpty()) null else due
        }
        if (firstDue == null) {
            rangeMutex.withLock {
                if (partialGuide.value && token == guideShowing.get() && needsAllPairs() &&
                    liveGuideKeys().isNotEmpty()
                ) {
                    publishGuideBase(guideNowNext.programs())
                    partialGuide.value = false
                }
            }
            return
        }
        val batches = firstDue.chunked(60)
        val pace = com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
        var processed = 0
        for ((index, batch) in batches.withIndex()) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (pace && processed >= priority.size && BackgroundWork.remoteInputActive()) delay(8)
            var closed = false
            val request = rangeMutex.withLock {
                if (token != guideShowing.get() || ((windowedGuide || partialGuide.value) && !needsAllPairs())) {
                    closed = true
                    return@withLock null
                }
                val liveNow = liveGuideKeys()
                val activeNow = if (windowedGuide) liveNow else currentActiveUnderLock(liveNow, priority)
                val pruned = activeNow !== retained && guideNowNext.retainKeys(activeNow)
                retained = activeNow
                if (pruned) publishGuideBase(guideNowNext.programs())
                val eligible = batch.filter { it in activeNow }
                if (eligible.isEmpty()) null else {
                    val due = guideNowNext.due(eligible, at)
                    if (due.isEmpty()) null else guideNowNext.request(due, at).takeIf { it.keys.isNotEmpty() }
                }
            }
            if (closed) return
            if (request == null) continue
            val got = readNowNext(request, at, generation = token) ?: return
            var stale = false
            rangeMutex.withLock {
                if (token != guideShowing.get()) {
                    guideNowNext.fail(request)
                    stale = true
                    return@withLock
                }
                if ((windowedGuide || partialGuide.value) && !needsAllPairs()) {
                    guideNowNext.fail(request)
                    stale = true
                    return@withLock
                }
                val liveNow = liveGuideKeys()
                val activeNow = if (windowedGuide) liveNow else currentActiveUnderLock(liveNow, priority)
                val pruned = activeNow !== retained && guideNowNext.retainKeys(activeNow)
                retained = activeNow
                guideNowNext.record(request, got)
                processed += batch.size
                if (pruned || index == 0 || (!windowedGuide && memoryLimits().constrained)) {
                    publishGuideBase(guideNowNext.programs())
                }
            }
            if (stale) return
        }
        // The viewport may already have supplied the final batch.
        rangeMutex.withLock {
            if (token == guideShowing.get() && (!(windowedGuide || partialGuide.value) || needsAllPairs())) {
                publishGuideBase(guideNowNext.programs())
                partialGuide.value = false
            }
        }
    }

    fun ensureRange(fromMs: Long, toMs: Long, channelKeys: List<String>? = null) {
        if (!guideInDb) return
        // Moving the cursor only needs these rows. The regular now/next clock handles
        // expiry for the rest of the playlist without a full scan every eight rows.
        if (BackgroundWork.onDemandPlaying.value) return
        if (channelKeys != null) return ensureBrowseRange(fromMs, toMs, channelKeys)
        if ((windowedGuide || partialGuide.value) && !needsAllPairs()) return
        val token = guideShowing.get()
        if (!rangeBusy.compareAndSet(0, token)) {
            pendingRange = fromMs to toMs
            return
        }
        scope.launch(BackgroundWork.reads) {
          try {
            val at = guideClock()
            val priority = readPriorityKeys()
            fillDueBaseline(token, at, priority)
          } finally {
            if (rangeBusy.compareAndSet(token, 0)) {
                pendingRange?.let { (f, t) -> pendingRange = null; ensureRange(f, t) }
            }
          }
        }
    }

    /** Stops guide viewport demand when its screen closes. */
    fun releaseGuideViewport() {
        fullRangeJob?.cancel()
        browseRangeJob?.cancel()
        guideViewport = GuideViewport(emptySet(), null)
    }

    /** The visible rows, with a small margin, at the guide's current horizontal position. */
    private fun ensureBrowseRange(fromMs: Long, toMs: Long, channelKeys: List<String>) {
        val keys = channelKeys.asSequence().filter { it.isNotBlank() }.distinct().take(60).toList()
        guideViewport = GuideViewport(keys.toSet(), GuideRangeCache.Window(fromMs, toMs))
        browseRangeJob?.cancel()
        if (keys.isEmpty()) return
        val token = guideShowing.get()
        browseRangeJob = scope.launch(BackgroundWork.reads) {
            val priority = readPriorityKeys()
            val todo = rangeMutex.withLock {
                if (token != guideShowing.get()) return@withLock emptyList()
                if (windowedGuide && !needsAllPairs() &&
                    PlaybackMemory.destination.value == PlaybackMemory.Destination.GUIDE &&
                    guideNowNext.trim(64, keys + pinnedGuideWindows().keys)) {
                    publishGuideBase(guideNowNext.programs())
                }
                val partial = partialGuide.value
                val live = if (partial) {
                    val mapped = guideDb.mappedChannels(keys).toHashSet()
                    val series = seriesChannelMap()
                    for (key in keys) if (key in series) mapped += key
                    mapped
                } else liveGuideKeys()
                val active = if (partial) live else activeUnderLock(live, selectionOrder(live, priority))
                if (!partial && guideNowNext.retainKeys(active)) publishGuideBase(guideNowNext.programs())
                keys.filter { it in active && !guideRangeCache.covers(it, fromMs, toMs) }
            }
            if (todo.isEmpty()) return@launch
            val got = browsingRange(fromMs, toMs, lightPrograms, todo) ?: return@launch
            rangeMutex.withLock {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (token != guideShowing.get()) return@withLock
                val merged = HashMap(_programs.value)
                got.forEach { (key, list) -> merged[key] = addShows(merged[key], list) }
                guideRangeCache.record(todo, fromMs, toMs)
                _programs.value = retainGuideRanges(merged)
            }
        }
    }

    // ---------------------------------------------------------------- a group's full guide

    /** Channels whose listings are loaded for the whole guide (as many days ahead as set). */
    private val fullRangeChannels = java.util.Collections.synchronizedSet(HashSet<String>())
    private var fullRangeJob: kotlinx.coroutines.Job? = null

    internal val needsHomeGuide = kotlinx.coroutines.flow.combine(
        partialGuide, PlaybackMemory.destination, guideGeneration
    ) { partial, destination, generation ->
        generation.takeIf { partial && destination == PlaybackMemory.Destination.HOME }
    }


    init {
        // Memory nearly full, or the app left the screen: keep now/next for every channel, but
        // let go of the extra guide hours of channels that aren't on screen. They're read from
        // the stored guide again when their group is opened.
        scope.launch { MemoryPressure.events.collect { releaseOffScreenGuide() } }
        scope.launch { PlaybackMemory.compact.collect { if (it) releasePlaybackGuide() } }
        scope.launch {
            kotlinx.coroutines.flow.combine(
                partialGuide, PlaybackMemory.destination, completeGuideOwners, guideGeneration
            ) { partial, destination, owners, generation ->
                // A new revision restarts an active filter even if the previous read was unfinished.
                Triple(partial, destination == PlaybackMemory.Destination.GUIDE &&
                    (!windowedGuide || owners > 0), generation)
            }.collectLatest { (partial, complete, _) ->
                if (windowedGuide && !complete && guideInDb) {
                    rangeMutex.withLock {
                        if (needsAllPairs() || PlaybackMemory.compact.value) return@withLock
                        // A closing filter may have a bulk read in flight. Keep the actual
                        // viewport, and release both the private and published baselines.
                        if (!partialGuide.value || expandingGuide) {
                            expandingGuide = false
                            guideNowNext.clear()
                            liveGuideKeysCache = null
                            mappedGuideCache = null
                            partialGuide.value = true
                            publishGuideBase(emptyMap())
                        }
                    }
                }
                if (!partial || !complete) return@collectLatest
                // Let the actual screen submit its fresh selection and time window first.
                delay(750)
                val at = guideClock()
                ensureRange(at - 3 * HOUR, at + 12 * HOUR)
            }
        }
        // Switching profile or signing into another account: drop what was loaded before and
        // rebuild from the active profile's own playlists and 24/7 definitions.
        scope.launch {
            runCatching {
                prefs.setupChanges.collect {
                    if (initialized) runCatching { reloadForActiveProfileChange() }
                        .onFailure { Log.w(TAG, "Reloading for a different profile failed", it) }
                }
            }
        }
    }

    private suspend fun dropLoadedProfileState() {
        guideShowing.incrementAndGet()
        rangeBusy.set(0)
        pendingRange = null
        browseRangeJob?.cancel()
        fullRangeJob?.cancel()
        scheduleReadJob?.cancel()
        catchupReadJob?.cancel()
        snapshotRebuildJob?.cancel()
        skippedGuideRetry?.cancel()
        skippedGuideRetry = null
        pendingGuideSources.clear()
        pendingForcedGuideSources.clear()
        guideRetryNeeded = false
        clearGuideDemand()
        _channels.value = emptyList()
        _programs.value = emptyMap()
        _autoMatches.value = emptyMap()
        _epgSources.value = emptyList()
        _epgLogos.value = withContext(Dispatchers.IO) { readEpgLogos() }
        guideInDb = false
        storedGuideMode.value = false
        storedGuideEmpty = false
        guideHoles = false
        holeRefreshTried = false
        archivePausedUntil = 0L
        scheduleWindow.clear()
        catchupWindow.clear()
        catchupLoadedRequest = -1L
        catchupLoadedGeneration = -1
        catchupLoadedRevision = -1L
        _guideGeneration.value++
        rangeMutex.withLock {
            // A reader already publishing when the reset began may have put the old profile's
            // listings back; later readers see the new generation and stop.
            _programs.value = emptyMap()
            guideRangeCache.clear()
            guideNowNext.clear()
            syncConfirmedEmptyUnderLock()
            fullRangeChannels.clear()
            guideViewport = GuideViewport(emptySet(), null)
            expandingGuide = false
            partialGuide.value = false
        }
        synchronized(seriesSchedules) { seriesSchedules.clear() }
        embeddedEpgUrls.clear()
        archiveFetched.clear()
        reusable = null
        builtSegments = emptyMap()
        liveGuideKeysCache = null
        mappedGuideCache = null
        epgDetailsPending = false
        _status.value = LiveTvStatus()
    }

    private suspend fun reloadForActiveProfileChange() {
        // Take the old profile's channels off screen and stop its readers at once, then wait
        // for any update still running for the old profile and rebuild from the active one.
        _channels.value = emptyList()
        _programs.value = emptyMap()
        guideShowing.incrementAndGet()
        browseRangeJob?.cancel()
        fullRangeJob?.cancel()
        scheduleReadJob?.cancel()
        catchupReadJob?.cancel()
        snapshotRebuildJob?.cancel()
        skippedGuideRetry?.cancel()
        mutex.withLock {
            dropLoadedProfileState()
            rebuildLocked()
        }
    }

    private suspend fun releaseOffScreenGuide() {
        if (!guideInDb) return
        val priority = readPriorityKeys()
        val live = liveGuideKeys()
        rangeMutex.withLock {
            val active = activeUnderLock(live, selectionOrder(live, priority))
            guideNowNext.retainKeys(active)
            syncConfirmedEmptyUnderLock()
            val viewport = guideViewport
            val kept = guideRangeCache.retain(_programs.value, noBaseWindow, viewport.keys, viewport.window,
                trimBase = true, basePrograms = guideNowNext.programs(), pinnedWindows = pinnedGuideWindows(),
                maxChannels = 0, maxPrograms = 0)
            fullRangeChannels.removeAll(kept.incomplete)
            _programs.value = kept.programs
        }
    }

    private suspend fun releasePlaybackGuide() {
        rangeMutex.withLock {
            if (!guideInDb || !PlaybackMemory.compact.value) return
            // Invalidate cursors, but do not announce a new guide to Sports/recordings.
            guideShowing.incrementAndGet()
            rangeBusy.set(0)
            pendingRange = null
            browseRangeJob?.cancel()
            browseRangeJob = null
            fullRangeJob?.cancel()
            fullRangeJob = null
            fullRangeChannels.clear()
            guideViewport = GuideViewport(emptySet(), null)
            guideNowNext.clear()
            expandingGuide = false
            syncConfirmedEmptyUnderLock()
            liveGuideKeysCache = null
            mappedGuideCache = null
            guideDb.releaseReadCache()
            partialGuide.value = true
            _programs.value = guideRangeCache.releaseForPlayback(_programs.value, pinnedGuideWindows())
        }
    }

    /** Only the guide's coverage filter asks for this; leave the default guide startup alone. */
    internal suspend fun providerGuideCoverage(
        channels: List<LiveChannel>,
        fromMs: Long,
        toMs: Long
    ): Map<String, com.nuvio.tv.livetv.model.GuideListings>? = withContext(Dispatchers.IO) {
        if (!guideInDb || channels.isEmpty()) return@withContext emptyMap()
        try {
            BackgroundWork.browsingRead { checkpoint ->
                val revision = guideDb.changes
                val scan = GuideListingCoverage(channels)
                guideDb.scanCoverage(fromMs, toMs, checkpoint, scan::add)
                scan.result().takeIf { revision == guideDb.changes }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Couldn't check provider guide coverage", failure)
            null
        }
    }

    /**
     * The group on screen: its channels' listings for every day the guide keeps (Guide Days
     * Ahead), read in the background, so scrolling ahead in it never runs into the end of
     * what's loaded. Skipped on constrained TVs. Prefetch at most
     * [MAX_FULL_RANGE_CHANNELS] otherwise. Visible rows beyond that are read on demand.
     */
    /** Same full-range prefetch, taking only the bounded leading channels before mapping keys. */
    fun ensureFullRangeChannels(channels: List<LiveChannel>) {
        if (!guideInDb || channels.isEmpty()) return
        ensureFullRange(channels.take(guidePrefetchLimit).map { it.key })
    }

    fun ensureFullRange(channelKeys: List<String>) {
        if (!guideInDb || channelKeys.isEmpty() || BackgroundWork.onDemandPlaying.value ||
            PlaybackMemory.compact.value || partialGuide.value) return
        // The viewport already requests listings around the cursor as it moves.
        // Avoid a second, multi-day speculative read on constrained TVs.
        if (com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier ||
            isSmallLiveTvHeap(liveTvHeapBytes())) return
        val keys = channelKeys.asSequence().filter { it.isNotBlank() }.distinct().take(guidePrefetchLimit).toList()
        fullRangeJob?.cancel()
        val token = guideShowing.get()
        fullRangeJob = scope.launch(BackgroundWork.reads) {
            val settings = prefs.currentSettings()
            val now = System.currentTimeMillis() - settings.epgOffsetMinutes * 60_000L
            val from = now - HOUR
            val to = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR
            val todo = rangeMutex.withLock {
                keys.filter { it !in fullRangeChannels || !guideRangeCache.covers(it, from, to - HOUR) }
            }
            // A batch at a time, so the first channels fill in quickly and a group change
            // stops the rest.
            for (batch in todo.chunked(60)) {
                BackgroundWork.awaitLiveTune()
                BackgroundWork.awaitRemoteIdle()
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (PlaybackMemory.compact.value) return@launch
                val got = browsingRange(from, to, light = lightPrograms, channels = batch) ?: return@launch
                rangeMutex.withLock {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (token != guideShowing.get()) return@launch
                    val merged = HashMap(_programs.value)
                    batch.forEach { ch ->
                        val list = got[ch].orEmpty()
                        val cur = merged[ch]
                        merged[ch] = if (list.isEmpty()) cur ?: return@forEach else addShows(cur, list)
                    }
                    guideRangeCache.record(batch, from, to)
                    fullRangeChannels += batch
                    _programs.value = retainGuideRanges(merged)
                }
            }
        }
    }

    // ---------------------------------------------------------------- Xtream catch-up archive

    /** Channels whose archive listings were already fetched this session. */
    private val archiveFetched = java.util.Collections.synchronizedSet(HashSet<String>())
    private val archivePermits = kotlinx.coroutines.sync.Semaphore(3)
    @Volatile private var archivePausedUntil = 0L
    /**
     * Space between catch-up lookups. 0 for providers that never refuse; each "too many
     * requests" doubles it (2 s to 1 minute), and every answer that comes back halves it again.
     */
    @Volatile private var archiveSpacingMs = 0L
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
            ch.key !in archiveFetched && (!missingOnly || ch.stalkerRef == null) &&
                (if (missingOnly) _programs.value[ch.key].isNullOrEmpty() else ch.catchup != null)
        }
        if (wanted.isEmpty()) return

        wanted.forEach { archiveFetched += it.key }
        if (System.currentTimeMillis() < archivePausedUntil) {
            wanted.forEach { archiveFetched -= it.key }
            return
        }
        scope.launch {
            val playlists = prefs.currentPlaylists().associateBy { it.id }
            val settings = prefs.currentSettings()
            val overrides = runCatching { prefs.userState.first().epgOverrides }.getOrDefault(emptyMap())
            // Eviction is not evidence of a provider gap. Check the authoritative
            // pairs in one batch before attempting the missing-listings fallback.
            val stored = if (missingOnly && guideInDb) {
                runCatching { guideDb.nowNext(guideClock(), channels = wanted.map { it.key }) }.getOrElse {
                    wanted.forEach { archiveFetched -= it.key }
                    return@launch
                }
            } else emptyMap()
            wanted.forEach { ch ->
                if (!stored[ch.key].isNullOrEmpty()) {
                    archiveFetched -= ch.key
                    return@forEach
                }
                val pl = playlists[ch.sourceId]?.takeIf { it.hasCatalog } ?: return@forEach
                if (pl.isStalker) {
                    // Bulk guide loading stays one streaming request. Archive dates are fetched only
                    // when the existing guide UI asks for a channel's catch-up, never during import.
                    if (!missingOnly && ch.stalkerRef != null && ch.catchup != null) archivePermits.withPermit {
                        try { loadStalkerArchive(pl, ch, overrides) }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { archiveFetched -= ch.key; throw cancelled }
                        catch (_: Exception) { archiveFetched -= ch.key; Log.w(TAG, "Stalker archive is unavailable") }
                    }
                    return@forEach
                }
                val streamId = Regex("""/(\d+)(?:\.[a-z0-9]+)?(?:\?.*)?$""", RegexOption.IGNORE_CASE)
                    .find(ch.url)?.groupValues?.get(1) ?: return@forEach
                archivePermits.withPermit {
                    // The provider said "too many requests": leave it alone for a few minutes, so
                    // these lookups never stand between you and playing something.
                    if (System.currentTimeMillis() < archivePausedUntil) { archiveFetched -= ch.key; return@withPermit }
                    archiveSpacingMs.takeIf { it > 0 }?.let { kotlinx.coroutines.delay(it) }
                    runCatching {
                        val url = "${pl.xtreamBase()}/player_api.php?username=" +
                            java.net.URLEncoder.encode(pl.xtreamUsername.trim(), "UTF-8") +
                            "&password=" + java.net.URLEncoder.encode(pl.xtreamPassword.trim(), "UTF-8") +
                            "&action=get_simple_data_table&stream_id=$streamId"
                        val json = JSONObject(getText(url, pl.userAgent.ifBlank { DEFAULT_UA }))
                        // It answered: the pace comes back up.
                        if (archiveSpacingMs > 0) archiveSpacingMs = (archiveSpacingMs / 2).let { if (it < 500) 0L else it }
                        val arr = json.optJSONArray("epg_listings") ?: return@runCatching
                        fun b64(v: String): String = runCatching {
                            String(android.util.Base64.decode(v, android.util.Base64.DEFAULT), Charsets.UTF_8)
                        }.getOrDefault(v)
                        val list = ArrayList<EpgProgram>()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val start = o.optString("start_timestamp").toLongOrNull()?.times(1000) ?: continue
                            val stop = o.optString("stop_timestamp").toLongOrNull()?.times(1000)
                                ?: o.optString("end_timestamp").toLongOrNull()?.times(1000) ?: continue
                            if (stop <= start) continue
                            val title = b64(o.optString("title")).trim()
                            if (title.isEmpty()) continue
                            list += EpgProgram(
                                startMs = start,
                                stopMs = stop,
                                title = title,
                                description = b64(o.optString("description")).trim().takeIf { it.isNotEmpty() }
                            )
                        }
                        if (list.isEmpty()) return@runCatching
                        list.sortBy { it.startMs }
                        // Moved like the rest of this channel's listings (its guide's time shift).
                        val shift = guideShiftMs(ch, overrides)
                        if (shift != 0L) for (i in list.indices) list[i] = list[i].let { it.copy(startMs = it.startMs + shift, stopMs = it.stopMs + shift) }
                        val now = System.currentTimeMillis()
                        // Keep what the guide file already has from about now on; the archive
                        // fills in the past.
                        val pastEnd = minOf(now, list.last().stopMs)
                        // Only as far back as "Past guide kept", like the guide file's listings
                        // (the provider's list went back its whole catch-up, whatever the setting).
                        val keptFrom = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
                        val past = list.filter { it.startMs < pastEnd && it.stopMs > keptFrom }
                        val existing = _programs.value[ch.key].orEmpty()
                        // Beyond the end of the guide file's listings, the archive's later
                        // shows are used too (some guide files only cover a day ahead).
                        val existingEnd = if (guideInDb) guideDb.channelEnd(ch.key) ?: now
                            else existing.maxOfOrNull { it.stopMs } ?: now
                        val later = list.filter { it.startMs >= maxOf(existingEnd, now) }
                        if (past.isEmpty() && later.isEmpty()) return@runCatching
                        val from = past.firstOrNull()?.startMs ?: pastEnd
                        // Shows already there stay wherever the archive has nothing at that time
                        // (some providers leave hours out of it).
                        val keep = existing.filter { e -> e.startMs >= pastEnd || past.none { it.startMs < e.stopMs && it.stopMs > e.startMs } }
                        val merged = (past + keep + later).sortedBy { it.startMs }
                            .fold(ArrayList<EpgProgram>()) { acc, p -> if (acc.isEmpty() || p.startMs >= acc.last().stopMs - 60_000) acc += p; acc }
                        if (guideInDb) runCatching {
                            if (past.isNotEmpty()) guideDb.putChannelRange(ch.key, from, pastEnd, past)
                            if (later.isNotEmpty()) guideDb.putChannelRange(ch.key, later.first().startMs, later.last().stopMs, later)
                        }
                        val displayAt = guideClock()
                        val request = if (guideInDb) rangeMutex.withLock { guideNowNext.request(listOf(ch.key), displayAt) } else null
                        val base = if (guideInDb) guideDb.nowNext(displayAt, channels = listOf(ch.key)) else emptyMap()
                        rangeMutex.withLock {
                            if (guideInDb && PlaybackMemory.compact.value) return@withLock
                            if (guideInDb) {
                                guideRangeCache.track(ch.key)
                                if (request != null) guideNowNext.record(request, base)
                            }
                            val next = _programs.value + (ch.key to merged)
                            _programs.value = if (guideInDb) retainGuideRanges(next) else next
                        }
                        if (missingOnly && !apiFillReported) {
                            apiFillReported = true
                            LIVE_REPORT.add("Guide: listings for channels the guide file doesn't cover are coming from the Xtream API (first: ${ch.name})")
                        }
                    }.onFailure {
                        Log.w(TAG, "Catch-up archive for ${ch.name} unavailable", it)
                        if (it.message?.contains("429") == true) {
                            // Slow down rather than stop: the next lookups wait longer, and the
                            // pace recovers as the provider answers again.
                            archiveSpacingMs = (archiveSpacingMs * 2).coerceIn(2_000L, 60_000L)
                            archivePausedUntil = System.currentTimeMillis() + archiveSpacingMs
                            archiveFetched -= ch.key
                            LIVE_REPORT.add("Provider said too many requests (HTTP 429): catch-up lookups now ${archiveSpacingMs / 1000} s apart")
                        }
                    }
                }
            }
        }
    }

    private val stalkerGuideRequests = StalkerGuideRequests()

    /** Called by the visible guide, never by the playlist importer or the sports scan. */
    internal suspend fun fillStalkerGuide(rows: List<LiveChannel>, at: Long) = withContext(Dispatchers.IO) {
        val settings = prefs.currentSettings()
        val target = at - settings.epgOffsetMinutes * 60_000L
        val now = System.currentTimeMillis()
        val from = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val to = now + settings.epgFutureDays.coerceAtLeast(1) * 24L * HOUR
        if (target !in from until to) return@withContext
        val sources = prefs.currentPlaylists().filter { it.isStalker && it.liveEnabled && it.useEmbeddedEpg }.associateBy { it.id }
        val generation = guideGeneration.value
        val overrides = prefs.userState.first().epgOverrides
        for (row in rows) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val ref = row.stalkerRef ?: continue
            val pl = sources[row.sourceId] ?: continue
            val key = ChannelPlacement.baseKeyOf(row.key)
            val identity = ref.sourceIdentity ?: continue
            if (key in overrides || row.key in overrides || identity != com.nuvio.tv.livetv.stalker.StalkerGateway.identity(pl)) continue
            // putChannelRange writes through shared guide links. Never write portal data
            // into an external guide or a different channel matched by name.
            val auto = _autoMatches.value[key]
            if (auto != null && (auto.sourceId != "auto_stalker_${pl.id}_$identity" || auto.xmltvId != ref.providerId)) continue
            val ch = if (key == row.key) row else row.copy(key = key)
            val shift = guideShiftMs(ch, overrides)
            try {
                if (_programs.value[key].orEmpty().any { it.stopMs > target && it.startMs < target + HOUR }) continue
                if (guideInDb && guideDb.channelRange(key, target, target + HOUR).isNotEmpty()) continue
                val zone = java.time.ZoneId.of(pl.stalkerConfig?.timezone ?: "UTC")
                val date = java.time.Instant.ofEpochMilli(target - shift).atZone(zone).toLocalDate().toString()
                stalkerGuideRequests.request(identity, ref.providerId, date) {
                    val day = stalker.client(pl).channelDay(ref.providerId, date)
                    val imported = day.mapNotNull { p ->
                        if (p.stopMillis + shift <= from || p.startMillis + shift >= to || p.title.isBlank() ||
                            (p.description.isNullOrBlank() && isPlaceholderTitle(p.title))) null
                        else EpgProgram(p.startMillis + shift, p.stopMillis + shift, p.title,
                            description = p.description, category = p.category, providerProgramId = p.archiveProgramId,
                            providerSourceIdentity = ref.sourceIdentity.takeIf { p.archiveProgramId != null })
                    }
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (imported.isNotEmpty() && guideGeneration.value == generation) {
                        val latest = prefs.userState.first().epgOverrides
                        if (key !in latest && row.key !in latest) storeStalkerListings(pl, ch, imported, missingOnly = true)
                    }
                    LIVE_REPORT.add("Stalker visible guide: ${day.size} decoded, ${imported.size} usable")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                LIVE_REPORT.add("Stalker visible guide: " + com.nuvio.tv.livetv.stalker.StalkerGateway.safeUpdateError(failure))
            }
        }
    }

    private suspend fun loadStalkerArchive(pl: PlaylistSource, ch: LiveChannel, overrides: Map<String, EpgAssignment>) {
        val ref = ch.stalkerRef ?: return
        if (ref.sourceIdentity != com.nuvio.tv.livetv.stalker.StalkerGateway.identity(pl))
            throw com.nuvio.stalker.StalkerException(com.nuvio.stalker.StalkerError.STALE_SESSION)
        val days = ch.catchup?.days?.takeIf { it > 0 } ?: return
        val client = stalker.client(pl)
        val zone = runCatching { java.time.ZoneId.of(pl.stalkerConfig?.timezone ?: "UTC") }.getOrElse {
            throw com.nuvio.stalker.StalkerException(com.nuvio.stalker.StalkerError.GUIDE_TIMEZONE_UNSUPPORTED)
        }
        val profile = activeProfileId()
        val generation = guideGeneration.value
        val settings = prefs.currentSettings()
        val now = System.currentTimeMillis() - settings.epgOffsetMinutes * 60_000L
        val shift = guideShiftMs(ch, overrides)
        val keptFrom = now - minOf(settings.epgPastHours.coerceAtLeast(1), days.coerceAtMost(14) * 24) * HOUR
        // The portal takes local calendar dates, including 23- and 25-hour days.
        fun date(at: Long) = java.time.Instant.ofEpochMilli(at - shift).atZone(zone).toLocalDate()
        var day = date(now)
        val first = date(keptFrom)
        val imported = ArrayList<EpgProgram>()
        var failed: Exception? = null
        while (!day.isBefore(first)) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val rows = try {
                client.archiveGuide(ref.providerId, day.toString())
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (e is com.nuvio.stalker.StalkerException && e.error == com.nuvio.stalker.StalkerError.STALE_SESSION) throw e
                failed = e
                break
            }
            for (p in rows) {
                imported += EpgProgram(p.startMillis + shift, p.stopMillis + shift, p.title,
                    description = p.description, category = p.category,
                    providerProgramId = p.archiveProgramId,
                    providerSourceIdentity = ref.sourceIdentity.takeIf { p.archiveProgramId != null })
            }
            day = day.minusDays(1)
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (profile != activeProfileId() || generation != guideGeneration.value)
            throw com.nuvio.stalker.StalkerException(com.nuvio.stalker.StalkerError.STALE_SESSION)
        // Preserve successful dates, but let the caller retry the incomplete archive.
        if (failed != null) {
            val usable = imported.filter { it.stopMs > keptFrom }
            if (usable.isNotEmpty()) storeStalkerListings(pl, ch, usable, missingOnly = false)
            throw failed
        }
        imported.removeAll { it.stopMs <= keptFrom }
        if (imported.isEmpty()) return
        storeStalkerListings(pl, ch, imported, missingOnly = false)
    }

    private suspend fun storeStalkerListings(pl: PlaylistSource, ch: LiveChannel, imported: List<EpgProgram>, missingOnly: Boolean) {
        stalker.assertCurrent(pl)
        val from = imported.minOf { it.startMs }
        val to = imported.maxOf { it.stopMs }
        val displayAt = guideClock()
        rangeMutex.withLock {
            // Browsing fills gaps only. An explicit catch-up read can still add replay IDs.
            val existing = if (guideInDb) guideDb.channelRange(ch.key, from, to) else _programs.value[ch.key].orEmpty()
            val additions = if (!missingOnly) imported else imported.filter { p ->
                existing.none { it.stopMs > p.startMs && it.startMs < p.stopMs }
            }
            if (additions.isEmpty()) return
            val merged = (existing + additions).associateBy { it.startMs }.values.sortedBy { it.startMs }
            prefs.withCurrentPlaylist(pl) {
                if (guideInDb) guideDb.putChannelRange(ch.key, from, to, merged)
                if (guideInDb && PlaybackMemory.compact.value) return@withCurrentPlaylist
                val current = _programs.value[ch.key].orEmpty()
                val all = (current + merged).associateBy { it.startMs }.values.sortedBy { it.startMs }
                if (guideInDb) {
                    guideRangeCache.track(ch.key)
                    guideNowNext.record(listOf(ch.key), guideDb.nowNext(displayAt, channels = listOf(ch.key)), displayAt)
                }
                val next = _programs.value + (ch.key to all)
                _programs.value = if (guideInDb) retainGuideRanges(next) else next
            }
        }
    }

    /** A channel's listings from an hour ago to [days] ahead (series recordings look through these). */
    suspend fun upcomingListings(channelKey: String, days: Int): List<EpgProgram> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // A series channel's listings are generated (series recordings look through these).
        _channels.value.firstOrNull { it.key == channelKey && it.isLocalSeries() }?.let { ch ->
            seriesProgramsFor(ch, now - HOUR, now + days * 24 * HOUR)
                ?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        }
        if (!guideInDb) return@withContext _programs.value[channelKey].orEmpty()
        runCatching { guideDb.channelRange(channelKey, now - HOUR, now + days * 24 * HOUR) }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: _programs.value[channelKey].orEmpty()
    }

    // No placement tags in this fork: listings are keyed by the channel key as-is.
    // Home rows read through this so a future key mapping stays in one place.
    internal fun guideKeyFor(key: String): String = key
    private fun guideKeysFor(keys: Collection<String>): List<String> = keys.map { guideKeyFor(it) }.distinct()

    /** A channel's stored listings between [fromMs] and [toMs] (a series' backup copy looks for its airing). */
    suspend fun listingsBetween(channelKey: String, fromMs: Long, toMs: Long): List<EpgProgram> = withContext(Dispatchers.IO) {
        val key = guideKeyFor(channelKey)
        val list = if (!guideInDb) null else runCatching { guideDb.channelRange(key, fromMs, toMs) }.getOrNull()
        (list?.takeIf { it.isNotEmpty() } ?: _programs.value[key].orEmpty()).filter { it.stopMs > fromMs && it.startMs < toMs }
    }

    fun ensureChannelSchedule(channelKey: String) = loadScheduleWindow(channelKey, full = true)

    /** The overlay's fourteen-row preview previously used the global 21-hour window. */
    fun ensureSchedulePreview(channelKey: String) = loadScheduleWindow(channelKey, full = false)

    fun releaseScheduleViewport() {
        scheduleWindow.clear()
        scheduleReadJob?.cancel()
    }

    private fun loadScheduleWindow(channelKey: String, full: Boolean) {
        if (!guideInDb) return
        val request = scheduleWindow.begin()
        scheduleReadJob?.cancel()
        val token = guideShowing.get()
        scheduleReadJob = scope.launch(BackgroundWork.reads) {
            val settings = prefs.currentSettings()
            val at = System.currentTimeMillis() - settings.epgOffsetMinutes * 60_000L
            val from = at - (if (full) settings.epgPastHours.coerceAtLeast(1) else 3) * HOUR
            val to = at + (if (full) settings.epgFutureDays.coerceAtLeast(1) * 24 else 18) * HOUR
            if (!scheduleWindow.select(request, channelKey, GuideRangeCache.Window(from, to))) return@launch
            val list = browsingRange(from, to, light = !full, channels = listOf(channelKey))?.get(channelKey) ?: return@launch
            rangeMutex.withLock {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (token != guideShowing.get() || !scheduleWindow.owns(request)) return@withLock
                val cur = _programs.value
                guideRangeCache.record(listOf(channelKey), from, to)
                _programs.value = retainGuideRanges(cur + (channelKey to addShows(cur[channelKey], list)))
            }
        }
    }

    /** Keep a replay's playhead/next show available even after its overlay and group are gone. */
    fun ensureCatchupRange(channelKey: String, at: Long) {
        if (!guideInDb) return
        val token = guideShowing.get()
        val existing = catchupWindow.current()
        if (existing?.channel == channelKey && existing.window.contains(at - 5 * 60_000L, at + HOUR) &&
            catchupLoadedGeneration == token && (catchupReadJob?.isActive == true ||
                (catchupLoadedRequest == existing.request && catchupLoadedRevision == guideDb.changes))) return
        val request = catchupWindow.begin()
        catchupReadJob?.cancel()
        val window = GuideRangeCache.Window(at - 3 * HOUR, at + 18 * HOUR)
        if (!catchupWindow.select(request, channelKey, window)) return
        catchupLoadedGeneration = token
        catchupReadJob = scope.launch(BackgroundWork.reads) {
            val revision = guideDb.changes
            val got = browsingRange(window.from, window.to, light = true, channels = listOf(channelKey)) ?: return@launch
            val list = got[channelKey].orEmpty()
            rangeMutex.withLock {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (token != guideShowing.get() || revision != guideDb.changes || !catchupWindow.owns(request)) return@withLock
                val cur = _programs.value
                guideRangeCache.record(listOf(channelKey), window.from, window.to)
                _programs.value = retainGuideRanges(cur + (channelKey to addShows(cur[channelKey], list)))
                catchupLoadedRequest = request
                catchupLoadedRevision = revision
            }
        }
    }

    fun releaseCatchupViewport() { catchupWindow.clear(); catchupReadJob?.cancel() }

    /**
     * [list] added to a channel's loaded listings [cur]: shows already there (by start time) are
     * kept as they are, the rest go in, in start order. The one way every read adds listings,
     * so the guide and overlay mode always have the same shows.
     */
    private fun addShows(cur: List<EpgProgram>?, list: List<EpgProgram>): List<EpgProgram> = mergeGuideShows(cur, list)

    /** The last guide read that was kept back for losing most of its channels: its fingerprint and how many downloads in a row did. */
    private fun readGuideCollapse(): Pair<String, Int>? = runCatching {
        val lines = File(baseDir, GUIDE_COLLAPSE_FILE).takeIf { it.exists() }?.readLines() ?: return null
        lines[0] to lines[1].trim().toInt()
    }.getOrNull()

    private fun writeGuideCollapse(fingerprint: String, count: Int) {
        runCatching { File(baseDir, GUIDE_COLLAPSE_FILE).writeText(fingerprint + "\n" + count) }
    }

    private fun clearGuideCollapse() {
        runCatching { File(baseDir, GUIDE_COLLAPSE_FILE).delete() }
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
            sb.append(t.fileId).append(':').append(f.length()).append(':').append(contentStamp(f))
            if (t.shiftMs != 0L) sb.append(":s=").append(t.shiftMs / 60_000L)
            sb.append(',')
        }
        sb.append('|').append(overrides.hashCode())
        // Only Nuvio-created 24/7 channels (placeholder series-ref:/custom-ref: links) have no
        // guide to match. Provider channels, including their own 24/7 ones, stay in the stamp.
        var count = 0
        var sum = 0L
        for (channel in _channels.value) {
            if (!include247Channels && channel.isLocalSeries()) continue
            count++
            sum += channel.key.hashCode()
        }
        sb.append('|').append(count).append(':').append(sum)
        tvgShiftStamp()?.let { sb.append("|tvg=").append(it) }
        guideUsersStamp()?.let { sb.append("|gu=").append(it) }
        nameMatchOff().takeIf { it.isNotEmpty() }?.let { sb.append("|nm=").append(it.sorted().joinToString(",")) }
        return sb.toString()
    }

    /** Add-on lists whose guide matching by channel name is switched off. */
    private suspend fun nameMatchOff(): Set<String> =
        prefs.currentPlaylists().filter { it.isAddon && !it.guideNameMatch }.mapTo(HashSet()) { it.id }

    /** One guide file as the fingerprint sees it (also the format of the Assign EPG lists' stamp). */
    private fun targetStamp(t: EpgTarget): String {
        val f = epgFile(t.fileId)
        return t.fileId + ":" + f.length() + ":" + contentStamp(f) + (if (t.shiftMs != 0L) ":s=${t.shiftMs / 60_000L}" else "")
    }

    /** The channels' tvg-shifts as the fingerprint sees them (null when no channel has one: older stamps stay valid). */
    private fun tvgShiftStamp(): String? {
        var h = 0L
        var any = false
        for (c in _channels.value) if (c.tvgShiftMinutes != 0) { any = true; h = h * 31 + c.key.hashCode() * 7L + c.tvgShiftMinutes }
        return if (any) h.toString() else null
    }

    /**
     * The fingerprint's parts, stored next to it: settings and hand-picked guides ("base"), each
     * guide file in order ("targets"), and each playlist's channels ("playlists"). With these, a
     * playlist turned off or removed can be told apart from any other change (see
     * [dropRemovedPlaylistsFromGuide]).
     */
    private suspend fun guideParts(settings: LiveTvSettings, targets: List<EpgTarget>, fingerprint: String): String {
        val overrides = prefs.userState.first().epgOverrides
        val noNameMatch = nameMatchOff()
        val playlists = JSONObject()
        val stamps = LinkedHashMap<String, LongArray>()
        for (channel in _channels.value) {
            if (channel.isLocalSeries()) continue
            val stamp = stamps.getOrPut(channel.sourceId) { LongArray(2) }
            stamp[0]++
            stamp[1] += channel.key.hashCode().toLong()
        }
        stamps.forEach { (id, stamp) ->
            // Guides switched off for this playlist go with it (a playlist taken away takes its switches along).
            val off = targets.filter { !guideFor(it.fileId, id) }.map { it.fileId }.sorted()
            playlists.put(id, stamp[0].toString() + ":" + stamp[1] + (if (off.isEmpty()) "" else "|off=" + off.joinToString(",")) +
                (if (id in noNameMatch) "|nm=off" else ""))
        }
        return JSONObject()
            .put("fp", fingerprint)
            .put("base", "$GUIDE_CACHE_VERSION|${settings.epgPastHours}|${settings.epgFutureDays}|${overrides.hashCode()}" +
                (tvgShiftStamp()?.let { "|tvg=$it" } ?: ""))
            .put("targets", org.json.JSONArray(targets.map { targetStamp(it) }))
            .put("playlists", playlists)
            .toString()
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
    private suspend fun dropRemovedPlaylistsFromGuide(settings: LiveTvSettings, targets: List<EpgTarget>): Boolean = withContext(Dispatchers.IO) {
        val channels = _channels.value
        if (channels.isEmpty()) return@withContext false
        val stored = runCatching { guideDb.fingerprint() }.getOrNull() ?: return@withContext false
        val old = runCatching { guideDb.parts()?.let { JSONObject(it) } }.getOrNull() ?: return@withContext false
        if (old.optString("fp") != stored) return@withContext false
        val fingerprint = guideFingerprint(settings, targets)
        val partsText = guideParts(settings, targets, fingerprint)
        val now = JSONObject(partsText)
        if (old.optString("base") != now.optString("base")) return@withContext false

        // Guide files: the remaining ones unchanged and in the same order, the rest only taken away.
        fun list(o: JSONObject): List<String> {
            val a = o.optJSONArray("targets") ?: return emptyList()
            return List(a.length()) { a.getString(it) }
        }
        val oldTargets = list(old)
        val newTargets = list(now)
        var i = 0
        for (t in oldTargets) if (i < newTargets.size && newTargets[i] == t) i++
        if (i != newTargets.size) return@withContext false
        val keptTargetIds = targets.mapTo(HashSet()) { it.fileId }
        val removedTargets = oldTargets.map { it.substringBefore(':') }.filterTo(HashSet()) { it !in keptTargetIds }

        // Playlists: every one still on has exactly the channels it had.
        val oldPl = old.optJSONObject("playlists") ?: return@withContext false
        val newPl = now.getJSONObject("playlists")
        for (id in newPl.keys()) if (oldPl.optString(id) != newPl.getString(id)) return@withContext false
        val removedPlaylists = oldPl.keys().asSequence().filterTo(HashSet()) { !newPl.has(it) }
        if (removedPlaylists.isEmpty()) return@withContext false

        val keys = channels.mapTo(HashSet()) { it.key }
        // A remaining channel matched to a guide that went away would need another match: read it all.
        val auto = runCatching { guideDb.autoMatches() }.getOrNull() ?: return@withContext false
        val seriesKeys = channels.asSequence()
            .filter { it.isLocalSeries() }
            .mapTo(HashSet()) { it.key }
        val aggregatePrefix = SeriesChannels.AGGREGATE_ID + "|"
        val matchedAuto = auto.filterKeys { it !in seriesKeys && !it.startsWith(aggregatePrefix) }
        if (matchedAuto.any { (key, a) -> key in keys && a.sourceId in removedTargets }) return@withContext false

        // Hidden channels: group ids can change with the number of playlists ("playlist::group"
        // with several, just "group" with one), so check what's hidden against the stored guide.
        val hidden = prefs.currentHiddenEverywhere()
        val nowHidden = HashSet<String>()
        val skipped = (loadSkipped() ?: emptySet()).filterTo(HashSet()) { it in keys }
        if (keys.any { it in skipped && it !in nowHidden }) return@withContext false // shown again: needs listings
        val newlyHidden = nowHidden - skipped
        // Remaining channels hand-assigned to a guide that went away have no listings any more.
        val overrides = prefs.userState.first().epgOverrides
        val lostPinned = overrides.filter { (key, a) -> key in keys && a.sourceId in removedTargets }.keys

        runCatching { guideDb.dropPlaylists(removedPlaylists, newlyHidden + lostPinned, fingerprint, partsText, removedTargets) }
            .onFailure { Log.w(TAG, "Couldn't take turned-off playlists out of the guide", it); return@withContext false }
        saveSkipped(skipped + newlyHidden)
        val logos = _epgLogos.value.filterKeys { it in keys && it !in lostPinned }
        if (logos.size != _epgLogos.value.size) { _epgLogos.value = logos; saveEpgLogos(logos) }
        if (_epgSources.value.isNotEmpty()) _epgSources.value = _epgSources.value.filter { it.sourceId !in removedTargets }
        LIVE_REPORT.add("Guide: ${removedPlaylists.size} playlist(s) taken out without re-reading the guides")
        scheduleCompact()
        // The guide now matches its fingerprint: load it the usual way.
        loadGuideFromDb(settings, targets, preReadGuide())
    }

    private suspend fun loadSavedGuide(settings: LiveTvSettings, targets: List<EpgTarget>): Boolean = withContext(Dispatchers.IO) {
        val file = savedGuideFile
        if (!file.exists() || _channels.value.isEmpty()) return@withContext false
        val expected = guideFingerprint(settings, targets)
        runCatching {
            java.io.DataInputStream(java.io.BufferedInputStream(java.util.zip.GZIPInputStream(file.inputStream()), 64 * 1024)).use { input ->
                val storedFingerprint = input.readUTF()
                val hasProviderIdentity = storedFingerprint.startsWith("stalker2|")
                val hasProviderIds = hasProviderIdentity || storedFingerprint.startsWith("stalker1|")
                if (storedFingerprint.removePrefix("stalker1|").removePrefix("stalker2|") != expected) return@withContext false
                val programs = HashMap<String, List<EpgProgram>>()
                val providerIdentities = ProgrammeIdentityPool()
                repeat(input.readInt()) {
                    val key = input.readUTF()
                    val list = ArrayList<EpgProgram>()
                    repeat(input.readInt()) {
                        val start = input.readLong()
                        val stop = input.readLong()
                        val title = input.readUTF()
                        val desc = readOpt(input)
                        val category = readOpt(input)
                        val episode = XmltvParser.cleanEpisode(readOpt(input))
                        val icon = readOpt(input)
                        val year = input.readInt().takeIf { it > 0 }
                        val people = List(input.readInt()) { input.readUTF() }
                        val providerId = if (hasProviderIds) readOpt(input) else null
                        val providerIdentity = if (hasProviderIdentity) providerIdentities.share(readOpt(input)) else null
                        list += EpgProgram(start, stop, title, desc, category, episode, icon, year, people, providerId, providerIdentity)
                    }
                    programs[key] = list
                }
                val auto = HashMap<String, EpgAssignment>()
                repeat(input.readInt()) {
                    auto[input.readUTF()] = EpgAssignment(input.readUTF(), input.readUTF())
                }
                // Drop shows that have ended since the cache was saved (outside the window).
                val windowStart = System.currentTimeMillis() - settings.epgPastHours.coerceAtLeast(1) * HOUR
                _programs.value = programs.mapValues { (_, l) -> l.filter { it.stopMs > windowStart } }
                _autoMatches.value = auto
                epgDetailsPending = true
                true
            }
        }.getOrElse {
            Log.w(TAG, "Saved guide unreadable", it)
            false
        }
    }

    private fun saveGuide(fingerprint: String, programs: Map<String, List<EpgProgram>>, auto: Map<String, EpgAssignment>) {
        // Huge guides (hundreds of thousands of listings) would make a very large file that's
        // slow to write and read; those are simply re-matched at start as before.
        if (programs.values.sumOf { it.size } > MAX_SAVED_LISTINGS) {
            savedGuideFile.delete()
            return
        }
        runCatching {
            val tmp = File(baseDir, "guide_cache.tmp")
            java.io.DataOutputStream(java.io.BufferedOutputStream(java.util.zip.GZIPOutputStream(tmp.outputStream()), 64 * 1024)).use { out ->
                out.writeUTF("stalker2|" + fingerprint)
                out.writeInt(programs.size)
                programs.forEach { (key, list) ->
                    out.writeUTF(key)
                    out.writeInt(list.size)
                    list.forEach { p ->
                        out.writeLong(p.startMs)
                        out.writeLong(p.stopMs)
                        out.writeUTF(p.title.take(500))
                        writeOpt(out, p.description?.take(4000))
                        writeOpt(out, p.category?.take(200))
                        writeOpt(out, p.episode?.take(200))
                        writeOpt(out, p.icon?.take(1000))
                        out.writeInt(p.year ?: 0)
                        out.writeInt(p.people.size.coerceAtMost(20))
                        p.people.take(20).forEach { out.writeUTF(it.take(200)) }
                        writeOpt(out, p.providerProgramId)
                        writeOpt(out, p.providerSourceIdentity)
                    }
                }
                out.writeInt(auto.size)
                auto.forEach { (key, a) -> out.writeUTF(key); out.writeUTF(a.sourceId); out.writeUTF(a.xmltvId) }
            }
            if (!tmp.renameTo(savedGuideFile)) { tmp.copyTo(savedGuideFile, overwrite = true); tmp.delete() }
        }.onFailure { Log.w(TAG, "Couldn't save the guide", it) }
    }

    private fun readOpt(input: java.io.DataInputStream): String? = if (input.readBoolean()) input.readUTF() else null

    private fun writeOpt(out: java.io.DataOutputStream, value: String?) {
        out.writeBoolean(value != null)
        if (value != null) out.writeUTF(value)
    }

    /** True while a routine update runs (see [refreshLocked], [rebuildLocked]): its progress isn't announced. */
    @Volatile private var routineRun = false

    private fun setStatus(loading: Boolean, message: String?, quiet: Boolean = false, loud: Boolean = false) {
        _status.value = _status.value.copy(loading = loading, message = message, quiet = quiet, silent = routineRun && !loud)
    }

    /** Resolve UI text at emission, against the app setting rather than the system locale. */
    private fun statusText(id: Int, vararg args: Any): String =
        context.withAppLocale().getString(id, *args)

    private fun readingChannelsMessage(name: String, current: Int, total: Int): String =
        if (total > 1) statusText(R.string.iptv_repository_status_reading_channels_from_numbered, name, current, total)
        else statusText(R.string.iptv_repository_status_reading_channels_from, name)

    private fun readingGuideMessage(name: String, current: Int = 1, total: Int = 1, percent: Long? = null): String {
        val localized = context.withAppLocale()
        return when {
            percent != null && total > 1 -> localized.getString(R.string.iptv_repository_status_reading_guide_progress_numbered, name, current, total, percent)
            percent != null -> localized.getString(R.string.iptv_repository_status_reading_guide_progress, name, percent)
            total > 1 -> localized.getString(R.string.iptv_repository_status_reading_guide_numbered, name, current, total)
            else -> localized.getString(R.string.iptv_repository_status_reading_guide, name)
        }
    }

    private fun matchingGuideMessage(name: String, current: Int, total: Int): String =
        if (total > 1) statusText(R.string.iptv_repository_status_matching_guide_numbered, name, current, total)
        else statusText(R.string.iptv_repository_status_matching_guide, name)

    private fun downloadProgressMessage(label: (Context) -> String, read: Long, total: Long?): String {
        val localized = context.withAppLocale()
        return if (total != null) localized.getString(R.string.iptv_repository_status_download_progress_total,
            label(localized), statusSizeLabel(localized, read), statusSizeLabel(localized, total))
        else localized.getString(R.string.iptv_repository_status_download_progress,
            label(localized), statusSizeLabel(localized, read))
    }

    /** UI-only sizes: leave [sizeLabel] unchanged for logs and reports. */
    private fun statusSizeLabel(localized: Context, bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> localized.getString(R.string.iptv_repository_status_size_gb, bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> localized.getString(R.string.iptv_repository_status_size_mb, bytes / (1024.0 * 1024))
        else -> localized.getString(R.string.iptv_repository_status_size_kb, bytes / 1024)
    }

    /** The detailed notice only; the persisted/diagnostic error above stays unchanged. */
    private fun playlistNoticeError(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> statusText(R.string.iptv_repository_status_unknown_host_address,
            e.message?.substringAfter("\"")?.substringBefore("\"") ?: statusText(R.string.iptv_repository_status_address))
        is java.net.SocketTimeoutException -> statusText(R.string.iptv_repository_status_provider_timeout)
        else -> e.message ?: e.javaClass.simpleName
    }

    /** What went wrong with a download, in plain words (for the pill). */
    private fun plainDownloadError(e: Throwable): String = when {
        isStorageFull(e) -> statusText(R.string.iptv_repository_status_storage_full_short)
        else -> plainNetworkError(e)
    }

    private fun plainNetworkError(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> statusText(R.string.iptv_repository_status_unknown_host_short)
        is java.net.SocketTimeoutException -> statusText(R.string.iptv_repository_status_timeout_short)
        else -> e.message?.takeIf { it.isNotBlank() } ?: statusText(R.string.iptv_repository_status_generic_error)
    }

    /** The device ran out of storage (the database or a file couldn't be written). */
    private fun isStorageFull(e: Throwable): Boolean {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth++ < 8) {
            if (t is android.database.sqlite.SQLiteFullException) return true
            val m = t.message.orEmpty()
            if ("ENOSPC" in m || "No space left" in m || "SQLITE_FULL" in m || "database or disk is full" in m) return true
            t = t.cause
        }
        return false
    }

    private data class EpgTarget(
        val fileId: String,
        val sourceId: String?,
        val name: String,
        val url: String,
        val userAgent: String,
        /** A playlist's own (built-in) guide: that playlist. */
        val playlistId: String? = null,
        /** How far this guide's listings are moved (its own time shift), in ms. */
        val shiftMs: Long = 0L,
        /** No user agent typed in for it (or its playlist): turned away, it's asked again as a media player. */
        val autoAgent: Boolean = false,
        /** A country guide from the fill-in database: only for channels of this country, and only where no other guide has them. */
        val fallbackCountry: String? = null
    )

    /** Each guide file's time shift (ms), and each playlist's built-in guide shift, as last collected. */
    @Volatile private var targetShifts: Map<String, Long> = emptyMap()
    @Volatile private var playlistGuideShifts: Map<String, Long> = emptyMap()

    /**
     * How far a channel's stored listings were moved: the time shift of the guide it's matched to
     * (or given in Assign EPG; its playlist's own guide when it has none) plus the playlist's
     * tvg-shift for it. Catch-up takes this back off: the archive goes by the guide's own times.
     */
    fun guideShiftMs(channel: LiveChannel, overrides: Map<String, EpgAssignment>): Long {
        val a = overrides[channel.key]?.takeUnless { it.isNone } ?: _autoMatches.value[channel.key]
        val source = a?.let { targetShifts[it.sourceId] } ?: playlistGuideShifts[channel.sourceId] ?: 0L
        return source + channel.tvgShiftMinutes * 60_000L
    }

    private fun List<EpgProgram>.shiftedBy(ms: Long): List<EpgProgram> =
        if (ms == 0L || isEmpty()) this else map { it.copy(startMs = it.startMs + ms, stopMs = it.stopMs + ms) }

    /** Named EPG sources first (they win on conflicts), then EPG URLs embedded in playlists. */
    private suspend fun collectEpgTargets(): List<EpgTarget> {
        // The old one-for-everything time shifts, moved onto each playlist and guide (once).
        if (runCatching { prefs.moveTimeShiftsToSources() }.getOrDefault(false)) {
            LIVE_REPORT.add("Time shifts: the old Guide / Catch-Up Time Shift moved onto each playlist and guide")
        }
        val targets = mutableListOf<EpgTarget>()
        // Guide link -> the playlists that bring it as their own (built-in) guide.
        val ownersByUrl = HashMap<String, MutableSet<String>>()
        // A guide added on its own from the same server as a playlist (often that playlist's own
        // guide link) is asked for with that playlist's user agent, like the playlist itself:
        // some servers answer a different user agent with a different (or empty) guide.
        val allPlaylists = prefs.currentPlaylists()
        fun hostOf(u: String) = runCatching { java.net.URI(u.trim()).host?.lowercase() }.getOrNull()
        prefs.currentEpgSources().filter { it.enabled && it.url.isNotBlank() }.forEach { src ->
            val host = hostOf(src.url)
            val borrowed = if (src.userAgent.isNotBlank()) "" else allPlaylists.firstOrNull { pl ->
                pl.effectiveUserAgent.isNotBlank() && host != null &&
                    hostOf(if (pl.isXtream) pl.xtreamBase() else pl.url) == host
            }?.effectiveUserAgent.orEmpty()
            // Its own user agent first, then its playlist's, then the one that worked last time.
            val ua = src.userAgent.ifBlank { borrowed }.ifBlank { src.fallbackUserAgent }
            targets += EpgTarget(src.id, src.id, src.name, src.url, ua, shiftMs = src.shiftMinutes * 60_000L,
                autoAgent = src.userAgent.isBlank() && borrowed.isBlank())
        }
        val playlists = prefs.currentPlaylists().filter { it.liveEnabled && it.useEmbeddedEpg }
        for (pl in playlists) {
            if (pl.isAddon) {
                // The add-on's own guide, when its list has one (Stremio's native EPG).
                if (addonGuideFile(pl.id).exists()) {
                    targets += EpgTarget("auto_addon_${pl.id}", null, "${pl.name} (built-in)", "addon:${pl.id}", "",
                        playlistId = pl.id, shiftMs = pl.guideShiftMinutes * 60_000L)
                }
                continue
            }
            // Nuvio-created 24/7 series/custom channels are generated locally from schedules;
            // they never have a guide URL. Provider channels named "24/7" are not series sources.
            if (pl.isSeries) continue
            if (pl.isStalker) {
                val identity = pl.stalkerConfig?.let { com.nuvio.tv.livetv.stalker.StalkerGateway.configIdentity(it) } ?: "invalid"
                targets += EpgTarget("auto_stalker_${pl.id}_$identity", null, "${pl.name} (built-in)", "stalker:${pl.id}", "",
                    playlistId = pl.id, shiftMs = pl.guideShiftMinutes * 60_000L)
                continue
            }
            val urls = mutableListOf<String>()
            pl.xtreamEpgUrl()?.let { urls += it }
            urls += embeddedEpgUrls[pl.id].orEmpty()
            urls.distinctBy { guideKey(it) }.forEach { link ->
                // The same guide as one already in the list (even written differently): that one
                // is this playlist's built-in guide too, so it isn't downloaded and read twice.
                val existing = targets.firstOrNull { !it.url.startsWith("stalker:") && !it.url.startsWith("addon:") && it.url.isNotBlank() && guideKey(it.url) == guideKey(link) }
                val url = existing?.url ?: link
                ownersByUrl.getOrPut(url) { HashSet() } += pl.id
                if (existing == null) {
                    targets += EpgTarget(
                        "auto_" + sha1(url), null, "${pl.name} (built-in)", url, pl.effectiveUserAgent,
                        playlistId = pl.id, shiftMs = pl.guideShiftMinutes * 60_000L,
                        autoAgent = pl.userAgent.isBlank()
                    )
                }
            }
        }
        // The fill-in country guides this TV has chosen (see CountryGuides). Each is used by every
        // playlist; it only fills channels no other guide covers.
        for (code in CountryGuides.selected(context).sorted()) {
            targets += EpgTarget(
                "country_$code", null, "${code.uppercase(java.util.Locale.ROOT)} fill-in guide", CountryGuides.PREFIX + code, "",
                autoAgent = false, fallbackCountry = code
            )
        }
        // Channels matched by hand to a built-in guide on an older phone version carry the phone's
        // old name for it: read as this TV's name, so they keep their guide after syncing.
        prefs.setGuideIdAliases(targets.filter { it.sourceId == null && it.fileId.startsWith("auto_") && !it.url.startsWith("stalker:") && !it.url.startsWith("addon:") }
            .associate { oldPhoneGuideId(it.url) to it.fileId })
        // Which playlists each guide is for (each playlist's Guides switches). A playlist's own
        // built-in guide is always on for it (its "Load built-in guide" switch decides that).
        // Nuvio-created 24/7 playlists use local schedules and are not guide consumers.
        val live = allPlaylists.filter { it.liveEnabled && !it.isSeries }
        val users = HashMap<String, Set<String>>()
        for (t in targets) {
            val owners = if (t.url.startsWith("stalker:") || t.url.startsWith("addon:")) setOfNotNull(t.playlistId) else ownersByUrl[t.url].orEmpty()
            val key = t.sourceId ?: t.playlistId?.let { PlaylistSource.builtInGuideKey(it) }
            users[t.fileId] = live.filter { it.id in owners || key == null || key !in it.guidesOff }.mapTo(HashSet()) { it.id }
        }
        // A guide no playlist uses isn't downloaded or read (only when there are playlists to use one).
        if (live.isNotEmpty() || allPlaylists.any { it.liveEnabled }) {
            targets.removeAll { users[it.fileId].isNullOrEmpty() }
        }
        val everyone = live.mapTo(HashSet()) { it.id }
        guideUsers = users.filter { (id, set) -> set != everyone && targets.any { it.fileId == id } }
        targetShifts = targets.associate { it.fileId to it.shiftMs }
        playlistGuideShifts = allPlaylists.associate { it.id to it.guideShiftMinutes * 60_000L }
        return targets
    }

    /**
     * What makes two guide links the same guide: one Xtream login's xmltv.php (on any of the
     * provider's addresses), or the same address written differently (http/https, letter case,
     * order of the parts after "?").
     */
    private fun guideKey(link: String): String {
        val u = link.trim().toHttpUrlOrNull() ?: return link.trim()
        val user = u.queryParameter("username")
        val pass = u.queryParameter("password")
        if (u.encodedPath.endsWith("xmltv.php", ignoreCase = true) && !user.isNullOrBlank() && !pass.isNullOrBlank()) return "xmltv|$user|$pass"
        val params = u.queryParameterNames.flatMap { k -> u.queryParameterValues(k).map { "$k=$it" } }.sorted().joinToString("&")
        val port = if (u.port != okhttp3.HttpUrl.defaultPort(u.scheme)) ":${u.port}" else ""
        return "${u.host.lowercase()}$port${u.encodedPath}?$params"
    }

    /**
     * Guide file id -> the playlists it's switched on for, for guides that aren't on for every
     * playlist (as last collected). A guide not listed here is used by every playlist.
     */
    @Volatile private var guideUsers: Map<String, Set<String>> = emptyMap()

    /** Whether channels of playlist [playlistId] may get their listings from guide file [fileId]. */
    private fun guideFor(fileId: String, playlistId: String): Boolean =
        guideUsers[fileId]?.let { playlistId in it } ?: true

    /** The guides' per-playlist switches as the fingerprint sees them (null when every guide is on for every playlist: older stamps stay valid). */
    private fun guideUsersStamp(): String? {
        val g = guideUsers
        if (g.isEmpty()) return null
        return g.toSortedMap().entries.joinToString(";") { (id, set) -> id + "=" + set.sorted().joinToString(",") }.hashCode().toString()
    }

    private val embeddedEpgUrls = HashMap<String, List<String>>()

    /** Playlists that bring a guide of their own (Xtream and Stalker logins, M3U links whose header names one, add-on lists with a guide). */
    fun playlistsWithOwnGuide(playlists: List<PlaylistSource>): Set<String> =
        playlists.filter { !it.isSeries && (it.isXtream || it.isStalker || !embeddedEpgUrls[it.id].isNullOrEmpty() || (it.isAddon && addonGuideFile(it.id).exists())) }.mapTo(HashSet()) { it.id }

    /**
     * A channel renamed in the playlist (by the provider or a playlist editor) gets a new key.
     * This moves favorites, hidden channels, groups you made, renames, guide choices and so on
     * over to it (see [RenamedChannels]). [before]: each channel's stream link before the
     * playlists were read again, null when there's no earlier list. Without it, only the
     * guide-id and guide-name identity matches are tried, so a saved-list rebuild still carries
     * settings over once the playlist renamed a channel.
     */
    private suspend fun carryOverRenamedChannels(before: List<LiveChannel>?, now: List<LiveChannel>) {
        runCatching {
            if (now.isEmpty()) return
            val firstTime = !prefs.renamedChannelsChecked()
            // With no previous link map (the saved-list path, or a cache rebuilt after an update)
            // still try the identity matches (guide id and guide name) so favorites don't stay
            // orphaned until the first-run migration.
            val inUse = prefs.channelKeysInUse()
            val lost = inUse.toMutableSet()
            if (lost.isNotEmpty()) for (channel in now) {
                lost.remove(channel.key)
                if (lost.isEmpty()) break
            }
            // A giant list is cut down here (see [SmallLineup]): a channel missing from it was not renamed.
            if (com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier && lost.isNotEmpty()) {
                val giants = prefs.currentPlaylists().filter { it.channelCount > SmallLineup.GIANT }.mapTo(HashSet()) { it.id }
                lost.removeAll { it.substringBefore('|') in giants }
            }
            val links = HashMap<String, String>()
            if (lost.isNotEmpty()) for (channel in before.orEmpty()) {
                if (channel.key in lost) links[channel.key] = channel.url
            }
            val moves = RenamedChannels.match(
                lost, now, links, onlyNew = !firstTime, previous = before,
                homeless = prefs.homelessFavorites(lost), inUse = inUse - lost
            )
            if (moves.isNotEmpty()) {
                prefs.moveChannelKeys(moves)
                LIVE_REPORT.add("Renamed channels: settings moved over for ${moves.size}")
            }
            if (firstTime) prefs.setRenamedChannelsChecked()
            reportWaitingFavorites(now)
        }.onFailure { Log.w(TAG, "Carrying settings over to renamed channels failed", it) }
    }

    private var waitingFavoritesShown = false
    private var waitingFavoritesTried = false

    /**
     * Favorites without a channel are not shown, but they stay saved. Says so once, and which
     * playlist doesn't bring them, so nobody thinks they are lost.
     */
    private suspend fun reportWaitingFavorites(now: List<LiveChannel>) {
        val user = prefs.userState.first()
        val waiting = user.favorites.filterTo(HashSet()) { it !in user.favoriteStubs }
        if (waiting.isNotEmpty()) for (channel in now) waiting.remove(channel.key)
        if (waiting.isEmpty()) return
        val playlists = prefs.currentPlaylists().associateBy { it.id }
        val bySource = waiting.groupingBy { it.substringBefore('|') }.eachCount().entries.sortedByDescending { it.value }
        val where = bySource.joinToString(", ") { (id, count) ->
            val source = playlists[id]
            val state = statusText(
                when {
                    source == null -> R.string.favorites_waiting_gone
                    !source.liveEnabled -> R.string.favorites_waiting_off
                    else -> R.string.favorites_waiting_missing
                }
            )
            "${source?.name ?: "?"}: $count ($state)"
        }
        LIVE_REPORT.add("Favorites waiting for their channels: ${waiting.size} of ${user.favorites.size}. $where")
        // First the lists they belong to are loaded once more: an add-on or a list may just have answered too late.
        val again = bySource.mapNotNullTo(HashSet()) { (id, _) -> id.takeIf { playlists[it]?.liveEnabled == true } }
        if (!waitingFavoritesTried && again.isNotEmpty()) {
            waitingFavoritesTried = true
            scope.launch {
                refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = again, quiet = true)
                reportWaitingFavorites(_channels.value)
            }
            return
        }
        if (waitingFavoritesShown) return
        waitingFavoritesShown = true
        LiveTvNotice.show(statusText(R.string.favorites_waiting, waiting.size, user.favorites.size, where))
    }

    /** "Adding channels from …" for playlists just added, or null when none were. */
    private fun addingMessage(names: List<String>): String? = when (names.size) {
        0 -> null
        1 -> statusText(R.string.iptv_repository_status_adding_playlist, names[0])
        else -> context.withAppLocale().resources.getQuantityString(R.plurals.iptv_repository_status_adding_playlists, names.size, names.size)
    }

    /** See [SmallLineup]: only on devices with little memory, and only for giant lists. */
    private suspend fun fitting(all: List<LiveChannel>): List<LiveChannel> {
        if (!com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier || all.size <= SmallLineup.GIANT) return all
        val cut = SmallLineup.of(all, prefs.userState.first(), prefs.channelKeysInUse())
        if (cut.size < all.size) LIVE_REPORT.add("Little memory: ${cut.size} of ${all.size} channels kept (yours, your language, then the first)")
        return cut
    }

    private class ChannelEntryFailure(cause: Throwable) : RuntimeException(cause)

    /**
     * Makes one channel list from every playlist that's on (numbers carry on from one playlist
     * to the next). Only playlists that changed are read again: the others' channels are taken
     * from the list already there (or the saved one), so turning a playlist off reads nothing
     * and turning one on reads just that one. [fixedMessage]: shown for the whole read instead
     * of naming each playlist, so adding a playlist doesn't look like the others are loading again.
     */
    private suspend fun buildChannels(
        fixedMessage: String? = null,
        profileId: Int = activeProfileId(),
    ) = withContext(BackgroundWork.cpu()) {
        if (activeProfileId() != profileId) return@withContext
        // An automatic read waits while a movie or episode plays (see BackgroundWork.awaitIfAutomatic).
        BackgroundWork.awaitIfAutomatic()
        if (activeProfileId() != profileId) return@withContext
        val automaticRead = BackgroundWork.isAutomatic()
        val saved = reusable
        reusable = null
        val oldChannels = _channels.value.takeIf { it.isNotEmpty() } ?: saved?.channels.orEmpty()
        // What can be reused: channels by playlist, with the fingerprint part they were read with.
        val (reuseFrom, reuseSegments) = if (_channels.value.isNotEmpty()) _channels.value to builtSegments
        else (saved?.channels.orEmpty()) to (saved?.segments.orEmpty())
        val oldBySource = reuseFrom.groupBy { it.sourceId }
        val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
        val channelSettings = prefs.currentSettings()
        val catchupCap = channelSettings.catchupDaysCap
        // Category ids get the playlist's id only when more than one IPTV playlist is on. Add-on lists don't count:
        // their categories have their own fixed names, and the other apps use the same rule.
        val multi = playlists.count { !it.isAddon } > 1
        val textPool = ChannelTextPool()
        val estimated = maxOf(oldChannels.size, playlists.sumOf { it.channelCount })
        // A newly imported playlist has no saved count. Check actual size as it
        // grows so the first large import benefits before a restart.
        val threshold = LiveTvMemoryPolicy.LARGE_PLAYLIST_CHANNELS
        val hidden = if (memoryLimits().lowHeap) prefs.currentHiddenEverywhere() else null
        val links = ChannelLinkStorage(hidden, directory = context.cacheDir)
        val out = ArrayList<LiveChannel>(estimated.coerceIn(16, 250_000))
        val usedKeys = HashSet<String>()
        // In playlist order, like [channelsFingerprint], so the saved list matches it next time.
        val segments = LinkedHashMap<String, String>()
        playlists.forEach { segments[it.id] = playlistSegment(it, profileId, channelSettings) }
        var counter = 1
        var read = 0
        var statusRead = 0
        val small = if (com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier) SmallLineup.Gate(prefs.userState.first(), prefs.channelKeysInUse()) else null
        val toRead = playlists.count { !it.isSeries && (reuseSegments[it.id] != segments[it.id] || oldBySource[it.id] == null) }
        for (pl in playlists) {
            if (activeProfileId() != profileId) return@withContext
            val file = playlistFile(pl.id, profileId)
            val old = oldBySource[pl.id]
            // Same channels; only numbers (they carry on from the playlists before it) and group
            // ids (prefixed when there's more than one playlist) follow.
            fun keep(channels: List<LiveChannel>) {
                for (c in channels) {
                    if (small?.lets(ChannelPlacement.baseKeyOf(c.key), c.name, c.group, c.groupId, pl.isAddon, out.size) == false) continue
                    val number = if (c.autoNumber) counter else c.number
                    counter = maxOf(counter, number) + 1
                    usedKeys += c.key
                    val groupId = if (multi) textPool.share("${pl.id}::${c.group}") else c.group
                    out += if (number == c.number && groupId == c.groupId) c else c.copy(number = number, groupId = groupId)
                }
            }
            // Its file can't be read: what we have stays, and without its stamp it is tried again next time.
            fun keepUnread() {
                segments.remove(pl.id)
                if (old == null) return
                keep(old)
                LIVE_REPORT.add("Playlist \"${pl.name}\" can't be read right now: kept its ${old.size} channels")
            }
            if (!file.exists()) { keepUnread(); continue }
            if (pl.isStalker) {
                val expectedIdentity = pl.stalkerConfig?.let { com.nuvio.tv.livetv.stalker.StalkerGateway.configIdentity(it) }
                val savedIdentity = runCatching { openMaybeGzip(file).bufferedReader().use { reader ->
                    reader.readLine(); reader.readLine()?.removePrefix("#NUVIO-STALKER-CONFIG:")
                } }.getOrNull()
                if (expectedIdentity == null || savedIdentity != expectedIdentity) continue
            }
            val segment = segments.getValue(pl.id)
            if (reuseSegments[pl.id] == segment && old != null) {
                keep(old)
                continue
            }
            read++
            if (!pl.isSeries) {
                statusRead++
                if (fixedMessage == null) setStatus(loading = true, message = readingChannelsMessage(pl.name, statusRead, toRead))
            }
            val firstNumber = counter
            val tail = PlaylistChannelTail(out, usedKeys, firstNumber)
            // Classify each link once, before its entry is built. The whole-playlist ratio is
            // known only at EOF; a bit per unmarked channel lets us remove strays afterward.
            var vodLinks = 0
            var liveLinks = 0
            var unmarkedLinks = 0
            var parsedEntries = 0
            var linkKind = PlaylistLinks.Kind.UNMARKED
            val skipVod: ((String) -> Boolean)? = if (pl.isStalker || pl.isAddon || pl.isSeries) null else { url ->
                linkKind = PlaylistLinks.classify(url)
                (linkKind == PlaylistLinks.Kind.VOD).also { if (it) vodLinks++ }
            }
            // The playlist's own User-Agent: one shared copy for every channel with no headers of its own.
            val playlistAgent = pl.effectiveUserAgent
            val playlistBase = if (!pl.isStalker && !pl.isAddon && !pl.isSeries) pl.resolvedUrl() else ""
            val agentOnly = if (playlistAgent.isNotBlank()) mapOf("User-Agent" to playlistAgent) else emptyMap()
            val parsed = runCatching {
                openMaybeGzip(file).reader(Charsets.UTF_8).buffered(64 * 1024).use { reader ->
                    // API live lists can contain direct links ending in movie-like extensions.
                    // The get.php fallback is a mixed list and still needs normal filtering.
                    val liveOnly = if (pl.isXtream) {
                        reader.mark(128)
                        val header = CharArray(XTREAM_LIVE_HEADER.length)
                        val count = reader.read(header)
                        reader.reset()
                        count == header.size && String(header) == XTREAM_LIVE_HEADER
                    } else false
                    if (liveOnly) linkKind = PlaylistLinks.Kind.LIVE
                    M3uParser.read(reader, if (liveOnly) null else skipVod) { e ->
                        try {
                            parsedEntries++
                            // A 50,000-channel playlist allocates a lot: pause between entries while
                            // a movie or episode plays, rather than stalling its video.
                            if (automaticRead && parsedEntries % 1000 == 0) BackgroundWork.holdWhileOnDemandPlayingBlocking()
                            if (!pl.isStalker && !pl.isAddon && !pl.isSeries) {
                                if (linkKind == PlaylistLinks.Kind.LIVE) liveLinks++ else {
                                    unmarkedLinks++
                                    tail.unmarkedEntry()
                                }
                            }
                            val portalRef = if (pl.isStalker) decodeStalkerEntry(e.url) ?: return@read else null
                            val rawGroup = if (portalRef != null && e.group?.startsWith("stalker-group:") == true) {
                                runCatching { String(android.util.Base64.decode(e.group.removePrefix("stalker-group:"), android.util.Base64.NO_WRAP), Charsets.UTF_8) }.getOrDefault("Uncategorized")
                            } else e.group?.ifBlank { null } ?: "Uncategorized"
                            val groupTitle = textPool.share(rawGroup)
                            val groupId = if (multi) textPool.share("${pl.id}::$groupTitle") else groupTitle
                            val baseKey = if (portalRef != null) "${pl.id}|stalker|${portalRef.providerId.encodeURLParameter()}" else "${pl.id}|${e.tvgId ?: ""}|${e.name}"
                            if (small?.lets(ChannelPlacement.baseKeyOf(baseKey), e.name, groupTitle, groupId, pl.isAddon, out.size) == false) return@read
                            var key = baseKey
                            var n = 2
                            while (!usedKeys.add(key)) { key = "$baseKey#${n++}" }
                            val number = e.chno ?: counter
                            counter = maxOf(counter, number) + 1
                            val headers = if (playlistAgent.isNotBlank() && "User-Agent" !in e.headers) {
                                if (e.headers.isEmpty()) agentOnly else e.headers + ("User-Agent" to playlistAgent)
                            } else e.headers
                            out += LiveChannel(
                                key = key,
                                sourceId = pl.id,
                                sourceName = pl.name,
                                name = e.name,
                                tvgId = portalRef?.providerId ?: e.tvgId,
                                tvgName = if (portalRef != null || e.tvgName == e.name) e.name else e.tvgName,
                                logo = e.logo,
                                groupId = groupId,
                                // Names stay exactly as the playlist has them (the playlist is shown, if you want
                                // it, with "Group by playlist").
                                group = groupTitle,
                                number = number,
                                stream = if (portalRef != null) "stalker:${pl.id}:${portalRef.providerId}"
                                    else pl.m3uStreamLink(resolvePlaylistEntry(playlistBase, e.url)).let { url ->
                                        if (estimated >= threshold || out.size + 1 >= threshold)
                                            links.store(key, groupId, groupTitle, url)
                                        else url
                                    },
                                headers = headers,
                                catchup = e.catchup?.let { cu ->
                                    if (catchupCap > 0 && cu.days > catchupCap) cu.copy(days = catchupCap) else cu
                                },
                                drm = e.drm,
                                tvgShiftMinutes = e.tvgShiftMinutes,
                                autoNumber = e.chno == null,
                                stalkerRef = portalRef,
                                guideLanguage = e.guideLanguage?.let(textPool::share)
                            )
                        } catch (failure: Throwable) {
                            // Conversion used to run after parsing, outside its recoverable failure
                            // handler. Keep that distinction instead of swallowing a build failure.
                            throw ChannelEntryFailure(failure)
                        }
                    }
                }
            }
            parsed.exceptionOrNull()?.let { failure ->
                if (failure is ChannelEntryFailure) throw failure.cause!!
                Log.w(TAG, "Parse ${pl.name} failed", failure)
            }
            if (parsed.isFailure) {
                tail.rollback()
                counter = firstNumber
                keepUnread()
                continue
            }
            embeddedEpgUrls[pl.id] = parsed.getOrThrow()
            val hideStrays = !pl.isStalker && !pl.isAddon && !pl.isSeries && channelSettings.hideStrayEntries &&
                isMarkedPlaylist(liveLinks + vodLinks, unmarkedLinks)
            if (hideStrays) counter = tail.removeStrays(counter) { EPISODE_NAME.containsMatchIn(it) }
            val strays = tail.removed
            if (strays > 0) LIVE_REPORT.add("${pl.name}: left out $strays stray entr${if (strays == 1) "y" else "ies"} (episode-named, no live/movie/series link)")
            if (activeProfileId() != profileId) return@withContext
            prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(channelCount = parsedEntries - strays) else it } }
        }
        links.finish()
        small?.leftOut?.takeIf { it > 0 }?.let { LIVE_REPORT.add("Little memory: $it channels left out while reading (yours and your language stay)") }
        loadGroupOrder()
        if (activeProfileId() != profileId) return@withContext
        builtSegments = segments
        if (read < playlists.size) LIVE_REPORT.add("Channel list: read $read playlist(s), kept ${playlists.size - read} unchanged")
        // A playlist switched off while the channels were being read: leave its channels out
        // (it was already taken out of the guide, and this would have put it back).
        val stillOn = prefs.currentPlaylists().filter { it.liveEnabled }.mapTo(HashSet()) { it.id }
        val kept = fitting(if (out.all { it.sourceId in stillOn }) out else out.filter { it.sourceId in stillOn })
        if (activeProfileId() != profileId) return@withContext
        clearRecentGuideDemand()
        seriesChannelIndex = null
        _channels.value = kept
        carryOverRenamedChannels(oldChannels, kept)
    }

    private fun largeGuideWork(channelCount: Int = _channels.value.size): Boolean =
        channelCount >= LiveTvMemoryPolicy.LARGE_PLAYLIST_CHANNELS &&
            isSmallLiveTvHeap(liveTvHeapBytes())

    /** Holds guide work for the preview window, for a limited time (see [GuidePreviewHold]). */
    private val previewHold = GuidePreviewHold()

    private fun previewHoldsGuide(): Boolean = previewHold.holds(
        playing = BackgroundWork.liveChannelPlaying.value,
        guideShown = guideCoversList() || _programs.value.isNotEmpty(),
        nowMs = android.os.SystemClock.elapsedRealtime()
    )

    private class GuideCover(val channels: List<LiveChannel>, val matches: Map<String, EpgAssignment>, val any: Boolean)
    @Volatile private var guideCover: GuideCover? = null

    /**
     * The stored guide has something for the channels in the list now. It's shared by every
     * profile, so one built for another profile's playlists doesn't count. Asked for often while
     * a guide is read: worked out again only when the channels or the matches change.
     */
    private fun guideCoversList(): Boolean {
        val channels = _channels.value
        val matches = _autoMatches.value
        guideCover?.let { if (it.channels === channels && it.matches === matches) return it.any }
        val any = matches.isNotEmpty() && channels.any { it.key in matches }
        guideCover = GuideCover(channels, matches, any)
        return any
    }

    private fun guidePlaybackBusy(): Boolean = fullPlaybackBusy() || previewHoldsGuide()

    private fun fullPlaybackBusy(): Boolean =
        BackgroundWork.nuvioPlaying.value || BackgroundWork.liveHold.value ||
            com.nuvio.tv.livetv.ui.LiveTvFullscreen.active.value

    private suspend fun awaitGuidePlaybackIdle() {
        while (true) {
            awaitFullPlaybackIdle()
            if (!previewHoldsGuide()) return
            // Looked at again every so often: the hold for the preview runs out on its own.
            kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                BackgroundWork.liveChannelPlaying.first { !it }
            }
        }
    }

    private suspend fun awaitFullPlaybackIdle() {
        combine(
            BackgroundWork.nuvioPlaying,
            BackgroundWork.liveHold,
            com.nuvio.tv.livetv.ui.LiveTvFullscreen.active
        ) { playing, liveHold, fullscreen -> playing || liveHold || fullscreen }.first { !it }
    }

    private class GuidePlaybackDeferred : CancellationException()
    private class GuideMemoryDeferred : CancellationException()

    private suspend fun buildPrograms(settings: LiveTvSettings, targets: List<EpgTarget>, forceRead: Boolean = false) {
        val t0 = System.currentTimeMillis()
        val targetIds = targets.mapTo(HashSet()) { it.fileId }
        pendingGuideSources.retainAll(targetIds)
        pendingForcedGuideSources.retainAll(targetIds)
        if (forceRead) pendingForcedGuideSources.addAll(targetIds)
        guideRetryNeeded = false
        guideStoppedForPlayback = false
        tooLargeGuide = null
        BackgroundWork.guideBuilding.value = true
        try {
            if (largeGuideWork()) {
                if (guidePlaybackBusy()) throw GuidePlaybackDeferred()
            } else {
                BackgroundWork.awaitIfAutomatic()
            }
            BackgroundWork.heavy { buildProgramsInner(settings, targets) }
            if (!guideRetryNeeded) previewHold.finished()
            LIVE_REPORT.add("Guide matched and stored: ${_programs.value.size} channels in ${System.currentTimeMillis() - t0} ms")
        } catch (_: GuidePlaybackDeferred) {
            guideRetryNeeded = true
            guideStoppedForPlayback = true
            LIVE_REPORT.add("Guide deferred for playback; will retry when idle")
        } catch (_: GuideMemoryDeferred) {
            // The interrupted source's staging data has been discarded. Leave the published guide
            // in use and start with the deferred source when the device has room again.
        } finally {
            BackgroundWork.guideBuilding.value = false
        }
        if (guideRetryNeeded) scheduleSkippedGuideRetry()
    }

    // Accessed under the repository update mutex.
    private var guideRetryNeeded = false
    private var guideStoppedForPlayback = false
    /** The guide the last update had no memory for. */
    private var tooLargeGuide: String? = null
    private var tooLargeGuideShown = false
    private val pendingGuideSources = LinkedHashSet<String>()
    private val pendingForcedGuideSources = HashSet<String>()
    private var skippedGuideRetry: kotlinx.coroutines.Job? = null

    /**
     * Tries the left-out guide again a little later, quietly, instead of waiting for the next
     * scheduled update: memory is usually free again once the update that ran short has finished.
     * Waits while something plays and while other heavy work runs; gives up after three tries.
     */
    private fun scheduleSkippedGuideRetry() {
        if (skippedGuideRetry?.isActive == true) return
        val profile = activeProfileId()
        val epoch = prefs.accountEpoch
        skippedGuideRetry = scope.launch(BackgroundWork.quietUpdate) {
            var tries = 0
            while (tries < 3) {
                delay((tries + 1) * 2 * 60_000L)
                awaitGuidePlaybackIdle()
                BackgroundWork.awaitNoHeavy()
                BackgroundWork.awaitLiveTune()
                mutex.withLock {
                    if (activeProfileId() != profile || prefs.accountEpoch != epoch || !guideRetryNeeded) return@launch
                    if (guidePlaybackBusy()) return@withLock
                    tries++
                    val rt = Runtime.getRuntime()
                    val used = rt.totalMemory() - rt.freeMemory()
                    if (BackgroundWork.heavyJobs.value > 0 ||
                        LiveTvMemoryPolicy.deferGuideRetry(used, liveTvHeapBytes(), _channels.value.size)
                    ) {
                        LIVE_REPORT.add("Guide: retry $tries of 3 deferred (busy or low headroom, ${used / 1048576} MiB used)")
                        return@withLock
                    }
                    LIVE_REPORT.add("Guide: resuming deferred guide work (try $tries of 3)")
                    routineRun = true
                    try { buildPrograms(prefs.currentSettings(), collectEpgTargets()) }
                    finally {
                        routineRun = false
                        _status.value = _status.value.copy(loading = false, message = null)
                    }
                    if (!guideRetryNeeded) return@launch
                    // Making way for a channel isn't a failed try: it doesn't use one up.
                    if (guideStoppedForPlayback) tries--
                }
            }
            // Out of tries: say so, once each time the app runs, instead of leaving it empty unexplained.
            mutex.withLock {
                val name = tooLargeGuide
                if (name != null && guideRetryNeeded && !tooLargeGuideShown && activeProfileId() == profile) {
                    tooLargeGuideShown = true
                    LIVE_REPORT.add("Guide \"$name\": too large for this device's memory after 3 tries")
                    LiveTvNotice.show(statusText(R.string.iptv_repository_status_guide_too_large, name))
                }
            }
        }
    }

    /**
     * Matches the guides to the channels and stores the result.
     *
     * Each guide file's listings are kept in the guide database under the guide channel they
     * belong to, and playlist channels only point at a guide channel. So a guide file that hasn't
     * changed since it was last read isn't read again (only the matching is done again, which
     * takes moments), and nothing is copied: before, every update read every guide file from
     * start to finish, stored it, copied it out per playlist channel and deleted the first copy,
     * even when only one playlist or one guide had changed.
     * Explicit full scans queue a forced read of each source until it has been attempted.
     */
    private suspend fun buildProgramsInner(settings: LiveTvSettings, targets: List<EpgTarget>) = withContext(BackgroundWork.cpu()) {
        val all = _channels.value
        val protectPlayback = largeGuideWork(all.size)
        val guideContext = currentCoroutineContext()
        val checkpoint: () -> Unit = {
            guideContext.ensureActive()
            if (protectPlayback && guidePlaybackBusy()) throw GuidePlaybackDeferred()
        }
        checkpoint()
        if (all.isEmpty()) {
            rangeMutex.withLock {
                guideShowing.incrementAndGet()
                rangeBusy.set(0)
                guideRangeCache.clear()
                guideNowNext.clear()
                fullRangeChannels.clear()
                _programs.value = emptyMap()
                storedGuideMode.value = false
            }
            return@withContext
        }
        // Channels no profile shows (hidden, or in a hidden group, in every profile) get no
        // listings: nobody sees them, and big providers' hidden groups made the guide database
        // many times bigger than what's watched. Showing them again reads their listings back.
        val hidden = prefs.currentHiddenEverywhere()
        val skipped = HashSet<String>()
        val shownChannels = all.filterIndexed { index, c ->
            if (protectPlayback && index % 256 == 0) checkpoint()
            (!hidden.hides(c.key, c.groupId, c.group)).also { shown -> if (!shown) skipped += c.key }
        }
        LIVE_REPORT.add(
            "Guide matching: ${shownChannels.size} of ${all.size} channels shown somewhere" +
                " (${shownChannels.count { !it.tvgId.isNullOrBlank() }} with a tvg-id)"
        )
        // Copy spots here share their base channel's key (no per-spot guide tags), so they
        // need no separate matching pass: the shown channels are the matching set.
        val userNow = prefs.userState.first()
        val channels = shownChannels
        // Which playlist the channels come from (so "171,518 channels" can be told apart: one huge
        // playlist, or several), and how full the app's memory is to begin with.
        run {
            val counts = all.groupingBy { it.sourceId }.eachCount()
            LIVE_REPORT.add("Playlists: " + counts.entries.sortedByDescending { it.value }.joinToString { "${it.key.take(12)} ${it.value}" })
            val rt = Runtime.getRuntime()
            LIVE_REPORT.add("Memory before matching: ${(rt.totalMemory() - rt.freeMemory()) / 1048576} of ${rt.maxMemory() / 1048576} MB")
        }
        val now = System.currentTimeMillis()
        val windowStart = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val futureMs = settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR
        val windowEnd = now + futureMs

        // Hand-picked guides (long-press > Change EPG) win over automatic matching.
        // Only the hand-picked keys are looked up (not a set of every channel's key).
        val overrides = userNow.epgOverrides.let { picked ->
            if (picked.isEmpty()) emptyMap()
            else {
                val present = HashSet<String>()
                channels.forEach { if (it.key in picked) present += it.key }
                picked.filterKeys { it in present }
            }
        }

        // Filled only when there's a guide to match.
        var byTvgId = GuideMatchIndex(channels, if (targets.isEmpty()) 0 else channels.size)
        var byName = GuideMatchIndex(channels, if (targets.isEmpty()) 0 else channels.size)
        val automaticRead = BackgroundWork.isAutomaticUpdate()
        val paceParser = automaticRead && com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier
        var indexed = 0
        // No guide can use these indexes when this setup has no EPG sources.
        // Add-on lists with guide matching switched off: their channels only get listings that
        // were picked by hand (they have no guide ids, so name matching is all they'd get).
        val noNameMatch = nameMatchOff()
        if (targets.isNotEmpty()) channels.forEachIndexed { place, c ->
            // Only Nuvio-created 24/7 channels play a locally saved schedule and skip EPG
            // matching. Provider channels with "24/7" names/groups still match normally.
            if (c.isLocalSeries()) return@forEachIndexed
            if (++indexed % 2000 == 0) {
                checkpoint()
                if (automaticRead && !protectPlayback) BackgroundWork.holdWhileOnDemandPlayingBlocking()
            }
            if (c.key in overrides) return@forEachIndexed
            // An add-on channel's own id: its list's own guide (when it has one) lists it under that.
            val addonId = if (!c.compactHttpLink && c.tvgId.isNullOrBlank()) AddonChannels.channelId(c.url) else null
            if (addonId != null) {
                byTvgId.add(addonId.lowercase(), place)
                // Guide matching off: only the add-on's own guide (by id), no matching by name.
                if (c.sourceId in noNameMatch) return@forEachIndexed
                val tvgKey = normalize(c.tvgName ?: "")
                if (tvgKey.isNotEmpty()) byName.add(tvgKey, place)
                normalize(c.name).takeIf { it.isNotEmpty() && it != tvgKey }?.let { byName.add(it, place) }
                return@forEachIndexed
            }
            if (c.sourceId in noNameMatch) return@forEachIndexed
            c.tvgId?.lowercase()?.let { byTvgId.add(it, place) }
            // Each channel goes into a name's list once, even when its names read the same.
            val tvgKey = normalize(c.tvgName ?: "")
            if (tvgKey.isNotEmpty()) byName.add(tvgKey, place)
            // Most playlists give both names the same text: cleaned up once.
            val nameKey = if (c.name == c.tvgName) tvgKey else normalize(c.name)
            if (nameKey.isNotEmpty() && nameKey != tvgKey) byName.add(nameKey, place)
            // The tvg-id read as a name ("GloboSP.br" ~ a guide channel called "Globo SP").
            c.tvgId?.let { idName(it) }?.takeIf { it.length >= 3 && it != tvgKey && it != nameKey }?.let { k ->
                byName.add(k, place)
            }
        }

        checkpoint()
        byTvgId.seal()
        byName.seal()
        run {
            val rt = Runtime.getRuntime()
            LIVE_REPORT.add("Memory after indexing channels: ${(rt.totalMemory() - rt.freeMemory()) / 1048576} of ${rt.maxMemory() / 1048576} MB")
        }

        // What an earlier run left when it was interrupted (the app closed mid-update) is marked for
        // clearing up; the deleting itself happens in the background, after the guide is on screen.
        guideDb.tidy()

        /**
         * One guide file as far as matching goes: its channel list, what's known about each guide
         * channel kept from it, and which of its guide channels the playlist channels could use.
         */
        class GuideRead(
            val target: EpgTarget,
            val order: Int,
            val entries: List<EpgChannelEntry>,
            val meta: Map<String, EpgDatabase.StagedMeta>,
            val idHits: Map<String, GuideMatchIndex.Hits>,
            val nameHits: Map<String, GuideMatchIndex.Hits>,
            val reused: Boolean,
            /** Logos of the guide channels kept after [slim] (the full channel list is let go). */
            val icons: Map<String, String> = emptyMap()
        )
        /**
         * Once a guide's report is written, only what picking between guides needs is kept from
         * it: the counts and logos of the guide channels that matched or were picked by hand. Its
         * whole channel list (tens of thousands of names and logo links on big guides) used to
         * stay in memory while the next guide was read, which left the second guide no room.
         */
        fun slim(read: GuideRead): GuideRead {
            val needed = HashSet<String>((read.idHits.size + read.nameHits.size) * 2 + 16)
            needed += read.idHits.keys
            needed += read.nameHits.keys
            overrides.values.forEach { if (it.sourceId == read.target.fileId) needed += it.xmltvId }
            val icons = HashMap<String, String>()
            read.entries.forEach { e -> if (e.id in needed) e.icon?.takeIf { it.isNotBlank() }?.let { icons[e.id] = it } }
            val meta = HashMap<String, EpgDatabase.StagedMeta>(needed.size * 2)
            needed.forEach { id -> read.meta[id]?.let { meta[id] = it } }
            return GuideRead(read.target, read.order, emptyList(), meta, read.idHits, read.nameHits, read.reused, icons)
        }
        // What a guide's stored listings depend on besides the file itself: the hours kept.
        val windowStamp = "|${settings.epgPastHours}|${settings.epgFutureDays}"

        /**
         * A guide file's listings, in the guide database: used as they are when the file was
         * already read in and nothing it depends on has changed, otherwise read in now. Not a
         * suspending function on purpose: a read is written in one go, on one thread.
         * [force]: read the file even if its stored copy looks up to date.
         */
        val skippedThisPass = HashSet<String>()
        fun readGuide(order: Int, target: EpgTarget, force: Boolean): GuideRead? {
            checkpoint()
            val file = epgFile(target.fileId)
            val src = target.fileId
            val stamp = targetStamp(target) + windowStamp
            val pinnedIds = overrides.values.filter { it.sourceId == target.fileId }.mapTo(HashSet()) { it.xmltvId }
            // A guide channel's matches point into the playlist index (no copy each); only a guide
            // channel matched through more than one name gets a merged list.
            val idHits = HashMap<String, GuideMatchIndex.Hits>()
            val nameHits = HashMap<String, GuideMatchIndex.Hits>()
            fun <T> matchList(xmlChannels: Iterable<T>, idOf: (T) -> String, namesOf: (T) -> List<String>) {
                xmlChannels.forEachIndexed { index, channel ->
                    if (index % 256 == 0) checkpoint()
                    val id = idOf(channel)
                    val names = namesOf(channel)
                    byTvgId[id.lowercase()]?.let { addHit(idHits, id, it) }
                    // Names match only within the same country: "AT| TV1" isn't Bulgaria's "TV1.bg".
                    val theirs = guideCountry(id)
                    (names.map { normalize(it) } + normalize(id) + idName(id)).distinct().forEach { k ->
                        byName[k]?.let { l ->
                            sameCountry(l, theirs)?.let { ok -> addHit(nameHits, id, ok) }
                        }
                    }
                }
            }
            // A guide with no channel list: a guide channel is wanted when a playlist channel could
            // use it (the same id / name test the matching uses) or it's picked by hand.
            fun wantedUnlisted(id: String): Boolean =
                id.lowercase() in byTvgId || normalize(id) in byName || idName(id) in byName || id in pinnedIds
            fun done(entries: List<EpgChannelEntry>, meta: Map<String, EpgDatabase.StagedMeta>, reused: Boolean): GuideRead {
                if (idHits.isEmpty() && nameHits.isEmpty()) {
                    // Guide had no <channel> list before programs: match program channel ids directly.
                    meta.keys.forEach { id ->
                        byTvgId[id.lowercase()]?.let { addHit(idHits, id, it) }
                        (byName[normalize(id)] ?: byName[idName(id)])?.let { l ->
                            sameCountry(l, guideCountry(id))?.let { ok -> addHit(nameHits, id, ok) }
                        }
                    }
                }
                return GuideRead(target, order, entries, meta, idHits, nameHits, reused)
            }
            /**
             * The guide channels wanted from a guide whose shows came before any channel list:
             * every channel id it mentions that a playlist channel could use, plus hand-picked ones.
             */
            fun wantedUnlistedFrom(ids: Collection<String>): Set<String> = ids.filterTo(HashSet()) { wantedUnlisted(it) } + pinnedIds
            /**
             * The stored copy's channel list, and the guide channels wanted from it now: worked out
             * exactly the way a read of the file works them out (from the channels it lists before
             * its first show, which also fills in the matches; or by id alone when it lists none).
             */
            fun stored(state: EpgDatabase.SourceState): Pair<List<EpgChannelEntry>, Set<String>>? {
                val list = runCatching { guideDb.sourceChannels(src) }.getOrNull() ?: return null
                val entries = list.map { (id, names, icon) -> EpgChannelEntry(id, names, icon) }
                idHits.clear(); nameHits.clear()
                val wanted = if (state.listed > 0) {
                    matchList(entries.subList(0, state.listed.coerceAtMost(entries.size)), { it.id }, { it.names })
                    idHits.keys + nameHits.keys + pinnedIds
                } else {
                    val extra = runCatching { guideDb.sourceExtraIds(src) }.getOrNull() ?: return null
                    wantedUnlistedFrom(entries.map { it.id } + extra)
                }
                return entries to wanted
            }
            /** Reading the file didn't work out: what was stored from it before is kept in use. */
            fun fallBack(): GuideRead? {
                val state = runCatching { guideDb.sourceState(src) }.getOrNull() ?: return null
                val (entries, _) = stored(state) ?: return null
                LIVE_REPORT.add("Guide \"${target.name}\": kept the listings stored from it before")
                return done(entries, state.meta, reused = true)
            }

            if (!file.exists()) {
                LIVE_REPORT.add("Guide \"${target.name}\": no file downloaded yet")
                return fallBack()
            }
            val runtime = Runtime.getRuntime()
            fun usedHeap() = runtime.totalMemory() - runtime.freeMemory()
            val memoryGate = GuideMemoryGate(
                maxBytes = liveTvHeapBytes(),
                usedBytes = ::usedHeap,
                cleanUp = { System.gc() },
                report = { LIVE_REPORT.add("Guide \"${target.name}\": $it") }
            )
            fun deferForMemory(stage: String): GuideRead? {
                LIVE_REPORT.add("Guide \"${target.name}\" skipped $stage: memory nearly full (${usedHeap() / 1048576} of ${runtime.maxMemory() / 1048576} MB)")
                guideRetryNeeded = true
                skippedThisPass += src
                pendingGuideSources += src
                tooLargeGuide = target.name
                if (protectPlayback) {
                    setStatus(loading = true, message = statusText(R.string.iptv_repository_status_guide_memory_skipped, target.name), loud = false)
                    throw GuideMemoryDeferred()
                }
                val kept = fallBack()
                setStatus(loading = true, message = statusText(R.string.iptv_repository_status_guide_memory_skipped, target.name), loud = kept == null)
                return kept
            }
            val before = runCatching { guideDb.sourceState(src) }.getOrNull()
            if (!force) {
                val state = before
                if (state != null && state.stamp == stamp) {
                    // The file had more days than were kept, and that was a while ago: reading it
                    // again brings the later days in (the days kept count from when it's read).
                    val cutShort = (state.meta.values.maxOfOrNull { it.lastStop } ?: 0L) >= state.made + futureMs - HOUR
                    val old = cutShort && now - state.made > REUSE_MAX_AGE_MS
                    val got = if (old) null else stored(state)
                    if (got != null) {
                        val (entries, wanted) = got
                        val missing = wanted.count { it !in state.meta }
                        if (missing == 0) {
                            LIVE_REPORT.add("Guide \"${target.name}\": file unchanged, used the listings stored before (${state.meta.count { it.value.count > 0 }} guide channels)")
                            return done(entries, state.meta, reused = true)
                        }
                        LIVE_REPORT.add("Guide \"${target.name}\": file unchanged, but $missing more of its channels are needed now: reading it again")
                    } else if (old) {
                        LIVE_REPORT.add("Guide \"${target.name}\": file unchanged, read again for its later days")
                    }
                    idHits.clear(); nameHits.clear()
                }
            }

            // Memory nearly full (a huge playlist): reading another guide would freeze the
            // app, so it's left for later and the report says so.
            if ((protectPlayback || order > 0) && !memoryGate.roomToStart()) return deferForMemory("before reading")
            val parseCheckpoint: () -> Unit = {
                checkpoint()
                if (protectPlayback && !memoryGate.roomToContinue()) throw GuideMemoryDeferred()
            }
            // How far through each guide file it is, so a big guide doesn't look frozen.
            val fileSize = file.length().coerceAtLeast(1L)
            var shownAt = 0L
            val showProgress: (Long) -> Unit = { bytes ->
                val at = System.currentTimeMillis()
                if (at - shownAt > 750) {
                    shownAt = at
                    setStatus(loading = true, message = readingGuideMessage(target.name, order + 1, targets.size, (bytes * 100 / fileSize).coerceIn(0, 99)))
                }
            }
            setStatus(loading = true, message = readingGuideMessage(target.name, order + 1, targets.size))
            val readStart = System.currentTimeMillis()
            val writer = runCatching { guideDb.startSource(src) }
                .onFailure { Log.w(TAG, "Couldn't start storing ${target.name}", it) }.getOrNull()
            if (writer == null) { LIVE_REPORT.add("Guide \"${target.name}\": couldn't be stored"); return fallBack() }
            var selected: Set<String>? = null
            var listed = 0
            // Guide channels no playlist channel used last time (another guide was the better
            // pick): their shows are only counted, not stored, so they aren't written and deleted
            // again at every update. If one becomes the pick, the file is read once more for it.
            val countOnly: Set<String> =
                if (force || before == null) emptySet()
                else before.meta.filterValues { !it.hasRows && it.count > 0 }.keys - pinnedIds
            var batches = 0
            val parsed = runCatching {
                openMaybeGzip(file, showProgress).use { input ->
                    XmltvParser.parse(
                        input, windowStart, windowEnd,
                        // No channel list in this guide: keep only shows for channels the matching
                        // can use (the same id / name test) or picked by hand.
                        keepUnlisted = { id -> wantedUnlisted(id) },
                        // Each channel's shows go to the database as soon as they're read, with
                        // this guide's own time shift applied as they're stored.
                        onPrograms = { xid, list ->
                            checkpoint()
                            // The staging writer owns this thread. Yield a short timeslice without
                            // suspending its transaction or delaying playback/visible guide reads.
                            if (paceParser && ++batches % 64 == 0 && !manualQueued.value && BackgroundWork.remoteInputActive()) {
                                Thread.sleep(4)
                            }
                            writer.add(xid, cleanListings(list).shiftedBy(target.shiftMs), { isPlaceholder(it) }, keepRows = xid !in countOnly)
                        },
                        checkpoint = parseCheckpoint,
                        selectChannels = { xmlChannels ->
                            matchList(xmlChannels.values, { it.id }, { it.displayNames })
                            if (xmlChannels.isEmpty()) null
                            else (idHits.keys + nameHits.keys + pinnedIds).also { selected = it; listed = xmlChannels.size }
                        }
                    )
                }
            }.onFailure {
                writer.abort()
                if (it is GuideMemoryDeferred) return deferForMemory("part-way through reading")
                if (it is CancellationException) throw it
                Log.w(TAG, "EPG parse ${target.name} failed", it)
                if (isStorageFull(it)) {
                    LIVE_REPORT.add("Guide \"${target.name}\": storage full while storing it (${runCatching { baseDir.usableSpace / 1048576 }.getOrDefault(-1)} MB free); kept the listings from before")
                    LiveTvNotice.show(statusText(R.string.iptv_repository_status_guide_update_failed, target.name, statusText(R.string.iptv_repository_status_storage_full_short)))
                    return fallBack()
                }
                val start = runCatching {
                    openMaybeGzip(file).use { inp -> String(inp.readNBytesCompat(120), Charsets.UTF_8) }
                }.getOrDefault("").replace(Regex("\\s+"), " ").trim()
                LIVE_REPORT.add("Guide \"${target.name}\" couldn't be read (${it.message?.take(140) ?: it.javaClass.simpleName}); ${file.length() / 1024} KB starting \"$start\"")
            }.getOrNull() ?: return fallBack()
            parsed.error?.let { err ->
                LIVE_REPORT.add("Guide \"${target.name}\" is broken at $err. Kept what was read before that.")
            }
            val entries = if (parsed.channels.isNotEmpty()) {
                parsed.channels.values.map { EpgChannelEntry(it.id, it.displayNames, it.icon) }
            } else {
                // No channel list: every channel the shows mention (kept or not), for Change EPG.
                parsed.programChannelIds.map { EpgChannelEntry(it, emptyList(), null) }
            }
            // Every guide channel this read looked for, with or without shows in the days kept: the
            // next update works out the same list from the stored copy, so the file isn't read
            // again just for a guide channel that has nothing.
            val listedIds = entries.mapTo(HashSet()) { it.id }
            val extraIds = if (selected == null) parsed.programChannelIds.filter { it !in listedIds } else emptyList()
            val kept = selected ?: wantedUnlistedFrom(listedIds + extraIds)
            // A guide file broken part-way (cut off, bad characters) is still used for what it has,
            // but not when the listings stored from it before reach further ahead: a short broken
            // copy then replaced a good one, leaving channels with empty guides for days.
            if (parsed.error != null && before != null) {
                val (newCount, newLast) = writer.progress()
                val oldLast = before.meta.values.maxOfOrNull { if (it.hasRows) it.lastStop else 0L } ?: 0L
                val oldCount = before.meta.values.sumOf { if (it.hasRows) it.count.toLong() else 0L }
                if (oldLast > now && oldLast > newLast && newCount < oldCount) {
                    writer.abort()
                    LIVE_REPORT.add("Guide \"${target.name}\": the new copy is broken and has less in it ($newCount listings) than the one stored before ($oldCount); kept the stored one")
                    return fallBack()
                }
            }
            val meta = runCatching {
                parseCheckpoint()
                writer.finish(stamp, entries.map { Triple(it.id, it.names, it.icon) }, kept, listed, extraIds, keepFrom = windowStart, isPlaceholder = { isPlaceholder(it) })
            }
                .onFailure {
                    writer.abort()
                    if (it is GuideMemoryDeferred) return deferForMemory("before saving")
                    if (it is CancellationException) throw it
                    Log.w(TAG, "Couldn't store ${target.name}", it)
                    if (isStorageFull(it)) {
                        LIVE_REPORT.add("Guide \"${target.name}\": storage full while saving it; kept the listings from before")
                        LiveTvNotice.show(statusText(R.string.iptv_repository_status_guide_update_failed, target.name, statusText(R.string.iptv_repository_status_storage_full_short)))
                    }
                }
                .getOrNull() ?: run { LIVE_REPORT.add("Guide \"${target.name}\": couldn't be stored"); return fallBack() }
            LIVE_REPORT.add(
                "Guide \"${target.name}\": read and stored in ${(System.currentTimeMillis() - readStart) / 1000} s " +
                    "(${meta.values.sumOf { if (it.hasRows) it.count else 0 }} listings" +
                    (if (countOnly.isEmpty()) ")" else ", ${meta.values.sumOf { if (it.hasRows) 0 else it.count }} more not needed)")
            )
            return done(entries, meta, reused = false)
        }

        val reads = LinkedHashMap<String, GuideRead>()
        val orderedTargets = targets.withIndex().sortedBy { it.value.fileId !in pendingGuideSources }
        for ((order, target) in orderedTargets) {
            if (automaticRead) BackgroundWork.awaitRemoteIdle(manualQueued)
            val src = target.fileId
            val read = readGuide(order, target, force = src in pendingForcedGuideSources)
            if (src !in skippedThisPass) {
                pendingGuideSources.remove(src)
                pendingForcedGuideSources.remove(src)
            }
            if (read == null) continue
            reads[target.fileId] = read
            val meta = read.meta
            val entries = read.entries
            setStatus(loading = true, message = matchingGuideMessage(target.name, order + 1, targets.size))
            // How far ahead this guide's listings actually go (the file's own last show), so a
            // guide that stops early can be told apart from the app cutting it short.
            run {
                val lastStop = meta.values.maxOfOrNull { it.lastStop } ?: 0L
                // A guide whose listings have all run out: the next download asks for the whole
                // file (not "only if changed"), in case a cache keeps answering "not changed".
                if (lastStop in 1 until System.currentTimeMillis()) {
                    val file = epgFile(target.fileId)
                    runCatching { File(file.parentFile, file.name + ".meta").delete() }
                }
                if (lastStop > 0) {
                    val fmt = java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.getDefault())
                    val hours = ((lastStop - System.currentTimeMillis()) / HOUR).coerceAtLeast(0)
                    LIVE_REPORT.add(
                        "Guide \"${target.name}\": listings until ${fmt.format(java.util.Date(lastStop))} " +
                            "(about $hours hours ahead; set to ${settings.epgFutureDays} days)"
                    )
                }
            }
            var count = 0
            read.idHits.keys.forEach { id -> count += meta[id]?.count?.coerceAtLeast(0) ?: 0 }
            read.nameHits.keys.forEach { id -> count += meta[id]?.count?.coerceAtLeast(0) ?: 0 }
            // What this guide matched, and when it's nothing, a few ids from each side, so a
            // "0 programs matched" can be told apart: ids that don't line up, a guide with no
            // listings for these days, or no channels left to match.
            run {
                val rt = Runtime.getRuntime()
                LIVE_REPORT.add("  memory after \"${target.name}\": ${(rt.totalMemory() - rt.freeMemory()) / 1048576} of ${rt.maxMemory() / 1048576} MB")
            }
            val matchedChannels = java.util.BitSet(channels.size).also { places ->
                read.idHits.values.forEach { l -> l.forEachPlace { places.set(it) } }
                read.nameHits.values.forEach { l -> l.forEachPlace { places.set(it) } }
            }.cardinality()
            LIVE_REPORT.add(
                "Guide \"${target.name}\": ${entries.size} guide channels, ${meta.count { it.value.count > 0 }} with listings kept; " +
                    "matched ${read.idHits.size} by id, ${read.nameHits.size} by name → $matchedChannels channels, $count listings"
            )
            // Most of the guide left unmatched: a few names from each side, so it's clear why.
            if (count > 0 && entries.size >= 20 && read.idHits.size + read.nameHits.size < entries.size / 5) {
                val hit = read.idHits.keys + read.nameHits.keys
                val guideSide = entries.asSequence().filter { it.id !in hit }.take(4).joinToString { e -> e.id + (e.names.firstOrNull()?.let { " ($it)" } ?: "") }
                val ourSide = channels.asSequence().filter { it.tvgId?.isNotBlank() == true }.take(4).joinToString { "${it.tvgId} (${it.name})" }
                LIVE_REPORT.add("Guide \"${target.name}\" mostly unmatched: guide has [$guideSide], playlist has [$ourSide]")
            }
            if (count == 0) {
                val guideIds = entries.take(3).joinToString { it.id }
                val ourIds = channels.asSequence().mapNotNull { it.tvgId?.takeIf { id -> id.isNotBlank() } }.take(3).joinToString()
                val totalListings = meta.values.sumOf { it.count }
                LIVE_REPORT.add(
                    "Guide \"${target.name}\" matched nothing: guide ids like [$guideIds], playlist tvg-ids like [$ourIds], " +
                        "$totalListings listings in the guide between ${settings.epgPastHours} h ago and ${settings.epgFutureDays} days ahead"
                )
            }
            if (target.sourceId != null) {
                prefs.updateEpgSources { l -> l.map { if (it.id == target.sourceId) it.copy(programCount = count) else it } }
            }
            reads[target.fileId] = slim(read)
        }

        // Every guide is looked at; each channel keeps its best candidate:
        //   1. real listings beat placeholder listings ("Programming", "No information", …)
        //   2. a tvg-id match beats a name match
        //   3. then the one that goes further ahead, then the earlier guide in the list
        // so a guide full of placeholders can't hide real listings from another guide.
        // A fill-in country guide (CountryGuides) only offers channels of its own country, and a
        // channel any other guide covers keeps that guide's pick.
        data class Candidate(val score: Long, val sourceId: String, val xmltvId: String, val fallback: Boolean = false)
        fun choose(): HashMap<String, Candidate> {
            val best = HashMap<String, Candidate>()
            for (read in reads.values.sortedBy { it.order }) {
                checkpoint()
                val fallbackCountry = read.target.fallbackCountry
                fun offer(xmlId: String, chans: GuideMatchIndex.Hits, idMatch: Boolean) {
                    val m = read.meta[xmlId] ?: return
                    if (m.count <= 0) return
                    val real = m.placeholders * 10 < m.count * 8
                    // Higher is better; then more days ahead, then the guide's position.
                    val score = guideRank(real, idMatch, m.lastStop, read.order)
                    // The UHD edition has a programme of its own, mostly pauses: no guide for the HD channel while it has another.
                    val forUhd = if (isUhd(xmlId)) guideRank(false, idMatch, m.lastStop, read.order) else score
                    chans.forEach { c ->
                        if (!guideFor(read.target.fileId, c.sourceId)) return@forEach // switched off for its playlist
                        if (fallbackCountry != null && CountryGuides.countryOf(c.name, c.tvgId) != fallbackCountry) return@forEach
                        val cur = best[c.key]
                        val fallback = fallbackCountry != null
                        // A fill-in only takes a channel no ordinary guide has; otherwise the best score wins.
                        val own = if (isUhd(c.name)) score else forUhd
                        val wins = cur == null || (!fallback && cur.fallback) || (fallback == cur.fallback && own > cur.score)
                        if (wins) best[c.key] = Candidate(own, read.target.fileId, xmlId, fallback)
                    }
                }
                read.idHits.forEach { (xmlId, chans) -> offer(xmlId, chans, idMatch = true) }
                read.nameHits.forEach { (xmlId, chans) -> offer(xmlId, chans, idMatch = false) }
            }
            return best
        }
        var best = choose()
        // A guide channel that's now the pick (or picked by hand) but whose listings weren't kept,
        // because no channel used it last time: its guide file is read once more to get them.
        run {
            val again = LinkedHashMap<String, Int>()
            fun check(src: String, xid: String) {
                val m = reads[src]?.meta?.get(xid) ?: return
                if (!m.hasRows && m.count > 0) again[src] = (again[src] ?: 0) + 1
            }
            best.values.forEach { check(it.sourceId, it.xmltvId) }
            overrides.values.forEach { if (!it.isNone) check(it.sourceId, it.xmltvId) }
            if (again.isNotEmpty()) {
                again.forEach { (src, n) ->
                    // The fallback already retained its rows. Re-entering the same
                    // source now would immediately repeat the memory check and GC.
                    if (src in skippedThisPass) return@forEach
                    val old = reads[src] ?: return@forEach
                    LIVE_REPORT.add("Guide \"${old.target.name}\": read again, $n channel(s) use listings from it that weren't kept")
                    readGuide(old.order, old.target, force = true)?.let { reads[src] = slim(it) }
                }
                best = choose()
            }
        }

        val auto = HashMap<String, EpgAssignment>()
        best.forEach { (key, c) -> auto[key] = EpgAssignment(c.sourceId, c.xmltvId) }
        best.clear()
        // Unassigned in Assign EPG: no guide for these channels, automatic match included.
        val unassigned = overrides.filterValues { it.isNone }.keys
        unassigned.forEach { key -> auto.remove(key) }
        // A re-read must never leave the guide worse off than it was. A provider's guide file
        // that's still being filled in matches almost nothing, and storing that replaced a guide
        // that worked (and the next update read the same half-empty file again). So when this
        // read loses more than half of the channels the stored guide had, it's not stored and the
        // working guide stays. Only channels still in the playlists, matched automatically, from
        // a guide that's still on for them, are counted, so deleting channels or playlists or
        // switching a guide off never trips it. A guide that really did shrink is taken on the
        // third update in a row that finds it the same way.
        run {
            val sourceOf = channels.associate { it.key to it.sourceId }
            val liveFiles = reads.keys
            // Add-on lists with name matching switched off lose their name matches on purpose.
            val nameOff = nameMatchOff()
            val before = _autoMatches.value.count { (key, m) ->
                val src = sourceOf[key]
                src != null && src !in nameOff && key !in overrides && m.sourceId in liveFiles && guideFor(m.sourceId, src)
            }
            val after = auto.keys.count { key -> key !in overrides && sourceOf[key].let { it != null && it !in nameOff } }
            if (before >= MIN_GUIDE_FOR_COLLAPSE_CHECK && after * 2 < before) {
                // Counted once per new guide download (the fingerprint holds each guide file's
                // stamp), not once per app start that reads the same file again.
                val fp = guideFingerprint(settings, targets)
                val last = readGuideCollapse()
                val seen = if (last?.first == fp) last.second else (last?.second ?: 0) + 1
                if (guideReadCollapsed(before, after, seen)) {
                    writeGuideCollapse(fp, seen)
                    LIVE_REPORT.add(
                        "Guide: kept the stored guide — this read matched $after channels against the $before it had " +
                            "(the guide file is probably still being filled in; seen $seen time(s))"
                    )
                    return@withContext
                }
                LIVE_REPORT.add("Guide: matched $after channels against $before in $seen guide downloads in a row, so the smaller guide is used")
            }
            clearGuideCollapse()
        }
        checkpoint()
        _autoMatches.value = auto
        // Assign EPG's lists: only kept in memory while a picker that shows them is open.
        // (Read back from the stored guide: the guides' full channel lists aren't kept during matching.)
        if (listsWanted) runCatching { sourceListsFromDb(targets) }
            .onFailure { Log.w(TAG, "Couldn't get the guides' channel lists", it) }
            .getOrNull()?.let { if (listsWanted) _epgSources.value = it }
        // Each channel's logo in the guide it's matched to (or assigned), for playlists that
        // prefer the guide's logos, and for channels whose playlist has none.
        val iconsBySource = reads.values.associate { read -> read.target.fileId to read.icons }
        val logos = HashMap<String, String>()
        auto.forEach { (key, a) -> iconsBySource[a.sourceId]?.get(a.xmltvId)?.let { logos[key] = it } }
        overrides.forEach { (key, a) -> iconsBySource[a.sourceId]?.get(a.xmltvId)?.let { logos[key] = it } }
        // Matching is done: its indexes and the guides' read results are let go before the guide
        // is stored and read back.
        val readCount = reads.size
        val reusedCount = reads.values.count { it.reused }
        reads.clear()
        byTvgId = GuideMatchIndex(emptyList())
        byName = GuideMatchIndex(emptyList())
        _epgLogos.value = logos
        saveEpgLogos(logos)
        epgDetailsPending = false
        // The guide shown: each channel pointed at its guide channel (the automatic pick, or the
        // hand-picked one), with the playlist's tvg-shift for it. Nothing is copied.
        val tvgShifts = channels.filter { it.tvgShiftMinutes != 0 }.associate { it.key to it.tvgShiftMinutes * 60_000L }
        if (tvgShifts.isNotEmpty()) LIVE_REPORT.add("Guide: ${tvgShifts.size} channels moved by the playlist's tvg-shift")
        val links = HashMap<String, EpgDatabase.GuideLink>(auto.size + overrides.size)
        auto.forEach { (key, a) -> links[key] = EpgDatabase.GuideLink(a.sourceId, a.xmltvId, tvgShifts[key] ?: 0L) }
        overrides.forEach { (key, a) -> if (!a.isNone) links[key] = EpgDatabase.GuideLink(a.sourceId, a.xmltvId, tvgShifts[key] ?: 0L) }
        val storeStart = System.currentTimeMillis()
        val stored = runCatching {
            val fp = guideFingerprint(settings, targets)
            guideDb.applyGuide(fp, links, auto, guideParts(settings, targets, fp), targets.map { it.fileId })
        }.onFailure { Log.w(TAG, "Couldn't store the guide", it) }.isSuccess
        LIVE_REPORT.add(
            "Guide: ${links.size} channels pointed at their guide in ${System.currentTimeMillis() - storeStart} ms" +
                " ($reusedCount of $readCount guide files used as stored, ${readCount - reusedCount} read)"
        )
        if (stored) {
            // Rebuilding the persistent guide must not implicitly expand the display cache.
            val at = guideClock()
            val unconstrained = memoryLimits().backgroundGuideChannels == Int.MAX_VALUE
            val deferDisplay = windowedGuide || PlaybackMemory.compact.value
            val priority = if (deferDisplay) emptyList() else readPriorityKeys()
            val live = if (deferDisplay) emptySet() else liveGuideKeys()
            val token = rangeMutex.withLock {
                // A stored guide still being put on screen from before this update is dropped.
                val t = guideShowing.incrementAndGet()
                rangeBusy.set(if (windowedGuide) 0 else t)
                browseRangeJob?.cancel()
                fullRangeJob?.cancel()
                guideRangeCache.clear()
                guideNowNext.clear()
                expandingGuide = false
                fullRangeChannels.clear()
                t
            }
            var released = false
            try {
                val request = if (deferDisplay) null else rangeMutex.withLock {
                    if (token != guideShowing.get()) return@withLock null
                    val liveNow = liveGuideKeys()
                    val ordered = selectionOrder(liveNow, cachedPriorityKeys(priority))
                    val active = activeUnderLock(liveNow, ordered)
                    guideNowNext.retainKeys(active)
                    val selected = ordered.filter { it in active }
                    if (selected.isEmpty()) null else guideNowNext.request(selected, at).takeIf { it.keys.isNotEmpty() }
                }
                val window: Map<String, List<EpgProgram>>? = when {
                    deferDisplay -> null
                    request == null -> emptyMap()
                    unconstrained -> try {
                        withSeriesNowNext(guideDb.nowNext(at), at, live)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        failNowNext(request)
                        throw cancelled
                    } catch (failure: Exception) {
                        Log.w(TAG, "Couldn't read the guide back", failure)
                        failNowNext(request)
                        null
                    }
                    else -> readNowNext(request, at, generation = token)
                }
                var stale = false
                rangeMutex.withLock {
                    if (token != guideShowing.get()) {
                        if (request != null) guideNowNext.fail(request)
                        stale = true
                        rangeBusy.compareAndSet(token, 0)
                        released = true
                        return@withLock
                    }
                    // Reconcile current demand after the read so a visible channel that appeared
                    // during it is not dropped by this baseline publication.
                    val compact = PlaybackMemory.compact.value
                    val defer = window == null || compact
                    val liveNow = if (defer) emptySet() else liveGuideKeys()
                    val activeNow = if (compact || defer) emptySet()
                        else activeUnderLock(liveNow, selectionOrder(liveNow, cachedPriorityKeys(priority)))
                    if (!defer) guideNowNext.retainKeys(activeNow)
                    if (!defer && request != null && window != null) guideNowNext.record(request, window)
                    partialGuide.value = defer
                    syncConfirmedEmptyUnderLock()
                    rangeBusy.set(0)
                    released = true
                    when {
                        defer -> _programs.value = emptyMap()
                        // Ordinary all-channel baseline path on unconstrained devices.
                        unconstrained -> _programs.value = window ?: emptyMap()
                        else -> publishGuideBase(guideNowNext.programs(), emptyMap())
                    }
                }
                if (!stale) {
                    lightPrograms = true
                    browseRangeJob?.cancel()
                    fullRangeJob?.cancel()
                    _guideGeneration.value++
                    guideInDb = true
                    storedGuideMode.value = true
                    saveSkipped(skipped)
                    if (skipped.isNotEmpty()) LIVE_REPORT.add("Guide: ${skipped.size} hidden channels left out")
                    scheduleCompact()
                }
            } finally {
                if (!released) rangeBusy.compareAndSet(token, 0)
            }
        } else {
            // Not stored: what was on screen before stays until the next update.
            LIVE_REPORT.add("Guide couldn't be stored: the guide stays as it was until the next update")
        }
    }

    /** Adds [chans] to a guide channel's matches (each channel once). The index itself is never changed. */
    private fun addHit(hits: HashMap<String, GuideMatchIndex.Hits>, id: String, chans: GuideMatchIndex.Hits) {
        hits[id] = hits[id]?.plus(chans) ?: chans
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
        val halfDaysAhead = ((lastStop - System.currentTimeMillis()).coerceAtLeast(0L) / (12 * HOUR)).coerceAtMost(999L)
        return (if (real) 4_000_000L else 0L) + (if (idMatch) 2_000_000L else 0L) + halfDaysAhead * 1_000L - order
    }

    /**
     * Some guides add a long placeholder ("Programming", "No information") that overlaps the real
     * listings for the same time. Keep the real ones wherever they overlap.
     */
    private fun cleanListings(list: List<EpgProgram>): List<EpgProgram> {
        if (list.size < 2) return list
        // XMLTV normally arrives sorted with no overlap. In that case no sorting,
        // placeholder partition or replacement list is needed.
        var end = Long.MIN_VALUE
        var ordered = true
        for (program in list) {
            if (program.startMs < end || program.stopMs <= program.startMs) {
                ordered = false
                break
            }
            end = program.stopMs
        }
        if (ordered) return list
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
    private val placeholderCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun isPlaceholder(title: String): Boolean {
        if (placeholderCache.size > 50_000) placeholderCache.clear()
        return placeholderCache.getOrPut(title) { PLACEHOLDER_TITLES.matches(title.trim().lowercase()) }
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
                    .onFailure { Log.w(TAG, "Quick EPG change failed; full re-match", it) }
                    .getOrDefault(false)
                if (!quick) {
                    LIVE_REPORT.add("Assign EPG: guide channel lists not ready, so every guide was read")
                    setStatus(loading = true, message = statusText(R.string.iptv_repository_status_updating_guide))
                    buildPrograms(prefs.currentSettings(), collectEpgTargets())
                }
                _status.value = LiveTvStatus(loading = false, loadedOnce = true)
            }
        }
    }

    private suspend fun applyEpgChangesQuick(changes: Map<String, EpgAssignment?>): Boolean = withContext(Dispatchers.IO) {
        val settings = prefs.currentSettings()
        val targets = collectEpgTargets()
        val now = System.currentTimeMillis()
        val windowStart = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val windowEnd = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR
        val assigned = changes.filterValues { it != null && !it.isNone }.mapValues { it.value!! }

        // Back to automatic: possible matches, from the guides' channel lists.
        data class Cand(val order: Int, val sourceId: String, val xmltvId: String, val idMatch: Boolean)
        val autoBack = changes.filterValues { it == null }.keys
        val cands = HashMap<String, MutableList<Cand>>()
        if (autoBack.isNotEmpty()) {
            val lists = sourceListsFromDb(targets)
            if (lists.isEmpty()) return@withContext false
            val chans = _channels.value.filter { it.key in autoBack && !it.isLocalSeries() }
            targets.forEachIndexed { order, t ->
                val list = lists.firstOrNull { it.sourceId == t.fileId } ?: return@forEachIndexed
                chans.forEach { c ->
                    if (!guideFor(t.fileId, c.sourceId)) return@forEach // switched off for its playlist
                    val tvg = (c.tvgId?.takeIf { it.isNotBlank() } ?: AddonChannels.channelId(c.url))?.lowercase()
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
            if (!file.exists()) continue
            setStatus(loading = true, message = readingGuideMessage(target.name))
            val parsed = openMaybeGzip(file).use { input ->
                XmltvParser.parse(input, windowStart, windowEnd) { wanted }
            }
            programsBySource[sourceId] = if (target.shiftMs == 0L) parsed.programs
                else parsed.programs.mapValues { (_, l) -> l.shiftedBy(target.shiftMs) }
            iconsBySource[sourceId] = parsed.channels.mapNotNull { (id, ch) -> ch.icon?.takeIf { it.isNotBlank() }?.let { id to it } }.toMap()
        }

        val newPrograms = HashMap<String, List<EpgProgram>>()
        val newIcons = HashMap<String, String>()
        // For the stored guide: which guide channel each changed channel points at now, and those
        // guide channels' shows (in the guide's own times), in case they aren't stored yet.
        val newLinks = HashMap<String, EpgDatabase.GuideLink>()
        val newListings = HashMap<String, List<EpgProgram>>()
        val tvgShiftOf = _channels.value.filter { it.key in changes.keys && it.tvgShiftMinutes != 0 }
            .associate { it.key to it.tvgShiftMinutes * 60_000L }
        assigned.forEach { (key, a) ->
            val listings = cleanListings(programsBySource[a.sourceId]?.get(a.xmltvId).orEmpty())
            newPrograms[key] = listings.shiftedBy(tvgShiftOf[key] ?: 0L)
            newLinks[key] = EpgDatabase.GuideLink(a.sourceId, a.xmltvId, tvgShiftOf[key] ?: 0L)
            newListings[a.sourceId + "\u0000" + a.xmltvId] = listings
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
                newPrograms[key] = listings.shiftedBy(tvgShiftOf[key] ?: 0L)
                newLinks[key] = EpgDatabase.GuideLink(c.sourceId, c.xmltvId, tvgShiftOf[key] ?: 0L)
                newListings[c.sourceId + "\u0000" + c.xmltvId] = listings
                newAuto[key] = EpgAssignment(c.sourceId, c.xmltvId)
                iconsBySource[c.sourceId]?.get(c.xmltvId)?.let { newIcons[key] = it }
            }
        }

        val changed = changes.keys
        // Stored guide first (when the guide is kept in the database), then what's on screen.
        val rereadBase = guideInDb && !windowedGuide && rangeBusy.get() != 0 && !PlaybackMemory.compact.value
        val at = System.currentTimeMillis() - settings.epgOffsetMinutes * 60_000L
        val priority = readPriorityKeys()
        var token = guideShowing.get()
        var changedRequest: GuideNowNext.Request? = null
        rangeMutex.withLock {
            // No old-assignment cursor may republish rows after this remap or mark them covered.
            token = guideShowing.incrementAndGet()
            rangeBusy.set(if (rereadBase) token else 0)
            browseRangeJob?.cancel()
            fullRangeJob?.cancel()
            if (guideInDb) {
                val compact = PlaybackMemory.compact.value
                val windowedPartial = windowedGuide && partialGuide.value
                val fp = guideFingerprint(settings, targets)
                guideDb.setChannels(fp, changed, newLinks, newListings, { isPlaceholder(it) }, newAuto, guideParts(settings, targets, fp))
                val wanted: List<String> = if (windowedPartial) {
                    changed.filter { it in _programs.value || it in guideViewport.keys }
                } else emptyList()
                val remapped: Map<String, List<EpgProgram>> = if (!compact && wanted.isNotEmpty()) {
                    withSeriesNowNext(guideDb.nowNext(at, channels = wanted), at, wanted)
                } else emptyMap()
                val live = if (compact || windowedPartial) emptySet() else liveGuideKeys()
                val active = if (compact || windowedPartial) emptySet() else activeUnderLock(live, selectionOrder(live, priority))
                _programs.value = HashMap(_programs.value).apply {
                    changed.forEach { remove(it) }
                    remapped.forEach { (k, list) -> if (list.isNotEmpty()) put(k, list) }
                }
                guideRangeCache.removeAll(changed)
                guideNowNext.removeAll(changed)
                fullRangeChannels.removeAll(changed)
                if (!compact) {
                    if (windowedPartial) {
                        if (wanted.isNotEmpty()) {
                            val mapped = guideDb.mappedChannels(wanted).toMutableSet()
                            val series = seriesChannelMap()
                            for (key in wanted) if (key in series) mapped += key
                            guideNowNext.record(mapped, remapped, at)
                        }
                        publishGuideBase(guideNowNext.programs(), _programs.value)
                    } else {
                        guideNowNext.retainKeys(active)
                        publishGuideBase(guideNowNext.programs(), _programs.value)
                        if (!rereadBase && !partialGuide.value) {
                            // Read only changed keys that are in current demand; never the whole remapped set.
                            val due = changed.filter { it in active && it in live }
                            if (due.isNotEmpty()) {
                                changedRequest = guideNowNext.request(due, at).takeIf { it.keys.isNotEmpty() }
                            }
                        }
                    }
                }
            } else {
                val remapped = withSeriesNowNext(newPrograms, at, changed)
                _programs.value = HashMap(_programs.value).apply {
                    changed.forEach { remove(it) }
                    remapped.forEach { (k, list) -> if (list.isNotEmpty()) put(k, list) }
                }
                guideRangeCache.removeAll(changed)
                guideNowNext.removeAll(changed)
                fullRangeChannels.removeAll(changed)
            }
        }
        val request = changedRequest
        if (guideInDb && request != null) {
            val got = readNowNext(request, at, generation = token)
            if (got != null) {
                rangeMutex.withLock {
                    if (token != guideShowing.get()) {
                        guideNowNext.fail(request)
                        return@withLock
                    }
                    if (PlaybackMemory.compact.value || partialGuide.value) {
                        guideNowNext.fail(request)
                        return@withLock
                    }
                    val live = liveGuideKeys()
                    val active = activeUnderLock(live, selectionOrder(live, cachedPriorityKeys(priority)))
                    guideNowNext.retainKeys(active)
                    guideNowNext.record(request, got)
                    publishGuideBase(guideNowNext.programs())
                }
            }
        }
        _autoMatches.value = (_autoMatches.value - changed) + newAuto
        _guideGeneration.value++
        if (rereadBase) scope.launch(BackgroundWork.reads) {
          try {
            // A remap during startup invalidated its unfinished bulk read. Finish the bounded
            // active selection's now/next (the same selection rule), keeping the guide visible.
            fillDueBaseline(token, guideClock(), readPriorityKeys())
          } finally {
            if (rangeBusy.compareAndSet(token, 0)) {
                pendingRange?.let { (f, t) -> pendingRange = null; ensureRange(f, t) }
            }
          }
        }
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
                setStatus(loading = true, message = statusText(R.string.iptv_repository_status_updating_guide))
                buildPrograms(prefs.currentSettings(), collectEpgTargets())
                _status.value = LiveTvStatus(loading = false, loadedOnce = true)
            }
        }
    }

    // ---------------------------------------------------------------- IO helpers

    // Named by the playlist's id, made file-safe (see fileNameForId). The aggregate 24/7 playlist
    // is built from each profile's own definitions, so its file is kept per profile too.
    private fun playlistFile(id: String, profileId: Int = activeProfileId()): File {
        val name = if (id == SeriesChannels.AGGREGATE_ID) "${fileNameForId(id)}_p$profileId.m3u"
        else "${fileNameForId(id)}.m3u"
        return File(playlistDir, name)
    }
    /** An Xtream login's group names in the provider's order (see [PlaylistGroupOrder]). */
    private fun groupOrderFile(id: String) = File(playlistDir, "${fileNameForId(id)}.groups")
    /** Present for an add-on list that brings its own guide (found when the list is read). */
    private fun addonGuideFile(id: String) = File(playlistDir, "${fileNameForId(id)}.addonguide")

    /** A series channel's saved episode order (its playout schedule), beside its playlist file. */
    private fun seriesScheduleFile(id: String) = File(playlistDir, "${fileNameForId(id)}.series")

    /** Series schedules by playlist id, with the file stamp they were read at. Guarded by itself. */
    private val seriesSchedules = HashMap<String, Pair<Pair<Long, Long>, SeriesSchedule>>()

    /** A series channel's schedule as saved now (re-read when its file changed), or null. */
    internal fun seriesScheduleFor(channel: LiveChannel): SeriesSchedule? {
        val key = SeriesChannels.scheduleKeyFor(channel)
        val f = seriesScheduleFile(key)
        if (!f.exists()) {
            synchronized(seriesSchedules) { seriesSchedules.remove(key) }
            return null
        }
        val stamp = f.lastModified() to f.length()
        synchronized(seriesSchedules) {
            seriesSchedules[key]?.takeIf { it.first == stamp }?.let { return it.second }
        }
        val schedule = SeriesChannels.readSchedule(f) ?: return null
        synchronized(seriesSchedules) { seriesSchedules[key] = stamp to schedule }
        return schedule
    }

    /** The series channel a channel key belongs to is found by its playlist; these are its listings. */
    private fun seriesProgramsFor(channel: LiveChannel, fromMs: Long, toMs: Long): List<EpgProgram>? {
        val schedule = seriesScheduleFor(channel) ?: return null
        if (schedule.anchorMs <= 0L) return null
        return schedule.programsInWindow(fromMs, toMs, channel.name)
    }

    private fun seriesNowNextFor(channel: LiveChannel, at: Long): List<EpgProgram>? {
        val schedule = seriesScheduleFor(channel) ?: return null
        if (schedule.anchorMs <= 0L) return null
        return schedule.nowNextAt(at, channel.name)
    }

    /** The providers' own group order, for the guide's group list. */
    private suspend fun loadGroupOrder() {
        PlaylistGroupOrder.ranks = runCatching {
            val playlists = prefs.currentPlaylists().filter { it.liveEnabled }
            // The same rule as buildChannels: add-on lists don't count.
            val multi = playlists.count { !it.isAddon } > 1
            val ranks = HashMap<String, Int>()
            for (pl in playlists) {
                val f = groupOrderFile(pl.id)
                if (!f.exists()) continue
                var rank = 0
                f.forEachLine { name ->
                    if (name.isNotBlank()) ranks.putIfAbsent(if (multi) "${pl.id}::$name" else name, rank++)
                }
            }
            ranks
        }.getOrDefault(emptyMap())
    }
    // An add-on list's built-in guide is "auto_addon_<playlist id>", so the id is made file-safe here too.
    private fun epgFile(id: String) = File(epgDir, "${fileNameForId(id)}.xml")

    /**
     * Downloads [url] to [target]. Returns false when nothing changed: the server said "not
     * modified" (we send the ETag / Last-Modified from last time), or the new file is identical.
     * Unchanged files skip the re-reading and re-matching that follows a download.
     */
    private suspend fun download(
        url: String,
        target: File,
        userAgent: String,
        progressLabel: ((Context) -> String)? = null,
        /** Ask for the whole file, not "only if changed" (Update now: a cache that wrongly
         *  answers "not changed" otherwise keeps an old guide forever). */
        full: Boolean = false,
        /** Name for the Start-Up Report line saying what came back (guides only). */
        reportAs: String? = null,
        /** M3U links: refuse (with [NotAPlaylistException]) a reply that is clearly not a
         *  channel list, like a video or web page, or a "forbidden" answer, without saving it. */
        checkPlaylist: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        require(url.isNotBlank()) { "No URL set" }
        target.parentFile?.mkdirs()
        val meta = File(target.parentFile, target.name + ".meta")
        val (etag, lastModified) = if (!full && target.exists() && meta.exists()) {
            meta.readLines().let { it.getOrNull(0).orEmpty() to it.getOrNull(1).orEmpty() }
        } else "" to ""
        val request = Request.Builder()
            .url(splitLogin(url).first)
            .header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
            .apply {
                splitLogin(url).second?.let { header("Authorization", it) }
                if (etag.isNotBlank()) header("If-None-Match", etag)
                if (lastModified.isNotBlank()) header("If-Modified-Since", lastModified)
            }
            .build()
        (if (reportAs != null) guideHttp else http).newCall(request).execute().use { response ->
            if (response.code == 304 && target.exists()) {
                DownloadContent.touch(target) // checked again after the usual interval
                reportAs?.let { LIVE_REPORT.add("Guide \"$it\": server said not changed since last time; kept the copy we have") }
                return@withContext false
            }
            if (checkPlaylist && (response.code == 403 || response.code == 406)) {
                throw NotAPlaylistException("an error (${httpError(response.code)})")
            }
            if (!response.isSuccessful) throw HttpStatusException(response.code, httpError(response.code))
            val body = response.body ?: error("Empty response")
            val tmp = File(target.parentFile, target.name + ".tmp")
            // With a label: how much has come in so far, so a big download doesn't look frozen.
            val total = body.contentLength().takeIf { it > 0 }
            var downloadedDecoded: String? = null
            // A download cut off part-way (connection lost, storage full) must not leave its
            // half-written file behind: guides are often 50–200 MB. The copy from before stays.
            try {
                body.byteStream().use { raw ->
                    // Saved zipped: guide files (XMLTV) and big playlists shrink to about a tenth,
                    // and plain guides of several hundred MB made the app take up close to 1 GB.
                    // Ones that already arrive zipped (.xml.gz) are kept as they are.
                    val input = BufferedInputStream(raw, 64 * 1024)
                    if (checkPlaylist) notAPlaylist(input)?.let { throw NotAPlaylistException(it) }
                    input.mark(2)
                    val alreadyZipped = input.read() == 0x1f && input.read() == 0x8b
                    input.reset()
                    // Plain responses are already passing through the copy loop: remember
                    // decoded content without unzipping the saved copy again afterward.
                    val decodedDigest = if (alreadyZipped) null else MessageDigest.getInstance("MD5")
                    val fileOut = tmp.outputStream()
                    (if (alreadyZipped) fileOut else fastGzip(fileOut)).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var read = 0L
                        var shownAt = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            decodedDigest?.update(buf, 0, n)
                            read += n
                            if (progressLabel != null) {
                                val now = System.currentTimeMillis()
                                if (now - shownAt > 750) {
                                    shownAt = now
                                    setStatus(loading = true, message = downloadProgressMessage(progressLabel, read, total))
                                }
                            }
                        }
                    }
                    downloadedDecoded = decodedDigest?.let { DownloadContent.fingerprint(it) }
                }
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
            if (tmp.length() == 0L) {
                tmp.delete()
                error("Empty response")
            }
            val comparison = try { DownloadContent.compare(target, tmp, downloadedDecoded) }
            catch (error: Throwable) { tmp.delete(); throw error }
            fun rememberResponse() { runCatching {
                meta.writeText(response.header("ETag").orEmpty() + "\n" + response.header("Last-Modified").orEmpty())
            } }
            val serverDate = response.header("Last-Modified")?.let { " (server's date: $it)" }.orEmpty()
            if (comparison.same) {
                tmp.delete()
                if (comparison.decodedFingerprint != null && DownloadContent.cached(target) == null) {
                    DownloadContent.remember(target, comparison.decodedFingerprint)
                }
                DownloadContent.touch(target)
                rememberResponse()
                reportAs?.let { LIVE_REPORT.add("Guide \"$it\": downloaded ${sizeLabel(target.length())} zipped, same as the copy we had$serverDate") }
                return@withContext false
            }
            reportAs?.let { LIVE_REPORT.add("Guide \"$it\": downloaded, new copy ${sizeLabel(tmp.length())} zipped$serverDate") }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            markChanged(target)
            DownloadContent.remember(target, comparison.decodedFingerprint)
            rememberResponse()
            true
        }
    }

    /** An M3U link answered with something other than channels; [what] says what came back. */
    private class NotAPlaylistException(val what: String) : Exception(what)

    /** The server answered with an error code (same message as before, the code kept for retries). */
    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    /**
     * Downloads a guide. With no user agent typed in for it (or its playlist): if the server
     * turns the app's default (browser-style) user agent away, as some guide providers do to keep
     * out web scrapers (often with a 404), it's asked again as a media player (VLC), like other
     * IPTV apps. The one that worked is remembered for that guide on this TV.
     */
    private suspend fun downloadGuide(target: EpgTarget, file: File, full: Boolean): Boolean {
        // A country guide from the fill-in database: kept up to date by its sha256, not by the
        // guide's own address.
        target.fallbackCountry?.let { code ->
            val changed = CountryGuides.refresh(http, code, file)
            if (changed) { markChanged(file); LIVE_REPORT.add("Fill-in guide ${code.uppercase(java.util.Locale.ROOT)}: updated") }
            return changed
        }
        // A guide file sent from a phone: the new file (when one came) becomes this guide's copy.
        if (GuideUploads.isUpload(target.url)) {
            GuideUploads.init(context.filesDir)
            val pending = GuideUploads.pending(GuideUploads.idOf(target.url))
            if (pending != null) {
                file.delete()
                if (!pending.renameTo(file)) { pending.copyTo(file, overwrite = true); pending.delete() }
                markChanged(file)
                LIVE_REPORT.add("Guide \"${target.name}\": the file sent from the phone (${sizeLabel(file.length())} zipped) is in")
                return true
            }
            if (file.exists()) return false
            error(context.getString(R.string.iptv_guide_file_other_device))
        }
        val label: (Context) -> String = { localized -> localized.getString(R.string.iptv_repository_status_downloading_guide_label, target.name) }
        if (!target.autoAgent) return download(target.url, file, target.userAgent, progressLabel = label, full = full, reportAs = target.name)
        val first = target.userAgent.ifBlank { DEFAULT_UA }
        val second = if (first == PLAYER_UA) DEFAULT_UA else PLAYER_UA
        fun nameOf(ua: String) = if (ua == PLAYER_UA) "a media-player user agent (VLC)" else "the app's default user agent"
        val refused = try {
            return download(target.url, file, first, progressLabel = label, full = full, reportAs = target.name)
        } catch (e: HttpStatusException) {
            if (e.code !in GUIDE_AGENT_RETRY_CODES) throw e
            e
        }
        LIVE_REPORT.add("Guide \"${target.name}\": ${nameOf(first)} got HTTP ${refused.code}; trying ${nameOf(second)}")
        val changed = try {
            download(target.url, file, second, progressLabel = label, full = true, reportAs = target.name)
        } catch (e: HttpStatusException) {
            throw HttpStatusException(e.code, httpError(e.code) + ". If this guide's provider asks for a specific user agent, enter it in the guide's settings.")
        }
        LIVE_REPORT.add("Guide \"${target.name}\": loaded with ${nameOf(second)}" + if (target.sourceId != null) "; using it for this guide from now on" else "")
        target.sourceId?.let { id ->
            val remember = if (second == DEFAULT_UA) "" else second
            prefs.updateEpgSources { list -> list.map { if (it.id == id) it.copy(fallbackUserAgent = remember) else it } }
        }
        return changed
    }

    /**
     * Downloads an M3U link. With no user agent set for it: if the link answers the app's
     * default (browser-style) user agent with a video, web page or "forbidden" instead of
     * channels, it's asked again as a media player (VLC), like other IPTV apps. The one that
     * worked is remembered for this playlist (and used for its channels and guide), and
     * checked again the same way whenever it stops working.
     */
    private suspend fun downloadM3u(
        pl: PlaylistSource,
        file: File,
        /** Update now / a newly added or edited playlist: ask for the whole file, not "only if
         *  changed". A server or cache that wrongly answers "not changed" otherwise keeps an old
         *  copy of the playlist (groups removed at the provider stay) however often it's updated. */
        full: Boolean = false
    ): Boolean {
        val label: (Context) -> String = { localized -> localized.getString(R.string.iptv_repository_status_downloading_playlist_label, pl.name) }
        val url = pl.resolvedUrl()
        if (pl.userAgent.isNotBlank()) return download(url, file, pl.userAgent, progressLabel = label, full = full)
        val first = pl.fallbackUserAgent.ifBlank { DEFAULT_UA }
        fun nameOf(ua: String) = when (ua) { DEFAULT_UA -> "the app's default user agent"; KODI_UA -> "Kodi's user agent"; else -> "a media-player user agent (VLC)" }
        var firstProblem: String? = null
        for (agent in listOf(first) + (listOf(DEFAULT_UA, PLAYER_UA, KODI_UA) - first)) {
            val changed = try {
                download(url, file, agent, progressLabel = label, full = full || firstProblem != null, checkPlaylist = true)
            } catch (e: NotAPlaylistException) {
                if (firstProblem == null) firstProblem = e.what
                LIVE_REPORT.add("Playlist \"${pl.name}\": ${nameOf(agent)} got ${e.what}, not channels")
                continue
            }
            val remember = if (agent == DEFAULT_UA) "" else agent
            if (remember == pl.fallbackUserAgent) return changed
            prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(fallbackUserAgent = remember) else it } }
            LIVE_REPORT.add("Playlist \"${pl.name}\": loaded with ${nameOf(agent)}; using it for this playlist from now on")
            // Its channels' user agent changed too, so they're rebuilt even if the list is the same.
            return true
        }
        error("The link sent $firstProblem instead of a channel list. If the provider asks for a specific user agent, enter it in this playlist's settings.")
    }

    /**
     * Looks at the start of a download (left unread) and says what it is when it's clearly not
     * an M3U: a video or other binary file, or a web page. Anything else, including lists
     * without the usual header, is let through as before.
     */
    private fun notAPlaylist(input: BufferedInputStream): String? {
        val peekSize = 16 * 1024
        input.mark(peekSize + 1)
        val raw = ByteArray(peekSize)
        var n = 0
        while (n < peekSize) {
            val r = input.read(raw, n, peekSize - n)
            if (r < 0) break
            n += r
        }
        input.reset()
        if (n == 0) return null // empty: reported as an empty response as before
        var bytes = raw.copyOf(n)
        if (n >= 2 && (bytes[0].toInt() and 0xff) == 0x1f && (bytes[1].toInt() and 0xff) == 0x8b) {
            // Zipped: look at what's inside (as much as unzips from the part we have).
            val out = java.io.ByteArrayOutputStream()
            runCatching {
                java.util.zip.GZIPInputStream(java.io.ByteArrayInputStream(bytes)).use { z ->
                    val buf = ByteArray(4096)
                    while (out.size() < peekSize) {
                        val r = z.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                    }
                }
            }
            bytes = out.toByteArray()
            if (bytes.isEmpty()) return null
        }
        val text = String(bytes, Charsets.UTF_8)
        if (text.contains("#EXTM3U", ignoreCase = true) || text.contains("#EXTINF", ignoreCase = true)) return null
        val binary = bytes.take(1024).any { val c = it.toInt() and 0xff; c == 0 || c < 0x09 }
        if (binary) return "a video or other file"
        if (text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("<")) return "a web page"
        return null
    }

    /**
     * When a downloaded file last really changed. The saved channel list and guide are checked
     * against this, not the file's date: the date is also bumped every time an update finds
     * nothing new, which used to make every restart re-read all playlists and guides.
     */
    private fun stampFile(f: File) = File(f.parentFile, f.name + ".stamp")

    private fun contentStamp(f: File): String =
        runCatching { stampFile(f).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: "${f.length()}"

    private fun markChanged(f: File) {
        runCatching {
            val previous = stampFile(f).takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull() ?: 0L
            stampFile(f).writeText(maxOf(System.currentTimeMillis(), previous + 1).toString())
        }
    }

    /**
     * Same content once unzipped. A saved copy is zipped to save space after each update, so a
     * fresh plain download never matched it byte for byte: a playlist that hadn't changed at all
     * was reported as "new content" at every start, redoing every guide and the Sports search.
     */
    private fun sameDecoded(a: File, b: File): Boolean = runCatching {
        fun digest(f: File): ByteArray {
            val md = java.security.MessageDigest.getInstance("MD5")
            openMaybeGzip(f).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest()
        }
        digest(a).contentEquals(digest(b))
    }.getOrDefault(false)

    // ---------------------------------------------------------------- Xtream Codes API

    /**
     * Loads an Xtream login through the Xtream API (player_api.php), the way TiviMate does:
     * account check, categories, then live streams, written out as an M3U file so the rest of
     * Live TV treats it like any playlist. Much lighter for the provider than the one-shot
     * get.php playlist, which many panels time out on (HTTP 502) or switch off. Falls back to
     * get.php if the API isn't available.
     */
    private suspend fun ensureCurrentStalker(source: PlaylistSource) {
        stalker.assertCurrent(source)
    }

    private fun decodeStalkerEntry(value: String): com.nuvio.stalker.StalkerStreamRef? {
        if (!value.startsWith("stalker-ref:")) return null
        return runCatching { com.nuvio.stalker.StalkerStreamRef.decode(String(android.util.Base64.decode(
            value.removePrefix("stalker-ref:"), android.util.Base64.NO_WRAP), Charsets.UTF_8)) }.getOrNull()
    }

    /** A complete catalogue is obtained before replacing the last usable private cache. */
    private suspend fun downloadStalker(pl: PlaylistSource, file: File) {
        val client = stalker.client(pl)
        val groups = client.liveGroups().associate { it.id to it.name }
        val channels = client.liveChannels()
        val identity = com.nuvio.tv.livetv.stalker.StalkerGateway.identity(pl)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        fun attr(value: String) = value.replace('"', '\'').replace('\n', ' ').replace('\r', ' ')
        try {
            java.util.zip.GZIPOutputStream(tmp.outputStream()).bufferedWriter().use { out ->
                out.appendLine("#EXTM3U")
                out.appendLine("#NUVIO-STALKER-CONFIG:" + identity)
                for (c in channels) {
                    val group = groups[c.groupId] ?: "Uncategorized"
                    val encodedGroup = "stalker-group:" + android.util.Base64.encodeToString(group.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                    val encoded = android.util.Base64.encodeToString(c.stream.copy(sourceIdentity = identity).encode().toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                    out.append("#EXTINF:-1 tvg-id=\"").append(attr(c.id)).append("\" tvg-name=\"").append(attr(c.name))
                        .append("\" tvg-logo=\"").append(attr(c.logo.orEmpty())).append("\" group-title=\"")
                        .append(encodedGroup).append('"')
                    c.number?.toIntOrNull()?.takeIf { it > 0 }?.let { out.append(" tvg-chno=\"").append(it.toString()).append('"') }
                    if (c.archiveEnabled) out.append(" catchup=\"stalker\" catchup-days=\"").append(c.archiveDays.coerceAtLeast(1).toString()).append('"')
                    out.append(',').append(c.name.replace('\n', ' ').replace('\r', ' ')).append('\n').append("stalker-ref:").append(encoded).append('\n')
                }
            }
            prefs.withCurrentPlaylist(pl) {
                if (!tmp.renameTo(file)) throw java.io.IOException("Could not save the Stalker channel cache.")
                groupOrderFile(pl.id).writeText(groups.values.joinToString("\n") { it.replace('\n', ' ').replace('\r', ' ') })
            }
        } finally { tmp.delete() }
    }

    /** Feed portal guide data through the same storage, assignment and time-shift pipeline as XMLTV. */
    private suspend fun downloadStalkerGuide(pl: PlaylistSource, file: File, settings: LiveTvSettings): Boolean {
        val client = stalker.client(pl)
        val identity = com.nuvio.tv.livetv.stalker.StalkerGateway.identity(pl)
        val channels = _channels.value.filter { it.sourceId == pl.id && it.stalkerRef != null }
        if (channels.isEmpty()) return false
        val ids = channels.mapTo(HashSet()) { it.stalkerRef!!.providerId }
        val now = System.currentTimeMillis()
        val from = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val to = now + settings.epgFutureDays.coerceAtLeast(1) * 24L * HOUR
        // A portal added as the first source: no guide has made the folder yet.
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        val time = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val stampDate = java.util.Date(0L)
        fun timestamp(ms: Long): String { stampDate.time = ms; return time.format(stampDate) }
        try {
            java.util.zip.GZIPOutputStream(tmp.outputStream()).use { output ->
                val xml = android.util.Xml.newSerializer().apply { setOutput(output, "UTF-8") }
                fun text(tag: String, value: String?) { if (!value.isNullOrBlank()) { xml.startTag(null, tag); xml.text(value); xml.endTag(null, tag) } }
                xml.startDocument("UTF-8", true); xml.startTag(null, "tv")
                for (channel in channels) {
                    xml.startTag(null, "channel"); xml.attribute(null, "id", channel.stalkerRef!!.providerId)
                    text("display-name", channel.name); xml.endTag(null, "channel")
                }
                val populated = client.streamUsableGuide(settings.epgPastHours, settings.epgFutureDays,
                    accept = { p -> p.channelId in ids && p.stopMillis > from && p.startMillis < to &&
                        p.title.isNotBlank() && !(p.description.isNullOrBlank() && isPlaceholderTitle(p.title)) },
                    report = { LIVE_REPORT.add(it) }
                ) { p ->
                    xml.startTag(null, "programme"); xml.attribute(null, "channel", p.channelId)
                    xml.attribute(null, "start", timestamp(p.startMillis))
                    xml.attribute(null, "stop", timestamp(p.stopMillis))
                    p.archiveProgramId?.let { programmeId ->
                        xml.attribute(null, "stalker-id", programmeId)
                        xml.attribute(null, "stalker-source", identity)
                    }
                    text("title", p.title); text("desc", p.description); text("category", p.category)
                    xml.endTag(null, "programme")
                }
                if (!populated) {
                    LIVE_REPORT.add("Stalker guide: no usable listings. " +
                        if (file.exists()) "Kept the saved guide." else "No saved guide yet.")
                    return false
                }
                xml.endTag(null, "tv"); xml.endDocument(); xml.flush()
            }
            ensureCurrentStalker(pl)
            val unchanged = file.exists() && sameDecoded(file, tmp)
            return prefs.withCurrentPlaylist(pl) {
                if (unchanged) { file.setLastModified(System.currentTimeMillis()); false }
                else {
                    if (!tmp.renameTo(file)) throw java.io.IOException("Could not save the Stalker guide cache.")
                    markChanged(file)
                    true
                }
            }
        } finally { tmp.delete() }
    }

    private suspend fun downloadXtream(pl: PlaylistSource, target: File) = withContext(Dispatchers.IO) {
        require(pl.xtreamBase().isNotBlank()) { "No server set" }
        require(pl.xtreamUsername.isNotBlank() && pl.xtreamPassword.isNotBlank()) { "Username and password are required" }
        val api = pl.xtreamApiUrl()
        val apiResult = runCatching {
            // 1. Account
            val info = JSONObject(getText(api, pl.userAgent))
            // Which stream formats this account may use (some panels turn off .ts and only
            // allow .m3u8; asking for .ts then fails on every channel with "bad http status").
            allowedFormats = info.optJSONObject("user_info")?.optJSONArray("allowed_output_formats")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it).lowercase() }.toSet()
            } ?: emptySet()
            // Catch-up links are in the server's local time. When the server's time zone differs
            // from the TV's (say the server runs on UTC and the TV is in London in summer),
            // every replay started an hour off. Remember the server's zone for catch-up.
            // A server that names no time zone: worked out from its clock instead.
            ZoneFinder.fromServerInfo(info.optJSONObject("server_info"))?.let { (tz, _) ->
                if (tz != pl.serverTimezone) {
                    prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(serverTimezone = tz) else it } }
                }
                zoneCheckedAt[pl.id] = System.currentTimeMillis()
            }
            info.optJSONObject("user_info")?.let { ui ->
                accountOf(ui)?.let { saveAccount(pl, it) }
                noteDispatcharr(pl, ui)
                if (ui.optString("auth") == "0") throw XtreamLoginError("Login failed: check the username and password")
                val status = ui.optString("status")
                if (status.isNotBlank() && !status.equals("Active", ignoreCase = true)) {
                    throw XtreamLoginError("Account $status")
                }
                ui.optString("exp_date").toLongOrNull()?.let { exp ->
                    if (exp > 0 && exp * 1000 < System.currentTimeMillis()) {
                        val date = java.text.DateFormat.getDateInstance().format(java.util.Date(exp * 1000))
                        throw XtreamLoginError("Account expired on $date")
                    }
                }
            } ?: if (info.has("user_info")) Unit else error("Not an Xtream API response")

            // 2. Categories (in the provider's order, kept for the guide's group list)
            val categories = HashMap<String, String>()
            val categoryOrder = ArrayList<String>()
            runCatching {
                val arr = org.json.JSONArray(getText("$api&action=get_live_categories", pl.userAgent))
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    categories[c.optString("category_id")] = c.optString("category_name")
                    c.optString("category_name").ifBlank { null }?.let { categoryOrder += it }
                }
            }
            if (categoryOrder.isNotEmpty()) runCatching {
                groupOrderFile(pl.id).writeText(categoryOrder.joinToString("\n") { it.replace("\n", " ").replace("\"", "'").trim() })
            }

            // 3. Live streams, streamed straight into an M3U file
            writeXtreamPlaylist(pl, "$api&action=get_live_streams", categories, target)
        }
        val error = apiResult.exceptionOrNull() ?: return@withContext
        if (error is XtreamLoginError) throw error
        Log.w(TAG, "Xtream API failed for ${pl.name}, trying get.php: ${error.message}")
        // Fallback: the classic one-shot playlist. If that fails too, report the API error.
        runCatching { download(pl.resolvedUrl(), target, pl.userAgent) }
            .onFailure { throw IllegalStateException(error.message ?: it.message) }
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

    /**
     * An add-on's channel list, saved like any playlist (zipped M3U). Its channels' links are
     * placeholders the add-on is asked about when a channel is tuned (see [AddonChannels]).
     * Written to a side file first, so a list cut off half-way leaves the saved one as it was.
     */
    /**
     * An add-on list's own guide (Stremio's native EPG), saved as a guide file like any other, so
     * storing, matching, Assign EPG and time shifts all work the same. Its channels are matched to
     * it by their add-on id. Days from the guide's past hours to its days ahead are asked for.
     */
    private suspend fun downloadAddonGuide(pl: PlaylistSource, file: File, settings: LiveTvSettings): Boolean {
        val now = System.currentTimeMillis()
        val from = now - settings.epgPastHours.coerceAtLeast(1) * HOUR
        val to = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.outputStream().use { AddonChannels.writeGuide(pl, from, to, it) }
            val unchanged = file.exists() && sameDecoded(file, tmp)
            if (unchanged) { file.setLastModified(System.currentTimeMillis()); return false }
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true) }
            markChanged(file)
            return true
        } finally { tmp.delete() }
    }

    private var snapshotRebuildJob: kotlinx.coroutines.Job? = null
    @Volatile private var snapshotRebuildPending = false

    /**
     * Rebuilds just the channel list from a playlist snapshot taken mid-download (see
     * [downloadAddonList]). Deliberately NOT [rebuild]: that takes the refresh mutex, which the
     * running refresh holds for the whole download — snapshots would never publish until it ends.
     * [downloadAddonList] joins this job before returning, so it never overlaps the final rebuild.
     */
    private fun queueSnapshotRebuild(playlistId: String) {
        if (snapshotRebuildJob?.isActive == true) {
            snapshotRebuildPending = true
            return
        }
        snapshotRebuildJob = scope.launch {
            do {
                snapshotRebuildPending = false
                // Invalidate this playlist's segment first: buildChannels reuses a playlist's
                // previous channels when its fingerprint is unchanged, which would keep showing
                // the old (possibly empty) list and a stale "not downloaded yet" count.
                builtSegments = builtSegments - playlistId
                runCatching { buildChannels() }
                    .onFailure { Log.w(TAG, "Snapshot channel rebuild failed", it) }
            } while (snapshotRebuildPending)
        }
    }

    /**
     * A series channel's playlist file: one channel whose link is a placeholder the player turns
     * into the episode on now (see SeriesChannels). The episode order is the saved schedule; a
     * channel synced from another device (or a lost schedule file) fetches its episodes here.
     */
    private suspend fun downloadSeriesList(pl: PlaylistSource, target: File, profileId: Int = activeProfileId()) {
        target.parentFile?.mkdirs()
        // The aggregate "Nuvio One 24/7" playlist: one channel per registered series, each with
        // its own saved schedule (keyed by the series' deterministic id). An entry whose schedule
        // can't be read or fetched is skipped this refresh and retried next time.
        val entries = SeriesChannels.parseEntries(pl.seriesEntries)
        // Build-your-own channels ride in the same aggregate playlist; their definitions live in
        // their own synced JSON file (see CustomChannels), schedules derived from them here.
        val customDefs = CustomChannels.load(context.filesDir, profileId)
        // Nothing registered (e.g. entries lost to an older sync): keep the file we
        // have instead of failing the update or wiping the channels it lists. With no
        // file yet there is nothing to keep, so fall through to the explicit error below.
        if (entries.isEmpty() && customDefs.isEmpty() && pl.seriesId.isBlank()) {
            if (pl.id == SeriesChannels.AGGREGATE_ID) {
                // The aggregate playlist has nothing left to show: drop its old text so removed
                // channels don't come back on the next start.
                if (target.exists()) target.delete()
                runCatching {
                    aggregateStampFile(profileId).apply {
                        parentFile?.mkdirs()
                        writeText(CustomChannels.encode(customDefs).hashCode().toString())
                    }
                }
                return
            }
            if (target.exists()) {
                LIVE_REPORT.add("24/7 playlist \"${pl.name}\" has no registered series; kept existing channels")
                return
            }
        }
        val text: String = if (entries.isNotEmpty() || customDefs.isNotEmpty()) {
            val sb = StringBuilder("#EXTM3U\n")
            var written = 0
            for (entry in entries) {
                val key = SeriesChannels.playlistIdFor(entry.seriesId)
                val scheduleFile = seriesScheduleFile(key)
                var schedule = SeriesChannels.readSchedule(scheduleFile)
                if (schedule == null) {
                    schedule = SeriesChannels.fetchSchedule(metaRepository, entry.type, entry.seriesId, entry.anchorMs)
                    if (schedule != null) {
                        SeriesChannels.writeSchedule(scheduleFile, schedule)
                        LIVE_REPORT.add("Series channel \"${entry.name}\": episode schedule fetched and saved (${schedule.episodes.size} episodes)")
                    }
                }
                if (schedule == null) {
                    LIVE_REPORT.add("Series channel \"${entry.name}\": no episode schedule yet; will retry on the next update")
                    continue
                }
                if (entry.anchorMs > 0L && schedule.anchorMs != entry.anchorMs) {
                    schedule = schedule.copy(anchorMs = entry.anchorMs)
                    SeriesChannels.writeSchedule(scheduleFile, schedule)
                }
                synchronized(seriesSchedules) { seriesSchedules.remove(key) }
                val link = SeriesChannels.ref(schedule.anchorMs, entry.type, entry.seriesId)
                sb.append(SeriesChannels.entryText(entry.name, entry.poster.takeIf { it.isNotBlank() }, link))
                written++
            }
            for (def in customDefs) {
                val key = SeriesChannels.playlistIdFor(def.id)
                val scheduleFile = seriesScheduleFile(key)
                var schedule = SeriesChannels.readSchedule(scheduleFile)
                if (schedule == null) {
                    schedule = CustomChannels.scheduleFor(def)
                    SeriesChannels.writeSchedule(scheduleFile, schedule)
                } else if (schedule.anchorMs != def.anchorMs || schedule.shuffle != def.shuffle || schedule.episodes.size != def.entries.size) {
                    // The synced definition wins: a schedule file from an older lineup must not
                    // keep the channel on the old anchor, order mode or entry list.
                    schedule = CustomChannels.scheduleFor(def)
                    SeriesChannels.writeSchedule(scheduleFile, schedule)
                }
                synchronized(seriesSchedules) { seriesSchedules.remove(key) }
                val link = SeriesChannels.customRef(def.anchorMs, def.id)
                sb.append(SeriesChannels.entryText(def.name, def.poster.takeIf { it.isNotBlank() }, link))
                written++
            }
            if (written == 0) {
                throw java.io.IOException("Couldn't get the episodes for ${pl.name}. Check your add-ons, then update the playlist again.")
            }
            sb.toString()
        } else {
            // Legacy one-series playlist (its own channel, anchor and poster on the source).
            val scheduleFile = seriesScheduleFile(pl.id)
            var schedule = SeriesChannels.readSchedule(scheduleFile)
            if (schedule == null) {
                schedule = SeriesChannels.fetchSchedule(metaRepository, pl.seriesType, pl.seriesId, pl.seriesAnchorMs)
                if (schedule != null) SeriesChannels.writeSchedule(scheduleFile, schedule)
            }
            if (schedule == null) {
                throw java.io.IOException("Couldn't get the episodes for ${pl.name}. Check your add-ons, then update the playlist again.")
            }
            // The playlist's saved loop start wins (it syncs; the schedule file may be from before it).
            if (pl.seriesAnchorMs > 0L && schedule.anchorMs != pl.seriesAnchorMs) {
                schedule = schedule.copy(anchorMs = pl.seriesAnchorMs)
                SeriesChannels.writeSchedule(scheduleFile, schedule)
            }
            synchronized(seriesSchedules) { seriesSchedules.remove(pl.id) }
            val link = SeriesChannels.ref(schedule.anchorMs, pl.seriesType, pl.seriesId)
            SeriesChannels.playlistText(pl.name, pl.seriesPoster.takeIf { it.isNotBlank() }, link)
        }
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            fastGzip(tmp.outputStream()).bufferedWriter().use { it.write(text) }
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        markChanged(target)
        if (pl.id == SeriesChannels.AGGREGATE_ID) {
            runCatching {
                aggregateStampFile(profileId).apply {
                    parentFile?.mkdirs()
                    writeText(CustomChannels.encode(customDefs).hashCode().toString())
                }
            }
        }
    }

    private suspend fun downloadAddonList(pl: PlaylistSource, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        val snap = File(target.parentFile, target.name + ".snap")
        try {
            // Written plain (not zipped) while downloading so partial snapshots are readable: every
            // 100 channels the flushed list so far replaces the saved playlist and the channel
            // list is rebuilt from it, so lists appear in the guide as they arrive (a whole Jio-sized
            // list included) instead of all at once when the last page lands. Snapshot rebuilds are
            // coalesced and only re-read the changed file, so the small threshold stays cheap. The
            // refresh loop zips the finished file afterwards, like every other playlist.
            var lastSnapshot = 0
            val result = tmp.bufferedWriter().use { out ->
                AddonChannels.download(pl, out) { count ->
                    if (count - lastSnapshot < 100) return@download
                    lastSnapshot = count
                    runCatching {
                        out.flush()
                        tmp.copyTo(snap, overwrite = true)
                        if (!snap.renameTo(target)) { snap.copyTo(target, overwrite = true); snap.delete() }
                        LIVE_REPORT.add("Add-on list \"${pl.name}\": $count channels in so far")
                        queueSnapshotRebuild(pl.id)
                    }.onFailure { failure ->
                        Log.w(TAG, "Add-on list snapshot for ${pl.name} failed at $count channels", failure)
                    }
                }
            }
            // Let the last snapshot rebuild finish before the refresh's own channel rebuild reads
            // the finished file (snapshot rebuilds touch the same channel-build state).
            snapshotRebuildJob?.join()
            snapshotRebuildJob = null
            val order = result.order
            // Lists that bring their own guide (Stremio's native EPG) get it as their built-in guide.
            runCatching { if (result.guide) addonGuideFile(pl.id).writeText("1") else addonGuideFile(pl.id).delete() }
            if (order.isNotEmpty()) runCatching {
                groupOrderFile(pl.id).writeText(order.joinToString("\n") { it.replace('\n', ' ').replace('\r', ' ') })
            }
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        } finally {
            if (tmp.exists()) tmp.delete()
            if (snap.exists()) snap.delete()
        }
    }

    private fun writeXtreamPlaylist(pl: PlaylistSource, url: String, categories: Map<String, String>, target: File) {
        val ext = xtreamExtension(pl)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        val base = pl.xtreamBase()
        val prefix = pl.streamPrefix("live")
        var count = 0
        val request = Request.Builder().url(url).header("User-Agent", pl.userAgent.ifBlank { DEFAULT_UA }).build()
        // An import cut off part-way leaves nothing half-written behind (the saved list stays).
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error(httpError(response.code))
                val body = response.body ?: error("Empty response")
                // Written zipped straight away (like downloads), instead of saved plain and zipped
                // again afterwards, which read and wrote the whole list a second time.
                fastGzip(tmp.outputStream()).bufferedWriter().use { out ->
                    out.write(XTREAM_LIVE_HEADER)
                    android.util.JsonReader(body.charStream()).use { reader ->
                        // Most panels send a list; some send the channels keyed by number instead
                        // ({"0": {...}, "1": {...}}), which failed with "Expected BEGIN_ARRAY but was
                        // BEGIN_OBJECT". Both are read.
                        val keyed = reader.peek() == android.util.JsonToken.BEGIN_OBJECT
                        if (keyed) reader.beginObject() else reader.beginArray()
                        while (reader.hasNext()) {
                            if (keyed) {
                                reader.nextName()
                                if (reader.peek() != android.util.JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue }
                            }
                            val f = HashMap<String, String>()
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val name = reader.nextName()
                                when (reader.peek()) {
                                    android.util.JsonToken.STRING -> f[name] = reader.nextString()
                                    android.util.JsonToken.NUMBER -> f[name] = reader.nextString()
                                    android.util.JsonToken.BOOLEAN -> f[name] = reader.nextBoolean().toString()
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            val streamId = f["stream_id"]
                            val direct = if (pl.streamFormat == "auto") directStreamLink(f["direct_source"], base) else null
                            val stream = direct ?: (prefix + streamFile(streamId?.takeIf { it.isNotBlank() } ?: continue, ext))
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
                                attr("tvg-language", sequenceOf("audio_language", "tvg_language", "language")
                                    .mapNotNull(f::get).firstOrNull { it.isNotBlank() }
                                    ?.take(256)?.replace('\n', ' ')?.replace('\r', ' '))
                                if (f["tv_archive"] == "1") {
                                    attr("catchup", "xc")
                                    attr("catchup-days", f["tv_archive_duration"]?.takeIf { it != "0" } ?: "1")
                                }
                            }
                            out.write("#EXTINF:-1$attrs,$title\n")
                            out.write(stream)
                            out.newLine()
                            count++
                            if (count % 500 == 0) setStatus(loading = true, message = statusText(R.string.iptv_repository_status_loading_channels, pl.name, count))
                        }
                        if (keyed) reader.endObject() else reader.endArray()
                    }
                }
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        if (count == 0) {
            tmp.delete()
            error("The provider returned no live channels")
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    /**
     * The server's time zone for catch-up, for playlists that don't know it yet. Tried in turn:
     * the zone the server reports (player_api.php), the gap between the server's clock and the
     * real time (same answer, for servers that don't name a zone), and the time zone written in
     * the provider's own guide (xmltv.php on the same server). The first answer is saved with
     * the playlist, so later replays don't ask again.
     *
     * The lookup runs on its own, so a caller that stops waiting (slow server) doesn't stop it:
     * the zone is still saved when the answer comes. A lookup that failed is tried again after
     * [ZONE_RETRY_MS].
     */
    suspend fun learnServerZone(channel: LiveChannel): String? {
        val pl = prefs.currentPlaylists().firstOrNull { it.id == channel.sourceId } ?: return null
        pl.serverTimezone.takeIf { it.isNotBlank() }?.let { return it }
        val failed = zoneFailedAt[pl.id]
        if (failed != null && System.currentTimeMillis() - failed < ZONE_RETRY_MS) return null
        return startZoneLookup(pl, channel.url).await()
    }

    /**
     * A time zone worked out from the server's clock or guide is a fixed offset, which goes wrong
     * when the clocks change: looked up again in the background, at most every [ZONE_RECHECK_MS].
     * Zones the server names (Europe/Amsterdam) follow the clock changes themselves; Xtream
     * logins re-read theirs on every playlist update anyway.
     */
    fun recheckServerZone(channel: LiveChannel) {
        scope.launch {
            val pl = prefs.currentPlaylists().firstOrNull { it.id == channel.sourceId } ?: return@launch
            if (!ZoneFinder.isWorkedOut(pl.serverTimezone)) return@launch
            val now = System.currentTimeMillis()
            val last = zoneCheckedAt.putIfAbsent(pl.id, now) ?: return@launch // first replay this session: just found or loaded
            if (now - last < ZONE_RECHECK_MS) return@launch
            zoneCheckedAt[pl.id] = now
            startZoneLookup(pl, channel.url)
        }
    }

    private fun startZoneLookup(pl: PlaylistSource, channelUrl: String): kotlinx.coroutines.Deferred<String?> =
        synchronized(zoneLookups) {
            zoneLookups[pl.id] ?: scope.async {
                try {
                    lookupServerZone(pl, channelUrl)
                } finally {
                    synchronized(zoneLookups) { zoneLookups.remove(pl.id) }
                }
            }.also { zoneLookups[pl.id] = it }
        }

    private suspend fun lookupServerZone(pl: PlaylistSource, channelUrl: String): String? {
        // Where to ask: an Xtream login's own server; for an M3U, the server its channel links point to.
        val (host, user, pass) = if (pl.isXtream) {
            Triple(pl.xtreamBase(), pl.xtreamUsername.trim(), pl.xtreamPassword.trim())
        } else {
            val m = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[a-z0-9]+)?(\?.*)?$""", RegexOption.IGNORE_CASE)
                .find(channelUrl) ?: return null
            Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        }
        val ua = pl.effectiveUserAgent.ifBlank { DEFAULT_UA }
        val login = "username=" + java.net.URLEncoder.encode(user, "UTF-8") + "&password=" + java.net.URLEncoder.encode(pass, "UTF-8")
        val notes = ArrayList<String>()
        // 1 and 2: the server's account info (its time zone, else its clock).
        var found: Pair<String, String>? = runCatching {
            val info = JSONObject(getText("$host/player_api.php?$login", ua)).optJSONObject("server_info")
            ZoneFinder.fromServerInfo(info).also {
                if (it == null) notes += if (info == null) "server: no server details in its reply" else "server: names no time zone or clock"
            }
        }.getOrElse { notes += "server: " + zoneError(it); null }
        // 3: the provider's own guide, on the same server.
        if (found == null) {
            found = runCatching {
                ZoneFinder.fromGuide(firstBytes("$host/xmltv.php?$login", ua, GUIDE_PROBE_BYTES)).also {
                    if (it == null) notes += "guide: no times in the first part of it"
                }
            }.getOrElse { notes += "guide: " + zoneError(it); null }
        }
        // 4: a guide already downloaded for this provider (its file is on this box, so the server
        // can't refuse it): one on the provider's own site, an Xtream panel guide, or one named
        // after the playlist. Other guides (third-party sites) are written in their own zone.
        if (found == null) {
            found = runCatching { zoneFromAddedGuides(pl, listOf(host, pl.url, channelUrl)) }.getOrNull()
            if (found == null) notes += "added guides: none from this provider with a time zone in it"
        }
        if (found != null) {
            val (tz, how) = found
            LIVE_REPORT.add("Server time zone for \"${pl.name}\": $tz ($how)")
            zoneFailedAt.remove(pl.id)
            zoneCheckedAt[pl.id] = System.currentTimeMillis()
            prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(serverTimezone = tz) else it } }
            return tz
        }
        LIVE_REPORT.add("Server time zone for \"${pl.name}\": unknown (${notes.joinToString("; ")})")
        zoneFailedAt[pl.id] = System.currentTimeMillis()
        return null
    }

    /** Step 4 of [lookupServerZone]: the time zone written in a guide of this provider's already on this box. */
    private suspend fun zoneFromAddedGuides(pl: PlaylistSource, links: List<String>): Pair<String, String>? {
        fun site(link: String): String? = runCatching {
            java.net.URI(link.trim()).host?.lowercase()?.split('.')?.filter { it.isNotEmpty() }?.takeLast(2)?.joinToString(".")
        }.getOrNull()?.takeIf { it.contains('.') }
        val sites = links.mapNotNull { site(it) }.toSet()
        val name = normalize(pl.name)
        val guides = prefs.currentEpgSources().filter { it.enabled && it.url.isNotBlank() }.filter { g ->
            site(g.url) in sites || g.url.contains("xmltv.php", ignoreCase = true) ||
                (name.length >= 3 && normalize(g.name).contains(name))
        }
        for (g in guides) {
            val file = epgFile(g.id)
            if (!file.isFile) continue
            val text = withContext(Dispatchers.IO) {
                openMaybeGzip(file).use { String(it.readNBytesCompat(GUIDE_PROBE_BYTES), Charsets.UTF_8) }
            }
            ZoneFinder.fromGuide(text)?.let { (tz, _) -> return tz to "from the guide \"${g.name}\"" }
        }
        return null
    }

    /** Why a time zone lookup failed, in a few words for the Start-Up Report. */
    private fun zoneError(e: Throwable): String = when (e) {
        is org.json.JSONException -> "its reply wasn't the usual account details"
        is java.net.SocketTimeoutException -> "no answer in time"
        is java.net.UnknownHostException -> "server not found"
        is javax.net.ssl.SSLException -> "secure connection failed"
        is java.io.IOException -> e.message?.takeIf { it.isNotBlank() } ?: "connection failed"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    /** The start of a (possibly gzipped) download, as text: enough to read a guide's first times. */
    private fun firstBytes(url: String, userAgent: String, max: Int): String {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error(httpError(response.code))
            val body = response.body ?: error("Empty response")
            var input: java.io.InputStream = java.io.BufferedInputStream(body.byteStream())
            input.mark(2)
            val b0 = input.read(); val b1 = input.read()
            input.reset()
            if (b0 == 0x1f && b1 == 0x8b) input = java.util.zip.GZIPInputStream(input)
            val buf = ByteArray(max)
            var n = 0
            while (n < max) {
                val r = input.read(buf, n, max - n)
                if (r < 0) break
                n += r
            }
            return String(buf, 0, n, Charsets.UTF_8)
        }
    }

    /** Xtream user_info → the account details worth showing. */
    private fun accountOf(ui: JSONObject): PlaylistAccount? {
        if (ui.optString("auth") == "0") return null
        val exp = ui.optString("exp_date").toLongOrNull()?.takeIf { it > 0 }?.times(1000) ?: 0L
        return PlaylistAccount(
            expiresAtMs = exp,
            status = ui.optString("status"),
            maxConnections = ui.optString("max_connections").toIntOrNull() ?: 0,
            activeConnections = ui.optString("active_cons").toIntOrNull() ?: 0,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    private suspend fun saveAccount(pl: PlaylistSource, a: PlaylistAccount) {
        prefs.setPlaylistAccount(pl.id, a)
        a.expiryLabel()?.let { LIVE_REPORT.add("Account for \"${pl.name}\": expires $it") }
        warnIfExpiring(pl.id, pl.name, a)
    }

    private val expiryWarned = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun warnIfExpiring(id: String, name: String, a: PlaylistAccount) {
        if (!a.expiringSoon() || !expiryWarned.add(id)) return
        val days = a.daysLeft() ?: return
        com.nuvio.tv.livetv.record.LiveTvNotice.show(
            when {
                a.expiresAtMs <= System.currentTimeMillis() -> statusText(R.string.iptv_repository_status_expired, name)
                days == 0L -> statusText(R.string.iptv_repository_status_expires_today, name)
                days == 1L -> statusText(R.string.iptv_repository_status_expires_tomorrow, name)
                else -> context.withAppLocale().resources.getQuantityString(R.plurals.iptv_repository_status_expires_days, days.toInt(), name, days)
            }
        )
    }

    /**
     * What an M3U playlist offers besides its channels. Its own movie and episode entries (read
     * into On Demand straight from the playlist), and, for playlists from an Xtream provider, the
     * account: the same server's player_api.php has the expiry date and connections, and fuller
     * movie and series details. The login comes from the link itself (…/get.php?username=…) or,
     * for short links that hide it, from the playlist's channel links (…/live/user/pass/123.ts);
     * one found in the channel links is only kept once the provider accepts it.
     */
    /** Remembers whether a playlist's server is Dispatcharr (from its Xtream login reply). */
    private suspend fun noteDispatcharr(pl: PlaylistSource, userInfo: JSONObject) {
        val isIt = PlaylistSource.isDispatcharrReply(userInfo)
        if (isIt == pl.dispatcharr) return
        prefs.updatePlaylists { list -> list.map { if (it.id == pl.id) it.copy(dispatcharr = isIt) else it } }
    }

    /** M3U playlists already looked at for movies, series and a login since the app started. */
    private val linkLoginChecked: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    private suspend fun refreshM3uAccount(pl: PlaylistSource) = withContext(Dispatchers.IO) {
        if (pl.hasCatalog) return@withContext
        val file = playlistFile(pl.id)
        val scan = if (file.exists()) scanPlaylistLinks(file) else null
        // Once per playlist and app start: what kinds of link the playlist holds, so a report
        // can say why movies or series are missing from On Demand (links the app does not
        // recognise as movies or episodes are treated as channels).
        if (file.exists() && linkLoginChecked.add("shape|" + pl.id)) {
            linkShapeSummary(file)?.let { LIVE_REPORT.add("Playlist \"${pl.name}\": links: $it") }
        }
        val hasVodEntries = scan?.second ?: pl.vodInPlaylist
        val login = pl.loginInLink() ?: scan?.first
        // The login kept for the channel links: the accepted one, the last accepted one when the
        // provider can't be asked right now, or none when the links no longer carry one.
        var kept: Triple<String, String, String>? =
            if (scan != null && scan.first == null) null
            else pl.linkServer.takeIf { it.isNotBlank() }?.let { Triple(it, pl.linkUsername, pl.linkPassword) }
        if (login != null) {
            val (server, user, pass) = login
            fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
            val ua = pl.effectiveUserAgent.ifBlank { DEFAULT_UA }
            val checked = runCatching {
                val ui = JSONObject(getText("$server/player_api.php?username=${enc(user)}&password=${enc(pass)}", ua)).optJSONObject("user_info")
                    ?: error("the provider's answer had no account details")
                if (ui.has("auth") && ui.optInt("auth", 1) == 0) error("the provider didn't accept the login")
                ui
            }
            checked.onSuccess { ui ->
                kept = login
                accountOf(ui)?.let { saveAccount(pl, it) }
                noteDispatcharr(pl, ui)
            }.onFailure { e ->
                LIVE_REPORT.add(
                    "Playlist \"${pl.name}\": couldn't check the Xtream login with ${server.substringAfter("://")} (${e.message ?: e.javaClass.simpleName})" +
                        if (hasVodEntries) "; movies and series come from the playlist itself" else ""
                )
            }
        }
        val keptNow = kept
        val loginChanged = (keptNow?.first ?: "") != pl.linkServer || (keptNow?.second ?: "") != pl.linkUsername || (keptNow?.third ?: "") != pl.linkPassword
        if (!loginChanged && hasVodEntries == pl.vodInPlaylist) return@withContext
        prefs.updatePlaylists { list ->
            list.map {
                if (it.id != pl.id) it
                else {
                    it.copy(
                        linkServer = keptNow?.first ?: "", linkUsername = keptNow?.second ?: "", linkPassword = keptNow?.third ?: "",
                        vodInPlaylist = hasVodEntries
                    )
                }
            }
        }
        if (loginChanged) LIVE_REPORT.add(
            if (keptNow == null) "Playlist \"${pl.name}\": no Xtream login in its links any more"
            else "Playlist \"${pl.name}\": Xtream login found in its links and accepted"
        )
        if (hasVodEntries != pl.vodInPlaylist) LIVE_REPORT.add(
            "Playlist \"${pl.name}\": " + if (hasVodEntries) "lists movies or episodes, added to On Demand" else "no longer lists movies or episodes"
        )
    }

    /**
     * A one-line count of a playlist's links by kind, for the debug report, with the shape of
     * the ones that are neither marked live, movie or series nor end like a video file. Logins
     * and ids never appear: path parts are reduced to "x" and numbers to "#".
     */
    private fun linkShapeSummary(file: File): String? = runCatching {
        var live = 0; var movie = 0; var series = 0; var byEnding = 0; var other = 0
        val shapes = LinkedHashMap<String, Int>()
        val known = setOf("live", "movie", "movies", "series", "vod", "play", "stream", "hls", "m3u8", "ts")
        openMaybeGzip(file).reader(Charsets.UTF_8).buffered(64 * 1024).useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line[0] == '#') continue
                val link = line.substringBefore('|')
                when {
                    Regex("""/live/""", RegexOption.IGNORE_CASE).containsMatchIn(link) -> live++
                    Regex("""/(movie|movies)/""", RegexOption.IGNORE_CASE).containsMatchIn(link) -> movie++
                    Regex("""/series/""", RegexOption.IGNORE_CASE).containsMatchIn(link) -> series++
                    Regex("""\.(mp4|mkv|avi|mov|wmv|m4v|webm|flv)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(link) -> byEnding++
                    else -> {
                        other++
                        val path = link.substringAfter("://", link).substringBefore('?')
                        val parts = path.split('/')
                        val shape = parts.drop(1).joinToString("/") { part ->
                            when {
                                part.isEmpty() -> ""
                                part.all { it.isDigit() } -> "#"
                                part.lowercase() in known -> part.lowercase()
                                part.substringAfterLast('.', "").let { it.length in 2..4 && part.substringBeforeLast('.').all { c -> c.isDigit() } } ->
                                    "#." + part.substringAfterLast('.').lowercase()
                                else -> "x"
                            }
                        }
                        if (shapes.size < 6 || shape in shapes) shapes[shape] = (shapes[shape] ?: 0) + 1
                    }
                }
            }
        }
        "$live live, $movie movie, $series series, $byEnding by file ending only, $other other" +
            if (shapes.isEmpty()) "" else " (other looks like: " + shapes.entries.joinToString("; ") { "${it.key} x${it.value}" } + ")"
    }.getOrNull()

    /**
     * Reads a playlist's links for two things: the Xtream login in its channel links (the first
     * ".../live/user/pass/123.ts", /movie/, /series/ or short ".../user/pass/123" link) and
     * whether it lists movies or episodes. Stops as soon as it has both.
     */
    private fun scanPlaylistLinks(file: File): Pair<Triple<String, String, String>?, Boolean>? = runCatching {
        var login: Triple<String, String, String>? = null
        var vod = false
        openMaybeGzip(file).reader(Charsets.UTF_8).buffered(64 * 1024).useLines { lines ->
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line[0] == '#') continue
                val link = line.substringBefore('|')
                if (!vod && isVodEntry(link)) vod = true
                if (login == null) XTREAM_CHANNEL_LINK.matchEntire(link)?.let { m ->
                    fun dec(v: String) = runCatching { java.net.URLDecoder.decode(v.replace("+", "%2B"), "UTF-8") }.getOrDefault(v)
                    val server = PlaylistSource.cleanXtreamServer(m.groupValues[1])
                    val user = dec(m.groupValues[2])
                    val pass = dec(m.groupValues[3])
                    if (server.isNotBlank() && user.isNotBlank() && pass.isNotBlank()) login = Triple(server, user, pass)
                }
                if (vod && login != null) break
            }
        }
        login to vod
    }.getOrNull()

    private fun getText(url: String, userAgent: String): String {
        val request = Request.Builder().url(splitLogin(url).first).header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
            .apply { splitLogin(url).second?.let { header("Authorization", it) } }.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error(httpError(response.code))
            return response.body?.string() ?: error("Empty response")
        }
    }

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

    /** A zip stream at the fastest setting: a TV box's processor matters more than the last few MB. */
    private fun fastGzip(out: java.io.OutputStream): java.io.OutputStream =
        object : java.util.zip.GZIPOutputStream(java.io.BufferedOutputStream(out, 64 * 1024), 64 * 1024) {
            init { def.setLevel(java.util.zip.Deflater.BEST_SPEED) }
        }

    /**
     * Zips a saved guide or playlist that isn't zipped yet. Its "last changed" stamp is kept, so
     * this doesn't count as new content (the saved guide is read again once, as its size changed).
     */
    private fun zipInPlace(file: File) {
        runCatching {
            if (!file.exists() || file.length() < 1024 * 1024) return
            val zipped = file.inputStream().use { val a = it.read(); val b = it.read(); a == 0x1f && b == 0x8b }
            if (zipped) return
            val tmp = File(file.parentFile, file.name + ".zip.tmp")
            val decodedDigest = MessageDigest.getInstance("MD5")
            java.security.DigestInputStream(file.inputStream(), decodedDigest).use { input -> fastGzip(tmp.outputStream()).use { out -> input.copyTo(out, 64 * 1024) } }
            val modified = file.lastModified()
            if (!stampFile(file).exists()) markChanged(file)
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
            file.setLastModified(modified)
            DownloadContent.remember(file, DownloadContent.fingerprint(decodedDigest))
            LIVE_REPORT.add("Saved \"${file.name}\" zipped to save space")
        }.onFailure {
            runCatching { File(file.parentFile, file.name + ".zip.tmp").delete() }
            Log.w(TAG, "Couldn't zip ${file.name}", it)
        }
    }

    private fun openMaybeGzip(file: File, onProgress: ((Long) -> Unit)? = null): InputStream {
        val raw: InputStream = if (onProgress == null) file.inputStream() else ProgressInputStream(file.inputStream(), onProgress)
        val input = BufferedInputStream(raw, 64 * 1024)
        input.mark(2)
        val b1 = input.read()
        val b2 = input.read()
        input.reset()
        val decoded = if (b1 == 0x1f && b2 == 0x8b) BufferedInputStream(GZIPInputStream(input, 64 * 1024)) else input
        return if (file.name.endsWith(".xml") || file.name.endsWith(".m3u")) DownloadContent.observe(file, decoded) else decoded
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        else -> "${bytes / 1024} KB"
    }

    /** Counts what's been read from a file, for "Reading guide… 45%". */
    private class ProgressInputStream(inner: InputStream, private val onProgress: (Long) -> Unit) : java.io.FilterInputStream(inner) {
        private var done = 0L
        override fun read(): Int = super.read().also { if (it >= 0) { done++; onProgress(done) } }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) { done += it; onProgress(done) } }
        override fun skip(n: Long): Long = super.skip(n).also { done += it }
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    /** What phone versions before 2026-12-09 called a built-in guide (a 64-bit FNV-1a of its link). */
    private fun oldPhoneGuideId(url: String): String {
        var h = -3750763034362895579L
        for (ch in url) {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return "auto_" + h.toULong().toString(16).padStart(16, '0')
    }

    companion object {
        private const val XTREAM_LIVE_HEADER = "#EXTM3U nuvio-live-only=\"1\"\n"

        private const val TAG = "LiveTvRepository"
        private const val MIN_GUIDE_FOR_COLLAPSE_CHECK = 50
        private const val GUIDE_COLLAPSE_ACCEPT_AFTER = 3
        private const val GUIDE_COLLAPSE_FILE = "guide_collapse_check"

        /**
         * Whether this read collapsed badly enough, on a big enough guide, on an early enough
         * download in a row, that the stored guide must be kept instead of replaced. A guide
         * that really did shrink is accepted on the [GUIDE_COLLAPSE_ACCEPT_AFTER]rd download
         * in a row that finds it the same way.
         */
        internal fun guideReadCollapsed(before: Int, after: Int, seen: Int): Boolean =
            before >= MIN_GUIDE_FOR_COLLAPSE_CHECK && after * 2 < before && seen < GUIDE_COLLAPSE_ACCEPT_AFTER
        private const val HOUR = 60L * 60L * 1000L
private const val MAX_DIRECT_BASE_KEYS = 1_024
        /** A server time zone lookup that failed is tried again after this long. */
        private const val ZONE_RETRY_MS = 2L * 60L * 1000L
        /** A worked-out time zone (fixed offset) is looked up again after this long, in the background. */
        private const val ZONE_RECHECK_MS = 12L * 60L * 60L * 1000L
        /** How much of the provider's guide is read to find its time zone. */
        private const val GUIDE_PROBE_BYTES = 64 * 1024
        /** How often to look for playlists and guides past their update time while the app is open. */
        private const val STALE_CHECK_MS = 30L * 60L * 1000L
        /** Opening Live TV doesn't check again this soon after the last automatic check. */
        private const val RECHECK_GAP_MS = 5L * 60L * 1000L
        /** Extra guide hours read ahead, so the window moves along a few times a day, not constantly. */
        /** The most channels of one group whose listings are loaded for every day ahead. */
        private const val MAX_FULL_RANGE_CHANNELS = 400
        // 3: reparse saved XMLTV files once to recover language-tagged programme titles.
        private const val GUIDE_CACHE_VERSION = 4
        /**
         * A guide file that had more days than were kept is read again after this long even when
         * the file itself hasn't changed, so its later days come in (see buildProgramsInner).
         */
        private const val REUSE_MAX_AGE_MS = 20 * HOUR
        private const val MAX_SAVED_LISTINGS = 300_000
        /** Titles guides use when they have no real listing. */
        private val PLACEHOLDER_TITLES = Regex(
            """(programming|program|programme|no information|no info|no program information|no programme information|""" +
                """to be announced|tba|tbd|n/?a|off air|no data|no epg|not available|information not available|""" +
                """regular programming|scheduled programming|paid programming|coming soon|no program guide available|""" +
                """aktuell keine uhd.sendung.*|derzeit keine sendung.*|keine (programm)?informationen?( verfügbar)?|sendepause)\.?"""
        )
        /** A movie or episode in an M3U (by its link), not a live channel. */
        /** An Xtream channel, movie or episode link, with the login in it. */
        private val XTREAM_CHANNEL_LINK = Regex(
            """^(https?://[^/\s?#]+)/(?:live/|movie/|series/)?([^/\s?#]+)/([^/\s?#]+)/\d+(?:\.[A-Za-z0-9]+)?(?:\?.*)?$""",
            RegexOption.IGNORE_CASE
        )

        fun isVodEntry(url: String): Boolean = PlaylistLinks.classify(url) == PlaylistLinks.Kind.VOD

        /** "S01E02", "S1 E2", "S01.E02": named like a series episode, not a channel. */
        private val EPISODE_NAME = Regex("""\bS\d{1,3}\s*[._-]?\s*E\d{1,4}\b""", RegexOption.IGNORE_CASE)

        /**
         * A playlist whose links say what each entry is (/live/, /movie/, /series/): at least 50
         * marked, and no more than 1 in 100 unmarked. Many providers' live links have no marker at
         * all, so the stray check only applies where nearly everything has one.
         */
        internal fun isMarkedPlaylist(marked: Int, unmarked: Int): Boolean =
            marked >= 50 && unmarked * 100 <= marked

        /**
         * A stray entry in a marked playlist: no marker in its link and named like an episode.
         * Providers' exports sometimes tack these on; they showed up as one-item Live TV groups
         * ("EURO Russian" with "RU | Telekanal S02 E02"). A marked live channel is never one.
         */
        internal fun isStrayEntry(e: M3uEntry): Boolean =
            !PlaylistLinks.hasLivePath(e.url) && EPISODE_NAME.containsMatchIn(e.name)

        /** "Programming", "No information", "To Be Announced"… (no real show to show a poster for). */
        fun isPlaceholderTitle(title: String): Boolean = PLACEHOLDER_TITLES.matches(title.trim().lowercase())

        const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 12; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
        /** Tried for M3U links that don't send channels to [DEFAULT_UA] (see downloadM3u). */
        const val PLAYER_UA = "VLC/3.0.20 LibVLC/3.0.20"
        /** Some servers know only Kodi: at the same address everybody else finds the provider's web page. */
        const val KODI_UA = "Kodi/21.2 (Linux; Android 12) App_Bitness/64 Version/21.2-Git:20250112-1f8d6f5e4c"
        /** Answers a guide server gives a user agent it doesn't like (see downloadGuide). */
        private val GUIDE_AGENT_RETRY_CODES = setOf(401, 403, 404, 406, 451, 884)

        private val qualityTokens = Regex("""\b(fhd|uhd|hd|sd|4k|8k|hevc|h265|h264|1080p|720p|backup|raw)\b|\b(?:fhd|uhd|hd|sd)?\s?\d{2,3}\s?fps\b""")
        private val uhdMark = Regex("""uhd|(?<!\d)4k""", RegexOption.IGNORE_CASE)
        internal fun isUhd(name: String): Boolean = uhdMark.containsMatchIn(name)
        private val prefixToken = Regex("""^[a-z]{2,3}\s*[:|]\s*""")
        private val leadingSymbols = Regex("""^[^\p{L}\p{N}\[(|]+""")
        private val bracketed = Regex("""\[.*?]|\(.*?\)""")

        private val countryEnd = Regex("""(\.(com|co|net|tv))?\.[a-z]{2}$""", RegexOption.IGNORE_CASE)

        /** A guide or tvg-id as a name: "GloboSP.br" -> "globosp". */
        internal fun idName(id: String): String = normalize(id.trim().replace(countryEnd, ""))

        /**
         * Country codes a guide id or a channel's tag can name, as the area they belong to. Places
         * whose providers often mix each other's channels under one tag share an area (Germany,
         * Austria and Switzerland; the UK and Ireland; the US and Canada; Australia and New
         * Zealand), so only clearly different countries are told apart. Codes that are just as
         * often a language (EN, ES, AR, PT…) aren't here: those never block a match.
         */
        private val COUNTRY_AREA: Map<String, String> = buildMap {
            listOf("de", "at", "ch").forEach { put(it, "dach") }
            listOf("uk", "gb", "ie").forEach { put(it, "ukie") }
            listOf("us", "ca").forEach { put(it, "usca") }
            listOf("au", "nz").forEach { put(it, "aunz") }
            listOf("fr", "it", "nl", "be", "pl", "bg", "ro", "hu", "gr", "tr", "se", "no", "dk", "fi", "cz", "sk",
                "hr", "rs", "si", "ba", "mk", "al", "ua", "lt", "lv", "ee", "in", "pk", "br", "mx", "il", "za")
                .forEach { put(it, it) }
        }
        private val guideCountryRx = Regex("""\.([a-z]{2})(?:@.*)?$""", RegexOption.IGNORE_CASE)
        private val tagCountryRx = Regex("""^\s*[\[(]?([A-Za-z]{2})[\])]?\s*[|:\-]""")

        /** "TV1.bg" -> Bulgaria's area; null when the id names no country (or a language-like code). */
        internal fun guideCountry(id: String): String? =
            guideCountryRx.find(id.trim())?.groupValues?.get(1)?.lowercase()?.let { COUNTRY_AREA[it] }

        /** "AT| TV1 HD" (or a group "AT | Sport") -> Austria's area; null when it doesn't say. */
        internal fun channelCountry(c: LiveChannel): String? =
            tagCountryRx.find(c.name)?.groupValues?.get(1)?.lowercase()?.let { COUNTRY_AREA[it] }
                ?: tagCountryRx.find(c.group)?.groupValues?.get(1)?.lowercase()?.let { COUNTRY_AREA[it] }

        /** [list] without the channels that clearly belong to another country than [area] (null: none left). */
        internal fun sameCountry(list: GuideMatchIndex.Hits, area: String?): GuideMatchIndex.Hits? =
            if (area == null) list else list.filter { c -> channelCountry(c).let { it == null || it == area } }

        internal fun normalize(name: String): String {
            // Fancy letters read as plain ones ("ᴿᴬᵂ ⁶⁰ᶠᵖˢ" is "RAW 60fps", so it's dropped like the
            // plain words are), and emoji or symbols in front ("📺 TV: A&E") don't hide the tag.
            val plain = if (name.all { it.code < 0x80 }) name else com.nuvio.tv.livetv.ui.ChannelNameSort.foldFancy(name)
            var n = plain.lowercase().trim()
            n = n.replace(leadingSymbols, "")
            n = n.replace(prefixToken, "")
            n = n.replace(bracketed, " ")
            n = n.replace(qualityTokens, " ")
            return n.filter { it.isLetterOrDigit() }
        }
    }
}

/** Up to [n] bytes from the start of a stream (InputStream.readNBytes needs Android 13). */
private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
    val buf = ByteArray(n)
    var total = 0
    while (total < n) {
        val r = read(buf, total, n - total)
        if (r < 0) break
        total += r
    }
    return buf.copyOf(total)
}
