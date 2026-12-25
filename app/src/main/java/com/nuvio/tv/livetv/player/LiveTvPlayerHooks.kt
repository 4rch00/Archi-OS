package com.nuvio.tv.livetv.player

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.ui.LiveTvFullscreen
import com.nuvio.tv.livetv.ui.backupName
import com.nuvio.tv.livetv.ui.plainStationLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the Live TV player asks of the rest of the app (remember an audio track, switch to a
 * backup channel, carry on a replay that stalled…), set up once for the whole app.
 *
 * Each Live TV screen used to set these itself; the last screen opened took them over, and when
 * it closed they quietly stopped working. Now they're set here and never change. The two that
 * need a screen (switching to a backup channel, carrying on a replay) go to the newest Live TV
 * screen still open.
 */
@Singleton
class LiveTvPlayerHooks @Inject constructor(
    private val playback: LiveTvPlaybackController,
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository,
    private val channelStore: com.nuvio.tv.livetv.data.LiveTvChannelStore,
    private val profileManager: ProfileManager,
) {
    /** A Live TV screen that can switch to a backup channel and carry on a stalled replay. */
    interface Owner {
        fun onLiveFailure(channelKey: String, canTry: (LiveChannel) -> Boolean): Boolean
        fun onCatchupStalled(): Boolean
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val owners = ArrayList<Owner>()

    /** Channels by backup name (see [backupName]), worked out once for every screen; null until first worked out. */
    @Volatile internal var backupIndex: BackupIndex? = null
        private set

    private val _backupIndexVersion = MutableStateFlow(0)
    /** Bumped when [backupIndex] is rebuilt, so an open player stops hiding the backup button. */
    val backupIndexVersion: StateFlow<Int> = _backupIndexVersion.asStateFlow()

    /** Playlist id -> the kind of catch-up link that last worked there (this session only). */
    val catchupForms = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val playlistNoHls: StateFlow<Map<String, Long>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupNoHlsSince } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Playlist id -> the catch-up format picked in its settings ("" = Automatic). */
    private val playlistCatchupFormat: StateFlow<Map<String, String>> = prefs.playlists
        .map { l -> l.associate { it.id to it.catchupFormat } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Playlist id -> the shows HLS catch-up failed on (while TS worked) in this app run. */
    private val hlsFailedShows = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()

    private val dispatcharrIds: StateFlow<Set<String>> = prefs.playlists
        .map { l -> l.filter { it.isDispatcharr }.mapTo(HashSet()) { it.id } }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val autoFormatIds = prefs.playlists.map { sources ->
        sources.filter { it.streamFormat == "auto" && !it.isStalker && !it.isAddon && !it.isSeries }
            .mapTo(HashSet()) { it.id }.toSet()
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    fun register(owner: Owner) = synchronized(owners) { owners.remove(owner); owners += owner }

    fun unregister(owner: Owner) = synchronized(owners) { owners.remove(owner) }

    private fun newestOwner(): Owner? = synchronized(owners) { owners.lastOrNull() }

    init {
        playback.onLiveFailure = { key, canTry -> newestOwner()?.onLiveFailure(key, canTry) ?: false }
        playback.dispatcharrSources = { dispatcharrIds.value }
        playback.autoFormatSources = { autoFormatIds.value }
        playback.onCatchupStalled = { newestOwner()?.onCatchupStalled() ?: false }
        // The audio track picked on each channel, remembered and used every time it plays.
        playback.onAudioChosen = { key, audio -> scope.launch { prefs.setChannelAudio(key, audio) } }
        // Same for captions: on or off, as you left them on that channel.
        playback.onCaptionsChosen = { key, captions -> scope.launch { prefs.setChannelCaptions(key, captions) } }
        // A provider whose catch-up only works as TS: ask for TS for a day (saves a failed HLS
        // try, about a second, on every replay), then try HLS again. Only after HLS failed on two
        // different shows: one failure (a hiccup, the provider turning away a second connection
        // while a catch-up recording downloads) used to switch the provider to TS, which some
        // providers send far slower. Never when the playlist's catch-up format is picked.
        playback.onCatchupHlsUnsupported = { sourceId, show ->
            if (playlistCatchupFormat.value[sourceId].isNullOrBlank()) {
                val shows = hlsFailedShows.getOrPut(sourceId) { java.util.Collections.synchronizedSet(HashSet()) }
                shows += show ?: "?"
                if (shows.size < 2) {
                    com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Catch-up: HLS didn't work for this replay; played as TS (HLS still tried first next time)")
                } else scope.launch {
                    shows.clear()
                    com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Catch-up: this provider doesn't do HLS replays; using TS for the next day")
                    val now = System.currentTimeMillis()
                    prefs.updatePlaylists { l -> l.map { if (it.id == sourceId) it.copy(catchupNoHlsSince = now) else it } }
                }
            }
        }
        playback.onCatchupLinkWorked = { sourceId, form ->
            // The "other clock" link can play (an earlier show) even when it's wrong: never put it first.
            if ("+clock" !in form) {
                val before = catchupForms.put(sourceId, form)
                if (before != form) {
                    if (form != "hls" && form != "ts") {
                        com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Catch-up: this provider answers the \"$form\" kind of link; trying it first from now on")
                    }
                    prefs.setCatchupLinkForm(sourceId, form)
                }
            }
        }
        // The kinds of link learned in earlier runs, so the first replay after a restart doesn't
        // go through every kind again.
        scope.launch(Dispatchers.IO) {
            // Once, after updating: forget the "HLS doesn't work here" learned before (one failed
            // replay was enough, and it never wore off), so stuck TVs get HLS back.
            prefs.forgetLearnedCatchupHlsOnce()
            val forms = prefs.catchupLinkForms()
            forms.forEach { (sourceId, form) -> catchupForms.putIfAbsent(sourceId, form) }
            val named = forms.filterValues { it != "hls" && it != "ts" }
            if (named.isNotEmpty()) com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                "Catch-up: link kinds remembered from earlier runs for ${named.size} playlist" + if (named.size == 1) "" else "s"
            )
        }
        playback.onCatchupHlsWorks = { sourceId ->
            hlsFailedShows.remove(sourceId)
            if ((playlistNoHls.value[sourceId] ?: 0L) > 0L) scope.launch {
                com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Catch-up: HLS replays work on this provider again")
                prefs.updatePlaylists { l -> l.map { if (it.id == sourceId) it.copy(catchupNoHlsSince = 0L) else it } }
            }
        }
        // Channels by their "backup name", worked out away from the screen whenever the list
        // changes: looking through every channel when one failed ran on the main thread and,
        // with a big playlist, froze the app until Android closed it.
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.channelIndexing) {
            // Matched by the provider's own names (so the same copies are found as before), then
            // each shown as it is everywhere else: the logo setting (playlist or EPG), picked
            // logos and your names.
            kotlinx.coroutines.flow.combine(repository.channels, channelStore.displayChannels) { raw, shown -> raw to shown }
                .collectLatest { (raw, shown) ->
                    if (backupIndex?.source !== raw) backupIndex = null
                    if (raw.size != shown.size) return@collectLatest
                    val index = BackupIndex(raw, shown)
                    for (position in raw.indices.reversed()) {
                        if (position % 512 == 0) kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (raw[position].key != shown[position].key) return@collectLatest
                        index.add(position, ::backupName)
                    }
                    backupIndex = index
                    _backupIndexVersion.value++
                }
        }
        scope.launch { prefs.userState.collect { playback.channelAudio = it.channelAudio; playback.channelCaptions = it.channelCaptions } }
        scope.launch {
            prefs.settings.collect {
                playback.autoReconnect = it.autoReconnect
                playback.catchupCache = it.catchupCache
                playback.audioPassthrough = it.audioPassthrough
                playback.bufferSize = it.bufferSize
                playback.adaptiveLiveBufferEnabled = it.adaptiveLiveBufferEnabled
                playback.timeshiftEnabled = it.timeshiftEnabled
                playback.timeshiftMinutes = it.timeshiftMinutes
                playback.rewindAlways = it.timeshiftEnabled && it.rewindAlways
                playback.setBufferStorage(it.recordingStorage)
                playback.captionsByDefault = it.captionsByDefault
            }
        }
    }
}

// Backup lookup contributed by ghbarker (2026) for Nuvio + IPTV.
// https://github.com/homelessbrian/NuvioPlusIPTV
/**
 * Keep two integers per feed instead of retaining every normalized name and singleton list.
 * Zero means no link. A bucket narrows the lookup, but only a full name match is a backup.
 */
internal class BackupIndex(
    val source: List<LiveChannel>,
    private val displayed: List<LiveChannel>
) {
    private val heads = IntArray(source.size.coerceAtLeast(1))
    private val next = IntArray(source.size)

    private fun bucket(hash: Int) = (hash and Int.MAX_VALUE) % heads.size

    fun add(position: Int, normalize: (String) -> String) {
        val name = source[position].name
        // For plain ASCII labels the normalized key is lowercase with spaces removed.
        // Compute its String hash directly, without creating two strings per channel.
        val hash = if (plainStationLabel(name)) {
            if (name.length < 2) return
            var value = 0
            for (c in name) if (c != ' ') value = 31 * value + c.lowercaseChar().code
            value
        } else {
            val key = normalize(name)
            if (key.length < 2) return
            key.hashCode()
        }
        val slot = bucket(hash)
        next[position] = heads[slot]
        heads[slot] = position + 1
    }

    operator fun get(name: String): List<LiveChannel> = buildList {
        var link = heads[bucket(name.hashCode())]
        while (link != 0) {
            val position = link - 1
            val channel = source[position]
            if (backupName(channel.name) == name) add(displayed[position])
            link = next[position]
        }
    }
}
