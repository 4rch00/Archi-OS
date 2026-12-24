package com.nuvio.app.music

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** Why a request to a module's service was refused before anything was sent. */
internal enum class MusicSourceUrlVerdict {
    OK,
    NOT_A_LINK,
    NOT_HTTPS,
    HAS_LOGIN,
    ODD_PORT,
    IP_LITERAL,
    PRIVATE_NAME,
    NOT_DECLARED,
}

/**
 * The one rule set for where a source module may send a request: https only, on port 443, to a public website
 * name the module's manifest declared. Everything else is refused, including addresses written as numbers, names
 * that only mean something at home, and links with a login in them. Pure, so every case can be tested.
 */
internal object MusicModuleHostRules {
    const val MAX_HOSTS = 64
    const val MAX_URL_LENGTH = 2048

    /** Names that only mean something on a private network or nowhere at all. */
    private val PrivateSuffixes = listOf(
        "localhost", "local", "lan", "internal", "home", "home.arpa", "intranet", "corp", "private", "localdomain",
        "invalid",
    )

    /** Checks a link against [allowed], the exact host names the module may reach. */
    fun check(url: String, allowed: Set<String>): MusicSourceUrlVerdict {
        if (url.isEmpty() || url.length > MAX_URL_LENGTH) return MusicSourceUrlVerdict.NOT_A_LINK
        if (url.any { it.code < 0x20 || it.code == 0x7F }) return MusicSourceUrlVerdict.NOT_A_LINK
        val parsed = url.toHttpUrlOrNull() ?: return MusicSourceUrlVerdict.NOT_A_LINK
        return check(parsed, allowed)
    }

    fun check(parsed: HttpUrl, allowed: Set<String>): MusicSourceUrlVerdict {
        if (!parsed.isHttps) return MusicSourceUrlVerdict.NOT_HTTPS
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return MusicSourceUrlVerdict.HAS_LOGIN
        if (parsed.port != 443) return MusicSourceUrlVerdict.ODD_PORT
        val host = parsed.host
        if (isIpLiteral(host)) return MusicSourceUrlVerdict.IP_LITERAL
        if (!isPublicHostName(host)) return MusicSourceUrlVerdict.PRIVATE_NAME
        if (host !in allowed) return MusicSourceUrlVerdict.NOT_DECLARED
        return MusicSourceUrlVerdict.OK
    }

    /** A host given as an address: v6 in any form, a dotted number, or a number a resolver would read as one. */
    fun isIpLiteral(host: String): Boolean {
        val h = host.trim().removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (':' in h) return true
        val labels = h.split('.')
        return labels.all(::numericLike)
    }

    /** True for a name that is a plain public website name: letters, digits and dashes in at least two labels. */
    fun isPublicHostName(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty() || h.length > 253) return false
        if (':' in h || h.startsWith("[")) return false
        val labels = h.split('.')
        if (labels.size < 2) return false
        for (label in labels) {
            if (label.isEmpty() || label.length > 63) return false
            if (label.startsWith("-") || label.endsWith("-")) return false
            if (label.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-') }) return false
        }
        // a last label that is a number is an address in disguise, and no real top-level name is one
        if (numericLike(labels.last())) return false
        if (labels.last().none { it in 'a'..'z' }) return false
        if (PrivateSuffixes.any { h == it || h.endsWith(".$it") }) return false
        return true
    }

    /**
     * A host as a manifest lists it: an exact public website name, nothing else. No scheme, path, port, wildcard,
     * login or spaces; null when it is anything but that.
     */
    fun declaredHost(raw: String): String? {
        val h = raw.trim().lowercase()
        if (h.isEmpty() || h.length > 253) return null
        if (h.any { it == '/' || it == ':' || it == '*' || it == '@' || it == '?' || it == '#' || it == '\\' || it.isWhitespace() }) return null
        val canonical = "https://$h".toHttpUrlOrNull()?.host ?: return null
        if (canonical != h) return null
        if (isIpLiteral(h) || !isPublicHostName(h)) return null
        return h
    }

    /** True for an address the module's service must never be reached at, whatever name led there. */
    fun isBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress || addr.isMulticastAddress) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) return isBlockedIpv4(bytes)
        if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // unique local fc00::/7
            if ((b0 and 0xFE) == 0xFC) return true
            // link local fe80::/10 and the retired site local fec0::/10
            if (b0 == 0xFE && (b1 and 0x80) == 0x80) return true
            // v4-mapped ::ffff:a.b.c.d
            val mapped = (0..9).all { bytes[it] == 0.toByte() } && bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (mapped) return isBlockedIpv4(bytes.copyOfRange(12, 16))
            // NAT64 64:ff9b::/96 carries a v4 address in its last four bytes
            val nat64 = b0 == 0x00 && b1 == 0x64 && (bytes[2].toInt() and 0xFF) == 0xFF && (bytes[3].toInt() and 0xFF) == 0x9B &&
                (4..11).all { bytes[it] == 0.toByte() }
            if (nat64) return isBlockedIpv4(bytes.copyOfRange(12, 16))
            // 6to4 2002::/16 carries one in bytes 2..5
            if (b0 == 0x20 && b1 == 0x02) return isBlockedIpv4(bytes.copyOfRange(2, 6))
            // documentation 2001:db8::/32
            if (b0 == 0x20 && b1 == 0x01 && (bytes[2].toInt() and 0xFF) == 0x0D && (bytes[3].toInt() and 0xFF) == 0xB8) return true
            // the unspecified address and the plain loopback written long
            if (bytes.all { it == 0.toByte() }) return true
        }
        return false
    }

    private fun isBlockedIpv4(b: ByteArray): Boolean {
        val a = b[0].toInt() and 0xFF
        val c = b[1].toInt() and 0xFF
        val d = b[2].toInt() and 0xFF
        return when {
            a == 0 -> true
            a == 10 -> true
            a == 100 && c in 64..127 -> true // carrier grade NAT, tailscale
            a == 127 -> true
            a == 169 && c == 254 -> true
            a == 172 && c in 16..31 -> true
            a == 192 && c == 168 -> true
            a == 192 && c == 0 && d == 0 -> true
            a == 192 && c == 0 && d == 2 -> true
            a == 198 && (c == 18 || c == 19) -> true
            a == 198 && c == 51 && d == 100 -> true
            a == 203 && c == 0 && d == 113 -> true
            a >= 224 -> true
            else -> false
        }
    }

    private fun numericLike(label: String): Boolean {
        if (label.isEmpty()) return false
        if (label.all { it in '0'..'9' }) return true
        val lower = label.lowercase()
        return lower.startsWith("0x") && lower.length > 2 && lower.drop(2).all { it in '0'..'9' || it in 'a'..'f' }
    }
}
