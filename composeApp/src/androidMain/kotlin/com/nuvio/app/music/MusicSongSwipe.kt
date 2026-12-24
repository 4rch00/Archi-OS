package com.nuvio.app.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_swipe_add_library
import nuvio.composeapp.generated.resources.music_swipe_add_queue
import nuvio.composeapp.generated.resources.music_swipe_added_library
import nuvio.composeapp.generated.resources.music_swipe_added_queue
import nuvio.composeapp.generated.resources.music_swipe_playing_now
import nuvio.composeapp.generated.resources.music_swipe_remove_library
import nuvio.composeapp.generated.resources.music_swipe_remove_queue
import nuvio.composeapp.generated.resources.music_swipe_removed_library
import nuvio.composeapp.generated.resources.music_swipe_removed_queue
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/** Which way the last skip went: 1 to the next song, -1 to the one before. The player's pages slide the other way out. */
internal object NpSkip {
    @Volatile
    var direction: Int = 1
}

/** One line of news about what a swipe just did. [id] changes with every one so the same words can show twice. */
internal data class MusicSwipeNotice(val id: Long, val text: String, val icon: ImageVector)

/** What the pill at the bottom of the screen says. Anything can post here; [MusicSwipeNoticeHost] draws it. */
internal object MusicSwipeNotices {
    private val _current = MutableStateFlow<MusicSwipeNotice?>(null)
    val current: StateFlow<MusicSwipeNotice?> = _current.asStateFlow()
    private var counter = 0L

    fun show(text: String, icon: ImageVector) {
        counter += 1
        _current.value = MusicSwipeNotice(counter, text, icon)
    }

    fun clear(id: Long) {
        if (_current.value?.id == id) _current.value = null
    }
}

/**
 * The pill that confirms a swipe ("Added to queue", "Added to library"). It rises from the bottom with a little scale,
 * stays a moment and sinks away again; a second swipe replaces it in place.
 */
@Composable
internal fun MusicSwipeNoticeHost(modifier: Modifier = Modifier) {
    val notice by MusicSwipeNotices.current.collectAsState()
    var last by remember { mutableStateOf<MusicSwipeNotice?>(null) }
    if (notice != null) last = notice
    LaunchedEffect(notice?.id) {
        val id = notice?.id ?: return@LaunchedEffect
        delay(1700)
        MusicSwipeNotices.clear(id)
    }
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = notice != null,
            enter = fadeIn(spring(stiffness = 500f)) +
                slideInVertically(spring(dampingRatio = 0.7f, stiffness = 420f)) { it } +
                scaleIn(spring(dampingRatio = 0.7f, stiffness = 420f), initialScale = 0.85f),
            exit = fadeOut(spring(stiffness = 500f)) +
                slideOutVertically(spring(stiffness = 500f)) { it / 2 } +
                scaleOut(spring(stiffness = 500f), targetScale = 0.92f),
        ) {
            val shown = last
            if (shown != null) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(30.dp))
                        .background(Color(0xF2232327))
                        .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(shown.icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = shown.text,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * Swipe a song's row right to add it to the library (it is liked), left to add it to the queue. The row follows the
 * finger and shows what the swipe will do behind it, ticks once when it has gone far enough, and springs back when
 * let go, with the pill saying what happened. A short drag does nothing.
 */
@Composable
internal fun SongSwipeRow(
    song: Song,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** How far the reveal is kept in from the screen's edges; the row's own side margins. */
    inset: Dp = 0.dp,
    cornerRadius: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    if (!enabled || song.videoId.isBlank()) {
        Box(modifier) { content() }
        return
    }
    val density = LocalDensity.current
    val thresholdPx = with(density) { 88.dp.toPx() }
    val reachPx = with(density) { 132.dp.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = rememberMusicHaptics()
    val follow = LocalMotionScale.current > 0f
    var armed by remember { mutableIntStateOf(0) }

    val addedQueue = stringResource(Res.string.music_swipe_added_queue)
    val playingNow = stringResource(Res.string.music_swipe_playing_now)
    val removedQueue = stringResource(Res.string.music_swipe_removed_queue)
    val addedLibrary = stringResource(Res.string.music_swipe_added_library)
    val removedLibrary = stringResource(Res.string.music_swipe_removed_library)
    val labelQueue = stringResource(Res.string.music_swipe_add_queue)
    val labelLibrary = stringResource(Res.string.music_swipe_add_library)
    val labelRemoveQueue = stringResource(Res.string.music_swipe_remove_queue)
    val labelRemoveLibrary = stringResource(Res.string.music_swipe_remove_library)

    Box(modifier.fillMaxWidth()) {
        val x = offset.value
        if (x != 0f) {
            val toLibrary = x > 0f
            val progress = (abs(x) / thresholdPx).coerceIn(0f, 1f)
            // a song already in the library or the queue is taken out by the same swipe
            val inLibraryNow = MusicLibrary.isLiked(song.videoId)
            val playback = MusicPlayer.state.value
            val isPlayingNow = playback.song?.videoId == song.videoId
            val inQueueNow = playback.queue.any { it.videoId == song.videoId }
            Box(
                Modifier
                    .matchParentSize()
                    .padding(horizontal = inset)
                    .clip(RoundedCornerShape(cornerRadius))
                    .background(
                        (if (toLibrary) Color(0xFFFF3B4E) else MusicPalette.accent)
                            .copy(alpha = 0.22f + 0.6f * progress)
                    ),
                contentAlignment = if (toLibrary) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                Row(
                    Modifier
                        .padding(horizontal = 20.dp)
                        .graphicsLayer {
                            alpha = progress
                            val s = 0.72f + 0.28f * progress
                            scaleX = s
                            scaleY = s
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (toLibrary) {
                        Icon(
                            if (inLibraryNow) Icons.Default.FavoriteBorder else Icons.Default.Favorite,
                            contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (inLibraryNow) labelRemoveLibrary else labelLibrary,
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            when {
                                isPlayingNow -> playingNow
                                inQueueNow -> labelRemoveQueue
                                else -> labelQueue
                            },
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(10.dp))
                        Icon(
                            if (inQueueNow && !isPlayingNow) Icons.Default.Close else Icons.Default.QueueMusic,
                            contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .pointerInput(song.videoId, thresholdPx, follow) {
                    var drag = 0f
                    detectHorizontalDragGestures(
                        onDragStart = {
                            drag = 0f
                            armed = 0
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f)) } },
                        onDragEnd = {
                            val result = when {
                                drag >= thresholdPx / 0.62f -> 1
                                drag <= -thresholdPx / 0.62f -> -1
                                else -> 0
                            }
                            if (result == 1) {
                                if (MusicLibrary.isLiked(song.videoId)) {
                                    // already in the library: the same swipe takes it out
                                    MusicLibrary.toggleLike(song)
                                    haptics.play(MusicHapticCue.UNLIKE)
                                    MusicSwipeNotices.show(removedLibrary, Icons.Default.FavoriteBorder)
                                } else {
                                    MusicLibrary.toggleLike(song)
                                    haptics.play(MusicHapticCue.LIKE)
                                    MusicSwipeNotices.show(addedLibrary, Icons.Default.Favorite)
                                }
                            } else if (result == -1) {
                                val playback = MusicPlayer.state.value
                                val queued = playback.queue.any { it.videoId == song.videoId }
                                when {
                                    playback.song?.videoId == song.videoId ->
                                        MusicSwipeNotices.show(playingNow, Icons.Default.QueueMusic)
                                    queued -> {
                                        MusicPlayer.removeUpcoming(song.videoId)
                                        haptics.play(MusicHapticCue.UNLIKE)
                                        MusicSwipeNotices.show(removedQueue, Icons.Default.Close)
                                    }
                                    else -> when (MusicPlayer.enqueue(song)) {
                                        QueueAddResult.INVALID -> Unit
                                        else -> {
                                            haptics.play(MusicHapticCue.TAP)
                                            MusicSwipeNotices.show(addedQueue, Icons.Default.QueueMusic)
                                        }
                                    }
                                }
                            }
                            scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 380f)) }
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            drag += amount
                            // it follows the finger with some resistance, and stops giving way at its reach
                            val moved = (drag * 0.62f).coerceIn(-reachPx, reachPx)
                            val now = when {
                                moved >= thresholdPx -> 1
                                moved <= -thresholdPx -> -1
                                else -> 0
                            }
                            if (now != armed) {
                                armed = now
                                if (now != 0) haptics.play(MusicHapticCue.TOGGLE)
                            }
                            if (follow) scope.launch { offset.snapTo(moved) }
                        },
                    )
                }
        ) {
            content()
        }
    }
}
