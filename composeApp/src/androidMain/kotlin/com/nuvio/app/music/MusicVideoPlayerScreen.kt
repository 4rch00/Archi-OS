package com.nuvio.app.music

import androidx.compose.material.icons.filled.Speed
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.features.player.PlayerSpeedPopup
import android.graphics.Color as AndroidColor
import android.content.Context
import android.os.SystemClock
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import com.nuvio.app.music.engine.data.model.durationMillis
import androidx.media3.ui.PlayerView
import com.nuvio.app.R
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.nuvio.app.features.player.formatPlaybackSpeedLabel
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

import org.jetbrains.compose.resources.getString
/**
 * The full-screen YouTube music video for the current song. Music playback is paused before this
 * opens; the video brings its own audio. Leaving the screen releases the video player and returns
 * to Now Playing at the matching moment in the song.
 *
 * The control row matches the TV version: previous/next, seek, play/pause, shuffle, repeat,
 * Up next and switch-to-audio. Lyrics open over the video without interrupting it.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun MusicVideoPlayerScreen(
    video: Song,
    startPositionMs: Long,
    minimized: Boolean = false,
    onMinimize: (videoPositionMs: Long) -> Unit = {},
    onExpand: (videoPositionMs: Long) -> Unit = {},
    onClose: (videoPositionMs: Long) -> Unit,
    onSkip: (direction: Int) -> Unit = {},
    onSelectQueue: (index: Int) -> Unit = {},
    onEnded: () -> Unit = {},
    pipGestureModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val musicState by MusicPlayer.state.collectAsState()
    val lyricsViewModel: MusicLyricsViewModel = viewModel { MusicLyricsViewModel() }
    val lyricsState by lyricsViewModel.state.collectAsState()
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    val playbackSpeed by MusicSettings.playbackSpeed.collectAsState()
    var speedPickerVisible by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val videoErrorLabel = stringResource(Res.string.music_ui_this_music_video_couldn_t_be_played)
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(startPositionMs.coerceAtLeast(0L)) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var ended by remember(video.videoId) { mutableStateOf(false) }
    var advanceHandled by remember(video.videoId) { mutableStateOf(false) }
    var listenedMs by remember(video.videoId) { mutableLongStateOf(0L) }
    var lastListenTickMs by remember(video.videoId) { mutableLongStateOf(0L) }
    var listenRecorded by remember(video.videoId) { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableStateOf(0) }
    val playFocus = remember { FocusRequester() }
    val controlsBottomClearance = maxOf(LocalNuvioBottomNavigationOverlayPadding.current, 56.dp) + 12.dp

    LaunchedEffect(video.videoId, minimized, isPlaying, loading) {
        MusicVideoHost.publish(
            MusicVideoHost.State(
                active = true,
                minimized = minimized,
                video = video,
                isPlaying = isPlaying,
                isLoading = loading,
                positionMs = positionMs,
                durationMs = durationMs,
            )
        )
    }

    DisposableEffect(player, minimized) {
        MusicVideoHost.onTogglePlay = {
            player?.let {
                when {
                    it.playbackState == Player.STATE_ENDED -> {
                        it.seekTo(0L)
                        it.play()
                    }
                    it.isPlaying -> it.pause()
                    else -> it.play()
                }
            }
        }
        MusicVideoHost.onNext = { onSkip(1) }
        MusicVideoHost.onPrevious = { onSkip(-1) }
        MusicVideoHost.onOpen = {
            if (minimized) onExpand(player?.currentPosition ?: positionMs)
        }
        MusicVideoHost.onClose = {
            onClose(player?.currentPosition ?: positionMs)
        }
        onDispose { }
    }

    BackHandler(enabled = !minimized) {
        when {
            showQueue -> showQueue = false
            showLyrics -> showLyrics = false
            else -> onClose(positionMs)
        }
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            player?.release()
            player = null
        }
    }

    LaunchedEffect(video.videoId) {
        // A video has its own ExoPlayer, separate from MusicPlayer's audio-only player. Keep the
        // existing media-playback foreground service alive while this player is in the background.
        MusicPlaybackService.start(context)
        // A new queue item replaces the video player; release the old one before starting.
        player?.release()
        player = null
        ended = false
        isPlaying = false
        loading = true
        error = null
        val stream = withContext(Dispatchers.IO) {
            runCatching { MusicStreamResolver.resolve(video.videoId) }.getOrNull()
        }
        if (stream == null) {
            error = getString(Res.string.music_ui_this_music_video_couldn_t_be_loaded)
            loading = false
            return@LaunchedEffect
        }
        val selector = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(1920, 1080)
                    .setMaxVideoBitrate(8_000_000)
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            )
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers)
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
            )
        val exo = ExoPlayer.Builder(context)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true
                )
                setHandleAudioBecomingNoisy(true)
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        ended = state == Player.STATE_ENDED
                        if (state == Player.STATE_BUFFERING) loading = true
                        if (state == Player.STATE_READY) {
                            durationMs = duration.coerceAtLeast(0L)
                            loading = false
                        }
                    }

                    override fun onPlayerError(e: PlaybackException) {
                        error = e.message ?: videoErrorLabel
                        loading = false
                    }
                })
            }
        player = exo
        exo.playbackParameters = PlaybackParameters(MusicSettings.playbackSpeed.value)
        exo.setMediaItem(MediaItem.fromUri(stream.url))
        exo.prepare()
        if (startPositionMs > 0L) exo.seekTo(startPositionMs)
        exo.playWhenReady = true
    }

    LaunchedEffect(player, playbackSpeed) {
        player?.playbackParameters = PlaybackParameters(playbackSpeed)
    }

    LaunchedEffect(player) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            player?.let {
                positionMs = it.currentPosition.coerceAtLeast(0L)
                durationMs = it.duration.coerceAtLeast(0L)
                isPlaying = it.isPlaying
                if (it.isPlaying) {
                    if (lastListenTickMs > 0L) {
                        listenedMs += (now - lastListenTickMs).coerceIn(0L, 2_000L)
                    }
                    lastListenTickMs = now
                    val duration = it.duration.takeIf { value -> value > 0L } ?: video.durationMillis()
                    val threshold = if (duration > 0L) minOf(30_000L, duration / 2) else 30_000L
                    if (!listenRecorded && listenedMs >= threshold) {
                        listenRecorded = true
                        MusicListeningStore.record(video)
                        MusicPlayer.markListened(video.videoId)
                    }
                } else {
                    lastListenTickMs = 0L
                }
            }
            delay(250L)
        }
    }

    // A music video that reaches its end follows the queue, like audio playback does.
    // Repeat one replays the same video; everything else asks MusicScreen for the next item.
    LaunchedEffect(ended) {
        if (!ended) {
            advanceHandled = false
            return@LaunchedEffect
        }
        if (advanceHandled) return@LaunchedEffect
        advanceHandled = true
        val musicState = MusicPlayer.state.value
        val singleRepeatAll = musicState.repeatMode == RepeatMode.ALL && musicState.queue.size <= 1
        if (musicState.repeatMode == RepeatMode.ONE || singleRepeatAll) {
            player?.seekTo(0L)
            player?.play()
        } else {
            onEnded()
        }
    }

    // The lyrics are loaded lazily, only once the panel is opened.
    LaunchedEffect(showLyrics, video.videoId) {
        if (showLyrics) lyricsViewModel.load(video)
    }

    LaunchedEffect(Unit) {
        if (minimized) return@LaunchedEffect
        withFrameNanos { }
        runCatching { playFocus.requestFocus() }
    }

    // Controls fade away while the video plays; any touch brings them back.
    LaunchedEffect(controlsVisible, controlsTick, isPlaying, loading, error, showQueue, showLyrics, minimized, speedPickerVisible) {
        if (speedPickerVisible || minimized || !controlsVisible || showQueue || showLyrics || loading || error != null ||
            !isPlaying
        ) {
            return@LaunchedEffect
        }
        delay(3_000L)
        controlsVisible = false
    }

    LaunchedEffect(minimized) {
        if (!minimized) controlsVisible = true
    }

    if (minimized) {
        MiniVideoPlayerSurface(
            modifier = modifier,
            player = player,
            title = video.title,
            artist = video.artist,
            loading = loading,
            error = error,
            isPlaying = isPlaying,
            onTogglePlay = {
                player?.let {
                    when {
                        it.playbackState == Player.STATE_ENDED -> {
                            it.seekTo(0L)
                            it.play()
                        }
                        it.isPlaying -> it.pause()
                        else -> it.play()
                    }
                }
            },
            onExpand = { onExpand(positionMs) },
            onClose = { onClose(positionMs) },
            pipGestureModifier = pipGestureModifier,
        )
        return
    }

    Box(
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
    ) {
        player?.let { exo ->
            AndroidView(
                factory = { ctx -> musicVideoPlayerView(ctx, exo) },
                update = { it.player = exo },
                modifier = Modifier.fillMaxSize()
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                    )
                )
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(210.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))
                    )
                )
        )

        AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            VideoCircleButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                label = stringResource(Res.string.music_ui_back_to_now_playing),
                onClick = { onClose(positionMs) }
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.music_video_label),
                    color = MusicPalette.accentTeal,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Bold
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
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = video.artist,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                VideoCircleButton(
                    icon = Icons.Default.Speed,
                    label = "${stringResource(Res.string.compose_player_speed)} ${formatPlaybackSpeedLabel(playbackSpeed)}",
                    onClick = { speedPickerVisible = true }
                )
                PlayerSpeedPopup(
                    visible = speedPickerVisible,
                    currentSpeed = playbackSpeed,
                    onSpeedSelected = MusicPlayer::setPlaybackSpeed,
                    onDismiss = { speedPickerVisible = false },
                    range = PlaybackSpeedRange.Music
                )
            }
            VideoCircleButton(
                icon = Icons.Default.PictureInPictureAlt,
                label = stringResource(Res.string.music_video_minimize),
                onClick = { onMinimize(positionMs) }
            )
        }
        }

        if (loading) {
            CircularProgressIndicator(
                color = MusicPalette.accent,
                strokeWidth = 3.dp,
                modifier = Modifier.align(Alignment.Center).size(42.dp)
            )
        }

        error?.let { message ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 36.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = stringResource(Res.string.music_ui_video_unavailable),
                    color = Color.White,
                    fontFamily = MusicDisplay,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message,
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(18.dp))
                LibraryActionButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = stringResource(Res.string.music_ui_back_to_song),
                    onClick = { onClose(positionMs) }
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = controlsBottomClearance)
        ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
        ) {
            val compact = maxWidth < 600.dp
            val horizontalPadding = if (compact) 18.dp else 56.dp
            val buttonSize = if (compact) 46.dp else 50.dp
            val buttonGap = if (compact) 8.dp else 14.dp
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = horizontalPadding,
                        vertical = if (compact) 14.dp else 30.dp
                    ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val duration = durationMs.coerceAtLeast(1L)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatMusicTime(positionMs),
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.sp
                    )
                    Text(
                        text = formatMusicTime(durationMs),
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((positionMs.toFloat() / duration).coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(MusicPalette.accent)
                    )
                }
                Spacer(Modifier.height(if (compact) 12.dp else 16.dp))

                val transportControls: @Composable () -> Unit = {
                    VideoCircleButton(
                        icon = Icons.Default.SkipPrevious,
                        label = stringResource(Res.string.music_ui_previous_track),
                        size = buttonSize,
                        onClick = { onSkip(-1) }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Replay10,
                        label = stringResource(Res.string.music_ui_back_10_seconds),
                        size = buttonSize,
                        onClick = {
                            player?.let {
                                it.seekTo((it.currentPosition - 10_000L).coerceAtLeast(0L))
                            }
                        }
                    )
                    VideoCircleButton(
                        icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        label = if (isPlaying) {
                            stringResource(Res.string.compose_action_pause)
                        } else {
                            stringResource(Res.string.action_play)
                        },
                        modifier = Modifier.focusRequester(playFocus),
                        size = buttonSize,
                        onClick = {
                            player?.let {
                                when {
                                    it.playbackState == Player.STATE_ENDED -> {
                                        it.seekTo(0L)
                                        it.play()
                                    }
                                    it.isPlaying -> it.pause()
                                    else -> it.play()
                                }
                            }
                        }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Forward10,
                        label = stringResource(Res.string.music_ui_forward_10_seconds),
                        size = buttonSize,
                        onClick = {
                            player?.let {
                                val max = it.duration.takeIf { d -> d > 0L } ?: Long.MAX_VALUE
                                it.seekTo((it.currentPosition + 10_000L).coerceAtMost(max))
                            }
                        }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.SkipNext,
                        label = stringResource(Res.string.music_ui_next_track),
                        size = buttonSize,
                        onClick = { onSkip(1) }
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
                        onClick = { MusicPlayer.setShuffle(!musicState.shuffle) }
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
                        onClick = { MusicPlayer.cycleRepeat() }
                    )
                    if (musicState.queue.isNotEmpty()) {
                        VideoCircleButton(
                            icon = Icons.Default.QueueMusic,
                            label = stringResource(Res.string.music_ui_up_next),
                            size = buttonSize,
                            onClick = {
                                showLyrics = false
                                showQueue = true
                            }
                        )
                    }
                    VideoCircleButton(
                        icon = Icons.Default.Lyrics,
                        label = stringResource(Res.string.music_ui_lyrics),
                        size = buttonSize,
                        active = showLyrics,
                        onClick = {
                            showQueue = false
                            showLyrics = !showLyrics
                        }
                    )
                    VideoCircleButton(
                        icon = Icons.Default.Headphones,
                        label = stringResource(Res.string.music_ui_switch_to_audio),
                        size = buttonSize,
                        onClick = { onClose(positionMs) }
                    )
                }

                if (compact) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(buttonGap)
                    ) {
                        transportControls()
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(buttonGap)
                    ) {
                        modeControls()
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(buttonGap)
                    ) {
                        transportControls()
                        modeControls()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(Res.string.music_ui_back_resumes_the_song),
                    color = Color.White.copy(alpha = 0.34f),
                    fontSize = 10.sp
                )
            }
        }
        }

        if (showQueue) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(MusicPalette.background)
            ) {
                val overlayHorizontal = if (maxWidth < 600.dp) 20.dp else 56.dp
                val overlayVertical = if (maxWidth < 600.dp) 20.dp else 36.dp
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = overlayHorizontal, vertical = overlayVertical)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(Res.string.music_ui_up_next),
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        VideoTextButton(
                            label = stringResource(Res.string.music_ui_close),
                            onClick = { showQueue = false }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(
                            items = musicState.queue,
                            key = { index, song -> "${song.videoId}#$index" }
                        ) { index, song ->
                            VideoQueueRow(
                                index = index,
                                title = song.title,
                                durationText = song.durationText,
                                current = index == musicState.index,
                                onClick = {
                                    onSelectQueue(index)
                                    showQueue = false
                                }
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
                    .background(MusicPalette.background)
            ) {
                val overlayHorizontal = if (maxWidth < 600.dp) 20.dp else 56.dp
                val overlayVertical = if (maxWidth < 600.dp) 20.dp else 36.dp
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = overlayHorizontal, vertical = overlayVertical)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(Res.string.music_ui_lyrics),
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        VideoTextButton(
                            label = stringResource(Res.string.music_ui_close),
                            onClick = { showLyrics = false }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LyricsPanel(
                        state = lyricsState,
                        positionMs = positionMs,
                        expanded = true,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun musicVideoPlayerView(context: Context, player: ExoPlayer): PlayerView =
    (LayoutInflater.from(context).inflate(R.layout.view_music_video_player, null) as PlayerView).apply {
        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
        this.player = player
    }

@Composable
private fun MiniVideoPlayerSurface(
    modifier: Modifier,
    player: ExoPlayer?,
    title: String,
    artist: String,
    loading: Boolean,
    error: String?,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    pipGestureModifier: Modifier = Modifier,
) {
    Box(modifier.background(Color.Black)) {
        player?.let { exo ->
            AndroidView(
                factory = { ctx -> musicVideoPlayerView(ctx, exo) },
                update = { it.player = exo },
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(Modifier.matchParentSize().then(pipGestureModifier))
        Row(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.76f), Color.Transparent)))
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, color = Color.White.copy(alpha = 0.7f), fontSize = 8.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (loading) {
            CircularProgressIndicator(
                color = MusicPalette.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.align(Alignment.Center).size(22.dp)
            )
        }
        error?.let {
            Text(
                text = stringResource(Res.string.music_ui_this_music_video_couldn_t_be_played),
                color = Color.White,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                .padding(bottom = 8.dp, top = 5.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MiniVideoButton(
                icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                label = if (isPlaying) stringResource(Res.string.compose_action_pause)
                else stringResource(Res.string.action_play),
                onClick = onTogglePlay
            )
            Spacer(Modifier.width(6.dp))
            MiniVideoButton(
                icon = Icons.Default.Fullscreen,
                label = stringResource(Res.string.action_expand),
                onClick = onExpand
            )
            Spacer(Modifier.width(6.dp))
            MiniVideoButton(
                icon = Icons.Default.Close,
                label = stringResource(Res.string.music_ui_close),
                onClick = onClose
            )
        }
        Text(
            text = "◢",
            color = Color.White.copy(alpha = 0.58f),
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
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
        Modifier.size(36.dp).clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.4f))
            .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun VideoCircleButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 50.dp,
    active: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when {
                    focused -> Color.White
                    active -> MusicPalette.accent.copy(alpha = 0.24f)
                    else -> Color.White.copy(alpha = 0.14f)
                }
            )
            .border(
                2.dp,
                when {
                    focused -> Color.White
                    active -> MusicPalette.accent.copy(alpha = 0.75f)
                    else -> Color.White.copy(alpha = 0.22f)
                },
                CircleShape
            )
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
            modifier = Modifier.size(if (size < 48.dp) 21.dp else 23.dp)
        )
    }
}

@Composable
private fun VideoTextButton(
    label: String,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Text(
        text = label,
        color = if (focused) MusicPalette.background else Color.White.copy(alpha = 0.78f),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.10f))
            .border(
                1.dp,
                if (focused) Color.White else Color.White.copy(alpha = 0.18f),
                RoundedCornerShape(10.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

@Composable
private fun VideoQueueRow(
    index: Int,
    title: String,
    durationText: String?,
    current: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused -> Color.White.copy(alpha = 0.14f)
                    current -> MusicPalette.accent.copy(alpha = 0.18f)
                    else -> Color.Transparent
                }
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${index + 1}",
            color = Color.White.copy(alpha = 0.4f),
            fontSize = 11.sp,
            modifier = Modifier.width(30.dp)
        )
        Text(
            text = title,
            color = if (current) MusicPalette.accent else Color.White,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        durationText?.let {
            Spacer(Modifier.width(10.dp))
            Text(
                text = it,
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 11.sp
            )
        }
    }
}
