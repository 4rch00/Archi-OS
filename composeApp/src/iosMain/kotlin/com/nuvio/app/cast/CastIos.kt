package com.nuvio.app.cast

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
import platform.UIKit.UIAlertAction
import platform.UIKit.UIAlertActionStyleCancel
import platform.UIKit.UIAlertActionStyleDefault
import platform.UIKit.UIAlertController
import platform.UIKit.UIAlertControllerStyleAlert
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController

/**
 * Installs the Cast host hooks for iOS: DLNA/UPnP discovery and casting to MediaRenderers on the
 * local network, with a native alert-based TV picker. The shared [DlnaCast] core does the
 * description fetching and SOAP work over Ktor, so once a TV is chosen the shared player's cast
 * overlay and controls work on iOS too.
 *
 * Only DLNA renderers are found (Google Cast's iOS SDK is not integrated). Loopback / phone-local
 * streams and streams needing provider headers are relayed over the phone's Wi-Fi address by
 * [IosCastRelay]; plain public http(s) links are handed to the renderer directly.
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
    CastHost.selectAudio = { _ -> }
}

/**
 * iOS glue between [CastHost] and the shared [DlnaCast] UPnP AVTransport core, mirroring the
 * Android `DlnaCastController` minus Google Cast, with [IosCastRelay] standing in for Android's
 * `CastRelay`. State lives here; the TV picker is a pair of native `UIAlertController` alerts
 * (searching, then choose / rescan).
 */
private object IosDlnaCast {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)

    /** Serialises relay preparation/stop decisions with stale-load cleanup (stop/select flip [loadGeneration]). */
    private val relayMutex = Mutex()

    @kotlin.concurrent.Volatile private var active: DlnaRenderer? = null
    @kotlin.concurrent.Volatile private var lastLive = false
    @kotlin.concurrent.Volatile private var loadGeneration: Long = 0L
    private var loadJob: Job? = null
    private var pollingJob: Job? = null
    private var discoveryJob: Job? = null

    // Alerts and their presentation state are only touched on the main thread.
    private var chooserAlert: UIAlertController? = null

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
        val searching = UIAlertController.alertControllerWithTitle(
            "Searching for TVs…",
            "Looking for Samsung, LG, and other DLNA TVs on your Wi-Fi.",
            UIAlertControllerStyleAlert,
        )
        var cancelled = false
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
        val renderer = active ?: return false
        // Unsupported non-HTTP links (and Stalker links, resolved below) fail synchronously; every
        // http(s) link is accepted and prepared off the UI thread like the Stalker handshake.
        if (!StalkerLinks.isStalker(request.url) && !isHttpUrl(request.url)) return false
        lastLive = request.live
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
                    if (active === renderer && generation == loadGeneration) {
                        publishMessage("This channel's stream link couldn't be resolved (${error.message ?: "portal error"}).")
                    }
                    return@launch
                }
            } else {
                request.url
            }
            // Only one load may prepare or stop the relay at a time; a newer load waits here until
            // this one is done (and cancels it), so a stale load can't kill the newer relay session.
            val prepared = relayMutex.withLock {
                if (active !== renderer || generation != loadGeneration) return@withLock null
                val url = try {
                    castUrlFor(request, sourceUrl)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    null
                }
                if (active !== renderer || generation != loadGeneration) {
                    // A stop or newer load overtook us while the relay was being prepared.
                    IosCastRelay.stop()
                    return@withLock null
                }
                url
            }
            if (active !== renderer || generation != loadGeneration) return@launch
            if (prepared == null) {
                publishMessage("This stream only plays on this device, so it can't be sent to the TV.")
                return@launch
            }
            sendToRenderer(renderer, request, prepared, generation)
        }
        return true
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

    fun select(renderer: DlnaRenderer) {
        val previous = active
        active = renderer
        loadGeneration++
        loadJob?.cancel()
        loadJob = null
        // A new renderer/session starts clean: drop any previous relay socket and its session.
        IosCastRelay.stop()
        if (previous != null && previous !== renderer) {
            scope.launch { DlnaCast.stop(previous) }
        }
        lastLive = false
        CastHost.lastPositionMs = 0L
        CastHost.ui.value = CastUi(deviceName = renderer.name, message = "Connecting…")
        startPolling(renderer)
    }

    fun togglePlayback() {
        val renderer = active ?: return
        scope.launch {
            val playing = CastHost.ui.value?.playing == true
            val result = if (playing) DlnaCast.pause(renderer) else DlnaCast.play(renderer)
            if (active === renderer && result.isSuccess) CastHost.ui.value = CastHost.ui.value?.copy(playing = !playing)
        }
    }

    fun seekTo(positionMs: Long) {
        val renderer = active ?: return
        if (lastLive) return
        scope.launch { DlnaCast.seek(renderer, positionMs) }
    }

    fun stop() {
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
        val renderer = active ?: return
        if (renderer.renderingControlUrl == null) return
        scope.launch {
            DlnaCast.setVolume(renderer, value)
                .onSuccess { if (active === renderer) CastHost.ui.value = CastHost.ui.value?.copy(volume = value.coerceIn(0f, 1f)) }
        }
    }

    fun setMuted(muted: Boolean) {
        val renderer = active ?: return
        if (renderer.renderingControlUrl == null) return
        scope.launch {
            DlnaCast.setMuted(renderer, muted)
                .onSuccess { if (active === renderer) CastHost.ui.value = CastHost.ui.value?.copy(muted = muted) }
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
