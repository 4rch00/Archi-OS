package com.nuvio.app.features.sports

import com.nuvio.app.features.iptv.EpgProgram
import com.nuvio.app.features.iptv.LiveChannel
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SportsChannelMatcherTest {
    private fun channel(name: String, group: String = "Sports", number: Int = 1) = LiveChannel(
        key = name,
        sourceId = "test",
        sourceName = "Test playlist",
        name = name,
        tvgId = null,
        tvgName = null,
        logo = null,
        group = group,
        number = number,
        url = "http://example.com/$number.m3u8",
        headers = emptyMap(),
        catchup = null,
        drm = null,
    )

    @Test
    fun matchesTeamNamesAndLeagueNetworks() {
        val event = SportsEvent(
            id = "nba-1",
            leagueName = "NBA",
            sport = "Basketball",
            title = "Los Angeles Lakers vs Golden State Warriors",
            homeTeam = "Los Angeles Lakers",
            awayTeam = "Golden State Warriors",
            timestamp = Instant.now().toString(),
            state = "in",
        )
        val channels = listOf(
            channel("Sky Sports Main Event", number = 1),
            channel("NBA TV", number = 2),
            channel("Lakers TV", number = 3),
            channel("ESPN", number = 4),
        )

        val matched = matchSportsChannels(event, channels)
        assertEquals(listOf("Lakers TV", "NBA TV"), matched.map { it.name })
    }

    @Test
    fun matchesAPremierLeagueNetwork() {
        val event = SportsEvent(
            id = "epl-1",
            leagueName = "English Premier League",
            sport = "Soccer",
            title = "Arsenal vs Chelsea",
            homeTeam = "Arsenal",
            awayTeam = "Chelsea",
            timestamp = Instant.now().toString(),
            state = "pre",
        )
        val channels = listOf(
            channel("Sky Sports Premier League", number = 1),
            channel("Sky Sports Football", number = 2),
            channel("TNT Sports 1", number = 3),
            channel("Cartoon Network", number = 4),
        )

        val matched = matchSportsChannels(event, channels)
        assertTrue(matched.any { it.name == "Sky Sports Premier League" })
        assertTrue(matched.none { it.name == "Cartoon Network" })
    }

    @Test
    fun genericWordsDoNotMatchClubChannels() {
        val event = SportsEvent(
            id = "swe-1",
            leagueName = "Sweden Damallsvenskan",
            sport = "Soccer",
            title = "Eskilstuna United Women vs Djurgården Women",
            homeTeam = "Eskilstuna United Women",
            awayTeam = "Djurgården Women",
            timestamp = Instant.now().toString(),
        )
        val channels = listOf(
            channel("24/7: Take Us Home Leeds United", number = 1),
            channel("24/7: United States of AI", number = 2),
            channel("A-LEAGUE: ADELAIDE UNITED", number = 3),
            channel("Djurgården TV", number = 4),
        )

        val matched = matchSportsChannels(event, channels)
        assertEquals(listOf("Djurgården TV"), matched.map { it.name })
    }

    @Test
    fun epgProgrammeLinksTheChannelToTheGame() {
        val now = System.currentTimeMillis()
        val event = SportsEvent(
            id = "nba-epg",
            leagueName = "NBA",
            sport = "Basketball",
            title = "Los Angeles Lakers vs Golden State Warriors",
            homeTeam = "Los Angeles Lakers",
            awayTeam = "Golden State Warriors",
            timestamp = Instant.ofEpochMilli(now - 30 * 60_000).toString(),
            state = "in",
        )
        val channels = listOf(
            channel("Sports 1", number = 1),
            channel("Sports 2", number = 2),
        )
        val programs = mapOf(
            "Sports 2" to listOf(
                EpgProgram(
                    startMs = now - 60 * 60_000,
                    stopMs = now + 60 * 60_000,
                    title = "NBA Basketball: Los Angeles Lakers at Golden State Warriors",
                ),
            ),
        )

        val matched = matchSportsChannels(event, channels, programs, now)
        assertEquals(listOf("Sports 2"), matched.map { it.name })

        val upcoming = event.copy(
            id = "nba-epg-future",
            timestamp = Instant.ofEpochMilli(now + 2 * 60 * 60_000).toString(),
            state = "pre",
        )
        assertTrue(
            matchSportsChannels(upcoming, channels, programs, now).isEmpty(),
            "an upcoming game matched the EPG programme that is on now",
        )
    }

    @Test
    fun channelsThatHaveNothingToDoWithTheGameStayOut() {
        val now = System.currentTimeMillis()
        val event = SportsEvent(
            id = "de-1", leagueName = "German DFB Pokal", sport = "Soccer", title = "Union Berlin vs Paris Saint-Germain",
            homeTeam = "Union Berlin", awayTeam = "Paris Saint-Germain", timestamp = Instant.ofEpochMilli(now - 30 * 60_000).toString(), state = "in",
        )
        val channels = listOf(
            channel("TV Berlin", "DE | REGIONAL", 1), channel("Paris Premiere", "FR | CINEMA", 2), channel("RTL", "GERMANY", 3), channel("Film Kanal", "DE | KINO", 4),
            channel("Sky Sport 1", "DE | SPORT", 5), channel("Sky Sport 2", "DE | SPORT", 6), channel("ARD", "DE | ALLGEMEIN", 7),
        )
        fun show(title: String, text: String = "") = listOf(EpgProgram(now - 60 * 60_000, now + 60 * 60_000, title, text))
        val programs = mapOf(
            "RTL" to show("Punkt 12", "Ein Paar zieht von Berlin nach Paris"),
            "Film Kanal" to show("Midnight in Paris"),
            "Sky Sport 1" to show("DFB Pokal: Union Berlin - Paris Saint-Germain"),
            "Sky Sport 2" to show("DFB Pokal: Mainz - Freiburg"),
            "ARD" to show("DFB-Pokal live", "Union Berlin gegen Paris Saint-Germain"),
        )
        assertEquals(listOf("ARD", "Sky Sport 1"), matchSportsChannels(event, channels, programs, now, 10).map { it.name }.sorted())
    }

    @Test
    fun germanGroupsMakeGermanChannels() {
        listOf("DE | SPORT", "DE SPORT", "SPORT DE", "|DE| SPORT VIP", "Germany Sports", "[DE] Sky", "DE-SPORT", "VIP DE HD").forEach { group ->
            assertEquals(SportsLanguage.GERMAN, SportsLanguage.of(channel("Sky Sport 1 HD", group)), group)
        }
        assertEquals(SportsLanguage.ENGLISH, SportsLanguage.of(channel("Sky Sports 1", "UK | SPORT")))
        assertEquals(SportsLanguage.ENGLISH, SportsLanguage.of(channel("UK: Sky Sports 1", "DE | SPORT")))
    }

    @Test
    fun emptyPlaylistMatchesNothing() {
        val event = SportsEvent(id = "x", title = "A vs B", homeTeam = "A", awayTeam = "B")
        assertTrue(matchSportsChannels(event, emptyList()).isEmpty())
    }

    @Test
    fun manualGameChannelWinsAndBlockedSuggestionsAreRemoved() {
        val eventId = "test-${System.nanoTime()}"
        val picked = channel("My chosen sports feed", number = 8)
        val wrong = channel("NBA TV", number = 1)
        val channels = listOf(wrong, picked)
        val event = SportsEvent(
            id = eventId,
            title = "Lakers vs Warriors",
            leagueName = "NBA",
            sport = "Basketball",
            homeTeam = "Los Angeles Lakers",
            awayTeam = "Golden State Warriors",
            state = "pre",
        )

        try {
            SportsSettings.pickChannel(eventId, picked.key)
            SportsSettings.blockChannel(eventId, wrong.key)

            val results = matchSportsChannels(event, channels)
            assertEquals(picked.key, results.firstOrNull()?.key)
            assertTrue(results.none { it.key == wrong.key })
        } finally {
            SportsSettings.pickChannel(eventId, null)
            SportsSettings.unblockChannel(eventId, wrong.key)
        }
    }

    @Test
    fun gamesWithoutAStateGoLiveFromTheStartTime() {
        val live = SportsEvent(
            id = "live",
            title = "A vs B",
            sport = "Basketball",
            timestamp = Instant.now().minusSeconds(30 * 60).toString(),
        )
        val future = SportsEvent(
            id = "future",
            title = "A vs B",
            sport = "Basketball",
            timestamp = Instant.now().plusSeconds(60 * 60).toString(),
        )
        val finished = live.copy(id = "done", state = "post")

        assertTrue(live.isLive)
        assertFalse(future.isLive)
        assertFalse(finished.isLive)
    }

    @Test
    fun aGermanGuideFindsTeamsListedInEnglish() {
        val now = System.currentTimeMillis()
        val event = SportsEvent(
            id = "koeln", leagueName = "German Bundesliga", sport = "Soccer", title = "FC Cologne vs Mainz", homeTeam = "FC Cologne", awayTeam = "Mainz",
            timestamp = Instant.ofEpochMilli(now - 30 * 60_000).toString(), state = "in",
        )
        fun on(title: String, about: String? = null) = listOf(EpgProgram(startMs = now - 60 * 60_000, stopMs = now + 60 * 60_000, title = title, description = about))
        val channels = listOf(channel("Sky Sport 1", "DE | SPORT", 1), channel("Sky Sport 2", "DE | SPORT", 2), channel("Heimat TV", "DE | DOKU", 3))
        val programs = mapOf(
            "Sky Sport 1" to on("Bundesliga: SC Freiburg - FC Augsburg"),
            "Sky Sport 2" to on("Bundesliga: 1. FC Köln - Mainz 05"),
            "Heimat TV" to on("Am Rhein", "Von Köln nach Mainz mit dem Schiff"),
        )
        assertEquals(listOf("Sky Sport 2"), matchSportsChannels(event, channels, programs, now).map { it.name })
    }

    @Test
    fun onlyTheSameGameTakesOverWhenAChannelHangs() {
        val game = SportsEvent(
            id = "cfb-1", leagueName = "NCAA Football", sport = "American Football", title = "Michigan vs Texas", homeTeam = "Michigan", awayTeam = "Texas",
            timestamp = Instant.now().toString(), state = "in",
        )
        val hanging = channel("US: Michigan vs Texas HD", "US | Events", 1)
        val channels = listOf(
            hanging, channel("US: Michigan vs Texas Basketball", "US | Events", 2), channel("US: NCAAM Michigan vs Texas", "US | Events", 3),
            channel("UK: Michigan v Texas", "UK | Events", 4), channel("US: Michigan vs Texas FHD", "US | Events", 5), channel("US: NCAA Football 7", "US | Events", 6),
            channel("DE: Sky Sport Bundesliga 1", "USA | Football", 7),
        )
        val finds = findSportsChannels(game, channels, limit = 400)
        assertEquals(listOf("US: Michigan vs Texas FHD", "UK: Michigan v Texas"), standInsFor(hanging, finds).map { it.name })
        assertTrue(finds.none { "Basketball" in it.channel.name || "NCAAM" in it.channel.name || "Bundesliga" in it.channel.name })
    }

    @Test
    fun aSportIsToldFromAnother() {
        assertTrue(isOtherSport("American Football", "Sky Sport Bundesliga 2"))
        assertTrue(isOtherSport("American Football", "College Basketball"))
        assertFalse(isOtherSport("American Football", "College Football 3"))
        assertFalse(isOtherSport("Soccer", "Sky Sport Bundesliga 2"))
        assertFalse(isOtherSport("Soccer", "Sky Sport News"))
        assertEquals(SportsLanguage.GERMAN, SportsLanguage.of(channel("Sky Sport Bundesliga 3", "USA Sports")))
        assertEquals(SportsLanguage.ENGLISH, SportsLanguage.of(channel("ESPN 2", "USA Sports")))
    }
}
