package com.nuvio.app.features.iptv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Shared EPG grid building blocks, used by both the Live tab's compact grid and the Guide tab's
 * full-height one. Keeping one implementation is deliberate: the timeline arithmetic is easy to
 * get subtly wrong, and two copies would drift the first time either is tweaked.
 */

/** Below this a block cannot fit "9:00 AM - 9:30 AM", so it shows the start time only. */
private const val MinWidthForFullSpanPx = 118f

/** The accent used for the "now" line and its label. */
internal val NowLineColor = Color(0xFFFF5C7A)

/**
 * How a programme sits relative to the clock. The three states are colour-coded so a glance at
 * the grid shows what already aired, what is on, and what is still to come.
 */
internal enum class EpgSlotState { PAST, LIVE, FUTURE }

internal fun epgSlotState(program: EpgProgram, now: Long): EpgSlotState = when {
    now >= program.stopMs -> EpgSlotState.PAST
    now >= program.startMs -> EpgSlotState.LIVE
    else -> EpgSlotState.FUTURE
}

/** Background per state: past recedes into the panel, live is emphasised, future is neutral. */
private fun EpgSlotState.background(): Brush = when (this) {
    EpgSlotState.PAST -> Brush.linearGradient(listOf(Color(0x0AFFFFFF), Color(0x05FFFFFF)))
    EpgSlotState.LIVE -> Brush.linearGradient(
        listOf(IptvAccent.copy(alpha = 0.20f), IptvAccent.copy(alpha = 0.06f)),
    )
    EpgSlotState.FUTURE -> Brush.linearGradient(listOf(Color(0x12FFFFFF), Color(0x12FFFFFF)))
}

private fun EpgSlotState.titleColor(): Color = when (this) {
    EpgSlotState.PAST -> IptvText.copy(alpha = 0.50f)
    EpgSlotState.LIVE -> IptvText
    EpgSlotState.FUTURE -> IptvText.copy(alpha = 0.92f)
}

private fun EpgSlotState.timeColor(): Color = when (this) {
    EpgSlotState.PAST -> IptvMuted.copy(alpha = 0.45f)
    EpgSlotState.LIVE -> Color(0xB3FFB3C2)
    EpgSlotState.FUTURE -> IptvMuted
}

/** A single channel row: channel cell on the left, its programme track on the right. */
@Composable
internal fun EpgChannelRow(
    channel: LiveChannel,
    programs: List<EpgProgram>,
    geometry: EpgGeometry,
    offsetPx: Float,
    now: Long,
    rowHeight: Dp,
    channelColumnWidth: Dp,
    selected: Boolean,
    showNowLine: Boolean,
    showTimes: Boolean,
    showDescription: Boolean,
    timeFormat: (Long) -> String,
    onSelect: () -> Unit,
    onDrag: (Float) -> Unit,
    showQuality: Boolean = false,
    catchup: CatchupInfo? = null,
    onReplay: (EpgProgram) -> Unit = {},
    onProgramSelect: (EpgProgram) -> Unit = { onSelect() },
    settings: IptvSettings = IptvSettings(),
    favorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val totalWidth = with(density) { geometry.totalWidthPx.toDp() }
    val currentReplay by rememberUpdatedState(onReplay)
    val currentTimeFormat by rememberUpdatedState(timeFormat)
    val currentNow by rememberUpdatedState(now)
    val visible = programs.filter(geometry::overlaps)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    // Selected is a solid lift; hover is a lighter wash, so the two stay distinguishable when the
    // cursor rests on a row that is not the one playing.
    val rowBackground = when {
        selected -> Color(0xFF1B1B26)
        hovered -> Color(0x12FFFFFF)
        else -> Color.Transparent
    }

    Row(
        Modifier.fillMaxWidth().height(rowHeight)
            .background(rowBackground)
            .hoverable(interaction),
    ) {
        EpgChannelCell(
            channel = channel,
            selected = selected,
            hovered = hovered,
            width = channelColumnWidth,
            showQuality = showQuality,
            onSelect = onSelect,
            favorite = favorite,
            onToggleFavorite = onToggleFavorite,
        )
        Box(
            Modifier.weight(1f).fillMaxHeight().clipToBounds()
                .pointerInput(geometry) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount)
                    }
                }
                // A tap on empty track (no programme under it) in the past replays from that time.
                // Programme blocks take their own taps, so this only sees the gaps.
                .pointerInput(geometry, offsetPx, catchup, settings) {
                    detectTapGestures { offset ->
                        val nowMs = currentNow
                        val minutes = (offset.x + offsetPx) / geometry.pxPerMinute
                        val at = (geometry.rangeStart + (minutes * 60_000f).toLong()) / 60_000L * 60_000L
                        if (at < nowMs && IptvCatchup.canReplay(catchup, at, nowMs, settings)) {
                            currentReplay(
                                EpgProgram(
                                    startMs = at,
                                    stopMs = nowMs,
                                    title = "Replay from ${currentTimeFormat(at)}",
                                ),
                            )
                        }
                    }
                },
        ) {
            Box(
                Modifier.requiredWidth(totalWidth).fillMaxHeight()
                    .offsetX(-offsetPx),
            ) {
                visible.forEach { program ->
                    EpgProgramBlock(
                        program = program,
                        geometry = geometry,
                        now = now,
                        showNowLine = showNowLine,
                        showTimes = showTimes,
                        showDescription = showDescription,
                        timeFormat = timeFormat,
                        onSelect = onSelect,
                        catchup = catchup,
                        onReplay = onReplay,
                        onProgramSelect = onProgramSelect,
                        settings = settings,
                    )
                }

                if (showNowLine) {
                    // A soft accent glow under a crisp line, so the current moment reads clearly
                    // against a grid of mostly neutral cells.
                    Box(
                        Modifier.offsetX(geometry.xOf(now) - 3f)
                            .width(8.dp).fillMaxHeight()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.Transparent, IptvAccent.copy(alpha = 0.45f), Color.Transparent),
                                ),
                            ),
                    )
                    Box(
                        Modifier.offsetX(geometry.xOf(now))
                            .width(2.dp).fillMaxHeight()
                            .background(NowLineColor),
                    )
                }

                androidx.compose.material3.HorizontalDivider(
                    color = IptvBorderSoft,
                    modifier = Modifier.align(Alignment.BottomStart).requiredWidth(totalWidth),
                )
            }
        }
    }
}

/**
 * The replay icon used for catch-up everywhere (the grid, the info panel): a circle with just the
 * icon, which fills and grows a little while the pointer is over it.
 */
@Composable
internal fun ReplayIconButton(
    onClick: () -> Unit,
    description: String,
    diameter: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val fill by animateColorAsState(
        if (hovered) IptvAccent.copy(alpha = 0.28f) else Color.Transparent,
        label = "replayFill",
    )
    val border by animateColorAsState(
        if (hovered) IptvAccent else IptvBorder,
        label = "replayBorder",
    )
    val tint by animateColorAsState(
        if (hovered) Color.White else IptvAccent,
        label = "replayTint",
    )
    val scale by animateFloatAsState(
        if (hovered) 1.18f else 1f,
        label = "replayScale",
    )
    Box(
        modifier
            .size(diameter)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, border, CircleShape)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Replay,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun EpgChannelCell(
    channel: LiveChannel,
    selected: Boolean,
    hovered: Boolean,
    width: Dp,
    showQuality: Boolean,
    onSelect: () -> Unit,
    favorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
) {
    Row(
        Modifier.width(width).fillMaxHeight()
            .background(
                when {
                    selected -> Color(0xFF20202C)
                    hovered -> Color(0xFF16161E)
                    else -> Color(0x26000000)
                },
            )
            .then(
                if (selected) Modifier.background(IptvAccent.copy(alpha = 0.10f)) else Modifier,
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        ChannelLogo(channel.name, channel.logo, 34.dp)
        Column(Modifier.weight(1f)) {
            // The quality badge sits on the short number-and-group line, so a long channel name
            // can wrap or truncate without pushing the badge out of view.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "${channel.number} · ${channel.group}",
                    fontSize = 9.5.sp,
                    color = IptvDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showQuality) {
                    (channel.quality ?: qualityOf(channel.name))?.let {
                        StatusBadge(it, Color(0x1FFFFFFF), Color(0xFFDCDCE6))
                    }
                }
            }
            Text(
                channel.name,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected || hovered) IptvText else IptvText.copy(alpha = 0.88f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // The star shows on favourites, and on any row under the pointer: one click adds or removes.
        if (onToggleFavorite != null && (favorite || hovered || selected)) {
            Box(
                Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = if (favorite) "Remove favorite" else "Add favorite",
                    tint = if (favorite) IptvStar else IptvMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** One programme in the track, positioned by [EpgGeometry]. */
@Composable
private fun EpgProgramBlock(
    program: EpgProgram,
    geometry: EpgGeometry,
    now: Long,
    showNowLine: Boolean,
    showTimes: Boolean,
    showDescription: Boolean,
    timeFormat: (Long) -> String,
    onSelect: () -> Unit,
    catchup: CatchupInfo?,
    onReplay: (EpgProgram) -> Unit,
    onProgramSelect: (EpgProgram) -> Unit,
    settings: IptvSettings,
) {
    val density = LocalDensity.current
    // Clamp the ends to the visible window so a programme that started hours ago does not draw
    // as an enormous block starting off-screen.
    val from = maxOf(program.startMs, geometry.rangeStart)
    val to = minOf(program.stopMs, geometry.rangeEnd)
    val left = geometry.xOf(from)
    val blockWidth = geometry.widthOf(from, to) - 4f
    val state = epgSlotState(program, now)
    val live = state == EpgSlotState.LIVE
    val progress = if (live && program.stopMs > program.startMs) {
        ((now - program.startMs).toFloat() / (program.stopMs - program.startMs)).coerceIn(0f, 1f)
    } else {
        0f
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // Finished and inside the provider's archive window: tapping replays it, not the live channel.
    val canReplay = program.stopMs <= now &&
        IptvCatchup.canReplay(catchup, program.startMs, now, settings)
    val currentOnReplay by rememberUpdatedState(onReplay)
    val currentOnSelect by rememberUpdatedState(onProgramSelect)

    val showsTime = showTimes
    Column(
        Modifier.padding(start = with(density) { (left + 2f).toDp() }, top = 4.dp, bottom = 4.dp)
            .width(with(density) { blockWidth.coerceAtLeast(8f).toDp() })
            .fillMaxHeight()
            .clip(RoundedCornerShape(7.dp))
            .background(state.background())
            .then(
                when {
                    hovered -> Modifier.border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(7.dp))
                    live -> Modifier.border(1.dp, IptvAccent.copy(alpha = 0.45f), RoundedCornerShape(7.dp))
                    else -> Modifier
                },
            )
            .hoverable(interaction)
            .pointerInput(program, canReplay, geometry, left) {
                detectTapGestures(
                    // Replays a finished programme that has an archive; otherwise the programme only
                    // selects its channel (the caller decides whether that also starts the live stream).
                    onTap = { if (canReplay) currentOnReplay(program) else currentOnSelect(program) },
                )
            }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                program.title,
                fontSize = 11.5.sp,
                fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
                color = state.titleColor(),
                // One line, so the time underneath always has room. Titles are ellipsised.
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (canReplay) {
                // Its own button: tapping it replays this programme from the start, while the rest of
                // the block still selects the channel. Seeking within it is done in the player.
                ReplayIconButton(
                    onClick = { onReplay(program) },
                    description = "Replay",
                    diameter = 18.dp,
                    iconSize = 11.dp,
                    modifier = Modifier.padding(start = 5.dp),
                )
            }
        }
        // Every block carries its own time range, so a schedule reads like a timetable rather
        // than a row of bare titles. A block too narrow for the full range falls back to the
        // start time rather than truncating mid-range.
        if (showsTime) {
            val label = if (blockWidth < MinWidthForFullSpanPx) {
                timeFormat(program.startMs)
            } else {
                "${timeFormat(program.startMs)} – ${timeFormat(program.stopMs)}"
            }
            Text(
                label,
                fontSize = 9.5.sp,
                color = state.timeColor(),
                maxLines = 1,
                // `Clip` used to cut the range mid-character; ellipsis reads as "more here".
                overflow = TextOverflow.Clip,
                softWrap = false,
            )
        }
        if (showDescription) {
            program.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    description,
                    fontSize = 9.5.sp,
                    color = IptvDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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

/**
 * The sticky time ruler. [channelColumnWidth] is the channel column so the ticks line up with
 * the rows beneath it, and it follows the column when its edge is dragged.
 */
@Composable
internal fun EpgTimeRuler(
    geometry: EpgGeometry,
    offsetPx: Float,
    now: Long,
    channelColumnWidth: Dp,
    timeFormat: (Long) -> String,
    onScrollTo: (Float) -> Unit,
    onNudge: (Long) -> Unit,
) {
    val density = LocalDensity.current
    val totalWidth = with(density) { geometry.totalWidthPx.toDp() }
    val nowPx = geometry.xOf(now)

    Row(Modifier.fillMaxWidth().height(EpgLiveLayout.RulerRowHeight).background(Color(0x40000000))) {
        Row(
            Modifier.width(channelColumnWidth).fillMaxHeight().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            IconButton(onClick = { onNudge(-60) }, modifier = Modifier.size(26.dp)) {
                Icon(
                    Icons.Filled.ChevronLeft,
                    contentDescription = "Earlier",
                    tint = IptvMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
            TextButton(
                onClick = { onScrollTo(nowPx) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 5.dp),
                modifier = Modifier.height(26.dp),
            ) {
                Text("Now", fontSize = 11.sp, color = IptvMuted)
            }
            IconButton(onClick = { onNudge(60) }, modifier = Modifier.size(26.dp)) {
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = "Later",
                    tint = IptvMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            Box(
                Modifier.requiredWidth(totalWidth).fillMaxHeight()
                    .offsetX(-offsetPx),
            ) {
                var tick = geometry.rangeStart
                while (tick < geometry.rangeEnd) {
                    Box(Modifier.offsetX(geometry.xOf(tick)).fillMaxHeight()) {
                        Box(Modifier.fillMaxHeight().width(1.dp).background(IptvBorderSoft))
                        Text(
                            timeFormat(tick),
                            fontSize = 10.5.sp,
                            color = IptvDim,
                            modifier = Modifier.padding(start = 7.dp, top = 14.dp),
                        )
                    }
                    tick += EpgHalfHourMs
                }

                // The current moment drawn through the ruler: a line plus a time pill, so "now"
                // is identifiable from the ruler alone.
                Box(
                    Modifier.offsetX(nowPx).width(2.dp).fillMaxHeight().background(NowLineColor),
                )
                Box(
                    Modifier.offsetX(nowPx - 24f)
                        .padding(top = 2.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(NowLineColor)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        timeFormat(now),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** Positions content by a raw horizontal pixel offset. */
private fun Modifier.offsetX(px: Float): Modifier =
    this.offset { IntOffset(px.roundToInt(), 0) }
