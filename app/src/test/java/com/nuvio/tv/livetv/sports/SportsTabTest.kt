package com.nuvio.tv.livetv.sports

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsTabTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val today = 1_700_000_000_000L
    private val now = today + 12 * hour

    private fun team(league: String, id: String) = TeamInfo(league, id, "Team $id", "Team $id", id, null, null, null, null)
    private fun game(id: String, league: String, at: Long, home: String = "h$id", away: String = "a$id") = SportsEvent(
        id, league, at, true, GameState.PRE, id, null, null,
        Side(team(league, away), null, null, false, false), Side(team(league, home), null, null, false, true),
    )

    private fun page(events: List<SportsEvent>, pick: String?, settings: SportsSettings = SportsSettings(), follows: SportsFollows = SportsFollows(), league: String? = null): SportsPageData {
        val repo = mockk<SportsRepository>()
        every { repo.dayStart(any()) } answers { today + firstArg<Int>() * day }
        every { repo.activeLeagues(any(), any()) } answers { SportsCatalog.ordered(settings).filter { SportsCatalog.shown(it, settings) } }
        return SportsPageLists.build(repo, SportsPageQuery(0, CHIP_ALL, pick, null, league), events, events, emptyMap(), follows, settings, false, now)
    }

    private val bundesliga = "soccer/ger.1"
    private val laLiga = "soccer/esp.1"

    @Test
    fun onlyTheWellKnownLeaguesShowUntilOthersAreSwitchedOn() {
        val s = SportsSettings()
        val shown = SportsCatalog.leagues.filter { SportsCatalog.shown(it, s) && !it.guideOnly }.map { it.id }.toSet()
        assertEquals(SportsTab.entries.flatMap { it.ids }.toSet(), shown)
        val austria = SportsCatalog.league("soccer/aut.1")!!
        assertFalse(SportsCatalog.shown(austria, s))
        assertTrue(SportsCatalog.shown(austria, SportsCatalog.toggleShown(austria, s)))
        val events = listOf(game("a", "soccer/aut.1", now + hour), game("b", bundesliga, now + hour))
        assertEquals(listOf("b"), page(events, null).sections.upcoming.map { it.id })
    }

    @Test
    fun theOwnOrderDecidesWhatComesFirst() {
        val events = listOf(game("early", bundesliga, now + hour), game("late", laLiga, now + 5 * hour))
        assertEquals(listOf("early", "late"), page(events, SportsTab.FOOTBALL.key).sections.upcoming.map { it.id })
        val mine = SportsSettings(topLeagues = listOf(laLiga))
        assertEquals(listOf(laLiga, bundesliga), SportsTab.FOOTBALL.order(mine).take(2))
        assertEquals(listOf("late", "early"), page(events, SportsTab.FOOTBALL.key, mine).sections.upcoming.map { it.id })
        assertEquals(mine.topLeagues, SportsSettings.fromJson(mine.toJson()).topLeagues)
    }

    @Test
    fun aTabWithoutGamesTodayStaysOnTodayAndNamesTheNextMatchDay() {
        val events = listOf(game("cl", "soccer/uefa.champions", now + 2 * day), game("bl", bundesliga, now + hour))
        val europe = page(events, SportsTab.EUROPE.key)
        assertEquals(2, europe.nextDay)
        assertTrue(europe.sections.upcoming.isEmpty())
        assertNull(page(events, SportsTab.FOOTBALL.key).nextDay)
    }

    @Test
    fun theDayStandsBySportNotByTime() {
        val events = listOf(game("nba", "basketball/nba", now), game("late", bundesliga, now + 5 * hour), game("cl", "soccer/uefa.champions", now + hour), game("early", bundesliga, now + hour))
        val blocks = sportBlocks(events, SportsSettings())
        assertEquals(listOf(SportsTab.FOOTBALL, SportsTab.EUROPE, SportsTab.NBA), blocks.map { it.tab })
        assertEquals(listOf("early", "late"), blocks.first().leagues.single().second.map { it.id })
    }

    @Test
    fun aConferenceNeedsGamesAndComesBeforeThem() {
        val conference = SportsConference.of("live bundesliga die konferenz 16 spieltag", "")!!
        assertEquals(setOf(bundesliga), conference.conferenceOf)
        assertEquals(setOf("soccer/ger.2"), SportsConference.of("2 bundesliga die konferenz", "")!!.conferenceOf)
        assertNull(SportsConference.of("pressekonferenz bundesliga", ""))
        assertNull(SportsConference.of("die konferenz", "ein film von frueher"))
        val show = SportsEvent("k", conference.id, now + 3 * hour, true, GameState.PRE, "Bundesliga: Die Konferenz", null, null, null, null, source = EventSource.GUIDE, endMs = now + 6 * hour)
        val at = now + 3 * hour + 30 * 60_000L
        val games = listOf(game("g1", bundesliga, at), game("g2", bundesliga, at))
        val both = page(games + show, SportsTab.FOOTBALL.key, league = bundesliga).sections.upcoming
        assertEquals("k", both.first().id)
        assertEquals("Bundesliga-Konferenz", both.first().title)
        assertEquals(listOf("g1"), page(games.take(1) + show, SportsTab.FOOTBALL.key).sections.upcoming.map { it.id })
    }

    @Test
    fun aClubHasAllItsGamesWhateverTheCompetition() {
        val real = FollowedTeam(laLiga, "86", "Real Madrid", "RMA", null, null)
        val follows = SportsFollows(teams = listOf(real))
        val events = listOf(
            game("league", laLiga, now + 3 * day, home = "86"), game("europe", "soccer/uefa.champions", now + day, away = "86"),
            game("others", laLiga, now + hour),
        )
        assertEquals(listOf("europe", "league"), page(events, SportsClubs.pick(real), follows = follows).sections.upcoming.map { it.id })
        assertNull(SportsClubs.of(SportsClubs.pick(real), SportsFollows()))
    }
}
