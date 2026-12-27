package com.nuvio.app.features.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.nuvio.app.core.ui.graphiteBackdrop
import com.nuvio.app.features.playlists.playlistsContent
import com.nuvio.app.features.sports.EventPageData
import com.nuvio.app.features.sports.EventPane
import com.nuvio.app.features.sports.PinnedTeam
import com.nuvio.app.features.sports.SportsEvent
import com.nuvio.app.features.sports.SportsPick
import com.nuvio.app.features.sports.SportsTab
import java.io.File
import java.nio.file.Files
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat

/**
 * Draws the Live TV pages with made-up channels, so a change can be looked at without installing the
 * app. The pictures end up in composeApp/build/previews.
 */
@OptIn(ExperimentalComposeUiApi::class)
class LiveTvPreviewTest {
    @BeforeTest
    fun setUp() {
        System.setProperty("nuvio.iptv.storageDir", Files.createTempDirectory("live-preview").toString())
    }

    private val now = System.currentTimeMillis()
    private val names = listOf(
        "Channel One HD", "Nature World", "City News 24", "Movie House", "Sport Live 1 HD", "Sport Live 2 HD",
        "Kids Corner", "Music Box", "History Today", "Travel & Food", "Late Night Cinema with a rather long name", "Science Hour",
    )
    private val channels = names.mapIndexed { i, name ->
        LiveChannel(
            "pl1:$i", "pl1", "My list", name, "id$i", name, null, if (i in 4..5) "Sports" else "German", i + 1,
            "http://example.invalid/$i", emptyMap(), null, null,
        )
    }
    private val programs = channels.take(10).associate {
        it.key to listOf(
            EpgProgram(now - 1_500_000, now + 1_200_000, if (it.group == "Sports") "Football: Red Town vs Blue City" else "The evening programme"),
            EpgProgram(now + 1_200_000, now + 4_800_000, "What comes next"),
        )
    }
    /** The same game on several channels of two sources, named the way playlists do. */
    private val gameChannels = channels + listOf(
        "UK| RED TOWN TV HEVC", "UK| RED TOWN TV SD", "(FHD) : RED TOWN 2", "(HD) : RED TOWN NEWS HQ", "RED TOWN PLUS 4K", "DE| RED TOWN SPORT 1 HD",
    ).mapIndexed { i, name ->
        channels[0].copy(key = "pl2:$i", sourceId = "pl2", sourceName = "Portal", name = name, group = "UK| SPORTS", number = i + 1)
    }
    private val rail = listOf(
        PlaylistRailItem.BuiltIn("Favorites", 6), PlaylistRailItem.BuiltIn("Recent", 4), PlaylistRailItem.BuiltIn("All", 12),
        PlaylistRailItem.Playlist("pl1", "My list", 12, false),
        PlaylistRailItem.Category("pl1", "German", 10), PlaylistRailItem.Category("pl1", "Sports", 2),
        PlaylistRailItem.Playlist("pl2", "Portal", 840, false),
        PlaylistRailItem.Category("pl2", "News", 40), PlaylistRailItem.Category("pl2", "Movies", 800),
        PlaylistRailItem.Playlist("ad", "Add-on list", 25, false), PlaylistRailItem.Category("ad", "Mixed", 25),
    )

    // Everything of the scene runs in this one event loop, as it does on the app's window thread.
    private fun draw(name: String, width: Int = 1600, height: Int = 900, content: @Composable () -> Unit) = runBlocking {
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = coroutineContext + Job(coroutineContext.job)) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().graphiteBackdrop()) { content() }
                }
            }
        }
        try {
            // Some frames, so effects and animations are done.
            repeat(30) {
                scene.render(it * 50_000_000L)
                delay(40)
                Snapshot.sendApplyNotifications()
            }
            val picture = scene.render(2_000_000_000L).encodeToData(EncodedImageFormat.JPEG, 82)!!.bytes
            val file = File("build/previews/$name.jpg")
            file.parentFile.mkdirs()
            file.writeBytes(picture)
            assertTrue(picture.size > 5_000)
        } finally {
            scene.close()
            coroutineContext.cancelChildren()
        }
    }

    private val demoSources = listOf(
        IptvSource("pl1", "My list", "https://lists.example/my.m3u"),
        IptvSource("pl2", "Portal", "http://portal.example/c/", kind = "stalker", username = "00:1A:79:00:00:01"),
        IptvSource("ad", "Sports Streams · Live Now", "https://sports.example/a/manifest.json", kind = "addon"),
    ) + listOf("Champions League", "German Bundesliga", "Europa League", "La Liga", "Conference League").mapIndexed { i, name ->
        IptvSource("ad$i", "Sports Streams · $name", "https://sports.example/a/manifest.json", kind = "addon", enabled = i != 3)
    } + (1..6).map { IptvSource("x$it", "Add-on $it · TV", "https://addon$it.example/manifest.json", kind = "addon") }

    @Test
    fun sourcesDialog() = draw("sources") {
        IptvSourcesDialog(demoSources, {}, {}, {}, { _, _ -> }, {}, {}, {}, initiallyOpen = setOf(IptvSourceFolders.of(demoSources).first().key))
    }

    private fun live(name: String, group: String, settings: IptvSettings = IptvSettings(), search: String = "", height: Int = 900) =
        draw(name, height = height) {
            IptvLiveTab(
                channels = channels, programs = programs, railItems = rail, selectedGroup = group,
                selectedChannel = channels[4], selectedMovie = null, onDemand = false,
                currentProgram = programs.getValue("pl1:4")[0], nextProgram = programs.getValue("pl1:4")[1],
                now = now, favorites = setOf("pl1:0", "pl1:4"), timeFormat = { "20:15" }, settings = settings,
                sourceKinds = mapOf("pl1" to "m3u", "pl2" to "stalker", "ad" to "addon"), loading = false, search = search,
                recording = false, recordedSeconds = 0, recordingError = null, recordingIsHls = false, playbackError = null,
                onClearSearch = {}, onSettings = {}, onAddSource = {}, onAddonChannels = {}, onSelectChannel = {},
                onPlayChannel = {}, onToggleFavorite = {}, onEditFavorites = {}, onSelectGroup = {}, onRenameGroup = { _, _ -> },
                onMoveGroup = { _, _ -> }, onManageSources = {}, onStopRecording = {}, onStartRecording = {}, onRecordOnce = {},
                onRecordSeries = {}, onScheduleProgram = { _, _ -> }, onWatchFromStart = {}, onReplay = { _, _ -> }, livePlaying = true,
                onStopPlaying = {}, folders = IptvSourceFolders.of(demoSources),
            ) { modifier -> Box(modifier.background(Color(0xFF1D3A4A))) }
        }

    @Test fun channelList() = live("live-channels", "Favorites")
    @Test fun channelListLarge() = live("live-channels-large", "Favorites", IptvSettings(channelListSize = "large"))
    @Test fun startPage() = live("live-start", "All")
    @Test fun withInfoAndGuide() = live("live-info-guide", "Favorites", IptvSettings(showLiveInfo = true, showLiveGuide = true, channelListSize = "small"))

    @Test fun guide() = draw("live-guide") {
        IptvGuidePane(
            modifier = Modifier.fillMaxSize(), channels = gameChannels, programs = programs, title = "Favoriten", onBack = {}, browser = {},
            selectedChannel = null, favorites = setOf("pl1:0", "pl1:4"), now = now, settings = IptvSettings(), timeFormat = { "20:15" },
            onSelect = {}, onReplay = { _, _ -> }, onWatch = {}, onToggleFavorite = {}, recording = false, onRecord = {},
        )
    }

    @Test fun guideWithoutProgrammes() = draw("live-guideWithoutProgrammes") {
        IptvGuidePane(
            modifier = Modifier.fillMaxSize(), channels = gameChannels, programs = emptyMap(), title = "Favoriten", onBack = {}, browser = {},
            selectedChannel = null, favorites = setOf("pl1:0", "pl1:4"), now = now, settings = IptvSettings(), timeFormat = { "20:15" },
            onSelect = {}, onReplay = { _, _ -> }, onWatch = {}, onToggleFavorite = {}, recording = false, onRecord = {},
        )
    }

    @Test
    fun aGuideThatOnlyRepeatsTheNameIsNone() {
        val echo = channels.take(2).associate { it.key to listOf(EpgProgram(now - 1, now + 1, it.name)) }
        assertTrue(withoutEmptyListings(echo, channels).isEmpty())
        assertTrue(withoutEmptyListings(programs, channels) == programs)
    }

    @Test fun clocks() = draw("clocks", 820, 360) { com.nuvio.app.core.ui.ClockOverview() }

    @Test
    fun gamesHome() = com.nuvio.app.features.games.GameLogo.entries.forEach { it.load() }.let { draw("games-home") { com.nuvio.app.features.games.GamesHome({}, {}, {}) } }

    private fun quiz(name: String, view: com.nuvio.app.features.games.QuizView) = draw(name) {
        com.nuvio.app.features.games.QuizStage(view, 10, "http://192.168.0.20:8787/k7m2p", true, {}, true, {}, {}, {}, {}, {}, {}, {}, {}, {}, said = "Ben, die Frage war leicht. Du offenbar auch.")
    }

    /** The same on a phone held upright, where its owner plays along. */
    private fun quizTall(name: String, view: com.nuvio.app.features.games.QuizView) = draw(name, 640, 1380) {
        CompositionLocalProvider(com.nuvio.app.features.games.LocalTallStage provides true) {
            com.nuvio.app.features.games.QuizStage(
                view, 10, "http://192.168.0.20:8787/k7m2p", true, {}, true, {}, {}, {}, {}, {}, {}, {}, {}, {},
                said = "Mia hat geantwortet. Leider.",
                self = view.players.firstOrNull { view.phase != com.nuvio.app.features.games.QuizPhase.LOBBY },
            )
        }
    }

    @Test
    fun quizPages() {
        val people = listOf("Anna", "Ben", "Mia", "Lukas").mapIndexed { i, n ->
            com.nuvio.app.features.games.QuizPlayer("$i", n, i % 2, 3200 - i * 450, if (i < 2) 800 - i * 90 else 0, i % 3, 4 - i / 2, 2 - i % 2, com.nuvio.app.features.games.QuizGame.AVATARS[i])
        }
        val lobby = com.nuvio.app.features.games.QuizView(players = people, leader = "0", settings = com.nuvio.app.features.games.QuizSettings(teams = true))
        quiz("quiz-lobby", lobby)
        quizTall("phone-quiz-lobby", lobby)
        val asked = com.nuvio.app.features.games.QuizView(
            com.nuvio.app.features.games.QuizPhase.QUESTION, players = people, round = 3, question = "Welcher See teilt sich auf Österreich und Ungarn auf?",
            category = "Österreich", choices = listOf("Attersee", "Neusiedler See", "Bodensee", "Wörthersee"), endsAt = System.currentTimeMillis() + 15_000,
        )
        quiz("quiz-ready", asked.copy(phase = com.nuvio.app.features.games.QuizPhase.READY, double = true))
        quiz("quiz-question", asked)
        quiz("quiz-pause", asked.copy(pausedAt = 1L, players = people.map { if (it.name == "Mia") it.copy(away = true) else it }))
        quizTall("phone-quiz-question", asked)
        quiz("quiz-reveal", asked.copy(phase = com.nuvio.app.features.games.QuizPhase.REVEAL, rightChoice = 1))
        quizTall("phone-quiz-reveal", asked.copy(phase = com.nuvio.app.features.games.QuizPhase.REVEAL, rightChoice = 1))
        val hot = com.nuvio.app.features.games.HotBomb(com.nuvio.app.features.games.HotStage.RUN, holder = "1", task = com.nuvio.app.features.games.HotTask("7 + 8 = ?", listOf("14", "15", "17"), 1))
        val bomb = asked.copy(phase = com.nuvio.app.features.games.QuizPhase.BOMB, hot = hot)
        quiz("quiz-bomb", bomb)
        quizTall("phone-quiz-bomb", bomb.copy(hot = hot.copy(holder = "0")))
        quiz("quiz-boom", bomb.copy(hot = hot.copy(stage = com.nuvio.app.features.games.HotStage.BOOM, lost = 1000)))
        val castle = com.nuvio.app.features.games.Castle(
            com.nuvio.app.features.games.CastleStage.CHOOSE, room = 3, unit = 250, inside = setOf("0", "1", "3"), loot = mapOf("0" to 1500, "1" to 1500, "3" to 1500), choice = mapOf("1" to true),
            found = listOf(com.nuvio.app.features.games.CastleFind.TREASURE, com.nuvio.app.features.games.CastleFind.TREASURE, com.nuvio.app.features.games.CastleFind.MOON), left = setOf("2"),
        )
        val finale = asked.copy(phase = com.nuvio.app.features.games.QuizPhase.FINALE, castle = castle)
        quiz("quiz-castle", finale)
        quizTall("phone-quiz-castle", finale)
        quiz("quiz-castle-awake", finale.copy(castle = castle.copy(stage = com.nuvio.app.features.games.CastleStage.SHOW, room = 4, inside = emptySet(), found = castle.found + com.nuvio.app.features.games.CastleFind.ALUCARD, text = "Alucard ist wach! Die Beute ist weg, und jeder hier drin verliert noch ein Fünftel seiner Punkte.")))
        val random = kotlin.random.Random(2)
        fun task(form: com.nuvio.app.features.games.QuizForm) = com.nuvio.app.features.games.QuizTasks.next(form, emptySet(), HashSet(), random)!!.let { asked.copy(task = it, question = it.text, category = it.category, choices = emptyList(), rightChoice = null) }
        val match = task(com.nuvio.app.features.games.QuizForm.MATCH)
        quiz("quiz-task-ready", match.copy(phase = com.nuvio.app.features.games.QuizPhase.READY))
        quiz("quiz-match", match)
        quizTall("phone-quiz-match", match)
        quiz("quiz-match-solved", match.copy(phase = com.nuvio.app.features.games.QuizPhase.REVEAL))
        quiz("quiz-sort", task(com.nuvio.app.features.games.QuizForm.SORT))
        quiz("quiz-pick", task(com.nuvio.app.features.games.QuizForm.PICK))
        quiz("quiz-pick-solved", task(com.nuvio.app.features.games.QuizForm.PICK).copy(phase = com.nuvio.app.features.games.QuizPhase.REVEAL))
        val theft = asked.copy(phase = com.nuvio.app.features.games.QuizPhase.STEAL, theft = com.nuvio.app.features.games.Theft("1"))
        quiz("quiz-steal", theft)
        quiz("quiz-stolen", theft.copy(theft = com.nuvio.app.features.games.Theft("1", "0", 800)))
        fun show(kind: com.nuvio.app.features.games.FinaleKind, stage: com.nuvio.app.features.games.ShowStage) = asked.copy(
            phase = com.nuvio.app.features.games.QuizPhase.FINALE, castle = null, finale = kind,
            showdown = com.nuvio.app.features.games.Showdown(
                kind, stage, step = 2, unit = 250, options = if (kind == com.nuvio.app.features.games.FinaleKind.HIDE) com.nuvio.app.features.games.ShowdownRules.ROOMS else listOf("10 %", "25 %", "50 %", "Alles!"),
                category = "Geografie", question = "Was ist die Hauptstadt von Australien?", answers = listOf("Sydney", "Canberra", "Perth", "Melbourne"), right = 1,
                lives = mapOf("0" to 3, "1" to 1, "2" to 0, "3" to 2), picks = mapOf("1" to 2), found = if (stage == com.nuvio.app.features.games.ShowStage.SHOW) 2 else -1, sign = "🦇", prey = true,
                marks = if (stage == com.nuvio.app.features.games.ShowStage.SHOW) mapOf("0" to 250, "1" to -600, "3" to 250) else emptyMap(), text = "Küche: Ben erwischt!",
            ),
        )
        quiz("quiz-hide", show(com.nuvio.app.features.games.FinaleKind.HIDE, com.nuvio.app.features.games.ShowStage.PLAY))
        quiz("quiz-hide-found", show(com.nuvio.app.features.games.FinaleKind.HIDE, com.nuvio.app.features.games.ShowStage.SHOW))
        quizTall("phone-quiz-hide", show(com.nuvio.app.features.games.FinaleKind.HIDE, com.nuvio.app.features.games.ShowStage.PLAY))
        quiz("quiz-bats", show(com.nuvio.app.features.games.FinaleKind.BATS, com.nuvio.app.features.games.ShowStage.PLAY))
        quiz("quiz-bet", show(com.nuvio.app.features.games.FinaleKind.BET, com.nuvio.app.features.games.ShowStage.BET))
        quiz("quiz-bet-question", show(com.nuvio.app.features.games.FinaleKind.BET, com.nuvio.app.features.games.ShowStage.PLAY))
        quiz("quiz-finale-rules", show(com.nuvio.app.features.games.FinaleKind.BET, com.nuvio.app.features.games.ShowStage.INTRO))
        quiz("quiz-race", asked.copy(phase = com.nuvio.app.features.games.QuizPhase.SPRINT, sprint = com.nuvio.app.features.games.Sprint(com.nuvio.app.features.games.QuizClaims.next(20, emptySet(), random), com.nuvio.app.features.games.SprintStage.RUN, mapOf("0" to List(7) { true }, "1" to List(4) { it != 1 }, "3" to listOf(true)))))
        val odd = com.nuvio.app.features.games.QuizOddOnes.next(random)
        quiz("quiz-odd", asked.copy(special = com.nuvio.app.features.games.QuizSpecial.ODD, question = "Welches Bild ist anders?", category = "Finde den Fehler", choices = odd.first))
        quiz("quiz-fog", asked.copy(special = com.nuvio.app.features.games.QuizSpecial.FOG))
        quiz("quiz-higher", show(com.nuvio.app.features.games.FinaleKind.HIGHER, com.nuvio.app.features.games.ShowStage.PLAY).let { it.copy(phase = com.nuvio.app.features.games.QuizPhase.SIDE, showdown = it.showdown!!.copy(category = "Wie hoch ist der Berg?", options = listOf("⬆️ höher", "⬇️ niedriger"), answers = listOf("Großglockner", "3.798 m", "Mont Blanc"))) })
        quiz("quiz-boxes", show(com.nuvio.app.features.games.FinaleKind.BOXES, com.nuvio.app.features.games.ShowStage.SHOW).let { it.copy(phase = com.nuvio.app.features.games.QuizPhase.SIDE, showdown = it.showdown!!.copy(inside = com.nuvio.app.features.games.BoxFind.entries, picks = mapOf("0" to 0, "1" to 4, "2" to 4, "3" to 2), text = "Alle Kisten sind offen!")) })
        quiz("quiz-end", asked.copy(phase = com.nuvio.app.features.games.QuizPhase.END))
        quizTall("phone-quiz-end", asked.copy(phase = com.nuvio.app.features.games.QuizPhase.END))
    }

    /** Every small game in the middle of it, on the big screen and on a phone held upright. */
    @Test
    fun partyPages() = com.nuvio.app.features.games.PartyKinds.all.forEach { kind ->
        val views = com.nuvio.app.features.games.PartyDemo.views(kind)
        views.forEachIndexed { i, view ->
            draw("party-${kind.key}-${i + 1}") {
                if (view.phase == com.nuvio.app.features.games.PartyPhase.END) com.nuvio.app.features.games.PartyResult(view, {}, {}, {}) else com.nuvio.app.features.games.PartyStage(view, {}, {})
            }
        }
        draw("phone-party-${kind.key}", 640, 1380) {
            CompositionLocalProvider(com.nuvio.app.features.games.LocalTallStage provides true) { com.nuvio.app.features.games.PartyStage(views.first(), {}, {}) }
        }
    }

    @Test
    fun menuDialog() = draw("menu") {
        com.nuvio.app.DesktopMenuDialog(com.nuvio.app.DesktopMenu.read("SPORTS,LIVE_TV,-YOUTUBE,MUSIC"), {}, {})
    }

    @Test
    fun plugins() = draw("plugins", 1100, 420) {
        androidx.compose.foundation.layout.Column {
            com.nuvio.app.features.settings.SettingsGroup(isTablet = true) {
                listOf("First Source" to true, "Second Source" to true, "Third Source with a rather long name" to false).forEachIndexed { index, (name, on) ->
                    if (index > 0) com.nuvio.app.features.settings.SettingsGroupDivider(isTablet = true)
                    com.nuvio.app.features.plugins.PluginRow(
                        com.nuvio.app.features.plugins.PluginScraper(name, "https://example.com/manifest.json", name, "", "1.1.0", "a.js", listOf("movie", "tv"), on, true, hasSettings = index == 1, code = ""),
                        testing = false, results = null, onTest = {}, onSettings = {},
                    )
                }
            }
        }
    }

    @Test
    fun favoritesEditor() = draw("favorites-editor") {
        IptvFavoritesDialog(channels, listOf("German", "Sports"), emptyMap(), channels.take(6), {}, {})
    }

    @Test
    fun gamePage() = draw("sports-game") {
        listOf(IptvStreamCheck.Level.GOOD to 1080, IptvStreamCheck.Level.FAIR to null, IptvStreamCheck.Level.DEAD to null, IptvStreamCheck.Level.GOOD to null)
            .forEachIndexed { i, (level, height) -> IptvStreamCheck.results["pl2:${listOf(5, 0, 1, 2)[i]}"] = IptvStreamCheck.Health(level, 500, height, now) }
        EventPane(
            data = EventPageData(
                SportsEvent(
                    "e1", leagueName = "Test League", title = "Red Town vs Blue City", homeTeam = "Red Town", awayTeam = "Blue City",
                    homeColor = "B3202A", awayColor = "1F4FA8", homeScore = 2, awayScore = 1, status = "63'", state = "in", venue = "Test Park",
                ),
            ),
            loading = false, hideScores = false, channels = gameChannels, programs = programs, channelsLoading = false, onPlayChannel = {},
            inlineChannel = channels[4], hideVideo = false, reminder = null, recordingRequest = null, isRecording = false,
            recordingMessage = null, remindersAutoSwitch = false, onToggleReminder = {}, onToggleAutoSwitch = { _, _ -> },
            onFixChannel = {}, onRecord = {}, onCancelRecord = {}, onPlayGame = {}, onBack = {}, onOpenTeam = {},
        ) { _, modifier -> Box(modifier.background(Color(0xFF1D3A4A))) }
    }

    @Test
    fun gamesOfTheDay() {
        fun game(id: String, sport: String, league: String, home: String, away: String, state: String, status: String? = null, a: Int? = null, b: Int? = null, minutes: Long = 60) =
            SportsEvent(id, leagueId = league, leagueName = league, sport = sport, title = "$home v $away", homeTeam = home, awayTeam = away, homeScore = a, awayScore = b,
                status = status, state = state, timestamp = java.time.Instant.ofEpochMilli(now + minutes * 60_000).toString())
        val games = listOf(
            game("1", "Soccer", "4328", "Red Town", "Blue City", "in", "63'", 2, 1), game("2", "Soccer", "4328", "Harbour FC", "Old Mill", "in", "HT", 0, 0),
            game("3", "Basketball", "4387", "River Hawks", "Night Owls", "in", "Q3 4:12", 71, 68),
            game("4", "Soccer", "4331", "Green Valley", "Stone Bridge", "pre"), game("5", "Soccer", "4331", "North End", "Lakeside", "pre", minutes = 120),
            game("6", "Soccer", "4331", "West Park", "East Gate", "pre", minutes = 180), game("7", "Ice Hockey", "nhl", "Polar Kings", "Ice Wolves", "pre", minutes = 200),
            game("8", "Soccer", "4328", "Hilltop", "Seaside", "post", null, 3, 0, -200), game("9", "Soccer", "4328", "Kingsway", "Brookfield", "post", null, 1, 1, -200),
        )
        draw("sports-games") {
            com.nuvio.app.features.sports.GamesPane(
                day = 0, onDay = {}, pick = null, onPick = {}, clubs = listOf(PinnedTeam("espn/soccer/esp.1/86", "Green Valley")), onAddClub = {},
                others = emptyList(), picked = SportsPick.of(games, null, null, emptySet(), emptyList()), league = null, onLeague = {}, top = emptyList(), onOrder = {},
                nextDay = null, loading = false, hideScores = false, onOpen = {}, onCategories = {}, onSettings = {},
            )
        }
        draw("sports-rest") {
            com.nuvio.app.features.sports.GamesPane(
                day = 0, onDay = {}, pick = SportsTab.FOOTBALL.key, onPick = {}, clubs = listOf(PinnedTeam("espn/soccer/esp.1/86", "Green Valley")), onAddClub = {},
                others = emptyList(), picked = SportsPick.of(emptyList(), SportsTab.FOOTBALL.key, null, emptySet(), emptyList()), league = null, onLeague = {}, top = emptyList(), onOrder = {},
                nextDay = java.time.LocalDate.of(2027, 1, 2), loading = false, hideScores = false, onOpen = {}, onCategories = {}, onSettings = {},
            )
        }
    }

    @Test
    fun playlists() {
        fun titles(vararg names: String) = names.map { com.nuvio.app.features.home.MetaPreview(id = it, type = "movie", name = it) }
        val lists = listOf(
            com.nuvio.app.features.playlists.Playlist("1", "Filmabend mit Freunden", titles("Red Harbour", "The Last Train", "Night Owls", "Green Valley", "Old Mill")),
            com.nuvio.app.features.playlists.Playlist("2", "Für Regentage"),
        )
        draw("playlists", 1200, 760) {
            androidx.compose.foundation.lazy.LazyColumn { playlistsContent(lists, emptySet(), emptySet(), {}, {}) }
        }
        draw("playlist-editor", 900, 700) { com.nuvio.app.features.playlists.PlaylistEditor(lists[0]) {} }
        draw("wheel", 900, 700) { com.nuvio.app.features.playlists.WheelDialog({ false }) {} }
    }
}
