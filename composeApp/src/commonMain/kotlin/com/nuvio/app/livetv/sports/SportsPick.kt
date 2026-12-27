package com.nuvio.app.livetv.sports

/** The games behind one button of the Sports page on one day. */
class SportsPick(
    val games: List<SportsEvent>,
    /** The leagues to choose from, in the order they stand. */
    val leagues: List<League> = emptyList(),
    /** How many games each league has this day. */
    val counts: Map<String, Int> = emptyMap(),
    /** Nothing this day: the day the games are from instead. */
    val nextDay: Int? = null,
    /** One club's games, from several days. */
    val club: FollowedTeam? = null,
) {
    companion object {
        const val LAST_DAY = 6

        fun of(
            events: List<SportsEvent>, day: Int, pick: String?, league: String?, settings: SportsSettings, follows: SportsFollows, dayStart: (Int) -> Long,
        ): SportsPick {
            val listings = SportsConference.prepare(events)
            SportsClubs.of(pick, follows)?.let { club ->
                return SportsPick(listings.filter { SportsClubs.plays(club, it) }.sortedBy { it.startMs }, club = club)
            }
            fun on(d: Int) = listings.filter { it.startMs in dayStart(d) until dayStart(d + 1) }
            val today = on(day)
            val tab = SportsTab.of(pick) ?: return SportsPick(
                if (pick == null) today else today.filter { SportsCatalog.league(it.leagueId)?.sport?.name == pick },
            )
            val known = SportsTab.entries.flatMap { it.ids }
            val leagues = tab.leagues(settings) + if (tab == SportsTab.EUROPE) emptyList() else {
                SportsCatalog.ordered(settings).filter { it.sport == tab.sport && !it.guideOnly && it.id !in known && SportsCatalog.shown(it, settings) }
            }
            val wanted = league?.takeIf { id -> leagues.any { it.id == id } }?.let(::listOf) ?: leagues.map { it.id }
            fun mine(list: List<SportsEvent>) = list.filter { SportsConference.belongs(it, wanted) }
            val counts = today.groupingBy { it.leagueId }.eachCount()
            val games = mine(today)
            if (games.isNotEmpty()) return SportsPick(games, leagues, counts)
            val next = (day + 1..LAST_DAY).firstOrNull { mine(on(it)).isNotEmpty() }
            return SportsPick(next?.let { mine(on(it)) }.orEmpty(), leagues, counts, next)
        }

        /** Where a league stands; a conference comes right before the games it shows. */
        fun places(settings: SportsSettings): (String) -> Int {
            val rank = SportsCatalog.ordered(settings).withIndex().associate { (i, l) -> l.id to i }
            return { id ->
                val shows = SportsCatalog.league(id)?.conferenceOf.orEmpty()
                if (shows.isEmpty()) (rank[id] ?: 9_999) * 2 + 1 else shows.minOf { (rank[it] ?: 9_999) * 2 }
            }
        }
    }
}
