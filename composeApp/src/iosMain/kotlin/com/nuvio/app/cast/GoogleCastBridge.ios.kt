package com.nuvio.app.cast

/**
 * Swift side of the iOS Google Cast (Chromecast) integration, implemented by
 * `GoogleCastBridgeImpl` in `iosApp/iosApp/Cast/GoogleCastBridge.swift`.
 *
 * Kotlin owns the shared cast flow (`CastHost` / `IosDlnaCast`: Stalker resolution, relay
 * preparation and which target is active); Swift owns the Cast SDK discovery, session and remote
 * media client plus the native device picker. All methods are called on the main thread.
 */
interface NuvioGoogleCastBridge {
    /** True once the Cast SDK context is initialized and usable. */
    fun isAvailable(): Boolean

    /** Presents the native Chromecast device picker (searching alert, then device list). */
    fun showDevicePicker()

    /** Loads [url] on the connected Cast device, starting at [positionMs] for non-live media. */
    fun load(
        url: String,
        contentType: String,
        title: String,
        subtitle: String?,
        poster: String?,
        positionMs: Long,
        live: Boolean,
    )

    fun togglePlayback()
    fun seekTo(positionMs: Long)
    fun stop()
    fun setVolume(volume: Float)
    fun setMuted(muted: Boolean)
    fun selectAudio(trackId: Long)

    /** Registers the Kotlin listener Swift reports device/session/media state to. */
    fun setListener(listener: NuvioGoogleCastListener?)
}

/**
 * Callbacks from the Swift Cast bridge, invoked on the main thread once a Chromecast is the
 * active target (or when a Cast session is resumed by the SDK).
 */
interface NuvioGoogleCastListener {
    /** The user picked a Cast device and the SDK is starting a session with it. */
    fun onConnecting(deviceName: String)

    /** Serialized state: deviceName, playing, positionMs, durationMs, volume, muted, message, tracks, activeAudioId. */
    fun onStateChanged(stateJson: String)

    /** The Cast session ended or failed to start, with an optional error description. */
    fun onSessionEnded(deviceName: String, message: String?)
}

/** Registry filled by Swift at app startup, mirroring `NuvioPlayerBridgeFactory`. */
object NuvioGoogleCastBridgeRegistry {
    private var bridgeRef: NuvioGoogleCastBridge? = null

    fun registerBridge(bridge: NuvioGoogleCastBridge) {
        bridgeRef = bridge
    }

    val bridge: NuvioGoogleCastBridge? get() = bridgeRef
}
