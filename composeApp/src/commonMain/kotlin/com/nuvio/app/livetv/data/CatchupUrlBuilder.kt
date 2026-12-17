package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.CatchupInfo
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * Builds archive (catch-up) URLs for the common provider formats:
 * default / append (template in catchup-source), shift, flussonic and xtream codes.
 */
object CatchupUrlBuilder {

    fun isAvailable(catchup: CatchupInfo?, programStartMs: Long, nowMs: Long): Boolean {
        if (catchup == null) return false
        if (programStartMs >= nowMs) return false
        val maxAgeMs = catchup.days.coerceAtLeast(1) * 24L * 60 * 60 * 1000
        return nowMs - programStartMs <= maxAgeMs
    }

    fun build(
        liveUrl: String,
        catchup: CatchupInfo,
        startMs: Long,
        stopMs: Long,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
        /** Xtream: ask for HLS (.m3u8) instead of TS. */
        preferHls: Boolean = false,
        /** Xtream: the server's time zone (catch-up times are in server time). */
        serverTimezone: String? = null
    ): String? {
        // "catchup-correction": the playlist's own time fix for this channel, in hours.
        val correctionMs = (catchup.correctionHours * 3_600_000).toLong()
        val startMsC = startMs + correctionMs
        val start = startMsC / 1000
        val end = (stopMs + correctionMs) / 1000
        val now = nowMs / 1000
        val duration = (end - start).coerceAtLeast(60)
        // Xtream-style links (server/user/pass/id) whose playlist doesn't say which kind of
        // catch-up: they use Xtream's /timeshift/ links, like TiviMate assumes.
        val xtreamGuess = { xtream(liveUrl, startMsC, duration, preferHls, serverTimezone) }
        return when (catchup.type) {
            "append" -> catchup.source?.let { liveUrl + fill(it, start, end, now, duration) }
            "default" -> {
                val src = catchup.source
                when {
                    src.isNullOrBlank() -> xtreamGuess() ?: shift(liveUrl, start, now)
                    src.startsWith("http", ignoreCase = true) -> fill(src, start, end, now, duration)
                    else -> liveUrl + fill(src, start, end, now, duration)
                }
            }
            "shift", "timeshift" -> if (catchup.source.isNullOrBlank()) xtreamGuess() ?: shift(liveUrl, start, now) else shift(liveUrl, start, now)
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> flussonic(liveUrl, start, duration)
            "xc", "xtream" -> xtream(liveUrl, startMsC, duration, preferHls, serverTimezone)
            else -> catchup.source?.let { fill(it, start, end, now, duration) }
        }
    }

    private fun shift(url: String, start: Long, now: Long): String {
        val sep = if (url.contains('?')) '&' else '?'
        return "$url${sep}utc=$start&lutc=$now"
    }

    private fun flussonic(url: String, start: Long, duration: Long): String? {
        val m = Regex("""^(https?://[^/]+)/(.*)/([^/?]*)(\?.*)?$""").find(url) ?: return null
        val host = m.groupValues[1]
        val stream = m.groupValues[2]
        val file = m.groupValues[3]
        val query = m.groupValues[4]
        return if (file.endsWith(".m3u8") || file.isEmpty()) {
            val base = file.removeSuffix(".m3u8").ifEmpty { "index" }
            "$host/$stream/$base-$start-$duration.m3u8$query"
        } else {
            "$host/$stream/timeshift_abs-$start.ts$query"
        }
    }

    private fun xtream(url: String, startMs: Long, duration: Long, preferHls: Boolean, serverTimezone: String?): String? {
        // http://host:port/(live/)?user/pass/id(.ext)
        val m = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[a-z0-9]+)?(\?.*)?$""", RegexOption.IGNORE_CASE)
            .find(url) ?: return null
        val query = m.groupValues[6]
        val (host, user, pass, id) = m.destructured
        // HLS (.m3u8) replays come with a length, so the seek bar and skipping work properly.
        val ext = if (preferHls) ".m3u8" else m.groupValues[5].ifEmpty { ".ts" }
        val zone = serverTimezone?.takeIf { it.isNotBlank() }?.let { zoneOf(it) ?: TimeZone.UTC }
            ?: TimeZone.currentSystemDefault()
        val minutes = (duration / 60).coerceAtLeast(1)
        return "$host/timeshift/$user/$pass/$minutes/${formatStamp(startMs, zone)}/$id$ext$query"
    }

    /**
     * Other ways to ask for the same catch-up, tried in turn if [url] fails, because Xtream
     * panels differ: TS instead of HLS, the older timeshift.php form, the link in this device's
     * time instead of the server's (or the other way round), and with/without "/live".
     */
    fun alternatives(
        url: String,
        serverTimezone: String?,
        /** The show's own length in minutes: some panels refuse a window longer than that. */
        showMinutes: Long? = null,
        /**
         * A show still on air (watch from the beginning): how many minutes of it have aired.
         * Some panels refuse a window that reaches into the future.
         */
        airedMinutes: Long? = null
    ): List<String> {
        val path = url.substringBefore('?')
        val query = url.substring(path.length)
        val m = Regex("""^(https?://[^/]+)/timeshift/([^/]+)/([^/]+)/(\d+)/([0-9-]+:[0-9-]+)/(\d+)(\.[a-z0-9]+)?$""", RegexOption.IGNORE_CASE)
            .find(path) ?: return listOfNotNull(tsFallback(url))
        val (host, user, pass, minutes, stamp, id) = m.destructured
        val ext = m.groupValues[7]
        val out = LinkedHashSet<String>()
        if (ext.equals(".m3u8", true)) out += "$host/timeshift/$user/$pass/$minutes/$stamp/$id.ts$query"
        // TS answered with something that isn't video: many panels only replay as HLS.
        else out += "$host/timeshift/$user/$pass/$minutes/$stamp/$id.m3u8$query"
        // A show still on air: only the part that has aired so far (in both forms). Tried before
        // the other forms below, so a refusal doesn't end with the "other clock" link, which
        // plays an earlier show when the server's time zone was right all along.
        val aired = airedMinutes?.coerceAtLeast(1)?.takeIf { it < (minutes.toLongOrNull() ?: 0) }
        if (aired != null) {
            out += "$host/timeshift/$user/$pass/$aired/$stamp/$id${ext.ifEmpty { ".ts" }}$query"
            out += "$host/timeshift/$user/$pass/$aired/$stamp/$id${if (ext.equals(".m3u8", true)) ".ts" else ".m3u8"}$query"
        }
        // Just the show, without the extra time after it (in both forms).
        val short = showMinutes?.coerceAtLeast(1)?.takeIf { it < (minutes.toLongOrNull() ?: 0) }
        if (short != null) {
            out += "$host/timeshift/$user/$pass/$short/$stamp/$id${ext.ifEmpty { ".ts" }}$query"
            out += "$host/timeshift/$user/$pass/$short/$stamp/$id${if (ext.equals(".m3u8", true)) ".ts" else ".m3u8"}$query"
        }
        // timeshift.php form (some panels only answer this).
        out += "$host/streaming/timeshift.php?username=$user&password=$pass&stream=$id&start=$stamp&duration=$minutes"
        // Same request with the time written in the other clock (server vs device).
        val serverZone = serverTimezone?.takeIf { it.isNotBlank() }?.let { zoneOf(it) ?: TimeZone.UTC }
        val startMs = parseStamp(stamp, serverZone ?: TimeZone.currentSystemDefault())
        if (startMs != null) {
            val other = formatStamp(
                startMs,
                if (serverZone != null) TimeZone.currentSystemDefault() else TimeZone.UTC
            )
            if (other != stamp) out += "$host/timeshift/$user/$pass/$minutes/$other/$id${ext.ifEmpty { ".ts" }}$query"
        }
        out.remove(url)
        return out.toList()
    }

    /** The TS version of an Xtream HLS catch-up link, for panels that don't offer HLS. */
    fun tsFallback(url: String): String? {
        val path = url.substringBefore('?')
        if (!path.contains("/timeshift/") || !path.endsWith(".m3u8", ignoreCase = true)) return null
        return path.dropLast(".m3u8".length) + ".ts" + url.substring(path.length)
    }

    internal fun fill(template: String, start: Long, end: Long, now: Long, duration: Long): String {
        var out = template
        // {utc:YmdHMS} / ${start:Y-m-d} style formatted dates. (Every "}" escaped: Android's regex
        // engine rejects a bare one, which closed the app, though desktop Java accepts it.)
        out = Regex("""\$?\{(utc|start|utcend|end|lutc|now|timestamp):([^}]+)\}""").replace(out) { m ->
            val epoch = when (m.groupValues[1]) {
                "utcend", "end" -> end
                "lutc", "now", "timestamp" -> now
                else -> start
            }
            formatPattern(m.groupValues[2], epoch)
        }
        out = Regex("""\$?\{duration:(\d+)\}""").replace(out) { m ->
            val divisor = m.groupValues[1].toLongOrNull()?.coerceAtLeast(1) ?: 1
            (duration / divisor).toString()
        }
        out = Regex("""\$?\{offset:(\d+)\}""").replace(out) { m ->
            val divisor = m.groupValues[1].toLongOrNull()?.coerceAtLeast(1) ?: 1
            ((now - start) / divisor).toString()
        }
        val simple = mapOf(
            "utc" to start, "start" to start, "timestamp" to now,
            "utcend" to end, "end" to end,
            "lutc" to now, "now" to now,
            "duration" to duration, "offset" to (now - start)
        )
        simple.forEach { (k, v) ->
            out = out.replace("\${$k}", v.toString()).replace("{$k}", v.toString())
        }
        // Bare {Y}{m}{d}{H}{M}{S} refer to the program start in local time.
        val local = Instant.fromEpochMilliseconds(start * 1000).toLocalDateTime(TimeZone.currentSystemDefault())
        out = out
            .replace("{Y}", year4(local.year))
            .replace("{m}", two(local.month.ordinal + 1))
            .replace("{d}", two(local.day))
            .replace("{H}", two(local.hour))
            .replace("{M}", two(local.minute))
            .replace("{S}", two(local.second))
        return out
    }

    private fun formatPattern(pattern: String, epochSec: Long): String {
        return runCatching {
            val dt = Instant.fromEpochMilliseconds(epochSec * 1000).toLocalDateTime(TimeZone.UTC)
            buildString {
                pattern.forEach { c ->
                    when (c) {
                        'Y' -> append(year4(dt.year))
                        'm' -> append(two(dt.month.ordinal + 1))
                        'd' -> append(two(dt.day))
                        'H' -> append(two(dt.hour))
                        'M' -> append(two(dt.minute))
                        'S' -> append(two(dt.second))
                        else -> append(c)
                    }
                }
            }
        }.getOrDefault(epochSec.toString())
    }

    private fun two(value: Int): String = if (value in 0..9) "0$value" else value.toString()

    private fun year4(value: Int): String = value.toString().padStart(4, '0')

    private fun formatStamp(epochMs: Long, zone: TimeZone): String {
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
        return "${year4(dt.year)}-${two(dt.month.ordinal + 1)}-${two(dt.day)}:${two(dt.hour)}-${two(dt.minute)}"
    }

    private val STAMP = Regex("""^(\d{1,4})-(\d{1,2})-(\d{1,2}):(\d{1,2})-(\d{1,2})$""")

    private fun parseStamp(value: String, zone: TimeZone): Long? = runCatching {
        val m = STAMP.matchEntire(value) ?: return@runCatching null
        val (y, mo, d, h, mi) = m.destructured
        LocalDateTime(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), 0, 0)
            .toInstant(zone).toEpochMilliseconds()
    }.getOrNull()

    private val GMT_OFFSET = Regex("""^(?:GMT|UTC)?\s*([+-])(\d{1,2})(?::?(\d{2}))?$""", RegexOption.IGNORE_CASE)

    /** A named or fixed-offset zone; null for blank, UTC for names the platform doesn't know (like TimeZone.getTimeZone). */
    private fun zoneOf(name: String?): TimeZone? {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return null
        runCatching { TimeZone.of(n) }.getOrNull()?.let { return it }
        GMT_OFFSET.matchEntire(n)?.let { m ->
            val sign = if (m.groupValues[1] == "-") "-" else "+"
            val hours = m.groupValues[2].padStart(2, '0')
            val minutes = m.groupValues[3].ifEmpty { "00" }.padStart(2, '0')
            runCatching { TimeZone.of("$sign$hours:$minutes") }.getOrNull()?.let { return it }
        }
        return TimeZone.UTC
    }
}
