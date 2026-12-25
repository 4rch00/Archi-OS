package com.nuvio.tv.livetv.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatchScopeTest {
    private val now = 1_800_000_000_000L
    private val nfl = "football/nfl"
    private val nba = "basketball/nba"

    @Test fun `nothing followed and no Home row needs no games`() {
        assertEquals(emptySet<String>(), needed(listOf(event("a"), event("b", nba))))
    }

    @Test fun `followed teams and leagues, reminders, alerts and pinned games are needed`() {
        val events = listOf(event("team", home = "det"), event("league", nba), event("reminder"), event("alert"), event("pinned"), event("other"))
        val follows = SportsFollows(
            teams = listOf(FollowedTeam(nfl, "det", "Lions", "DET", null, null)), leagues = setOf(nba),
            reminders = listOf(SportsReminder("reminder", "", now)), alertGames = listOf(GameAlertPick("alert", nfl, now))
        )
        assertEquals(setOf("team", "league", "reminder", "alert", "pinned"), needed(events, follows, pinned = listOf("pinned")))
    }

    @Test fun `a Home row needs its own league's games that are on or soon`() {
        val events = listOf(event("on"), event("soon", start = now + 5 * HOUR), event("later", start = now + 9 * HOUR), event("nba", nba))
        assertEquals(setOf("on", "soon"), needed(events, rows = listOf("league:$nfl")))
        assertEquals(setOf("nba"), needed(events, rows = listOf("leagues:$nba,other")))
        assertEquals(setOf("on", "soon", "nba"), needed(events, rows = listOf("")))
    }

    @Test fun `finished games and hidden leagues are left out`() {
        val follows = SportsFollows(leagues = setOf(nfl, nba))
        val events = listOf(event("over", state = GameState.POST), event("hidden", nba), event("on"))
        assertEquals(setOf("on"), needed(events, follows, settings = SportsSettings(hiddenLeagues = setOf(nba))))
    }

    @Test fun `guide-only sports are read only when something needs them`() {
        val guideOnly = SportsCatalog.all.filter { it.guideOnly }
        assertFalse(SportsMatchScope.needsGuideListings(SportsFollows(leagues = setOf(nfl)), listOf("league:$nfl"), guideOnly))
        assertTrue(SportsMatchScope.needsGuideListings(SportsFollows(words = listOf("Luke Littler")), emptyList(), guideOnly))
        assertTrue(SportsMatchScope.needsGuideListings(SportsFollows(leagues = setOf(guideOnly.first().id)), emptyList(), guideOnly))
    }

    @Test fun `a partial search replaces only its own games`() {
        val before = mapOf("kept" to 1, "searched" to 2, "nothing now" to 3, "off the schedule" to 4)
        assertEquals(
            mapOf("kept" to 1, "searched" to 20),
            SportsMatchScope.merge(before, mapOf("searched" to 20), setOf("searched", "nothing now"), setOf("kept", "searched", "nothing now"))
        )
    }

    @Test fun `half-hours are split soonest first into a few parts with none lost`() {
        val starts = (0 until 56).associateWith { now + (55 - it) * HOUR / 2 }
        val parts = SportsMatchScope.batches(starts)
        assertTrue(parts.size in 2..SportsMatchScope.MAX_BATCHES)
        assertEquals(starts.keys.sortedBy { starts.getValue(it) }, parts.flatten())
        assertEquals(1, SportsMatchScope.batches(mapOf(0 to now, 1 to now + HOUR)).size)
        assertEquals(emptyList<List<Int>>(), SportsMatchScope.batches(emptyMap()))
    }

    private fun needed(
        events: List<SportsEvent>, follows: SportsFollows = SportsFollows(), pinned: List<String> = emptyList(),
        rows: List<String> = emptyList(), settings: SportsSettings = SportsSettings()
    ) = SportsMatchScope.neededGames(events, settings, follows, pinned, rows, now)

    private fun event(
        id: String, league: String = nfl, start: Long = now, state: GameState = GameState.PRE, home: String = "x"
    ) = SportsEvent(
        id = id, leagueId = league, startMs = start, hasTime = true, state = state, title = id, subtitle = null, status = null,
        away = null, home = Side(TeamInfo(league, home, home, home, home, null, null, null, null), null, null, false, true)
    )

    private companion object { const val HOUR = 3_600_000L }
}
