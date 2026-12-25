package com.nuvio.tv.youtube

import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp
import kotlinx.coroutines.delay

/*
 * The mockup's Shorts page: one tall video at a time in the middle, Up and Down to change it, OK to
 * pause, and a small rail of actions beside it. The pictures and sound come from the same stream
 * lookup the Home preview uses, so nothing new is requested from YouTube.
 */

@Composable
internal fun ShortsViewer(
    items: List<YtItem>,
    viewModel: YouTubeViewModel,
    onPlay: (YtPlayable) -> Unit,
    needsInitialFocus: Boolean,
    firstFocus: FocusRequester?,
    feedFocusRequested: Boolean,
    onFeedFocusHandled: () -> Unit,
    onInitialFocus: () -> Unit
) {
    val shorts = remember(items) { items.filter { it.videoId != null } }
    if (shorts.isEmpty()) return
    var index by remember { mutableIntStateOf(0) }
    val current = index.coerceIn(0, shorts.lastIndex)
    val item = shorts[current]
    var paused by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    // Bumped by the rail's Restart so the playing Short starts again.
    var restartTick by remember { mutableIntStateOf(0) }
    val frameFocus = firstFocus ?: remember { FocusRequester() }
    var frameFocused by remember { mutableStateOf(false) }

    LaunchedEffect(item.videoId) {
        paused = false
        progress = 0f
    }
    // Keep the list growing as you near its end.
    LaunchedEffect(current, shorts.size) {
        if (current >= shorts.size - 3) viewModel.loadMore()
    }
    LaunchedEffect(needsInitialFocus) {
        if (needsInitialFocus) {
            delay(80)
            runCatching { frameFocus.requestFocus() }
            onInitialFocus()
        }
    }
    // Down from a tab brings the focus into the video.
    LaunchedEffect(feedFocusRequested) {
        if (feedFocusRequested) {
            delay(80)
            runCatching { frameFocus.requestFocus() }
            onFeedFocusHandled()
        }
    }
    OtWashEffect(item.thumbnail)

    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var playable by remember(item.videoId) { mutableStateOf<YtPlayable?>(null) }
    LaunchedEffect(item.videoId, resumed) {
        playable = null
        if (resumed) {
            // Moving quickly through Shorts should not look up every one it passes.
            delay(350)
            playable = viewModel.previewVideo(item)
        }
    }
    DisposableEffect(item.videoId) {
        onDispose { viewModel.cancelPreview(item) }
    }

    val frameShape = RoundedCornerShape(30.mpx)
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(40.mpx),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .height(736.mpx)
                    .aspectRatio(9f / 16f)
                    .focusRequester(frameFocus)
                    .onFocusChanged { frameFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            false
                        } else when (event.key) {
                            Key.DirectionDown -> {
                                if (current < shorts.lastIndex) index = current + 1
                                true
                            }
                            Key.DirectionUp -> {
                                if (current > 0) {
                                    index = current - 1
                                    true
                                } else {
                                    false
                                }
                            }
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                paused = !paused
                                true
                            }
                            else -> false
                        }
                    }
                    .focusable()
                    .otDepth(frameShape, frameFocused, elevation = 24.dp)
                    .otFocusRing(frameFocused, 30.mpx)
                    .clip(frameShape)
                    .background(Color(0xFF16161A))
            ) {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                val video = playable
                if (video != null && resumed) {
                    ShortsSurface(video, paused, restartTick) { progress = it }
                }
                if (paused) {
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(120.mpx)
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(64.mpx))
                    }
                }
                val channel = youtubeChannelName(item.author, item.meta)
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))))
                        .padding(start = 28.mpx, end = 28.mpx, top = 90.mpx, bottom = 26.mpx)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                        OtAvatar(channel ?: item.author, 36.mpx)
                        Text(
                            channel ?: item.author.orEmpty(),
                            color = Color.White,
                            fontSize = 25.msp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        item.title,
                        color = Color.White,
                        fontSize = 27.msp,
                        lineHeight = 33.msp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.mpx)
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(7.mpx)
                        .background(Color.White.copy(alpha = 0.3f))
                ) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(OtLive))
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(18.mpx),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ShortsRailButton(Icons.Default.BookmarkBorder, stringResourceSave()) { viewModel.openMenu(item) }
                ShortsRailButton(Icons.Default.PlayArrow, stringResourceWatch()) { viewModel.activate(item, shorts, onPlay) }
                ShortsRailButton(Icons.Default.Replay, stringResourceRestart()) { paused = false; progress = 0f; restartTick++ }
            }
        }
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 6.mpx),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.mpx)
        ) {
            Text(androidx.compose.ui.res.stringResource(R.string.onetube_up_previous), color = OtInk3, fontSize = 22.msp)
            Text("${current + 1} / ${shorts.size}", color = OtInk3, fontSize = 22.msp, fontWeight = FontWeight.SemiBold)
            Text(androidx.compose.ui.res.stringResource(R.string.onetube_down_next), color = OtInk3, fontSize = 22.msp)
        }
    }
}

@Composable
private fun stringResourceSave(): String = androidx.compose.ui.res.stringResource(R.string.onetube_save)

@Composable
private fun stringResourceWatch(): String = androidx.compose.ui.res.stringResource(R.string.onetube_watch)

@Composable
private fun stringResourceRestart(): String = androidx.compose.ui.res.stringResource(R.string.onetube_restart)

@Composable
private fun ShortsRailButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.mpx)) {
        Box(
            Modifier
                .size(92.mpx)
                .otDepth(CircleShape, focused)
                .clip(CircleShape)
                .background(if (focused) OtFocusFill else OtSoft)
                .otRim(CircleShape)
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = if (focused) OtFocusInk else OtInk, modifier = Modifier.size(44.mpx))
        }
        Text(label, color = OtInk3, fontSize = 21.msp)
    }
}

/** The tall video itself. Plays with sound, loops, and reports how far through it is. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun ShortsSurface(video: YtPlayable, paused: Boolean, restartTick: Int, onProgress: (Float) -> Unit) {
    val context = LocalContext.current
    var ready by remember(video.url) { mutableStateOf(false) }
    val player = remember(video.url) {
        val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(video.headers)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
            .build().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                // A Short is shown at about 840 pixels tall; more than 720p wide only slows a TV box down.
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .setMaxVideoSize(720, 1280)
                    .build()
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(video.url))
                prepare()
                playWhenReady = true
            }
    }
    LaunchedEffect(player, paused) { player.playWhenReady = !paused }
    LaunchedEffect(restartTick) { if (restartTick > 0) player.seekTo(0) }
    LaunchedEffect(player) {
        while (true) {
            val duration = player.duration
            if (duration > 0) onProgress(player.currentPosition.toFloat() / duration.toFloat())
            delay(250)
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { ready = true }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            runCatching { player.stop() }
            player.release()
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize().alpha(if (ready) 1f else 0f),
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(R.layout.trailer_player_view, null) as PlayerView).apply {
                useController = false
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                this.player = player
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null }
    )
}
