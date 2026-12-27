package com.nuvio.app.features.sports

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import kotlin.test.Test

class SportsDesktopScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun thePageShowsTheDayAndTheCategories() {
        compose.setContent { NuvioTheme { SportsDesktopScreen(onBack = {}, onWatch = {}) } }
        listOf("Sports", "Yesterday", "Today", "Tomorrow", "Show and hide").forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    fun theDayStandsBySportAndInItRunningGamesFirst() {
        fun game(id: String, league: String, state: String) =
            SportsEvent(id, leagueId = league, leagueName = "L $league", sport = "Soccer", title = id, homeTeam = "A$id", awayTeam = "B$id", state = state)
        val blocks = sportBlocks(listOf(
            game("nba", "4387", "in").copy(sport = "Basketball"), game("1", "x", "post"), game("2", "x", "in"), game("3", "4328", "in"),
            game("cl", "4480", "pre"), game("4", "4331", "pre"),
        ))
        kotlin.test.assertEquals(listOf(SportsTab.FOOTBALL, SportsTab.EUROPE, SportsTab.NBA), blocks.map { it.tab })
        kotlin.test.assertEquals(listOf("Bundesliga", "Premier League", "L x"), blocks[0].leagues.map { it.first })
        kotlin.test.assertEquals(listOf("2", "1"), blocks[0].leagues.last().second.map { it.id })
    }

    @Test
    fun onlyTheKnownLeaguesInYourOrder() {
        val on = SportsLeagueChoice.leagues(emptySet()).map { it.shortName }
        kotlin.test.assertEquals(setOf("Bundesliga", "Premier League", "La Liga", "Serie A", "Ligue 1", "Champions League", "Europa League", "Conference League", "NFL", "NBA"), on.toSet())
        val changes = SportsLeagueChoice.set("4380", true, SportsLeagueChoice.set("4334", false, emptySet()))
        kotlin.test.assertTrue(SportsLeagueChoice.shown("4380", changes))
        kotlin.test.assertFalse(SportsLeagueChoice.shown("4334", changes))
        kotlin.test.assertEquals("La Liga", SportsPick.of(emptyList(), SportsTab.FOOTBALL.key, null, changes, listOf("4335")).leagues.first().shortName)
    }

    @Test
    fun aConferenceIsAnEventWithItsChannel() {
        val kickOff = 1_800_000_000_000L
        fun game(id: String) = SportsEvent(id, leagueId = "4331", sport = "Soccer", title = id, timestamp = java.time.Instant.ofEpochMilli(kickOff).toString())
        fun program(title: String) = com.nuvio.app.features.iptv.EpgProgram(kickOff - 15 * 60_000, kickOff + 120 * 60_000, title)
        val guide = mapOf("a" to listOf(program("Live Fußball: Bundesliga, Konferenz")), "b" to listOf(program("Handball-Bundesliga Konferenz")), "c" to listOf(program("Klima-Konferenz")))
        val found = SportsConference.events(listOf(game("1"), game("2")), guide, now = kickOff)
        kotlin.test.assertEquals(listOf("Bundesliga-Konferenz"), found.map { it.leagueName })
        kotlin.test.assertTrue(SportsPick.of(listOf(game("1")) + found, SportsTab.FOOTBALL.key, "4331", emptySet(), emptyList()).games.size == 2)
        kotlin.test.assertTrue(SportsConference.events(listOf(game("1")), guide, now = kickOff).isEmpty())
    }
}
