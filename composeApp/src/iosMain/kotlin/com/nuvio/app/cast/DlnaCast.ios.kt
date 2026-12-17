package com.nuvio.app.cast

/**
 * SSDP discovery for iOS — not implemented yet.
 *
 * Everything after discovery (device descriptions, SOAP actions, polling) lives in the shared
 * [DlnaCast] core and already works on iOS; only the raw multicast UDP probe is missing. It needs
 * a POSIX socket (socket / setsockopt / sendto / recvfrom / close from `platform.posix`), a
 * receive timeout, and `NSLocalNetworkUsageDescription` in the app's Info.plist so iOS asks for
 * local-network access. Until that is wired up, discovery reports no renderers and the shared
 * player keeps its Cast button hidden (see CastIos.kt).
 *
 * Contract when implemented (matching DlnaCast.android.kt): send M-SEARCH probes for
 * MediaRenderer:1, MediaRenderer:2, AVTransport:1 and upnp:rootdevice to 239.255.255.250:1900,
 * listen for up to [timeoutMs], and return the unique LOCATION header URLs in arrival order.
 */
@Suppress("UNUSED_PARAMETER")
internal actual suspend fun ssdpDiscoverDlna(timeoutMs: Long): List<String> = emptyList()
