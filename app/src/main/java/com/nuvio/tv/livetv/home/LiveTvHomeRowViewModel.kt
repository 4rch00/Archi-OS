package com.nuvio.tv.livetv.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.player.LivePlaybackState
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.livetv.ui.LiveTvSession
import com.nuvio.tv.livetv.ui.LiveTvViewModel
import com.nuvio.tv.livetv.ui.channelInGroup
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

private data class HomeRowViewport(val first: Int, val last: Int)

/**
 * Home's Live TV row: only the row's channels and what's on them now and next. Rows keep their
 * membership independent of guide residency; only the visible page and a small lookahead are
 * turned into cards and requested from the stored guide.
 */
@HiltViewModel
class LiveTvHomeRowViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences,
    private val playback: LiveTvPlaybackController,
    private val session: LiveTvSession,
    channelStore: com.nuvio.tv.livetv.data.LiveTvChannelStore,
    private val recorder: com.nuvio.tv.livetv.record.LiveTvRecorder,
    driveSync: com.nuvio.tv.livetv.sync.LiveTvDriveSync,
    profileDrive: com.nuvio.tv.livetv.sync.ProfileDriveSyncManager,
    // Created with Home, so the player's settings and memory are in place before anything plays.
    @Suppress("unused") private val hooks: com.nuvio.tv.livetv.player.LiveTvPlayerHooks
) : ViewModel() {

    private val settings: StateFlow<LiveTvSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvSettings())
    private val userState: StateFlow<LiveUserState> = prefs.userState
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveUserState())

    val playbackState: StateFlow<LivePlaybackState> = playback.state

    private val _now = MutableStateFlow(System.currentTimeMillis())
    val now: StateFlow<Long> = _now

    /** Shared by the Home cards and the guide prefetcher; unrelated saves skip selection. */
    private val rowChannels = homeRowChannelSelections(
        channelStore.displayChannels, userState, settings, viewModelScope
    )

    private val viewport = MutableStateFlow<HomeRowViewport?>(null)
    private val rowChannelKeys = MutableStateFlow<List<String>>(emptyList())
    private val orderedRows = rowChannels.map { (list, settings) ->
        (if (settings.homeRowSort == "number") list.sortedBy { it.number } else list) to settings
    }.flowOn(Dispatchers.Default)

    val homeRow: StateFlow<List<LiveTvViewModel.HomeRowEntry>> = combine(
        orderedRows, repository.programs, repository.confirmedEmptyGuideKeys, now
    ) { (list, s), programs, emptyKeys, nowMs ->
        if (!s.homeRowEnabled || list.isEmpty()) return@combine emptyList()
        val row = HomeLiveRow("legacy", HomeLiveRow.KIND_CHANNELS, homeRowGroup(s),
            sort = s.homeRowSort, hidePlaceholders = s.homeRowHidePlaceholders)
        buildHomeRowWindow(
            row, list, list.size, programs, emptyKeys, nowMs, s.epgOffsetMinutes, false,
            repository::guideKeyFor
        ).entries
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun onRowWindow(firstVisible: Int, lastVisible: Int) {
        viewport.value = HomeRowViewport(firstVisible, lastVisible)
    }

    internal fun requestCards(keys: List<String>) = repository.loadChannelsNow(keys)

    fun onRowFocus(index: Int, key: String) {
        repository.noteGuideFocus(key)
        onRowWindow(index, index)
    }

    override fun onCleared() {
        repository.noteGuideFocus(null)
        super.onCleared()
    }

    init {
        viewModelScope.launch(Dispatchers.Default) {
            repository.needsHomeGuide.distinctUntilChanged().collectLatest { generation ->
                if (generation == null) return@collectLatest
                _now.value = System.currentTimeMillis()
                val keys = rowChannelKeys.value.ifEmpty {
                    rowChannels.replayCache.lastOrNull()?.let { (list, s) ->
                        homeGuideKeys(list, s.homeRowHidePlaceholders, s.homeRowSort)
                    }.orEmpty().take(HOME_ROW_REQUEST_BUDGET)
                }
                if (keys.isNotEmpty()) repository.loadChannelsNow(keys)
            }
        }
        // Google Drive sync (if connected): pick up a newer setup from another TV.
        driveSync.start()
        profileDrive.start()
        repository.ensureLoaded(updateCheckDelayMs = 20_000)
        repository.refreshIfStale()
        viewModelScope.launch {
            while (true) {
                // Nothing to keep up to date while a movie or episode plays in Nuvio's player.
                com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
                _now.value = System.currentTimeMillis()
                // Only this row's visible channels (+ lookahead), never the whole row membership.
                val keys = rowChannelKeys.value
                if (keys.isNotEmpty()) repository.loadChannelsNow(keys)
                delay(30_000)
            }
        }
        val demand = combine(homeRow, viewport) { ordered, vp ->
            if (ordered.isEmpty()) return@combine emptyList()
            val first = (vp?.first ?: 0).coerceIn(0, ordered.lastIndex)
            val last = (vp?.last ?: (minOf(ordered.size, HOME_ROW_PAGE_SIZE) - 1)).coerceIn(first, ordered.lastIndex)
            val from = (first - 2).coerceAtLeast(0)
            val to = (last + HOME_ROW_LOOKAHEAD).coerceAtMost(ordered.lastIndex)
            ordered.subList(from, minOf(to + 1, from + 96)).map { it.channel.key }
        }.flowOn(Dispatchers.Default).distinctUntilChanged()
        viewModelScope.launch {
            demand.collectLatest { keys ->
                rowChannelKeys.value = keys
                if (keys.isEmpty()) return@collectLatest
                delay(120)
                repository.loadChannelsNow(keys)
            }
        }
    }

    /** Home screen: play [channel] (the guide then opens on the row's group behind it). */
    fun playFromHome(channel: LiveChannel) {
        val groupId = homeRowGroup(settings.value)
        session.currentGroupId.value = groupId
        // Another channel from a provider that's recording: the recording holds a connection.
        recorder.recordings.value.firstOrNull {
            it.isRecording && it.channelKey != channel.key &&
                repository.channels.value.firstOrNull { c -> c.key == it.channelKey }?.sourceId == channel.sourceId
        }?.let { rec ->
            if (playback.playingChannel?.key != channel.key) {
                com.nuvio.tv.livetv.record.LiveTvNotice.show(
                    "Recording \"${rec.title}\" is using a connection to this provider. If this channel doesn't play, your account may allow only one at a time."
                )
            }
        }
        playback.play(channel)
        // Remember the group you watched in, so Live TV reopens there.
        val adult = com.nuvio.tv.livetv.parental.ParentalControls.isAdult(channel.group) ||
            com.nuvio.tv.livetv.parental.ParentalControls.isAdult(channel.name)
        viewModelScope.launch {
            prefs.recordWatched(channel.key, addToRecent = !adult)
            if (channelInGroup(channel, groupId, prefs.userState.first())) prefs.setLastGroup(groupId)
        }
    }

    fun markFullscreenOpened() {
        session.returningFromFullscreen = true
    }
}
