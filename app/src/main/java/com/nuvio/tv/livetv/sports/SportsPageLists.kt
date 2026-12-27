package com.nuvio.tv.livetv.sports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest

/** Page preparation stays off the screen thread, including the first day/filter selection. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun <T> Flow<T>.prepareSportsPages(build: (T) -> SportsPageData): Flow<SportsPageData> =
    mapLatest { build(it) }.flowOn(Dispatchers.Default)

/** A previous selection's games must not appear beneath the newly selected day or filter. */
internal fun sportsPageFor(query: SportsPageQuery, latest: SportsPageData?): SportsPageData? =
    latest?.takeIf { it.query == query }

/**
 * What the Sports page shows: the day, the filter (My Teams, All Events, a sport…), the sport
 * picked under All Events, and My Teams' sport (null: all of them). Set by the screen.
 */
internal data class SportsPageQuery(
    val day: Int,
    val chip: String,
    val allSportPick: String?,
    val rowsSport: Sport?,
    /** All Events with a sport picked: one of its leagues (the league row under the sports), or null for all of them. */
    val leaguePick: String? = null
) {
    val leagueView: String? get() = chip.takeIf { it.startsWith(CHIP_LEAGUE) }?.removePrefix(CHIP_LEAGUE)
    val rowsPage: Boolean get() = chip == CHIP_MINE || rowsSport != null
}

/** The Sports page's sections for the day on screen. */
internal class DaySections(
    val weekLong: List<SportsEvent>,
    val live: List<SportsEvent>,
    val upcoming: List<SportsEvent>,
    val finished: List<SportsEvent>,
    val liveCount: Int
)

/** The page's lists for one [query]: the day's games, its sports, its sections, and My Teams' rows (on My Teams only). */
internal class SportsPageData(
    val query: SportsPageQuery,
    val dayEvents: List<SportsEvent>,
    val allSports: List<Sport>,
    /** The sport picked under All Events, if the day has it. */
    val allSport: String?,
    val sections: DaySections,
    val rows: MyTeamsPage?,
    /** All Events with a sport picked: that sport's leagues for the league row (ones with games this day first). */
    val sportLeagues: List<League> = emptyList(),
    /** The league picked on that row, if it's one of them. */
    val league: String? = null,
    /**
     * The picked league has no games this day: the day (offset from today) of its next games,
     * which the sections hold instead. Null when it has games this day, or none coming up.
     */
    val nextDay: Int? = null,
    /** How many games each league has this day. */
    val leagueCounts: Map<String, Int> = emptyMap()
)

/**
 * Builds the Sports page's lists. Filtering, grouping and sorting ~1,000 games used to run on
 * the screen thread while it drew, every 15 seconds and on every score; the page's view model
 * now does it in the background (see [SportsViewModel.pageData]).
 */
internal object SportsPageLists {
    fun build(
        repo: SportsRepository,
        q: SportsPageQuery,
        events: List<SportsEvent>,
        known: List<SportsEvent>,
        matches: Map<String, List<ChannelMatch>>,
        follows: SportsFollows,
        settings: SportsSettings,
        hasChannels: Boolean,
        now: Long,
        restoredRows: MyTeamsPage? = null
    ): SportsPageData {
        val listings = SportsConference.prepare(SportsEventListings.forPage(
            events, known, follows, repo.dayStart(-SportsRepository.DAYS_BACK - 1),
            repo.dayStart(SportsRepository.DAYS_AHEAD + 2), now
        ))
        val dayStart = repo.dayStart(q.day)
        val dayEnd = repo.dayStart(q.day + 1)
        val todayStart = repo.dayStart(0)
        val active = repo.activeLeagues(settings, follows).map { it.id }.toSet() + SportsMatcher.OTHER_ID
        // "Only games on my channels": once channels have been looked for, games on now or coming up
        // that none of them show are left out (results, your teams' games and names you follow stay).
        val filterToChannels = settings.onlyOnMyChannels && hasChannels && matches.isNotEmpty()
        val leagueView = q.leagueView
        // Whether [ev] shows on the day [dayStart]..[dayEnd]: in a shown league, on that day, and
        // (with "only games on my channels") on one of them.
        fun onDay(ev: SportsEvent, dayStart: Long, dayEnd: Long): Boolean {
            // A finished game or event shows on the day it finished only (a race weekend or a
            // tournament isn't repeated on every day of its dates once it's over).
            val onDay = when {
                ev.state == GameState.POST -> {
                    val finished = if (ev.hasTime) ev.startMs else minOf(ev.endMs ?: ev.startMs, now)
                    finished in dayStart until dayEnd
                }
                // A game still live after midnight stays on Today until it finishes, even
                // though it started yesterday (untimed events below already do this).
                ev.hasTime -> ev.startMs in dayStart until dayEnd ||
                    (ev.state == GameState.LIVE && dayStart == todayStart)
                // A tournament or race weekend still to come: on the day it starts only.
                ev.state == GameState.PRE -> ev.startMs in dayStart until dayEnd
                // One under way: today and the days ahead it still runs (not the days before today).
                else -> dayEnd > now && ev.startMs < dayEnd && (ev.endMs ?: (ev.startMs + 1)) >= dayStart
            }
            return ev.leagueId in active && onDay &&
                (!filterToChannels || ev.state == GameState.POST || isMine(ev, follows, includeLeagues = false) ||
                    matches[ev.id]?.isNotEmpty() == true)
        }
        val weekStart = repo.dayStart(-1)
        val weekEnd = repo.dayStart(SportsRepository.DAYS_AHEAD + 1)
        val dayEvents = if (leagueView != null) listings.filter { ev ->
            ev.leagueId == leagueView && ev.startMs < weekEnd && (ev.endMs ?: ev.startMs) >= weekStart
        } else listings.filter { ev -> onDay(ev, dayStart, dayEnd) }
        // All Events only: narrow the day to one sport (the sport row under the days).
        val order = SportsCatalog.sportsOrder(settings)
        val tab = SportsTab.of(q.allSportPick)
        val allSports = dayEvents.mapNotNull { SportsCatalog.league(it.leagueId)?.sport }.distinct()
            .filter { sport -> SportsTab.entries.none { it.sport == sport } }
            .sortedBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }
        // A club of yours with its own button: all its games of these days, whatever the competition.
        val club = SportsClubs.of(q.allSportPick, follows)
        val allSport = tab?.key ?: club?.let { q.allSportPick } ?: q.allSportPick?.takeIf { p -> allSports.any { it.name == p } }
        val leagueCounts = dayEvents.groupingBy { it.leagueId }.eachCount()
        // The leagues to choose from: a tab's in your own order and whatever else of its sport you
        // switched on; for another sport the ones with games this day first.
        val sportLeagues = if (q.chip == CHIP_ALL && leagueView == null && allSport != null && club == null) {
            val shownLeagues = repo.activeLeagues(settings, follows).filter { !it.guideOnly }
            if (tab != null) {
                val top = tab.leagues(settings)
                val known = SportsTab.entries.flatMap { it.ids }
                top + if (tab == SportsTab.EUROPE) emptyList() else shownLeagues.filter { it.sport == tab.sport && it.id !in known }
            } else shownLeagues.filter { it.sport.name == allSport }.sortedBy { if (it.id in leagueCounts) 0 else 1 }
        } else emptyList()
        val league = q.leaguePick?.takeIf { p -> sportLeagues.any { it.id == p } }
        val wanted: Collection<String>? = league?.let(::listOf) ?: sportLeagues.takeIf { tab != null && q.chip == CHIP_ALL }?.map { it.id }
        // The picked league with nothing this day: its next match day instead (up to a week ahead).
        var nextDay: Int? = null
        val leagueGames: List<SportsEvent>? = wanted?.let { ids ->
            val today = dayEvents.filter { SportsConference.belongs(it, ids) }
            if (today.isNotEmpty()) return@let today
            for (d in (q.day + 1)..SportsRepository.DAYS_AHEAD) {
                val s = repo.dayStart(d)
                val e = repo.dayStart(d + 1)
                val games = listings.filter { SportsConference.belongs(it, ids) && onDay(it, s, e) }
                if (games.isNotEmpty()) { nextDay = d; return@let games }
            }
            emptyList()
        }
        val shown = when (q.chip) {
            CHIP_MINE -> dayEvents.filter { isMine(it, follows) }
            CHIP_LIVE -> dayEvents.filter { it.state == GameState.LIVE }
            CHIP_ALL -> when {
                club != null -> listings.filter { SportsClubs.plays(club, it) }
                leagueGames != null -> leagueGames
                allSport == null -> dayEvents
                else -> dayEvents.filter { SportsCatalog.league(it.leagueId)?.sport?.name == allSport }
            }
            else -> if (q.chip.startsWith(CHIP_LEAGUE)) dayEvents
            else dayEvents.filter { SportsCatalog.league(it.leagueId)?.sport?.name == q.chip }
        }
        // League rank as a lookup (it was a list search inside every sort comparison).
        val leagueRank = SportsCatalog.ordered(settings).mapIndexed { i, l -> l.id to i }.toMap()
        // A conference comes right before the games it shows.
        fun rank(ev: SportsEvent): Int = (leagueRank[ev.leagueId] ?: 999) * 2 + 1
        fun place(ev: SportsEvent): Int = SportsCatalog.league(ev.leagueId)?.conferenceOf?.takeIf { it.isNotEmpty() }
            ?.minOf { (leagueRank[it] ?: 999) * 2 } ?: rank(ev)
        // Golf, tennis, a race weekend: "in progress" all week in the feed. Live Now only while one
        // of your channels is showing it; otherwise listed under This Week.
        fun airingNow(ev: SportsEvent): Boolean = matches[ev.id]?.any { m -> m.program?.let { now >= it.startMs && now < it.stopMs } == true } == true
        val weekLong = shown.filter { !it.hasTime && it.state == GameState.LIVE && !airingNow(it) }
        val weekIds = weekLong.mapTo(HashSet()) { it.id }
        val live = shown.filter { it.state == GameState.LIVE && it.id !in weekIds }
            .sortedWith(compareByDescending<SportsEvent> { SportsConference.isOne(it) }.thenByDescending { matches[it.id]?.isNotEmpty() == true }.thenByDescending { isMine(it, follows) }.thenBy { rank(it) }.thenBy { it.startMs })
        val upcoming = shown.filter { it.state == GameState.PRE || it.state == GameState.OFF }
            .sortedWith(compareBy<SportsEvent> { if (club != null) 0 else place(it) }.thenBy { if (it.hasTime) it.startMs else Long.MIN_VALUE }.thenByDescending { isMine(it, follows) })
        val finished = shown.filter { it.state == GameState.POST }
            .sortedWith(compareByDescending<SportsEvent> { it.startMs }.thenBy { rank(it) })
            .let { if (leagueView != null || club != null) it.take(12) else it }
        val liveCount = dayEvents.count { it.state == GameState.LIVE && (it.hasTime || airingNow(it)) }
        val rows = if (q.rowsPage) restoredRows ?: SportsRows.build(known, follows, now, q.rowsSport) { isMine(it, follows) } else null
        return SportsPageData(q, dayEvents, allSports, allSport, DaySections(weekLong, live, upcoming, finished, liveCount), rows, sportLeagues, league, nextDay, leagueCounts)
    }
}
