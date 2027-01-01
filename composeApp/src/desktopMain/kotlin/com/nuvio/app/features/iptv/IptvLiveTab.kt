package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenuItem
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.sos_plan
import org.jetbrains.compose.resources.stringResource
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar

/**
 * The Live TV tab: player and channel info across the top, a channel x time EPG grid filling the
 * rest, with the playlist rail down the left.
 *
 * The split between the player and the grid is draggable, and the player grows and shrinks with
 * it so the channel stays watchable while more of the schedule is on screen.
 */
@Composable
internal fun IptvLiveTab(
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    railItems: List<PlaylistRailItem>,
    selectedGroup: String,
    selectedChannel: LiveChannel?,
    selectedMovie: VodItem?,
    onDemand: Boolean,
    currentProgram: EpgProgram?,
    nextProgram: EpgProgram?,
    now: Long,
    favorites: Set<String>,
    timeFormat: (Long) -> String,
    settings: IptvSettings,
    sourceKinds: Map<String, String>,
    loading: Boolean,
    search: String,
    recording: Boolean,
    recordedSeconds: Long,
    recordingError: String?,
    recordingIsHls: Boolean,
    playbackError: String?,
    onClearSearch: () -> Unit,
    onSettings: (IptvSettings) -> Unit,
    onAddSource: () -> Unit,
    onAddonChannels: () -> Unit,
    onRefreshSources: (Set<String>) -> Unit = {},
    /** The add-ons with their lists. */
    folders: List<SourceFolder> = emptyList(),
    onSelectChannel: (LiveChannel) -> Unit,
    onPlayChannel: (LiveChannel) -> Unit,
    onToggleFavorite: (LiveChannel) -> Unit,
    onEditFavorites: () -> Unit,
    onHideRecent: () -> Unit = {},
    favoritesOffer: FavoritesOffer? = null,
    onSelectGroup: (String) -> Unit,
    onRenameGroup: (String, String?) -> Unit,
    onMoveGroup: (String, String) -> Unit,
    onManageSources: () -> Unit,
    onStopRecording: () -> Unit,
    onStartRecording: () -> Unit,
    /** Ends the channel that is playing; null when nothing is. */
    onStopPlaying: (() -> Unit)? = null,
    // Schedules the programme on now, once or as a series.
    onRecordOnce: () -> Unit,
    onRecordSeries: () -> Unit,
    // Schedules or cancels one airing from the Coming Up list; `series` widens to the whole show.
    onScheduleProgram: (EpgProgram, Boolean) -> Unit,
    onWatchFromStart: () -> Unit,
    // Replays a finished programme from the archive.
    onReplay: (LiveChannel, EpgProgram) -> Unit,
    // The programme being replayed on the selected channel (null when watching live).
    replaying: EpgProgram? = null,
    // The selected channel is the one playing live.
    livePlaying: Boolean = false,
    /** Window full screen: the same player fills the window, the rail/info/guide make way. */
    fullscreen: Boolean = false,
    /** Leaves window full screen (the player's × button); playback itself keeps going. */
    onExitFullscreen: () -> Unit = {},
    player: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val layout = EpgLiveLayout.forSize(maxWidth, maxHeight)
        // Captured once: the split maths runs inside nested layouts where the implicit
        // `maxHeight` receiver would be ambiguous.
        val bodyHeight = maxHeight
        val density = LocalDensity.current.density
        var splitFraction by remember { mutableStateOf(EpgSplit.DefaultFraction) }
        val guideShown = !onDemand && settings.showLiveGuide
        // The bar under the picture stays, so the picture gives way for it when the guide is open.
        val playerHeight = EpgSplit.playerHeight(splitFraction, bodyHeight, layout.rowHeight)
        val listSize = ChannelListSize.of(settings.channelListSize)
        // Saved as text: leaving for a details page and coming back finds the same list open.
        var placeText by rememberSaveable {
            mutableStateOf((if (onDemand || selectedGroup == "All") BrowserPlace.Start else BrowserPlace.Channels(null)).save())
        }

        Row(Modifier.fillMaxSize()) {
            IptvChannelBrowser(
                place = BrowserPlace.restore(placeText),
                onPlace = { placeText = it.save() },
                items = railItems,
                sourceKinds = sourceKinds,
                selectedGroup = selectedGroup,
                channels = channels,
                programs = programs,
                selectedChannel = selectedChannel,
                favorites = favorites,
                now = now,
                settings = settings,
                loading = loading,
                search = search,
                // Zero width (not removed) in full screen: the player below keeps its slot.
                width = if (fullscreen) 0.dp else listSize.column.coerceAtMost(this@BoxWithConstraints.maxWidth * 0.42f),
                onClearSearch = onClearSearch,
                onSelectGroup = onSelectGroup,
                onPlay = {
                    onSelectChannel(it)
                    onPlayChannel(it)
                },
                onToggleFavorite = onToggleFavorite,
                onEditFavorites = onEditFavorites,
                onHideRecent = onHideRecent,
                favoritesOffer = favoritesOffer,
                onRenameGroup = onRenameGroup,
                onMoveGroup = onMoveGroup,
                onAddSource = onAddSource,
                onAddonChannels = onAddonChannels,
                onRefreshSources = onRefreshSources,
                folders = folders,
                onManageSources = onManageSources,
            )
            Spacer(Modifier.width(if (fullscreen) 0.dp else 1.dp).fillMaxHeight().background(IptvBorderSoft))
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    when {
                        fullscreen -> Modifier.fillMaxWidth().fillMaxHeight()
                        guideShown -> Modifier.fillMaxWidth().height(playerHeight).padding(start = 14.dp, end = 14.dp, top = 10.dp)
                        else -> Modifier.fillMaxWidth().weight(1f).padding(start = 14.dp, end = 14.dp, top = 10.dp)
                    },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (fullscreen) {
                            // The native video surface covers Compose overlays inside its bounds,
                            // so the exit button lives in its own strip above the player.
                            Row(
                                Modifier.fillMaxWidth().height(48.dp).background(Color.Black),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(onClick = onExitFullscreen, modifier = Modifier.padding(end = 8.dp)) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = tr("Exit full screen"),
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            player(Modifier.fillMaxSize())
                        }
                    }
                    if (!fullscreen && settings.showLiveInfo && layout.infoPanelWidth > 0.dp) {
                        ChannelInfoPanel(
                            channel = selectedChannel,
                            movie = selectedMovie,
                            onDemand = onDemand,
                            currentProgram = currentProgram,
                            replaying = replaying,
                            livePlaying = livePlaying,
                            settings = settings,
                            nextProgram = nextProgram,
                            programs = programs[selectedChannel?.key].orEmpty(),
                            now = now,
                            timeFormat = timeFormat,
                            recording = recording,
                            recordedSeconds = recordedSeconds,
                            recordingError = recordingError,
                            recordingIsHls = recordingIsHls,
                            playbackError = playbackError,
                            favorite = selectedChannel != null && selectedChannel.key in favorites,
                            width = layout.infoPanelWidth,
                            showDescription = layout.showDescription,
                            onStopRecording = onStopRecording,
                            onStartRecording = onStartRecording,
                            onRecordOnce = onRecordOnce,
                            onRecordSeries = onRecordSeries,
                            onScheduleProgram = onScheduleProgram,
                            onWatchFromStart = onWatchFromStart,
                        )
                    }
                }
                if (!fullscreen) {
                    NowBar(
                        channel = selectedChannel,
                        movie = selectedMovie,
                        onDemand = onDemand,
                        program = replaying ?: currentProgram,
                        replay = replaying != null,
                        nextProgram = nextProgram,
                        now = now,
                        timeFormat = timeFormat,
                        recording = recording,
                        error = playbackError ?: recordingError,
                        settings = settings,
                        onSettings = onSettings,
                        onRecord = { if (recording) onStopRecording() else onStartRecording() },
                        onStop = onStopPlaying,
                        onPlay = onPlayChannel,
                    )
                }
                if (!fullscreen && guideShown) {
                    // Drag up to give the schedule more room, down to give the picture more.
                    EpgSplitHandle(
                        onDrag = { dragPx ->
                            splitFraction = EpgSplit.fractionAfterDrag(
                                startFraction = splitFraction,
                                dragPx = dragPx,
                                bodyHeight = bodyHeight,
                                density = density,
                                rowHeight = layout.rowHeight,
                            )
                        },
                    )
                }
                if (!fullscreen && guideShown) {
                    IptvEpgPane(
                        channels = channels,
                        programs = programs,
                        selectedChannel = selectedChannel,
                        layout = layout,
                        now = now,
                        settings = settings,
                        timeFormat = timeFormat,
                        onSelect = onSelectChannel,
                        onPlay = onPlayChannel,
                        onReplay = onReplay,
                        favorites = favorites,
                        onToggleFavorite = onToggleFavorite,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            }
        }
    }
}

/**
 * One line under the picture: which channel this is, what is on and what comes next. Its buttons
 * open what the page otherwise leaves out: the details beside the picture and the guide below it.
 */
@Composable
private fun NowBar(
    channel: LiveChannel?,
    movie: VodItem?,
    onDemand: Boolean,
    program: EpgProgram?,
    replay: Boolean,
    nextProgram: EpgProgram?,
    now: Long,
    timeFormat: (Long) -> String,
    recording: Boolean,
    error: String?,
    settings: IptvSettings,
    onSettings: (IptvSettings) -> Unit,
    onRecord: () -> Unit,
    onStop: (() -> Unit)?,
    onPlay: (LiveChannel) -> Unit,
) {
    var sosFor by remember { mutableStateOf<LiveChannel?>(null) }
    sosFor?.let { SosDialog(it, playingKey = channel?.key, now = now, onPlay = onPlay, onDismiss = { sosFor = null }) }
    val name = if (onDemand) movie?.name else channel?.name
    Row(
        Modifier.fillMaxWidth().height(78.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (name != null) ChannelTile(name, if (onDemand) movie?.logo else channel?.logo, 50.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    name ?: tr("Choose a channel on the left"),
                    fontSize = 16.sp, fontWeight = FontWeight.Bold, color = IptvText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (!onDemand && program != null) {
                    Text(
                        (if (replay) tr("Replay · ") else "") + "${timeFormat(program.startMs)} – ${timeFormat(program.stopMs)}",
                        fontSize = 11.5.sp, color = IptvDim, maxLines = 1,
                    )
                }
            }
            when {
                error != null -> Text(error, fontSize = 12.sp, color = Color(0xFFFF8A9B), maxLines = 1, overflow = TextOverflow.Ellipsis)
                onDemand || name == null -> Unit
                program == null -> Text(tr("No program details"), fontSize = 12.5.sp, color = IptvDim)
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        program.title, fontSize = 13.sp, color = IptvText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (nextProgram != null && !replay) {
                        Text(
                            tr("   Next {0}  {1}", timeFormat(nextProgram.startMs), nextProgram.title), fontSize = 12.sp, color = IptvDim,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
            if (!onDemand && program != null && !replay && error == null) {
                ProgressLine(programProgress(program, now), Modifier.fillMaxWidth(), Color(0xFFB9B9BE))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onStop != null) BarButton(tr("■  Stop"), false, onClick = onStop)
            if (!onDemand && channel != null) {
                BarButton(stringResource(Res.string.sos_plan), false) { sosFor = channel }
                BarButton(if (recording) tr("Stop recording") else "Record", active = recording, dot = true, onClick = onRecord)
            }
            BarButton("Info", settings.showLiveInfo) { onSettings(settings.copy(showLiveInfo = !settings.showLiveInfo)) }
            if (!onDemand) {
                BarButton("Guide", settings.showLiveGuide) { onSettings(settings.copy(showLiveGuide = !settings.showLiveGuide)) }
            }
            // Steps through the sizes: a menu would open under the video window.
            val size = ChannelListSize.of(settings.channelListSize)
            BarButton(tr("Size {0}", size.label), false) { onSettings(settings.copy(channelListSize = size.next().id)) }
        }
    }
}

@Composable
private fun BarButton(label: String, active: Boolean, dot: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(
        Modifier.height(34.dp).clip(RoundedCornerShape(999.dp))
            .background(if (active && !dot) IptvText else if (hovered) Color(0x2EFFFFFF) else Color(0x17FFFFFF))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (dot) Box(Modifier.size(8.dp).clip(RoundedCornerShape(if (active) 2.dp else 999.dp)).background(IptvLive))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (active && !dot) Color(0xFF101012) else IptvText)
    }
}

/**
 * The strip between the player and the EPG grid. Dragging it moves the split; the caller turns the
 * pixel drag into a new player height, so this only reports the drag.
 *
 * The latest callback is read through [rememberUpdatedState]: the pointer handler is created once,
 * and a stale closure would keep using the body height from before a window resize.
 */
@Composable
private fun EpgSplitHandle(onDrag: (Float) -> Unit) {
    val latestOnDrag = rememberUpdatedState(onDrag)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier.fillMaxWidth().height(10.dp)
            .hoverable(interaction)
            .pointerHoverIcon(
                PointerIcon(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.N_RESIZE_CURSOR)),
            )
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    latestOnDrag.value(dragAmount)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Brighter and wider while the pointer is over it, so it reads as the thing to grab.
        Box(
            Modifier.width(if (hovered) 120.dp else 56.dp)
                .height(if (hovered) 4.dp else 3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (hovered) IptvAccent else IptvBorder),
        )
    }
}

/**
 * Channel details beside the player: identity at the top, the current programme with its
 * progress, then what is coming up. The recording control sits at the bottom of the block.
 */
@Composable
private fun ChannelInfoPanel(
    channel: LiveChannel?,
    movie: VodItem?,
    onDemand: Boolean,
    currentProgram: EpgProgram?,
    nextProgram: EpgProgram?,
    programs: List<EpgProgram>,
    now: Long,
    timeFormat: (Long) -> String,
    recording: Boolean,
    recordedSeconds: Long,
    recordingError: String?,
    recordingIsHls: Boolean,
    playbackError: String?,
    favorite: Boolean,
    width: Dp,
    showDescription: Boolean,
    onStopRecording: () -> Unit,
    onStartRecording: () -> Unit,
    onRecordOnce: () -> Unit,
    onRecordSeries: () -> Unit,
    onScheduleProgram: (EpgProgram, Boolean) -> Unit,
    onWatchFromStart: () -> Unit,
    replaying: EpgProgram? = null,
    livePlaying: Boolean = false,
    settings: IptvSettings = IptvSettings(),
) {
    val title = if (onDemand) movie?.name else channel?.name
    val logo = if (onDemand) movie?.logo else channel?.logo
    val category = if (onDemand) movie?.group else channel?.group

    val scrollState = rememberScrollState()
    // Which of this channel's airings already have a plan, so their dot can show as scheduled.
    // Recomputed when the channel changes or a plan is added.
    var scheduledAiringKeys by remember(channel?.key) { mutableStateOf(emptySet<String>()) }
    // `IptvCalendarPlans.plans` is observable state that every save updates, so keying on it
    // refreshes the dots as soon as a plan is added - without it a dot only updated after
    // switching channels.
    LaunchedEffect(channel?.key, IptvCalendarPlans.plans) {
        val key = channel?.key
        scheduledAiringKeys = if (key == null) {
            emptySet()
        } else {
            IptvCalendarStore.loadPlans()
                .filter { it.channelKey == key }
                .map { it.id }
                .toSet()
        }
    }
    Column(
        Modifier.width(width).fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(IptvPanel)
            .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
    ) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(scrollState)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ChannelLogo(title ?: "", logo, 44.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    title ?: tr("No channel selected"),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    category?.takeIf { it.isNotBlank() } ?: "Live TV",
                    fontSize = 11.sp,
                    color = IptvDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!onDemand && channel != null) {
                (channel.quality ?: qualityOf(channel.name))?.let {
                    StatusBadge(it, Color(0x1FFFFFFF), Color(0xFFDCDCE6))
                }
            }
        }

        if (onDemand) {
            Text(movie?.group.orEmpty(), fontSize = 11.5.sp, color = IptvMuted)
        } else {
            // What is playing: the replayed programme when one is playing, otherwise the one on now.
            val shown = replaying ?: currentProgram
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    if (replaying != null) "REPLAYING" else tr("ON NOW"),
                    fontSize = 9.5.sp,
                    letterSpacing = 1.2.sp,
                    color = IptvDim,
                )
                if (replaying != null || livePlaying) {
                    Text(
                        if (replaying != null) "REPLAY" else "LIVE",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = IptvAccent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(IptvAccent.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                shown?.title ?: tr("Program details unavailable"),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            shown?.let { program ->
                Text(
                    "${timeFormat(program.startMs)} - ${timeFormat(program.stopMs)}",
                    fontSize = 11.sp,
                    color = IptvDim,
                )
                // A replay has no live position to show, so only the programme on now has a progress line.
                if (replaying == null) ProgressLine(programProgress(program, now), Modifier.fillMaxWidth())
                if (showDescription) {
                    program.description?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            fontSize = 11.5.sp,
                            color = IptvMuted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Replays the programme on now from its start, when the provider keeps an archive
            // covering it. Hidden otherwise, so channels without catch-up look as they did.
            val archiveCatchup = channel?.catchup
            if (archiveCatchup != null && currentProgram != null &&
                IptvCatchup.canReplay(archiveCatchup, currentProgram.startMs, now, settings)
            ) {
                ReplayIconButton(
                    onClick = onWatchFromStart,
                    description = tr("Watch from start"),
                    diameter = 30.dp,
                    iconSize = 16.dp,
                )
            }

            HorizontalDivider(color = IptvBorderSoft)
            Text(tr("COMING UP"), fontSize = 9.5.sp, letterSpacing = 1.2.sp, color = IptvDim)

            val upcoming = remember(programs, now) {
                programs.filter { it.startMs > now }.sortedBy { it.startMs }.take(4)
            }
            if (upcoming.isEmpty()) {
                Text(
                    nextProgram?.title?.let { "Next: $it" } ?: tr("No upcoming program"),
                    fontSize = 11.5.sp,
                    color = IptvDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    upcoming.forEach { program ->
                        val scheduled = scheduledAiringKeys.contains(
                            IptvRecordScheduling.planId(channel?.key.orEmpty(), program.startMs),
                        )
                        var menuOpen by remember(program.startMs) { mutableStateOf(false) }
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                timeFormat(program.startMs),
                                fontSize = 10.5.sp,
                                color = IptvAccent.copy(alpha = 0.85f),
                                modifier = Modifier.width(52.dp),
                            )
                            Text(
                                program.title,
                                fontSize = 11.5.sp,
                                color = IptvText.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            // Schedules only. Starting a real recording here would occupy the
                            // recorder and stop the user planning anything else, so the dot
                            // never begins a capture - it offers the same two choices as the
                            // primary button, scoped to this airing.
                            Box {
                                RecordDot(
                                    scheduled = scheduled,
                                    onClick = { menuOpen = true },
                                )
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                ) {
                                    ScheduleMenuItem(
                                        title = if (scheduled) tr("Cancel recording") else tr("Record once"),
                                        subtitle = if (scheduled) {
                                            "Remove this scheduled recording"
                                        } else {
                                            "This showing only"
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onScheduleProgram(program, false)
                                        },
                                    )
                                    if (!scheduled) {
                                        ScheduleMenuItem(
                                            title = tr("Record series"),
                                            subtitle = tr("Every showing of this program"),
                                            onClick = {
                                                menuOpen = false
                                                onScheduleProgram(program, true)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        playbackError?.let {
            Text(it, color = Color(0xFFFF8A9B), fontSize = 10.5.sp, maxLines = 2)
        }
        if (favorite && !onDemand) {
            Text(tr("Favorite"), fontSize = 10.sp, color = IptvStar)
        }
        if (!onDemand && channel != null) {
            RecordButton(
                recording = recording,
                canSchedule = currentProgram != null && channel != null,
                onRecord = onStartRecording,
                onStop = onStopRecording,
                onRecordOnce = onRecordOnce,
                onRecordSeries = onRecordSeries,
            )
        }
        if (recording || recordingError != null) RecordStrip(
            recording = recording,
            seconds = recordedSeconds,
            channelName = channel?.name,
            error = recordingError,
            isHls = recordingIsHls,
            onStop = onStopRecording,
        )
    }
    NuvioDesktopVerticalScrollbar(
        state = scrollState,
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
    )
    }
    }
}

/**
 * The primary recording control, split like other players: the left half records the programme on
 * now, the chevron opens the scheduling menu. While recording it becomes a single Stop button.
 */
@Composable
private fun RecordButton(
    recording: Boolean,
    canSchedule: Boolean,
    onRecord: () -> Unit,
    onStop: () -> Unit,
    onRecordOnce: () -> Unit,
    onRecordSeries: () -> Unit,
) {
    if (recording) {
        Row(
            Modifier.fillMaxWidth().height(34.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x33FF3B4E))
                .clickable(onClick = onStop)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(9.dp).clip(RoundedCornerShape(999.dp)).background(IptvLive))
            Spacer(Modifier.width(8.dp))
            Text(
                tr("Stop recording"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFF8A9B),
            )
        }
        return
    }

    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(34.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(IptvAccent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight()
                .clickable(onClick = onRecord)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(9.dp).clip(RoundedCornerShape(999.dp)).background(Color.White))
            Spacer(Modifier.width(8.dp))
            Text(tr("Record"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
        if (canSchedule) {
            Box(Modifier.width(1.dp).height(18.dp).background(Color(0x40FFFFFF)))
            Box(
                Modifier.width(34.dp).fillMaxHeight().clickable { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Text("▾", fontSize = 11.sp, color = Color.White)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                ScheduleMenuItem(
                    title = tr("Record once"),
                    subtitle = tr("This showing only"),
                    onClick = {
                        menuOpen = false
                        onRecordOnce()
                    },
                )
                ScheduleMenuItem(
                    title = tr("Record series"),
                    subtitle = tr("Every showing of this program on this channel"),
                    onClick = {
                        menuOpen = false
                        onRecordSeries()
                    },
                )
            }
        }
    }
}

/** One row in the Record menu: a dot, a title and a one-line explanation. */
@Composable
private fun ScheduleMenuItem(title: String, subtitle: String, onClick: () -> Unit) {
    DropdownMenuItem(
        onClick = onClick,
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(
                    Modifier.padding(top = 5.dp).size(7.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(IptvLive),
                )
                Column {
                    Text(
                        title,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = IptvText,
                    )
                    Text(subtitle, fontSize = 10.5.sp, color = IptvDim)
                }
            }
        },
    )
}

/**
 * Per-programme record control in the Coming Up list.
 *
 * A bare outlined circle reads as decoration rather than a button, so this is a filled disc with
 * a record glyph, an accent tint, and a hover state. When the airing already has a plan it turns
 * into a solid accent dot, which is the same "scheduled" language the primary button uses.
 */
@Composable
private fun RecordDot(
    scheduled: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Box(
        Modifier.size(24.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                when {
                    scheduled -> IptvAccent.copy(alpha = 0.22f)
                    hovered -> IptvAccent.copy(alpha = 0.18f)
                    else -> Color(0x1AFFFFFF)
                },
            )
            .then(
                if (hovered || scheduled) {
                    Modifier.border(1.dp, IptvAccent.copy(alpha = 0.7f), RoundedCornerShape(999.dp))
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(9.dp).clip(RoundedCornerShape(999.dp))
                .background(
                    when {
                        // Scheduled: filled, matching the accent used everywhere else.
                        scheduled -> IptvAccent
                        hovered -> Color(0xFFDCDCE6)
                        else -> IptvMuted
                    },
                ),
        )
    }
}

/**
 * Channel rows against a shared time axis: a toolbar with the visible span, a sticky ruler that
 * carries the now-line, and the channel rows.
 *
 * The timeline is the visible window, so a programme's x position is simply its start minus the
 * window's start. There is no scroll offset to keep in sync with a wider range.
 */
@Composable
private fun IptvEpgPane(
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    selectedChannel: LiveChannel?,
    layout: EpgLiveLayout,
    now: Long,
    settings: IptvSettings,
    timeFormat: (Long) -> String,
    onSelect: (LiveChannel) -> Unit,
    onPlay: (LiveChannel) -> Unit,
    onReplay: (LiveChannel, EpgProgram) -> Unit,
    favorites: Set<String>,
    onToggleFavorite: (LiveChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var viewportPx by remember { mutableStateOf(0f) }
    // How much schedule the ruler shows at once.
    var hoursToShow by remember { mutableStateOf(6) }

    // The channel column is a fixed width.
    val columnWidth = layout.channelColumnWidth

    // The timeline IS the visible window. There is no scroll offset to maintain: the geometry's
    // range starts exactly where the viewport starts, so a block's x position is simply
    // (programmeStart - windowStart). Everything that made this jump around - a derived offset,
    // a viewport measured one frame late, clamping against a wider range - is gone, because
    // there is nothing left to reconcile.
    //
    // null = follow "now", keeping it centred. A non-null value is where the window starts.
    var windowStartMs by remember { mutableStateOf<Long?>(null) }
    val spanMs = hoursToShow * 60L * 60_000L
    val effectiveStart = windowStartMs ?: (now - spanMs / 2)
    // The day picker lists the days the guide has loaded, and the day the window is on.
    val dayStarts = guideDayStarts(now, loadedPastHours(settings), settings.epgFutureDays)
    val todayStart = dayStartOf(now)
    val windowDay = dayStartOf(effectiveStart)

    // Pixels per minute: the whole window fills the track, so this follows the measured width.
    val pxPerMinute = if (viewportPx > 0f) {
        viewportPx / (hoursToShow * 60f)
    } else {
        with(density) { EpgMinuteWidth.toPx() }
    }
    val geometry = EpgGeometry(
        rangeStart = effectiveStart,
        rangeEnd = effectiveStart + spanMs,
        pxPerMinute = pxPerMinute,
        nowMs = now,
    )

    val listState = rememberLazyListState()

    // Channels with a schedule first: many playlists carry far more channels than the guide
    // describes, and listing them in playlist order leaves the grid mostly blank.
    val orderedChannels = remember(channels, programs) {
        if (channels.isEmpty()) return@remember channels
        val withData = channels.filter { programs[it.key].orEmpty().isNotEmpty() }
        if (withData.isEmpty() || withData.size == channels.size) {
            channels
        } else {
            withData + channels.filter { programs[it.key].orEmpty().isEmpty() }
        }
    }

    // Scrolling moves the window instead of an offset, so the two can never disagree.
    fun scrollBy(minutes: Float) {
        val current = windowStartMs ?: (now - spanMs / 2)
        windowStartMs = current + (minutes * 60_000L).toLong()
    }

    Box(modifier.fillMaxWidth().clipToBounds()) {
    Column(Modifier.fillMaxSize()) {
        EpgToolbar(
            hoursToShow = hoursToShow,
            spanOptions = EpgHourSpans,
            onHoursChange = { hoursToShow = it },
            onNow = { windowStartMs = null },
            onEarlier = { scrollBy(-60f) },
            onLater = { scrollBy(60f) },
            channelColumnWidth = columnWidth,
            dayChoices = dayStarts.map { it to guideDayLabel(it, now) },
            windowDay = windowDay,
            windowDayLabel = guideDayLabel(windowDay, now),
            // The same clock time on the chosen day; today goes back to following "now".
            onDayPick = { day -> windowStartMs = if (day == todayStart) null else day + (now - todayStart) },
        )
        BoxWithConstraints(
            // The channel rows below keep a 9dp inset for their scrollbar. The ruler takes the same
            // inset, so its time track and now-line match the rows exactly.
            Modifier.fillMaxWidth().padding(end = 9.dp).height(EpgLiveLayout.RulerRowHeight),
        ) {
            LaunchedEffect(maxWidth, columnWidth) {
                // The ticks occupy the pane minus the channel column, because the ruler draws the
                // channel cell first and the track after it. Only the measurement lives here now:
                // the view position is derived from it, so there is nothing to re-pin and no way
                // for a stale first frame to stick.
                viewportPx = with(density) { (maxWidth - columnWidth).toPx() }
            }
            EpgTimeRuler(
                geometry = geometry,
                offsetPx = 0f,
                now = now,
                channelColumnWidth = columnWidth,
                timeFormat = timeFormat,
                onScrollTo = { windowStartMs = null },
                onNudge = { minutes -> scrollBy(minutes.toFloat()) },
            )
        }
        HorizontalDivider(color = IptvBorderSoft)
        // Say why the tracks are empty, but keep the rows so the channels stay selectable.
        if (orderedChannels.isNotEmpty() &&
            orderedChannels.none { programs[it.key].orEmpty().isNotEmpty() }
        ) {
            Row(
                Modifier.fillMaxWidth().background(Color(0xFF14141C))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tr("No guide data for these channels"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = IptvText.copy(alpha = 0.75f),
                )
                Text(
                    tr("  ·  Your provider publishes no schedule here"),
                    fontSize = 11.sp,
                    color = IptvDim,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
                items(orderedChannels, key = { it.key }) { channel ->
                    EpgChannelRow(
                        channel = channel,
                        programs = programs[channel.key].orEmpty(),
                        geometry = geometry,
                        offsetPx = 0f,
                        now = now,
                        rowHeight = layout.rowHeight,
                        channelColumnWidth = columnWidth,
                        selected = selectedChannel?.key == channel.key,
                        showNowLine = settings.showNowLine,
                        favorite = channel.key in favorites,
                        onToggleFavorite = { onToggleFavorite(channel) },
                        showTimes = true,
                        showDescription = false,
                        showQuality = settings.showQualityBadges,
                        catchup = channel.catchup,
                        onReplay = { program -> onReplay(channel, program) },
                        timeFormat = timeFormat,
                        onSelect = {
                            onSelect(channel)
                            onPlay(channel)
                        },
                        // A programme block starts the live stream only while that programme is on
                        // air. A finished or upcoming one just selects the channel (no live request).
                        onProgramSelect = { program ->
                            onSelect(channel)
                            if (program.isLive(now)) onPlay(channel)
                        },
                        settings = settings,
                        onDrag = { delta ->
                            // Dragging right shows earlier programmes, so move the window back.
                            val minutes = delta / pxPerMinute
                            scrollBy(-minutes)
                        },
                    )
                }
                if (channels.isEmpty()) {
                    item {
                        Text(
                            tr("No channels match this filter."),
                            color = IptvDim,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
            }
            NuvioDesktopVerticalScrollbar(
                state = listState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
    }
    }
}

/**
 * The guide's toolbar: span picker and time navigation, with the grid's edge aligned to the
 * channel column so the controls sit above the schedule rather than the channel list.
 */
@Composable
private fun EpgToolbar(
    hoursToShow: Int,
    spanOptions: List<Int>,
    onHoursChange: (Int) -> Unit,
    onNow: () -> Unit,
    onEarlier: () -> Unit,
    onLater: () -> Unit,
    channelColumnWidth: Dp,
    /** The days the guide has loaded: each day's start and its label, newest first. */
    dayChoices: List<Pair<Long, String>>,
    /** The start of the day the timeline is on, and its label. */
    windowDay: Long,
    windowDayLabel: String,
    onDayPick: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var dayExpanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(40.dp).background(IptvSidebar)) {
        Row(
            Modifier.fillMaxWidth().padding(start = channelColumnWidth, end = 12.dp).fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Span picker, mirroring the Hours control in other players.
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(IptvRaised)
                        .border(1.dp, IptvBorder, RoundedCornerShape(999.dp))
                        .clickable { expanded = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(tr("Hours"), fontSize = 11.sp, color = IptvMuted)
                    Text(
                        "$hoursToShow",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = IptvText,
                    )
                    Text("▾", fontSize = 9.sp, color = IptvMuted)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    spanOptions.forEach { hours ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "$hours hours",
                                    fontSize = 12.sp,
                                    color = if (hours == hoursToShow) IptvAccent else IptvText,
                                )
                            },
                            onClick = {
                                onHoursChange(hours)
                                expanded = false
                            },
                        )
                    }
                }
            }

            // Date picker: jump the timeline to another day the guide has loaded.
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(IptvRaised)
                        .border(1.dp, IptvBorder, RoundedCornerShape(999.dp))
                        .clickable { dayExpanded = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        windowDayLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = IptvText,
                    )
                    Text("▾", fontSize = 9.sp, color = IptvMuted)
                }
                DropdownMenu(expanded = dayExpanded, onDismissRequest = { dayExpanded = false }) {
                    dayChoices.forEach { (start, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    color = if (start == windowDay) IptvAccent else IptvText,
                                )
                            },
                            onClick = {
                                onDayPick(start)
                                dayExpanded = false
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            GuideNavButton("‹", onEarlier)
            Text(
                tr("Now"),
                fontSize = 11.5.sp,
                color = IptvMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onNow)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
            GuideNavButton("›", onLater)
        }
    }
}

@Composable
private fun GuideNavButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(26.dp).clip(RoundedCornerShape(999.dp))
            .background(IptvRaised)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, color = IptvMuted)
    }
}
