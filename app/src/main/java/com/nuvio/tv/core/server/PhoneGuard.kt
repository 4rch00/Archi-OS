package com.nuvio.tv.core.server

import fi.iki.elonen.NanoHTTPD
import java.security.SecureRandom

/**
 * Lets only the phone in that scanned the code on the TV. The address in the code carries a secret;
 * the page keeps it as a cookie for its own requests. Everybody else on the Wi-Fi gets nothing.
 */
internal class PhoneGuard {
    private val secret = SecureRandom().let { random -> String(CharArray(8) { LETTERS[random.nextInt(LETTERS.length)] }) }

    /** Goes behind the address of the page. */
    val query: String get() = "/?t=$secret"

    fun allows(asked: String?, cookies: String?): Boolean =
        same(asked) || cookies.orEmpty().split(';').any { it.trim().let { c -> c.startsWith("$COOKIE=") && same(c.substringAfter('=')) } }

    fun answer(session: NanoHTTPD.IHTTPSession, page: () -> NanoHTTPD.Response): NanoHTTPD.Response {
        val asked = session.parameters["t"]?.firstOrNull()
        if (!allows(asked, session.headers["cookie"])) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "")
        }
        return page().apply {
            addHeader("Referrer-Policy", "no-referrer")
            if (same(asked)) addHeader("Set-Cookie", "$COOKIE=$secret; Path=/; HttpOnly; SameSite=Strict")
        }
    }

    private fun same(given: String?) = given != null && java.security.MessageDigest.isEqual(given.toByteArray(), secret.toByteArray())

    private companion object {
        const val COOKIE = "archi"
        const val LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"
    }
}
