package com.nuvio.app.features.iptv

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private val guideChannelColumn = 330.dp
private val guideRowHeight = 68.dp
private const val HOURS_BACK = EpgHoursBack
private const val HOURS_FORWARD = EpgHoursForward
private const val HALF_HOUR_MS = EpgHalfHourMs

/**
 * TiviMate-style EPG: group rail, scrollable 24-hour timeline (drag, wheel or the
 * arrow controls), channel rows with programme blocks, a now-line and a floating
 * preview that plays the selected channel.
 */
@Composable
internal fun IptvGuidePane(
    modifier: Modifier,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    /** The open list; null while one is being chosen in [browser]. */
    title: String?,
    onBack: () -> Unit,
    /** The same left column as in Live TV, to choose a list. */
    browser: @Composable () -> Unit,
    selectedChannel: LiveChannel?,
    favorites: Set<String>,
    now: Long,
    settings: IptvSettings,
    timeFormat: (Long) -> String,
    onSelect: (LiveChannel) -> Unit,
    onReplay: (LiveChannel, EpgProgram) -> Unit,
    onWatch: (LiveChannel) -> Unit,
    onToggleFavorite: (LiveChannel) -> Unit,
    recording: Boolean,
    onRecord: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val geometry = EpgGeometry.around(now, with(density) { EpgMinuteWidth.toPx() })
    val pxPerMinute = geometry.pxPerMinute
    val rangeStart = geometry.rangeStart
    val rangeEnd = geometry.rangeEnd
    val totalWidthPx = geometry.totalWidthPx
    val totalWidth = with(density) { totalWidthPx.toDp() }
    val nowPx = geometry.xOf(now)

    var offsetPx by remember { mutableStateOf(0f) }
    var viewportPx by remember { mutableStateOf(0f) }
    var didInit by remember { mutableStateOf(false) }

    fun clamp(value: Float): Float = value.coerceIn(0f, (totalWidthPx - viewportPx).coerceAtLeast(0f))

    suspend fun glideTo(target: Float) {
        val from = offsetPx
        val to = clamp(target)
        if (from == to) return
        animate(from, to, animationSpec = tween(220)) { value, _ -> offsetPx = value }
    }

    val listState = rememberLazyListState()
    // The chosen channel is brought into view, also when another list opens.
    LaunchedEffect(selectedChannel?.key, channels.size) {
        val index = channels.indexOfFirst { it.key == selectedChannel?.key }
        if (index >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
    }

    Row(modifier) {
        if (title == null) {
            browser()
            Spacer(Modifier.width(1.dp).fillMaxHeight().background(IptvBorderSoft))
        }

        // ---------------------------------------------------------------- grid
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val viewportWidth = maxWidth
            LaunchedEffect(viewportWidth, nowPx) {
                viewportPx = with(density) { viewportWidth.toPx() }
                if (!didInit) {
                    offsetPx = clamp(nowPx - viewportPx * 0.3f)
                    didInit = true
                } else {
                    offsetPx = clamp(offsetPx)
                }
            }

            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(54.dp).background(Color(0x40000000))) {
                    Row(
                        Modifier.width(guideChannelColumn).fillMaxHeight().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (title != null) {
                            IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.live_guide_back), Modifier.size(18.dp), tint = IptvMuted)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            if (title != null) {
                                Text(title, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, color = IptvText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(stringResource(Res.string.live_channel_count, channels.size), fontSize = 11.sp, lineHeight = 14.sp, color = IptvDim, maxLines = 1)
                            }
                        }
                        IconButton(
                            onClick = { scope.launch { glideTo(offsetPx - 60 * pxPerMinute) } },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Filled.ChevronLeft,
                                contentDescription = stringResource(Res.string.live_guide_earlier),
                                tint = IptvMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        TextButton(
                            onClick = { scope.launch { glideTo(nowPx - viewportPx * 0.3f) } },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text(stringResource(Res.string.live_guide_now), fontSize = 12.sp, color = IptvText)
                        }
                        IconButton(
                            onClick = { scope.launch { glideTo(offsetPx + 60 * pxPerMinute) } },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Filled.ChevronRight,
                                contentDescription = stringResource(Res.string.live_guide_later),
                                tint = IptvMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        Box(
                            Modifier.fillMaxSize().clipToBounds()
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures { change, dragAmount ->
                                        change.consume()
                                        offsetPx = clamp(offsetPx - dragAmount)
                                    }
                                },
                        ) {
                            Box(
                                Modifier.offset { IntOffset(-offsetPx.roundToInt(), 0) }
                                    .width(totalWidth).fillMaxHeight(),
                            ) {
                                var tick = rangeStart
                                while (tick < rangeEnd) {
                                    val minute = (tick - rangeStart) / 60_000f
                                    Box(
                                        Modifier.offset(x = with(density) { (minute * pxPerMinute).toDp() })
                                            .fillMaxHeight(),
                                    ) {
                                        Box(Modifier.fillMaxHeight().width(1.dp).background(IptvBorderSoft))
                                        Text(
                                            timeFormat(tick),
                                            fontSize = 11.sp,
                                            color = IptvDim,
                                            modifier = Modifier.padding(start = 8.dp, top = 19.dp),
                                        )
                                    }
                                    tick += HALF_HOUR_MS
                                }
                                Box(
                                    Modifier.offset(x = with(density) { nowPx.toDp() })
                                        .width(2.dp).fillMaxHeight().background(IptvAccent),
                                )
                            }
                        }
                    }
                }

                androidx.compose.material3.HorizontalDivider(color = IptvBorderSoft)
                if (channels.isNotEmpty() && channels.none { !programs[it.key].isNullOrEmpty() }) {
                    Text(
                        stringResource(Res.string.live_guide_nothing_hint), fontSize = 12.5.sp, color = IptvMuted,
                        modifier = Modifier.fillMaxWidth().background(IptvPanel).padding(horizontal = 18.dp, vertical = 9.dp),
                    )
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 9.dp)) {
                    items(channels, key = { it.key }) { channel ->
                        GuideRow(
                            channel = channel,
                            programs = programs[channel.key].orEmpty(),
                            rangeStart = rangeStart,
                            rangeEnd = rangeEnd,
                            pxPerMinute = pxPerMinute,
                            totalWidth = totalWidth,
                            nowPx = nowPx,
                            now = now,
                            offsetPx = offsetPx,
                            selected = selectedChannel?.key == channel.key,
                            favorite = channel.key in favorites,
                            onToggleFavorite = { onToggleFavorite(channel) },
                            showNowLine = settings.showNowLine,
                            showTimes = settings.showProgramTimes,
                            timeFormat = timeFormat,
                            // The first click shows the channel, the next one plays it.
                            onSelect = { if (selectedChannel?.key == channel.key) onWatch(channel) else onSelect(channel) },
                            onReplay = { program -> onReplay(channel, program) },
                            settings = settings,
                            onDrag = { delta -> offsetPx = clamp(offsetPx - delta) },
                        )
                    }
                    if (channels.isEmpty()) {
                        item {
                            Text(
                                stringResource(Res.string.live_guide_empty),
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

            // ----------------------------------------------------------- preview
            selectedChannel?.let { channel ->
                val current = programs[channel.key]
                    ?.firstOrNull { it.isLive(now) }
                    ?: programs[channel.key]?.firstOrNull { it.startMs > now }
                GuidePreview(
                    channel = channel,
                    program = current,
                    now = now,
                    favorite = channel.key in favorites,
                    recording = recording,
                    timeFormat = timeFormat,
                    onWatch = { onWatch(channel) },
                    onRecord = onRecord,
                    onFavorite = { onToggleFavorite(channel) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
                )
            }
        }
    }
}

@Composable
private fun GuideRow(
    channel: LiveChannel,
    programs: List<EpgProgram>,
    rangeStart: Long,
    rangeEnd: Long,
    pxPerMinute: Float,
    totalWidth: androidx.compose.ui.unit.Dp,
    nowPx: Float,
    now: Long,
    offsetPx: Float,
    selected: Boolean,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    showNowLine: Boolean,
    showTimes: Boolean,
    timeFormat: (Long) -> String,
    onSelect: () -> Unit,
    onReplay: (EpgProgram) -> Unit,
    settings: IptvSettings,
    onDrag: (Float) -> Unit,
) {
    val density = LocalDensity.current
    val visible = programs.filter { it.stopMs > rangeStart && it.startMs < rangeEnd }
    // Like IPTV Player Zero: a programme that has finished and is in the provider's archive
    // plays when tapped; the programme on now keeps the normal channel selection.
    fun replayable(program: EpgProgram): Boolean =
        program.stopMs <= now && IptvCatchup.canReplay(channel.catchup, program.startMs, now, settings)

    Row(
        Modifier.fillMaxWidth().height(guideRowHeight)
            .background(if (selected) Color(0x17FFFFFF) else Color.Transparent),
    ) {
        Row(
            Modifier.width(guideChannelColumn).fillMaxHeight()
                .clickable(onClick = onSelect)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (settings.showChannelLogos) ChannelTile(channel.name, channel.logo, 40.dp)
            val size = wholeNameSize(channel.name, guideChannelColumn.value - if (settings.showChannelLogos) 150f else 80f, 14f)
            Column(Modifier.weight(1f)) {
                Text(
                    channel.name,
                    fontSize = size.sp,
                    lineHeight = (size * 1.2f).sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = IptvText,
                    maxLines = 3,
                )
                if (settings.showChannelNumbers && channel.number > 0) Text("${channel.number}", fontSize = 11.sp, lineHeight = 13.sp, color = IptvDim, maxLines = 1)
            }
            Icon(
                if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = null, tint = if (favorite) IptvStar else IptvDim,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onToggleFavorite).padding(8.dp).size(17.dp),
            )
        }

        Box(
            Modifier.weight(1f).fillMaxHeight().clipToBounds()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount)
                    }
                },
        ) {
            Box(
                Modifier.offset { IntOffset(-offsetPx.roundToInt(), 0) }
                    .width(totalWidth).fillMaxHeight(),
            ) {
                visible.forEach { program ->
                    val from = maxOf(program.startMs, rangeStart)
                    val to = minOf(program.stopMs, rangeEnd)
                    val left = with(density) { (((from - rangeStart) / 60_000f) * pxPerMinute).toDp() }
                    val blockWidth = with(density) {
                        ((((to - from) / 60_000f) * pxPerMinute).toDp()) - 4.dp
                    }
                    // A programme that began before the visible part keeps its title in sight.
                    val hidden = with(density) { offsetPx.toDp() - left }.coerceIn(0.dp, (blockWidth - 110.dp).coerceAtLeast(0.dp))
                    val live = program.isLive(now)
                    val canReplay = replayable(program)
                    val progress = if (live && program.stopMs > program.startMs) {
                        ((now - program.startMs).toFloat() / (program.stopMs - program.startMs)).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Column(
                        Modifier.offset(x = left + 2.dp)
                            .width(blockWidth.coerceAtLeast(8.dp))
                            .fillMaxHeight()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (live) {
                                    Brush.linearGradient(
                                        listOf(IptvAccent.copy(alpha = 0.18f), IptvAccent.copy(alpha = 0.05f)),
                                    )
                                } else {
                                    Brush.linearGradient(listOf(IptvPanel, IptvPanel))
                                },
                            )
                            .then(
                                if (live) {
                                    Modifier.border(1.dp, IptvAccent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(onClick = { if (canReplay) onReplay(program) else onSelect() })
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(Modifier.padding(start = hidden), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                program.title,
                                fontSize = 13.sp,
                                fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
                                color = IptvText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (canReplay) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Filled.Replay,
                                    contentDescription = "Replay",
                                    tint = IptvMuted,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        if (showTimes) {
                            Text(
                                "${timeFormat(program.startMs)} – ${timeFormat(program.stopMs)}" +
                                    if (live) " · Live now" else "",
                                fontSize = 11.sp,
                                color = IptvMuted,
                                maxLines = 1,
                                modifier = Modifier.padding(start = hidden),
                            )
                        }
                        if (live && showNowLine) {
                            Box(
                                Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x26FFFFFF)),
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(progress).fillMaxHeight()
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(IptvAccent),
                                )
                            }
                        }
                    }
                }

                if (visible.isEmpty()) {
                    Text(
                        stringResource(Res.string.live_guide_nothing), fontSize = 12.5.sp, color = IptvDim, maxLines = 1,
                        modifier = Modifier.align(Alignment.CenterStart).offset(x = with(density) { offsetPx.toDp() } + 16.dp),
                    )
                }

                if (showNowLine) {
                    Box(
                        Modifier.offset(x = with(density) { nowPx.toDp() })
                            .width(2.dp).fillMaxHeight()
                            .background(Color(0xD9FFFFFF)),
                    )
                }

                androidx.compose.material3.HorizontalDivider(
                    color = IptvBorderSoft,
                    modifier = Modifier.align(Alignment.BottomStart).width(totalWidth),
                )
            }
        }
    }
}

@Composable
private fun GuidePreview(
    channel: LiveChannel,
    program: EpgProgram?,
    now: Long,
    favorite: Boolean,
    recording: Boolean,
    timeFormat: (Long) -> String,
    onWatch: () -> Unit,
    onRecord: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = if (program != null && program.stopMs > program.startMs) {
        ((now - program.startMs).toFloat() / (program.stopMs - program.startMs)).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(
        modifier.width(340.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF101016))
            .border(1.dp, IptvBorder, RoundedCornerShape(14.dp)),
    ) {
        Box(
            Modifier.fillMaxWidth().height(191.dp).background(Color.Black),
        ) {
            GuideLivePreview(channel = channel, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            program?.let {
                Text(
                    it.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${timeFormat(it.startMs)} – ${timeFormat(it.stopMs)}",
                    fontSize = 10.5.sp,
                    color = IptvDim,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChannelTile(channel.name, channel.logo, 26.dp)
                Text(channel.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                GuideBadge("${channel.number}", Color(0x1FFFFFFF), Color(0xFFDCDCE6))
                GuideBadge("Live", IptvLive)
                Spacer(Modifier.weight(1f))
                Text(
                    if (program?.isLive(now) == true) "Now" else "Next",
                    fontSize = 10.5.sp,
                    color = IptvDim,
                )
            }
            program?.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 11.5.sp, color = IptvMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (program != null && program.isLive(now)) {
                Box(
                    Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp))
                        .background(Color(0x26FFFFFF)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(progress).fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(IptvAccent),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GuideActionPill("Watch", Icons.Filled.PlayArrow, primary = true, onClick = onWatch)
                GuideActionPill(
                    if (recording) "Stop" else "Record",
                    Icons.Filled.RadioButtonChecked,
                    primary = false,
                    tint = if (recording) IptvLive else IptvText,
                    onClick = onRecord,
                )
                GuideActionPill(
                    if (favorite) "Favorited" else "Favorite",
                    Icons.Filled.Star,
                    primary = false,
                    tint = if (favorite) IptvStar else IptvText,
                    onClick = onFavorite,
                )
            }
        }
    }
}

@Composable
private fun GuideLivePreview(channel: LiveChannel, modifier: Modifier) {
    val platformDensity = com.nuvio.app.core.ui.LocalNuvioPlatformDensity.current
    val playerSettings by com.nuvio.app.features.player.PlayerSettingsRepository.uiState.collectAsState()
    val host = remember(channel.key) { com.nuvio.app.features.player.desktop.NativePlayerHost() }
    val controller = remember(host) { com.nuvio.app.features.player.desktop.NativePlayerController(host) }

    // Pop-out (picture-in-picture) like the main player: this bare controller registers with the
    // same coordinator the movie player uses, and a floating window keeps it after this tab goes.
    androidx.compose.runtime.DisposableEffect(host) {
        com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.setHost(host)
        com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.setController(controller)
        onDispose { com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.pageLeft() }
    }

    androidx.compose.runtime.DisposableEffect(controller) {
        onDispose {
            if (!com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.keepsController()) {
                controller.dispose()
            }
        }
    }

    LaunchedEffect(controller, channel.key) {
        controller.updateControls(livePlayerControlsState(title = channel.name, isArchive = false))
        com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.setWindowTitle(channel.name)
    }

    val pipChanges by com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.changes.collectAsState()
    val inPip = pipChanges >= 0 && com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture.isEnabled

    LaunchedEffect(controller, channel.url) {
        controller.attach(
            sourceUrl = channel.url,
            sourceHeaders = channel.headers,
            sourceAudioUrl = null,
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = playerSettings.decoderPriority,
            nvidiaRtxSuperResolutionEnabled = playerSettings.nvidiaRtxSuperResolutionEnabled,
            onError = {},
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides platformDensity,
    ) {
        // Covered by a menu or dialog: keep the video out of the way (see NativeVideoCover).
        androidx.compose.foundation.layout.Box(modifier.background(Color.Black)) {
            androidx.compose.ui.awt.SwingPanel(
                factory = { host },
                modifier = if (inPip || com.nuvio.app.core.ui.NativeVideoCover.active) {
                    Modifier.align(androidx.compose.ui.Alignment.BottomEnd).requiredSize(1.dp)
                } else {
                    Modifier.fillMaxSize()
                },
                background = Color.Black,
            )
        }
    }
}

@Composable
private fun GuideBadge(text: String, background: Color, foreground: Color = Color.White) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp)).background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text.uppercase(Locale.US),
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.7.sp,
            color = foreground,
        )
    }
}

@Composable
private fun GuideActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    primary: Boolean,
    tint: Color = IptvText,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (primary) IptvAccent else IptvRaised)
            .border(1.dp, if (primary) Color.Transparent else IptvBorder, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (primary) Color.White else tint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) Color.White else tint,
        )
    }
}
