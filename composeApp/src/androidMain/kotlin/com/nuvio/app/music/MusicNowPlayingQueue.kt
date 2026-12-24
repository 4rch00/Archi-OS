package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/*
 * The queue (5 Queue): flat 64 dp rows, a now-playing row with the song's colour behind it, a line
 * between songs that says how they join, drag handles, and a More button on every row.
 */

private val QueueRowHeight = 64.dp

/** How the next song joins the one playing, in words; null when there is no join to describe. */
@Composable
private fun npJoinText(): String? {
    val mode by MusicSettings.transitionMode.collectAsState()
    val crossmixLength by MusicSettings.crossmixLengthSeconds.collectAsState()
    val fade by MusicSettings.crossfadeSeconds.collectAsState()
    val (kind, seconds) = npJoinKind(mode, crossmixLength, fade)
    return when (kind) {
        NpJoinKind.BLEND -> stringResource(Res.string.music_np_join_blend, seconds)
        NpJoinKind.BLEND_AUTO -> stringResource(Res.string.music_np_join_blend_auto)
        NpJoinKind.FADE -> stringResource(Res.string.music_np_join_fade, seconds)
        NpJoinKind.GAPLESS -> stringResource(Res.string.music_np_join_gapless)
        NpJoinKind.NONE -> null
    }
}

/**
 * The queue as a list: the "Now playing" label and row, the line to the next song, then the rest of the
 * queue. Rows reorder by their handle, and a tap on a row plays it. [onRowMenu] opens a row's More sheet.
 */
@Composable
internal fun NpQueueList(
    state: MusicPlayer.State,
    tone: NowPlayingTone,
    onRowMenu: (index: Int, song: Song) -> Unit,
    modifier: Modifier = Modifier,
    playFocus: FocusRequester? = null,
    contentPadding: PaddingValues = PaddingValues(bottom = 40.dp),
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
) {
    val song = state.song
    val upNext = state.upNext
    // A saved Mix it for this pair replaces the generic description of how the songs join.
    val mixRevision by MusicMixItStore.revision.collectAsState()
    val savedMix = remember(song?.videoId, upNext.firstOrNull()?.videoId, mixRevision) {
        song != null && upNext.isNotEmpty() && MusicMixItStore.hasMix(song.videoId, upNext.first().videoId)
    }
    val joinText = if (savedMix) stringResource(Res.string.music_mixit_entry_marker) else npJoinText()
    val rowStepPx = with(LocalDensity.current) { QueueRowHeight.toPx() }
    val counts = remember(upNext) { upNext.groupingBy { it.videoId }.eachCount() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding
    ) {
        item(key = "now-header") {
            Text(
                text = stringResource(Res.string.music_np_now_playing).uppercase(),
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.91.sp,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 6.dp)
            )
        }
        item(key = "now-row") {
            if (song != null) NpNowRow(song = song, state = state, tone = tone)
        }
        if (joinText != null && upNext.isNotEmpty()) {
            item(key = "join") { NpJoinLine(joinText, tone) }
        }
        if (upNext.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = if (state.repeatMode == RepeatMode.ALL) {
                        stringResource(Res.string.music_ui_the_queue_starts_over_when_this_ends)
                    } else {
                        stringResource(Res.string.music_ui_this_is_the_last_track_in_the_queue)
                    },
                    color = NpColors.Soft,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                )
            }
        }
        itemsIndexed(
            items = upNext,
            // a song's own id is the key, so a row keeps its identity while it is dragged to a new place
            key = { index, item -> if (counts[item.videoId] == 1) item.videoId else "${item.videoId}#$index" }
        ) { index, item ->
            val unique = counts[item.videoId] == 1
            val isDragging = unique && draggingId == item.videoId
            NpQueueRow(
                song = item,
                index = index,
                lastIndex = upNext.lastIndex,
                modifier = if (isDragging) Modifier else Modifier.animateItem(),
                dragging = isDragging,
                dragOffset = if (isDragging) dragOffset else 0f,
                canDrag = unique,
                onDown = if (index == upNext.lastIndex && playFocus != null) {
                    { runCatching { playFocus.requestFocus() }.isSuccess }
                } else {
                    null
                },
                onDragStart = {
                    draggingId = item.videoId
                    dragOffset = 0f
                },
                onDrag = { dy ->
                    dragOffset += dy
                    // read the live queue: a swap may not have reached composition before the next move event
                    val live = MusicPlayer.state.value.upNext
                    val at = live.indexOfFirst { it.videoId == item.videoId }
                    val last = live.lastIndex
                    if (at >= 0) {
                        if (dragOffset > rowStepPx / 2f && at < last) {
                            MusicPlayer.moveUpcoming(at, at + 1)
                            dragOffset -= rowStepPx
                        } else if (dragOffset < -rowStepPx / 2f && at > 0) {
                            MusicPlayer.moveUpcoming(at, at - 1)
                            dragOffset += rowStepPx
                        }
                    }
                },
                onDragEnd = {
                    draggingId = null
                    dragOffset = 0f
                },
                onMove = { by -> MusicPlayer.moveUpcoming(index, index + by) },
                onRemove = { onRowMenu(index, item) },
                onMenu = { onRowMenu(index, item) },
                onClick = { MusicPlayer.jumpTo(MusicPlayer.state.value.index + 1 + index) }
            )
        }
    }
}

/** The song that is playing: its cover, "artist · 1:24 of 3:25", and the format chip at the right. */
@Composable
private fun NpNowRow(song: Song, state: MusicPlayer.State, tone: NowPlayingTone) {
    val codec = state.audioCodec?.uppercase()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = QueueRowHeight)
            .background(Brush.horizontalGradient(listOf(tone.nowRow, tone.nowRow.copy(alpha = 0f))))
            .padding(horizontal = 18.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(50.dp),
            cornerRadius = 12.dp,
            iconSize = 20.dp,
            artworkPx = 240
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(
                    Res.string.music_np_now_detail,
                    song.artist,
                    formatMusicTime(state.positionMs),
                    formatMusicTime(state.durationMs)
                ),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (codec != null) NpQualityChip(codec, highlighted = true, tone = tone)
    }
}

/** The line between two songs: a 2 dp rule in the song's colour and a short note on how they join. */
@Composable
private fun NpJoinLine(text: String, tone: NowPlayingTone) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .padding(start = 64.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(2.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(tone.joinLine)
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = text,
            color = tone.join,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * One upcoming song (`.rw`): 64 dp tall, a 50 dp cover, title and artist, a drag handle and a More
 * button. The handle is the only part that drags, so the list still scrolls anywhere else.
 */
@Composable
private fun NpQueueRow(
    song: Song,
    index: Int,
    lastIndex: Int,
    modifier: Modifier = Modifier,
    dragging: Boolean = false,
    dragOffset: Float = 0f,
    canDrag: Boolean = false,
    onDown: (() -> Boolean)? = null,
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onMove: (Int) -> Unit = {},
    onRemove: () -> Unit = {},
    onMenu: () -> Unit = {},
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val moveUp = stringResource(Res.string.music_queue_move_up)
    val moveDown = stringResource(Res.string.music_queue_move_down)
    val remove = stringResource(Res.string.music_queue_remove)
    val moreLabel = stringResource(Res.string.music_np_queue_more, song.title)
    val dragStart by rememberUpdatedState(onDragStart)
    val dragMove by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val shape = RoundedCornerShape(musicCorner(14.dp))
    Row(
        modifier
            .fillMaxWidth()
            .height(QueueRowHeight)
            .graphicsLayer {
                translationY = dragOffset
                shadowElevation = if (dragging) 12.dp.toPx() else 0f
                this.shape = shape
                clip = dragging
            }
            .onFocusChanged { focused = it.isFocused }
            .background(if (dragging) NpColors.Chip else Color.Transparent, shape)
            .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && onDown != null) {
                    onDown.invoke()
                } else {
                    false
                }
            }
            .semantics {
                customActions = buildList {
                    if (index > 0) add(CustomAccessibilityAction(moveUp) { onMove(-1); true })
                    if (index < lastIndex) add(CustomAccessibilityAction(moveDown) { onMove(1); true })
                    add(CustomAccessibilityAction(remove) { onRemove(); true })
                }
            }
            .then(
                if (canDrag) {
                    Modifier.pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragStart() },
                            onDrag = { change, amount ->
                                change.consume()
                                dragMove(amount.y)
                            },
                            onDragEnd = { dragEnd() },
                            onDragCancel = { dragEnd() }
                        )
                    }
                } else {
                    Modifier
                }
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(50.dp),
            cornerRadius = 12.dp,
            iconSize = 20.dp,
            artworkPx = 240
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist.withoutChannelHandles(),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (canDrag) {
            Box(
                Modifier
                    .size(44.dp)
                    .clearAndSetSemantics { }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { dragStart() },
                            onDrag = { change, amount ->
                                change.consume()
                                dragMove(amount.y)
                            },
                            onDragEnd = { dragEnd() },
                            onDragCancel = { dragEnd() }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    NpIcons.Grip,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(musicCorner(22.dp)))
                .semantics { contentDescription = moreLabel }
                .clickable(role = Role.Button, onClick = onMenu),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                NpIcons.More,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * The queue as its own page (5 Queue), pushed over the player from the right: a back button, the
 * "Up next" title, the Crossmix pill that sets how songs join, then [NpQueueList].
 */
@Composable
internal fun NowPlayingQueuePage(
    state: MusicPlayer.State,
    tone: NowPlayingTone,
    onBack: () -> Unit,
    onTransitions: () -> Unit,
    onRowMenu: (index: Int, song: Song) -> Unit,
    modifier: Modifier = Modifier,
    playFocus: FocusRequester? = null,
) {
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .npBlockTouches()
            .npWash(tone, alpha = 0.5f)
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NpCircleButton(NpIcons.Back, stringResource(Res.string.music_np_back), onClick = onBack)
                Text(
                    text = stringResource(Res.string.settings_playback_page_up_next),
                    color = Color.White,
                    fontFamily = MusicDisplay,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-1.44).sp,
                    lineHeight = 32.64.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                NpPill(
                    label = stringResource(Res.string.music_settings_crossmix),
                    icon = NpIcons.Mix,
                    height = 40.dp,
                    horizontalPadding = 15.dp,
                    fontSize = 13.sp,
                    onClick = onTransitions
                )
            }
            NpQueueList(
                state = state,
                tone = tone,
                onRowMenu = onRowMenu,
                playFocus = playFocus
            )
        }
    }
}

/** A queue row's More sheet: play it now, move it, or take it out of the queue. */
@Composable
internal fun NpQueueRowSheet(
    song: Song,
    index: Int,
    lastIndex: Int,
    tone: NowPlayingTone,
    onRemoved: (Song, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val items = buildList {
        add(
            MoreSheetItem(
                NpIcons.Play,
                stringResource(Res.string.music_np_queue_play_now),
                stringResource(Res.string.music_np_queue_play_now_detail)
            ) { MusicPlayer.jumpTo(MusicPlayer.state.value.index + 1 + index) }
        )
        if (index > 0) {
            add(
                MoreSheetItem(
                    Icons.Default.KeyboardArrowUp,
                    stringResource(Res.string.music_queue_move_up),
                    stringResource(Res.string.music_np_queue_move_up_detail)
                ) { MusicPlayer.moveUpcoming(index, index - 1) }
            )
        }
        if (index < lastIndex) {
            add(
                MoreSheetItem(
                    Icons.Default.KeyboardArrowDown,
                    stringResource(Res.string.music_queue_move_down),
                    stringResource(Res.string.music_np_queue_move_down_detail)
                ) { MusicPlayer.moveUpcoming(index, index + 1) }
            )
        }
        add(
            MoreSheetItem(
                NpIcons.Remove,
                stringResource(Res.string.music_queue_remove),
                stringResource(Res.string.music_np_queue_remove_detail)
            ) {
                if (MusicPlayer.removeUpcoming(song.videoId)) onRemoved(song, index)
            }
        )
    }
    MusicMoreSheet(
        title = song.title,
        subtitle = song.artist.withoutChannelHandles(),
        items = items,
        onDismiss = onDismiss,
        tone = tone
    )
}

/** The sheet the Crossmix pill opens: the four ways one song can hand over to the next. */
@Composable
internal fun NpTransitionSheet(tone: NowPlayingTone, onDismiss: () -> Unit) {
    val mode by MusicSettings.transitionMode.collectAsState()
    NpSheetHost(onDismiss = onDismiss) { close ->
        NpSheetHeader(
            title = stringResource(Res.string.music_np_transition_title),
            subtitle = stringResource(Res.string.music_np_transition_subtitle)
        )
        Spacer(Modifier.height(10.dp))
        MusicTransitionMode.entries.forEach { option ->
            val selected = option == mode
            val icon = when (option) {
                MusicTransitionMode.FADE -> NpIcons.Wave
                MusicTransitionMode.CROSSMIX -> NpIcons.Mix
                MusicTransitionMode.GAPLESS -> NpIcons.Next
                MusicTransitionMode.OFF -> NpIcons.Pause
            }
            NpSheetRow(
                icon = icon,
                title = stringResource(option.labelRes),
                detail = stringResource(option.detailRes),
                tone = tone,
                modifier = Modifier
                    .clip(RoundedCornerShape(musicCorner(18.dp)))
                    .background(if (selected) tone.nowRow else Color.Transparent)
                    .semantics(mergeDescendants = true) { this.selected = selected },
                onClick = {
                    MusicPlayer.setTransitionMode(option)
                    close()
                }
            )
        }
    }
}

/**
 * The round buttons that float at the edge of the queue: back to the top, shuffle, and autoplay (keep playing similar
 * songs when the queue ends). The two switches show white while they are on.
 */
@Composable
internal fun NpQueueSideButtons(
    state: MusicPlayer.State,
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val autoplay by MusicSettings.autoplay.collectAsState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NpQueueRound(
            icon = Icons.Default.KeyboardArrowUp,
            label = stringResource(Res.string.music_np_now_playing),
            on = false,
            onClick = onTop
        )
        NpQueueRound(
            icon = NpIcons.Shuffle,
            label = stringResource(Res.string.music_ui_shuffle),
            on = state.shuffle,
            onClick = { MusicPlayer.setShuffle(!state.shuffle) }
        )
        NpQueueRound(
            icon = Icons.Default.Autorenew,
            label = stringResource(Res.string.music_settings_autoplay),
            on = autoplay,
            onClick = { MusicPlayer.setAutoplay(!autoplay) }
        )
    }
}

@Composable
private fun NpQueueRound(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    on: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (on) Color.White.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.2f))
            .semantics { role = Role.Button; contentDescription = label; selected = on }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (on) Color.Black else Color.White,
            modifier = Modifier.size(24.dp)
        )
    }
}
