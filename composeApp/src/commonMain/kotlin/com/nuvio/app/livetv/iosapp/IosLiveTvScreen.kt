package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.diagnostics.DebugReportHost
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.livetv.LiveTvPlayRequest
import com.nuvio.app.features.settings.DebugReportDialog
import com.nuvio.app.livetv.data.CatchupUrlBuilder
import com.nuvio.app.livetv.data.LiveTvStatus
import com.nuvio.app.livetv.data.StalkerClient
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.model.Reminder
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.LiveTvNotice
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.RecordingResume
import com.nuvio.app.livetv.record.RecordingStatus
import com.nuvio.app.livetv.sync.LiveTvDriveSync
import com.nuvio.app.music.shareMusicText
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

private enum class IosLiveTvTab(val label: String) {
    Channels("Channels"),
    Guide("Guide"),
    Recordings("Recordings"),
    Sports("Sports"),
    OnDemand("On Demand"),
    Playlists("Playlists"),
    Settings("Settings"),
}

private enum class AddSourceMode(val label: String) {
    M3u("M3U"),
    Xtream("Xtream"),
    Stalker("Stalker"),
}

/**
 * The Live TV screen for iOS: the Channels tab (group filter, search, in-screen player), the
 * Guide tab (what's on now and next from the EPG, with reminder, record and series toggles), the
 * Recordings tab (what's recording now, scheduled shows and series rules, saved recordings with
 * playback, combine and delete), the Sports tab, the On Demand tab (movies and series imported
 * from the user's sources, with categories, search, series details and in-screen playback), the
 * Playlists tab (add M3U / Xtream / Stalker sources and XMLTV guide links, refresh,
 * enable/disable, remove) and a small Settings tab. All data and downloads come from the shared
 * Live TV stack via [IosLiveTvSession].
 */
@Composable
fun IosLiveTvScreen(
    modifier: Modifier = Modifier,
    onPlay: (LiveTvPlayRequest) -> Unit = {},
) {
    val session = remember { IosLiveTvSession }
    val scope = rememberCoroutineScope()
    val channels by session.channels.collectAsState()
    val playlists by session.playlists.collectAsState()
    val settings by session.settings.collectAsState()
    val status by session.status.collectAsState()
    val programs by session.programs.collectAsState()
    val epgSources by session.epgSources.collectAsState()
    val userState by session.userState.collectAsState()
    val unlockedGroups by session.unlockedGroups.collectAsState()
    // Recordings and scheduled recordings from the shared recorder/scheduler.
    val recordings by session.recorder.recordings.collectAsState()
    val schedules by session.scheduler.schedules.collectAsState()
    val seriesRules by session.scheduler.series.collectAsState()
    val combineProgress by session.recorder.combineProgress.collectAsState()
    val liveNotice by LiveTvNotice.current.collectAsState()
    val bottomPadding = LocalNuvioBottomNavigationOverlayPadding.current
    // Nuvio Cloud sync (Setup Sync): the one-time save/choose prompt is shown over the screen.
    val cloudSync = session.cloudSync
    val cloudState by cloudSync.state.collectAsState()

    // Per-profile lists from LiveTvPreferences; empty until the stored preferences have loaded.
    val favorites = userState?.favorites.orEmpty()
    val recent = userState?.recent.orEmpty()
    val hiddenKeys = userState?.hiddenChannels.orEmpty()
    val hiddenGroupIds = userState?.hiddenGroups.orEmpty()
    val favoriteKeys = remember(favorites) { favorites.toSet() }
    // Parental controls: groups needing the PIN right now (none without a 4-digit PIN in settings).
    val effectiveLockedIds = remember(
        userState?.lockedGroups,
        channels,
        settings.parentalPin,
        settings.lockAdultContent,
        unlockedGroups,
    ) {
        ltvEffectiveLockedGroupIds(
            parentalPin = settings.parentalPin,
            lockedGroups = userState?.lockedGroups.orEmpty(),
            channels = channels,
            lockAdultContent = settings.lockAdultContent,
            unlocked = unlockedGroups,
        )
    }
    // Channels this profile can browse: hidden channels and hidden groups are left out, then any
    // channel in a locked group that hasn't been opened with the PIN this session. The channel
    // store keeps hidden channels (and groups) in its list; the screens filter them out here.
    val browsingChannels = remember(channels, hiddenKeys, hiddenGroupIds) {
        if (hiddenKeys.isEmpty() && hiddenGroupIds.isEmpty()) {
            channels
        } else {
            channels.filter { it.key !in hiddenKeys && it.groupId !in hiddenGroupIds }
        }
    }
    val lockedChannelKeys = remember(browsingChannels, effectiveLockedIds) {
        if (effectiveLockedIds.isEmpty()) {
            emptySet<String>()
        } else {
            val keys = HashSet<String>()
            browsingChannels.forEach { channel -> if (channel.groupId in effectiveLockedIds) keys.add(channel.key) }
            keys
        }
    }
    val visibleChannels = remember(browsingChannels, lockedChannelKeys) {
        if (lockedChannelKeys.isEmpty()) browsingChannels else browsingChannels.filter { it.key !in lockedChannelKeys }
    }
    // Display group name (what the group chips are labelled with) -> locked group ids under it.
    val lockedGroupIdsByName: Map<String, Set<String>> = remember(browsingChannels, effectiveLockedIds) {
        if (effectiveLockedIds.isEmpty()) {
            emptyMap()
        } else {
            val out = LinkedHashMap<String, Set<String>>()
            browsingChannels.forEach { channel ->
                if (channel.groupId in effectiveLockedIds) {
                    val name = channel.group.ifBlank { "Other" }
                    out[name] = (out[name] ?: emptySet()) + channel.groupId
                }
            }
            out
        }
    }
    val lockedGroupChips = remember(lockedGroupIdsByName, browsingChannels) {
        lockedGroupIdsByName.entries
            .map { entry -> entry.key to browsingChannels.count { it.groupId in entry.value } }
            .sortedBy { it.first.lowercase() }
    }

    var selectedTab by remember { mutableStateOf(IosLiveTvTab.Channels) }
    // Kept on the screen so the filter survives opening the player or another tab for a moment.
    var channelQuery by remember { mutableStateOf("") }
    var channelGroup by remember { mutableStateOf<String?>(null) }
    // Channels tab quick filter: All / Favorites / Recent.
    var channelView by remember { mutableStateOf(LtvChannelView.All) }
    // Guide view option: leave out channels that have no listings for now or next.
    var hideGuideWithoutPrograms by remember { mutableStateOf(false) }
    var playingChannel by remember { mutableStateOf<LiveChannel?>(null) }
    // An On Demand movie/episode playing over the screen (the tab stays composed underneath).
    var vodPlayback by remember { mutableStateOf<IosVodPlayback?>(null) }
    // Bumped when the in-screen player closes so the Recordings tab re-reads RecordingResume.
    var resumeRevision by remember { mutableStateOf(0) }
    // Bumped when the Recordings tab opens / refreshes so storage numbers are re-read.
    var recordingsRefreshTick by remember { mutableStateOf(0) }
    var banner by remember { mutableStateOf<LtvBanner?>(null) }
    var bannerSerial by remember { mutableStateOf(0) }
    var showAddSheet by remember { mutableStateOf(false) }
    var addSubmitting by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf<PlaylistSource?>(null) }
    var showAddEpg by remember { mutableStateOf(false) }
    var addEpgSubmitting by remember { mutableStateOf(false) }
    var addEpgError by remember { mutableStateOf<String?>(null) }
    var confirmRemoveEpg by remember { mutableStateOf<EpgSource?>(null) }
    var confirmHideChannel by remember { mutableStateOf<LiveChannel?>(null) }
    // The full-screen Channels & groups manager (null = closed), opened from Settings.
    var manageSection by remember { mutableStateOf<LtvManageSection?>(null) }
    // A locked group waiting for the parental PIN (from a locked chip or from opening a channel).
    var unlockRequest by remember { mutableStateOf<LtvUnlockRequest?>(null) }
    // "Schedule a recording" dialog opened from the Recordings tab.
    var showManualSchedule by remember { mutableStateOf(false) }

    fun notify(text: String, isError: Boolean = false) {
        banner = LtvBanner(text = text, isError = isError)
        bannerSerial += 1
    }

    // Messages from the recorder/scheduler (failed recordings, combine results, missed
    // schedules, low storage) show in the same banner as the screen's own.
    LaunchedEffect(liveNotice) {
        val current = liveNotice ?: return@LaunchedEffect
        notify(current.text)
        LiveTvNotice.clear(current)
    }

    // Opening the Recordings tab re-reads the recording folders and starts anything overdue.
    LaunchedEffect(selectedTab) {
        if (selectedTab == IosLiveTvTab.Recordings) {
            session.recorder.refresh()
            session.scheduler.fireOverdue()
            recordingsRefreshTick += 1
        }
    }

    // Opening Live TV: update anything past its refresh interval once the start-up check has run.
    LaunchedEffect(Unit) {
        session.refreshIfStale()
    }

    // Transient messages dismiss themselves (errors stay a little longer).
    LaunchedEffect(bannerSerial) {
        val current = banner
        if (current != null) {
            delay(if (current.isError) 7_000L else 4_500L)
            banner = null
        }
    }

    val refreshing = status.loading

    val refreshEverything: () -> Unit = {
        if (playlists.isNullOrEmpty()) {
            notify("Nothing to refresh yet. Add a source first.")
        } else {
            session.refresh()
            notify("Refreshing playlists, guide and On Demand…")
        }
    }

    // Re-downloads only the guides (standalone EPG sources and the playlists' own url-tvg/xmltv links).
    val refreshGuide: () -> Unit = {
        if (playlists.isNullOrEmpty() && epgSources.isNullOrEmpty()) {
            notify("Nothing to refresh yet. Add a playlist or a guide source first.")
        } else {
            session.refreshEpgOnly()
            notify("Refreshing guide…")
        }
    }

    // Starts a channel that is allowed to play (playable and not locked, or just unlocked with the PIN).
    val startChannel: (LiveChannel) -> Unit = { channel ->
        banner = null
        onPlay(channel.toPlayRequest())
        playingChannel = channel
        // Remember it as recently watched only once the channel actually opens in the player
        // (blocked / unsupported channels return above), like Android's tapChannel.
        scope.launch {
            try {
                session.recordWatched(channel.key, addToRecent = true)
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: Throwable) {
                // A failed history write shouldn't stop playback.
            }
        }
    }
    // Every play path (Channels, Guide, Sports, Favorites, Recent, the player) goes through here.
    val openChannel: (LiveChannel) -> Unit = { channel ->
        if (!isChannelPlayable(channel)) {
            notify(unsupportedChannelMessage(channel), isError = true)
        } else if (channel.groupId in effectiveLockedIds) {
            banner = null
            unlockRequest = LtvUnlockRequest(
                groupIds = setOf(channel.groupId),
                groupLabel = channel.group.ifBlank { "this group" },
                channel = channel,
            )
        } else {
            startChannel(channel)
        }
    }
    // Tapping a locked group chip asks for the PIN; once unlocked the group is selected like a normal chip.
    val requestGroupUnlock: (String) -> Unit = { name ->
        val ids = lockedGroupIdsByName[name].orEmpty()
        if (ids.isNotEmpty()) {
            banner = null
            unlockRequest = LtvUnlockRequest(
                groupIds = ids,
                groupLabel = name,
                selectGroup = name,
            )
        }
    }

    // Saves a favorites / hidden / recent change and reports a failure in the banner.
    val runUserAction: (suspend () -> Unit) -> Unit = { action ->
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notify("Couldn't save the change: ${e.message ?: "unknown error"}", isError = true)
            }
        }
    }
    val toggleFavorite: (String) -> Unit = { key -> runUserAction { session.toggleFavorite(key) } }

    val submitAdd: (suspend () -> Unit, String) -> Unit = { action, successText ->
        if (!addSubmitting) {
            addSubmitting = true
            addError = null
            scope.launch {
                try {
                    action()
                    addSubmitting = false
                    showAddSheet = false
                    notify(successText)
                } catch (e: CancellationException) {
                    addSubmitting = false
                    throw e
                } catch (e: Throwable) {
                    addError = e.message?.takeIf { it.isNotBlank() } ?: "Couldn't add the source."
                    addSubmitting = false
                }
            }
        }
    }

    val saveSettings: ((LiveTvSettings) -> LiveTvSettings) -> Unit = { transform ->
        scope.launch {
            try {
                session.updateSettings(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notify("Couldn't save the setting: ${e.message ?: "unknown error"}", isError = true)
            }
        }
    }

    // Plays a saved (or still growing) recording in the in-screen player. Progress is kept per
    // recording in RecordingResume, so playback carries on from where it was left.
    val playRecording: (LiveTvRecording) -> Unit = { rec ->
        banner = null
        val url = session.recorder.playUrl(rec)
        val mediaPath = session.recorder.playbackPath(rec)
        if (url.isBlank() || !LiveTvPlatform.fileExists(mediaPath)) {
            notify(
                if (rec.isRecording) {
                    "Still recording — this one can be watched once its first part is saved."
                } else {
                    "This recording's file is missing."
                },
                isError = true,
            )
        } else {
            val resumePos = if (rec.status == RecordingStatus.FAILED) {
                0L
            } else {
                RecordingResume.load(RecordingResume.contentIdFor(rec.id))?.first?.takeIf { it >= 5_000L } ?: 0L
            }
            val plot = listOfNotNull(
                rec.episode?.takeIf { it.isNotBlank() },
                rec.description?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
                .ifBlank { rec.problem.orEmpty() }
                .takeIf { it.isNotBlank() }
            vodPlayback = IosVodPlayback(
                url = url,
                title = rec.title.ifBlank { rec.channelName.ifBlank { "Recording" } },
                startPositionMs = resumePos,
                subtitle = rec.channelName.takeIf { it.isNotBlank() },
                plot = plot,
                tag = if (rec.isRecording) "RECORDING" else "RECORDED",
                recordingId = rec.id,
            )
        }
    }

    Box(modifier.fillMaxSize().background(LiveTvIosColors.background)) {
        val playing = playingChannel
        if (playing != null) {
            val switchCandidates = remember(visibleChannels, playing.key) {
                visibleChannels.asSequence()
                    .filter { it.groupId == playing.groupId && it.key != playing.key && isChannelPlayable(it) }
                    .take(100)
                    .toList()
            }
            val playingRecording = recordings.firstOrNull { it.channelKey == playing.key && it.isRecording }
            key(playing.key) {
                IosLiveTvPlayerView(
                    channel = playing,
                    switchCandidates = switchCandidates,
                    showLogos = settings.showChannelLogos,
                    showNumbers = settings.showChannelNumbers,
                    onSwitchChannel = { next ->
                        if (isChannelPlayable(next)) {
                            onPlay(next.toPlayRequest())
                            playingChannel = next
                            scope.launch {
                                try {
                                    session.recordWatched(next.key, addToRecent = true)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (ignored: Throwable) {
                                    // A failed history write shouldn't stop playback.
                                }
                            }
                        }
                    },
                    onClose = { playingChannel = null },
                    favoriteKeys = favoriteKeys,
                    onToggleFavorite = toggleFavorite,
                    isRecording = playingRecording != null,
                    preferredAudio = userState?.channelAudio?.get(playing.key),
                    captionsPreference = userState?.channelCaptions?.get(playing.key),
                    onRecordNow = {
                        // 60 minutes by default; the recorder shows a notice for 24/7 channels and
                        // low storage, which the notice collector turns into the banner below.
                        val rec = session.recordNow(playing, playing.name.ifBlank { "Live TV" }, 60)
                        if (rec != null && rec.isRecording) notify("Recording started (60 min)")
                    },
                    onStopRecording = {
                        val active = recordings.firstOrNull { it.channelKey == playing.key && it.isRecording }
                        if (active != null) {
                            session.stopRecording(active.id)
                            notify("Stopping recording…")
                        }
                    },
                )
            }
            // The transient banner also draws over the player (below its top bar) so "Recording
            // started", "Stopping recording…" and recorder notices are visible while watching.
            banner?.let { current ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = 50.dp),
                ) {
                    LtvBannerBar(
                        banner = current,
                        onDismiss = { banner = null },
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                IosLiveTvTopBar(
                    tab = selectedTab,
                    onTabSelected = { selectedTab = it },
                    refreshing = refreshing,
                    onRefresh = refreshEverything,
                    onAdd = {
                        addError = null
                        showAddSheet = true
                    },
                )
                banner?.let { current ->
                    LtvBannerBar(banner = current, onDismiss = { banner = null })
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        IosLiveTvTab.Channels -> IosLiveTvChannelsTab(
                            channels = channels,
                            hiddenKeys = hiddenKeys,
                            favorites = favorites,
                            recent = recent,
                            selectedView = channelView,
                            playlists = playlists,
                            status = status,
                            settings = settings,
                            query = channelQuery,
                            selectedGroup = channelGroup,
                            onQueryChange = { channelQuery = it },
                            onSelectedGroupChange = { channelGroup = it },
                            onSelectedViewChange = { channelView = it },
                            onToggleFavorite = toggleFavorite,
                            onHideChannel = { channel -> confirmHideChannel = channel },
                            bottomPadding = bottomPadding,
                            onAddSource = {
                                addError = null
                                showAddSheet = true
                            },
                            onOpenPlaylists = { selectedTab = IosLiveTvTab.Playlists },
                            onOpenSettings = { selectedTab = IosLiveTvTab.Settings },
                            onRefresh = refreshEverything,
                            onChannelClick = openChannel,
                            hiddenGroupIds = hiddenGroupIds,
                            lockedKeys = lockedChannelKeys,
                            lockedGroupChips = lockedGroupChips,
                            onLockedGroupClick = requestGroupUnlock,
                        )

                        IosLiveTvTab.Guide -> IosLiveTvGuideTab(
                            // Hidden channels stay out of the Guide too, like the Android screen.
                            channels = visibleChannels,
                            playlists = playlists,
                            programs = programs,
                            status = status,
                            settings = settings,
                            query = channelQuery,
                            selectedGroup = channelGroup,
                            hideWithoutGuide = hideGuideWithoutPrograms,
                            onQueryChange = { channelQuery = it },
                            onSelectedGroupChange = { channelGroup = it },
                            onHideWithoutGuideChange = { hideGuideWithoutPrograms = it },
                            bottomPadding = bottomPadding,
                            onAddSource = {
                                addError = null
                                showAddSheet = true
                            },
                            onOpenPlaylists = { selectedTab = IosLiveTvTab.Playlists },
                            onRefresh = refreshEverything,
                            onChannelClick = openChannel,
                            onPlayCatchup = { channel, program ->
                                scope.launch {
                                    val playback = buildCatchupPlayback(channel, program)
                                    if (playback == null) {
                                        notify("That programme can't be replayed.")
                                    } else {
                                        banner = null
                                        playingChannel = null
                                        vodPlayback = playback
                                    }
                                }
                            },
                            onArchiveNeeded = { list -> session.repository.loadXtreamArchive(list) },
                            remindedKeys = remember(userState?.reminders) {
                                userState?.reminders
                                    ?.map { guideReminderId(it.channelKey, it.startMs) }
                                    ?.toSet()
                                    .orEmpty()
                            },
                            onToggleReminder = { channel, program ->
                                val alreadyReminded = userState?.reminders?.any {
                                    it.channelKey == channel.key && it.startMs == program.startMs
                                } == true
                                val showTitle = program.displayTitle().ifBlank { "Untitled" }
                                scope.launch {
                                    try {
                                        if (alreadyReminded) {
                                            session.removeReminder(channel.key, program.startMs)
                                            notify("Reminder removed for $showTitle")
                                        } else {
                                            session.addReminder(
                                                Reminder(
                                                    channelKey = channel.key,
                                                    channelName = channel.name,
                                                    title = showTitle,
                                                    startMs = program.startMs,
                                                )
                                            )
                                            notify("Reminder set for $showTitle")
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        notify(
                                            "Couldn't save the reminder: ${e.message ?: "unknown error"}",
                                            isError = true,
                                        )
                                    }
                                }
                            },
                            scheduledKeys = remember(schedules) {
                                schedules.map { guideRecordId(it.channel.key, it.startMs) }.toSet()
                            },
                            onToggleRecord = { channel, program ->
                                val showTitle = program.displayTitle().ifBlank { program.title.ifBlank { "that show" } }
                                if (session.scheduler.isScheduled(channel.key, program)) {
                                    session.cancelProgram(channel.key, program.startMs)
                                    notify("Recording cancelled for $showTitle")
                                } else {
                                    notify(session.scheduleProgram(channel, program))
                                }
                            },
                            seriesKeys = remember(seriesRules) {
                                seriesRules.map { guideSeriesKey(it.channel.key, it.title) }.toSet()
                            },
                            onToggleSeries = { channel, program ->
                                val key = guideSeriesKey(channel.key, program.title)
                                val existing = seriesRules.firstOrNull {
                                    guideSeriesKey(it.channel.key, it.title) == key
                                }
                                val showTitle = program.title.ifBlank { "that show" }
                                if (existing != null) {
                                    session.removeSeries(existing.id)
                                    notify("Series recording cancelled for $showTitle")
                                } else {
                                    notify(session.addSeries(channel, program))
                                }
                            },
                            lockedGroupChips = lockedGroupChips,
                            onLockedGroupClick = requestGroupUnlock,
                        )

                        IosLiveTvTab.Recordings -> {
                            val storage = remember(recordingsRefreshTick) { session.recorder.currentStorage() }
                            val freeBytes = remember(recordingsRefreshTick) { session.recorder.freeBytes() }
                            IosLiveTvRecordingsTab(
                                recordings = recordings,
                                schedules = schedules,
                                seriesRules = seriesRules,
                                combineProgress = combineProgress,
                                storageLabel = storage.label,
                                freeBytes = freeBytes,
                                use24Hour = settings.use24HourClock,
                                bottomPadding = bottomPadding,
                                resumeRevision = resumeRevision,
                                onPlay = playRecording,
                                onStop = { rec ->
                                    session.stopRecording(rec.id)
                                    notify("Stopping recording of \"${rec.title.ifBlank { "recording" }}\"…")
                                },
                                onDelete = { rec ->
                                    session.deleteRecording(rec.id)
                                    notify("Deleted \"${rec.title.ifBlank { "recording" }}\"")
                                },
                                onCombine = { rec ->
                                    session.combineRecording(rec.id, toShare = false)
                                    notify("Combining \"${rec.title.ifBlank { "recording" }}\"…")
                                },
                                onCancelSchedule = { schedule ->
                                    session.cancelSchedule(schedule.id)
                                    notify("Recording cancelled for \"${schedule.title.ifBlank { "that show" }}\"")
                                },
                                onRemoveSeries = { rule ->
                                    session.removeSeries(rule.id)
                                    notify("Series recording cancelled for \"${rule.title.ifBlank { "that show" }}\"")
                                },
                                onSetKeepLast = { rule, keepLast ->
                                    session.setSeriesKeepLast(rule.id, keepLast)
                                    notify(
                                        if (keepLast > 0) {
                                            "Keeping the newest $keepLast episode${if (keepLast == 1) "" else "s"} of \"${rule.title}\""
                                        } else {
                                            "Keeping every episode of \"${rule.title}\""
                                        }
                                    )
                                },
                                onRefresh = {
                                    session.recorder.refresh()
                                    session.scheduler.fireOverdue()
                                    recordingsRefreshTick += 1
                                    notify("Refreshing recordings…")
                                },
                                onOpenGuide = { selectedTab = IosLiveTvTab.Guide },
                                onNewSchedule = { showManualSchedule = true },
                            )
                        }

                        IosLiveTvTab.Sports -> IosLiveTvSportsTab(
                            repo = session.sports,
                            hasChannels = visibleChannels.isNotEmpty(),
                            use24Hour = settings.use24HourClock,
                            bottomPadding = bottomPadding,
                            onPlayChannel = openChannel,
                        )

                        IosLiveTvTab.OnDemand -> IosLiveTvOnDemandTab(
                            repo = session.onDemand,
                            playlists = playlists,
                            bottomPadding = bottomPadding,
                            onPlay = { playback ->
                                banner = null
                                vodPlayback = playback
                            },
                            onAddSource = {
                                addError = null
                                showAddSheet = true
                            },
                            onNotify = { text -> notify(text, isError = true) },
                            userState = userState,
                            settings = settings,
                        )

                        IosLiveTvTab.Playlists -> IosLiveTvPlaylistsTab(
                            playlists = playlists,
                            epgSources = epgSources,
                            status = status,
                            refreshing = refreshing,
                            bottomPadding = bottomPadding,
                            onAddSource = {
                                addError = null
                                showAddSheet = true
                            },
                            onRefreshAll = refreshEverything,
                            onToggleEnabled = { source, enabled ->
                                scope.launch {
                                    try {
                                        session.setPlaylistEnabled(source.id, enabled)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        notify(
                                            "Couldn't update \"${source.name}\": ${e.message ?: "unknown error"}",
                                            isError = true,
                                        )
                                    }
                                }
                            },
                            onRefreshPlaylist = { source ->
                                val latest = playlists?.firstOrNull { it.id == source.id } ?: source
                                scope.launch {
                                    try {
                                        session.updatePlaylist(latest)
                                        notify("Refreshing \"${latest.name}\"…")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        notify(
                                            "Couldn't refresh \"${latest.name}\": ${e.message ?: "unknown error"}",
                                            isError = true,
                                        )
                                    }
                                }
                            },
                            onRemoveRequest = { source -> confirmRemove = source },
                            onAddEpg = {
                                addEpgError = null
                                showAddEpg = true
                            },
                            onRefreshGuide = refreshGuide,
                            onToggleEpgEnabled = { source, enabled ->
                                scope.launch {
                                    try {
                                        session.setEpgEnabled(source.id, enabled)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        notify(
                                            "Couldn't update \"${source.name.ifBlank { "Guide" }}\": ${e.message ?: "unknown error"}",
                                            isError = true,
                                        )
                                    }
                                }
                            },
                            onRemoveEpgRequest = { source -> confirmRemoveEpg = source },
                        )

                        IosLiveTvTab.Settings -> IosLiveTvSettingsTab(
                            settings = settings,
                            playlists = playlists,
                            channels = channels,
                            hiddenKeys = hiddenKeys,
                            favoriteCount = favorites.size,
                            recentCount = recent.size,
                            guideChannelCount = programs.count { entry -> entry.value.isNotEmpty() },
                            status = status,
                            bottomPadding = bottomPadding,
                            onShowLogosChange = { checked -> saveSettings { it.copy(showChannelLogos = checked) } },
                            onShowNumbersChange = { checked -> saveSettings { it.copy(showChannelNumbers = checked) } },
                            onShowGroupCountsChange = { checked -> saveSettings { it.copy(showGroupCounts = checked) } },
                            onUse24HourClockChange = { checked -> saveSettings { it.copy(use24HourClock = checked) } },
                            onShowChannel = { key -> runUserAction { session.setChannelHidden(key, false) } },
                            onShowAllHidden = { runUserAction { session.clearHiddenChannels() } },
                            onClearRecent = { runUserAction { session.clearRecent() } },
                            userState = userState,
                            onOpenManage = { section -> manageSection = section },
                            onLockAdultChange = { checked -> saveSettings { it.copy(lockAdultContent = checked) } },
                            onNotify = { text, isError -> notify(text, isError) },
                        )
                    }
                }
            }
        }

        // Full-screen Channels & groups manager (opened from Settings → Channels & groups).
        manageSection?.let { section ->
            IosLiveTvManageView(
                initialSection = section,
                bottomPadding = bottomPadding,
                onBack = { manageSection = null },
            )
        }

        if (showAddSheet) {
            IosAddSourceSheet(
                submitting = addSubmitting,
                error = addError,
                onDismiss = {
                    if (!addSubmitting) {
                        showAddSheet = false
                        addError = null
                    }
                },
                onSubmitM3u = { name, url, userAgent ->
                    submitAdd(
                        { session.addPlaylist(name, url, userAgent) },
                        "Added \"${name.ifBlank { "Playlist" }}\". Fetching channels…",
                    )
                },
                onSubmitXtream = { name, server, username, password ->
                    submitAdd(
                        { session.addXtream(name, server, username, password) },
                        "Added \"${name.ifBlank { "Xtream" }}\". Fetching channels…",
                    )
                },
                onSubmitStalker = { name, portal, mac ->
                    submitAdd(
                        { session.addStalker(name, portal, mac) },
                        "Added \"${name.ifBlank { "Portal" }}\". Connecting to the portal…",
                    )
                },
            )
        }

        confirmRemove?.let { target ->
            LtvConfirmDialog(
                title = "Remove \"${target.name.ifBlank { "Playlist" }}\"?",
                message = "Its channels leave your list straight away. You can add the source again later.",
                confirmText = "Remove",
                destructive = true,
                onConfirm = {
                    confirmRemove = null
                    scope.launch {
                        try {
                            session.removePlaylist(target.id)
                            notify("Removed \"${target.name.ifBlank { "Playlist" }}\"")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            notify(
                                "Couldn't remove \"${target.name}\": ${e.message ?: "unknown error"}",
                                isError = true,
                            )
                        }
                    }
                },
                onDismiss = { confirmRemove = null },
            )
        }

        if (showAddEpg) {
            IosAddEpgDialog(
                submitting = addEpgSubmitting,
                error = addEpgError,
                onDismiss = {
                    if (!addEpgSubmitting) {
                        showAddEpg = false
                        addEpgError = null
                    }
                },
                onSubmit = { name, url ->
                    if (!addEpgSubmitting) {
                        addEpgSubmitting = true
                        addEpgError = null
                        scope.launch {
                            try {
                                session.addEpg(name, PlaylistSource.completePlaylistAddress(url))
                                addEpgSubmitting = false
                                showAddEpg = false
                                notify("Added \"${name.ifBlank { "EPG" }}\". Fetching the guide…")
                            } catch (e: CancellationException) {
                                addEpgSubmitting = false
                                throw e
                            } catch (e: Throwable) {
                                addEpgError = e.message?.takeIf { it.isNotBlank() } ?: "Couldn't add the guide."
                                addEpgSubmitting = false
                            }
                        }
                    }
                },
            )
        }

        confirmRemoveEpg?.let { target ->
            val label = target.name.ifBlank { "Guide" }
            LtvConfirmDialog(
                title = "Remove \"$label\"?",
                message = "Channels using this guide lose its listings straight away. You can add the guide again later.",
                confirmText = "Remove",
                destructive = true,
                onConfirm = {
                    confirmRemoveEpg = null
                    scope.launch {
                        try {
                            session.removeEpg(target.id)
                            notify("Removed \"$label\"")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            notify(
                                "Couldn't remove \"$label\": ${e.message ?: "unknown error"}",
                                isError = true,
                            )
                        }
                    }
                },
                onDismiss = { confirmRemoveEpg = null },
            )
        }

        // Hiding a channel from the Channels tab: asks first, then removes it from the lists.
        confirmHideChannel?.let { target ->
            val label = target.name.ifBlank { "Unnamed channel" }
            LtvConfirmDialog(
                title = "Hide \"$label\"?",
                message = "It disappears from the Channels and Guide lists. You can show it again in Settings → Hidden channels.",
                confirmText = "Hide",
                destructive = true,
                onConfirm = {
                    confirmHideChannel = null
                    runUserAction {
                        session.setChannelHidden(target.key, true)
                        notify("Hidden \"$label\"")
                    }
                },
                onDismiss = { confirmHideChannel = null },
            )
        }

        // Setup Sync's one-time question (the same as Android's LiveTvCloudPrompt).
        cloudState.prompt?.let { prompt ->
            IosLiveTvCloudPromptDialog(prompt = prompt, sync = cloudSync)
        }

        // "Schedule a recording" from the Recordings tab: pick channel, start (minutes from now) and length.
        if (showManualSchedule) {
            IosLiveTvManualScheduleDialog(
                channels = visibleChannels,
                use24Hour = settings.use24HourClock,
                onDismiss = { showManualSchedule = false },
                onSchedule = { channel, title, startMs, stopMs ->
                    showManualSchedule = false
                    notify(session.scheduler.addManual(channel, title, startMs, stopMs))
                },
            )
        }

        // Parental PIN prompt for a locked group chip or a channel in a locked group trying to play.
        unlockRequest?.let { request ->
            LtvPinDialog(
                title = if (request.channel != null) "Enter your PIN to watch" else "Enter your PIN",
                expected = settings.parentalPin,
                onPin = { pin ->
                    val target = request
                    unlockRequest = null
                    if (settings.parentalPin.isNotBlank() && pin == settings.parentalPin) {
                        session.unlockGroups(target.groupIds)
                        target.selectGroup?.let { name -> channelGroup = name }
                        target.channel?.let { channel -> startChannel(channel) }
                        notify("Unlocked \"${target.groupLabel}\"")
                    }
                },
                onDismiss = { unlockRequest = null },
            )
        }

        // On Demand movie/episode playing over the tab (drawn last so it covers the header too).
        val vod = vodPlayback
        if (vod != null && playingChannel == null) {
            key(vod.url) {
                IosLiveTvVodPlayerView(
                    playback = vod,
                    onClose = {
                        vodPlayback = null
                        // RecordingResume/VodResume aren't observable: refresh resume and watched
                        // state on the tab after the player closes.
                        resumeRevision += 1
                    },
                )
            }
        }
    }
}

// ---- Helpers -----------------------------------------------------------------

private fun isChannelPlayable(channel: LiveChannel): Boolean =
    channel.addon == null && channel.drm == null && channel.url.isNotBlank()

private fun unsupportedChannelMessage(channel: LiveChannel): String = when {
    channel.addon != null ->
        "\"${channel.name}\" comes from an add-on. Add-on channels aren't supported on iOS yet."
    channel.drm != null ->
        "\"${channel.name}\" is DRM-protected. DRM playback isn't supported on iOS yet."
    else ->
        "\"${channel.name}\" has no stream link."
}

private fun LiveChannel.toPlayRequest(): LiveTvPlayRequest = LiveTvPlayRequest(
    url = url,
    title = name,
    poster = logo,
    channelKey = key,
    headers = headers,
)

private val XTREAM_CATCHUP_LINK = Regex(
    """^https?://[^/]+/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[a-z0-9]+)?(\?.*)?$""",
    RegexOption.IGNORE_CASE,
)

/**
 * Builds the replay for one finished programme from [channel]'s catch-up archive, the same way
 * Android's `LiveTvViewModel.catchupRequest` does: asks an Xtream server for its time zone when
 * it isn't known yet, takes off the guide's time offset and adds the catch-up shift, asks for a
 * window that reaches up to 3 hours past the show (but not past what has aired), and prefers HLS
 * so the replay has a length and a seek bar. Null when this channel/time can't be replayed.
 */
private suspend fun buildCatchupPlayback(channel: LiveChannel, program: EpgProgram): IosVodPlayback? {
    val session = IosLiveTvSession
    val catchup = channel.catchup ?: return null
    val now = Clock.System.now().toEpochMilliseconds()
    if (!CatchupUrlBuilder.isAvailable(catchup, program.startMs, now)) return null
    val liveSettings = session.prefs.currentSettings()
    val playlist = session.prefs.currentPlaylists().firstOrNull { it.id == channel.sourceId }
    var zone = playlist?.serverTimezone?.takeIf { it.isNotBlank() }
    if (zone == null && XTREAM_CATCHUP_LINK.containsMatchIn(channel.url)) {
        zone = withTimeoutOrNull(4_000L) {
            try {
                session.repository.learnServerZone(channel)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }
    // The guide's time shift is taken back off (the archive goes by the guide's own times), then
    // the catch-up shift added, for providers whose archive is on another clock.
    val shift = liveSettings.epgOffsetMinutes * 60_000L - liveSettings.catchupShiftMinutes * 60_000L
    // Ask for more than the show: up to 3 hours past its end, but not past what has aired.
    val windowStop = maxOf(program.stopMs, minOf(now - 30_000L, program.stopMs + 3 * 3_600_000L))
    val noHlsSince = playlist?.catchupNoHlsSince ?: 0L
    val url = CatchupUrlBuilder.build(
        channel.url,
        catchup,
        program.startMs - shift,
        windowStop - shift,
        now,
        preferHls = liveSettings.catchupPreferHls && now - noHlsSince > 7 * 24 * 3_600_000L,
        serverTimezone = zone,
    ) ?: return null
    return IosVodPlayback(
        url = url,
        title = channel.name.ifBlank { "Live TV" },
        headers = channel.headers,
        startPositionMs = 0L,
        subtitle = program.displayTitle(),
        plot = program.description,
        tag = "CATCH UP",
    )
}

private fun playlistKindLabel(source: PlaylistSource): String = when {
    source.isStalker -> "Stalker portal"
    source.isXtream -> "Xtream"
    source.isAddon -> "Add-on list"
    source.isSeries -> "24/7 channel"
    else -> "M3U playlist"
}

/** Just the server part of a source for the subtitle under its name. */
private fun playlistHost(source: PlaylistSource): String = urlHostLabel(
    when {
        source.isStalker -> source.stalkerPortal
        source.isXtream -> source.xtreamServer
        else -> source.url
    },
)

/** Keeps the HTTPS switch in step with a typed or pasted address; null leaves it as the user set it. */
private fun syncHttpsFromAddress(text: String): Boolean? {
    val typed = text.trimStart()
    return when {
        typed.startsWith("https://", ignoreCase = true) -> true
        typed.startsWith("http://", ignoreCase = true) -> false
        else -> null
    }
}

// ---- Top bar -----------------------------------------------------------------

@Composable
private fun IosLiveTvTopBar(
    tab: IosLiveTvTab,
    onTabSelected: (IosLiveTvTab) -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(LiveTvIosColors.background)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(LiveTvIosColors.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.LiveTv,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Live TV",
                color = LiveTvIosColors.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !refreshing, onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                if (refreshing) {
                    CircularProgressIndicator(
                        color = LiveTvIosColors.textSecondary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = LiveTvIosColors.textSecondary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Add source",
                    tint = LiveTvIosColors.textSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IosLiveTvTab.entries.forEach { item ->
                val selected = item == tab
                Column(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onTabSelected(item) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = item.label,
                        color = if (selected) LiveTvIosColors.text else LiveTvIosColors.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    )
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier
                            .width(if (selected) 22.dp else 0.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (selected) LiveTvIosColors.accent else Color.Transparent),
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(LiveTvIosColors.border.copy(alpha = 0.6f)),
        )
    }
}

// ---- Channels tab ------------------------------------------------------------

@Composable
private fun IosLiveTvChannelsTab(
    channels: List<LiveChannel>,
    hiddenKeys: Set<String>,
    favorites: List<String>,
    recent: List<String>,
    selectedView: LtvChannelView,
    playlists: List<PlaylistSource>?,
    status: LiveTvStatus,
    settings: LiveTvSettings,
    query: String,
    selectedGroup: String?,
    onQueryChange: (String) -> Unit,
    onSelectedGroupChange: (String?) -> Unit,
    onSelectedViewChange: (LtvChannelView) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onHideChannel: (LiveChannel) -> Unit,
    bottomPadding: Dp,
    onAddSource: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    onChannelClick: (LiveChannel) -> Unit,
    hiddenGroupIds: Set<String> = emptySet(),
    lockedKeys: Set<String> = emptySet(),
    lockedGroupChips: List<Pair<String, Int>> = emptyList(),
    onLockedGroupClick: (String) -> Unit = {},
) {
    val sources = playlists
    if (sources == null) {
        LtvLoadingState(modifier = Modifier.fillMaxSize(), label = "Loading…")
        return
    }
    if (sources.isEmpty()) {
        LtvEmptyState(
            icon = Icons.Default.LiveTv,
            title = "No playlists yet",
            message = "Add an M3U playlist, an Xtream login or a Stalker portal to start watching Live TV.",
            actionText = "Add playlist",
            actionIcon = Icons.Default.Add,
            onAction = onAddSource,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    // Hidden channels, channels in hidden groups and (until unlocked) channels in locked groups
    // stay out of the list; the locked groups keep their own chips in the group bar.
    val notHiddenChannels = remember(channels, hiddenKeys, hiddenGroupIds) {
        if (hiddenKeys.isEmpty() && hiddenGroupIds.isEmpty()) {
            channels
        } else {
            channels.filter { it.key !in hiddenKeys && it.groupId !in hiddenGroupIds }
        }
    }
    val visibleChannels = remember(notHiddenChannels, lockedKeys) {
        if (lockedKeys.isEmpty()) notHiddenChannels else notHiddenChannels.filter { it.key !in lockedKeys }
    }
    val enabledSources = sources.filter { it.liveEnabled }
    // A playlist that has never finished a refresh (and hasn't failed) is still being fetched.
    val waitingForFirstLoad = enabledSources.any { it.lastUpdatedMs == 0L && it.lastError == null }
    val initialLoading = channels.isEmpty() && (status.loading || !status.loadedOnce || waitingForFirstLoad)
    when {
        initialLoading -> LtvLoadingState(
            modifier = Modifier.fillMaxSize(),
            label = status.message?.takeIf { it.isNotBlank() } ?: "Loading channels…",
        )
        channels.isEmpty() && enabledSources.isEmpty() -> LtvEmptyState(
            icon = Icons.Default.Tv,
            title = "No active playlists",
            message = "Every playlist is turned off. Turn one on in the Playlists tab to load its channels.",
            actionText = "Open Playlists",
            onAction = onOpenPlaylists,
            modifier = Modifier.fillMaxSize(),
        )
        channels.isEmpty() -> {
            val failed = enabledSources.firstOrNull { it.lastError != null }
            if (failed != null) {
                LtvErrorState(
                    title = "Couldn't load channels",
                    message = "${failed.name}: ${failed.lastError.orEmpty()}",
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LtvEmptyState(
                    icon = Icons.Default.Tv,
                    title = "No channels found",
                    message = "Your playlists loaded but have no live channels. Check the link or login in the Playlists tab.",
                    actionText = "Refresh",
                    actionIcon = Icons.Default.Refresh,
                    onAction = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // Channels exist but every one of them is hidden (or in a hidden group): point at the way back.
        notHiddenChannels.isEmpty() -> LtvEmptyState(
            icon = Icons.Default.VisibilityOff,
            title = "All channels are hidden",
            message = "You've hidden every channel or group. Show them again in Settings → Hidden channels, or in Channels & groups → Manage groups → Hidden groups.",
            actionText = "Open Settings",
            onAction = onOpenSettings,
            modifier = Modifier.fillMaxSize(),
        )
        // Channels exist but all of them sit in groups locked with the parental PIN. When there
        // are locked group chips the browser stays on screen so the PIN prompt can be opened.
        visibleChannels.isEmpty() && lockedGroupChips.isEmpty() -> LtvEmptyState(
            icon = Icons.Default.Lock,
            title = "All channels are locked",
            message = "Manage locks in Settings → Parental controls, or turn the PIN off there.",
            actionText = "Open Settings",
            onAction = onOpenSettings,
            modifier = Modifier.fillMaxSize(),
        )
        else -> IosChannelBrowser(
            channels = visibleChannels,
            favorites = favorites,
            recent = recent,
            selectedView = selectedView,
            onSelectedViewChange = onSelectedViewChange,
            onToggleFavorite = onToggleFavorite,
            onHideChannel = onHideChannel,
            status = status,
            settings = settings,
            query = query,
            selectedGroup = selectedGroup,
            onQueryChange = onQueryChange,
            onSelectedGroupChange = onSelectedGroupChange,
            failedSource = enabledSources.firstOrNull { it.lastError != null },
            bottomPadding = bottomPadding,
            onRefresh = onRefresh,
            onChannelClick = onChannelClick,
            lockedGroupChips = lockedGroupChips,
            onLockedGroupClick = onLockedGroupClick,
        )
    }
}

@Composable
private fun IosChannelBrowser(
    channels: List<LiveChannel>,
    favorites: List<String>,
    recent: List<String>,
    selectedView: LtvChannelView,
    onSelectedViewChange: (LtvChannelView) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onHideChannel: (LiveChannel) -> Unit,
    status: LiveTvStatus,
    settings: LiveTvSettings,
    query: String,
    selectedGroup: String?,
    onQueryChange: (String) -> Unit,
    onSelectedGroupChange: (String?) -> Unit,
    failedSource: PlaylistSource?,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onChannelClick: (LiveChannel) -> Unit,
    lockedGroupChips: List<Pair<String, Int>> = emptyList(),
    onLockedGroupClick: (String) -> Unit = {},
) {
    // [channels] is already without hidden channels (the caller filters them out).
    val groups = remember(channels) { liveTvGroupCounts(channels) }
    LaunchedEffect(groups, selectedGroup) {
        if (selectedGroup != null && groups.none { it.first == selectedGroup }) onSelectedGroupChange(null)
    }
    val favoriteKeys = remember(favorites) { favorites.toSet() }
    // Channels of the selected view in list order (All / Favorites in saved order / Recent newest first).
    val viewChannels = remember(channels, favorites, recent, selectedView) {
        ltvChannelsInView(selectedView, channels, favorites, recent)
    }
    // Group chip and search text apply inside every view.
    val visibleChannels = remember(viewChannels, selectedGroup, query) {
        ltvFilterChannels(viewChannels, query, selectedGroup)
    }
    val favoriteCount = remember(channels, favorites) { ltvCountMatchingKeys(channels, favorites) }
    val recentCount = remember(channels, recent) { ltvCountMatchingKeys(channels, recent) }

    Column(Modifier.fillMaxSize()) {
        LtvSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = "Search channels",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        )
        // Quick filter above the group chips: every channel, favorites only or recently watched only.
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(LtvChannelView.entries, key = { view -> "view:${view.name}" }) { view ->
                val count = when (view) {
                    LtvChannelView.All -> channels.size
                    LtvChannelView.Favorites -> favoriteCount
                    LtvChannelView.Recent -> recentCount
                }
                LtvGroupChip(
                    label = view.label,
                    count = count,
                    showCount = true,
                    selected = selectedView == view,
                    onClick = { onSelectedViewChange(view) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "group-all") {
                LtvGroupChip(
                    label = "All",
                    count = channels.size,
                    showCount = settings.showGroupCounts,
                    selected = selectedGroup == null,
                    onClick = { onSelectedGroupChange(null) },
                )
            }
            items(groups, key = { entry -> entry.first }) { entry ->
                val name = entry.first
                val count = entry.second
                LtvGroupChip(
                    label = name,
                    count = count,
                    showCount = settings.showGroupCounts,
                    selected = selectedGroup == name,
                    onClick = { onSelectedGroupChange(if (selectedGroup == name) null else name) },
                )
            }
            // Locked groups stay in the bar with a lock icon; tapping one asks for the PIN.
            items(lockedGroupChips, key = { entry -> "locked:${entry.first}" }) { entry ->
                val name = entry.first
                val count = entry.second
                LtvGroupChip(
                    label = name,
                    count = count,
                    showCount = settings.showGroupCounts,
                    selected = false,
                    icon = Icons.Default.Lock,
                    onClick = { onLockedGroupClick(name) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        val loadingNotice = if (status.loading || status.quiet) {
            status.message?.takeIf { it.isNotBlank() } ?: "Updating playlists and guide…"
        } else {
            null
        }
        if (loadingNotice != null || failedSource != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (loadingNotice != null) {
                    LtvLoadingBanner(text = loadingNotice)
                }
                if (failedSource != null) {
                    LtvErrorBanner(
                        text = "${failedSource.name}: ${failedSource.lastError.orEmpty()}",
                        onRetry = onRefresh,
                    )
                }
            }
        }

        if (visibleChannels.isEmpty()) {
            when {
                channels.isEmpty() && lockedGroupChips.isNotEmpty() -> LtvEmptyState(
                    icon = Icons.Default.Lock,
                    title = "All channels are locked",
                    message = "Enter your PIN on a locked group above to open its channels, or manage locks in Settings → Parental controls.",
                    modifier = Modifier.fillMaxSize(),
                )
                viewChannels.isEmpty() && selectedView == LtvChannelView.Favorites -> LtvEmptyState(
                    icon = Icons.Default.StarBorder,
                    title = "No favorites yet",
                    message = "Tap the star next to a channel (or in the player) to see it here.",
                    modifier = Modifier.fillMaxSize(),
                )
                viewChannels.isEmpty() && selectedView == LtvChannelView.Recent -> LtvEmptyState(
                    icon = Icons.Default.History,
                    title = "Nothing watched recently yet",
                    message = "Channels you play show up here, newest first.",
                    modifier = Modifier.fillMaxSize(),
                )
                query.isNotBlank() -> LtvEmptyState(
                    icon = Icons.Default.Search,
                    title = "No channels match \"${query.trim()}\"",
                    message = "Try a different name or clear the search.",
                    modifier = Modifier.fillMaxSize(),
                )
                selectedView == LtvChannelView.Favorites -> LtvEmptyState(
                    icon = Icons.Default.Search,
                    title = "No favorites in this group",
                    message = "Pick another group above, or show All channels.",
                    modifier = Modifier.fillMaxSize(),
                )
                selectedView == LtvChannelView.Recent -> LtvEmptyState(
                    icon = Icons.Default.Search,
                    title = "Nothing recent in this group",
                    message = "Pick another group above, or show All channels.",
                    modifier = Modifier.fillMaxSize(),
                )
                else -> LtvEmptyState(
                    icon = Icons.Default.Search,
                    title = "No channels in this group",
                    message = "Pick another group above.",
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
            ) {
                items(visibleChannels, key = { channel -> channel.key }) { channel ->
                    LtvChannelRow(
                        channel = channel,
                        showLogo = settings.showChannelLogos,
                        showNumber = settings.showChannelNumbers,
                        onClick = { onChannelClick(channel) },
                        isFavorite = channel.key in favoriteKeys,
                        onToggleFavorite = { onToggleFavorite(channel.key) },
                        onHide = { onHideChannel(channel) },
                    )
                }
            }
        }
    }
}

// ---- Playlists tab -----------------------------------------------------------

@Composable
private fun IosLiveTvPlaylistsTab(
    playlists: List<PlaylistSource>?,
    epgSources: List<EpgSource>?,
    status: LiveTvStatus,
    refreshing: Boolean,
    bottomPadding: Dp,
    onAddSource: () -> Unit,
    onRefreshAll: () -> Unit,
    onToggleEnabled: (PlaylistSource, Boolean) -> Unit,
    onRefreshPlaylist: (PlaylistSource) -> Unit,
    onRemoveRequest: (PlaylistSource) -> Unit,
    onAddEpg: () -> Unit,
    onRefreshGuide: () -> Unit,
    onToggleEpgEnabled: (EpgSource, Boolean) -> Unit,
    onRemoveEpgRequest: (EpgSource) -> Unit,
) {
    val sources = playlists
    if (sources == null) {
        LtvLoadingState(modifier = Modifier.fillMaxSize(), label = "Loading…")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "playlists-actions") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val totalChannels = sources.sumOf { it.channelCount }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Playlists",
                        color = LiveTvIosColors.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${sources.size} source${if (sources.size == 1) "" else "s"}" +
                            if (totalChannels > 0) " · $totalChannels channels" else "",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                LtvPillButton(text = "Add", onClick = onAddSource, icon = Icons.Default.Add, accent = true)
                LtvPillButton(
                    text = if (refreshing) "Updating…" else "Refresh all",
                    onClick = onRefreshAll,
                    icon = Icons.Default.Refresh,
                    enabled = !refreshing,
                )
            }
        }
        if (refreshing) {
            item(key = "playlists-loading") {
                LtvLoadingBanner(text = status.message?.takeIf { it.isNotBlank() } ?: "Updating playlists and guide…")
            }
        }
        if (sources.isEmpty()) {
            item(key = "playlists-empty") {
                LtvInlineEmptyCard(
                    title = "No playlists yet",
                    message = "Add an M3U playlist link, an Xtream Codes login or a Stalker portal. Each source's channels then appear in the Channels and Guide tabs.",
                    actionText = "Add source",
                    actionIcon = Icons.Default.Add,
                    onAction = onAddSource,
                )
            }
        } else {
            items(sources, key = { source -> "playlist:${source.id}" }) { source ->
                LtvPlaylistCard(
                    source = source,
                    refreshing = refreshing,
                    onToggleEnabled = { enabled -> onToggleEnabled(source, enabled) },
                    onRefresh = { onRefreshPlaylist(source) },
                    onRemove = { onRemoveRequest(source) },
                )
            }
        }

        // ---- Guide (EPG) sources ----
        item(key = "epg-header") {
            Column(Modifier.padding(top = 8.dp)) {
                val epgs = epgSources
                Text(
                    text = "Guide (EPG) sources",
                    color = LiveTvIosColors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = when {
                        epgs == null -> "Loading…"
                        epgs.isEmpty() -> "No guide sources added"
                        else -> {
                            val enabledCount = epgs.count { it.enabled }
                            "${epgs.size} source${if (epgs.size == 1) "" else "s"}" +
                                if (enabledCount in 1 until epgs.size) " · $enabledCount on" else ""
                        }
                    },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LtvPillButton(text = "Add EPG", onClick = onAddEpg, icon = Icons.Default.Add, accent = true)
                    LtvPillButton(
                        text = if (refreshing) "Updating…" else "Refresh guide",
                        onClick = onRefreshGuide,
                        icon = Icons.Default.Refresh,
                        enabled = !refreshing,
                    )
                }
            }
        }
        val epgs = epgSources
        if (epgs == null) {
            item(key = "epg-loading") {
                LtvLoadingBanner(text = "Loading guide sources…")
            }
        } else if (epgs.isEmpty()) {
            item(key = "epg-empty") {
                LtvInlineEmptyCard(
                    title = "No guide sources yet",
                    message = "Playlists with a guide link (url-tvg) update the guide automatically. Add an XMLTV guide link here to fill in channels that have no listings.",
                )
            }
        } else {
            items(epgs, key = { source -> "epg:${source.id}" }) { source ->
                LtvEpgSourceCard(
                    source = source,
                    onToggleEnabled = { enabled -> onToggleEpgEnabled(source, enabled) },
                    onRemove = { onRemoveEpgRequest(source) },
                )
            }
        }

        item(key = "playlists-note") {
            Text(
                text = "Recordings and scheduled recordings are saved to this device and managed in the Recordings tab. " +
                    "On iOS a recording runs while the app is open (a local notification reminds you when a scheduled show starts); " +
                    "recording to network (SMB) folders isn't available on iOS.",
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun LtvPlaylistCard(
    source: PlaylistSource,
    refreshing: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = source.name.ifBlank { "Playlist" },
                        color = if (source.enabled) LiveTvIosColors.text else LiveTvIosColors.textMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!source.enabled) {
                        LtvTag(text = "OFF")
                    }
                }
                Spacer(Modifier.height(3.dp))
                val details = listOfNotNull(
                    playlistKindLabel(source),
                    playlistHost(source).takeIf { it.isNotBlank() },
                    "${source.channelCount} channel${if (source.channelCount == 1) "" else "s"}"
                        .takeIf { source.channelCount > 0 || source.lastError == null },
                ).joinToString(" · ")
                Text(
                    text = details,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = source.enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = LiveTvIosColors.accent,
                    checkedBorderColor = LiveTvIosColors.accent,
                    uncheckedThumbColor = LiveTvIosColors.textSecondary,
                    uncheckedTrackColor = LiveTvIosColors.surfaceRaised,
                    uncheckedBorderColor = LiveTvIosColors.border,
                ),
            )
        }
        val error = source.lastError
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = error,
                color = LiveTvIosColors.error,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LtvPillButton(
                text = "Refresh",
                onClick = onRefresh,
                icon = Icons.Default.Refresh,
                enabled = source.enabled && !refreshing,
            )
            Spacer(Modifier.weight(1f))
            LtvPillButton(
                text = "Remove",
                onClick = onRemove,
                icon = Icons.Default.Delete,
            )
        }
    }
}

// ---- Settings tab ------------------------------------------------------------

internal fun liveTvReportText(): String = buildString {
    appendLine(LiveTvLoadReport.buildLine)
    appendLine(LiveTvLoadReport.deviceLine)
    append(LiveTvLoadReport.shortText(limit = 8_000))
    val saved = LiveTvLoadReport.savedLog().trim()
    if (saved.isNotEmpty()) {
        appendLine()
        appendLine()
        appendLine("Saved log (Documents/livetv/${LiveTvLoadReport.LOG_FILE}):")
        append(saved.takeLast(12_000))
    }
    val previous = LiveTvLoadReport.previousLog().trim()
    if (previous.isNotEmpty()) {
        appendLine()
        appendLine()
        appendLine("Previous session log:")
        append(previous.takeLast(12_000))
    }
}

@Composable
private fun IosLiveTvSettingsTab(
    settings: LiveTvSettings,
    playlists: List<PlaylistSource>?,
    channels: List<LiveChannel>,
    hiddenKeys: Set<String>,
    favoriteCount: Int,
    recentCount: Int,
    guideChannelCount: Int,
    status: LiveTvStatus,
    bottomPadding: Dp,
    onShowLogosChange: (Boolean) -> Unit,
    onShowNumbersChange: (Boolean) -> Unit,
    onShowGroupCountsChange: (Boolean) -> Unit,
    onUse24HourClockChange: (Boolean) -> Unit,
    onShowChannel: (String) -> Unit,
    onShowAllHidden: () -> Unit,
    onClearRecent: () -> Unit,
    userState: LiveUserState? = null,
    onOpenManage: (LtvManageSection) -> Unit = {},
    onLockAdultChange: (Boolean) -> Unit = {},
    onNotify: (String, Boolean) -> Unit = { _, _ -> },
) {
    val session = remember { IosLiveTvSession }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val unlockedGroups by session.unlockedGroups.collectAsState()
    var pinStep by remember { mutableStateOf<String?>(null) }
    var showDebugReport by remember { mutableStateOf(false) }

    // Backup & restore: export preview, paste dialog, and the confirmation before replacing anything.
    var exportingBackup by remember { mutableStateOf(false) }
    var exportBackup by remember { mutableStateOf<JsonObject?>(null) }
    var importOpen by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var importingBackup by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<JsonObject?>(null) }

    // Google Drive sync: status from the session's sync object, backup check and dialogs.
    val driveSync = session.driveSync
    val driveState by driveSync.state.collectAsState()
    var driveChecking by remember { mutableStateOf(false) }
    var driveRestoreInfo by remember { mutableStateOf<LiveTvDriveSync.BackupInfo?>(null) }
    var driveConfirmDisconnect by remember { mutableStateOf(false) }

    // Nuvio Cloud sync (Setup Sync): status from the session's sync object and delete confirm.
    val cloudSync = session.cloudSync
    val cloudState by cloudSync.state.collectAsState()
    var cloudConfirmDelete by remember { mutableStateOf(false) }

    val lockedGroupLabels = remember(
        settings.parentalPin,
        userState?.lockedGroups,
        userState?.groupNames,
        userState?.customGroups,
        channels,
    ) {
        if (settings.parentalPin.isBlank()) {
            emptyList<String>()
        } else {
            userState?.lockedGroups.orEmpty()
                .filter { ltvIsChannelGroupId(it) }
                .map { id ->
                    ltvLockedGroupLabel(
                        groupId = id,
                        groupNames = userState?.groupNames.orEmpty(),
                        customGroups = userState?.customGroups.orEmpty(),
                        channels = channels,
                    )
                }
                .distinct()
                .sortedBy { it.lowercase() }
        }
    }

    // Saves a PIN change / removal, closes the PIN prompt on success and reports failures.
    val runPinAction: (String, suspend () -> Unit) -> Unit = { success, action ->
        scope.launch {
            try {
                action()
                pinStep = null
                onNotify(success, false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onNotify("Couldn't save the PIN: ${e.message ?: "unknown error"}", true)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = bottomPadding + 24.dp),
    ) {
        LtvSettingsSection(title = "Channels & groups") {
            LtvActionRow(
                title = "Manage channels",
                description = "Rename channels, change numbers, logos, guide, audio, captions or quality, hide them or reset their edits.",
                actionText = "Open",
                onAction = { onOpenManage(LtvManageSection.Channels) },
            )
            LtvDivider()
            LtvActionRow(
                title = "Manage groups",
                description = "Rename, reorder, hide or PIN-lock groups, and create your own groups.",
                actionText = "Open",
                onAction = { onOpenManage(LtvManageSection.Groups) },
            )
        }
        LtvSettingsSection(title = "Channels") {
            LtvSwitchRow(
                title = "Show channel logos",
                description = "Load each channel's logo next to its name.",
                checked = settings.showChannelLogos,
                onCheckedChange = onShowLogosChange,
            )
            LtvDivider()
            LtvSwitchRow(
                title = "Show channel numbers",
                description = "Show the channel number in the subtitle under each name.",
                checked = settings.showChannelNumbers,
                onCheckedChange = onShowNumbersChange,
            )
            LtvDivider()
            LtvSwitchRow(
                title = "Show group counts",
                description = "Show how many channels each group has in the filter bar.",
                checked = settings.showGroupCounts,
                onCheckedChange = onShowGroupCountsChange,
            )
        }
        LtvSettingsSection(title = "Guide") {
            LtvSwitchRow(
                title = "Use 24-hour clock",
                description = "Show programme times as 20:05 instead of 8:05 PM.",
                checked = settings.use24HourClock,
                onCheckedChange = onUse24HourClockChange,
            )
        }
        LtvSettingsSection(title = "Parental controls") {
            if (settings.parentalPin.isBlank()) {
                LtvActionRow(
                    title = "Set a PIN",
                    description = "Choose 4 digits. You then lock groups from Channels & groups → Manage groups.",
                    actionText = "Set PIN",
                    onAction = { pinStep = "set" },
                )
                LtvDivider()
                LtvInfoRow(
                    title = "PIN",
                    value = "Not set",
                    description = "No PIN is set, so no group is locked. Locked groups keep a lock chip in the Channels and Guide group bars and ask for the PIN.",
                )
            } else {
                LtvActionRow(
                    title = "Change PIN",
                    description = "Enter your current PIN, then choose a new one.",
                    actionText = "Change",
                    onAction = { pinStep = "verify-change" },
                )
                LtvDivider()
                LtvActionRow(
                    title = "Remove PIN",
                    description = "Locked groups open freely again and every group lock is cleared.",
                    actionText = "Remove",
                    onAction = { pinStep = "verify-remove" },
                )
                LtvDivider()
                LtvSwitchRow(
                    title = "Lock adult groups automatically",
                    description = "Groups with an adult name need the PIN too.",
                    checked = settings.lockAdultContent,
                    onCheckedChange = onLockAdultChange,
                )
                LtvDivider()
                LtvActionRow(
                    title = "Lock groups now",
                    description = if (unlockedGroups.isEmpty()) {
                        "Groups opened with the PIN stay open until the app restarts."
                    } else {
                        "Ask for the PIN again for the groups opened this session."
                    },
                    actionText = "Lock now",
                    onAction = {
                        session.clearUnlockedGroups()
                        onNotify("Locked groups now need the PIN again.", false)
                    },
                    enabled = unlockedGroups.isNotEmpty(),
                )
                LtvDivider()
                LtvInfoRow(
                    title = "Locked groups",
                    value = if (lockedGroupLabels.isEmpty()) "None" else lockedGroupLabels.joinToString(", "),
                    description = if (lockedGroupLabels.isEmpty()) {
                        "Lock a group in Channels & groups → Manage groups: tap a group, then Lock with PIN. With the switch above on, groups with an adult name lock automatically too."
                    } else {
                        "These groups need the PIN before their channels show or play."
                    },
                )
            }
        }
        LtvSettingsSection(title = "Backup & restore") {
            LtvActionRow(
                title = "Export backup",
                description = "Make a JSON backup of your playlists, guide sources, settings, favorites, hidden " +
                    "channels, renames, reminders and more that you can share or keep.",
                actionText = if (exportingBackup) "Preparing…" else "Export",
                enabled = !exportingBackup && !importingBackup,
                onAction = {
                    if (!exportingBackup && !importingBackup) {
                        exportingBackup = true
                        scope.launch {
                            try {
                                exportBackup = session.exportBackupJson()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                onNotify("Couldn't create the backup: ${e.message ?: "unknown error"}", true)
                            } finally {
                                exportingBackup = false
                            }
                        }
                    }
                },
            )
            LtvDivider()
            LtvActionRow(
                title = "Restore backup",
                description = "Paste a backup to replace this device's Live TV sources and settings. You'll be " +
                    "asked to confirm first.",
                actionText = if (importingBackup) "Restoring…" else "Restore",
                enabled = !exportingBackup && !importingBackup,
                onAction = {
                    importError = null
                    importOpen = true
                },
            )
        }
        IosLiveTvDriveSyncSettingsSection(
            sync = driveSync,
            state = driveState,
            checkingBackup = driveChecking,
            onCheckBackup = {
                if (!driveChecking && !driveState.busy) {
                    driveChecking = true
                    scope.launch {
                        try {
                            val info = driveSync.backupInfo()
                            if (info == null) {
                                onNotify("No backup found in Google Drive yet.", false)
                            } else {
                                driveRestoreInfo = info
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            onNotify("Couldn't check Google Drive: ${e.message ?: "unknown error"}", true)
                        } finally {
                            driveChecking = false
                        }
                    }
                }
            },
            onDisconnectRequest = { driveConfirmDisconnect = true },
        )
        IosLiveTvCloudSyncSettingsSection(
            sync = cloudSync,
            state = cloudState,
            onDeleteRequest = { cloudConfirmDelete = true },
        )
        LtvRecentlyWatchedSettingsSection(
            favoriteCount = favoriteCount,
            recentCount = recentCount,
            onClearRecent = onClearRecent,
        )
        LtvHiddenChannelsSettingsSection(
            hiddenKeys = hiddenKeys,
            channels = channels,
            onShowChannel = onShowChannel,
            onShowAll = onShowAllHidden,
        )
        LtvSettingsSection(title = "Status") {
            LtvInfoRow(title = "Sources", value = playlists?.size?.toString() ?: "—")
            LtvDivider()
            LtvInfoRow(title = "Channels", value = channels.size.toString())
            LtvDivider()
            LtvInfoRow(
                title = "Guide listings",
                value = if (guideChannelCount > 0) "$guideChannelCount channels" else "None yet",
            )
            LtvDivider()
            LtvInfoRow(
                title = "State",
                value = when {
                    status.loading -> status.message?.takeIf { it.isNotBlank() } ?: "Updating…"
                    status.loadedOnce -> "Ready"
                    else -> "Loading…"
                },
            )
            LtvDivider()
            LtvInfoRow(title = "Live TV kit", value = LiveTvLoadReport.KIT_STAMP)
            LtvDivider()
            LtvActionRow(
                title = "Copy Live TV report",
                description = "Copy the latest Live TV download steps, redirects and errors to the clipboard. Links and logins are not included.",
                actionText = "Copy",
                onAction = {
                    clipboard.setText(AnnotatedString(liveTvReportText()))
                    onNotify("Live TV report copied.", false)
                },
            )
            LtvDivider()
            LtvActionRow(
                title = "Share Live TV report",
                description = "Share the latest Live TV download steps, redirects and errors. Links and logins are not included.",
                actionText = "Share",
                onAction = {
                    runCatching { shareMusicText(liveTvReportText(), "Live TV report") }
                        .onFailure { onNotify("Couldn't open the share sheet.", true) }
                },
            )
            if (DebugReportHost.available) {
                LtvDivider()
                LtvActionRow(
                    title = "Send debug report",
                    description = "Upload app, device, Live TV and recent log details for support. Tokens, passwords, emails, IP addresses and full URLs are removed before sending.",
                    actionText = "Send",
                    onAction = { showDebugReport = true },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "This iOS build has channels, playlists, the guide (EPG) with catch-up replays, " +
                "recordings and scheduled recordings (including manual schedules), Sports, On Demand movies " +
                "and series, favorites, recent channels, hidden channels and groups, channel and group " +
                "management, parental PIN locks, local backup export and restore, and in-app playback. " +
                "Recordings and scheduled recordings live in the Recordings tab and play from the app's " +
                "Documents/LiveTvRecordings folder. On iOS a recording runs only while the app is open, a " +
                "scheduled show triggers a local notification at its start time, and recording to network " +
                "(SMB) folders isn't available.",
            color = LiveTvIosColors.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }

    // Backup dialogs, emitted after the column so they draw over the Settings tab.
    exportBackup?.let { data ->
        val jsonText = remember(data) { ltvBackupPretty(data) }
        val contents = remember(data) { ltvBackupContents(data) }
        IosLiveTvBackupExportDialog(
            json = jsonText,
            contents = contents,
            onShare = {
                runCatching { shareMusicText(jsonText, "Live TV backup") }
                    .onFailure { onNotify("Couldn't open the share sheet.", true) }
            },
            onDismiss = { exportBackup = null },
        )
    }

    if (importOpen && pendingRestore == null) {
        IosLiveTvBackupImportDialog(
            text = importText,
            onTextChange = { value ->
                importText = value
                if (importError != null) importError = null
            },
            error = importError,
            onDismiss = {
                if (!importingBackup) {
                    importOpen = false
                    importError = null
                }
            },
            onRestore = {
                importError = null
                val parsed = ltvParseBackupJson(importText)
                if (parsed == null) {
                    importError = if (importText.isBlank()) {
                        "Paste a backup first."
                    } else {
                        "That doesn't look like a Nuvio Live TV backup."
                    }
                } else {
                    pendingRestore = parsed
                }
            },
        )
    }

    pendingRestore?.let { data ->
        val contents = remember(data) { ltvBackupContents(data) }
        val message = remember(contents) {
            buildString {
                append("This replaces your Live TV sources and settings on this device with the backup")
                if (!contents.hasSources) append(" (it has no playlists or guide sources)")
                append(": playlists, guide sources, favorites, hidden channels, renames, reminders, parental " +
                    "PIN, On Demand and Sports preferences. ")
                append("Liked Songs and Music playlists take the backup's copy (songs stored as local files " +
                    "stay). Recordings and scheduled recordings already on this device are kept. Channels and " +
                    "the guide are downloaded again. This can't be undone.")
            }
        }
        LtvConfirmDialog(
            title = "Restore this backup?",
            message = message,
            confirmText = "Restore",
            destructive = true,
            onConfirm = {
                pendingRestore = null
                importOpen = false
                importingBackup = true
                scope.launch {
                    try {
                        session.importBackupJson(data)
                        val summary = contents.summary()
                        importText = ""
                        importError = null
                        onNotify(
                            if (summary.isBlank()) {
                                "Backup restored. Refreshing channels, guide and On Demand…"
                            } else {
                                "Backup restored ($summary). Refreshing channels, guide and On Demand…"
                            },
                            false,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        importError = "Couldn't restore the backup: ${e.message ?: "unknown error"}"
                        importOpen = true
                    } finally {
                        importingBackup = false
                    }
                }
            },
            onDismiss = {
                pendingRestore = null
                // Back to the paste dialog, with the pasted text kept.
                importOpen = true
            },
        )
    }

    // Google Drive sync dialogs (sign-in code / QR, restore confirmation, disconnect confirmation).
    driveState.signIn?.let { prompt ->
        IosLiveTvDriveSignInDialog(
            prompt = prompt,
            onCancel = { driveSync.cancelSignIn() },
        )
    }

    driveRestoreInfo?.let { info ->
        val savedOn = remember(info) { formatDriveSyncTime(info.savedAtMs) }
        LtvConfirmDialog(
            title = "Restore from Google Drive?",
            message = "Saved $savedOn on ${if (info.fromThisTv) "this device" else info.device}. " +
                "This replaces this device's groups, favorites, names and playlists.",
            confirmText = "Restore",
            destructive = true,
            onConfirm = {
                driveRestoreInfo = null
                driveSync.restoreNow()
            },
            onDismiss = { driveRestoreInfo = null },
        )
    }

    if (driveConfirmDisconnect) {
        LtvConfirmDialog(
            title = "Disconnect Google Drive?",
            message = "Stops syncing. Your backup stays in your Google Drive.",
            confirmText = "Disconnect",
            destructive = true,
            onConfirm = {
                driveConfirmDisconnect = false
                driveSync.disconnect()
            },
            onDismiss = { driveConfirmDisconnect = false },
        )
    }

    // Nuvio Cloud sync: confirmation before removing the account's saved copy.
    if (cloudConfirmDelete) {
        LtvConfirmDialog(
            title = "Delete the saved Live TV setup?",
            message = "Your Nuvio account's saved copy is removed. This device keeps its own setup; other devices keep theirs but stop receiving changes.",
            confirmText = "Delete",
            destructive = true,
            onConfirm = {
                cloudConfirmDelete = false
                cloudSync.deleteCloudCopy()
            },
            onDismiss = { cloudConfirmDelete = false },
        )
    }

    // Parental PIN prompts, emitted after the column so they draw over the Settings tab.
    when (pinStep) {
        "set", "change" -> LtvPinDialog(
            title = if (pinStep == "change") "Choose a new PIN" else "Set a parental PIN",
            setting = true,
            onPin = { pin ->
                val success = if (pinStep == "change") "PIN changed" else "Parental PIN set"
                runPinAction(success) { session.setParentalPin(pin) }
            },
            onDismiss = { pinStep = null },
        )
        "verify-change" -> LtvPinDialog(
            title = "Enter your current PIN",
            expected = settings.parentalPin,
            onPin = { pinStep = "change" },
            onDismiss = { pinStep = null },
        )
        "verify-remove" -> LtvPinDialog(
            title = "Enter your PIN to remove it",
            expected = settings.parentalPin,
            onPin = {
                runPinAction("PIN removed. Locked groups open freely again.") { session.removeParentalPin() }
            },
            onDismiss = { pinStep = null },
        )
    }

    if (showDebugReport) DebugReportDialog(onDismiss = { showDebugReport = false })
}

// ---- Add source sheet --------------------------------------------------------

@Composable
private fun IosAddSourceSheet(
    submitting: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSubmitM3u: (name: String, url: String, userAgent: String) -> Unit,
    onSubmitXtream: (name: String, server: String, username: String, password: String) -> Unit,
    onSubmitStalker: (name: String, portal: String, mac: String) -> Unit,
) {
    PlatformBackHandler(enabled = !submitting) { onDismiss() }

    var mode by remember { mutableStateOf(AddSourceMode.M3u) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var urlHttps by remember { mutableStateOf(false) }
    var userAgent by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var serverHttps by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var portal by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }

    val macValid = StalkerClient.isValidMac(mac)
    val ready = when (mode) {
        AddSourceMode.M3u -> url.isNotBlank()
        AddSourceMode.Xtream -> server.isNotBlank()
        AddSourceMode.Stalker -> portal.isNotBlank() && macValid
    }
    val submit: () -> Unit = {
        if (!submitting && ready) {
            when (mode) {
                AddSourceMode.M3u ->
                    onSubmitM3u(name, PlaylistSource.completePlaylistAddress(url, urlHttps), userAgent)
                AddSourceMode.Xtream ->
                    onSubmitXtream(name, PlaylistSource.completePlaylistAddress(server, serverHttps), username, password)
                AddSourceMode.Stalker ->
                    onSubmitStalker(name, portal, mac)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(LiveTvIosColors.background)
            // Swallow taps so nothing behind the sheet reacts.
            .pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Add source",
                    color = LiveTvIosColors.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                LtvPillButton(text = "Cancel", onClick = onDismiss, enabled = !submitting)
                Spacer(Modifier.width(8.dp))
                LtvPillButton(
                    text = if (submitting) "Adding…" else "Add",
                    onClick = submit,
                    accent = true,
                    enabled = ready && !submitting,
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AddSourceMode.entries.forEach { item ->
                        LtvGroupChip(
                            label = item.label,
                            selected = mode == item,
                            onClick = { if (!submitting) mode = item },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = when (mode) {
                        AddSourceMode.M3u ->
                            "Paste an M3U or M3U8 playlist link. Its channels and any guide link inside the playlist are loaded automatically; movies and series in the playlist are added to On Demand."
                        AddSourceMode.Xtream ->
                            "Sign in with your Xtream Codes server, username and password to load the provider's live channels, movies and series."
                        AddSourceMode.Stalker ->
                            "Connect a Stalker (Ministra) portal with the MAC address your provider registered for this device."
                    },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(14.dp))
                LtvTextField(
                    label = "Name (optional)",
                    value = name,
                    onValueChange = { name = it },
                    placeholder = when (mode) {
                        AddSourceMode.M3u -> "My playlist"
                        AddSourceMode.Xtream -> "My Xtream login"
                        AddSourceMode.Stalker -> "My portal"
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                when (mode) {
                    AddSourceMode.M3u -> {
                        LtvTextField(
                            label = "Playlist URL",
                            value = url,
                            onValueChange = { text ->
                                url = text
                                syncHttpsFromAddress(text)?.let { urlHttps = it }
                            },
                            placeholder = "host/playlist.m3u",
                            keyboardType = KeyboardType.Uri,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        LtvSwitchRow(
                            title = "Use HTTPS",
                            description = "Connect with an encrypted https:// link.",
                            checked = urlHttps,
                            onCheckedChange = { checked ->
                                urlHttps = checked
                                url = PlaylistSource.stripPlaylistAddressScheme(url)
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                        LtvTextField(
                            label = "User-Agent (optional)",
                            value = userAgent,
                            onValueChange = { userAgent = it },
                            placeholder = "e.g. VLC/3.0.20",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    AddSourceMode.Xtream -> {
                        LtvTextField(
                            label = "Server",
                            value = server,
                            onValueChange = { text ->
                                server = text
                                syncHttpsFromAddress(text)?.let { serverHttps = it }
                            },
                            placeholder = "host:port",
                            keyboardType = KeyboardType.Uri,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        LtvSwitchRow(
                            title = "Use HTTPS",
                            description = "Connect with an encrypted https:// link.",
                            checked = serverHttps,
                            onCheckedChange = { checked ->
                                serverHttps = checked
                                server = PlaylistSource.stripPlaylistAddressScheme(server)
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                        LtvTextField(
                            label = "Username",
                            value = username,
                            onValueChange = { username = it },
                            placeholder = "Username",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        LtvTextField(
                            label = "Password",
                            value = password,
                            onValueChange = { password = it },
                            placeholder = "Password",
                            password = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    AddSourceMode.Stalker -> {
                        LtvTextField(
                            label = "Portal URL",
                            value = portal,
                            onValueChange = { portal = it },
                            placeholder = "http://host:port/c/",
                            keyboardType = KeyboardType.Uri,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        LtvTextField(
                            label = "MAC address",
                            value = mac,
                            onValueChange = { mac = it },
                            placeholder = "00:1A:79:AB:CD:EF",
                            isError = mac.isNotBlank() && !macValid,
                            supportingText = if (mac.isNotBlank() && !macValid) {
                                "That doesn't look like a MAC address. Use the one your provider registered (00:1A:79:AB:CD:EF)."
                            } else {
                                "Use the MAC address your provider registered for you."
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                val message = error
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = message,
                        color = LiveTvIosColors.error,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}
