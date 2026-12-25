package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.home.HomeSportsSource

/**
 * Which games need channels while nobody has Sports open. Searching for all of them goes through
 * the whole guide, which kept low-memory TVs busy for a minute or more after every update. There,
 * only the games something outside the Sports page uses are looked for; opening Sports finds the rest.
 */
internal object SportsMatchScope {
    private const val HOUR = 3_600_000L
    /** How far ahead a Home row's games are looked for. */
    private const val ROW_AHEAD_MS = 6 * HOUR

    /** [homeRows]: what each Sports row on Home lists (see HomeLiveRow.source). */
    fun neededGames(
        events: List<SportsEvent>,
        settings: SportsSettings,
        follows: SportsFollows,
        pinnedGames: Collection<String>,
        homeRows: Collection<String>,
        now: Long
    ): Set<String> {
        val single = HashSet<String>(pinnedGames)
        follows.reminders.mapTo(single) { it.eventId }
        follows.alertGames.mapTo(single) { it.eventId }
        // Leagues pinned to the Sports bar count as followed, like leagues followed whole.
        val leagues = follows.leagues + follows.pins
        val out = HashSet<String>()
        for (ev in events) {
            if (ev.id in out || ev.state == GameState.POST || !SportsMatchingEvents.inWindow(ev, now)) continue
            val needed = ev.id in single || (ev.leagueId !in settings.hiddenLeagues && (
                ev.leagueId in leagues || ev.sides.any { follows.followsTeam(ev.leagueId, it.team.id) } ||
                    (homeRows.any { rowLists(it, ev.leagueId) } &&
                        (SportsMatchingEvents.startMs(ev, now) ?: Long.MAX_VALUE) <= now + ROW_AHEAD_MS)))
            if (needed) out += ev.id
        }
        return out
    }

    /** The sports found only in the guide are needed too: it has to be read for them. */
    fun needsGuideListings(follows: SportsFollows, homeRows: Collection<String>, guideOnly: Collection<League>): Boolean =
        follows.words.isNotEmpty() || guideOnly.any { league ->
            league.id in follows.leagues || league.id in follows.pins || homeRows.any { rowLists(it, league.id) }
        }

    fun rowLists(source: String, leagueId: String): Boolean = when {
        HomeSportsSource.isLeagues(source) -> leagueId in HomeSportsSource.leagueIds(source)
        source.startsWith("league:") -> leagueId == source.removePrefix("league:")
        source.startsWith("sport:") -> SportsCatalog.league(leagueId)?.sport?.name == source.removePrefix("sport:")
        else -> true
    }

    /**
     * A partial search's channels put in with the others': its own games are replaced (one with
     * nothing now is dropped), the rest stay as they were while they're still on the schedule.
     */
    fun <T> merge(before: Map<String, T>, found: Map<String, T>, searched: Set<String>, scheduled: Set<String>): Map<String, T> =
        before.filterKeys { it !in searched && it in scheduled } + found

    /**
     * Splits half-hours to search into a few parts, earliest first, so the page can show each
     * part's games as soon as it's read. Few on purpose: every part goes back to the guide.
     */
    fun batches(starts: Map<Int, Long>): List<List<Int>> {
        if (starts.isEmpty()) return emptyList()
        val order = starts.keys.sortedBy { starts.getValue(it) }
        val first = starts.getValue(order.first())
        val span = maxOf(BATCH_MIN_MS, (starts.getValue(order.last()) - first) / MAX_BATCHES + 1)
        return order.groupBy { (starts.getValue(it) - first) / span }.values.toList()
    }

    private const val BATCH_MIN_MS = 6 * HOUR
    const val MAX_BATCHES = 4
}
