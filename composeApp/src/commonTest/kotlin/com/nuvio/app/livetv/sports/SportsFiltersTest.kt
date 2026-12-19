package com.nuvio.app.livetv.sports

import com.nuvio.app.livetv.model.LiveChannel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SportsFiltersTest {
    private fun team(id: String, leagueId: String = "nfl") = TeamInfo(
        leagueId = leagueId,
        id = id,
        name = "Team $id",
        fullName = "Team $id",
        abbr = id.uppercase(),
        location = null,
        color = null,
        altColor = null,
        logo = null,
    )

    private fun event(
        id: String,
        leagueId: String = "nfl",
        state: GameState = GameState.PRE,
        word: String? = null,
    ) = SportsEvent(
        id = id,
        leagueId = leagueId,
        startMs = 0L,
        hasTime = true,
        state = state,
        title = "Away at Home",
        subtitle = null,
        status = null,
        away = Side(team("away", leagueId), null, null, false, false),
        home = Side(team("home", leagueId), null, null, false, true),
        word = word,
    )

    private fun channelMatch() = ChannelMatch(
        channel = LiveChannel(
            key = "k",
            sourceId = "p",
            sourceName = "Provider",
            name = "ESPN",
            tvgId = null,
            tvgName = null,
            logo = null,
            groupId = "g",
            group = "Sports",
            number = 1,
            url = "https://stream.test/live",
        ),
        score = 62,
        how = "ESPN listed by ESPN",
        program = null,
        quality = "HD",
        catchup = false,
    )

    @Test
    fun offSettingShowsEveryGame() {
        val settings = SportsSettings(onlyOnMyChannels = false)
        assertTrue(settings.allowsOnMyChannels(event("e1"), SportsFollows(), matches = null))
    }

    @Test
    fun onSettingNeedsAMatchUnlessTeamNameEventLeagueOrFinished() {
        val settings = SportsSettings(onlyOnMyChannels = true)
        val plain = event("plain")
        val follows = SportsFollows(
            teams = listOf(FollowedTeam("nfl", "followed", "Team", "T", null, null)),
            leagues = setOf("nba"), // followed whole leagues alone do not make every game "mine"
            pins = listOf("mma/ufc"),
            words = listOf("Luke Littler"),
            reminders = listOf(SportsReminder("reminded", "Away at Home", 0L)),
        )

        assertFalse(settings.allowsOnMyChannels(plain, SportsFollows(), matches = null))
        assertTrue(settings.allowsOnMyChannels(plain, follows, matches = listOf(channelMatch())))
        assertTrue(settings.allowsOnMyChannels(event("finished", state = GameState.POST), SportsFollows(), null))
        assertTrue(
            settings.allowsOnMyChannels(
                event("team").copy(away = null, home = Side(team("followed"), null, null, false, true)),
                follows,
                matches = null,
            ),
        )
        assertTrue(settings.allowsOnMyChannels(event("event", leagueId = "mma/ufc"), follows, matches = null))
        assertTrue(settings.allowsOnMyChannels(event("word").copy(title = "Luke Littler vs Someone"), follows, null))
        assertTrue(settings.allowsOnMyChannels(event("reminded"), follows, matches = null))
        assertFalse(settings.allowsOnMyChannels(event("leagueOnly", leagueId = "nba"), follows, matches = null))
    }
}
