package com.nuvio.tv.music

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.nuvio.tv.youtube.OneTubeStreamRefresh
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How often the picture is brought back to the song. */
internal const val VideoSyncTickMs = 250L

/** What one check of the picture against the song asks for. */
internal sealed interface VideoSyncStep {
    /** Play on at [rate], which is a touch off the song's own speed while a small gap closes. */
    data class Rate(val rate: Float) : VideoSyncStep

    /** Too far out for that: move the picture to [positionMs]. */
    data class Seek(val positionMs: Long) : VideoSyncStep
}

/** Decides how the picture gets back in step with the song. Kept apart from the player so it can be tested. */
internal object VideoSyncPlan {
    /** More than this out of step and the picture is moved instead of nudged. */
    const val HardSeekMs = 1_200L

    /** This close counts as in step. */
    const val SettledMs = 40L

    /** How far ahead of the song a seek may aim, to make up for the time the picture takes to load. */
    const val MaxLeadMs = 3_000L
    private const val CatchUpMs = 2_500f
    private const val MaxNudge = 0.12f

    fun step(
        picturePositionMs: Long,
        songPositionMs: Long,
        durationMs: Long,
        playing: Boolean,
        speed: Float,
        seekLatencyMs: Double
    ): VideoSyncStep {
        // the song's own intro or outro, past either end of the video: the picture just keeps playing
        if (durationMs <= 0L || songPositionMs !in 0..durationMs) return VideoSyncStep.Rate(speed)
        val drift = picturePositionMs - songPositionMs
        if (abs(drift) > HardSeekMs) {
            return VideoSyncStep.Seek(
                (songPositionMs + lead(playing, speed, seekLatencyMs)).coerceIn(0L, (durationMs - 1L).coerceAtLeast(0L))
            )
        }
        val nudge = if (!playing || abs(drift) < SettledMs) 0f else (-drift / CatchUpMs).coerceIn(-MaxNudge, MaxNudge)
        return VideoSyncStep.Rate(speed * (1f + nudge))
    }

    fun lead(playing: Boolean, speed: Float, seekLatencyMs: Double): Long =
        if (playing) (seekLatencyMs * speed).toLong().coerceIn(0L, MaxLeadMs) else 0L
}

/** Tells when a picture has been smaller than its video for long enough to look for better links. */
internal class VideoSharpness(private val patienceMs: Long = 6_000L) {
    private var poorSince: Long? = null

    /**
     * True when it is time. [bestHeight] is the tallest these links offer, or 0 when they are only the small file;
     * a video that has nothing taller is as sharp as it gets.
     */
    fun wantsBetter(nowMs: Long, shownHeight: Int, bestHeight: Int, playing: Boolean): Boolean {
        val poor = shownHeight in 1 until GoodHeight && (bestHeight == 0 || bestHeight >= GoodHeight)
        if (!poor || !playing) {
            poorSince = null
            return false
        }
        val since = poorSince ?: nowMs.also { poorSince = it }
        // the small file never gets any better by itself, so there is nothing to wait for
        return bestHeight == 0 || nowMs - since >= patienceMs
    }

    companion object {
        const val GoodHeight = 700
    }
}

/**
 * The picture of a song's music video, following the song. Its sound is switched off and it asks for no audio focus,
 * so the song keeps coming from [MusicPlayer] without a break when the video opens or closes. If the song is paused,
 * moved or skipped, the picture goes with it.
 */
@OptIn(UnstableApi::class)
internal class MusicVideoSession(context: Context, val videoId: String) {
    private val app = context.applicationContext

    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    /** True once the first picture has been drawn; until then the cover stays in front. */
    var hasFrame by mutableStateOf(false)
        private set

    var failed by mutableStateOf(false)
        private set

    /** Goes up when the picture broke and is worth another try; [start] is then to be called again. */
    var attempt by mutableIntStateOf(0)
        private set

    private var selector: DefaultTrackSelector? = null
    private var everySize = false

    /** A sharper picture being loaded behind the one on screen. */
    private var standby: ExoPlayer? = null
    private var standbyBroke = false
    private var upgrades = 0
    private var maxHeight = panelHeight(app)
    private var badSpells = 0
    private var released = false
    private var seekStartedAt = 0L
    private var seekLatencyMs = 1_000.0

    /**
     * Looks the video up and prepares its picture where the song is by then. Call it on the main thread, once and again
     * for each new [attempt].
     */
    suspend fun start() {
        dropStandby()
        player?.let { broken ->
            player = null
            hasFrame = false
            broken.release()
        }
        MusicTrace.note("video", "$videoId asked for, links ready=${MusicStreamResolver.cached(videoId)?.hasEverySize == true}")
        val stream = withContext(Dispatchers.IO) {
            runCatching { MusicStreamResolver.resolve(videoId, withVideo = true) }.getOrNull()
        }
        if (released) return
        if (stream == null) {
            failed = true
            return
        }
        val playing = MusicPlayer.isPlayingNow
        val startAt = MusicPlayer.videoPositionNowMs(videoId) +
            VideoSyncPlan.lead(playing, MusicSettings.playbackSpeed.value, seekLatencyMs)
        seekStartedAt = SystemClock.elapsedRealtime()
        val (exo, selector) = load(stream, startAt)
        this.selector = selector
        everySize = stream.hasEverySize
        player = exo
    }

    /**
     * Watches how sharp the picture is. When it stays small though the video has more, new links are looked up and
     * loaded behind it, and the picture changes over once they play. The song isn't touched. Runs until cancelled.
     */
    suspend fun keepSharp() {
        val sharpness = VideoSharpness()
        while (!released && upgrades < MaxUpgrades) {
            delay(1_000L)
            val exo = player ?: continue
            val wanted = hasFrame && sharpness.wantsBetter(
                nowMs = SystemClock.elapsedRealtime(),
                shownHeight = exo.videoSize.height,
                bestHeight = if (everySize) exo.tallestOffered().coerceAtMost(maxHeight).coerceAtLeast(1) else 0,
                playing = exo.isPlaying
            )
            if (!wanted) continue
            upgrades++
            MusicTrace.note("video", "$videoId looks small at ${exo.videoSize.height}, asking for better links")
            val changed = try {
                changeOver(exo)
            } finally {
                dropStandby()
            }
            MusicTrace.note("video", "$videoId sharper links took over=$changed")
            if (!changed) delay(UpgradePauseMs)
        }
    }

    private suspend fun changeOver(shown: ExoPlayer): Boolean {
        val stream = withContext(Dispatchers.IO) {
            if (everySize) MusicStreamResolver.forget(videoId)
            if (MusicStreamResolver.prepareVideo(videoId)) MusicStreamResolver.cached(videoId) else null
        } ?: return false
        if (released || player !== shown) return false
        // aimed a little ahead, so the song reaches this place about when the new picture has loaded
        val startAt = MusicPlayer.videoPositionNowMs(videoId) + StandbyLeadMs
        standbyBroke = false
        val (fresh, freshSelector) = load(stream, startAt)
        standby = fresh
        val ready = withTimeoutOrNull(StandbyWaitMs) {
            while (!standbyBroke && player === shown) {
                val place = MusicPlayer.videoPositionNowMs(videoId)
                if (fresh.playbackState == Player.STATE_READY && place >= startAt - VideoSyncTickMs) break
                delay(50L)
            }
            true
        } == true
        if (!ready || standbyBroke || released || player !== shown) return false
        standby = null
        selector = freshSelector
        everySize = true
        seekStartedAt = 0L
        player = fresh
        // the page lets go of the old one first
        withContext(NonCancellable) {
            delay(500L)
            shown.release()
        }
        return true
    }

    private fun dropStandby() {
        standby?.release()
        standby = null
    }

    private fun ExoPlayer.tallestOffered(): Int = currentTracks.groups
        .filter { it.type == C.TRACK_TYPE_VIDEO }
        .maxOfOrNull { group -> (0 until group.length).maxOfOrNull { group.getTrackFormat(it).height } ?: 0 } ?: 0

    /** A player for [stream], loading from [startAt] and not playing yet. */
    private fun load(stream: ResolvedMusicStream, startAt: Long): Pair<ExoPlayer, DefaultTrackSelector> {
        // Moves up to a sharper picture after two seconds of buffer instead of the usual ten.
        val selector = DefaultTrackSelector(app, AdaptiveTrackSelection.Factory(2_000, 20_000, 20_000, 0.8f))
        applyCap(selector)
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers)
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
            )
        val exo = ExoPlayer.Builder(app)
            .setTrackSelector(selector)
            // Starts sharp; the measured speed takes over with the first parts, so a slow connection still steps down.
            .setBandwidthMeter(DefaultBandwidthMeter.Builder(app).setInitialBitrateEstimate(StartBitrate).build())
            // In short ranges, like the songs: YouTube slows down or refuses one long request.
            .setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { MusicChunkedDataSource(http.createDataSource()) }))
            .build()
        exo.volume = 0f
        exo.playWhenReady = false
        // a seek lands on the exact moment, not the nearest keyframe before it
        exo.setSeekParameters(SeekParameters.EXACT)
        // a video shorter than the song starts over rather than freezing on its last frame
        exo.repeatMode = Player.REPEAT_MODE_ONE
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                hasFrame = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) MusicTrace.note("video", "$videoId shows ${size.width}x${size.height}")
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (exo === player && state == Player.STATE_READY && seekStartedAt != 0L) {
                    // learn how long a load takes on this connection, so the next seek aims that far ahead
                    val took = SystemClock.elapsedRealtime() - seekStartedAt
                    seekLatencyMs = seekLatencyMs * 0.6 + took * 0.4
                    seekStartedAt = 0L
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (exo === standby) {
                    standbyBroke = true
                    return
                }
                if (attempt >= MaxRenewals) {
                    failed = true
                    return
                }
                // YouTube refuses links now and then: new ones, from another of its clients, carry on where the song is
                val refused = generateSequence<Throwable>(error) { it.cause }.take(10)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .any { it.responseCode == 403 || it.responseCode == 410 }
                if (refused) OneTubeStreamRefresh.refuseClientOf(videoId)
                MusicStreamResolver.forget(videoId)
                attempt++
            }
        })
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                // a picture sharper than this TV can keep up with is worse than full HD
                if (maxHeight <= FullHd || elapsedMs <= 0L) return
                if (droppedFrames * 1_000L / elapsedMs < 6L) return
                if (++badSpells < 2) return
                MusicTrace.note("video", "$videoId drops frames above full HD")
                maxHeight = FullHd
                applyCap(selector)
            }
        })
        exo.setMediaItem(MediaItem.fromUri(stream.url), startAt.coerceAtLeast(0L))
        exo.prepare()
        return exo to selector
    }

    private fun applyCap(selector: DefaultTrackSelector) {
        selector.setParameters(
            selector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setMaxVideoSize(Int.MAX_VALUE, maxHeight)
                .setMaxVideoBitrate(30_000_000)
                .clearViewportSizeConstraints()
        )
    }

    /** Brings the picture to where the song is. Run on the main thread, a few times a second. */
    fun sync(songPlaying: Boolean, visible: Boolean) {
        val exo = player ?: return
        val shouldPlay = songPlaying && visible
        if (exo.playWhenReady != shouldPlay) exo.playWhenReady = shouldPlay
        if (!visible || exo.playbackState == Player.STATE_IDLE) return
        val now = SystemClock.elapsedRealtime()
        // waiting for data: seeking again now throws away what is on its way, which freezes the picture
        if (exo.playbackState == Player.STATE_BUFFERING) {
            if (seekStartedAt == 0L || now - seekStartedAt <= SeekGiveUpMs) return
            seekStartedAt = 0L
        }
        val step = VideoSyncPlan.step(
            picturePositionMs = exo.currentPosition,
            songPositionMs = MusicPlayer.videoPositionNowMs(videoId),
            durationMs = exo.duration,
            playing = shouldPlay,
            speed = MusicSettings.playbackSpeed.value,
            seekLatencyMs = seekLatencyMs
        )
        when (step) {
            is VideoSyncStep.Seek -> {
                seekStartedAt = now
                exo.seekTo(step.positionMs)
                setRate(exo, MusicSettings.playbackSpeed.value)
            }
            is VideoSyncStep.Rate -> setRate(exo, step.rate)
        }
    }

    private fun setRate(exo: ExoPlayer, rate: Float) {
        if (abs(exo.playbackParameters.speed - rate) < 0.004f) return
        exo.playbackParameters = PlaybackParameters(rate)
    }

    fun release() {
        released = true
        dropStandby()
        player?.release()
        player = null
    }

    private companion object {
        /** A seek still loading by now is given up on, so the next check may try again. */
        const val SeekGiveUpMs = 9_000L
        const val MaxRenewals = 2
        const val MaxUpgrades = 3

        /** After an upgrade that didn't work out, the next is left this long. */
        const val UpgradePauseMs = 20_000L
        const val StandbyLeadMs = 3_000L
        const val StandbyWaitMs = 15_000L
        const val FullHd = 1080
        const val StartBitrate = 25_000_000L

        /** The tallest picture worth asking for: what the screen itself can show, full HD at least, 4K at most. */
        fun panelHeight(context: Context): Int {
            if (MusicLowMemoryGraphics) return FullHd
            val screen = runCatching {
                context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
            }.getOrNull()
            return minOf(screen?.physicalWidth ?: 0, screen?.physicalHeight ?: 0).coerceIn(FullHd, 2160)
        }
    }
}
