package com.nuvio.app.music

import androidx.compose.foundation.layout.fillMaxHeight
import android.graphics.Color as AndroidColor
import android.content.Context
import android.os.SystemClock
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import android.util.Log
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
import com.nuvio.app.music.engine.data.model.durationMillis
import androidx.media3.ui.PlayerView
import com.nuvio.app.R
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.features.player.formatPlaybackSpeedLabel
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.compose_player_speed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

import org.jetbrains.compose.resources.getString

/** The video controls sit on footage, so they use the design's translucent charcoal circle. */
private val VideoControlFill = Color(0xD928282C)

/** The sheet colour from the design. */
private val VideoSheetFill = Color(0xFF111113)

/** The lyrics and queue panel over the picture. */
private val VideoPanelFill = Color(0xEB111113)

/** A queue row, and the playing row. */
private val VideoQueueFill = Color(0xFF17171A)
private val VideoQueueNowFill = Color(0xFF26262C)

/** Quality caps in pixels of height; 0 is Auto. */
private val VideoQualityOptions = listOf(0, 1080, 720, 480, 360)

/**
 * The full-screen YouTube music video for the current song. Music playback is paused before this
 * opens; the video brings its own audio. Leaving the screen releases the video player and returns
 * to Now Playing at the matching moment in the song.
 *
 * The control row matches the TV version: previous/next, seek, play/pause, shuffle, repeat,
 * Up next and switch-to-audio. Lyrics open over the video without interrupting it, and the
 * quality button lets the picture be capped to save data.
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
    val speedSound by MusicSettings.speedSound.collectAsState()
    val playbackSpeed = speedSound.speed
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
    var showQuality by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    // The tallest picture to ask for, in pixels; 0 means Auto (up to 1080p).
    var maxHeight by remember { mutableIntStateOf(0) }
    var trackSelector by remember { mutableStateOf<DefaultTrackSelector?>(null) }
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
            showMenu -> showMenu = false
            showQuality -> showQuality = false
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
        trackSelector = null
        ended = false
        isPlaying = false
        loading = true
        error = null

        // The picture's listener. Before the first frame an error hands the choice back to the caller through firstFrame.
        fun videoListener(firstFrame: CompletableDeferred<Boolean>?): Player.Listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                ended = state == Player.STATE_ENDED
                if (state == Player.STATE_BUFFERING) loading = true
                if (state == Player.STATE_READY) {
                    durationMs = (player?.duration ?: 0L).coerceAtLeast(0L)
                    loading = false
                }
            }

            override fun onRenderedFirstFrame() {
                firstFrame?.complete(true)
            }

            override fun onPlayerError(e: PlaybackException) {
                if (firstFrame != null && !firstFrame.isCompleted) {
                    firstFrame.complete(false)
                    return
                }
                error = e.message ?: videoErrorLabel
                loading = false
            }
        }

        // InnertubeX first. When it gives no picture, or the player fails on it before the first frame, the usual lookup below takes over.
        val picture = withContext(Dispatchers.IO) {
            runCatching { MusicInnertubeXStreams.resolveVideo(video.videoId, maxHeight.takeIf { it > 0 }) }.getOrNull()
        }
        if (picture != null) {
            val firstFrame = CompletableDeferred<Boolean>()
            val http = musicVideoHttpFactory(
                picture.headers,
                picture.headers["User-Agent"]?.takeIf { it.isNotBlank() } ?: PlayerVideoUserAgent,
            )
            val source = musicVideoMediaSource(picture, http)
            if (source != null) {
                val selector = videoTrackSelector(context, maxHeight)
                trackSelector = selector
                val exo = newVideoPlayer(context, selector, http, videoListener(firstFrame))
                player = exo
                exo.playbackParameters = MusicSettings.speedSound.value.let { PlaybackParameters(it.speed, it.pitch) }
                exo.setMediaSource(source)
                exo.prepare()
                if (startPositionMs > 0L) exo.seekTo(startPositionMs)
                exo.playWhenReady = true
                if (withTimeoutOrNull(MusicVideoFirstFrameMs) { firstFrame.await() } == true) return@LaunchedEffect
                Log.i("MusicVideo", "InnertubeX picture gave no first frame; using the usual lookup")
            }
            player?.release()
            player = null
            trackSelector = null
            error = null
            loading = true
            isPlaying = false
        }

        val stream = withContext(Dispatchers.IO) {
            runCatching { MusicStreamResolver.resolve(video.videoId, withVideo = true) }.getOrNull()
        }
        if (stream == null) {
            error = getString(Res.string.music_ui_this_music_video_couldn_t_be_loaded)
            loading = false
            return@LaunchedEffect
        }
        val selector = videoTrackSelector(context, maxHeight)
        trackSelector = selector
        val http = musicVideoHttpFactory(stream.headers, PlayerVideoUserAgent)
        val exo = newVideoPlayer(context, selector, http, videoListener(null))
        player = exo
        exo.playbackParameters = MusicSettings.speedSound.value.let { PlaybackParameters(it.speed, it.pitch) }
        exo.setMediaItem(MediaItem.fromUri(stream.url))
        exo.prepare()
        if (startPositionMs > 0L) exo.seekTo(startPositionMs)
        exo.playWhenReady = true
    }

    LaunchedEffect(player, speedSound) {
        player?.playbackParameters = PlaybackParameters(speedSound.speed, speedSound.pitch)
    }

    // A new quality choice changes the cap on the picture while the video keeps playing.
    LaunchedEffect(maxHeight, trackSelector) {
        trackSelector?.let { selector ->
            selector.setParameters(
                selector.buildUponParameters().setMaxVideoSize(
                    if (maxHeight == 0) 1920 else Int.MAX_VALUE,
                    if (maxHeight == 0) 1080 else maxHeight
                )
            )
        }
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
        // Only a remote or keyboard needs focus placed for it; on a touch screen it would draw a ring.
        if (!view.isInTouchMode) runCatching { playFocus.requestFocus() }
    }

    // Controls fade away while the video plays; any touch brings them back.
    LaunchedEffect(controlsVisible, controlsTick, isPlaying, loading, error, showQueue, showLyrics, showQuality, showMenu, minimized, speedPickerVisible) {
        if (speedPickerVisible || minimized || !controlsVisible || showQueue || showLyrics || showQuality || showMenu || loading || error != null ||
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

    val togglePlay: () -> Unit = {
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

    if (minimized) {
        MiniVideoPlayerSurface(
            modifier = modifier,
            player = player,
            title = video.title,
            artist = video.artist,
            loading = loading,
            error = error,
            isPlaying = isPlaying,
            onTogglePlay = togglePlay,
            onExpand = { onExpand(positionMs) },
            onClose = { onClose(positionMs) },
            pipGestureModifier = pipGestureModifier,
        )
        return
    }

    val fade = motionTween<Float>(200)
    val qualityLabel = if (maxHeight == 0) {
        stringResource(Res.string.music_pg_vid_quality_auto)
    } else {
        stringResource(Res.string.music_pg_vid_quality_p, maxHeight)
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
                .height(260.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                    )
                )
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(fade),
            exit = fadeOut(fade),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PgCircleButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    label = stringResource(Res.string.music_ui_back_to_now_playing),
                    fill = VideoControlFill,
                    onClick = { onClose(positionMs) }
                )
                Row(
                    Modifier
                        .weight(1f, fill = false)
                        .widthIn(max = 320.dp)
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(VideoControlFill)
                        .padding(start = 4.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MusicArtwork(
                        url = video.thumbnailUrl,
                        modifier = Modifier.size(38.dp),
                        cornerRadius = 11.dp,
                        iconSize = 18.dp
                    )
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(
                            text = video.title,
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = 14.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.2).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = video.artist.withoutMusicServiceBrand(),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                val qualityButtonLabel = stringResource(Res.string.music_pg_vid_quality_button, qualityLabel)
                PgPill(
                    label = qualityLabel,
                    fill = VideoControlFill,
                    modifier = Modifier.semantics { contentDescription = qualityButtonLabel },
                    onClick = { showQuality = true }
                )
                val speedButtonLabel = "${stringResource(Res.string.compose_player_speed)} ${formatPlaybackSpeedLabel(playbackSpeed)}"
                Box {
                    PgPill(
                        label = formatPlaybackSpeedLabel(playbackSpeed),
                        fill = VideoControlFill,
                        modifier = Modifier.semantics { contentDescription = speedButtonLabel },
                        onClick = { speedPickerVisible = true }
                    )
                    if (speedPickerVisible) {
                        DetailDialog { MusicSpeedSheet(onDismiss = { speedPickerVisible = false }) }
                    }
                }
                PgCircleButton(
                    icon = Icons.Default.PictureInPictureAlt,
                    label = stringResource(Res.string.music_video_minimize),
                    fill = VideoControlFill,
                    onClick = { onMinimize(positionMs) }
                )
            }
        }

        if (loading && error == null) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
                    .clip(RoundedCornerShape(musicCorner(24.dp)))
                    .background(Color(0xEB202024))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (LocalMotionScale.current > 0f) {
                    CircularProgressIndicator(
                        color = MusicPalette.accent,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Text(
                    text = stringResource(Res.string.music_pg_vid_loading),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        error?.let { message ->
            PgStateCard(
                title = stringResource(Res.string.music_pg_vid_error_title),
                body = message,
                tone = PgTone.Error,
                live = true,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 20.dp)
                    .widthIn(max = 420.dp)
            ) {
                PgPill(
                    label = stringResource(Res.string.music_ui_back_to_song),
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    main = true,
                    onClick = { onClose(positionMs) }
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(fade),
            exit = fadeOut(fade),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                VideoCircleButton(
                    icon = Icons.Default.SkipPrevious,
                    label = stringResource(Res.string.music_ui_previous_track),
                    size = 52.dp,
                    onClick = { onSkip(-1) }
                )
                VideoCircleButton(
                    icon = Icons.Default.Replay10,
                    label = stringResource(Res.string.music_ui_back_10_seconds),
                    size = 52.dp,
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
                    size = 72.dp,
                    main = true,
                    onClick = togglePlay
                )
                VideoCircleButton(
                    icon = Icons.Default.Forward10,
                    label = stringResource(Res.string.music_ui_forward_10_seconds),
                    size = 52.dp,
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
                    size = 52.dp,
                    onClick = { onSkip(1) }
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(fade),
            exit = fadeOut(fade),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = controlsBottomClearance)
        ) {
            Row(
                Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = formatMusicTime(positionMs),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.widthIn(min = 46.dp)
                )
                VideoSeekBar(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onSeek = { target ->
                        player?.let { exo ->
                            val limit = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                            exo.seekTo(target.coerceIn(0L, limit))
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatMusicTime(durationMs),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.widthIn(min = 46.dp)
                )
                PgCircleButton(
                    icon = Icons.Default.KeyboardArrowUp,
                    label = stringResource(Res.string.music_video_menu_open),
                    fill = VideoControlFill,
                    onClick = { showMenu = !showMenu }
                )
            }
        }

        val menuItems = listOfNotNull(
            VideoMenuItem(
                label = stringResource(Res.string.music_video_menu_quality),
                icon = Icons.Default.Tune,
                value = qualityLabel,
                onClick = {
                    showMenu = false
                    showQuality = true
                }
            ),
            VideoMenuItem(
                label = stringResource(Res.string.music_video_menu_speed),
                icon = Icons.Default.Speed,
                value = musicSpeedLabel(speedSound),
                onClick = {
                    showMenu = false
                    speedPickerVisible = true
                }
            ),
            VideoMenuItem(
                label = stringResource(Res.string.music_ui_lyrics),
                icon = Icons.Default.Lyrics,
                onClick = {
                    showMenu = false
                    showQueue = false
                    showLyrics = !showLyrics
                }
            ),
            if (musicState.queue.isNotEmpty()) {
                VideoMenuItem(
                    label = stringResource(Res.string.music_ui_up_next),
                    icon = Icons.Default.QueueMusic,
                    onClick = {
                        showMenu = false
                        showLyrics = false
                        showQueue = true
                    }
                )
            } else {
                null
            },
            VideoMenuItem(
                label = stringResource(Res.string.music_ui_shuffle),
                icon = Icons.Default.Shuffle,
                checked = musicState.shuffle,
                onClick = { MusicPlayer.setShuffle(!musicState.shuffle) }
            ),
            VideoMenuItem(
                label = stringResource(Res.string.music_ui_repeat),
                icon = if (musicState.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                value = when (musicState.repeatMode) {
                    RepeatMode.OFF -> stringResource(Res.string.music_video_menu_repeat_off)
                    RepeatMode.ALL -> stringResource(Res.string.music_video_menu_repeat_all)
                    RepeatMode.ONE -> stringResource(Res.string.music_video_menu_repeat_one)
                },
                onClick = { MusicPlayer.cycleRepeat() }
            ),
            VideoMenuItem(
                label = stringResource(Res.string.music_ui_switch_to_audio),
                icon = Icons.Default.Headphones,
                onClick = { onClose(positionMs) }
            )
        )

        // The menu: a light scrim that closes it on a tap, then the card above the bottom bar.
        AnimatedVisibility(
            visible = showMenu,
            enter = fadeIn(fade),
            exit = fadeOut(fade),
            modifier = Modifier.fillMaxSize()
        ) {
            val menuScrim = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.2f))
                    .clickable(
                        interactionSource = menuScrim,
                        indication = null,
                        onClick = { showMenu = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showMenu,
            enter = fadeIn(fade) + slideInVertically(motionTween(300)) { it / 8 },
            exit = fadeOut(fade) + slideOutVertically(motionTween(220)) { it / 8 },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = controlsBottomClearance + 60.dp)
        ) {
            VideoMenuCard(items = menuItems)
        }

        AnimatedVisibility(
            visible = showQueue,
            enter = fadeIn(fade) + slideInHorizontally(motionTween(300)) { it },
            exit = fadeOut(fade) + slideOutHorizontally(motionTween(220)) { it },
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            VideoPage(
                title = stringResource(Res.string.music_ui_up_next),
                bottomInset = controlsBottomClearance + 56.dp,
                onClose = { showQueue = false }
            ) {
                if (musicState.queue.isEmpty()) {
                    PgStateCard(
                        title = stringResource(Res.string.music_ui_up_next),
                        body = stringResource(Res.string.music_pg_vid_queue_empty),
                        icon = Icons.Default.QueueMusic,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    )
                } else {
                    val playingNow = stringResource(Res.string.music_pg_vid_now_playing)
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
                    ) {
                        itemsIndexed(
                            items = musicState.queue,
                            key = { index, song -> "${song.videoId}#$index" }
                        ) { index, song ->
                            VideoQueueRow(
                                song = song,
                                index = index,
                                current = index == musicState.index,
                                playingNow = playingNow,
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

        AnimatedVisibility(
            visible = showLyrics,
            enter = fadeIn(fade) + slideInHorizontally(motionTween(300)) { it },
            exit = fadeOut(fade) + slideOutHorizontally(motionTween(220)) { it },
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            VideoPage(
                title = stringResource(Res.string.music_ui_lyrics),
                bottomInset = controlsBottomClearance + 56.dp,
                onClose = { showLyrics = false }
            ) {
                LyricsPanel(
                    state = lyricsState,
                    positionMs = positionMs,
                    expanded = true,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )
            }
        }

        // The quality sheet: a dim scrim, then a sheet that rises from the bottom.
        AnimatedVisibility(
            visible = showQuality,
            enter = fadeIn(fade),
            exit = fadeOut(fade),
            modifier = Modifier.fillMaxSize()
        ) {
            val scrimInteraction = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        onClick = { showQuality = false }
                    )
            )
        }
        AnimatedVisibility(
            visible = showQuality,
            enter = fadeIn(fade) + slideInVertically(motionTween(300)) { it / 2 },
            exit = fadeOut(fade) + slideOutVertically(motionTween(220)) { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            QualitySheet(
                selected = maxHeight,
                onSelect = {
                    maxHeight = it
                    showQuality = false
                },
                onDismiss = { showQuality = false }
            )
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun musicVideoPlayerView(context: Context, player: ExoPlayer): PlayerView =
    (LayoutInflater.from(context).inflate(R.layout.view_music_video_player, null) as PlayerView).apply {
        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
        this.player = player
    }

/** The sheet that picks how sharp the picture may be. */
@Composable
private fun QualitySheet(selected: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val closeLabel = stringResource(Res.string.music_ui_close)
    Column(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
            .background(VideoSheetFill)
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 24.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 44.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.3f))
        )
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.music_pg_vid_quality),
                    color = Color.White,
                    fontFamily = MusicDisplay,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.9).sp,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(Res.string.music_pg_vid_quality_hint),
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }
            PgCircleButton(
                icon = Icons.Default.Close,
                label = closeLabel,
                onClick = onDismiss
            )
        }
        VideoQualityOptions.forEach { height ->
            VideoOptionRow(
                title = if (height == 0) {
                    stringResource(Res.string.music_pg_vid_quality_auto)
                } else {
                    stringResource(Res.string.music_pg_vid_quality_p, height)
                },
                subtitle = if (height == 0) stringResource(Res.string.music_pg_vid_quality_auto_sub) else null,
                selected = height == selected,
                onClick = { onSelect(height) },
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
    }
}

/**
 * A panel over the picture that slides in from the right (Up next, Lyrics): a label, a Close
 * button and the content. It takes 40 percent of the width in landscape and the full width in
 * portrait. Taps on the panel never reach the picture underneath.
 */
@Composable
private fun VideoPage(
    title: String,
    bottomInset: Dp,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val closeLabel = stringResource(Res.string.music_ui_close)
    val configuration = LocalConfiguration.current
    val portrait = configuration.screenWidthDp < configuration.screenHeightDp
    Column(
        Modifier
            .fillMaxHeight()
            .fillMaxWidth(if (portrait) 1f else 0.4f)
            .clip(RoundedCornerShape(topStart = 34.dp, bottomStart = 34.dp))
            .background(VideoPanelFill)
            .npBlockTouches()
            .padding(start = 26.dp, end = 16.dp, top = 16.dp, bottom = bottomInset)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title.uppercase(),
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            PgCircleButton(
                icon = Icons.Default.Close,
                label = closeLabel,
                onClick = onClose
            )
        }
        content()
    }
}

/** The progress bar with a thumb. Tap or drag it to seek; a screen reader can set it as a slider. */
@Composable
private fun VideoSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seekLabel = stringResource(Res.string.music_pg_vid_seek)
    val total = durationMs.coerceAtLeast(1L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = (dragFraction ?: (positionMs.toFloat() / total)).coerceIn(0f, 1f)
    val positionText = stringResource(
        Res.string.music_pg_vid_position,
        formatMusicTime(positionMs),
        formatMusicTime(durationMs)
    )
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .pointerInput(total) {
                detectTapGestures { offset ->
                    onSeek((offset.x / size.width * total).toLong())
                }
            }
            .pointerInput(total) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragFraction?.let { onSeek((it * total).toLong()) }
                        dragFraction = null
                    },
                    onDragCancel = { dragFraction = null },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                )
            }
            .semantics {
                contentDescription = seekLabel
                stateDescription = positionText
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { target ->
                    onSeek((target.coerceIn(0f, 1f) * total).toLong())
                    true
                }
            }
    ) {
        val barWidth = maxWidth
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.22f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(5.dp)
                    .background(Color.White)
            )
        }
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = barWidth * fraction - 7.dp)
                .size(14.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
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
    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(Color.Black)
    ) {
        // A small window keeps the controls and drops the words, so a 44 dp button never hides them.
        val roomForText = maxHeight >= 120.dp
        player?.let { exo ->
            AndroidView(
                factory = { ctx -> musicVideoPlayerView(ctx, exo) },
                update = { it.player = exo },
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(Modifier.matchParentSize().then(pipGestureModifier))
        if (roomForText) {
            Column(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.76f), Color.Transparent)))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (error != null) {
                        stringResource(Res.string.music_ui_this_music_video_couldn_t_be_played)
                    } else {
                        title
                    },
                    color = if (error != null) MusicPalette.error else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = artist.withoutMusicServiceBrand(),
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (loading && error == null && LocalMotionScale.current > 0f && !roomForText) {
            CircularProgressIndicator(
                color = MusicPalette.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp).size(18.dp)
            )
        }
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PgCircleButton(
                icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                label = if (isPlaying) {
                    stringResource(Res.string.compose_action_pause)
                } else {
                    stringResource(Res.string.action_play)
                },
                fill = VideoControlFill,
                iconSize = 22.dp,
                onClick = onTogglePlay
            )
            PgCircleButton(
                icon = Icons.Default.Fullscreen,
                label = stringResource(Res.string.action_expand),
                fill = VideoControlFill,
                iconSize = 22.dp,
                onClick = onExpand
            )
            PgCircleButton(
                icon = Icons.Default.Close,
                label = stringResource(Res.string.music_ui_close),
                fill = VideoControlFill,
                iconSize = 22.dp,
                onClick = onClose
            )
        }
    }
}

/**
 * A round control over the video. [main] is the white play button; [active] marks a mode that is on
 * (shuffle, repeat, lyrics) with the accent colour.
 */
@Composable
private fun VideoCircleButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    active: Boolean = false,
    main: Boolean = false,
    onClick: () -> Unit
) {
    PgCircleButton(
        icon = icon,
        label = label,
        onClick = onClick,
        modifier = modifier,
        size = size,
        fill = when {
            main -> Color.White
            active -> MusicPalette.accent.copy(alpha = 0.28f)
            else -> VideoControlFill
        },
        tint = when {
            main -> Color.Black
            active -> MusicPalette.accent
            else -> Color.White
        },
        iconSize = if (main) 34.dp else if (size >= 52.dp) 28.dp else 24.dp
    )
}

/** One song in the Up next page, in a rounded group like the other lists. */
@Composable
private fun VideoQueueRow(
    song: Song,
    index: Int,
    current: Boolean,
    playingNow: String,
    onClick: () -> Unit
) {
    PgRow(
        title = song.title,
        subtitle = song.artist.withoutMusicServiceBrand().withoutChannelHandles(),
        subtitleLines = 1,
        titleColor = if (current) MusicPalette.accent else MusicPalette.text,
        leading = {
            MusicArtwork(
                url = song.thumbnailUrl,
                modifier = Modifier.size(46.dp),
                cornerRadius = 12.dp,
                iconSize = 20.dp
            )
        },
        shape = RoundedCornerShape(musicCorner(20.dp)),
        background = if (current) VideoQueueNowFill else VideoQueueFill,
        onClick = onClick,
        modifier = Modifier.semantics { if (current) stateDescription = playingNow },
        trailing = {
            if (current) {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = MusicPalette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            song.durationText?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp
                )
            }
        }
    )
}

/** The user agent the video asks for when its stream headers don't name one. */
private const val PlayerVideoUserAgent =
    "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

/** The track selector for the player: the quality cap in pixels of height, where 0 is Auto. */
private fun videoTrackSelector(context: Context, maxHeight: Int): DefaultTrackSelector =
    DefaultTrackSelector(context).apply {
        setParameters(
            buildUponParameters()
                .setMaxVideoSize(
                    if (maxHeight == 0) 1920 else Int.MAX_VALUE,
                    if (maxHeight == 0) 1080 else maxHeight
                )
                .setMaxVideoBitrate(8_000_000)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
        )
    }

/** A player for a music video with [listener] attached; the caller sets its source. */
private fun newVideoPlayer(
    context: Context,
    selector: DefaultTrackSelector,
    http: DefaultHttpDataSource.Factory,
    listener: Player.Listener,
): ExoPlayer =
    ExoPlayer.Builder(context)
        .setRenderersFactory(MusicRoomRenderersFactory(context))
        .setTrackSelector(selector)
        .setMediaSourceFactory(DefaultMediaSourceFactory(http))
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
            addListener(listener)
        }
