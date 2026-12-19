package com.nuvio.app.core.time

private val IsoDateRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
private val EmbeddedIsoDateRegex = Regex("""(?<!\d)\d{4}-\d{2}-\d{2}(?!\d)""")
private val ZonedIsoDateTimeRegex = Regex(
    """^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:?\d{2})$""",
)
private val LocalIsoDateTimeRegex = Regex(
    """^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?$""",
)

/**
 * Converts episode releases into the viewer's local calendar date. Plain dates and add-ons'
 * UTC-midnight serialization of a date-only release keep their encoded calendar day; real
 * timestamped releases use the viewer's timezone.
 */
internal fun parseEpisodeReleaseLocalDate(
    raw: String?,
    localDateAtEpochMs: (Long) -> String? = EpisodeReleaseDatePlatform::localIsoDateAtEpochMs,
): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    parseIsoCalendarDate(value)?.let { return it }

    parseUtcMidnightCalendarDate(value)?.let { return it }

    parseZonedIsoDateTimeToEpochMs(value)?.let { epochMs ->
        return localDateAtEpochMs(epochMs)
    }

    parseLocalIsoDateTimeToEpochMs(value)?.let {
        return parseIsoCalendarDate(value.take(10))
    }

    return EmbeddedIsoDateRegex.find(value)?.value?.let(::parseIsoCalendarDate)
}

/**
 * Returns the release instant in epoch milliseconds. Zoned timestamps use their exact instant,
 * while date-only values (and UTC-midnight serializations of date-only releases) start on the
 * viewer's local calendar day. A local timestamp without a zone is interpreted in the viewer's
 * timezone.
 */
internal fun parseEpisodeReleaseEpochMs(
    raw: String?,
    localDateTimeToEpochMs: (String) -> Long? = EpisodeReleaseDatePlatform::localDateTimeToEpochMs,
): Long? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    parseIsoCalendarDate(value)?.let { date ->
        return localMidnightEpochMs(date, localDateTimeToEpochMs)
    }
    parseUtcMidnightCalendarDate(value)?.let { date ->
        return localMidnightEpochMs(date, localDateTimeToEpochMs)
    }
    return parseZonedIsoDateTimeToEpochMs(value)
        ?: parseLocalIsoDateTimeToEpochMs(value, localDateTimeToEpochMs)
        ?: EmbeddedIsoDateRegex.find(value)?.value
            ?.let(::parseIsoCalendarDate)
            ?.let { date -> localMidnightEpochMs(date, localDateTimeToEpochMs) }
}

internal fun isEpisodeReleaseAired(
    raw: String?,
    nowEpochMs: Long = EpisodeReleaseDatePlatform.nowEpochMs(),
    localDateTimeToEpochMs: (String) -> Long? = EpisodeReleaseDatePlatform::localDateTimeToEpochMs,
): Boolean? = parseEpisodeReleaseEpochMs(raw, localDateTimeToEpochMs)?.let { releaseEpochMs ->
    releaseEpochMs <= nowEpochMs
}

internal fun daysUntilEpisodeRelease(
    todayIsoDate: String,
    releasedDate: String?,
    localDateAtEpochMs: (Long) -> String? = EpisodeReleaseDatePlatform::localIsoDateAtEpochMs,
): Int? {
    val startDate = parseIsoCalendarDate(todayIsoDate.trim()) ?: return null
    val targetDate = parseEpisodeReleaseLocalDate(releasedDate, localDateAtEpochMs) ?: return null
    return (isoEpochDay(targetDate) - isoEpochDay(startDate)).toInt()
}

internal fun parseIsoCalendarDate(value: String?): String? {
    val date = value?.trim()?.takeIf(IsoDateRegex::matches) ?: return null
    val year = date.substring(0, 4).toIntOrNull() ?: return null
    val month = date.substring(5, 7).toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    val day = date.substring(8, 10).toIntOrNull() ?: return null
    if (day !in 1..daysInMonth(year, month)) return null
    return date
}

internal fun parseZonedIsoDateTimeToEpochMs(value: String): Long? {
    val match = ZonedIsoDateTimeRegex.matchEntire(value.trim()) ?: return null
    val components = match.dateTimeComponentsOrNull() ?: return null
    val offsetMs = parseOffsetMs(match.groupValues[8]) ?: return null
    return components.toUtcEpochMs() - offsetMs
}

private fun parseLocalIsoDateTimeToEpochMs(
    value: String,
    localDateTimeToEpochMs: (String) -> Long? = EpisodeReleaseDatePlatform::localDateTimeToEpochMs,
): Long? {
    val match = LocalIsoDateTimeRegex.matchEntire(value) ?: return null
    val components = match.dateTimeComponentsOrNull() ?: return null
    return localDateTimeToEpochMs(components.normalizedLocalDateTime())
}

/**
 * Some add-ons serialize a date-only episode release as UTC midnight
 * ("2026-12-18T00:00:00.000Z"). That is a calendar date, not an airtime: keep the encoded day
 * instead of shifting it to the previous evening in western timezones.
 */
private fun parseUtcMidnightCalendarDate(value: String): String? {
    val trimmed = value.trim()
    val match = ZonedIsoDateTimeRegex.matchEntire(trimmed) ?: return null
    val components = match.dateTimeComponentsOrNull() ?: return null
    if (parseOffsetMs(match.groupValues[8]) != 0L) return null
    if (components.hour != 0 || components.minute != 0 || components.second != 0 ||
        components.millisecond != 0
    ) return null
    return parseIsoCalendarDate(trimmed.take(10))
}

private fun localMidnightEpochMs(
    date: String,
    localDateTimeToEpochMs: (String) -> Long?,
): Long? = localDateTimeToEpochMs("${date}T00:00:00.000")

private data class DateTimeComponents(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    val millisecond: Int,
) {
    fun toUtcEpochMs(): Long =
        isoEpochDay(year, month, day) * MillisPerDay +
            hour * MillisPerHour +
            minute * MillisPerMinute +
            second * MillisPerSecond +
            millisecond

    fun normalizedLocalDateTime(): String =
        year.toString().padStart(4, '0') + "-" +
            month.toString().padStart(2, '0') + "-" +
            day.toString().padStart(2, '0') + "T" +
            hour.toString().padStart(2, '0') + ":" +
            minute.toString().padStart(2, '0') + ":" +
            second.toString().padStart(2, '0') + "." +
            millisecond.toString().padStart(3, '0')
}

private fun MatchResult.dateTimeComponentsOrNull(): DateTimeComponents? {
    val year = groupValues[1].toIntOrNull() ?: return null
    val month = groupValues[2].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    val day = groupValues[3].toIntOrNull() ?: return null
    val hour = groupValues[4].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val minute = groupValues[5].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    val second = groupValues[6].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    if (day !in 1..daysInMonth(year, month)) return null
    val millisecond = groupValues[7]
        .takeIf { it.isNotEmpty() }
        ?.padEnd(3, '0')
        ?.take(3)
        ?.toIntOrNull()
        ?: 0
    return DateTimeComponents(year, month, day, hour, minute, second, millisecond)
}

private fun parseOffsetMs(value: String): Long? {
    if (value == "Z") return 0L
    val sign = when (value.firstOrNull()) {
        '+' -> 1L
        '-' -> -1L
        else -> return null
    }
    val digits = value.drop(1).replace(":", "")
    if (digits.length != 4) return null
    val hours = digits.take(2).toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val minutes = digits.drop(2).toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return sign * (hours * MillisPerHour + minutes * MillisPerMinute)
}

internal fun isoEpochDay(date: String): Long = isoEpochDay(
    year = date.substring(0, 4).toInt(),
    month = date.substring(5, 7).toInt(),
    day = date.substring(8, 10).toInt(),
)

private fun isoEpochDay(year: Int, month: Int, day: Int): Long {
    val adjustedYear = year.toLong() - if (month <= 2) 1L else 0L
    val era = if (adjustedYear >= 0L) adjustedYear / 400L else (adjustedYear - 399L) / 400L
    val yearOfEra = adjustedYear - era * 400L
    val adjustedMonth = month.toLong() + if (month > 2) -3L else 9L
    val dayOfYear = (153L * adjustedMonth + 2L) / 5L + day - 1L
    val dayOfEra = yearOfEra * 365L + yearOfEra / 4L - yearOfEra / 100L + dayOfYear
    return era * 146_097L + dayOfEra - 719_468L
}

private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

private const val MillisPerSecond = 1_000L
private const val MillisPerMinute = 60L * MillisPerSecond
private const val MillisPerHour = 60L * MillisPerMinute
private const val MillisPerDay = 24L * MillisPerHour
