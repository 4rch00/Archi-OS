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
