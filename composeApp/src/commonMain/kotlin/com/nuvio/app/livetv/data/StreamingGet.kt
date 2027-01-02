package com.nuvio.app.livetv.data

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText

private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
private const val MAX_REDIRECT_HOPS = 8

/**
 * A GET whose answer is handed to [use] while it's still coming in. A plain `get` loads the whole
 * answer into memory before it returns, so a guide of a few hundred MB closed the app.
 * The answer can only be read inside [use].
 */
internal suspend fun <T> HttpClient.getFollowingRedirects(
    url: String,
    configure: HttpRequestBuilder.() -> Unit,
    /** The first redirect only: code, from, to. */
    onRedirect: (Int, String, String) -> Unit = { _, _, _ -> },
    use: suspend (HttpResponse) -> T,
): T {
    var current = url
    var hops = 0
    while (true) {
        var next: String? = null
        var result: Result<T>? = null
        val (address, login) = splitLogin(current)
        // The login goes to the server it was written for and to nobody it sends us on to.
        prepareGet(address) {
            configure()
            if (login != null) header("Authorization", login)
        }.execute { response ->
            val code = response.status.value
            val location = response.headers["Location"]
            val to = if (code in REDIRECT_CODES && !location.isNullOrBlank()) {
                if (hops >= MAX_REDIRECT_HOPS) error("Too many redirects")
                keepLogin(current, resolveHttpRedirect(current, location)).takeIf { it != current }
            } else null
            if (to == null) {
                result = Result.success(use(response))
            } else {
                // Drain redirect responses (normally tiny) so the connection can be reused.
                runCatching { response.bodyAsText() }
                if (hops == 0) onRedirect(code, current, to)
                next = to
            }
        }
        result?.let { return it.getOrThrow() }
        current = next ?: error("No answer")
        hops++
    }
}
