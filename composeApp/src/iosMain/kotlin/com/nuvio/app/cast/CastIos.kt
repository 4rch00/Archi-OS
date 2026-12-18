package com.nuvio.app.cast

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.cast.CastHost
import com.nuvio.app.features.cast.CastLoad
import com.nuvio.app.features.cast.CastUi
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController

/**
 * Installs the Cast host hooks for iOS: DLNA/UPnP discovery and casting to MediaRenderers on the
 * local network, plus Google Cast (Chromecast) when the Cast SDK bridge is registered by the Swift
 * app (`GoogleCastBridgeImpl`). The shared [DlnaCast] core does the description fetching and SOAP
 * work over Ktor, so once a TV or Chromecast is chosen the shared player's cast overlay and
 * controls work on iOS too.
 *
 * Loopback / phone-local streams and streams needing provider headers are relayed over the phone's
 * Wi-Fi address by [IosCastRelay] for both DLNA TVs and Chromecast; plain public http(s) links are
 * handed to the device directly.
 */
fun installIosCastHost() {
    if (CastHost.chooser != null) return
    val controller = IosDlnaCast
    CastHost.chooser = { controller.showChooser() }
    CastHost.load = { request -> controller.load(request) }
    CastHost.togglePlayback = { controller.togglePlayback() }
    CastHost.seekTo = { positionMs -> controller.seekTo(positionMs) }
    CastHost.stop = { controller.stop() }
    CastHost.setVolume = { value -> controller.setVolume(value) }
    CastHost.setMuted = { muted -> controller.setMuted(muted) }
    CastHost.selectAudio = { trackId -> controller.selectAudio(trackId) }
    CastHost.shareLocalManifest = { videoId, manifest, userAgent ->
        controller.shareLocalManifest(videoId, manifest, userAgent)
    }
}

/**
 * iOS glue between [CastHost] and the shared [DlnaCast] UPnP AVTransport core (and the Swift
 * Google Cast bridge), mirroring the Android `CastController` / `DlnaCastController` pair.
 * State lives here; the TV picker is a pair of native `UIAlertController` alerts (searching, then
 * choose / rescan) and offers Chromecast beside the DLNA TVs when the Cast SDK is available.
 *
 * Only one target is active at a time. Selecting a Cast device stops DLNA and the relay; selecting
 * a DLNA renderer ends any Cast session. While casting to Chromecast, `CastHost.ui` is driven by
 * state JSON reported from Swift, and link resolution / relay preparation still happen here.
 */
private object IosDlnaCast {
    private const val CAST_LOG_TAG = "NuvioCast"

    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    /** Serialises relay preparation/stop decisions with stale-load cleanup (stop/select flip [loadGeneration]). */
    private val relayMutex = Mutex()
    private val castStateJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @kotlin.concurrent.Volatile private var active: DlnaRenderer? = null

    /** True from the moment a Chromecast is picked (or resumed) until its session ends. */
    @kotlin.concurrent.Volatile private var googleCastActive = false

    /** Set while Kotlin is tearing the Cast session down so late state ticks are ignored. */
    @kotlin.concurrent.Volatile private var googleCastStopping = false
    @kotlin.concurrent.Volatile private var lastLive = false
    @kotlin.concurrent.Volatile private var loadGeneration: Long = 0L

    /** A load problem found on the Kotlin side (e.g. uncastable link), kept across Swift state ticks. */
    @kotlin.concurrent.Volatile private var localCastMessage: String? = null

    private var loadJob: Job? = null
    private var pollingJob: Job? = null
    private var discoveryJob: Job? = null

    // Alerts and their presentation state are only touched on the main thread.
    private var chooserAlert: UIAlertController? = null
    private var listenerBoundTo: NuvioGoogleCastBridge? = null

    private val googleCastListener = object : NuvioGoogleCastListener {
        override fun onConnecting(deviceName: String) {
            switchToGoogleCast()
        }

        override fun onStateChanged(stateJson: String) {
            onGoogleCastState(stateJson)
        }

        override fun onSessionEnded(deviceName: String, message: String?) {
            onGoogleCastEnded(message)
        }
    }

    private fun castBridge(): NuvioGoogleCastBridge? {
        val bridge = NuvioGoogleCastBridgeRegistry.bridge ?: return null
        if (listenerBoundTo !== bridge) {
            listenerBoundTo = bridge
            bridge.setListener(listener = googleCastListener)
        }
        return bridge
    }

    private fun googleCastAvailable(): Boolean = castBridge()?.isAvailable() == true

    private fun openChromecastPicker() {
        val bridge = castBridge() ?: return
        if (!bridge.isAvailable()) return
        bridge.showDevicePicker()
    }

    fun showChooser() {
        discoveryJob?.cancel()
        // A new search replaces any picker that is still up.
        val existing = chooserAlert
        val existingPresenter = existing?.presentingViewController
        if (existing != null && existingPresenter != null) {
            existing.dismissViewControllerAnimated(flag = false, completion = null)
            chooserAlert = null
        }
        val presenter = existingPresenter ?: topViewController() ?: return
        val chromecastAvailable = googleCastAvailable()
        val searching = UIAlertController.alertControllerWithTitle(
            "Searching for TVs…",
            if (chromecastAvailable) {
                "Looking for Samsung, LG, and other DLNA TVs and Chromecast devices on your Wi-Fi."
            } else {
                "Looking for Samsung, LG, and other DLNA TVs on your Wi-Fi."
            },
            UIAlertControllerStyleAlert,
        )
        var cancelled = false
        if (chromecastAvailable) {
            searching.addAction(
                UIAlertAction.actionWithTitle("Chromecast", UIAlertActionStyleDefault) {
                    cancelled = true
                    if (chooserAlert === searching) chooserAlert = null
                    discoveryJob?.cancel()
                    openChromecastPicker()
                },
            )
        }
        searching.addAction(
            UIAlertAction.actionWithTitle("Cancel", UIAlertActionStyleCancel) {
                cancelled = true
                if (chooserAlert === searching) chooserAlert = null
                discoveryJob?.cancel()
            },
        )
        chooserAlert = searching
        presenter.presentViewController(searching, animated = true, completion = null)
        discoveryJob = scope.launch {
            val devices = try {
                DlnaCast.discoverRenderers()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                if (cancelled || chooserAlert !== searching) return@withContext
                if (searching.presentingViewController != null) {
                    searching.dismissViewControllerAnimated(flag = true, completion = {
                        if (chooserAlert === searching) {
                            chooserAlert = null
                            showDevicesAlert(devices)
                        }
                    })
                } else {
                    chooserAlert = null
                    showDevicesAlert(devices)
                }
            }
        }
    }

    private fun showDevicesAlert(devices: List<DlnaRenderer>) {
        val presenter = topViewController() ?: return
        val chromecastAvailable = googleCastAvailable()
        val alert = UIAlertController.alertControllerWithTitle(
            if (devices.isEmpty()) "No DLNA TVs found" else "Choose a TV",
            if (devices.isEmpty()) "Check that the TV and phone are on the same Wi-Fi network." else null,
            UIAlertControllerStyleAlert,
        )
        chooserAlert = alert
        for (renderer in devices) {
            alert.addAction(
                UIAlertAction.actionWithTitle(renderer.name, UIAlertActionStyleDefault) {
                    if (chooserAlert === alert) chooserAlert = null
                    select(renderer)
                },
            )
        }
        if (chromecastAvailable) {
            alert.addAction(
                UIAlertAction.actionWithTitle("Chromecast", UIAlertActionStyleDefault) {
                    if (chooserAlert === alert) chooserAlert = null
                    openChromecastPicker()
                },
            )
        }
        alert.addAction(
            UIAlertAction.actionWithTitle("Rescan", UIAlertActionStyleDefault) {
                if (chooserAlert === alert) chooserAlert = null
                scope.launch(Dispatchers.Main) { showChooser() }
            },
        )
        alert.addAction(
            UIAlertAction.actionWithTitle("Close", UIAlertActionStyleCancel) {
                if (chooserAlert === alert) chooserAlert = null
            },
        )
        presenter.presentViewController(alert, animated = true, completion = null)
    }

    fun load(request: CastLoad): Boolean {
        val useGoogleCast = googleCastActive && active == null
        val renderer = active
        if (!useGoogleCast && renderer == null) return false
        // Unsupported non-HTTP links (and Stalker links, resolved below) fail synchronously; every
        // http(s) link is accepted and prepared off the UI thread like the Stalker handshake.
        if (!StalkerLinks.isStalker(request.url) && !isHttpUrl(request.url)) return false
        lastLive = request.live
        if (useGoogleCast) localCastMessage = null
        val generation = ++loadGeneration
        loadJob?.cancel()
        loadJob = scope.launch {
            val sourceUrl = if (StalkerLinks.isStalker(request.url)) {
                // Resolving a saved Stalker link is a network call; do it off the UI thread with the
                // rest of the cast handshake.
                try {
                    StalkerLinks.resolveAsync(request.url)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    if (isCurrentTarget(useGoogleCast, renderer, generation)) {
                        publishLoadFailed(useGoogleCast, "This channel's stream link couldn't be resolved (${error.message ?: "portal error"}).")
                    }
                    return@launch
                }
            } else {
                request.url
            }
            // Only one load may prepare or stop the relay at a time; a newer load waits here until
            // this one is done (and cancels it), so a stale load can't kill the newer relay session.
            val prepared = relayMutex.withLock {
                if (!isCurrentTarget(useGoogleCast, renderer, generation)) return@withLock null
                val url = try {
                    castUrlFor(request, sourceUrl)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    null
                }
                if (!isCurrentTarget(useGoogleCast, renderer, generation)) {
                    // A stop or newer load overtook us while the relay was being prepared.
                    IosCastRelay.stop()
                    return@withLock null
                }
                url
            }
            if (!isCurrentTarget(useGoogleCast, renderer, generation)) return@launch
            if (prepared == null) {
                publishLoadFailed(useGoogleCast, "This stream only plays on this device, so it can't be sent to the TV.")
                return@launch
            }
            if (useGoogleCast) {
                sendToGoogleCast(request, prepared, generation)
            } else if (renderer != null) {
                sendToRenderer(renderer, request, prepared, generation)
            }
        }
        return true
    }

    /**
     * Shares a phone-generated DASH manifest (OneTube's YouTube manifest) over the phone's Wi-Fi
     * address through [IosCastRelay.share] and returns the URL the Cast device should load. The
     * caller then sends that URL with [CastLoad.relayPrepared] set so [load]/[castUrlFor] hand it
     * over without touching the relay session. Any load still preparing the previous stream is
     * cancelled first, and the relay is dropped again if the target went away while sharing.
     */
    suspend fun shareLocalManifest(videoId: String, manifest: ByteArray, userAgent: String?): String? {
        val useGoogleCast = googleCastActive && active == null
        val renderer = active
        if (!useGoogleCast && renderer == null) return null
        // A new stream is about to be shared: stop any load still preparing the previous relay.
        val generation = ++loadGeneration
        loadJob?.cancel()
        loadJob = null
        return try {
            relayMutex.withLock {
                if (!isCurrentTarget(useGoogleCast, renderer, generation)) return@withLock null
                val url = IosCastRelay.share(videoId, manifest, userAgent)
                if (url != null && !isCurrentTarget(useGoogleCast, renderer, generation)) {
                    // Stopped or switched targets while the manifest was being shared.
                    IosCastRelay.stop()
                    null
                } else {
                    url
                }
            }
        } catch (cancelled: CancellationException) {
            // IosCastRelay.share removes its half-installed session when cancelled.
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(CAST_LOG_TAG, "Couldn't share the local manifest: ${failure.message}")
            null
        }
    }

    /** True while [generation] is still the active load and the target it was started for is still selected. */
    private fun isCurrentTarget(useGoogleCast: Boolean, renderer: DlnaRenderer?, generation: Long): Boolean {
        if (generation != loadGeneration) return false
        return if (useGoogleCast) googleCastActive && active == null else active != null && active === renderer
    }

    private fun publishLoadFailed(useGoogleCast: Boolean, message: String) {
        if (useGoogleCast) localCastMessage = message
        publishMessage(message)
    }

    private suspend fun sendToRenderer(renderer: DlnaRenderer, request: CastLoad, mediaUrl: String, generation: Long) {
        val contentType = mimeFor(request.url, request.live, request.filename)
        val setResult = DlnaCast.setAvTransportUri(renderer, mediaUrl, request.title, contentType)
        if (active !== renderer || generation != loadGeneration) return
        if (setResult.isFailure) {
            // The load failed, so nothing on the TV needs the relay any more.
            IosCastRelay.stop()
            publishMessage("The TV refused this stream (${setResult.exceptionOrNull()?.message ?: "UPnP error"}).")
            return
        }
        val play = DlnaCast.play(renderer)
        if (active !== renderer || generation != loadGeneration) return
        publishMessage(if (play.isFailure) "The TV loaded the stream but couldn't start playback." else null)
        if (play.isSuccess) CastHost.ui.value = CastHost.ui.value?.copy(playing = true, message = null)
    }

    private suspend fun sendToGoogleCast(request: CastLoad, mediaUrl: String, generation: Long) {
        val contentType = mimeFor(request.url, request.live, request.filename)
        withContext(Dispatchers.Main) {
            if (!isCurrentTarget(useGoogleCast = true, renderer = null, generation = generation)) return@withContext
            val bridge = castBridge()
            if (bridge == null) {
                localCastMessage = "Google Cast isn't available on this device."
                publishMessage(localCastMessage)
                return@withContext
            }
            bridge.load(
                url = mediaUrl,
                contentType = contentType,
                title = request.title,
                subtitle = request.subtitle,
                poster = request.poster,
                positionMs = if (request.live) 0L else request.positionMs.coerceAtLeast(0L),
                live = request.live,
            )
        }
    }

    fun select(renderer: DlnaRenderer) {
        val previous = active
        val wasGoogleCast = googleCastActive
        googleCastActive = false
        googleCastStopping = false
        localCastMessage = null
        active = renderer
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        // A new renderer/session starts clean: drop any previous relay socket and its session.
        IosCastRelay.stop()
        if (wasGoogleCast) {
            scope.launch(Dispatchers.Main) { castBridge()?.stop() }
        }
        if (previous != null && previous !== renderer) {
            scope.launch { DlnaCast.stop(previous) }
        }
        lastLive = false
        CastHost.lastPositionMs = 0L
        CastHost.ui.value = CastUi(deviceName = renderer.name, message = "Connecting…")
        startPolling(renderer)
    }

    fun togglePlayback() {
        if (googleCastActive) {
            scope.launch(Dispatchers.Main) {
                if (googleCastActive && active == null) castBridge()?.togglePlayback()
            }
            return
        }
        val renderer = active ?: return
        scope.launch {
            val playing = CastHost.ui.value?.playing == true
            val result = if (playing) DlnaCast.pause(renderer) else DlnaCast.play(renderer)
            if (active === renderer && result.isSuccess) CastHost.ui.value = CastHost.ui.value?.copy(playing = !playing)
        }
    }

    fun seekTo(positionMs: Long) {
        if (googleCastActive) {
            if (lastLive) return
            val target = positionMs.coerceAtLeast(0L)
            scope.launch(Dispatchers.Main) {
                if (googleCastActive && active == null) castBridge()?.seekTo(positionMs = target)
            }
            return
        }
        val renderer = active ?: return
        if (lastLive) return
        scope.launch { DlnaCast.seek(renderer, positionMs) }
    }

    fun selectAudio(trackId: Long) {
        if (!googleCastActive) return
        scope.launch(Dispatchers.Main) {
            if (googleCastActive && active == null) castBridge()?.selectAudio(trackId = trackId)
        }
    }

    fun stop() {
        if (googleCastActive) {
            googleCastActive = false
            googleCastStopping = true
            localCastMessage = null
            loadGeneration++
            loadJob?.cancel()
            loadJob = null
            pollingJob?.cancel()
            pollingJob = null
            // Casting ended: clear the relay session and close its Wi-Fi socket, even if a load was
            // still preparing it (its stale-load cleanup will notice the generation bump).
            IosCastRelay.stop()
            val current = CastHost.ui.value
            if (current != null) CastHost.lastPositionMs = current.positionMs
            CastHost.ui.value = null
            scope.launch(Dispatchers.Main) { castBridge()?.stop() }
            return
        }
        val renderer = active
        active = null
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        pollingJob?.cancel()
        pollingJob = null
        // Casting ended: clear the relay session and close its Wi-Fi socket, even if a load was
        // still preparing it (its stale-load cleanup will notice the generation bump).
        IosCastRelay.stop()
        if (renderer == null) return
        val current = CastHost.ui.value
        if (current != null) CastHost.lastPositionMs = current.positionMs
        scope.launch { DlnaCast.stop(renderer) }
        CastHost.ui.value = null
    }

    fun setVolume(value: Float) {
        if (googleCastActive) {
            val clamped = value.coerceIn(0f, 1f)
            CastHost.ui.value = CastHost.ui.value?.copy(volume = clamped)
            scope.launch(Dispatchers.Main) {
                if (googleCastActive && active == null) castBridge()?.setVolume(volume = clamped)
            }
            return
        }
        val renderer = active ?: return
        if (renderer.renderingControlUrl == null) return
        scope.launch {
            DlnaCast.setVolume(renderer, value)
                .onSuccess { if (active === renderer) CastHost.ui.value = CastHost.ui.value?.copy(volume = value.coerceIn(0f, 1f)) }
        }
    }

    fun setMuted(muted: Boolean) {
        if (googleCastActive) {
            CastHost.ui.value = CastHost.ui.value?.copy(muted = muted)
            scope.launch(Dispatchers.Main) {
                if (googleCastActive && active == null) castBridge()?.setMuted(muted = muted)
            }
            return
        }
        val renderer = active ?: return
        if (renderer.renderingControlUrl == null) return
        scope.launch {
            DlnaCast.setMuted(renderer, muted)
                .onSuccess { if (active === renderer) CastHost.ui.value = CastHost.ui.value?.copy(muted = muted) }
        }
    }

    /** Swift picked a Cast device (or a Cast session was resumed): drop DLNA/relay and switch targets. */
    private fun switchToGoogleCast() {
        val previous = active
        if (previous != null) {
            active = null
            pollingJob?.cancel()
            pollingJob = null
            scope.launch { DlnaCast.stop(previous) }
        }
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        IosCastRelay.stop()
        lastLive = false
        localCastMessage = null
        CastHost.lastPositionMs = 0L
        googleCastStopping = false
        googleCastActive = true
        // The cast overlay appears once the session is connected and Swift reports its first
        // state (onGoogleCastState); the player then sends the current media via CastHost.load.
        CastHost.ui.value = null
    }

    /** State update from Swift while a Chromecast session is the active target. */
    private fun onGoogleCastState(stateJson: String) {
        if (active != null || googleCastStopping) return
        val state = try {
            castStateJson.decodeFromString<GoogleCastStatePayload>(stateJson)
        } catch (error: Throwable) {
            InAppLogger.warn(CAST_LOG_TAG, "Ignoring unreadable Chromecast state: ${error.message}")
            return
        }
        googleCastActive = true
        val previous = CastHost.ui.value
        val tracks = state.tracks.map { it.id to it.name }
        val activeAudio = state.activeAudioId.takeIf { id -> tracks.any { it.first == id } }
        if (state.message != null) localCastMessage = null
        val positionMs = state.positionMs.coerceAtLeast(0L)
        val durationMs = state.durationMs.coerceAtLeast(0L)
        CastHost.lastPositionMs = positionMs
        CastHost.ui.value = CastUi(
            deviceName = state.deviceName.ifBlank { previous?.deviceName ?: "Cast device" },
            playing = state.playing,
            positionMs = positionMs,
            durationMs = durationMs,
            message = localCastMessage ?: state.message,
            audioTracks = tracks,
            activeAudio = activeAudio,
            volume = state.volume.coerceIn(0f, 1f),
            muted = state.muted,
            note = previous?.note,
        )
    }

    /** The Cast session ended (user stopped it, the TV dropped it, or connecting failed). */
    private fun onGoogleCastEnded(message: String?) {
        googleCastStopping = false
        if (!googleCastActive) return
        googleCastActive = false
        localCastMessage = null
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        pollingJob?.cancel()
        pollingJob = null
        IosCastRelay.stop()
        val current = CastHost.ui.value
        if (current != null) CastHost.lastPositionMs = current.positionMs
        CastHost.ui.value = null
        if (!message.isNullOrBlank()) {
            InAppLogger.warn(CAST_LOG_TAG, "Chromecast session ended: $message")
        }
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

@Serializable
private data class GoogleCastStatePayload(
    val deviceName: String = "",
    val playing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val message: String? = null,
    val tracks: List<GoogleCastAudioTrackPayload> = emptyList(),
    val activeAudioId: Long = -1L,
)

@Serializable
private data class GoogleCastAudioTrackPayload(
    val id: Long,
    val name: String,
)

/** The view controller currently on top, from which alerts can be presented. */
private fun topViewController(): UIViewController? {
    var controller: UIViewController = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return null
    while (true) {
        controller = controller.presentedViewController ?: break
    }
    return controller
}

/**
 * The URL handed to the TV for [request], mirroring Android `CastController.castUrlFor`: live
 * links ask for the provider's HLS playlist beside the `.ts` channel, then plain public http(s)
 * links are passed straight to the TV. Loopback / phone-local links and streams with provider
 * headers (which the TV can't reach or authenticate itself) are prepared through [IosCastRelay]
 * and are handed over as the relay's Wi-Fi URL; null means this stream can't be cast.
 */
private suspend fun castUrlFor(request: CastLoad, sourceUrl: String): String? {
    if (!isHttpUrl(sourceUrl)) return null
    // The caller already prepared a relay session (e.g. a OneTube DASH manifest shared through
    // IosCastRelay.share) and this is its Wi-Fi URL: hand it over untouched. Falling through would
    // hit the "plain public link" branch below and stop the very relay serving it.
    if (request.relayPrepared) return sourceUrl
    var url = sourceUrl
    if (request.live) {
        val queryStart = url.indexOf('?')
        val path = if (queryStart >= 0) url.substring(0, queryStart) else url
        val query = if (queryStart >= 0) url.substring(queryStart) else ""
        url = when {
            path.endsWith(".ts", ignoreCase = true) -> path.dropLast(3) + ".m3u8" + query
            Regex(""".*/live/[^/]+/[^/]+/\d+$""").matches(path) -> path + ".m3u8" + query
            else -> url
        }
    }
    if (isPhoneLocalUrl(url) || request.headers.isNotEmpty()) {
        return IosCastRelay.prepare(url, request.headers, request.live)
    }
    // A plain public link needs no relay; drop any session left from the previous stream.
    IosCastRelay.stop()
    return url
}

private fun isHttpUrl(url: String): Boolean =
    url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

private fun isPhoneLocalUrl(url: String): Boolean {
    val authority = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
    val host = if (authority.startsWith("[")) {
        authority.substringAfter('[').substringBefore(']')
    } else {
        authority.substringBefore(':')
    }
    val lower = host.lowercase()
    return lower == "localhost" || lower == "127.0.0.1" || lower.startsWith("127.") || lower == "0.0.0.0" || lower == "::1" || lower == "10.0.2.2"
}

private fun mimeFor(url: String, live: Boolean, filename: String?): String {
    val urlPath = url.substringBefore('?').substringBefore('#').lowercase()
    val filenamePath = filename.orEmpty().substringBefore('?').lowercase()
    val path = if (listOf(".m3u8", ".mpd", ".mp4", ".m4v", ".mkv", ".webm", ".ts").any(urlPath::endsWith)) urlPath else filenamePath
    return when {
        path.endsWith(".m3u8") || "m3u8" in url.lowercase() ||
            (live && (path.endsWith(".ts") || path.matches(Regex(""".*/live/[^/]+/[^/]+/\d+""")))) -> "application/x-mpegURL"
        path.endsWith(".mpd") -> "application/dash+xml"
        path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
        path.endsWith(".mkv") -> "video/x-matroska"
        path.endsWith(".webm") -> "video/webm"
        path.endsWith(".ts") -> "video/mp2t"
        live -> "video/mp2t"
        else -> "video/mp4"
    }
}
