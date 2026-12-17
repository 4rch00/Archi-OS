package com.nuvio.app.livetv.data

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.floor

/**
 * Works out the time zone a provider's server keeps its catch-up on. Catch-up links name the
 * start time in the server's own clock with no zone attached, so a replay is hours off unless
 * the app writes it in that clock.
 *
 * Each answer comes with a few words on where it came from, for the start-up report.
 */
object ZoneFinder {

    /**
     * From the "server_info" part of an Xtream account reply: the time zone it names, else the
     * gap between its clock ("time_now", server time) and the real time ("timestamp_now").
     */
    fun fromServerInfo(info: JsonObject?): Pair<String, String>? {
        if (info == null) return null
        val name = info.optString("timezone").trim()
        if (name.isNotEmpty() && isKnownZone(name)) return name to "reported by the server"
        val clock = info.optString("time_now").trim()
        val epoch = info.optString("timestamp_now").trim().toLongOrNull()
        if (clock.isNotEmpty() && epoch != null && epoch > 0) {
            val asUtc = parseUtcClock(clock)
            if (asUtc != null) {
                gapToZone(asUtc - epoch * 1000)?.let { return it to "worked out from the server's clock" }
            }
        }
        return null
    }

    /** From the start of an XMLTV guide: the offset written with its first show time ("20261108150000 +0100"). */
    fun fromGuide(text: String): Pair<String, String>? {
        val m = GUIDE_TIME.find(text) ?: return null
        val off = m.groupValues[2]
        val sign = if (off[0] == '-') -1 else 1
        val h = off.substring(1, 3).toIntOrNull() ?: return null
        val mm = off.substring(3, 5).toIntOrNull() ?: return null
        val ms = sign * (h * 3_600_000L + mm * 60_000L)
        return gapToZone(ms)?.let { it to "from the provider's own guide" }
    }

    /** True for a zone this app worked out (a fixed offset), not one the server named. */
    fun isWorkedOut(zone: String): Boolean = WORKED_OUT.matches(zone)

    /** A gap from UTC, rounded to the nearest quarter hour, as a fixed zone ("GMT+01:00"); null if implausible. */
    internal fun gapToZone(gapMs: Long): String? {
        val quarter = 15 * 60_000L
        // Math.round semantics: floor(x + 0.5), so a half quarter rounds up in both signs.
        val rounded = floor(gapMs.toDouble() / quarter + 0.5).toLong() * quarter
        if (abs(rounded) > 14 * 3_600_000L) return null
        val sign = if (rounded < 0) "-" else "+"
        val mins = abs(rounded) / 60_000L
        return "GMT$sign${two(mins / 60)}:${two(mins % 60)}"
    }

    /** A zone name the platform knows (an unknown name would quietly become UTC). */
    private fun isKnownZone(name: String): Boolean {
        if (name.equals("UTC", true) || name.equals("GMT", true)) return true
        if (runCatching { TimeZone.of(name) }.isSuccess) return true
        return FIXED_ZONE.matches(name)
    }

    private fun two(value: Long): String = value.toString().padStart(2, '0')

    /** A primitive's text, or "" when missing/null (org.json optString). */
    private fun JsonObject.optString(name: String): String {
        val p = this[name] as? JsonPrimitive ?: return ""
        if (p is JsonNull) return ""
        return p.content
    }

    /** Parses "yyyy-MM-dd HH:mm:ss" as UTC, the server clock's format. */
    private fun parseUtcClock(clock: String): Long? {
        val m = CLOCK.matchEntire(clock.trim()) ?: return null
        val g = m.groupValues
        return runCatching {
            LocalDateTime(
                g[1].toInt(), g[2].toInt(), g[3].toInt(),
                g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt(), 0
            ).toInstant(TimeZone.UTC).toEpochMilliseconds()
        }.getOrNull()
    }

    private val CLOCK = Regex("""^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})(?::(\d{2}))?$""")
    private val FIXED_ZONE = Regex("""^(?:GMT|UTC)?\s*[+-]\d{1,2}(?::?\d{2})?$""", RegexOption.IGNORE_CASE)
    private val GUIDE_TIME = Regex("""start\s*=\s*["'](\d{12,14})\s*([+-]\d{4})["']""")
    private val WORKED_OUT = Regex("""^GMT[+-]\d{2}:\d{2}$""")
}
