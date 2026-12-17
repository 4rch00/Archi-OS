@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.sockaddr
import platform.posix.sockaddr_in

/**
 * The device's LAN IPv4 address, read from `getifaddrs(3)`, for the Music Share and Party pages.
 *
 * Prefers the Wi-Fi interface (`en0`), then any other `en*` interface (some iPads put Wi-Fi on
 * `en1`), then any remaining non-loopback IPv4 interface. Loopback, `0.0.0.0` and link-local
 * `169.254.x.x` addresses are ignored. Returns null when there is no usable LAN address (for
 * example on cellular only), which the managers turn into the same "connect to Wi-Fi or
 * Ethernet" message Android shows. The list returned by `getifaddrs` is owned by the caller and
 * freed in `finally`. iOS asks for local-network permission the first time the app binds or uses
 * a local address (`NSLocalNetworkUsageDescription` in Info.plist).
 */
actual object DeviceIpAddress {
    actual fun get(): String? {
        val head = memScoped {
            val pointer = alloc<CPointerVar<ifaddrs>>()
            if (getifaddrs(pointer.ptr) != 0) null else pointer.value
        } ?: return null
        try {
            var wifi: String? = null
            var otherEn: String? = null
            var any: String? = null
            var cursor: CPointer<ifaddrs>? = head
            while (cursor != null) {
                val entry = cursor.pointed
                val address = entry.ifa_addr
                if (address != null && address.pointed.sa_family.toInt() == AF_INET) {
                    val ipv4 = ipv4Text(address)
                    if (ipv4 != null) {
                        val name = entry.ifa_name?.toKString().orEmpty()
                        if (name == "en0") {
                            wifi = ipv4
                            break
                        }
                        if (name.startsWith("en") && otherEn == null) otherEn = ipv4
                        if (any == null) any = ipv4
                    }
                }
                cursor = entry.ifa_next
            }
            return wifi ?: otherEn ?: any
        } finally {
            freeifaddrs(head)
        }
    }

    private fun ipv4Text(address: CPointer<sockaddr>): String? {
        val sin = address.reinterpret<sockaddr_in>().pointed
        val raw = sin.sin_addr.s_addr
        val a = (raw and 0xFFu).toInt()
        val b = ((raw shr 8) and 0xFFu).toInt()
        val c = ((raw shr 16) and 0xFFu).toInt()
        val d = ((raw shr 24) and 0xFFu).toInt()
        if (a == 0 && b == 0 && c == 0 && d == 0) return null
        if (a == 127) return null
        if (a == 169 && b == 254) return null
        return "$a.$b.$c.$d"
    }
}
