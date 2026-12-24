package com.nuvio.app.music

import java.time.Instant
import java.time.ZoneId

/**
 * The periods of the stats page. [days] is the length counted back from today, today included; a
 * month is 30 days, three months 91, six months 182 and a year 365, so the period before one is always
 * exactly as long. All Time has no length.
 */
internal enum class MusicStatsPeriod(val days: Int?) {
    WEEK(7),
    MONTH(30),
    THREE_MONTHS(91),
    SIX_MONTHS(182),
    YEAR(365),
    ALL(null),
}

/** Morning 5-11, afternoon 12-16, evening 17-21, night 22-4. */
internal enum class MusicDayPart {
    MORNING,
    AFTERNOON,
    EVENING,
    NIGHT;

    companion object {
        fun ofHour(hour: Int): MusicDayPart = when (Math.floorMod(hour, 24)) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> NIGHT
        }
    }
}

/** [topVideoId] is the artist's most played song in the period, used to find a cover. */
internal data class MusicStatsArtist(val name: String, val plays: Int, val topVideoId: String?)

/** [heardMs] is 0 where only play counts are known (All Time reads the totals kept since the start). */
internal data class MusicStatsSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val plays: Int,
    val heardMs: Long,
)

/** The song played most often on one day, with that [day] (a day number) and its [plays]. */
internal data class MusicStatsRepeat(val song: MusicStatsSong, val day: Long, val plays: Int)

/** Time, plays and counts for one stretch of days. [approximate] when some time is worked out from song lengths. */
internal data class MusicStatsTotals(
    val ms: Long,
    val plays: Int,
    val artistCount: Int,
    val songCount: Int,
    val approximate: Boolean,
)

/** [percent] is positive for more listening than the previous period, negative for less. */
internal data class MusicStatsComparison(val percent: Int, val previousPartial: Boolean)

internal data class MusicStatsNewFinds(
    val artistCount: Int,
    val songCount: Int,
    /** Share of the period's plays that were songs heard for the first time, in percent. */
    val sharePercent: Int,
    val topSongs: List<MusicStatsSong>,
    val topArtists: List<MusicStatsArtist>,
) {
    val isEmpty: Boolean get() = artistCount == 0 && songCount == 0
}

internal data class MusicStatsHabits(
    val morningMs: Long,
    val afternoonMs: Long,
    val eveningMs: Long,
    val nightMs: Long,
    /** Monday to Friday, from the per-day history. */
    val weekdayMs: Long,
    /** Saturday and Sunday, from the per-day history. */
    val weekendMs: Long,
    val activeDays: Int,
    val spanDays: Int,
    val longestStreak: Int,
) {
    val dayPartTotalMs: Long get() = morningMs + afternoonMs + eveningMs + nightMs

    fun msOf(part: MusicDayPart): Long = when (part) {
        MusicDayPart.MORNING -> morningMs
        MusicDayPart.AFTERNOON -> afternoonMs
        MusicDayPart.EVENING -> eveningMs
        MusicDayPart.NIGHT -> nightMs
    }
}

/**
 * Everything the stats page shows for one [period].
 *
 * Time, plays and the weekday figures come from the per-day history, which covers every day kept.
 * Hours, the repeat day, new finds, day parts and the distinct counts come from the play-by-play log,
 * which only starts when it was first written; [detailPartial] is true when that log does not reach
 * back over the whole period, and [detailSinceDay] is the day number it starts on (null when it holds
 * nothing yet). Hours are never made up for days before the log: [hourMs] only holds logged plays.
 */
internal data class MusicPeriodStats(
    val period: MusicStatsPeriod,
    /** First day of the period; null for All Time. */
    val startDay: Long?,
    val endDay: Long,
    val totals: MusicStatsTotals,
    /** The period of equal length right before this one; null for All Time or when nothing was heard then. */
    val previousTotals: MusicStatsTotals?,
    val comparison: MusicStatsComparison?,
    val topArtists: List<MusicStatsArtist>,
    val topSongs: List<MusicStatsSong>,
    /** Listening time per weekday, Monday first. */
    val weekdayMs: List<Long>,
    /** Listening time per hour of the day, 0 to 23, from logged plays only. */
    val hourMs: List<Long>,
    val detailPartial: Boolean,
    val detailSinceDay: Long?,
    val repeat: MusicStatsRepeat?,
    /** Null for All Time, where everything is new. */
    val newFinds: MusicStatsNewFinds?,
    val habits: MusicStatsHabits,
) {
    val isEmpty: Boolean get() = totals.plays == 0 && totals.ms == 0L

    /** Monday = 0. Null when there is no listening on any weekday. */
    fun peakWeekday(): Int? = peakIndex(weekdayMs)

    /** Null when no hour has any logged listening. */
    fun peakHour(): Int? = peakIndex(hourMs)

    private fun peakIndex(values: List<Long>): Int? {
        var best = -1
        var bestValue = 0L
        values.forEachIndexed { index, value ->
            if (value > bestValue) {
                best = index
                bestValue = value
            }
        }
        return if (best >= 0) best else null
    }
}

/** The pure counting behind the stats page. Nothing here needs a device. */
internal object MusicStatsCompute {
    /** A song needs this many plays in one day to count as on repeat. */
    const val REPEAT_MIN_PLAYS = 3

    /** The day number of [timeMs] in [zone]. */
    fun dayNumber(timeMs: Long, zone: ZoneId): Long =
        MusicListeningDays.dayNumber(timeMs, offsetMs(timeMs, zone))

    /** The hour of day, 0 to 23, of [timeMs] in [zone]. */
    fun hourOfDay(timeMs: Long, zone: ZoneId): Int =
        (Math.floorMod(timeMs + offsetMs(timeMs, zone), MusicListeningDays.DAY_MS) / HOUR_MS).toInt()

    /** Monday = 0 for a day number (day 0 was a Thursday). */
    fun weekdayIndex(day: Long): Int = Math.floorMod(day + 3L, 7L).toInt()

    private const val HOUR_MS = 3_600_000L

    private fun offsetMs(timeMs: Long, zone: ZoneId): Int =
        zone.rules.getOffset(Instant.ofEpochMilli(timeMs)).totalSeconds * 1000

    private class Located(val event: MusicListenEvent, val day: Long, val hour: Int)

    private fun locate(events: List<MusicListenEvent>, zone: ZoneId): List<Located> =
        events.map { Located(it, dayNumber(it.timeMs, zone), hourOfDay(it.timeMs, zone)) }

    private fun artistKey(artist: String): String =
        MusicFilters.normalizeArtistName(artist).ifBlank { artist.trim().lowercase() }

    /**
     * Works out [period] as of [nowMs].
     *
     * [events] is the play-by-play log, [days] the per-day history, [tracks] and [artists] the all-time
     * totals kept per song and artist, and [totalPlays] the plays counted since the start (some of them
     * may predate the per-day history). [zone] decides which day and hour a moment falls in.
     */
    fun compute(
        period: MusicStatsPeriod,
        events: List<MusicListenEvent>,
        days: List<MusicDayListen>,
        tracks: List<MusicTrackListen>,
        artists: List<MusicArtistListen>,
        totalPlays: Int,
        nowMs: Long,
        zone: ZoneId,
        artistLimit: Int = 8,
        songLimit: Int = 5,
    ): MusicPeriodStats {
        val today = dayNumber(nowMs, zone)
        val length = period.days
        val start: Long? = length?.let { today - it + 1L }
        val low = start ?: Long.MIN_VALUE

        val located = locate(events, zone)
        val inRange = located.filter { it.day in low..today }
        val daysIn = days.filter { it.day in low..today }

        // Totals and the weekday figures: the per-day history, which holds every day kept.
        val recordedMs = daysIn.sumOf { MusicListeningDays.effectiveMs(it) }
        val recordedPlays = daysIn.sumOf { it.plays }
        val estimated = daysIn.any { it.heardMs <= 0L && it.estimatedMs > 0L }
        val legacyPlays = if (period == MusicStatsPeriod.ALL) (totalPlays - recordedPlays).coerceAtLeast(0) else 0
        val artistCount = if (period == MusicStatsPeriod.ALL && artists.isNotEmpty()) {
            artists.size
        } else {
            distinctArtists(inRange)
        }
        val songCount = if (period == MusicStatsPeriod.ALL && tracks.isNotEmpty()) {
            tracks.size
        } else {
            inRange.mapTo(HashSet()) { it.event.videoId }.size
        }
        val totals = MusicStatsTotals(
            ms = recordedMs + legacyPlays * MusicListeningDays.DEFAULT_TRACK_MS,
            plays = recordedPlays + legacyPlays,
            artistCount = artistCount,
            songCount = songCount,
            approximate = estimated || legacyPlays > 0
        )

        val weekday = LongArray(7)
        daysIn.forEach { weekday[weekdayIndex(it.day)] += MusicListeningDays.effectiveMs(it) }

        val hour = LongArray(24)
        inRange.forEach { hour[it.hour] += it.event.heardMs.coerceAtLeast(0L) }

        // How far back the play-by-play log can be trusted for this period.
        val firstEventDay = located.minOfOrNull { it.day }
        val uncovered = daysIn.any { it.plays > 0 && (firstEventDay == null || it.day < firstEventDay) } ||
            legacyPlays > 0
        val detailPartial = uncovered
        val detailSinceDay = if (uncovered) firstEventDay else null

        // The period right before, as long as this one.
        var previousTotals: MusicStatsTotals? = null
        var comparison: MusicStatsComparison? = null
        if (start != null && length != null) {
            val previousStart = start - length
            val previousEnd = start - 1L
            val previousDays = days.filter { it.day in previousStart..previousEnd }
            val previousLocated = located.filter { it.day in previousStart..previousEnd }
            val previousMs = previousDays.sumOf { MusicListeningDays.effectiveMs(it) }
            val previousPlays = previousDays.sumOf { it.plays }
            if (previousMs > 0L || previousPlays > 0) {
                previousTotals = MusicStatsTotals(
                    ms = previousMs,
                    plays = previousPlays,
                    artistCount = distinctArtists(previousLocated),
                    songCount = previousLocated.mapTo(HashSet()) { it.event.videoId }.size,
                    approximate = previousDays.any { it.heardMs <= 0L && it.estimatedMs > 0L }
                )
                if (previousMs > 0L) {
                    val percent = Math.round((recordedMs - previousMs) * 100.0 / previousMs).toInt()
                    val firstDataDay = days.minOfOrNull { it.day }
                    comparison = MusicStatsComparison(
                        percent = percent,
                        previousPartial = firstDataDay != null && firstDataDay > previousStart
                    )
                }
            }
        }

        val topArtists = if (period == MusicStatsPeriod.ALL && artists.isNotEmpty()) {
            allTimeArtists(artists, tracks, artistLimit)
        } else {
            artistsOf(inRange, artistLimit)
        }
        val topSongs = if (period == MusicStatsPeriod.ALL && tracks.isNotEmpty()) {
            tracks
                .sortedWith(
                    compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs }
                )
                .take(songLimit)
                .map { MusicStatsSong(it.videoId, it.title, it.artist, it.plays, 0L) }
        } else {
            songsOf(inRange, songLimit)
        }

        return MusicPeriodStats(
            period = period,
            startDay = start,
            endDay = today,
            totals = totals,
            previousTotals = previousTotals,
            comparison = comparison,
            topArtists = topArtists,
            topSongs = topSongs,
            weekdayMs = weekday.toList(),
            hourMs = hour.toList(),
            detailPartial = detailPartial,
            detailSinceDay = detailSinceDay,
            repeat = repeatOf(inRange),
            newFinds = if (start == null) null else newFindsOf(start, located, inRange, tracks, artists),
            habits = habitsOf(period, today, daysIn, hour)
        )
    }

    private fun distinctArtists(list: List<Located>): Int =
        list.mapNotNullTo(HashSet()) { artistKey(it.event.artist).takeIf { key -> key.isNotEmpty() } }.size

    private fun songsOf(list: List<Located>, limit: Int): List<MusicStatsSong> =
        list.groupBy { it.event.videoId }
            .map { (id, plays) ->
                val latest = plays.maxByOrNull { it.event.timeMs }!!.event
                MusicStatsSong(
                    videoId = id,
                    title = latest.title,
                    artist = latest.artist,
                    plays = plays.size,
                    heardMs = plays.sumOf { it.event.heardMs.coerceAtLeast(0L) }
                )
            }
            .sortedWith(
                compareByDescending<MusicStatsSong> { it.plays }
                    .thenByDescending { it.heardMs }
                    .thenBy { it.title }
            )
            .take(limit)

    private fun artistsOf(list: List<Located>, limit: Int): List<MusicStatsArtist> {
        val groups: Map<String, List<Located>> =
            list.groupBy { artistKey(it.event.artist) }.filterKeys { it.isNotEmpty() }
        return groups.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, List<Located>>> { it.value.size }
                    .thenByDescending { entry -> entry.value.sumOf { it.event.heardMs.coerceAtLeast(0L) } }
                    .thenBy { it.key }
            )
            .take(limit)
            .map { entry ->
                val latest = entry.value.maxByOrNull { it.event.timeMs }!!.event
                val topId = entry.value
                    .groupBy { it.event.videoId }
                    .maxByOrNull { it.value.size }
                    ?.key
                MusicStatsArtist(latest.artist.trim(), entry.value.size, topId)
            }
    }

    private fun allTimeArtists(
        artists: List<MusicArtistListen>,
        tracks: List<MusicTrackListen>,
        limit: Int,
    ): List<MusicStatsArtist> {
        val byPlays = tracks.sortedByDescending { it.plays }
        return artists
            .sortedWith(
                compareByDescending<MusicArtistListen> { it.plays }.thenByDescending { it.lastPlayedMs }
            )
            .take(limit)
            .map { artist ->
                val lead = byPlays.firstOrNull { track ->
                    MusicFilters.normalizeArtistName(track.artist) == artist.normalized ||
                        track.artist.equals(artist.name, ignoreCase = true)
                }
                MusicStatsArtist(artist.name, artist.plays, lead?.videoId)
            }
    }

    private fun repeatOf(list: List<Located>): MusicStatsRepeat? {
        if (list.isEmpty()) return null
        var bestPlays = 0
        var bestDay = Long.MIN_VALUE
        var bestId: String? = null
        list.groupBy { it.day }.forEach { (day, onDay) ->
            onDay.groupBy { it.event.videoId }.forEach { (id, plays) ->
                val count = plays.size
                if (count > bestPlays || (count == bestPlays && day > bestDay)) {
                    bestPlays = count
                    bestDay = day
                    bestId = id
                }
            }
        }
        val id = bestId ?: return null
        if (bestPlays < REPEAT_MIN_PLAYS) return null
        val song = songsOf(list.filter { it.event.videoId == id }, 1).firstOrNull() ?: return null
        return MusicStatsRepeat(song = song, day = bestDay, plays = bestPlays)
    }

    /**
     * Songs and artists whose very first play is inside the period. A song with plays from before the
     * log began (its all-time count is higher than the plays in the log) is not new, and one the
     * all-time totals no longer hold is left out rather than guessed at.
     */
    private fun newFindsOf(
        start: Long,
        all: List<Located>,
        inRange: List<Located>,
        tracks: List<MusicTrackListen>,
        artists: List<MusicArtistListen>,
    ): MusicStatsNewFinds {
        val firstDayBySong = HashMap<String, Long>()
        val playsBySong = HashMap<String, Int>()
        val firstDayByArtist = HashMap<String, Long>()
        val playsByArtist = HashMap<String, Int>()
        all.forEach { located ->
            val id = located.event.videoId
            firstDayBySong[id] = minOf(firstDayBySong[id] ?: located.day, located.day)
            playsBySong[id] = (playsBySong[id] ?: 0) + 1
            val key = artistKey(located.event.artist)
            if (key.isNotEmpty()) {
                firstDayByArtist[key] = minOf(firstDayByArtist[key] ?: located.day, located.day)
                playsByArtist[key] = (playsByArtist[key] ?: 0) + 1
            }
        }
        val trackPlays = HashMap<String, Int>()
        tracks.forEach { trackPlays[it.videoId] = it.plays }
        val artistPlays = HashMap<String, Int>()
        artists.forEach { artistPlays[it.normalized] = it.plays }

        val newSongs = inRange.mapTo(LinkedHashSet()) { it.event.videoId }.filterTo(HashSet()) { id ->
            val first = firstDayBySong[id] ?: Long.MAX_VALUE
            val known = trackPlays[id]
            first >= start && known != null && known <= (playsBySong[id] ?: 0)
        }
        val newArtists = inRange
            .mapNotNullTo(LinkedHashSet()) { artistKey(it.event.artist).takeIf { key -> key.isNotEmpty() } }
            .filterTo(HashSet()) { key ->
                val first = firstDayByArtist[key] ?: Long.MAX_VALUE
                val known = artistPlays[key]
                first >= start && known != null && known <= (playsByArtist[key] ?: 0)
            }

        val newSongPlays = inRange.count { it.event.videoId in newSongs }
        val share = if (inRange.isEmpty()) {
            0
        } else {
            Math.round(newSongPlays * 100.0 / inRange.size).toInt()
        }
        return MusicStatsNewFinds(
            artistCount = newArtists.size,
            songCount = newSongs.size,
            sharePercent = share,
            topSongs = songsOf(inRange.filter { it.event.videoId in newSongs }, 3),
            topArtists = artistsOf(inRange.filter { artistKey(it.event.artist) in newArtists }, 3)
        )
    }

    private fun habitsOf(
        period: MusicStatsPeriod,
        today: Long,
        daysIn: List<MusicDayListen>,
        hourMs: LongArray,
    ): MusicStatsHabits {
        val parts = LongArray(4)
        hourMs.forEachIndexed { hour, ms -> parts[MusicDayPart.ofHour(hour).ordinal] += ms }

        var weekdayMs = 0L
        var weekendMs = 0L
        val active = ArrayList<Long>()
        daysIn.forEach { entry ->
            val ms = MusicListeningDays.effectiveMs(entry)
            if (ms <= 0L && entry.plays <= 0) return@forEach
            if (weekdayIndex(entry.day) >= 5) weekendMs += ms else weekdayMs += ms
            active.add(entry.day)
        }
        val span = period.days
            ?: ((active.minOrNull()?.let { today - it + 1L } ?: 1L).coerceAtLeast(1L).toInt())
        return MusicStatsHabits(
            morningMs = parts[MusicDayPart.MORNING.ordinal],
            afternoonMs = parts[MusicDayPart.AFTERNOON.ordinal],
            eveningMs = parts[MusicDayPart.EVENING.ordinal],
            nightMs = parts[MusicDayPart.NIGHT.ordinal],
            weekdayMs = weekdayMs,
            weekendMs = weekendMs,
            activeDays = active.distinct().size,
            spanDays = span,
            longestStreak = longestStreak(active)
        )
    }

    /** The longest run of consecutive day numbers in [days]. */
    fun longestStreak(days: List<Long>): Int {
        var best = 0
        var current = 0
        var previous: Long? = null
        days.distinct().sorted().forEach { day ->
            current = if (previous != null && day == previous!! + 1L) current + 1 else 1
            if (current > best) best = current
            previous = day
        }
        return best
    }
}
