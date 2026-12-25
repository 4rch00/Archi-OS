package com.nuvio.tv.ui.components.fourcorners

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import com.nuvio.tv.R
import com.nuvio.tv.core.sound.UiSoundPlayer
import kotlinx.coroutines.delay

internal interface FourCornersAudioEngine {
    fun setVolume(left: Float, right: Float)
    fun prepareAsync(onPrepared: () -> Unit, onCompleted: () -> Unit, onError: () -> Unit)
    fun seekTo(positionMs: Int)
    fun start()
    fun stop()
    fun release()
}

/** One packaged Horizon.m4a, mixed as a short UI/sonification sound without taking audio focus. */
private class HorizonMediaPlayerEngine(context: Context) : FourCornersAudioEngine {
    private val appContext = context.applicationContext
    private var player: MediaPlayer? = null
    private var volumeLeft = 1f
    private var volumeRight = 1f
    private var released = false
    private var errorCallback: (() -> Unit)? = null
    private var noisyReceiverRegistered = false
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                errorCallback?.invoke()
            }
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(noisyReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(noisyReceiver, filter)
            }
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { appContext.unregisterReceiver(noisyReceiver) }
    }

    override fun setVolume(left: Float, right: Float) {
        volumeLeft = left.coerceIn(0f, 1f)
        volumeRight = right.coerceIn(0f, 1f)
        runCatching { player?.setVolume(volumeLeft, volumeRight) }
    }

    override fun prepareAsync(onPrepared: () -> Unit, onCompleted: () -> Unit, onError: () -> Unit) {
        if (released) return
        errorCallback = onError
        registerNoisyReceiver()
        runCatching {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            appContext.resources.openRawResourceFd(R.raw.horizon).use { fd ->
                mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            mp.setOnPreparedListener {
                if (released) return@setOnPreparedListener
                mp.setVolume(volumeLeft, volumeRight)
                onPrepared()
            }
            mp.setOnCompletionListener {
                if (!released) onCompleted()
            }
            mp.setOnErrorListener { _, _, _ ->
                if (!released) onError()
                true
            }
            mp.prepareAsync()
        }.onFailure {
            runCatching { player?.release() }
            player = null
            if (!released) onError()
        }
    }

    override fun seekTo(positionMs: Int) {
        checkNotNull(player).seekTo(positionMs.coerceAtLeast(0))
    }

    override fun start() {
        checkNotNull(player).start()
    }

    override fun stop() {
        runCatching { player?.stop() }
    }

    override fun release() {
        if (released) return
        released = true
        errorCallback = null
        unregisterNoisyReceiver()
        runCatching { player?.release() }
        player = null
    }
}

/**
 * One-shot splash audio state machine. It is prepared asynchronously and synchronized to the
 * same monotonic visual start timestamp; if preparation arrives late it seeks to the matching
 * visual position, and if the cue is already too late it is skipped instead of restarted.
 */
internal class FourCornersSplashAudioController(
    private val engineFactory: () -> FourCornersAudioEngine,
    private val clockNanos: () -> Long,
    private val soundAllowed: () -> Boolean,
    private val appVolume: () -> Float,
    private val systemMuted: () -> Boolean,
    private val otherAudioActive: () -> Boolean = { false },
    private val maxLateSyncMs: Long = 1_500L,
    private val seekThresholdMs: Long = 40L,
    private val onEvent: (String) -> Unit = {}
) {
    private enum class State { IDLE, PREPARING, PLAYING, FINISHED }

    private var state = State.IDLE
    private var engine: FourCornersAudioEngine? = null
    private var visualStartNanos = 0L
    private var baseVolume = 0f
    private var startedPlayback = false
    private var fadeGeneration = 0

    /** Starts preparation at most once for this splash. A second call is a no-op. */
    fun startOnce(visualStartNanos: Long) {
        if (state != State.IDLE) return
        this.visualStartNanos = visualStartNanos
        if (!soundAllowed()) {
            onEvent("silent: app sound preference is off")
            state = State.FINISHED
            return
        }
        val volume = appVolume().coerceIn(0f, 1f)
        if (volume <= 0f) {
            onEvent("silent: app sound volume is zero")
            state = State.FINISHED
            return
        }
        if (systemMuted()) {
            onEvent("silent: system media stream is muted")
            state = State.FINISHED
            return
        }
        if (otherAudioActive()) {
            onEvent("silent: another audio playback is active")
            state = State.FINISHED
            return
        }
        baseVolume = volume
        state = State.PREPARING
        val created = runCatching { engineFactory() }.getOrNull()
        if (created == null) {
            state = State.FINISHED
            return
        }
        engine = created
        created.setVolume(volume, volume)
        runCatching {
            created.prepareAsync(
                onPrepared = { handlePrepared() },
                onCompleted = { handleCompleted() },
                onError = { handleError() }
            )
        }.onFailure { handleError() }
    }

    private fun handlePrepared() {
        if (state != State.PREPARING) return
        if (!soundAllowed() || systemMuted() || otherAudioActive()) {
            onEvent("cancelled before start: preference, mute or other audio changed")
            releaseNow(stopPlayback = false)
            return
        }
        val elapsedMs = ((clockNanos() - visualStartNanos) / 1_000_000L).coerceAtLeast(0L)
        if (elapsedMs >= maxLateSyncMs) {
            // The rise has already passed: skip the late cue rather than restart it.
            onEvent("late cue skipped at ${elapsedMs}ms")
            releaseNow(stopPlayback = false)
            return
        }
        val activeEngine = engine ?: run {
            state = State.FINISHED
            return
        }
        val currentVolume = appVolume().coerceIn(0f, 1f).coerceAtMost(baseVolume)
        if (currentVolume <= 0f) {
            releaseNow(stopPlayback = false)
            return
        }
        baseVolume = currentVolume
        try {
            if (elapsedMs > seekThresholdMs) activeEngine.seekTo(elapsedMs.toInt())
            activeEngine.setVolume(currentVolume, currentVolume)
            activeEngine.start()
        } catch (failure: Exception) {
            onEvent("start failed: " + failure.javaClass.simpleName)
            handleError()
            return
        }
        if (state != State.PREPARING) return
        startedPlayback = true
        state = State.PLAYING
        onEvent("started synced at ${elapsedMs}ms volume=${"%.2f".format(currentVolume)}")
    }

    private fun handleCompleted() {
        releaseNow(stopPlayback = false)
    }

    private fun handleError() {
        onEvent("engine error or audio loss; released")
        releaseNow(stopPlayback = false)
    }

    /** Immediate cancel/release (disposal, background, or failure). Never restarts. */
    fun cancel() {
        fadeGeneration++
        releaseNow(stopPlayback = true)
    }

    /**
     * Short fade-out for early splash dismissal. Disposal/cancel still releases immediately.
     */
    suspend fun fadeOutAndCancel(durationMs: Long = 120L) {
        val activeEngine = engine
        if (activeEngine == null || !startedPlayback) {
            cancel()
            return
        }
        val token = ++fadeGeneration
        state = State.FINISHED
        val steps = 4
        val stepMs = (durationMs / steps).coerceAtLeast(1L)
        for (step in 1..steps) {
            delay(stepMs)
            if (fadeGeneration != token) return
            val factor = 1f - step.toFloat() / steps
            runCatching { activeEngine.setVolume(baseVolume * factor, baseVolume * factor) }
        }
        if (fadeGeneration != token) return
        engine = null
        startedPlayback = false
        runCatching { activeEngine.stop() }
        runCatching { activeEngine.release() }
    }

    private fun releaseNow(stopPlayback: Boolean) {
        fadeGeneration++
        state = State.FINISHED
        val activeEngine = engine
        engine = null
        if (activeEngine != null) {
            if (stopPlayback && startedPlayback) {
                runCatching { activeEngine.stop() }
            }
            runCatching { activeEngine.release() }
        }
        startedPlayback = false
    }
}

/** Production controller wiring the shared Horizon.m4a to the existing app sound preferences. */
internal fun createFourCornersSplashAudioController(context: Context): FourCornersSplashAudioController {
    val appContext = context.applicationContext
    val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    return FourCornersSplashAudioController(
        engineFactory = { HorizonMediaPlayerEngine(appContext) },
        clockNanos = { System.nanoTime() },
        soundAllowed = { UiSoundPlayer.enabled },
        appVolume = { UiSoundPlayer.volume },
        systemMuted = {
            val am = audioManager ?: return@FourCornersSplashAudioController true
            runCatching {
                am.isStreamMute(AudioManager.STREAM_MUSIC) ||
                    am.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0
            }.getOrDefault(true)
        },
        otherAudioActive = {
            runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)
        },
        onEvent = { message ->
            runCatching { android.util.Log.i("FourCornersSplashAudio", message) }
        }
    )
}
