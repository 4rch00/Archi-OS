@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.features.usenet

import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask

/**
 * Runs the engine inside the app process. The engine library (`cmd/nuvio-usenet-ios` in the
 * engine repository) starts the same loopback HTTP server as the Android sidecar:
 * `nuvio_usenet_start` takes the bootstrap record and returns `{"protocol":1,"port":N}` (or
 * `{"error":"..."}`), and `nuvio_usenet_stop` closes the server and its sessions. Both block the
 * calling thread, which is always an IO worker owned by [UsenetSidecar].
 */
internal class IosUsenetEngineHost : UsenetEngineHost {
    private val bridge: NuvioUsenetEngineBridge?
        get() = NuvioUsenetEngineBridgeRegistry.bridge

    @Volatile
    private var running = false

    /**
     * iOS reclaims the listening socket of a suspended app. After the app returns to the
     * foreground the old server is treated as gone, so the next open starts a fresh one.
     */
    @Volatile
    private var needsRestart = false

    private val cacheDir: String by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        val base = caches ?: NSTemporaryDirectory()
        "${base.trimEnd('/')}/${UsenetSidecar.NZB_CACHE_DIR}"
    }

    override val nzbCacheDir: String
        get() = cacheDir

    /**
     * The library reads the system's trust roots itself (`x509.SystemCertPool()` in
     * `cmd/nuvio-usenet-ios/library.go`), so no certificates are handed over. Android passes them
     * because Go cannot consistently find Android's APEX trust store.
     */
    override fun certificates(): List<String> = emptyList()

    override fun start(bootstrap: String, mark: (String) -> Unit): String {
        val engine = bridge?.takeIf { it.isAvailable() } ?: throw UsenetPreparationException(
            "The Usenet engine is missing from this build.",
            UsenetPreparationException.Scope.ENGINE,
        )
        mark("sidecar_spawned")
        val record = engine.start(bootstrap)
        mark("sidecar_bootstrap_sent")
        val parsed = runCatching { Json.parseToJsonElement(record).jsonObject }.getOrNull()
        val error = (parsed?.get("error") as? JsonPrimitive)?.content
        if (error != null || parsed == null) {
            running = false
            throw UsenetPreparationException(
                "The Usenet engine could not start.",
                UsenetPreparationException.Scope.ENGINE,
            )
        }
        running = true
        needsRestart = false
        return record
    }

    override fun isRunning(): Boolean = running && !needsRestart

    override fun stop() {
        running = false
        needsRestart = false
        runCatching { bridge?.stop() }
    }

    override fun clearNzbCache() {
        runCatching {
            val dir = nzbCacheDir
            val manager = NSFileManager.defaultManager
            manager.contentsOfDirectoryAtPath(dir, error = null)?.forEach { name ->
                (name as? String)?.let { manager.removeItemAtPath("$dir/$it", null) }
            }
        }
    }

    /** Marks a running server as due for replacement: its socket may have died while suspended. */
    fun onAppForegrounded() {
        if (running) needsRestart = true
    }
}
