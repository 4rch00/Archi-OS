package com.nuvio.tv.music

import android.graphics.Color as AndroidColor
import android.content.Context
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.delay

/**
 * The music video of the song that is playing, full screen or in the corner. The song keeps its own sound and never
 * stops: this only lays the video's picture over it ([MusicVideoSession]), so opening and closing it makes no gap.
 * The buttons work the song. [video] is null while the next song's video is still being looked up; the cover is
 * shown until there is a picture.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun MusicVideoPlayerScreen(
    video: Song?,
    minimized: Boolean = false,
    onMinimize: () -> Unit = {},
    onExpand: () -> Unit = {},
    onMiniFocusExit: () -> Unit = {},
    miniFocusRequester: FocusRequester? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val musicState by MusicPlayer.stableState.collectAsState()
    val shown = musicState.song ?: video
    val isPlaying = musicState.isPlaying
    val durationMs = musicState.durationMs
    var showQueue by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }
    val queueFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val minimizeFocus = remember { FocusRequester() }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableIntStateOf(0) }
    val showControls = {
        controlsVisible = true
        controlsTick++
    }
    val keepPlayingOnBack by MusicSettings.npVideoKeepOnBack.collectAsState()

    LaunchedEffect(controlsTick, controlsVisible, isPlaying, showQueue, minimized) {
        if (minimized || showQueue) return@LaunchedEffect
        if (!controlsVisible || !isPlaying) return@LaunchedEffect
        delay(3_000L)
        controlsVisible = false
    }

    BackHandler(enabled = !minimized && !showQueue) {
        if (keepPlayingOnBack) onMinimize() else onClose()
    }
    BackHandler(enabled = !minimized && showQueue) { showQueue = false }

    val session = remember(video?.videoId) { video?.let { MusicVideoSession(context, it.videoId) } }
    DisposableEffect(session) { onDispose { session?.release() } }
    LaunchedEffect(session, session?.attempt) {
        session?.start()
        session?.keepSharp()
    }

    // The picture rests while the app is out of sight, whatever the music does.
    var inView by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) inView = true
            if (event == Lifecycle.Event.ON_STOP) inView = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(session) {
        while (true) {
            session?.sync(MusicPlayer.isPlayingNow, inView)
            delay(VideoSyncTickMs)
        }
    }

    val picture = session?.player?.takeIf { !session.failed }
    val failed = session?.failed == true
    val pictureShown = picture != null && session?.hasFrame == true
    val pictureAlpha by animateFloatAsState(if (pictureShown) 1f else 0f, tween(600), label = "musicVideoFade")
    val seekBy: (Long) -> Unit = { by ->
        val target = (MusicPlayer.livePositionMs() + by).coerceAtLeast(0L)
        val to = if (durationMs > 0L) target.coerceAtMost(durationMs) else target
        MusicPlayer.seekTo(to)
    }

    LaunchedEffect(controlsVisible, showQueue, minimized) {
        if (minimized || showQueue) return@LaunchedEffect
        if (controlsVisible) {
            // A couple of frames: the controls are only attached once the enter animation
            // starts. Retrying also avoids leaving the remote on the bare surface.
            repeat(4) {
                withFrameNanos { }
                if (runCatching { playFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        } else {
            // The buttons leave the composition while hidden, taking the focus with them.
            // Hand it to the full-screen surface so the next key can bring the controls back.
            withFrameNanos { }
            runCatching { rootFocus.requestFocus() }
        }
    }

    if (minimized) {
        MiniVideoPlayerSurface(
            modifier = modifier,
            player = picture,
            pictureAlpha = pictureAlpha,
            artworkUrl = shown?.thumbnailUrl,
            title = shown?.title.orEmpty(),
            artist = shown?.artist.orEmpty().withoutChannelHandles(),
            loading = !pictureShown && !failed,
            isPlaying = isPlaying,
            focusRequester = miniFocusRequester,
            onExitFocus = onMiniFocusExit,
            onTogglePlay = { MusicPlayer.toggle() },
            onExpand = onExpand,
            onClose = onClose
        )
    } else {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                // Back belongs to the BackHandler: it leaves the video and resumes the song,
                // even while the controls are hidden. The queue overlay owns its own keys.
                if (event.key == Key.Back) return@onPreviewKeyEvent false
                if (showQueue) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && !controlsVisible) {
                    // First press only wakes the controls; consuming it stops the same press
                    // from also toggling play on the focused button behind the overlay.
                    showControls()
                    true
                } else {
                    if (event.type == KeyEventType.KeyDown) showControls()
                    false
                }
            }
    ) {
        picture?.let { exo ->
            // Straight to the screen, at the screen's own resolution, instead of through the page. It can not fade
            // itself; the cover in front of it does.
            AndroidView(
                factory = { ctx -> musicVideoPlayerView(ctx, exo, R.layout.view_music_video_full) },
                update = { it.player = exo },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (pictureAlpha < 1f) {
            // The cover holds the screen until the picture is there; the song is already playing.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 1f - pictureAlpha }
                    .background(Color.Black)
            ) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 60.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MusicArtwork(url = shown?.thumbnailUrl, modifier = Modifier.size(220.dp), cornerRadius = 16.dp)
                    Spacer(Modifier.height(16.dp))
                    if (failed) {
                        Text(
                            text = stringResource(R.string.music_video_load_failed),
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 13.sp
                        )
                    } else {
                        CircularProgressIndicator(
                            color = MusicPalette.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        val lyricsOnVideo by MusicSettings.npVideoLyrics.collectAsState()
        val sungSong = musicState.song
        if (lyricsOnVideo && pictureShown && sungSong != null) {
            LiveVideoLyrics(
                song = sungSong,
                controlsVisible = controlsVisible,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                        )
                    )
            )
        }
        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))
                        )
                    )
            )
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
            VideoCircleButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                label = stringResource(R.string.music_video_back_now_playing),
                modifier = Modifier
                    .focusRequester(backFocus)
                    .focusProperties {
                        left = minimizeFocus
                        right = minimizeFocus
                        // Over the Music page's own top bar; Up must not fall through to its tabs.
                        up = FocusRequester.Cancel
                    },
                onClick = onClose
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.music_video_label),
                    color = MusicPalette.accentTeal,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = shown?.title.orEmpty(),
                    color = Color.White,
                    fontFamily = MusicDisplay,
                    fontSize = 28.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = shown?.artist.orEmpty().withoutChannelHandles(),
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            VideoCircleButton(
                icon = Icons.Default.PictureInPictureAlt,
                label = stringResource(R.string.music_video_minimize),
                modifier = Modifier
                    .focusRequester(minimizeFocus)
                    .focusProperties {
                        left = backFocus
                        right = backFocus
                        // Over the Music page's own top bar; Up must not fall through to its tabs.
                        up = FocusRequester.Cancel
                    },
                onClick = onMinimize
            )
        }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it / 3 } + fadeIn(),
            exit = slideOutVertically { it / 3 } + fadeOut()
        ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 56.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MusicSeekRow(
                durationMs = durationMs,
                barModifier = Modifier.focusProperties { down = playFocus }
            )
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: jump back and forward ten seconds.
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VideoCircleButton(
                        icon = Icons.Default.Replay10,
                        label = stringResource(R.string.music_video_back_10),
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = { seekBy(-10_000L) }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Forward10,
                        label = stringResource(R.string.music_video_forward_10),
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = { seekBy(10_000L) }
                    )
                }
                // Centre: shuffle, previous, play, next, repeat.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VideoCircleButton(
                        icon = Icons.Default.Shuffle,
                        label = if (musicState.shuffle) stringResource(R.string.music_p2_shuffle_on)
                        else stringResource(R.string.music_p2_shuffle),
                        active = musicState.shuffle,
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = { MusicPlayer.setShuffle(!musicState.shuffle) }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.SkipPrevious,
                        label = stringResource(R.string.music_video_previous_track),
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = { MusicPlayer.previous() }
                    )
                    VideoCircleButton(
                        icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        label = if (isPlaying) stringResource(R.string.music_p2_pause) else stringResource(R.string.music_action_play),
                        modifier = Modifier
                            .focusRequester(playFocus)
                            .focusProperties { down = FocusRequester.Cancel },
                        size = 58.dp,
                        iconSize = 28.dp,
                        onClick = { MusicPlayer.toggle() }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.SkipNext,
                        label = stringResource(R.string.music_video_next_track),
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = { MusicPlayer.next() }
                    )
                    VideoCircleButton(
                        icon = if (musicState.repeatMode == RepeatMode.ONE) {
                            Icons.Default.RepeatOne
                        } else {
                            Icons.Default.Repeat
                        },
                        label = when (musicState.repeatMode) {
                            RepeatMode.OFF -> stringResource(R.string.music_p2_repeat)
                            RepeatMode.ALL -> stringResource(R.string.music_p2_repeat_all)
                            RepeatMode.ONE -> stringResource(R.string.music_p2_repeat_one)
                        },
                        active = musicState.repeatMode != RepeatMode.OFF,
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = { MusicPlayer.cycleRepeat() }
                    )
                }
                // Right: the queue, and back to the audio.
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (musicState.queue.isNotEmpty()) {
                        VideoCircleButton(
                            icon = Icons.Default.QueueMusic,
                            label = stringResource(R.string.music_p2_up_next),
                            modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                            onClick = { showQueue = true }
                        )
                    }
                    VideoCircleButton(
                        icon = Icons.Default.Headphones,
                        label = stringResource(R.string.music_video_switch_audio),
                        modifier = Modifier.focusProperties { down = FocusRequester.Cancel },
                        onClick = onClose
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(if (keepPlayingOnBack) R.string.music_video_back_minimizes else R.string.music_video_back_resumes),
                color = Color.White.copy(alpha = 0.34f),
                fontSize = 10.sp
            )
        }
        }

        if (showQueue) {
            LaunchedEffect(Unit) { runCatching { queueFocus.requestFocus() } }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.9f))
                    .padding(horizontal = 56.dp, vertical = 36.dp)
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.music_p2_up_next),
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        var closeFocused by remember { mutableStateOf(false) }
                        Text(
                            text = stringResource(R.string.music_p2_close),
                            color = if (closeFocused) Color(0xFF0D0D0D) else Color.White.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (closeFocused) Color.White else Color.White.copy(alpha = 0.10f))
                                .onFocusChanged { closeFocused = it.isFocused }
                                .clickable { showQueue = false }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    // Start on the song that is playing, with a little of the queue above it.
                    val queueState = androidx.compose.foundation.lazy.rememberLazyListState(
                        initialFirstVisibleItemIndex = (musicState.index - 2).coerceAtLeast(0)
                    )
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = queueState,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(musicState.queue) { index, song ->
                            VideoQueueRow(
                                index = index,
                                song = song,
                                current = index == musicState.index,
                                modifier = if (index == musicState.index.coerceIn(0, musicState.queue.lastIndex.coerceAtLeast(0))) {
                                    Modifier.focusRequester(queueFocus)
                                } else {
                                    Modifier
                                },
                                onClick = {
                                    MusicPlayer.jumpTo(index)
                                    showQueue = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

private fun musicVideoPlayerView(context: Context, player: ExoPlayer, layout: Int = R.layout.view_music_video_player): PlayerView =
    (LayoutInflater.from(context).inflate(layout, null) as PlayerView).apply {
        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
        // the last picture stays while a sharper one takes over
        setKeepContentOnPlayerReset(true)
        this.player = player
    }

/** The lyrics at the song's place, read here so the rest of the page is left alone. */
@Composable
private fun LiveVideoLyrics(song: Song, controlsVisible: Boolean, modifier: Modifier) =
    VideoLyricsOverlay(song, rememberSongPlaceMs(), controlsVisible, modifier)

@Composable
private fun MiniVideoPlayerSurface(
    modifier: Modifier,
    player: ExoPlayer?,
    pictureAlpha: Float,
    artworkUrl: String?,
    title: String,
    artist: String,
    loading: Boolean,
    isPlaying: Boolean,
    focusRequester: FocusRequester?,
    onExitFocus: () -> Unit,
    onTogglePlay: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit
) {
    val expandFocus = focusRequester ?: remember { FocusRequester() }
    var miniHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(4) {
            withFrameNanos { }
            if (runCatching { expandFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    BackHandler(enabled = miniHasFocus) { onExitFocus() }
    Box(
        modifier
            .background(Color.Black)
            .onFocusChanged { miniHasFocus = it.hasFocus }
    ) {
        if (pictureAlpha < 1f) {
            MusicArtwork(
                url = artworkUrl,
                modifier = Modifier.align(Alignment.Center).size(104.dp).graphicsLayer { alpha = 1f - pictureAlpha },
                cornerRadius = 8.dp
            )
        }
        player?.let { exo ->
            AndroidView(
                factory = { ctx -> musicVideoPlayerView(ctx, exo) },
                update = { it.player = exo },
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = pictureAlpha }
            )
        }

        Column(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                    )
                )
                .padding(horizontal = 9.dp, vertical = 6.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = artist,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (loading) {
            CircularProgressIndicator(
                color = MusicPalette.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.align(Alignment.Center).size(22.dp)
            )
        }

        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                    )
                )
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MiniVideoButton(
                icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                label = if (isPlaying) stringResource(R.string.music_p2_pause)
                else stringResource(R.string.music_action_play),
                onClick = onTogglePlay
            )
            Spacer(Modifier.width(6.dp))
            MiniVideoButton(
                icon = Icons.Default.Fullscreen,
                label = stringResource(R.string.music_video_expand),
                modifier = Modifier.focusRequester(expandFocus),
                onClick = onExpand
            )
            Spacer(Modifier.width(6.dp))
            MiniVideoButton(
                icon = Icons.Default.Close,
                label = stringResource(R.string.music_video_close),
                onClick = onClose
            )
        }
    }
}

@Composable
private fun MiniVideoButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(34.dp)
            .stageRaised(focused, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (focused) MusicPalette.background else Color.White,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun VideoCircleButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .stageRaised(focused, CircleShape, tint = if (active) MusicPalette.accent else null)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused -> MusicPalette.background
                active -> MusicPalette.accent
                else -> Color.White
            },
            modifier = Modifier.size(iconSize)
        )
    }
}

/** One line of the Up next list over the video. White with dark text while it has focus. */
@Composable
private fun VideoQueueRow(
    index: Int,
    song: Song,
    current: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val ink = when {
        focused -> Color(0xFF0D0D0D)
        current -> MusicPalette.accent
        else -> Color.White
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused -> Color.White
                    current -> MusicPalette.accent.copy(alpha = 0.18f)
                    else -> Color.Transparent
                }
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${index + 1}",
            color = if (focused) Color(0xFF0D0D0D).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.4f),
            fontSize = 11.sp,
            modifier = Modifier.width(28.dp)
        )
        Text(
            text = song.title,
            color = ink,
            fontSize = 13.sp,
            fontWeight = if (focused || current) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        song.durationText?.let {
            Spacer(Modifier.width(10.dp))
            Text(
                text = it,
                color = if (focused) Color(0xFF0D0D0D).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.45f),
                fontSize = 11.sp
            )
        }
    }
}
