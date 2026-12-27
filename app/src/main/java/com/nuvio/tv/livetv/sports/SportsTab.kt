package com.nuvio.tv.livetv.sports

import androidx.annotation.StringRes
import com.nuvio.tv.R

/**
 * What most people come to the Sports page for, each with its own button. These leagues show by
 * themselves; every other one only for whoever switches it on.
 */
enum class SportsTab(val key: String, val icon: String, @StringRes val label: Int, val sport: Sport, val ids: List<String>) {
    FOOTBALL(
        "tab_football", "⚽", R.string.sports_tab_football, Sport.FOOTBALL,
        listOf("soccer/ger.1", "soccer/eng.1", "soccer/esp.1", "soccer/ita.1", "soccer/fra.1"),
    ),
    EUROPE(
        "tab_europe", "🏆", R.string.sports_tab_europe, Sport.FOOTBALL,
        listOf("soccer/uefa.champions", "soccer/uefa.europa", "soccer/uefa.europa.conf"),
    ),
    NFL("tab_nfl", "🏈", R.string.sports_tab_nfl, Sport.AMERICAN_FOOTBALL, listOf("football/nfl")),
    NBA("tab_nba", "🏀", R.string.sports_tab_nba, Sport.BASKETBALL, listOf("basketball/nba"));

    /** Its leagues in your own order; one you never moved keeps its place at the end. */
    fun order(s: SportsSettings): List<String> = s.topLeagues.filter { it in ids }.distinct().let { own -> own + (ids - own.toSet()) }

    fun leagues(s: SportsSettings): List<League> = order(s).filter { it !in s.hiddenLeagues }.mapNotNull(SportsCatalog::league)

    companion object {
        /** The tab a saved pick stands for, when it is one. */
        fun of(pick: String?): SportsTab? = entries.firstOrNull { it.key == pick }
    }
}

/** One sport of a day: its leagues in your order, in each the running games first, then by time. */
internal class SportBlock(val tab: SportsTab?, val sport: Sport, val leagues: List<Pair<String, List<SportsEvent>>>)

internal fun sportBlocks(events: List<SportsEvent>, settings: SportsSettings): List<SportBlock> {
    val rank = SportsCatalog.ordered(settings).withIndex().associate { (i, l) -> l.id to i }
    // A conference comes right before the games it shows.
    fun place(id: String): Int = SportsCatalog.league(id)?.conferenceOf?.takeIf { it.isNotEmpty() }?.minOf { (rank[it] ?: 9_999) * 2 } ?: ((rank[id] ?: 9_999) * 2 + 1)
    fun tab(id: String): SportsTab? {
        val league = SportsCatalog.league(id)
        val ids = league?.conferenceOf?.takeIf { it.isNotEmpty() } ?: setOf(id)
        return SportsTab.entries.firstOrNull { tab -> tab.ids.any { it in ids } } ?: SportsTab.FOOTBALL.takeIf { league?.sport == Sport.FOOTBALL }
    }
    fun turn(ev: SportsEvent) = when (ev.state) { GameState.LIVE -> 0; GameState.POST -> 2; else -> 1 }
    return events.groupBy { ev -> tab(ev.leagueId) to (SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER) }.map { (kind, games) ->
        SportBlock(kind.first, kind.second, games.groupBy { it.leagueId }.toList().sortedBy { (id, _) -> place(id) }.map { (id, own) ->
            (SportsCatalog.league(id)?.name ?: "") to own.sortedWith(compareBy<SportsEvent> { turn(it) }.thenBy { it.startMs })
        })
    }.sortedBy { it.tab?.ordinal ?: (100 + it.sport.ordinal) }
}
