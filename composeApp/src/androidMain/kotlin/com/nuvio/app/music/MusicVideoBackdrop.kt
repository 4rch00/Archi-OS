package com.nuvio.app.music

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.app.R
import com.nuvio.app.music.engine.data.model.Song
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** How long a song has to stay before its video starts, so skipping through songs does not start a decoder for each. */
private const val VideoSettleMs = 700L

/** How often the reflection under the player takes a new grab of the video's picture. */
private const val HeroFrameEveryMs = 100L

/** The player's own picture is shown large, so it asks for full HD; weaker phones step down at once. */
private const val AutoCap = 1080
private const val LowCap = 720

/** More than this out of step with the song and the picture is moved to the song's place. */
private const val HardSeekMs = 1_200L

/** This close counts as in step, so the picture plays at the song's own speed. */
private const val SettledMs = 40L

/** A gap this long is closed by playing a little faster or slower, never by more than [MaxNudge]; no seek, no stall. */
private const val CatchUpMs = 2_500f
private const val MaxNudge = 0.12f

/** A seek that has not finished loading by now is forgotten, so the next tick may try again. */
private const val SeekGiveUpMs = 9_000L

/** How far ahead of the song a seek may aim to make up for the time the picture takes to load. */
private const val MaxLeadMs = 3_000L

/** How often the picture is brought back to the song. */
internal const val VideoSyncTickMs = 250L

private const val VideoUserAgent =
    "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

/**
 * A muted copy of a song's music video that follows the song. It has its own player with the sound switched off and
 * its audio track disabled, so the song keeps coming from [MusicPlayer] and nothing here asks for audio focus. The
 * picture is kept in step with the song's position; if the song is paused or skipped the picture goes with it.
 */
internal class MusicVideoSession(context: Context, val videoId: String, capHeight: Int) {
    private val app = context.applicationContext

    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    /** True once the first picture has been drawn; until then the cover stays in front. */
    var hasFrame by mutableStateOf(false)
        private set

    /** True when the picture froze after it had started. */
    var stalled by mutableStateOf(false)
        private set

    var failed by mutableStateOf(false)
        private set

    private var released = false
    private var started = false
    private var seekStartedAt = 0L
    private var seekLatencyMs = 600.0
    private var selector: DefaultTrackSelector? = null

    /** The tallest picture this session may use, in pixels of height. */
    var capHeight: Int = capHeight
        private set

    /** Changes how sharp the picture may be while it keeps playing: the player cover is content with 720, full screen asks for more. */
    fun setCap(height: Int) {
        capHeight = height
        selector?.let { it.setParameters(it.buildUponParameters().setMaxVideoSize(Int.MAX_VALUE, height).clearViewportSizeConstraints()) }
    }

    /**
     * Looks the video up and prepares the picture. The InnertubeX stream comes first; when it gives no first picture in
     * time, or the player fails on it before that, the usual lookup takes over. Call it once; it returns when the
     * player is ready to be shown.
     */
    suspend fun start(startMs: Long = 0L) {
        // shared by the cover and full screen: whoever asks first starts it
        if (started) return
        started = true
        val startAt = startMs.coerceAtLeast(0L)
        val direct = withContext(Dispatchers.IO) {
            runCatching { MusicInnertubeXStreams.resolveVideo(videoId, capHeight) }.getOrNull()
        }
        if (released) return
        val selector = DefaultTrackSelector(app, AdaptiveTrackSelection.Factory(2_000, 20_000, 20_000, 0.8f)).apply {
            setParameters(
                buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setMaxVideoSize(Int.MAX_VALUE, capHeight)
                    .setMaxVideoBitrate(20_000_000)
                    .clearViewportSizeConstraints()
            )
        }
        this.selector = selector
        if (direct != null) {
            val picture = openDirect(direct, selector, startAt)
            if (released) {
                picture?.release()
                return
            }
            if (picture != null) {
                player = picture
                return
            }
        }
        val stream = withContext(Dispatchers.IO) {
            runCatching { MusicStreamResolver.resolve(videoId, withVideo = true) }.getOrNull()
        }
        if (released) return
        if (stream == null) {
            failed = true
            return
        }
        val http = musicVideoHttpFactory(stream.headers, VideoUserAgent)
        val exo = newPlayer(selector, http, null)
        // a seek is timed from here, so the first one learns how long a load takes
        seekStartedAt = SystemClock.elapsedRealtime()
        exo.setMediaItem(MediaItem.fromUri(stream.url), startAt)
        exo.prepare()
        if (released) {
            exo.release()
            return
        }
        player = exo
    }

    /** The InnertubeX picture, or null when it gives no first frame within [MusicVideoFirstFrameMs]. */
    private suspend fun openDirect(stream: MusicVideoStream, selector: DefaultTrackSelector, startAt: Long): ExoPlayer? {
        val userAgent = stream.headers["User-Agent"]?.takeIf { it.isNotBlank() } ?: VideoUserAgent
        val http = musicVideoHttpFactory(stream.headers, userAgent)
        val source = musicVideoMediaSource(stream, http) ?: return null
        val firstFrame = CompletableDeferred<Boolean>()
        val exo = newPlayer(selector, http, firstFrame)
        seekStartedAt = SystemClock.elapsedRealtime()
        exo.setMediaSource(source, startAt)
        exo.prepare()
        if (withTimeoutOrNull(MusicVideoFirstFrameMs) { firstFrame.await() } == true) return exo
        exo.release()
        Log.i("MusicVideo", "InnertubeX picture gave no first frame; using the usual lookup")
        return null
    }

    /**
     * A muted player for the picture. [firstFrame], when given, hears how the picture starts: true on its first frame,
     * false on an error before that, so the caller can try another source. Later errors are the player's own.
     */
    private fun newPlayer(
        selector: DefaultTrackSelector,
        http: DefaultHttpDataSource.Factory,
        firstFrame: CompletableDeferred<Boolean>?,
    ): ExoPlayer =
        ExoPlayer.Builder(app)
            .setTrackSelector(selector)
            // in short ranges, like the songs: YouTube slows down or refuses one long request
            .setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { MusicChunkedDataSource(http.createDataSource()) }))
            // on Wi-Fi it starts sharp; the measured speed takes over with the first parts
            .setBandwidthMeter(
                DefaultBandwidthMeter.Builder(app)
                    .setInitialBitrateEstimate(C.NETWORK_TYPE_WIFI, 25_000_000L)
                    .setInitialBitrateEstimate(C.NETWORK_TYPE_ETHERNET, 25_000_000L)
                    .build()
            )
            .build()
            .apply {
                volume = 0f
                playWhenReady = false
                // a seek lands on the exact moment, not the nearest keyframe before it
                setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                // a video shorter than the song starts over rather than freezing on its last frame
                repeatMode = Player.REPEAT_MODE_ONE
                addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(size: VideoSize) {
                        if (size.height > 0) MusicTrace.note("video", "$videoId shows ${size.width}x${size.height}")
                    }

                    override fun onRenderedFirstFrame() {
                        hasFrame = true
                        firstFrame?.complete(true)
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        stalled = hasFrame && state == Player.STATE_BUFFERING
                        if (state == Player.STATE_READY && seekStartedAt != 0L) {
                            // learn how long a seek takes on this connection, so the next one aims that far ahead
                            val took = SystemClock.elapsedRealtime() - seekStartedAt
                            seekLatencyMs = seekLatencyMs * 0.6 + took * 0.4
                            seekStartedAt = 0L
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        if (firstFrame != null && !firstFrame.isCompleted) {
                            firstFrame.complete(false)
                            return
                        }
                        failed = true
                    }
                })
            }

    /** Brings the picture to where the song is. Run on the main thread, a few times a second. */
    fun sync(songPositionMs: Long, songPlaying: Boolean, speed: Float, visible: Boolean) {
        val exo = player ?: return
        val shouldPlay = songPlaying && visible
        if (exo.playWhenReady != shouldPlay) exo.playWhenReady = shouldPlay
        if (exo.playbackState == Player.STATE_IDLE) return
        val duration = exo.duration
        if (duration <= 0L) {
            setRate(exo, speed)
            return
        }
        // the song's own intro or outro, past either end of the video: the picture just keeps playing
        if (songPositionMs !in 0..duration) {
            setRate(exo, speed)
            return
        }
        val now = SystemClock.elapsedRealtime()
        // waiting for data after a seek or a slowdown: seeking again now throws away what is on its way, which freezes the picture
        if (exo.playbackState == Player.STATE_BUFFERING) {
            if (seekStartedAt != 0L && now - seekStartedAt > SeekGiveUpMs) seekStartedAt = 0L
            return
        }
        val drift = exo.currentPosition - songPositionMs
        if (abs(drift) > HardSeekMs) {
            // aimed ahead by however long the last seeks took to load, so it lands in step instead of behind
            val lead = if (shouldPlay) (seekLatencyMs * speed).toLong().coerceIn(0L, MaxLeadMs) else 0L
            seekStartedAt = now
            exo.seekTo((songPositionMs + lead).coerceAtMost(duration - 1L))
            setRate(exo, speed)
            return
        }
        // a small gap closes by playing a touch faster or slower: no seek, no stall
        val nudge = if (!shouldPlay || abs(drift) < SettledMs) 0f else (-drift / CatchUpMs).coerceIn(-MaxNudge, MaxNudge)
        setRate(exo, speed * (1f + nudge))
    }

    private fun setRate(exo: ExoPlayer, rate: Float) {
        if (abs(exo.playbackParameters.speed - rate) < 0.004f) return
        exo.playbackParameters = PlaybackParameters(rate)
    }

    fun release() {
        released = true
        player?.release()
        player = null
    }
}

/**
 * One session per music video, shared by everything that shows it: the player's cover and full screen use the same
 * muted picture, so opening full screen starts nothing new. The last one to let go releases it.
 */
internal object MusicVideoSessions {
    private class Entry(val session: MusicVideoSession) {
        var users = 0
    }

    private val entries = HashMap<String, Entry>()

    @Synchronized
    fun acquire(context: Context, videoId: String, capHeight: Int): MusicVideoSession {
        val entry = entries.getOrPut(videoId) { Entry(MusicVideoSession(context, videoId, capHeight)) }
        entry.users++
        return entry.session
    }

    @Synchronized
    fun release(session: MusicVideoSession) {
        val entry = entries[session.videoId] ?: return
        if (entry.session !== session) return
        entry.users--
        if (entry.users <= 0) {
            entries.remove(session.videoId)
            session.release()
        }
    }
}

/** True when a music video may play now: the setting allows it and, on Wi-Fi only, the connection is not metered. */
private fun videoAllowed(context: Context, mode: String): Boolean = when (mode) {
    "always" -> true
    "wifi" -> runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager != null && !manager.isActiveNetworkMetered
    }.getOrDefault(false)
    else -> false
}

/**
 * The song's music video drawn over its cover in the player, muted and kept in step with the song. The cover stays
 * until the first picture, so nothing flashes; it waits a moment after a song starts, so skipping through songs
 * starts no decoders, and it stops with the app in the background.
 */
@Composable
internal fun MusicVideoBackdrop(
    video: Song?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    /** True shows the whole picture with room round it; false fills the area. */
    fit: Boolean = false,
    /** Told when the video's picture is up over the cover, and when it is gone again. */
    onShowingChange: (Boolean) -> Unit = {},
    /** True keeps [MusicHeroVideo.frame] fresh with a small grab of the picture, for the reflection under the player. */
    publishFrames: Boolean = false,
    /** How far the picture dissolves into what is behind it at its top and bottom edges. */
    fadeTop: Dp = 0.dp,
    fadeBottom: Dp = 0.dp,
) {
    if (video == null) return
    val context = LocalContext.current
    // it never starts by itself: only the video asked for in the More sheet plays here
    val requested by MusicHeroVideo.requested.collectAsState()
    if (requested != video.videoId) return

    var settledId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(video.videoId) {
        settledId = null
        delay(VideoSettleMs)
        settledId = video.videoId
    }
    if (settledId != video.videoId) return

    val lowRam = remember(context) {
        runCatching { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }.getOrDefault(false)
    }
    val session = remember(video.videoId) { MusicVideoSessions.acquire(context, video.videoId, if (lowRam) LowCap else AutoCap) }
    DisposableEffect(session) { onDispose { MusicVideoSessions.release(session) } }
    LaunchedEffect(session) { session.start(MusicPlayer.videoPositionNowMs(video.videoId)) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }

    val speed by MusicSettings.playbackSpeed.collectAsState()
    val playing by rememberUpdatedState(isPlaying)
    val visible by rememberUpdatedState(resumed)
    val currentSpeed by rememberUpdatedState(speed)
    LaunchedEffect(session) {
        while (true) {
            session.sync(MusicPlayer.videoPositionNowMs(video.videoId), playing, currentSpeed, visible)
            delay(VideoSyncTickMs)
        }
    }

    val showing = session.hasFrame && !session.failed
    val onShowing by rememberUpdatedState(onShowingChange)
    LaunchedEffect(showing) { onShowing(showing) }
    DisposableEffect(session) { onDispose { onShowing(false) } }

    val exo = session.player
    if (exo == null || session.failed) return
    // the picture comes up slowly over the cover instead of switching on
    val fadeIn by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (session.hasFrame) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "heroVideoFade"
    )
    var heroView by remember { mutableStateOf<PlayerView?>(null) }
    // the reflection under the player takes a small grab of the picture a few times a second, so it moves with it
    val grabbing = publishFrames && showing
    LaunchedEffect(grabbing, heroView) {
        val view = heroView
        if (!grabbing || view == null) return@LaunchedEffect
        while (true) {
            val texture = view.videoSurfaceView as? android.view.TextureView
            if (texture != null && texture.isAvailable && texture.width > 0 && texture.height > 0) {
                val bitmap = texture.getBitmap(texture.width / 8, texture.height / 8)
                if (bitmap != null) MusicHeroVideo.putFrame(bitmap.asImageBitmap())
            }
            delay(HeroFrameEveryMs)
        }
    }
    DisposableEffect(publishFrames) { onDispose { if (publishFrames) MusicHeroVideo.putFrame(null) } }
    val density = LocalDensity.current
    val fadeTopPx = with(density) { fadeTop.toPx() }
    val fadeBottomPx = with(density) { fadeBottom.toPx() }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val picture = (LayoutInflater.from(ctx).inflate(R.layout.view_music_video_player, null) as PlayerView).apply {
                setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                isClickable = false
                isFocusable = false
                resizeMode = if (fit) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                player = exo
                heroView = this
            }
            // the layout dissolves the picture's top and bottom edges into the page behind it
            MusicFadeEdgeLayout(ctx).apply {
                addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        },
        update = { layout ->
            layout.setFades(fadeTopPx, fadeBottomPx)
            val view = layout.getChildAt(0) as PlayerView
            view.resizeMode = if (fit) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            if (view.player !== exo) view.player = exo
            // the picture shows only once it has one, so the cover is never replaced by a black box
            view.alpha = fadeIn
        },
        onRelease = { layout -> (layout.getChildAt(0) as? PlayerView)?.player = null }
    )
}
