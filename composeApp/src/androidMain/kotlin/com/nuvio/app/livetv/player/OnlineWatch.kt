package com.nuvio.app.livetv.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/** Whether this device has a network at all, and the moment it comes back. */
internal object OnlineWatch {
    private const val SETTLE_MS = 700L

    private fun manager(context: Context) = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /** In doubt it is: then the usual tries go on. */
    fun online(context: Context): Boolean = runCatching {
        val manager = manager(context) ?: return true
        val network = manager.activeNetwork ?: return false
        manager.getNetworkCapabilities(network) != null
    }.getOrDefault(true)

    /** Data that costs: mobile data, or a phone's hotspot. */
    fun metered(context: Context): Boolean = runCatching { manager(context)?.isActiveNetworkMetered == true }.getOrDefault(false)

    /** Comes back as soon as there is a network again, whichever it is. */
    suspend fun awaitNetwork(context: Context) {
        val manager = manager(context) ?: return
        suspendCancellableCoroutine { waiting ->
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runCatching { manager.unregisterNetworkCallback(this) }
                    if (waiting.isActive) waiting.resume(Unit)
                }
            }
            val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED).build()
            val registered = runCatching { manager.registerNetworkCallback(request, callback) }.isSuccess
            waiting.invokeOnCancellation { runCatching { manager.unregisterNetworkCallback(callback) } }
            if (!registered && waiting.isActive) waiting.resume(Unit)
        }
        // The address and the name server are there a moment later.
        delay(SETTLE_MS)
    }
}
