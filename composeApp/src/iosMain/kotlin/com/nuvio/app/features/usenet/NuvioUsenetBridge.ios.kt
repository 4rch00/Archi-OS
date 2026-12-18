package com.nuvio.app.features.usenet

import kotlin.concurrent.Volatile

/**
 * Swift side of the iOS Usenet engine, implemented by `NuvioUsenetBridgeImpl` in
 * `iosApp/iosApp/Usenet/NuvioUsenetBridge.swift`.
 *
 * iOS apps cannot start a child process, so the engine is linked as the static library in
 * `NuvioUsenet.xcframework` and runs its loopback HTTP server inside the app process. The Swift
 * bridge calls the exported C functions (`nuvio_usenet_start`, `nuvio_usenet_stop`) through a
 * bridging header; Kotlin owns the bootstrap record, sessions and control requests.
 */
interface NuvioUsenetEngineBridge {
    /** True once the engine library is linked and callable. */
    fun isAvailable(): Boolean

    /**
     * Starts the engine with [bootstrapJson] (the record Android passes on stdin), stopping any
     * running server first, and returns its readiness record `{"protocol":1,"port":N}` or
     * `{"error":"..."}`. Blocks the calling thread; never call it on the main thread.
     */
    fun start(bootstrapJson: String): String

    /** Closes the server and its sessions; returns once they are closed. Blocks the caller. */
    fun stop()
}

/** Registry filled by Swift at app startup, mirroring `NuvioGoogleCastBridgeRegistry`. */
object NuvioUsenetEngineBridgeRegistry {
    @Volatile
    private var bridgeRef: NuvioUsenetEngineBridge? = null

    fun registerBridge(bridge: NuvioUsenetEngineBridge) {
        bridgeRef = bridge
    }

    val bridge: NuvioUsenetEngineBridge? get() = bridgeRef
}
