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
    fun liveGamesComeFirstAndBigLeaguesBeforeOthers() {
        fun game(id: String, league: String, state: String) =
            SportsEvent(id, leagueId = league, leagueName = "L $league", sport = "Soccer", title = id, homeTeam = "A$id", awayTeam = "B$id", state = state)
        val sections = gameSections(listOf(game("1", "x", "post"), game("2", "x", "in"), game("3", "4328", "in"), game("4", "4331", "pre")))
        kotlin.test.assertEquals(listOf(GameState.LIVE, GameState.NEXT, GameState.OVER), sections.map { it.first })
        kotlin.test.assertEquals(listOf("Premier League", "L x"), sections[0].second.map { it.first })
    }
}
