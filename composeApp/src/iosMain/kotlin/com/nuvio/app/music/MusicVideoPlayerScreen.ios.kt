package com.nuvio.app.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.youtube.iosapp.OneTubePlayerController
import com.nuvio.app.youtube.iosapp.OneTubePlayerState
import com.nuvio.app.youtube.iosapp.OneTubeVideoSurface
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private sealed interface IosMusicVideoResolution {
    data object Loading : IosMusicVideoResolution
    data class Ready(val urls: YtPlaybackUrls) : IosMusicVideoResolution
    data class Failed(val message: String) : IosMusicVideoResolution
}

/**
 * iOS full-screen and minimized music-video player.
 *
 * Resolves a video + audio stream pair through [YtPlayerClient.playbackUrls] on
 * [musicIoDispatcher] and hands it to [OneTubeVideoSurface] (the shared MPV bridge used by the
 * OneTube watch screen). The surface stays mounted across the minimized/expanded switch so
 * playback never restarts while the floating video is resized or dragged; only the overlay
 * changes. Powered by [MusicVideoHost] for the shared floating now-playing pill, with the same
 * queue controls, repeat/shuffle handling, lyrics panel and 3-second auto-hiding controls as the
 * Android screen.
 */
@Composable
internal actual fun MusicVideoPlayerScreen(
    video: Song,
    startPositionMs: Long,
    minimized: Boolean,
    onMinimize: (videoPositionMs: Long) -> Unit,
    onExpand: (videoPositionMs: Long) -> Unit,
    onClose: (videoPositionMs: Long) -> Unit,
    onSkip: (direction: Int) -> Unit,
    onSelectQueue: (index: Int) -> Unit,
    onEnded: () -> Unit,
    pipGestureModifier: Modifier,
    modifier: Modifier,
) {
    val musicState by MusicPlayer.state.collectAsState()
    val lyricsViewModel: MusicLyricsViewModel = viewModel { MusicLyricsViewModel() }
    val lyricsState by lyricsViewModel.state.collectAsState()
    KeepMusicScreenAwake(enabled = true)
    val loadErrorLabel = stringResource(Res.string.music_ui_this_music_video_couldn_t_be_loaded)
    val playbackErrorLabel = stringResource(Res.string.music_ui_this_music_video_couldn_t_be_played)

    val currentOnMinimize = rememberUpdatedState(onMinimize)
    val currentOnExpand = rememberUpdatedState(onExpand)
    val currentOnClose = rememberUpdatedState(onClose)
    val currentOnSkip = rememberUpdatedState(onSkip)
    val currentOnSelectQueue = rememberUpdatedState(onSelectQueue)
    val currentOnEnded = rememberUpdatedState(onEnded)

    var resolveAttempt by remember(video.videoId) { mutableStateOf(0) }
    var resolution by remember(video.videoId) {
        mutableStateOf<IosMusicVideoResolution>(IosMusicVideoResolution.Loading)
    }
    var playerState by remember(video.videoId) {
        mutableStateOf(OneTubePlayerState(isLoading = true))
    }
    var playWhenReady by remember(video.videoId) { mutableStateOf(true) }
    val controller = remember(video.videoId) { OneTubePlayerController() }
    val latestPlayerState = rememberUpdatedState(playerState)

    // Latest playhead to hand back to the host on minimize/expand/close. Starts at the requested
    // start position and only follows the player once it actually reports progress or playback,
    // so leaving while the stream is still opening keeps the requested moment.
    var positionMs by remember(video.videoId) {
        mutableLongStateOf(startPositionMs.coerceAtLeast(0L))
    }
    val latestPositionMs = rememberUpdatedState(positionMs)
    val reportedPosition = playerState.positionMs.coerceAtLeast(0L)
    LaunchedEffect(video.videoId, reportedPosition, playerState.isPlaying) {
        if (reportedPosition > 0L || playerState.isPlaying) {
            positionMs = reportedPosition
        }
    }

    var showQueue by remember(video.videoId) { mutableStateOf(false) }
    var showLyrics by remember(video.videoId) { mutableStateOf(false) }
    var controlsVisible by remember(video.videoId) { mutableStateOf(true) }
    var controlsTick by remember(video.videoId) { mutableStateOf(0) }

    LaunchedEffect(video.videoId, resolveAttempt) {
        resolution = IosMusicVideoResolution.Loading
        val resolved = withContext(musicIoDispatcher) {
            YtPlayerClient.playbackUrls(video.videoId)
        }
        resolution = resolved.fold(
            onSuccess = { IosMusicVideoResolution.Ready(it) },
            onFailure = { failure ->
                IosMusicVideoResolution.Failed(
                    failure.message?.takeIf { it.isNotBlank() } ?: loadErrorLabel,
                )
            },
        )
    }

    val togglePlayback: () -> Unit = {
        val state = latestPlayerState.value
        if (state.isEnded) {
            controller.seek(0L)
            playWhenReady = true
            if (!state.isPlaying) controller.togglePlay()
        } else {
            playWhenReady = !state.isPlaying
            controller.togglePlay()
        }
    }
    val latestTogglePlayback = rememberUpdatedState(togglePlayback)

    val retry: () -> Unit = {
        playWhenReady = true
        playerState = OneTubePlayerState(isLoading = true)
        resolveAttempt += 1
    }

    val resolutionError = (resolution as? IosMusicVideoResolution.Failed)?.message
    val playbackError = playerState.error?.takeIf { it.isNotBlank() }
    val errorMessage = resolutionError ?: playbackError
    val loading = resolution is IosMusicVideoResolution.Loading ||
        (playerState.isLoading && !playerState.isPlaying && errorMessage == null)

    val durationMs = playerState.durationMs.takeIf { it > 0L }
        ?: video.durationMillis().coerceAtLeast(0L)

    LaunchedEffect(
        video.videoId,
        minimized,
        playerState.isPlaying,
        playerState.isLoading,
        playerState.error,
        resolution,
    ) {
        MusicVideoHost.publish(
            MusicVideoHost.State(
                active = true,
                minimized = minimized,
                video = video,
                isPlaying = playerState.isPlaying,
                isLoading = loading,
                positionMs = positionMs,
                durationMs = durationMs,
            ),
        )
    }

    DisposableEffect(controller, minimized, video.videoId) {
        MusicVideoHost.onTogglePlay = { latestTogglePlayback.value() }
        MusicVideoHost.onNext = { currentOnSkip.value(1) }
        MusicVideoHost.onPrevious = { currentOnSkip.value(-1) }
        MusicVideoHost.onOpen = {
            if (minimized) currentOnExpand.value(latestPositionMs.value)
        }
        MusicVideoHost.onClose = { currentOnClose.value(latestPositionMs.value) }
        onDispose { }
    }

    PlatformBackHandler(enabled = !minimized) {
        when {
            showQueue -> showQueue = false
            showLyrics -> showLyrics = false
            else -> currentOnClose.value(latestPositionMs.value)
        }
    }

    // Lyrics are loaded lazily, only once the panel is opened.
    LaunchedEffect(showLyrics, video.videoId) {
        if (showLyrics) lyricsViewModel.load(video)
    }

    LaunchedEffect(minimized) {
        if (!minimized) {
            controlsVisible = true
        } else {
            showQueue = false
            showLyrics = false
        }
    }

    LaunchedEffect(errorMessage) {
        if (errorMessage != null) controlsVisible = true
    }

    // Controls fade away while the video plays; any touch brings them back.
    LaunchedEffect(
        controlsVisible,
        controlsTick,
        playerState.isPlaying,
        playerState.isLoading,
        errorMessage,
        showQueue,
        showLyrics,
        minimized,
    ) {
        if (minimized || !controlsVisible || showQueue || showLyrics || errorMessage != null ||
            !playerState.isPlaying
        ) {
            return@LaunchedEffect
        }
        delay(3_000L)
        controlsVisible = false
    }

    // Counts a play toward listening history once it has played for 30 seconds (or half a short
    // track), matching the Android video player.
    LaunchedEffect(video.videoId) {
        val clock = TimeSource.Monotonic.markNow()
        var lastTickMs = 0L
        var listenedMs = 0L
        var recorded = false
        while (isActive) {
            delay(250L)
            val nowMs = clock.elapsedNow().inWholeMilliseconds
            val delta = (nowMs - lastTickMs).coerceIn(0L, 2_000L)
            lastTickMs = nowMs
            val state = latestPlayerState.value
            if (!state.isPlaying) continue
            listenedMs += delta
            val duration = state.durationMs.takeIf { it > 0L } ?: video.durationMillis()
            val threshold = if (duration > 0L) minOf(30_000L, duration / 2L) else 30_000L
            if (!recorded && listenedMs >= threshold) {
                recorded = true
                MusicListeningStore.record(video)
                MusicPlayer.markListened(video.videoId)
            }
        }
    }

    val rootModifier = if (minimized) {
        modifier.background(Color.Black)
    } else {
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        controlsVisible = true
                        controlsTick++
                    }
                }
            }
    }

    Box(rootModifier) {
        when (val currentResolution = resolution) {
            IosMusicVideoResolution.Loading,
            is IosMusicVideoResolution.Failed -> Unit
            is IosMusicVideoResolution.Ready -> {
                val urls = currentResolution.urls
                Box(Modifier.fillMaxSize()) {
                    // Keep this surface at a stable call site across the minimized/expanded switch
                    // so the MPV bridge and its playback position survive the layout change.
                    OneTubeVideoSurface(
                        videoUrl = urls.videoUrl,
                        audioUrl = urls.audioUrl,
                        headers = urls.headers,
                        startPositionMs = positionMs.coerceAtLeast(0L),
                        playWhenReady = playWhenReady,
                        controller = controller,
                        clientName = urls.clientName,
                        onState = { updated -> playerState = updated },
                        onEnded = {
                            val playback = MusicPlayer.state.value
                            val singleRepeatAll = playback.repeatMode == RepeatMode.ALL &&
                                playback.queue.size <= 1
                            if (playback.repeatMode == RepeatMode.ONE || singleRepeatAll) {
                                controller.seek(0L)
                                playWhenReady = true
                                if (!latestPlayerState.value.isPlaying) controller.togglePlay()
                            } else {
                                currentOnEnded.value()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (!minimized) {
            FullScreenVideoOverlay(
                video = video,
                playerState = playerState,
                errorMessage = errorMessage,
                loading = loading,
                positionMs = positionMs,
                durationMs = durationMs,
                musicState = musicState,
                controlsVisible = controlsVisible,
                showQueue = showQueue,
                showLyrics = showLyrics,
                lyricsState = lyricsState,
                onBack = { currentOnClose.value(latestPositionMs.value) },
                onMinimize = { currentOnMinimize.value(latestPositionMs.value) },
                onTogglePlay = { latestTogglePlayback.value() },
                onSeekTo = { targetMs -> controller.seek(targetMs.coerceAtLeast(0L)) },
                onSkip = { direction -> currentOnSkip.value(direction) },
                onSetShuffle = { enabled -> MusicPlayer.setShuffle(enabled) },
                onCycleRepeat = { MusicPlayer.cycleRepeat() },
                onOpenQueue = {
                    showLyrics = false
                    showQueue = true
                },
                onOpenLyrics = {
                    showQueue = false
                    showLyrics = !showLyrics
                },
                onCloseQueue = { showQueue = false },
                onCloseLyrics = { showLyrics = false },
                onRetry = retry,
                onSelectQueue = { index ->
                    currentOnSelectQueue.value(index)
                    showQueue = false
                },
            )
        }

        if (minimized) {
            MiniVideoOverlay(
                video = video,
                loading = loading,
                errorMessage = errorMessage,
                errorLabel = playbackErrorLabel,
                isPlaying = playerState.isPlaying,
                onTogglePlay = { latestTogglePlayback.value() },
                onExpand = { currentOnExpand.value(latestPositionMs.value) },
                onClose = { currentOnClose.value(latestPositionMs.value) },
                pipGestureModifier = pipGestureModifier,
            )
        }
    }
}

@Composable
private fun BoxScope.FullScreenVideoOverlay(
    video: Song,
    playerState: OneTubePlayerState,
    errorMessage: String?,
    loading: Boolean,
    positionMs: Long,
    durationMs: Long,
    musicState: MusicPlaybackState,
    controlsVisible: Boolean,
    showQueue: Boolean,
    showLyrics: Boolean,
    lyricsState: MusicLyricsViewModel.State,
    onBack: () -> Unit,
    onMinimize: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkip: (Int) -> Unit,
    onSetShuffle: (Boolean) -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onCloseQueue: () -> Unit,
    onCloseLyrics: () -> Unit,
    onRetry: () -> Unit,
    onSelectQueue: (Int) -> Unit,
) {
    val controlsBottomClearance = maxOf(LocalNuvioBottomNavigationOverlayPadding.current, 56.dp) + 12.dp

    Box(
        Modifier
            .fillMaxWidth()
            .height(170.dp)
            .align(Alignment.TopCenter)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                ),
            ),
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(210.dp)
            .align(Alignment.BottomCenter)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f)),
                ),
            ),
    )

    AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            VideoCircleButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                label = stringResource(Res.string.music_ui_back_to_now_playing),
                onClick = onBack,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.music_video_label),
                    color = MusicPalette.accentTeal,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = video.title,
                    color = Color.White,
                    fontFamily = MusicDisplay,
                    fontSize = 28.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = video.artist,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            VideoCircleButton(
                icon = Icons.Default.PictureInPictureAlt,
                label = stringResource(Res.string.music_video_minimize),
                onClick = onMinimize,
            )
        }
    }

    if (loading && errorMessage == null) {
        CircularProgressIndicator(
            color = MusicPalette.accent,
            strokeWidth = 3.dp,
            modifier = Modifier.align(Alignment.Center).size(42.dp),
        )
    }

    if (errorMessage != null) {
        VideoErrorPanel(
            message = errorMessage,
            onRetry = onRetry,
            onBack = onBack,
            modifier = Modifier.align(Alignment.Center),
        )
    }

    AnimatedVisibility(
        visible = controlsVisible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = controlsBottomClearance),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 600.dp
            val horizontalPadding = if (compact) 18.dp else 56.dp
            val buttonSize = if (compact) 46.dp else 50.dp
            val buttonGap = if (compact) 8.dp else 14.dp
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = horizontalPadding,
                        vertical = if (compact) 14.dp else 30.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val duration = durationMs.coerceAtLeast(1L)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatMusicTime(positionMs),
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.sp,
                    )
                    Text(
                        text = formatMusicTime(durationMs),
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.18f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((positionMs.toFloat() / duration).coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(MusicPalette.accent),
                    )
                }
                Spacer(Modifier.height(if (compact) 12.dp else 16.dp))

                val transportControls: @Composable () -> Unit = {
                    VideoCircleButton(
                        icon = Icons.Default.SkipPrevious,
                        label = stringResource(Res.string.music_ui_previous_track),
                        size = buttonSize,
                        onClick = { onSkip(-1) },
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Replay10,
                        label = stringResource(Res.string.music_ui_back_10_seconds),
                        size = buttonSize,
                        onClick = { onSeekTo((positionMs - 10_000L).coerceAtLeast(0L)) },
                    )
                    VideoCircleButton(
                        icon = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        label = if (playerState.isPlaying) {
                            stringResource(Res.string.compose_action_pause)
                        } else {
                            stringResource(Res.string.action_play)
                        },
                        size = buttonSize,
                        onClick = onTogglePlay,
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Forward10,
                        label = stringResource(Res.string.music_ui_forward_10_seconds),
                        size = buttonSize,
                        onClick = {
                            val max = durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                            onSeekTo((positionMs + 10_000L).coerceAtMost(max))
                        },
                    )
                    VideoCircleButton(
                        icon = Icons.Default.SkipNext,
                        label = stringResource(Res.string.music_ui_next_track),
                        size = buttonSize,
                        onClick = { onSkip(1) },
                    )
                }

                val modeControls: @Composable () -> Unit = {
                    VideoCircleButton(
                        icon = Icons.Default.Shuffle,
                        label = if (musicState.shuffle) {
                            stringResource(Res.string.music_ui_shuffle_on)
                        } else {
                            stringResource(Res.string.music_ui_shuffle)
                        },
                        size = buttonSize,
                        active = musicState.shuffle,
                        onClick = { onSetShuffle(!musicState.shuffle) },
                    )
                    VideoCircleButton(
                        icon = if (musicState.repeatMode == RepeatMode.ONE) {
                            Icons.Default.RepeatOne
                        } else {
                            Icons.Default.Repeat
                        },
                        label = when (musicState.repeatMode) {
                            RepeatMode.OFF -> stringResource(Res.string.music_ui_repeat)
                            RepeatMode.ALL -> stringResource(Res.string.music_ui_repeat_all)
                            RepeatMode.ONE -> stringResource(Res.string.music_ui_repeat_one)
                        },
                        size = buttonSize,
                        active = musicState.repeatMode != RepeatMode.OFF,
                        onClick = onCycleRepeat,
                    )
                    if (musicState.queue.isNotEmpty()) {
                        VideoCircleButton(
                            icon = Icons.Default.QueueMusic,
                            label = stringResource(Res.string.music_ui_up_next),
                            size = buttonSize,
                            onClick = onOpenQueue,
                        )
                    }
                    VideoCircleButton(
                        icon = Icons.Default.Lyrics,
                        label = stringResource(Res.string.music_ui_lyrics),
                        size = buttonSize,
                        active = showLyrics,
                        onClick = onOpenLyrics,
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Headphones,
                        label = stringResource(Res.string.music_ui_switch_to_audio),
                        size = buttonSize,
                        onClick = onBack,
                    )
                }

                if (compact) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(buttonGap),
                    ) {
                        transportControls()
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(buttonGap),
                    ) {
                        modeControls()
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(buttonGap),
                    ) {
                        transportControls()
                        modeControls()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(Res.string.music_ui_back_resumes_the_song),
                    color = Color.White.copy(alpha = 0.34f),
                    fontSize = 10.sp,
                )
            }
        }
    }

    if (showQueue) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(MusicPalette.background),
        ) {
            val overlayHorizontal = if (maxWidth < 600.dp) 20.dp else 56.dp
            val overlayVertical = if (maxWidth < 600.dp) 20.dp else 36.dp
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = overlayHorizontal, vertical = overlayVertical),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.music_ui_up_next),
                        color = Color.White,
                        fontFamily = MusicDisplay,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    VideoTextButton(
                        label = stringResource(Res.string.music_ui_close),
                        onClick = onCloseQueue,
                    )
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(
                        items = musicState.queue,
                        key = { index, song -> "${song.videoId}#$index" },
                    ) { index, song ->
                        VideoQueueRow(
                            index = index,
                            title = song.title,
                            durationText = song.durationText,
                            current = index == musicState.index,
                            onClick = { onSelectQueue(index) },
                        )
                    }
                }
            }
        }
    }

    if (showLyrics) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(MusicPalette.background),
        ) {
            val overlayHorizontal = if (maxWidth < 600.dp) 20.dp else 56.dp
            val overlayVertical = if (maxWidth < 600.dp) 20.dp else 36.dp
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = overlayHorizontal, vertical = overlayVertical),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.music_ui_lyrics),
                        color = Color.White,
                        fontFamily = MusicDisplay,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    VideoTextButton(
                        label = stringResource(Res.string.music_ui_close),
                        onClick = onCloseLyrics,
                    )
                }
                Spacer(Modifier.height(12.dp))
                LyricsPanel(
                    state = lyricsState,
                    positionMs = positionMs,
                    expanded = true,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun BoxScope.MiniVideoOverlay(
    video: Song,
    loading: Boolean,
    errorMessage: String?,
    errorLabel: String,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    pipGestureModifier: Modifier,
) {
    Box(Modifier.matchParentSize().then(pipGestureModifier))
    Row(
        Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.76f), Color.Transparent)),
            )
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = video.title,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = video.artist,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (loading && errorMessage == null) {
        CircularProgressIndicator(
            color = MusicPalette.accent,
            strokeWidth = 2.dp,
            modifier = Modifier.align(Alignment.Center).size(22.dp),
        )
    }
    if (errorMessage != null) {
        Text(
            text = errorLabel,
            color = Color.White,
            fontSize = 10.sp,
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
    Row(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))),
            )
            .padding(bottom = 8.dp, top = 5.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniVideoButton(
            icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            label = if (isPlaying) {
                stringResource(Res.string.compose_action_pause)
            } else {
                stringResource(Res.string.action_play)
            },
            onClick = onTogglePlay,
        )
        Spacer(Modifier.width(6.dp))
        MiniVideoButton(
            icon = Icons.Default.Fullscreen,
            label = stringResource(Res.string.action_expand),
            onClick = onExpand,
        )
        Spacer(Modifier.width(6.dp))
        MiniVideoButton(
            icon = Icons.Default.Close,
            label = stringResource(Res.string.music_ui_close),
            onClick = onClose,
        )
    }
    Text(
        text = "◢",
        color = Color.White.copy(alpha = 0.58f),
        fontSize = 12.sp,
        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
    )
}

@Composable
private fun VideoErrorPanel(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
            .padding(horizontal = 36.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.music_ui_video_unavailable),
            color = Color.White,
            fontFamily = MusicDisplay,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            color = Color.White.copy(alpha = 0.62f),
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(18.dp))
        LibraryActionButton(
            icon = Icons.Default.Refresh,
            label = "Retry",
            onClick = onRetry,
        )
        Spacer(Modifier.height(10.dp))
        LibraryActionButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            label = stringResource(Res.string.music_ui_back_to_song),
            onClick = onBack,
        )
    }
}

@Composable
private fun MiniVideoButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.4f))
            .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun VideoCircleButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 50.dp,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(
                if (active) {
                    MusicPalette.accent.copy(alpha = 0.24f)
                } else {
                    Color.White.copy(alpha = 0.14f)
                },
            )
            .border(
                2.dp,
                if (active) {
                    MusicPalette.accent.copy(alpha = 0.75f)
                } else {
                    Color.White.copy(alpha = 0.22f)
                },
                CircleShape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) MusicPalette.accent else Color.White,
            modifier = Modifier.size(if (size < 48.dp) 21.dp else 23.dp),
        )
    }
}

@Composable
private fun VideoTextButton(
    label: String,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = Color.White.copy(alpha = 0.78f),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .border(
                1.dp,
                Color.White.copy(alpha = 0.18f),
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun VideoQueueRow(
    index: Int,
    title: String,
    durationText: String?,
    current: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (current) MusicPalette.accent.copy(alpha = 0.18f) else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${index + 1}",
            color = Color.White.copy(alpha = 0.4f),
            fontSize = 11.sp,
            modifier = Modifier.width(30.dp),
        )
        Text(
            text = title,
            color = if (current) MusicPalette.accent else Color.White,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        durationText?.let {
            Spacer(Modifier.width(10.dp))
            Text(
                text = it,
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 11.sp,
            )
        }
    }
}
