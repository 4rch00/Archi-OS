package com.nuvio.app.core.diagnostics

/** A redacted debug report that is ready to upload. */
data class DebugReport(
    val id: String,
    val fileName: String,
    val text: String,
)

/**
 * Removes credentials and personal data from a report. Addon and stream URLs keep only their
 * host, because the path and query usually contain a user's configuration token.
 */
object DebugReportRedactor {

    private val bearer = Regex("""(?i)\b((?:bearer|basic)\s+)[A-Za-z0-9._~+/=-]{8,}""")
    private val keyValue = Regex(
        """(?i)\b(authorization|proxy-authorization|x-api-key|set-cookie|cookie|access[_-]?token|refresh[_-]?token|api[_-]?key|apikey|debrid[_-]?key|premiumize[_-]?key|torbox[_-]?key|rd[_-]?key|password|passwd|secret|token|auth)(\s*[=:]\s*)("[^"]*"|'[^']*'|[^\s&,;]+)"""
    )
    private val querySecret = Regex(
        """(?i)([?&](?:access[_-]?token|refresh[_-]?token|api[_-]?key|apikey|token|secret|password|auth|code)=)[^&\s]+"""
    )
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val url = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val ipv4 = Regex(
        """(?<![\d.])(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?![\d.])"""
    )
    private val uuid = Regex("""(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b""")
    private val longToken = Regex("""\b[A-Za-z0-9_-]{48,}\b""")

    fun redact(text: String, webhook: String): String {
        var out = text
        if (webhook.isNotBlank()) out = out.replace(webhook, "[redacted webhook]")
        out = bearer.replace(out) { "${it.groupValues[1]}[redacted]" }
        out = keyValue.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}[redacted]" }
        out = querySecret.replace(out) { "${it.groupValues[1]}[redacted]" }
        out = url.replace(out) { match ->
            val value = match.value
            val scheme = value.indexOf("://")
            if (scheme < 0) {
                value
            } else {
                val hostStart = scheme + 3
                val hostEnd = value.indexOfAny(charArrayOf('/', '?', '#'), hostStart)
                    .let { if (it < 0) value.length else it }
                val host = value.substring(hostStart, hostEnd).substringAfterLast('@')
                value.substring(0, hostStart) + host + "/[redacted]"
            }
        }
        out = email.replace(out, "[email]")
        out = ipv4.replace(out, "[ip]")
        out = uuid.replace(out, "[id]")
        out = longToken.replace(out, "[redacted]")
        return out
    }
}
