package com.nuvio.app.cast

import android.app.Application
import android.util.Log
import com.nuvio.app.features.cast.CastHost
import com.nuvio.app.features.cast.CastLoad
import com.nuvio.app.features.cast.CastUi
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Android glue between [CastHost] and the shared [DlnaCast] UPnP AVTransport core for smart TVs
 * that expose a DLNA MediaRenderer. Discovery and the SOAP/HTTP work live in commonMain; only the
 * Android-side session state and polling loop stay here (the chooser dialog lives in CastController).
 */
internal object DlnaCastController {
    private const val TAG = "NuvioDLNA"

    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    @Volatile private var active: DlnaRenderer? = null
    @Volatile private var lastLive = false
    @Volatile private var pollingJob: Job? = null

    fun install(@Suppress("UNUSED_PARAMETER") app: Application) {
        // Android SSDP discovery gets the application context from MusicPrefs.applicationContext().
    }

    fun isActive(): Boolean = active != null

    fun discover(onComplete: (List<DlnaRenderer>) -> Unit) {
        scope.launch {
            val found: List<DlnaRenderer> = try {
                DlnaCast.discoverRenderers()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "SSDP discovery failed: ${error.message}")
                emptyList()
            }
            Log.i(TAG, "Discovered ${found.size} DLNA renderer(s)")
            onComplete(found)
        }
    }

    fun select(renderer: DlnaRenderer) {
        val previous = active
        if (previous != null && previous !== renderer) {
            scope.launch { DlnaCast.stop(previous) }
        }
        active = renderer
        lastLive = false
        CastHost.lastPositionMs = 0L
        CastHost.ui.value = CastUi(deviceName = renderer.name, message = "Connecting…")
        bindControls()
        startPolling(renderer)
    }

    fun load(request: CastLoad, mediaUrl: String, contentType: String): Boolean {
        val renderer = active ?: return false
        lastLive = request.live
        scope.launch {
            val setResult = DlnaCast.setAvTransportUri(renderer, mediaUrl, request.title, contentType)
            if (setResult.isFailure) {
                publishMessage("The TV refused this stream (${setResult.exceptionOrNull()?.message ?: "UPnP error"}).")
                return@launch
            }
            val play = DlnaCast.play(renderer)
            publishMessage(if (play.isFailure) "The TV loaded the stream but couldn't start playback." else null)
            if (play.isSuccess) CastHost.ui.value = CastHost.ui.value?.copy(playing = true, message = null)
        }
        return true
    }

    fun togglePlayback() {
        val renderer = active ?: return
        scope.launch {
            val playing = CastHost.ui.value?.playing == true
            val result = if (playing) DlnaCast.pause(renderer) else DlnaCast.play(renderer)
            if (result.isSuccess) CastHost.ui.value = CastHost.ui.value?.copy(playing = !playing)
        }
    }

    fun seekTo(positionMs: Long) {
        val renderer = active ?: return
        if (lastLive) return
        scope.launch {
            DlnaCast.seek(renderer, positionMs)
                .onFailure { Log.w(TAG, "DLNA seek failed: ${it.message}") }
        }
    }

    fun stop() {
        val renderer = active ?: return
        val current = CastHost.ui.value
        if (current != null) CastHost.lastPositionMs = current.positionMs
        active = null
        pollingJob?.cancel()
        pollingJob = null
        scope.launch { DlnaCast.stop(renderer) }
        CastHost.ui.value = null
        CastRelay.stop()
    }

    fun setVolume(value: Float) {
        val renderer = active ?: return
        if (renderer.renderingControlUrl == null) return
        scope.launch {
            DlnaCast.setVolume(renderer, value)
                .onSuccess { CastHost.ui.value = CastHost.ui.value?.copy(volume = value.coerceIn(0f, 1f)) }
        }
    }

    fun setMuted(muted: Boolean) {
        val renderer = active ?: return
        if (renderer.renderingControlUrl == null) return
        scope.launch {
            DlnaCast.setMuted(renderer, muted)
                .onSuccess { CastHost.ui.value = CastHost.ui.value?.copy(muted = muted) }
        }
    }

    private fun bindControls() {
        CastHost.togglePlayback = ::togglePlayback
        CastHost.seekTo = ::seekTo
        CastHost.stop = ::stop
        CastHost.setVolume = ::setVolume
        CastHost.setMuted = ::setMuted
        CastHost.selectAudio = {}
    }

    private fun startPolling(renderer: DlnaRenderer) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (active === renderer) {
                val status = DlnaCast.position(renderer)
                // The session may have ended or switched while the request was in flight.
                if (active !== renderer) break
                if (status != null) {
                    CastHost.ui.value = CastHost.ui.value?.copy(
                        positionMs = status.positionMs,
                        durationMs = status.durationMs,
                        playing = status.playing,
                        volume = status.volume ?: CastHost.ui.value?.volume ?: 1f,
                        muted = status.muted ?: CastHost.ui.value?.muted ?: false,
                    )
                    CastHost.lastPositionMs = status.positionMs
                } else if (CastHost.ui.value?.message == "Connecting…") {
                    publishMessage("Connected, waiting for the TV's playback status…")
                }
                delay(1_500)
            }
        }
    }

    private fun publishMessage(message: String?) {
        CastHost.ui.value = CastHost.ui.value?.copy(message = message)
    }
}
