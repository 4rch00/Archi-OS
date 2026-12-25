package com.nuvio.app.music

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ScreenRotation
import nuvio.composeapp.generated.resources.music_videomode_turn
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.app.R
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.compose_player_speed
import nuvio.composeapp.generated.resources.music_more_info
import nuvio.composeapp.generated.resources.music_np_open_lyrics
import nuvio.composeapp.generated.resources.music_np_queue
import nuvio.composeapp.generated.resources.music_shell_more
import nuvio.composeapp.generated.resources.music_videomode_back
import nuvio.composeapp.generated.resources.music_videomode_fit
import nuvio.composeapp.generated.resources.music_videomode_fit_detail
import nuvio.composeapp.generated.resources.music_videomode_menu
import nuvio.composeapp.generated.resources.music_videomode_quality
import nuvio.composeapp.generated.resources.music_videomode_quality_auto
import nuvio.composeapp.generated.resources.music_videomode_quality_in_use
import org.jetbrains.compose.resources.stringResource

/** A double tap jumps this far. */
private const val SeekStepMs = 10_000L

/** Double taps closer together than this add up to one jump on screen. */
private const val SeekChainMs = 900L

/** A pull down this far on the picture closes full screen. */
private val PullToCloseDp = 140.dp

// the pane glides on this curve: a quick start that settles softly, no bounce over the video
private val PaneEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** The bar's drag follows the finger over this share of the screen's height, as the pane's side drag does over its width. */
private const val PaneDragShare = 0.7f

/** With the pane open the picture dims by this much. */
private const val PaneDimAlpha = 0.18f

/** The backdrop's tint: a constant dark colour for now, the picture's edge colour once it's wired in. */
private val PaneEdgeColor = Color(0xFF1B1B1F)

private enum class VideoPane { LYRICS, QUEUE }

/** The pictures a viewer can ask for, as the tallest height in pixels; 0 is automatic (up to full HD here). */
private val QualityChoices = listOf(0, 480, 720, 1080)

private tailrec fun Context.videoModeActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.videoModeActivity()
    else -> null
}

/**
 * The song's music video, full screen. It is the same muted picture the player's cover shows, so opening it starts
 * nothing new and the song never stops: play, pause, skip and seek here act on the song itself. Layers, back to
 * front: the cover (until the picture arrives), the video, a pane for the lyrics or the queue that slides in from the
 * right, the line being sung, and the controls. Tap shows or hides the controls, a double tap jumps ten seconds
 * (taps in a row add up), a drag to the left opens the pane, a drag to the right closes it, and a pull down closes
 * full screen. The frame is always sideways.
 */
@Composable
internal fun MusicVideoModeScreen(onClose: () -> Unit) {
    // The window stays as it is: upright, the whole frame is laid on its side inside it and swings round on the way in,
    // so nothing rotates and re-lays-out under it. A window that is already sideways needs no turn.
    val configuration = LocalConfiguration.current
    val sideways by MusicSettings.videoSideways.collectAsState()
    // portrait plays the picture upright; the turn is only used when it was asked for and the window is upright
    val turned = sideways && configuration.screenWidthDp <= configuration.screenHeightDp
    DisposableEffect(turned) {
        com.nuvio.app.features.music.MusicHost.videoTurned = turned
        onDispose { com.nuvio.app.features.music.MusicHost.videoTurned = false }
    }
    VideoTurnFrame(turned = turned, modifier = Modifier.fillMaxSize().background(Color.Black)) {
        MusicVideoModeContent(onClose)
    }
}

/** Lays [content] on its side (90 degrees clockwise) filling this space, with the width and height swapped. */
private fun Modifier.quarterTurn(enabled: Boolean): Modifier = layout { measurable, constraints ->
    if (!enabled || !constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    } else {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(h, w))
        layout(w, h) {
            placeable.placeWithLayer((w - h) / 2, (h - w) / 2) { rotationZ = 90f }
        }
    }
}

private fun swing01(t: Float): Float = kotlin.math.sin(Math.PI * t.coerceIn(0f, 1f)).toFloat()

/**
 * The scale that keeps a [width] x [height] frame, turned by [angle] degrees about its centre, inside its own bounds.
 */
private fun turnFit(width: Float, height: Float, angle: Float): Float {
    val rad = Math.toRadians(angle.toDouble())
    val c = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
    val sn = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
    val boxW = c * width + sn * height
    val boxH = sn * width + c * height
    return minOf(width / boxW, height / boxH).coerceAtMost(1f)
}

/**
 * The sideways frame. On the way in it swings from upright round to sideways on a soft spring, fading up and
 * clearing from a light blur as it settles; when the window itself is already sideways it only fades up.
 */
@Composable
private fun VideoTurnFrame(turned: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val turn = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        turn.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 170f))
    }
    Box(
        modifier = modifier
            .quarterTurn(turned)
            .graphicsLayer {
                val t = turn.value
                alpha = (t / 0.45f).coerceIn(0f, 1f)
                if (t >= 1f) return@graphicsLayer
                if (turned) {
                    // the frame is already on its side; the extra turn brings it round from upright
                    val angle = -90f * (1f - t)
                    rotationZ = angle
                    val scale = turnFit(size.width, size.height, angle) * (1f - 0.04f * swing01(t))
                    scaleX = scale
                    scaleY = scale
                } else {
                    val scale = 0.94f + 0.06f * t
                    scaleX = scale
                    scaleY = scale
                }
            }
    ) {
        content()
    }
}

@Composable
private fun MusicVideoModeContent(onClose: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val state by MusicPlayer.state.collectAsState()
    val song = state.song
    val video = state.videoSong
    val liked by MusicLibrary.liked.collectAsState()
    val speedSound by MusicSettings.speedSound.collectAsState()

    // the bars out of the way and the screen awake, for as long as this is open; the window itself is not turned
    val activity = remember(context) { context.videoModeActivity() }
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previousBehavior = controller?.systemBarsBehavior
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (previousBehavior != null) controller.systemBarsBehavior = previousBehavior
        }
    }

    // Now Playing is not open under this, so it is this screen that looks up the video of each song that comes next
    LaunchedEffect(song?.videoId) { MusicPlayer.prepareVideoForCurrentTrack() }

    // the picture: shared with the player's cover, asked for sharper while it is up close
    val videoId = video?.videoId
    val session = remember(videoId) { videoId?.let { MusicVideoSessions.acquire(context, it, 1080) } }
    var quality by remember { mutableIntStateOf(0) }
    // the sizes this video really comes in; until they are known the fixed list stands in
    var heights by remember(videoId) { mutableStateOf<List<Int>>(emptyList()) }
    LaunchedEffect(videoId) {
        heights = if (videoId == null) emptyList() else runCatching { availableVideoHeights(videoId) }.getOrDefault(emptyList())
    }
    var infoOpen by remember { mutableStateOf(false) }
    DisposableEffect(session) {
        val before = session?.capHeight
        onDispose {
            if (session != null) {
                before?.let(session::setCap)
                MusicVideoSessions.release(session)
            }
        }
    }
    LaunchedEffect(session) { session?.let { it.start(MusicPlayer.videoPositionNowMs(it.videoId)) } }
    LaunchedEffect(session, quality) { session?.setCap(if (quality == 0) 1080 else quality) }
    LaunchedEffect(session) {
        while (true) {
            val current = MusicPlayer.state.value
            val videoId = session?.videoId
            val at = if (videoId != null) MusicPlayer.videoPositionNowMs(videoId) else current.positionMs
            session?.sync(at, current.isPlaying, MusicSettings.playbackSpeed.value, true)
            delay(VideoSyncTickMs)
        }
    }

    // lyrics, shared with the player
    val lyricsViewModel: MusicLyricsViewModel = viewModel { MusicLyricsViewModel() }
    val lyricsState by lyricsViewModel.state.collectAsState()
    LaunchedEffect(Unit) {
        MusicLyricsOffsetStore.init(context)
        lyricsViewModel.attachContext(context)
    }
    LaunchedEffect(song?.videoId) { lyricsViewModel.load(song) }
    val lyricsOffsetMs = rememberLyricsOffsetMs(song?.videoId)
    val lyricsPositionMs = state.positionMs + lyricsOffsetMs

    val songColor = rememberSongColor(song?.thumbnailUrl ?: song?.title) ?: Color.White
    val env = SkinEnv(
        moduleId = "",
        values = emptyMap(),
        song = song,
        state = state,
        artworkUrl = song?.thumbnailUrl,
        songColor = songColor,
        accent = MusicPalette.accent,
        liked = song?.videoId?.let { id -> MusicLibrary.isLiked(id, liked) } == true,
        lyricsState = lyricsState,
        lyricsPositionMs = lyricsPositionMs,
        actions = SkinActions(onClose = onClose),
    )

    var controlsShown by remember { mutableStateOf(true) }
    var lastTouchMs by remember { mutableLongStateOf(0L) }
    var menuOpen by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    var fit by remember { mutableStateOf(false) }
    var paneContent by remember { mutableStateOf(VideoPane.LYRICS) }
    val pane = remember { Animatable(0f) }
    val paneGlide = remember { PaneGlide() }
    var paneDragging by remember { mutableStateOf(false) }
    val paneShown by remember { derivedStateOf { pane.value > 0.001f } }
    val paneScale = LocalMotionScale.current
    val still = remember { PaneStill() }
    // the video's own view, for the crop and the edge colours that are read off its frames
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    PaneStillRefresh(still, paneShown)
    var seekFlash by remember { mutableStateOf<Triple<Boolean, Int, Long>?>(null) }

    fun touched() {
        lastTouchMs = android.os.SystemClock.uptimeMillis()
    }

    // the pane glides to its end on the reference's curve; it takes less time the less it has to travel, and with animations off it cuts
    fun glidePane(target: Float, baseMs: Int) {
        paneGlide.job?.cancel()
        val spec: FiniteAnimationSpec<Float> = if (paneScale <= 0f) {
            snap()
        } else {
            tween(motionDuration((baseMs * (0.35f + 0.65f * abs(target - pane.value))).roundToInt(), paneScale), easing = PaneEasing)
        }
        paneGlide.job = scope.launch { pane.animateTo(target, spec) }
    }

    fun openPane(content: VideoPane = paneContent) {
        paneContent = content
        glidePane(1f, 560)
    }

    fun closePane() {
        glidePane(0f, 460)
    }

    // the pane follows the finger from wherever it is, with no glide
    fun startPaneDrag() {
        paneGlide.job?.cancel()
        paneGlide.dragValue = pane.value
        paneDragging = true
    }

    fun dragPaneBy(delta: Float) {
        val next = (paneGlide.dragValue + delta).coerceIn(0f, 1f)
        paneGlide.dragValue = next
        scope.launch { pane.snapTo(next) }
    }

    // let go: a flick decides by speed in pane widths a second (opening is positive), otherwise whichever side it is nearer
    fun settlePane(velocity: Float) {
        paneDragging = false
        val open = when {
            velocity > 0.8f -> true
            velocity < -0.8f -> false
            else -> pane.value > 0.4f
        }
        if (open) glidePane(1f, 560) else glidePane(0f, 460)
    }

    fun seekBy(forward: Boolean) {
        val now = android.os.SystemClock.uptimeMillis()
        val last = seekFlash
        val chained = last != null && last.first == forward && now - last.third < SeekChainMs
        seekFlash = Triple(forward, if (chained) last!!.second + 10 else 10, now)
        val target = (MusicPlayer.state.value.positionMs + if (forward) SeekStepMs else -SeekStepMs)
        val duration = MusicPlayer.state.value.durationMs
        MusicPlayer.seekTo(if (duration > 0) target.coerceIn(0L, duration) else target.coerceAtLeast(0L))
    }

    BackHandler(enabled = pane.value > 0.05f && !menuOpen) { closePane() }
    BackHandler(enabled = !menuOpen && pane.value <= 0.05f) { onClose() }

    // the controls go away on their own while the song plays
    LaunchedEffect(controlsShown, lastTouchMs, state.isPlaying, menuOpen, speedOpen) {
        if (controlsShown && state.isPlaying && !menuOpen && !speedOpen) {
            delay(3_500L)
            controlsShown = false
        }
    }
    LaunchedEffect(seekFlash) {
        if (seekFlash != null) {
            delay(SeekChainMs)
            seekFlash = null
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val upright = maxHeight > maxWidth
        val paneWidth = if (upright) maxWidth else (maxWidth * 0.4f).coerceIn(280.dp, 420.dp)
        val videoSlide = if (upright) 0.dp else paneWidth * 0.4f
        val density = androidx.compose.ui.platform.LocalDensity.current
        val pullPx = with(density) { PullToCloseDp.toPx() }
        val paneWidthPx = with(density) { paneWidth.toPx() }
        val frameWidth = maxWidth
        // the picture with its black bars cut out, and the colours of its edges
        val videoFit by rememberVideoFit(
            view = playerView,
            fill = !fit,
            screenWidthPx = with(density) { maxWidth.toPx() },
            screenHeightPx = with(density) { maxHeight.toPx() },
        )
        val edges by rememberVideoEdgeColors(playerView)

        // the cover shows until the picture arrives, and stays behind it
        Box(Modifier.fillMaxSize().alpha(0.55f)) {
            AsyncImage(
                model = song?.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // the picture's own edge colours light whatever it does not cover
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(Brush.horizontalGradient(listOf(edges.left, edges.right)))
                    drawRect(
                        Brush.verticalGradient(listOf(edges.top, Color.Transparent, edges.bottom)),
                        alpha = 0.6f
                    )
                }
        )

        // the picture, with its black bars cut out and filling the screen (or the whole of it), sliding left a little as the pane opens
        val exo = session?.player
        if (exo != null && session?.failed != true) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .offset { IntOffset((-videoSlide.toPx() * pane.value).toInt(), 0) }
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = videoFit.scaleX
                        scaleY = videoFit.scaleY
                        translationX = videoFit.translateXFraction * size.width
                        translationY = videoFit.translateYFraction * size.height
                    },
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.view_music_video_player, null) as PlayerView).apply {
                        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                        isClickable = false
                        isFocusable = false
                        // the crop works out the picture's real shape itself, so the view only stretches it
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                        player = exo
                        still.source = this
                        playerView = this
                    }
                },
                update = { v ->
                    v.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                    if (v.player !== exo) v.player = exo
                    v.alpha = if (session.hasFrame) 1f else 0f
                },
                onRelease = { v ->
                    v.player = null
                    still.source = null
                    playerView = null
                }
            )
        }

        // a soft ring while the picture is on its way, or when it froze waiting on the network
        VideoLoadingRing(
            visible = session != null && !session.failed && (!session.hasFrame || session.stalled),
            modifier = Modifier.align(Alignment.Center)
        )

        // with the pane open the picture dims a little
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = PaneDimAlpha * pane.value }
                .background(Color.Black)
        )

        // a darker top and bottom, so the controls and the line read over any picture
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.28f to Color.Transparent,
                        0.62f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.7f)
                    )
                )
        )

        // taps, double taps, drags
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(paneWidthPx, paneScale) {
                    detectTapGestures(
                        onTap = { offset ->
                            val open = pane.targetValue > 0.5f
                            if (paneHandleHit(offset.x, offset.y, size.width.toFloat(), size.height.toFloat(), paneWidthPx, open, this)) {
                                if (open) closePane() else openPane(VideoPane.LYRICS)
                            } else {
                                controlsShown = !controlsShown
                            }
                            touched()
                        },
                        onDoubleTap = { offset ->
                            seekBy(forward = offset.x > size.width / 2f)
                            touched()
                        }
                    )
                }
                .pointerInput(paneWidthPx, paneScale) {
                    val tracker = VelocityTracker()
                    var mode = PaneDrag.NONE
                    var horizontal = false
                    var totalX = 0f
                    var totalY = 0f
                    var startX = 0f
                    var startY = 0f
                    var pulled = 0f
                    detectDragGestures(
                        onDragStart = { offset ->
                            tracker.resetTracking()
                            totalX = 0f
                            totalY = 0f
                            pulled = 0f
                            startX = offset.x
                            startY = offset.y
                            mode = PaneDrag.UNDECIDED
                        },
                        onDrag = { change, amount ->
                            tracker.addPosition(change.uptimeMillis, change.position)
                            totalX += amount.x
                            totalY += amount.y
                            val width = size.width.toFloat()
                            val height = size.height.toFloat()
                            val travel = height * PaneDragShare
                            if (mode == PaneDrag.UNDECIDED) {
                                val open = pane.targetValue > 0.5f
                                mode = when {
                                    // sideways: the pane follows the finger, a drag left opens it and a drag right closes it
                                    abs(totalX) >= abs(totalY) -> {
                                        horizontal = true
                                        PaneDrag.PANE
                                    }
                                    // up or down on its bar, or its top strip while open
                                    open && paneHandleHit(startX, startY, width, height, paneWidthPx, true, this) -> PaneDrag.PANE
                                    // a drag up on the pane's side, while it's away, brings it up from the bottom
                                    !open && paneSide(startX, width, paneWidthPx) && totalY < 0f -> PaneDrag.PANE
                                    // a pull down closes full screen
                                    totalY > 0f -> PaneDrag.COLLAPSE
                                    else -> PaneDrag.NONE
                                }
                                if (mode == PaneDrag.PANE) startPaneDrag()
                            }
                            when (mode) {
                                PaneDrag.PANE -> {
                                    change.consume()
                                    if (horizontal) dragPaneBy(-amount.x / paneWidthPx) else dragPaneBy(-amount.y / travel)
                                }
                                PaneDrag.COLLAPSE -> {
                                    change.consume()
                                    pulled += amount.y
                                    if (pulled > pullPx) {
                                        mode = PaneDrag.NONE
                                        onClose()
                                    }
                                }
                                else -> Unit
                            }
                        },
                        onDragEnd = {
                            if (mode == PaneDrag.PANE) {
                                val tracked = tracker.calculateVelocity()
                                val travel = size.height * PaneDragShare
                                settlePane(if (horizontal) -tracked.x / paneWidthPx else -tracked.y / travel)
                            }
                            mode = PaneDrag.NONE
                        },
                        onDragCancel = {
                            if (mode == PaneDrag.PANE) settlePane(0f)
                            mode = PaneDrag.NONE
                        },
                    )
                }
        )

        // the line being sung, along the bottom, while the pane is away
        val lyricLines = (lyricsState as? MusicLyricsViewModel.State.Ready)?.lyrics?.lines.orEmpty()
        if (lyricLines.isNotEmpty()) {
            VideoModeBottomLine(
                lines = lyricLines,
                positionMs = lyricsPositionMs,
                controlsShown = controlsShown,
                paneProgress = pane.value,
            )
        }

        // the double-tap flash
        seekFlash?.let { (forward, seconds, _) ->
            Row(
                Modifier
                    .align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 56.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    if (forward) Icons.Default.FastForward else Icons.Default.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
                Text(
                    text = "$seconds s",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // the pane
        if (paneShown) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(paneWidth)
                    .fillMaxHeight()
                    .clipToBounds()
                    .graphicsLayer { translationX = (1f - pane.value) * size.width }
                    .background(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.2f to Color.Black.copy(alpha = 0.55f),
                            1f to Color.Black.copy(alpha = 0.82f)
                        )
                    )
                    .pointerInput(Unit) { detectTapGestures { } }
            ) {
                VideoPaneBackdrop(
                    progress = pane.value,
                    edgeColor = androidx.compose.ui.graphics.lerp(PaneEdgeColor, edges.right, 0.85f),
                    modifier = Modifier.fillMaxSize(),
                    screenWidth = frameWidth,
                    paneWidth = paneWidth,
                    videoSlide = videoSlide,
                    still = still.picture,
                )
                Column(Modifier.fillMaxSize().padding(start = 28.dp, end = 20.dp, top = 22.dp, bottom = 20.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModePill(stringResource(Res.string.music_np_open_lyrics), paneContent == VideoPane.LYRICS) {
                            paneContent = VideoPane.LYRICS
                        }
                        ModePill(stringResource(Res.string.music_np_queue), paneContent == VideoPane.QUEUE) {
                            paneContent = VideoPane.QUEUE
                        }
                        Spacer(Modifier.weight(1f))
                        ModeButton(Icons.Default.Close, stringResource(Res.string.action_close), 40.dp) { closePane() }
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        when (paneContent) {
                            VideoPane.LYRICS -> VideoModeLyricsList(
                                lines = (lyricsState as? MusicLyricsViewModel.State.Ready)?.lyrics?.lines.orEmpty(),
                                positionMs = lyricsPositionMs,
                                onSeek = { MusicPlayer.seekTo(it) },
                                modifier = Modifier.fillMaxSize()
                            )
                            VideoPane.QUEUE -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                SkinQueueBlock(
                                    SkinBlock.Queue(
                                        limit = 30,
                                        covers = true,
                                        coverSizeDp = 44f,
                                        color = null,
                                        artistColor = null,
                                        cornerDp = 10f,
                                        sizeSp = 16f,
                                    ),
                                    env,
                                    Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }

        // the little bar: up from the bottom of the pane's side to the top of the open pane
        VideoPaneBar(
            progress = pane.value,
            frameHeight = maxHeight,
            paneWidth = paneWidth,
            exclusion = !paneShown && !paneDragging,
        )

        // the controls
        AnimatedVisibility(controlsShown, enter = fadeIn(tween(200)), exit = fadeOut(tween(260))) {
            Box(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ModeButton(Icons.Default.KeyboardArrowDown, stringResource(Res.string.music_videomode_back), 44.dp) { onClose() }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = song?.title.orEmpty(),
                            color = Color.White,
                            fontFamily = MusicDisplay,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = song?.artist.orEmpty().withoutChannelHandles(),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (LocalConfiguration.current.screenWidthDp <= LocalConfiguration.current.screenHeightDp) {
                        ModeButton(Icons.Default.ScreenRotation, stringResource(Res.string.music_videomode_turn), 44.dp) {
                            MusicSettings.setVideoSideways(!MusicSettings.videoSideways.value)
                            touched()
                        }
                    }
                    ModeButton(Icons.Default.Lyrics, stringResource(Res.string.music_np_open_lyrics), 44.dp) {
                        if (pane.value > 0.5f && paneContent == VideoPane.LYRICS) closePane() else openPane(VideoPane.LYRICS)
                        touched()
                    }
                    ModeButton(Icons.Default.QueueMusic, stringResource(Res.string.music_np_queue), 44.dp) {
                        if (pane.value > 0.5f && paneContent == VideoPane.QUEUE) closePane() else openPane(VideoPane.QUEUE)
                        touched()
                    }
                    ModeButton(Icons.Default.MoreHoriz, stringResource(Res.string.music_shell_more), 44.dp) {
                        menuOpen = true
                        touched()
                    }
                }
                Row(
                    Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    ModeButton(Icons.Default.SkipPrevious, "", 56.dp) { MusicPlayer.previous(); touched() }
                    ModeButton(
                        if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        "",
                        76.dp,
                        iconSize = 40.dp
                    ) { MusicPlayer.toggle(); touched() }
                    ModeButton(Icons.Default.SkipNext, "", 56.dp) { MusicPlayer.next(); touched() }
                }
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(start = 28.dp, end = 28.dp, bottom = 14.dp)
                ) {
                    SkinProgressBlock(
                        SkinBlock.Progress(SkinProgressStyle.Line, null, null, true),
                        env,
                        Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (menuOpen) {
        DetailDialog {
            NpSheetHost(onDismiss = { menuOpen = false }) { close ->
                NpSheetHeader(title = song?.title.orEmpty(), subtitle = song?.artist?.withoutChannelHandles())
                Spacer(Modifier.height(10.dp))
                NpSheetRow(
                    icon = null,
                    title = stringResource(Res.string.music_videomode_fit),
                    detail = stringResource(Res.string.music_videomode_fit_detail),
                    checked = fit,
                    onClick = { fit = !fit },
                )
                NpSheetRow(
                    icon = null,
                    title = stringResource(Res.string.compose_player_speed),
                    detail = musicSpeedLabel(speedSound),
                    onClick = {
                        speedOpen = true
                        close()
                    },
                )
                NpSheetRow(
                    icon = null,
                    title = stringResource(Res.string.music_more_info),
                    detail = null,
                    onClick = {
                        infoOpen = true
                        close()
                    },
                )
                (if (heights.isEmpty()) QualityChoices else listOf(0) + heights).forEach { choice ->
                    NpSheetRow(
                        icon = null,
                        title = stringResource(Res.string.music_videomode_quality) + " · " +
                            if (choice == 0) stringResource(Res.string.music_videomode_quality_auto) else "${choice}p",
                        detail = if (choice == quality) stringResource(Res.string.music_videomode_quality_in_use) else null,
                        onClick = {
                            quality = choice
                            close()
                        },
                    )
                }
            }
        }
    }
    if (infoOpen && song != null) {
        DetailDialog { VideoSongInfoSheet(song = song, onDismiss = { infoOpen = false }) }
    }
    if (speedOpen) {
        DetailDialog { MusicSpeedSheet(onDismiss = { speedOpen = false }) }
    }
}

/** A round translucent button, at least 44 dp. */
@Composable
private fun ModeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp = 24.dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size.coerceAtLeast(44.dp))
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.4f))
            .semantics {
                role = Role.Button
                if (label.isNotEmpty()) contentDescription = label
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

/** A small tab: white with black text when it is the one showing. */
@Composable
private fun ModePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn44()
            .clip(CircleShape)
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.14f))
            .semantics { role = Role.Button }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

private fun Modifier.heightIn44(): Modifier = this.height(44.dp)

// the pane's running glide, and where a drag has it
private class PaneGlide {
    var job: Job? = null
    var dragValue = 0f
}

// what a drag is doing: still deciding its direction, moving the pane, pulling the player down, or nothing
private enum class PaneDrag { NONE, UNDECIDED, PANE, COLLAPSE }

// the bar's own touch zone, in frame px: along the bottom of the pane's side while it's away, along the top of it while open
private fun paneHandleHit(x: Float, y: Float, width: Float, height: Float, panePx: Float, open: Boolean, density: Density): Boolean {
    val left = width - panePx
    if (open) return x >= left && y < with(density) { PaneTopZone.toPx() }
    val centre = left + panePx / 2f
    return abs(x - centre) < with(density) { (PaneBarZoneWidth / 2).toPx() } &&
        y > height - with(density) { PaneBarZoneHeight.toPx() }
}

// a drag that starts on the pane's side is the one that can bring the pane up from its bar
private fun paneSide(x: Float, width: Float, panePx: Float): Boolean = x >= width - panePx
