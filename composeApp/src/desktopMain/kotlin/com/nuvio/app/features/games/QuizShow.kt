package com.nuvio.app.features.games

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// This file is the same in the PC and the TV app; what differs is in QuizPlatform.kt.

internal val Stage = Color(0xFF0B0A08)
internal val Panel = Color(0xCC17140E)
internal val Raised = Color(0xFF2A251B)
internal val Light = Color(0xFFF7F4EC)
internal val Soft = Color(0xFFB5AD9C)
internal val Gold = Color(0xFFFFC857)
internal val Ink = Color(0xFF241A05)
private val Green = Color(0xFF5FD79A)
internal val Red = Color(0xFFFF5D5D)
/** The same four colours as on the phones. */
private val AnswerColors = listOf(Color(0xFF2F6FD6), Color(0xFFC98A12), Color(0xFF219A63), Color(0xFFCF3F4C))
internal object QuizTeams {
    private val names = listOf("🟡 Team Gold", "⚪ Team Weiß", "🔴 Team Rot", "🔵 Team Blau")
    private val colors = listOf(Color(0xFFFFC857), Color(0xFFF7F4EC), Color(0xFFFF8A80), Color(0xFF82B1FF))
    fun title(team: Int) = names[team % names.size]
    fun color(team: Int) = colors[team % colors.size]
}
internal val GoldBrush = Brush.verticalGradient(listOf(Color(0xFFFFD77D), Color(0xFFF0AB2E)))

/** A phone held upright: everything stands in one column, and whoever holds it can play along on it. */
internal val LocalTallStage = staticCompositionLocalOf { false }

/** The games' home and everything in it, laid out for 1600 x 900 (640 wide when upright) and fitted to the screen as a whole. */
@Composable
internal fun GamesStage(topPadding: Dp? = null) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Stage).padding(top = topPadding ?: 0.dp)) {
        val density = LocalDensity.current
        val tall = maxHeight > maxWidth
        val factor = if (tall) (maxWidth / 640.dp).coerceIn(0.3f, 1.6f) else minOf(maxWidth / 1600.dp, maxHeight / 900.dp).coerceIn(0.3f, 2.2f)
        CompositionLocalProvider(LocalDensity provides Density(density.density * factor, 1f), LocalTallStage provides tall) {
            val memory = rememberQuizMemory()
            val book = remember { GamePlayers.book(memory) }
            LaunchedEffect(Unit) { QuizOnline.start(memory.folder) }
            KeepPlayersTogether(book)
            val quiz = QuizRoom.open
            val cards = CardRoom.open
            val party = PartyRoom.open
            val wish = GameWish.next
            LaunchedEffect(wish) {
                if (wish == null) return@LaunchedEffect
                // His phone still gets its answer before this game goes.
                delay(400)
                quiz?.server?.stop()
                cards?.server?.stop()
                party?.server?.stop()
                QuizRoom.open = null
                CardRoom.open = null
                PartyRoom.open = null
                val alone = CanGoHandheld && memory.get("handheld") != "off"
                QuizSongs.wanted = when (wish) { GameLogo.MUSIC -> QuizSongs.TITLE; GameLogo.MOVIES -> QuizSongs.FILMS; else -> null }
                when (wish) {
                    GameLogo.QUIZ, GameLogo.MUSIC, GameLogo.MOVIES -> QuizRoom.open = QuizRoom(memory, book, alone)
                    GameLogo.CARDS -> CardRoom.open = CardRoom(memory, book, alone)
                    else -> PartyKinds.all.firstOrNull { it.logo == wish }?.let { PartyRoom.open = PartyRoom(it, memory, book, alone) }
                }
                GameWish.next = null
            }
            // The phones come over by themselves; whoever asked leads here too, whoever was faster.
            LaunchedEffect(quiz, cards, party) {
                val who = GameWish.leader ?: return@LaunchedEffect
                repeat(40) {
                    delay(500)
                    val here = when {
                        quiz != null && quiz.game.view.players.any { it.id == who } -> { quiz.game.lead(who); true }
                        cards != null && cards.game.view.seats.any { it.id == who } -> { cards.game.lead(who); true }
                        party != null && party.game.view.seats.any { it.id == who } -> { party.game.lead(who); true }
                        else -> false
                    }
                    if (here) {
                        GameWish.leader = null
                        return@LaunchedEffect
                    }
                }
            }
            when {
                quiz != null -> {
                    val close = {
                        quiz.server?.stop()
                        QuizRoom.open = null
                    }
                    if (quiz.handheld) HandheldHost(quiz.server, memory, quiz.view.phase == QuizPhase.LOBBY, quiz.game::tick, quiz.game::lobby, close) { Logo(GameLogo.QUIZ, 400) }
                    else QuizHost(quiz, memory, close)
                }
                cards != null -> {
                    val close = {
                        cards.server?.stop()
                        CardRoom.open = null
                    }
                    if (cards.handheld) HandheldHost(cards.server, memory, cards.view.phase == CardPhase.LOBBY, cards.game::tick, cards.game::lobby, close) { Logo(GameLogo.CARDS, 400) }
                    else CardHost(cards, memory, close)
                }
                party != null -> {
                    val close = {
                        party.server?.stop()
                        PartyRoom.open = null
                    }
                    if (party.handheld) HandheldHost(party.server, memory, party.view.phase == PartyPhase.LOBBY, party.game::tick, party.game::lobby, close) { Logo(party.kind.logo, 400) }
                    else PartyHost(party, close)
                }
                else -> {
                    var handheld by remember { mutableStateOf(CanGoHandheld && memory.get("handheld") != "off") }
                    GamesHome(
                        book = book,
                        onQuiz = { QuizRoom.open = QuizRoom(memory, book, handheld) }, onCards = { CardRoom.open = CardRoom(memory, book, handheld) },
                        onParty = { PartyRoom.open = PartyRoom(it, memory, book, handheld) },
                        handheld = handheld,
                        onHandheld = if (!CanGoHandheld) null else ({ on ->
                            handheld = on
                            memory.put("handheld", if (on) "on" else "off")
                        }),
                    )
                }
            }
        }
    }
}

/** What the app keeps for the next time. */
internal interface QuizMemory {
    /** Where larger things are kept. */
    val folder: java.io.File? get() = null
    fun get(key: String): String?
    fun put(key: String, value: String)
}

/** The open quiz. It outlives its screen, so points and places stay when you look at something else in between. */
internal class QuizRoom(memory: QuizMemory, val players: PlayerBook, val handheld: Boolean = false) {
    var view by mutableStateOf(QuizView())
        private set
    var sound by mutableStateOf(true)
    var music by mutableStateOf(memory.get("music") != "off")
    /** Whoever holds the phone that runs the game. */
    var self by mutableStateOf<String?>(null)
    /** What the host says now. */
    var said by mutableStateOf<String?>(null)
    var voice by mutableStateOf(memory.get("voice") != "off")
    /** He also knows what he said the last evenings. */
    val master = QuizMaster(before = memory.get("host").orEmpty()) { memory.put("host", it) }
    val board = QuizBoard(memory)
    /** What this round brought onto the board. */
    var fresh by mutableStateOf<List<QuizBest>>(emptyList())
        private set
    val game = QuizGame(
        seen = memory.get("seen").orEmpty().split(' ').filter { it.isNotEmpty() },
        onSeen = { memory.put("seen", it.takeLast(4_000).joinToString(" ")) },
        pool = { QuizQuestions.all + QuizSongs.questions },
        grace = 400,
        explains = true,
        talking = ::hostTalks,
        // Nobody hears anything when there are only phones.
        ready = { !handheld && QuizSongs.has(it) },
        onChange = {
            if (it.settings.botSkill != view.settings.botSkill) memory.put("botSkill", "${it.settings.botSkill}")
            if (it.settings.tone != view.settings.tone) memory.put("tone", it.settings.tone?.name ?: "OFF")
            if (it.settings.surprises != view.settings.surprises) memory.put("surprises", if (it.settings.surprises) "on" else "off")
            if (it.settings.buzzer != view.settings.buzzer) memory.put("buzzer", if (it.settings.buzzer) "on" else "off")
            if (it.settings.jokers != view.settings.jokers) memory.put("jokers", if (it.settings.jokers) "on" else "off")
            if (it.settings.forms != view.settings.forms) memory.put("forms", if (it.settings.forms) "on" else "off")
            if (it.settings.bomb != view.settings.bomb) memory.put("bomb", if (it.settings.bomb) "on" else "off")
            if (it.settings.estimates != view.settings.estimates) memory.put("estimates", if (it.settings.estimates) "on" else "off")
            if (it.phase == QuizPhase.END && view.phase != QuizPhase.END) {
                fresh = board.add(it)
                if (it.complete) it.ranking.forEachIndexed { place, p -> if (!p.bot) players.played(p.id, PlayerBook.quiz(it.settings.categories), won = place == 0 && it.players.size > 1, points = p.score.toLong()) }
            }
            view = it
        },
    )
    private val code = GamePlayers.roomCode(memory)
    val server: QuizServer? = runCatching { QuizServer(game, code, players).start() }.getOrNull()?.also { it.handheld = handheld }

    init {
        // The host talks the way he did last time.
        game.handheld = handheld
        // Every kind of game is there from the start; who wants less turns it off, and that stays.
        if (memory.get("modes") != "2") {
            listOf("estimates", "surprises", "buzzer", "jokers", "forms", "bomb").forEach { memory.put(it, "on") }
            memory.put("modes", "2")
        }
        // Whoever is alone plays against Alucard.
        game.change(game.view.settings.copy(rounds = 20, estimates = memory.get("estimates") != "off", bomb = memory.get("bomb") != "off", surprises = memory.get("surprises") != "off", buzzer = memory.get("buzzer") != "off", jokers = memory.get("jokers") != "off", forms = memory.get("forms") != "off", bot = null))
        QuizSongs.wanted?.let { game.change(game.view.settings.copy(categories = setOf(it))) }
        QuizSongs.wanted = null
        memory.get("botSkill")?.toIntOrNull()?.let { skill -> game.change(game.view.settings.copy(botSkill = skill.coerceIn(0, 2))) }
        memory.get("tone")?.let { name -> game.change(game.view.settings.copy(tone = QuizTone.entries.firstOrNull { it.name == name })) }
    }

    companion object {
        var open by mutableStateOf<QuizRoom?>(null)
    }
}

/** One world per game: its picture fills the page while the game is chosen. */
private class GameChoice(val logo: GameLogo, val text: String, val glow: Color, val open: () -> Unit)

private fun glowOf(logo: GameLogo) = Color(
    when (logo) {
        GameLogo.QUIZ -> 0xFF9B6BFF
        GameLogo.MUSIC -> 0xFF5AA2FF
        GameLogo.MOVIES -> 0xFFE8505B
        GameLogo.CARDS -> 0xFF3FCF86
        GameLogo.STACK -> 0xFFFF9A4D
        GameLogo.DICE -> 0xFFFF5C6E
        GameLogo.TOWN -> 0xFF59C8F0
        GameLogo.LIES -> 0xFFFFC94D
        GameLogo.SKETCH -> 0xFF9BE8C0
        GameLogo.NIGHT -> 0xFF8FA2FF
        GameLogo.WORD -> 0xFF35D6C8
    },
)

@Composable
internal fun GamesHome(book: PlayerBook? = null, onQuiz: () -> Unit, onCards: () -> Unit, onParty: (PartyKind) -> Unit, handheld: Boolean = false, onHandheld: ((Boolean) -> Unit)? = null) {
    // Their places are always there: playable, being read, or with the reason why not.
    val memory = rememberQuizMemory()
    LaunchedEffect(Unit) { QuizSongs.load(memory) }
    val modes = QuizSongs.modes
    val missing = QuizSongs.missing
    val missingFilms = QuizSongs.missingFilms
    val songsAt = QuizSongs.songsAt
    val filmsAt = QuizSongs.filmsAt
    val choices = remember(onQuiz, onCards, onParty, modes, missing, missingFilms, songsAt, filmsAt) {
        listOfNotNull(
            GameChoice(GameLogo.QUIZ, "Tausende Fragen aus ${QuizQuestions.categories.size} Kategorien, jede Woche neue dazu. Wer schnell und richtig antwortet, sammelt mehr Punkte. Bis ${QuizGame.MAX_PLAYERS} Leute, oder allein gegen Alucard.", glowOf(GameLogo.QUIZ)) { QuizSongs.wanted = null; onQuiz() },
            if (QuizSongs.TITLE !in modes) notYet(GameLogo.MUSIC, missing, songsAt, memory) else GameChoice(GameLogo.MUSIC, "Die größten Hits von Sinatra bis heute, Hörproben von Deezer: erkennen, wer singt, nur zehn Sekunden, zu schnell oder in Zeitlupe. Am Buzzer läuft die Musik, bis jemand drückt.", glowOf(GameLogo.MUSIC)) { QuizSongs.wanted = QuizSongs.TITLE; onQuiz() },
            if (QuizSongs.FILMS !in modes) notYet(GameLogo.MOVIES, missingFilms, filmsAt, memory) else GameChoice(GameLogo.MOVIES, "Filme und Serien aus eurer eigenen Sammlung: Bilder, die sich langsam aufdecken, Schauspieler, Rollen und Jahre.", glowOf(GameLogo.MOVIES)) { QuizSongs.wanted = QuizSongs.FILMS; onQuiz() },
            GameChoice(GameLogo.CARDS, "Mau-Mau, nur gemeiner. Deine Karten siehst nur du am Handy, und Alucard hat zu allem eine Meinung. Bis ${CardGame.MAX_PLAYERS} Leute, oder allein gegen Alucard.", glowOf(GameLogo.CARDS), onCards),
        ) + PartyKinds.all.map { kind -> GameChoice(kind.logo, kind.text, glowOf(kind.logo)) { onParty(kind) } }
    }
    if (LocalTallStage.current) TallHome(choices, book, handheld, onHandheld) else WideHome(choices, book, handheld, onHandheld)
}

private fun notYet(logo: GameLogo, why: String?, percent: Int?, memory: QuizMemory) = GameChoice(
    logo,
    when {
        percent != null -> "Wird von eurem Server geladen: $percent %" + if (why == null) "" else ". Beim letzten Mal: $why"
        why == null -> "Wird gleich von eurem Server geladen."
        else -> "Noch nicht spielbar: $why Antippen versucht es noch einmal."
    },
    glowOf(logo),
) { if (percent == null && why != null) QuizSongs.again(memory) }

/** Where in the row somebody was; coming back from a game leads there again. */
private val HomePlace = mutableIntStateOf(0)

/** The games turn like a wheel on the left, the chosen one is the largest; what it is about stands on the right. */
@Composable
private fun WideHome(choices: List<GameChoice>, book: PlayerBook?, handheld: Boolean, onHandheld: ((Boolean) -> Unit)?) {
    var at by HomePlace
    val first = remember { at }
    val chosen = choices[at.coerceIn(choices.indices)]
    val turn by androidx.compose.animation.core.animateFloatAsState(at.toFloat(), androidx.compose.animation.core.spring(dampingRatio = 0.82f, stiffness = 260f), label = "wheel")
    Box(Modifier.fillMaxSize().steps { by -> at = (at + by).coerceIn(choices.indices) }) {
        // Only the last choice loads its picture, so running through the wheel stays smooth.
        var world by remember { mutableStateOf(chosen.logo) }
        LaunchedEffect(chosen.logo) {
            if (world != chosen.logo) delay(160)
            world = chosen.logo
        }
        Crossfade(world, animationSpec = tween(420), label = "world") { World(it, Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xF2000000), 0.38f to Color(0xB3000000), 1f to Color(0x59000000))))
        Box(Modifier.align(Alignment.CenterStart).padding(start = 70.dp).width(480.dp).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
            choices.forEachIndexed { index, game ->
                // Far away from the middle nothing is to be seen: those are not even there.
                if (kotlin.math.abs(index - at) > 4) return@forEachIndexed
                androidx.compose.runtime.key(game.logo) {
                    val on = index == at
                    val shape = RoundedCornerShape(26.dp)
                    Box(
                        Modifier.graphicsLayer {
                            val away = index - turn
                            val far = kotlin.math.abs(away)
                            val size = (1f - 0.24f * far).coerceAtLeast(0.4f)
                            scaleX = size
                            scaleY = size
                            // Closer together towards the edges, and leaning back a little, as on a real wheel.
                            translationY = kotlin.math.sin((away * 0.42f).coerceIn(-1.5f, 1.5f)) * 440.dp.toPx()
                            translationX = -14.dp.toPx() * far * far
                            alpha = (1f - 0.27f * far).coerceIn(0f, 1f)
                        }.selects { at = index }.press(shape, start = index == first, onClick = { if (index == at) game.open() else at = index }).size(400.dp, 236.dp)
                            .background(Brush.linearGradient(listOf(game.glow.copy(alpha = if (on) 0.95f else 0.45f), Color(0xFF14141A))))
                            .border(3.dp, if (on) game.glow else Color(0x22FFFFFF), shape),
                        contentAlignment = Alignment.Center,
                    ) { Logo(game.logo, 350) }
                }
            }
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 80.dp).width(860.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
            Crossfade(chosen, animationSpec = tween(220), label = "game") { game ->
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Logo(game.logo, 640)
                    ShowText(game.text, 29, Modifier.width(820.dp))
                    if (PicksByClick) Pill("Spielen", strong = true, large = true, onClick = game.open)
                    if (book != null) Standings(book, PlayerBook.keyOf(game.logo), 3, 20, Modifier.width(640.dp))
                }
            }
            if (onHandheld != null) Choices(listOf(true to "Nur mit Handys", false to "Dieses Gerät ist der Bildschirm"), handheld, onHandheld)
        }
        ShowText("Games", 34, Modifier.align(Alignment.TopEnd).padding(end = 80.dp, top = 44.dp), weight = FontWeight.Bold)
    }
}

/** Upright, every game is a card with its own world. */
@Composable
private fun TallHome(choices: List<GameChoice>, book: PlayerBook?, handheld: Boolean, onHandheld: ((Boolean) -> Unit)?) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(28.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ShowText("Games", 48, weight = FontWeight.Bold)
                ShowText(
                    if (handheld) "Kein Fernseher nötig: Jeder spielt auf seinem Handy. Die anderen holst du mit dem QR-Code dazu, oder du spielst allein gegen Alucard."
                    else "Der große Bildschirm zeigt das Spiel, eure Handys sind die Steuerung. Allein spielst du gegen Alucard.",
                    21, color = Soft,
                )
                if (onHandheld != null) Choices(listOf(true to "Nur mit Handys", false to "Dieses Gerät ist der Bildschirm"), handheld, onHandheld)
            }
        }
        items(choices) { game ->
            val shape = RoundedCornerShape(30.dp)
            Box(Modifier.fillMaxWidth().press(shape, onClick = game.open).border(2.dp, game.glow.copy(alpha = 0.7f), shape)) {
                World(game.logo, Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x66000000), Color(0xD9000000)))))
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Logo(game.logo, 400)
                    ShowText(game.text, 20, align = TextAlign.Center)
                    if (book != null) Standings(book, PlayerBook.keyOf(game.logo), 3, 17, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** This phone runs the game and plays along, like everyone else on the page of the game. */
@Composable
private fun HandheldHost(server: GameHttp?, memory: QuizMemory, lobby: Boolean, tick: () -> Unit, onLobby: () -> Unit, onClose: () -> Unit, title: @Composable () -> Unit) {
    var inviting by remember { mutableStateOf(false) }
    LaunchedEffect(server) {
        while (true) {
            delay(50)
            tick()
        }
    }
    val leave = { if (lobby) onClose() else onLobby() }
    QuizBack { if (inviting) inviting = false else leave() }
    val page = remember(server) {
        server?.let { "http://127.0.0.1:${it.port}/${it.code}#me=${GamePlayers.ownKey(memory)}&name=${java.net.URLEncoder.encode(memory.get("name").orEmpty(), "UTF-8")}" }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill("Mitspieler einladen", strong = true) { inviting = true }
                Spacer(Modifier.weight(1f))
                Pill(if (lobby) "Schließen" else "Zur Auswahl", onClick = leave)
            }
            if (page != null) HandheldPage(page, Modifier.weight(1f).fillMaxWidth())
            else ShowText("Das Spiel konnte nicht starten. Schließ es und versuch es noch einmal.", 22, Modifier.padding(32.dp), color = Soft)
        }
        if (inviting) {
            Column(
                Modifier.fillMaxSize().press(RoundedCornerShape(0.dp)) { inviting = false }.background(Stage).verticalScroll(rememberScrollState()).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                JoinCode(server?.address, 420, title)
                ShowText("Kein WLAN da? Schalte auf diesem Handy den Hotspot ein und verbinde die anderen damit.", 18, color = Soft, align = TextAlign.Center)
                Pill("Fertig", strong = true, large = true) { inviting = false }
            }
        }
    }
}

@Composable
private fun QuizHost(room: QuizRoom, memory: QuizMemory, onClose: () -> Unit) {
    val view = room.view
    val game = room.game
    val address = remember(room) { room.server?.address }
    LaunchedEffect(game) {
        while (true) {
            delay(100)
            game.tick()
        }
    }
    fun play(which: QuizSound) {
        if (room.sound) playSound(which)
    }
    LaunchedEffect(view.phase, view.round, view.paused, view.endsAt) {
        if (view.paused) return@LaunchedEffect
        when (view.phase) {
            QuizPhase.READY -> play(QuizSound.READY)
            QuizPhase.REVEAL -> if (view.nobodyKnew) play(QuizSound.SAD) else {
                play(QuizSound.RIGHT)
                if (view.players.any { it.lastPoints > 0 }) play(QuizSound.APPLAUSE)
            }
            QuizPhase.END -> {
                // First nobody knows who it is.
                if (view.players.size > 1) {
                    play(QuizSound.DRUMROLL)
                    delay(SUSPENSE_MS)
                }
                play(QuizSound.FANFARE)
                delay(1_500)
                play(QuizSound.APPLAUSE)
                delay(3_000)
                play(QuizSound.APPLAUSE)
            }
            QuizPhase.EXPLAIN -> {
                room.said = null
                if (view.explain?.pause == false) play(QuizSound.WHOOSH)
            }
            QuizPhase.BUZZ -> room.said = null
            QuizPhase.STEAL, QuizPhase.SPRINT, QuizPhase.SIDE, QuizPhase.BOMB, QuizPhase.FINALE -> Unit
            QuizPhase.QUESTION -> while (true) {
                val left = room.view.left(System.currentTimeMillis())
                if (left <= 0) break
                if (left <= 5_300) play(QuizSound.TICK)
                delay(if (left > 5_300) left - 5_200 else 1_000)
            }
            QuizPhase.LOBBY -> Unit
        }
    }
    val count = view.players.size
    val answered = view.players.count { it.choice != null }
    LaunchedEffect(count) { if (count > 0 && view.phase == QuizPhase.LOBBY) play(QuizSound.JOIN) }
    LaunchedEffect(view.buzz?.step, view.buzz?.turn) {
        val buzz = view.buzz ?: return@LaunchedEffect
        play(if (buzz.stage == BuzzStage.ANSWER) QuizSound.PASS else if (buzz.turn == 0) QuizSound.READY else if (buzz.gained > 0) QuizSound.RIGHT else return@LaunchedEffect)
    }
    LaunchedEffect(view.hot?.stage, view.hot?.holder) {
        val hot = view.hot ?: return@LaunchedEffect
        play(when (hot.stage) { HotStage.INTRO -> QuizSound.READY; HotStage.RUN -> QuizSound.PASS; HotStage.BOOM -> QuizSound.BOOM })
    }
    LaunchedEffect(view.castle?.stage, view.castle?.room) {
        val castle = view.castle ?: return@LaunchedEffect
        when (castle.stage) {
            CastleStage.INTRO -> play(QuizSound.DOOR)
            CastleStage.SHOW -> play(if (castle.found.lastOrNull() == CastleFind.ALUCARD) QuizSound.AWAKE else if (castle.found.lastOrNull() == CastleFind.TREASURE) QuizSound.DOOR else QuizSound.RIGHT)
            else -> Unit
        }
    }
    LaunchedEffect(view.sprint?.stage) {
        view.sprint?.let { play(when (it.stage) { SprintStage.INTRO -> QuizSound.READY; SprintStage.RUN -> QuizSound.PASS; SprintStage.SHOW -> QuizSound.RIGHT }) }
    }
    LaunchedEffect(view.theft?.victim, view.theft?.thief) { view.theft?.let { play(if (it.victim == null) QuizSound.PASS else QuizSound.AWAKE) } }
    LaunchedEffect(view.showdown?.stage, view.showdown?.step) {
        val show = view.showdown ?: return@LaunchedEffect
        when (show.stage) {
            ShowStage.INTRO, ShowStage.DONE -> play(QuizSound.FANFARE)
            ShowStage.BET -> play(if (show.cup != null) QuizSound.DRUMROLL else QuizSound.READY)
            ShowStage.PLAY -> if (show.kind == FinaleKind.HIDE) play(QuizSound.DOOR)
            ShowStage.SHOW -> if (show.cup?.winner != null) { play(QuizSound.FANFARE); play(QuizSound.APPLAUSE) } else play(if (show.kind == FinaleKind.HIDE && show.marks.values.any { it == 0 }) QuizSound.AWAKE else QuizSound.RIGHT)
        }
    }
    LaunchedEffect(answered) { if (answered > 0 && view.phase == QuizPhase.QUESTION) play(QuizSound.LOCK) }

    QuizHostTalk(room)

    LaunchedEffect(Unit) { QuizSongs.load(memory) }
    // While people still think, something worth knowing about the answer is looked up.
    LaunchedEffect(view.round, view.phase == QuizPhase.READY) { if (view.phase == QuizPhase.READY || view.phase == QuizPhase.QUESTION) game.learn?.let { (question, right) -> QuizInfo.prepare(question, right) } }
    LaunchedEffect(view.showdown?.spot) { view.showdown?.let { show -> show.spot?.let { QuizInfo.prepare(show.question, it.name) } } }
    // The piece of a song: from the moment the question stands there until the next one.
    val clip = when {
        view.paused -> null
        // A song starts together with the clock, so nobody misses the few seconds there may be of it.
        view.phase == QuizPhase.READY -> view.clip?.takeIf { it.picture }
        view.phase == QuizPhase.QUESTION || view.phase == QuizPhase.REVEAL -> view.clip
        // At the buzzer it stops as soon as somebody presses, and goes on when the answer is out.
        view.phase == QuizPhase.BUZZ && view.buzz?.stage != BuzzStage.ANSWER -> view.buzz?.question?.clip
        else -> null
    }
    var still by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(clip) {
        still = null
        if (clip == null) return@LaunchedEffect
        val bytes = kotlinx.coroutines.withTimeoutOrNull(5_000) { QuizSongs.bytes(clip) }
        val picture = if (clip.picture && bytes != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { decodePicture(bytes) }.getOrNull() } else null
        if (bytes == null || clip.picture && picture == null) return@LaunchedEffect game.broken(clip)
        if (clip.picture) still = picture else try {
            QuizSongs.play(bytes, clip)
            kotlinx.coroutines.awaitCancellation()
        } finally {
            QuizSongs.stop()
        }
    }
    // Everything is fetched long before it is asked; what does not come after two tries is never asked at all.
    LaunchedEffect(game) {
        val misses = HashMap<SongClip, Int>()
        var inRow = 0
        while (true) {
            val next = if (!room.view.playing) null else game.ahead().filter { !QuizSongs.has(it) }.minByOrNull { misses[it] ?: 0 }
            if (next == null) {
                delay(500)
                continue
            }
            if (kotlinx.coroutines.withTimeoutOrNull(25_000) { QuizSongs.bytes(next) } != null) inRow = 0 else {
                if (misses.merge(next, 1, Int::plus)!! >= 2) game.broken(next)
                // The server is asleep or gone: it is asked less and less often.
                delay((1_000L * ++inRow).coerceAtMost(20_000))
            }
        }
    }
    QuizMusicLoop(
        when {
            view.phase in Listening && view.clip?.picture == false || view.phase == QuizPhase.BUZZ && view.buzz?.question?.clip != null -> null
            !room.music || view.paused -> null
            view.phase == QuizPhase.LOBBY || view.phase == QuizPhase.EXPLAIN || view.phase == QuizPhase.END -> QuizMusic.LOBBY
            view.castle != null -> QuizMusic.CASTLE
            else -> view.look.music
        },
    ) { room.view.tempo(System.currentTimeMillis()) }

    // Back: out of a round to the lobby, out of the lobby to the games.
    QuizBack { if (view.phase == QuizPhase.LOBBY) onClose() else game.lobby() }
    androidx.compose.runtime.CompositionLocalProvider(LocalStill provides still) { QuizStage(
        view = view, rounds = game.rounds, address = address, sound = room.sound, onSound = { room.sound = !room.sound }, music = room.music,
        said = room.said.takeIf { view.settings.tone != null }, voice = room.voice,
        onVoice = { room.voice = !room.voice; memory.put("voice", if (room.voice) "on" else "off") },
        onMusic = { room.music = !room.music; memory.put("music", if (room.music) "on" else "off") },
        onPause = { game.pause() }, onSettings = game::change, onStart = game::start, onNext = { game.screenNext(room.self) }, onLobby = game::lobby,
        onTeam = game::changeTeam, onRemove = game::remove, onClose = onClose,
        self = view.players.firstOrNull { it.id == room.self },
        ownName = memory.get("name").orEmpty(), onJoin = { name ->
            memory.put("name", name.trim())
            room.self = game.join(name)?.also { room.players.adopt(it, GamePlayers.ownKey(memory), name) }
        },
        onAnswer = { choice -> room.self?.let { game.answer(it, view.round, choice) } },
        onGuess = { number -> room.self?.let { game.guess(it, view.round, number) } },
        onBuzz = { choice -> room.self?.let { me -> game.view.buzz?.let { if (it.stage == BuzzStage.OPEN) game.buzz(me, it.step) else game.buzzed(me, it.turn, choice) } } },
        onOkay = { room.self?.let(game::okay) },
        onHot = { choice -> room.self?.let { game.hot(it, game.view.hot?.turn ?: -1, choice) } },
        onCastle = { deeper -> room.self?.let { game.castle(it, game.view.castle?.room ?: -1, deeper) } },
        onSolve = { answer -> room.self?.let { game.solve(it, view.round, answer) } },
        onSprint = { turn, value -> room.self?.let { game.sprint(it, turn, value) } },
        onSteal = { victim -> room.self?.let { game.steal(it, view.round, victim) } },
        onShow = { step, value -> room.self?.let { game.show(it, step, value) } },
        castleRules = game.castleRules,
        board = room.board::top, book = room.players, fresh = room.fresh,
    ) }
}

private val Listening = setOf(QuizPhase.READY, QuizPhase.QUESTION, QuizPhase.REVEAL)

@Composable
internal fun QuizStage(
    view: QuizView,
    rounds: Int,
    address: String?,
    sound: Boolean,
    onSound: () -> Unit,
    music: Boolean,
    onMusic: () -> Unit,
    onPause: () -> Unit,
    onSettings: (QuizSettings) -> Unit,
    onStart: () -> Unit,
    onNext: () -> Unit,
    onLobby: () -> Unit,
    onTeam: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClose: () -> Unit,
    self: QuizPlayer? = null,
    ownName: String = "",
    said: String? = null,
    voice: Boolean = true,
    onVoice: () -> Unit = {},
    onJoin: (String) -> Unit = {},
    onAnswer: (Int) -> Unit = {},
    onGuess: (Long) -> Unit = {},
    onBuzz: (Int) -> Unit = {},
    onOkay: () -> Unit = {},
    onHot: (Int) -> Unit = {},
    onCastle: (Boolean) -> Unit = {},
    onSolve: (List<Int>) -> Unit = {},
    onSteal: (Int) -> Unit = {},
    onSprint: (Int, Boolean) -> Unit = { _, _ -> },
    onShow: (Int, Int) -> Unit = { _, _ -> },
    castleRules: List<String> = emptyList(),
    board: (Int) -> List<QuizBest> = { emptyList() },
    book: PlayerBook? = null,
    fresh: List<QuizBest> = emptyList(),
) {
    val tall = LocalTallStage.current
    val wayBack = address?.takeIf { view.playing && !view.paused }
    Box(Modifier.fillMaxSize().background(Stage)) {
        // The lights stand still while people read and think.
        StageLights(moving = view.phase != QuizPhase.QUESTION, look = view.look)
        Box(Modifier.fillMaxSize().padding(bottom = if (tall && wayBack != null) 172.dp else 0.dp)) { if (view.paused) Pause(view, address, said, onNext, onLobby) else when (view.phase) {
            QuizPhase.LOBBY -> Lobby(view, address, sound, onSound, music, onMusic, onSettings, onStart, onTeam, onRemove, onClose, self, ownName, onJoin, said, voice, onVoice, board)
            QuizPhase.EXPLAIN -> view.explain?.let { Explained(view, it, self, onOkay, onNext) }
            QuizPhase.READY -> Announcement(view, rounds, said)
            QuizPhase.QUESTION, QuizPhase.REVEAL -> Question(view, rounds, onPause, onNext, onLobby, self, onAnswer, onGuess, onSolve, said)
            QuizPhase.SPRINT -> view.sprint?.let { Race(view, it, said, self, onSprint) }
            QuizPhase.STEAL -> view.theft?.let { Robbery(view, it, self, onSteal) }
            QuizPhase.BUZZ -> view.buzz?.let { BuzzerStage(view, it, self, onBuzz) }
            QuizPhase.BOMB -> view.hot?.let { HotPotato(view, it, said, self, onHot) }
            QuizPhase.FINALE, QuizPhase.SIDE -> {
                view.castle?.let { CastleWalk(view, it, castleRules, said, self, onCastle, onNext) }
                view.showdown?.let { ShowdownStage(view, it, said, self, onShow, onNext) }
            }
            QuizPhase.END -> Podium(view, book, said, if (QuizBoard.counts(view.settings) && view.complete) board(view.settings.minutes) else emptyList(), fresh, onStart, onLobby, onClose)
        } }
        if (said != null && !view.paused && (view.phase == QuizPhase.EXPLAIN || view.phase == QuizPhase.BUZZ || view.phase == QuizPhase.QUESTION && view.relaxed)) {
            Bubble("🧛 $said", if (tall) 19 else 24, Modifier.align(if (tall) Alignment.TopCenter else Alignment.BottomStart).padding(start = 40.dp, end = 40.dp, top = 16.dp, bottom = 36.dp).fillMaxWidth(if (tall) 1f else 0.42f))
        }
        if (view.phase == QuizPhase.QUESTION && !view.paused) view.jokerNews?.let {
            ShowText(it, if (tall) 22 else 32, Modifier.align(Alignment.TopCenter).padding(top = 14.dp).popIn(it).background(GoldBrush, CircleShape).padding(horizontal = 26.dp, vertical = 9.dp), color = Ink, weight = FontWeight.Black, lines = 1)
        }
        if (!view.paused) RoundCurtain(view)
        // Who is set against whom; afterwards how it ended.
        if (!view.paused) view.fate?.let { fate ->
            val line = when (view.phase) { QuizPhase.READY -> fate.text(view); QuizPhase.REVEAL -> fate.result; QuizPhase.QUESTION -> if (view.played.isEmpty()) fate.text(view) else ""; else -> "" }
            if (line.isNotEmpty()) ShowText(
                line, if (tall) 20 else 28,
                Modifier.align(Alignment.TopCenter).padding(top = 12.dp, start = 40.dp, end = 40.dp).popIn(line, 3).background(Brush.horizontalGradient(listOf(Color(0xFF5B2A86), Color(0xFF2A1C5E))), RoundedCornerShape(22.dp)).border(2.dp, Color(0xFFB78CFF), RoundedCornerShape(22.dp)).padding(horizontal = 26.dp, vertical = 10.dp),
                weight = FontWeight.Bold, align = TextAlign.Center, lines = 2,
            )
        }
        // Always there for whoever drops out: small in the corner while it goes on, larger between two games, and big in the break.
        if (wayBack != null) WayBack(wayBack, tall, if (tall || view.phase == QuizPhase.READY || view.phase == QuizPhase.EXPLAIN) 140 else 96, Modifier.align(Alignment.BottomEnd).then(if (tall) Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 16.dp) else Modifier.padding(end = 20.dp, bottom = 18.dp)))
    }
}

private val RoundLines = listOf(
    "Handys hoch, Köpfe an!", "Wer jetzt aufs Klo geht, ist selber schuld.", "Vergesst alles. Vor allem die letzte Runde.", "Neues Spiel, neue Ausreden.",
    "Bitte anschnallen. Und kurz nachdenken.", "Jetzt wird abgerechnet!", "Getränke abstellen, Daumen aufwärmen!", "Diesmal aber wirklich.", "Keine Panik. Oder doch.",
    "Wer lacht, verliert. Wer nichts weiß, auch.", "Achtung, gleich wird es peinlich!", "Der Vorhang geht auf, das Niveau geht runter.", "Einmal tief durchatmen!", "Hier kommt eure nächste Chance.",
)

/** Before every new game the curtain falls with its name: nobody can miss that something else begins. */
@Composable
private fun RoundCurtain(view: QuizView) {
    val name = view.explain?.takeIf { view.phase == QuizPhase.EXPLAIN && !it.pause }?.title ?: return
    val key = "${view.round}$name"
    val open = remember(key) { Animatable(0f) }
    val line = remember(key) { RoundLines.random() }
    LaunchedEffect(key) {
        delay(1_900)
        open.animateTo(1f, androidx.compose.animation.core.tween(500))
    }
    if (open.value >= 1f) return
    val tall = LocalTallStage.current
    val folds = remember { Brush.horizontalGradient(List(13) { if (it % 2 == 0) Color(0xFF4A0D16) else Color(0xFF8E1B2B) }) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().graphicsLayer { translationX = -size.width * open.value }.background(folds))
            Box(Modifier.weight(1f).fillMaxHeight().graphicsLayer { translationX = size.width * open.value }.background(folds))
        }
        Column(Modifier.graphicsLayer { alpha = (1f - open.value * 2.5f).coerceAtLeast(0f) }.padding(horizontal = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 16.dp else 24.dp)) {
            ShowText("NEUES SPIEL", if (tall) 54 else 120, Modifier.popIn("new$key"), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
            ShowText(name, if (tall) 40 else 76, Modifier.popIn("name$key", 4), weight = FontWeight.Black, align = TextAlign.Center)
            ShowText(line, if (tall) 21 else 32, Modifier.popIn("line$key", 7), color = Color(0xFFFFE3E6), align = TextAlign.Center)
        }
    }
}

/* ---------------------------------------------------------------- the stage */

/** Spotlights from above, a lit floor and a row of bulbs along the top. */
@Composable
internal fun StageLights(moving: Boolean, look: QuizLook = QuizLook.SHOW) {
    val light by androidx.compose.animation.animateColorAsState(Color(look.light), tween(900), label = "light")
    val floor by androidx.compose.animation.animateColorAsState(Color(look.floor), tween(900), label = "floor")
    val finale = look == QuizLook.FINALE
    // Read only while drawing: the lights move without anything else on the page being worked out again.
    val sweep = if (moving) {
        rememberInfiniteTransition(label = "lights")
            .animateFloat(0f, 1f, infiniteRepeatable(tween(9_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep")
    } else {
        null
    }
    Canvas(Modifier.fillMaxSize()) {
        val time = sweep?.value ?: 0.5f
        drawRect(Brush.radialGradient(listOf(floor, floor.copy(alpha = 0f)), Offset(size.width / 2, size.height * 1.05f), size.width * if (finale) 1.05f else 0.75f))
        listOf(0.08f to 16f, 0.36f to -10f, 0.64f to 10f, 0.92f to -16f).forEachIndexed { i, (x, angle) ->
            val swing = (time - 0.5f) * (if (i % 2 == 0) 26f else -26f)
            val top = Offset(size.width * x, -size.height * 0.06f)
            rotate(angle * -1 + swing, top) {
                val beam = Path().apply {
                    moveTo(top.x - 10f, top.y)
                    lineTo(top.x + 10f, top.y)
                    lineTo(top.x + size.width * 0.11f, size.height * 1.05f)
                    lineTo(top.x - size.width * 0.11f, size.height * 1.05f)
                    close()
                }
                drawPath(beam, Brush.verticalGradient(listOf(light.copy(alpha = 0.20f), light.copy(alpha = 0.03f), Color.Transparent), 0f, size.height))
            }
        }
        val bulbs = 33
        for (i in 0 until bulbs) {
            val x = size.width * (i + 0.5f) / bulbs
            val bright = if ((i + (time * 12).toInt()) % 3 == 0) 1f else 0.35f
            drawCircle(light.copy(alpha = 0.18f * bright), size.height * 0.014f, Offset(x, size.height * 0.014f))
            drawCircle(light.copy(alpha = bright), size.height * 0.0045f, Offset(x, size.height * 0.014f))
        }
        // The finale gets a second row of bulbs along the floor.
        if (finale) for (i in 0 until bulbs) drawCircle(light.copy(alpha = if ((i + (time * 12).toInt()) % 2 == 0) 0.9f else 0.25f), size.height * 0.006f, Offset(size.width * (i + 0.5f) / bulbs, size.height * 0.986f))
    }
    // Large, faint signs at the edges say what is being played.
    if (look.signs.isNotEmpty()) {
        val signs = look.signs.split(' ')
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.13f }) {
            listOf(Alignment.TopStart, Alignment.CenterEnd, Alignment.BottomStart).forEachIndexed { i, place ->
                ShowText(signs[i], 190, Modifier.align(place).graphicsLayer { rotationZ = listOf(-14f, 12f, 9f)[i] })
            }
        }
    }
}

private class Piece(val x: Float, val delay: Float, val speed: Float, val drift: Float, val spin: Float, val color: Color, val size: Float)

@Composable
internal fun Confetti(key: Any) {
    val pieces = remember(key) {
        val random = Random(key.hashCode())
        val colors = AnswerColors + Gold + Light
        List(110) {
            Piece(random.nextFloat(), random.nextFloat() * 0.35f, 0.8f + random.nextFloat() * 0.7f, random.nextFloat() - 0.5f, random.nextFloat() * 900f, colors[it % colors.size], 0.6f + random.nextFloat())
        }
    }
    val time = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { time.animateTo(1f, tween(5_000, easing = LinearEasing)) }
    Canvas(Modifier.fillMaxSize()) {
        val t = time.value
        if (t >= 1f) return@Canvas
        pieces.forEach { p ->
            val own = ((t - p.delay) * p.speed * 1.9f).coerceAtLeast(0f)
            if (own <= 0f || own > 1.15f) return@forEach
            val at = Offset(size.width * (p.x + p.drift * 0.16f * own), size.height * (own * 1.1f - 0.05f))
            val w = size.height * 0.013f * p.size
            rotate(p.spin * own, at) { drawRect(p.color, Offset(at.x - w / 2, at.y - w), Size(w, w * 1.9f)) }
        }
    }
}

/** Comes in with a little bounce, [index] steps after the first. */
@Composable
internal fun Modifier.popIn(key: Any, index: Int = 0): Modifier {
    val shown = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        delay(index * 90L)
        shown.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
    }
    return graphicsLayer {
        val v = shown.value
        alpha = v.coerceIn(0f, 1f)
        scaleX = 0.7f + 0.3f * v
        scaleY = 0.7f + 0.3f * v
        translationY = (1f - v) * 40f
    }
}

@Composable
internal fun Avatar(player: QuizPlayer, size: Int, ring: Color = Gold.copy(alpha = 0.6f)) {
    // Now and then it stirs: a nod to the side, a little hop. In between nothing has to be drawn.
    val stir = remember(player.id) { Animatable(0f) }
    LaunchedEffect(player.id) {
        val dice = Random(player.id.hashCode())
        while (true) {
            delay(1_500L + dice.nextLong(5_500))
            val side = if (dice.nextBoolean()) 1f else -1f
            stir.animateTo(side, tween(170))
            stir.animateTo(-side * 0.6f, tween(220))
            stir.animateTo(0f, spring(0.4f, Spring.StiffnessMediumLow))
        }
    }
    Box(
        Modifier.size(size.dp).graphicsLayer { rotationZ = stir.value * 9f; translationY = -kotlin.math.abs(stir.value) * this.size.height * 0.05f }.background(Raised, CircleShape).border(3.dp, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        FacePicture(player.avatar, size)
    }
}

/* ---------------------------------------------------------------- the host */

/** Listens to the game and lets the host say something at the right moments. */
@Composable
private fun QuizHostTalk(room: QuizRoom) {
    val view = room.view
    val tone = view.settings.tone
    val voice = rememberQuizVoice()
    var before by remember { mutableStateOf<QuizView?>(null) }
    var known by remember { mutableStateOf(view.players.map { it.id }.toSet()) }
    var missed by remember { mutableStateOf<String?>(null) }
    fun say(line: String?) {
        room.said = line
        if (room.voice) voice(line.orEmpty())
    }
    LaunchedEffect(view.players.map { it.id }) {
        val fresh = view.players.filter { it.id !in known }
        known = view.players.map { it.id }.toSet()
        if (tone != null && view.phase == QuizPhase.LOBBY) fresh.lastOrNull()?.let { new ->
            val all = view.players.filter { !it.bot }
            say(
                when {
                    all.size == 1 -> room.master.live(HostTalk.Moment.ALONE to mapOf("a" to new.name), tone)
                    all.size == 2 -> room.master.live(HostTalk.Moment.SECOND to mapOf("a" to all.first { it.id != new.id }.name, "b" to new.name), tone)
                    all.size >= 4 && all.size % 2 == 0 -> room.master.live(HostTalk.Moment.FULL to mapOf("n" to "${all.size}"), tone)
                    else -> room.master.line(QuizMoment.JOIN, tone, new.name)
                },
            )
        }
    }
    /** One starts, the other answers. */
    suspend fun duet(): Boolean {
        val (one, two) = room.master.duet() ?: return false
        // They call each other by name, so each has a side.
        ShowVoice.next = Showmaster.EGO
        say(one)
        delay(room.view.spoken(one) + 600)
        ShowVoice.next = Showmaster.VICTORIA
        say(two)
        return true
    }
    // While they think he watches: who was first, whom everybody is waiting for. Never whether it was right, and not over a song.
    LaunchedEffect(view.phase, view.round, view.paused, tone) {
        if (tone == null || view.paused || view.phase != QuizPhase.QUESTION || view.clip != null) return@LaunchedEffect
        val said = HashSet<HostTalk.Moment>()
        delay(2_500)
        while (said.size < 2) {
            val now = room.view
            HostTalk.during(now, now.endsAt - System.currentTimeMillis(), kotlin.random.Random.Default)?.takeIf { it.first !in said }?.let { what ->
                said += what.first
                // Not every time, or nobody hears it any more.
                if (kotlin.random.Random.nextInt(100) < 55) {
                    say(room.master.live(what, tone))
                    delay(4_500)
                }
            }
            delay(400)
        }
    }
    // He also talks when nothing happens: while people come in, read the rules or puzzle.
    LaunchedEffect(view.phase, view.round, view.paused, tone) {
        if (tone == null || view.paused) return@LaunchedEffect
        val every = when {
            view.phase == QuizPhase.LOBBY && view.players.isNotEmpty() -> 24_000L
            view.phase == QuizPhase.EXPLAIN -> 17_000L
            view.phase == QuizPhase.QUESTION && view.relaxed -> 15_000L
            else -> return@LaunchedEffect
        }
        while (true) {
            delay(every)
            if (kotlin.random.Random.nextInt(3) > 0 || !duet()) say(room.master.chat(room.view, tone))
        }
    }
    LaunchedEffect(view.buzz?.step, view.buzz?.stage, tone) {
        val buzz = view.buzz ?: return@LaunchedEffect
        if (tone == null) return@LaunchedEffect
        when (buzz.stage) {
            BuzzStage.SHOW -> {
                delay(700)
                val who = view.players.firstOrNull { it.id == buzz.holder }?.name
                say(if (who == null) room.master.chat(view, tone) else room.master.line(if (buzz.gained > 0) QuizMoment.PRAISE else QuizMoment.WRONG, tone, who, right = buzz.question.right))
            }
            else -> room.said = null
        }
    }
    LaunchedEffect(view.phase, view.round, tone) {
        if (tone == null) return@LaunchedEffect say(null)
        val names = view.ranking.map { it.name }
        when (view.phase) {
            QuizPhase.LOBBY -> Unit
            QuizPhase.EXPLAIN -> { delay(1_200); if (!duet()) say(room.master.chat(view, tone)) }
            QuizPhase.BUZZ -> Unit
            QuizPhase.READY -> say(
                if (view.round == 0) room.master.line(QuizMoment.START, tone) else if (view.double) room.master.line(QuizMoment.LAST_QUESTION, tone) else if (view.round % 3 == 0 || view.round == view.settings.rounds / 2) room.master.live(HostTalk.standing(view, view.settings.rounds), tone) ?: room.master.chat(view, tone) else if (view.round % 2 == 1) room.master.chat(view, tone) else null,
            )
            QuizPhase.QUESTION -> {
                before = view
                say(null)
            }
            QuizPhase.REVEAL -> {
                delay(700)
                // First what there is to say about the answer, or straight to those who got it wrong, one after the other.
                val words = if (room.handheld) emptyMap() else room.view.remarks
                if (words.isEmpty()) return@LaunchedEffect say(room.master.afterQuestion(before?.withoutNewPoints(), room.view, tone))
                words.forEach { (id, line) ->
                    val who = room.view.players.firstOrNull { it.id == id } ?: return@forEach
                    say("${who.name}! $line")
                    delay(room.view.spoken(line))
                }
            }
            QuizPhase.STEAL, QuizPhase.SPRINT, QuizPhase.SIDE, QuizPhase.BOMB, QuizPhase.FINALE -> Unit
            QuizPhase.END -> {
                delay(2_200)
                names.firstOrNull()?.let { say(room.master.line(QuizMoment.WINNER, tone, it)) }
                delay(7_000)
                if (names.size > 1) say(room.master.line(QuizMoment.LOSER, tone, names.last()))
                // And then he looks back at the evening, as long as they are still sitting there.
                delay(8_000)
                HostTalk.afterwards(view).shuffled().take(3).forEach { what ->
                    val line = room.master.live(what, tone) ?: return@forEach
                    say(line)
                    delay(room.view.spoken(line) + 1_500)
                }
                say(room.master.live(HostTalk.Moment.NUMBERS to emptyMap(), tone))
            }
        }
    }
    LaunchedEffect(view.hot?.stage, tone) {
        val hot = view.hot ?: return@LaunchedEffect
        if (tone == null) return@LaunchedEffect
        val holder = view.players.firstOrNull { it.id == hot.holder }?.name.orEmpty()
        when (hot.stage) {
            HotStage.INTRO -> say(room.master.extra(QuizExtraMoment.BOMB, tone, holder))
            HotStage.RUN -> say(null)
            HotStage.BOOM -> {
                delay(1_100)
                say(room.master.extra(QuizExtraMoment.BOOM, tone, holder))
            }
        }
    }
    LaunchedEffect(view.castle?.stage, view.castle?.room, tone) {
        val castle = view.castle ?: return@LaunchedEffect
        if (tone == null) return@LaunchedEffect
        when (castle.stage) {
            CastleStage.INTRO -> say(room.master.extra(QuizExtraMoment.CASTLE, tone))
            CastleStage.SHOW -> when (castle.found.lastOrNull()) {
                CastleFind.ALUCARD -> { delay(900); say(room.master.extra(QuizExtraMoment.AWAKE, tone)) }
                CastleFind.MIRROR -> { delay(900); say(room.master.extra(QuizExtraMoment.MIRROR, tone)) }
                else -> room.said = null
            }
            else -> Unit
        }
    }
    LaunchedEffect(view.sprint?.stage, tone) {
        val race = view.sprint ?: return@LaunchedEffect
        if (tone != null) say(if (race.stage == SprintStage.INTRO) room.master.extra(QuizExtraMoment.SPRINT, tone) else null)
    }
    LaunchedEffect(view.theft?.victim, tone) {
        val theft = view.theft ?: return@LaunchedEffect
        val victim = view.players.firstOrNull { it.id == theft.victim }?.name
        if (tone != null) say(victim?.let { room.master.extra(QuizExtraMoment.THEFT, tone, it) })
    }
    LaunchedEffect(view.showdown?.stage, view.showdown?.step, tone) {
        val show = view.showdown ?: return@LaunchedEffect
        if (tone == null) return@LaunchedEffect
        val loser = show.marks.filter { it.value < 0 || show.kind == FinaleKind.HIDE && it.value == 0 || show.kind == FinaleKind.HIGHER && it.value == 0 || show.kind == FinaleKind.LAST && it.value == 0 && !show.alive(it.key) }.minByOrNull { it.value }?.key?.let { id -> view.players.firstOrNull { it.id == id }?.name }
        when (show.stage) {
            ShowStage.INTRO -> say(if (show.kind in FinaleKind.finales) room.master.extra(QuizExtraMoment.FINALE, tone) else null)
            ShowStage.SHOW -> if (loser != null) { delay(900); say(room.master.extra(when (show.kind) { FinaleKind.BET, FinaleKind.CROWN, in FinaleKind.races -> QuizExtraMoment.BROKE; FinaleKind.BOXES -> QuizExtraMoment.UNLUCKY; FinaleKind.HIGHER, FinaleKind.LAST -> QuizExtraMoment.DROPPED; else -> QuizExtraMoment.CAUGHT }, tone, loser)) } else room.said = null
            else -> room.said = null
        }
    }
    LaunchedEffect(view.paused, view.missing.firstOrNull()?.id) {
        val gone = view.missing.firstOrNull()?.name
        if (view.paused && gone != null) {
            missed = gone
            if (tone != null) say(room.master.line(QuizMoment.PAUSE, tone, gone))
        } else if (!view.paused) {
            missed?.let { name -> if (tone != null && view.playing && view.players.any { it.name == name && !it.away }) say(room.master.line(QuizMoment.BACK, tone, name)) }
            missed = null
        }
    }
}

/** [size]: how tall he stands there. */
@Composable
internal fun HostSays(line: String, size: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        ShowHost(line, Modifier.height(size.dp).aspectRatio(HOST_SHAPE, matchHeightConstraintsFirst = true))
        Bubble(line, if (size > 200) 30 else 23, Modifier.weight(1f, fill = false))
    }
}

@Composable
internal fun Bubble(line: String, size: Int, modifier: Modifier = Modifier) {
    ShowText(
        line, size,
        modifier.popIn(line, 2).background(Light, RoundedCornerShape(26.dp)).padding(horizontal = 24.dp, vertical = 15.dp),
        color = Ink, weight = FontWeight.Bold,
    )
}

/** He stands at the side, and what he says floats above him. */
@Composable
internal fun StandingHost(said: String?, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom)) {
        if (said != null) Bubble(said, 24)
        ShowHost(said, Modifier.height(400.dp).aspectRatio(HOST_SHAPE, matchHeightConstraintsFirst = true))
    }
}

internal const val HOST_SHAPE = 116f / 168f

/** The host stands behind his desk, facing everyone. His jaw, his eyebrow and one hand move while he talks. [desk]: what hangs on the front of the desk. */
@Composable
internal fun ShowHost(line: String?, modifier: Modifier, desk: @Composable () -> Unit = {}) {
    val talk = remember(line) { Animatable(0f) }
    LaunchedEffect(line) {
        if (line == null) return@LaunchedEffect
        // About as long as it takes to read the line aloud.
        repeat((line.length / 5).coerceIn(6, 30)) {
            talk.animateTo(if (it % 2 == 0) 1f else 0.15f, tween(130, easing = LinearEasing))
        }
        talk.animateTo(0f, tween(150))
    }
    Box(modifier.popIn("host"), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val jaw = talk.value * 5f
            // Whoever lends the voice stands there.
            val woman = hostIsWoman()
            val unit = this.size.width / 116f
            scale(unit, pivot = Offset.Zero) {
                translate(8f, 0f) {
                    if (woman) HostessArt.behind.forEach { drawPath(it.path, it.color) }
                    (if (woman) HostessArt.body else HostArt.body).forEach { drawPath(it.path, it.color) }
                    (if (woman) HostessArt.below else HostArt.below).forEach { drawPath(it.path, it.color) }
                    drawPath(hostPath(if (woman) "M28 24 L72 24 L72 49 C72 61 63 ${70 + jaw} 54 ${73 + jaw} L46 ${73 + jaw} C37 ${70 + jaw} 28 61 28 49 Z" else "M27 22 L73 22 L73 52 C73 62 66 ${72 + jaw} 58 ${73 + jaw} L42 ${73 + jaw} C34 ${72 + jaw} 27 62 27 52 Z"), HostArt.skin)
                    (if (woman) HostessArt.face else HostArt.face).forEach { drawPath(it.path, it.color) }
                    drawPath(hostPath("M38 60 L64 60 C64 ${66 + jaw} 58 ${68 + jaw} 51 ${68 + jaw} C44 ${68 + jaw} 38 ${66 + jaw} 38 60 Z"), if (woman) HostessArt.lips else HostArt.mouth)
                    if (woman) drawPath(hostPath("M41 61 L61 61 C60 ${64 + jaw} 56 ${65 + jaw} 51 ${65 + jaw} C46 ${65 + jaw} 42 ${64 + jaw} 41 61 Z"), HostArt.mouth)
                    (if (woman) HostessArt.above else HostArt.above).forEach { drawPath(it.path, it.color) }
                    // One raised eyebrow, and a shine on the hair.
                    val brow = if (woman) HostessArt.hair else HostArt.hair
                    val thick = if (woman) 1.7f else 3f
                    drawLine(brow, Offset(33f, 37.5f), Offset(46f, 37f), thick, StrokeCap.Round)
                    drawLine(brow, Offset(54f, 34f - talk.value), Offset(67f, 30.5f - talk.value * 2f), thick, StrokeCap.Round)
                    drawPath(HostArt.shine, if (woman) Color(0xFFE08A5A) else Color(0xFF8A6A55), style = Stroke(2.2f, cap = StrokeCap.Round))
                    HostArt.desk.forEach { drawPath(it.path, it.color) }
                    // The microphone and his hands on the desk; one of them helps him talk.
                    drawLine(Color(0xFF8D8778), Offset(50f, 117f), Offset(50f, 104f), 1.8f, StrokeCap.Round)
                    drawOval(Color(0xFF3A3731), Offset(46.6f, 97.5f), Size(6.8f, 8.5f))
                    // Bare arms have no cuffs.
                    val hand = if (woman) HostArt.hand.drop(1) else HostArt.hand
                    hand.forEach { drawPath(it.path, it.color) }
                    translate(0f, -talk.value * 4f) { scale(-1f, 1f, pivot = Offset(50f, 0f)) { hand.forEach { drawPath(it.path, it.color) } } }
                }
            }
        }
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.285f), contentAlignment = Alignment.Center) { desk() }
    }
}

internal fun hostPath(data: String): Path = androidx.compose.ui.graphics.vector.PathParser().parsePathString(data).toPath()

/** The host is a showman in a velvet jacket who thinks a lot of himself, drawn on a field of 100 by 100. His colleague, whenever a woman lends the voice: copper curls, a green evening dress and the same desk. */
private object HostessArt {
    val hair = Color(0xFF7A2F1A)
    val lips = Color(0xFFC22B45)
    private val curl = Color(0xFF97411F)
    private val dress = Color(0xFF0E5A4A)
    private val glitter = Color(0xFF5FE0BE)
    private val shade = Color(0xFFC98A5E)

    private fun part(color: Color, data: String) = HostArt.Part(hostPath(data), color)
    private fun oval(color: Color, x: Float, y: Float, rx: Float, ry: Float) =
        HostArt.Part(Path().apply { addOval(androidx.compose.ui.geometry.Rect(x - rx, y - ry, x + rx, y + ry)) }, color)

    /** The long hair falls behind the shoulders. */
    val behind = listOf(
        part(hair, "M22 40 C14 52 22 60 15 72 C9 84 17 92 24 96 L76 96 C84 92 91 84 85 72 C78 60 86 52 78 40 C76 16 66 5 50 5 C34 5 24 16 22 40 Z"),
        part(curl, "M20 58 C15 68 24 76 17 88 C22 94 30 92 30 84 C31 72 24 68 26 56 Z"),
        part(curl, "M80 58 C85 68 76 76 83 88 C78 94 70 92 70 84 C69 72 76 68 74 56 Z"),
    )

    val body = listOf(
        part(HostArt.skin, "M10 98 C2 102 0 110 0 120 L100 120 C100 110 98 102 90 98 L80 90 L20 90 Z"),
        part(dress, "M20 96 C26 104 38 104 50 98 C62 104 74 104 80 96 L86 120 L14 120 Z"),
    )

    /** Neck, shoulders, the edge of the dress with its glitter, and the earrings. */
    val below = listOf(
        part(HostArt.skin, "M10 100 C10 86 22 82 40 77 L60 77 C78 82 90 86 90 100 Z"),
        part(shade, "M42 62 L58 62 L60 78 L50 83 L40 78 Z"),
        part(dress, "M18 92 C26 101 38 101 50 95 C62 101 74 101 82 92 L86 104 L14 104 Z"),
        part(glitter, "M18 92 C26 101 38 101 50 95 C62 101 74 101 82 92 L82.6 93.8 C74 103 62 103 50 97 C38 103 26 103 17.4 93.8 Z"),
        oval(glitter, 30f, 102f, 1.1f, 1.1f), oval(glitter, 42f, 104f, 0.9f, 0.9f), oval(glitter, 57f, 103f, 1.1f, 1.1f), oval(glitter, 70f, 101f, 0.9f, 0.9f),
        oval(Color(0xFFD99A6C), 26.8f, 45f, 3.2f, 5f),
        oval(Color(0xFFD99A6C), 73.2f, 45f, 3.2f, 5f),
        oval(Gold, 26.4f, 54f, 2.3f, 3.4f),
        oval(Gold, 73.6f, 54f, 2.3f, 3.4f),
    )

    val face = listOf(
        part(hair, "M24 48 C19 22 31 5 52 5 C73 5 82 22 76 48 C74 36 70 29 60 24 C52 31 36 32 30 34 C26 38 26 42 24 48 Z"),
        part(curl, "M60 24 C52 31 36 32 30 34 C38 28 48 24 54 14 C56 18 58 21 60 24 Z"),
        oval(Color.White, 40f, 44f, 6f, 4.8f),
        oval(Color.White, 60f, 44f, 6f, 4.8f),
        oval(Color(0xFF2E7D5B), 42f, 44.4f, 3f, 3f),
        oval(Color(0xFF2E7D5B), 62f, 44.4f, 3f, 3f),
        oval(Color(0xFF14110F), 42f, 44.4f, 1.5f, 1.5f),
        oval(Color(0xFF14110F), 62f, 44.4f, 1.5f, 1.5f),
        oval(Color.White, 43f, 43.2f, 0.7f, 0.7f),
        oval(Color.White, 63f, 43.2f, 0.7f, 0.7f),
        part(Color(0xFF3E8F78), "M33.5 43 C34.5 38 46 38 46.5 43 C43 40.6 37 40.6 33.5 43 Z"),
        part(Color(0xFF3E8F78), "M53.5 42.5 C54.5 37.5 66 37.5 66.5 42.5 C63 40 57 40 53.5 42.5 Z"),
        // Lashes, and a little colour on the cheeks.
        part(Color(0xFF14110F), "M33 43.6 L29.8 40.6 L34.6 41.6 Z M67 43 L70.4 39.8 L65.4 41 Z"),
        oval(Color(0x40E0566A), 34f, 54f, 5f, 3f),
        oval(Color(0x40E0566A), 66f, 54f, 5f, 3f),
        part(shade, "M50 46 L47.4 54 L52.6 54 Z"),
    )

    val above = listOf(
        part(lips, "M37.5 60.4 C42 57.4 47 56.6 51 58.6 C55 56.6 60 57.4 64.5 60.4 C60 61.8 42 61.8 37.5 60.4 Z"),
        part(Color.White, "M42 61 L60 61 L59 63 L43 63 Z"),
        part(Gold, "M50 86 L46.6 90 L50 95 L53.4 90 Z"),
        part(Color(0xFFFFD77D), "M39 79 C42 85 46 87 50 87.4 C54 87 58 85 61 79 L60 78.4 C57 84 54 85.8 50 86.2 C46 85.8 43 84 40 78.4 Z"),
    )
}

private object HostArt {
    class Part(val path: Path, val color: Color)

    val skin = Color(0xFFE8AD7E)
    val hair = Color(0xFF2B1D16)
    val mouth = Color(0xFF4A1218)
    private val shade = Color(0xFFC98A5E)
    private val lapel = Color(0xFF2A0A13)

    private fun part(color: Color, data: String) = Part(hostPath(data), color)
    private fun oval(color: Color, x: Float, y: Float, rx: Float, ry: Float) =
        Part(Path().apply { addOval(androidx.compose.ui.geometry.Rect(x - rx, y - ry, x + rx, y + ry)) }, color)

    val shine = hostPath("M38 17 C46 12 58 12 66 19")

    /** Shoulders and arms down to the desk. */
    val body = listOf(
        part(Color(0xFF641127), "M4 100 C-3 104 -4 112 -4 120 L104 120 C104 112 103 104 96 100 L90 86 L10 86 Z"),
        part(Color(0xFF7A1730), "M14 92 L86 92 L84 120 L16 120 Z"),
        part(Color(0xFFF7F3E8), "M44 96 L56 96 L55 120 L45 120 Z"),
        part(lapel, "M36 92 L50 120 L45 120 L30 96 Z"),
        part(lapel, "M64 92 L50 120 L55 120 L70 96 Z"),
    )

    /** One hand, resting on the edge of the desk; the other one is its mirror image. */
    val hand = listOf(
        part(Color(0xFFF7F3E8), "M12 111 L30 111 L30 116 L12 116 Z"),
        part(skin, "M14 114 C14 111 28 111 30 114 L31 119 C31 122 27 122 26 120 C25 123 21 123 20 120.5 C18 123 14 122 14 119 Z"),
    )

    val desk = listOf(
        part(Color(0xFFF0AB2E), "M-6 116 L106 116 L109 123 L-9 123 Z"),
        part(Color(0xFF4A3A1C), "M-4 123 L104 123 L97 168 L3 168 Z"),
        part(Color(0xFF2E2412), "M2 127 L98 127 L92.5 164 L7.5 164 Z"),
        part(Color(0xFFFFD77D), "M-6 116 L106 116 L106.5 117.6 L-6.5 117.6 Z"),
    )

    /** Jacket, shirt, neck and ears. */
    val below = listOf(
        part(Color(0xFF7A1730), "M4 100 C4 84 14 80 36 76 L64 76 C86 80 96 84 96 100 Z"),
        part(Color(0xFFF7F3E8), "M37 75 L63 75 L50 100 Z"),
        part(lapel, "M37 75 L30 82 L38 86 L48 100 L50 100 L40 78 Z"),
        part(lapel, "M63 75 L70 82 L62 86 L52 100 L50 100 L60 78 Z"),
        part(shade, "M41 62 L59 62 L61 78 L50 84 L39 78 Z"),
        oval(Color(0xFFD99A6C), 26.5f, 45f, 4f, 6f),
        oval(Color(0xFFD99A6C), 73.5f, 45f, 4f, 6f),
    )

    /** Hair, eyes and nose. */
    val face = listOf(
        part(hair, "M25 44 C22 22 32 8 54 8 C72 8 79 22 75 44 L71 44 L71 34 C70 27 66 25 60 25 C50 26 42 24 36 21 C33 26 30 30 29 36 L29 44 Z"),
        oval(Color.White, 40f, 44f, 6f, 4.6f),
        oval(Color.White, 60f, 44f, 6f, 4.6f),
        oval(hair, 42f, 44.6f, 2.7f, 2.7f),
        oval(hair, 62f, 44.6f, 2.7f, 2.7f),
        part(shade, "M33.5 43.5 C34 38 46 38 46.5 43.5 Z"),
        part(shade, "M53.5 42.5 C54 38 66 38 66.5 42.5 Z"),
        part(shade, "M50 44 L46 54 L54 54 Z"),
    )

    /** Teeth with a golden one, moustache and bow tie. */
    val above = listOf(
        part(Color.White, "M39.5 60 L62.5 60 L61 63.6 L41 63.6 Z"),
        part(Gold, "M54 60 L58 60 L58 63.6 L54 63.6 Z"),
        part(hair, "M50 56 C44 53 38 57 32 62 C40 63 46 62 50 59.5 C54 62 60 63 68 62 C62 57 56 53 50 56 Z"),
        part(Gold, "M50 80 L37 74 L37 87 Z M50 80 L63 74 L63 87 Z"),
        oval(Color(0xFFE09A20), 50f, 80.5f, 3f, 3f),
    )
}

/* ---------------------------------------------------------------- lobby */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lobby(
    view: QuizView,
    address: String?,
    sound: Boolean,
    onSound: () -> Unit,
    music: Boolean,
    onMusic: () -> Unit,
    onSettings: (QuizSettings) -> Unit,
    onStart: () -> Unit,
    onTeam: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClose: () -> Unit,
    self: QuizPlayer?,
    ownName: String,
    onJoin: (String) -> Unit,
    said: String?,
    voice: Boolean,
    onVoice: () -> Unit,
    board: (Int) -> List<QuizBest>,
) {
    if (LocalTallStage.current) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) { JoinCode(address, 300) }
                if (self == null) SelfJoin(ownName, onJoin)
                LobbySettings(view, self, said, voice, onVoice, sound, onSound, music, onMusic, onSettings, onTeam, onRemove, board)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StartPill(view, onStart)
                Pill("Schließen", onClick = onClose)
            }
        }
        return
    }
    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 44.dp), horizontalArrangement = Arrangement.spacedBy(52.dp)) {
        Column(
            Modifier.width(440.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) { JoinCode(address, 356) }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StartPill(view, onStart)
                Spacer(Modifier.weight(1f))
                Pill("Schließen", onClick = onClose)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                LobbySettings(view, self, said, voice, onVoice, sound, onSound, music, onMusic, onSettings, onTeam, onRemove, board)
            }
        }
    }
}

@Composable
private fun StartPill(view: QuizView, onStart: () -> Unit) {
    Box(Modifier.alpha(if (view.players.isEmpty()) 0.4f else 1f)) {
        Pill("Los geht's!", strong = true, large = true, start = true) { if (view.players.isNotEmpty()) onStart() }
    }
}

@Composable
internal fun JoinCode(address: String?, size: Int, title: @Composable () -> Unit = { Logo(GameLogo.QUIZ, 340) }) {
    title()
    if (address == null) {
        ShowText("Das Spiel konnte im Netzwerk nicht starten. Schließ es und versuch es noch einmal.", 20, color = Soft, align = TextAlign.Center)
    } else {
        Box(Modifier.size(size.dp).background(GoldBrush, RoundedCornerShape(26.dp)).padding(10.dp)) { QuizCode(address, Modifier) }
        ShowText("Scannen und mitspielen!", 25, weight = FontWeight.Bold)
        ShowText(address.removePrefix("http://"), 21, color = Gold, weight = FontWeight.SemiBold)
        ShowText(QuizWifiHint, 16, color = Soft, align = TextAlign.Center)
    }
}

/** For whoever holds the phone the game runs on. */
@Composable
private fun SelfJoin(ownName: String, onJoin: (String) -> Unit) {
    var name by remember { mutableStateOf(ownName) }
    Block("Auf diesem Handy mitspielen") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).background(Raised, CircleShape).padding(horizontal = 24.dp, vertical = 15.dp)) {
                if (name.isEmpty()) ShowText("Dein Name", 22, color = Soft)
                BasicTextField(
                    name, { name = it.take(QuizGame.MAX_NAME) }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(color = Light, fontSize = 22.sp), cursorBrush = SolidColor(Gold),
                )
            }
            Pill("Mitspielen", strong = true) { if (name.isNotBlank()) onJoin(name) }
        }
    }
}

private val Topics = listOf("Mitspieler", "Runde", "Spielarten", "Fragen", "Showmaster")

/** One topic at a time, with room around everything; what is set shows at a glance above it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
@Suppress("LongParameterList")
private fun LobbySettings(
    view: QuizView, self: QuizPlayer?, said: String?, voice: Boolean, onVoice: () -> Unit, sound: Boolean, onSound: () -> Unit, music: Boolean, onMusic: () -> Unit,
    onSettings: (QuizSettings) -> Unit, onTeam: (String) -> Unit, onRemove: (String) -> Unit, board: (Int) -> List<QuizBest>,
) {
    val s = view.settings
    var topic by remember { mutableStateOf(0) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Topics.forEachIndexed { i, name -> Pill(if (i == 0 && view.players.isNotEmpty()) "$name  ${view.players.size}" else name, i == topic) { topic = i } }
    }
    when (topic) {
        0 -> {
            Everybody(view, self, onTeam, onRemove)
            if (s.tone != null) Block("Wer führt durch die Show?") { Choices(VoicePeople.mapIndexed { i, name -> i to name }, voicePerson()) { chooseVoicePerson(it) } }
            val alucard = view.players.any { it.bot }
            Switch("🧛 Alucard spielt mit", "Allein ist er immer dabei.", alucard) { onSettings(s.copy(bot = !alucard)) }
            Block("Teams") { Choices(listOf(0 to "Jeder für sich", 2 to "2 Teams", 3 to "3 Teams", 4 to "4 Teams"), if (s.teams) s.teamCount else 0) { onSettings(s.copy(teams = it > 0, teamCount = it.coerceAtLeast(2))) } }
            if (s.teams) ShowText("Es zählt der Schnitt aller Punkte im Team. $QuizTeamHint", 18, color = Soft)
            if (said != null) HostSays(said, 230)
        }
        1 -> {
            Block("Wie viele Fragen?") { Choices(listOf<Int?>(5, 10, 15, 20, 0).map { it to if (it == 0) "Nur Finale" else "$it" }, s.rounds.takeIf { s.minutes == 0 }) { onSettings(s.copy(rounds = it ?: s.rounds, minutes = 0)) } }
            if (s.rounds == 0 && s.minutes == 0) ShowText("Alle starten mit ${QuizGame.ONLY_FINALE} Punkten, und der Zufall sucht das Finale aus. Dafür braucht es mindestens zwei.", 18, color = Soft)
            Block("Oder nach Zeit, mit Bestenliste") { Choices(QuizBoard.MINUTES.map { it to "$it Minuten" }, s.minutes) { onSettings(s.copy(minutes = it)) } }
            Block("Zeit pro Frage") { Choices(listOf(10, 20, 30).map { it to "$it Sekunden" }, s.seconds) { onSettings(s.copy(seconds = it)) } }
            if (s.minutes > 0) {
                if (QuizBoard.counts(s)) board(s.minutes).takeIf { it.isNotEmpty() }?.let { Board(it, emptyList(), s.minutes, Modifier.fillMaxWidth()) }
                else ShowText("Auf die Bestenliste kommen nur Runden mit allen Kategorien und gemischter Schwierigkeit. Das Finale zählt dort nicht mit.", 18, color = Soft)
            }
        }
        2 -> {
            Switch("🧩 Zuordnen und Sortieren", "Paare finden, sortieren, heraussuchen, aussortieren. Ohne Zeitdruck.", s.forms) { onSettings(s.copy(forms = !s.forms)) }
            Switch("🎲 Sonderrunden", "Punkteklau, Turnier, Landkarte, Kopfgeld, Topf, Falle, Bombe, Wahr-oder-falsch-Rennen, Letzter steht, Größer oder kleiner, Glückskisten, Nebelfrage, Finde den Fehler, Rätselspaß, Bühne frei, Gegen den Strom, Aufholjagd, Alles oder nichts, Zocken oder Kneifen, „Wer von euch?“. Wann, weiß keiner.", s.surprises) { onSettings(s.copy(surprises = !s.surprises)) }
            Switch("🔢 Viele Schätzfragen", "Ganze Runden, in denen eine Zahl gesucht ist. Wer am nächsten dran ist, bekommt am meisten.", s.estimates) { onSettings(s.copy(estimates = !s.estimates)) }
            Switch("🃏 Joker", "Jeder bekommt am Anfang zwei von sechs, ausgelost, und spielt sie am Handy: 50:50, Rauswurf, Verdoppeln, Zweite Chance, Spion und Taschendieb.", s.jokers) { onSettings(s.copy(jokers = !s.jokers)) }
            Switch("🔴 Buzzer-Runden", "Immer wieder drei Fragen, bei denen der Schnellste am Handy buzzert und allein antwortet. Falsch kostet ${QuizGame.BUZZ_LOST} Punkte und sperrt auch noch für die nächste Frage.", s.buzzer) { onSettings(s.copy(buzzer = !s.buzzer)) }
            Switch("💣 Bombenrunde", "Eine eigene Runde zur Halbzeit: Aufgabe lösen, dann fliegt sie zufällig weiter. Bei wem sie hochgeht, der verliert ${QuizGame.BOMB} Punkte.", s.bomb) { onSettings(s.copy(bomb = !s.bomb)) }
            ShowText("🏁 Ein Finale kommt immer, und jedes Mal ein anderes: Die Kronjagd oder Alles oder nichts. In beiden geht es um Fragen.", 18, color = Soft)
        }
        3 -> {
            Block("Wie gut ist Alucard?") { Choices(listOf(0 to "Anfänger", 1 to "Ganz gut", 2 to "Besserwisser"), s.botSkill) { onSettings(s.copy(botSkill = it)) } }
            Block("Schwierigkeit") { Choices(listOf("Gemischt", "Leicht", "Mittel", "Schwer").mapIndexed { i, name -> i to name }, s.level) { onSettings(s.copy(level = it)) } }
            if (QuizSongs.modes.isNotEmpty()) Modes(s, onSettings)
            QuizSongs.missing?.let { ShowText("🎵 Keine Musikrunde: $it", 18, color = Soft) }
            Block("Kategorien") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill("Alle", s.categories.isEmpty()) { onSettings(s.copy(categories = emptySet())) }
                    QuizSongs.categories.forEach { category ->
                        val on = category in s.categories
                        Pill(category, on) { onSettings(s.copy(categories = if (on) s.categories - category else s.categories + category)) }
                    }
                }
            }
        }
        else -> {
            Block("Wie redet er?") { Choices(QuizTone.entries.map<QuizTone, Pair<QuizTone?, String>> { it to it.label } + (null to "Gar nicht"), s.tone) { onSettings(s.copy(tone = it)) } }
            if (s.tone != null) Switch("Stimme", voiceState() ?: "Die Sprüche werden vorgelesen. Sonst stehen sie nur da.", voice, onVoice)
            if (s.tone != null && VoicePeople.isNotEmpty()) Block("Showmaster") { Choices(VoicePeople.mapIndexed { i, name -> i to name }, voicePerson()) { chooseVoicePerson(it) } }
            if (s.tone != null && voice && VoiceStyles.isNotEmpty()) Block("Welche Stimme?") { Choices(VoiceStyles.mapIndexed { i, name -> i to name }, voiceStyle()) { chooseVoiceStyle(it) } }
            Switch("Musik", "Läuft leise im Hintergrund.", music, onMusic)
            Switch("Töne", "Uhr, Gong und Fanfare.", sound, onSound)
        }
    }
}

/** Everyone who is here, and what the leader can do about it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Everybody(view: QuizView, self: QuizPlayer?, onTeam: (String) -> Unit, onRemove: (String) -> Unit) {
    if (view.players.isEmpty()) return ShowText("Scannt den Code und gebt euren Namen ein. Jeder bekommt eine eigene Figur und kann sie am Handy tauschen.", 22, color = Soft)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        view.players.forEach { player ->
            Column(
                Modifier.popIn(player.id).alpha(if (player.away) 0.45f else 1f).width(164.dp).background(Panel, RoundedCornerShape(22.dp)).padding(vertical = 16.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Avatar(player, 80)
                ShowText(player.name, 21, weight = FontWeight.Bold, lines = 1)
                ShowText(if (player.away) "nicht verbunden" else QuizFaces.title(player.avatar), 14, color = Soft, align = TextAlign.Center, lines = 2)
                if (player.id == view.leader) ShowText("👑 Spielleiter", 15, color = Gold, weight = FontWeight.SemiBold)
                if (view.settings.teams) Tag(QuizTeams.title(player.team), QuizTeams.color(player.team)) { onTeam(player.id) }
                if (player.id != self?.id) ShowText("Entfernen", 14, Modifier.press(CircleShape) { onRemove(player.id) }.padding(horizontal = 8.dp, vertical = 3.dp), color = Soft)
            }
        }
    }
}

/* ---------------------------------------------------------------- the questions */

/** Everything stands still, and the question is covered, so nobody gets more time to think. */
@Composable
private fun Pause(view: QuizView, address: String?, said: String?, onResume: () -> Unit, onStop: () -> Unit) {
    val tall = LocalTallStage.current
    val names = view.missing.joinToString(", ") { it.name }
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
        if (view.goesOnAt != null) {
            // Read by the clock, so the number changes without the game having to do anything.
            var count by remember { mutableStateOf(view.countdown(System.currentTimeMillis()) ?: 0) }
            LaunchedEffect(view.goesOnAt) {
                while (true) {
                    count = view.countdown(System.currentTimeMillis()) ?: 0
                    delay(100)
                }
            }
            ShowText("Alle da!", if (tall) 40 else 52, color = Light, weight = FontWeight.Bold)
            ShowText("$count", if (tall) 150 else 220, Modifier.popIn("go$count"), color = Gold, weight = FontWeight.Black)
            return@Column
        }
        ShowText("Pause", if (tall) 72 else 96, color = Gold, weight = FontWeight.Black)
        val code: @Composable () -> Unit = {
            if (address != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.size((if (tall) 210 else 320).dp).background(GoldBrush, RoundedCornerShape(26.dp)).padding(12.dp)) { QuizCode(address, Modifier) }
                ShowText("Schnell zurück: Code scannen.\nPlatz und Punkte bleiben.", if (tall) 22 else 30, color = Light, weight = FontWeight.SemiBold)
            }
        }
        if (names.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { view.missing.take(5).forEach { Avatar(it, 92) } }
            ShowText("Wir warten auf $names. Sobald alle zurück sind, geht es weiter.", 28, color = Light, align = TextAlign.Center)
            code()
            if (said != null) HostSays(said, 170)
        } else {
            view.players.firstOrNull { it.id == view.pausedBy }?.let { who ->
                Avatar(who, 92)
                ShowText("${who.name} hat angehalten.", 28, color = Light, align = TextAlign.Center)
            }
            code()
        }
        Pill(if (names.isEmpty()) "Weiter" else "Ohne $names weitermachen", strong = true, large = true, start = true, onClick = onResume)
        Pill("Runde abbrechen", onClick = onStop)
    }
}

@Composable
private fun Announcement(view: QuizView, rounds: Int, said: String?) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
        ShowText(questionOf(view, rounds), 34, Modifier.popIn("n${view.round}"), color = Soft, weight = FontWeight.SemiBold)
        ShowText(view.category, if (LocalTallStage.current) 62 else 104, Modifier.popIn("c${view.round}", 3), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
        view.part?.let { (at, of) -> ShowText("Runde $at von $of", if (LocalTallStage.current) 24 else 34, Modifier.popIn("p${view.round}", 5), color = Light, weight = FontWeight.Bold) }
        view.task?.let {
            ShowText(it.form.title, if (LocalTallStage.current) 40 else 60, Modifier.popIn("f${view.round}", 6), weight = FontWeight.Black, align = TextAlign.Center)
            ShowText(it.form.how, if (LocalTallStage.current) 24 else 32, Modifier.popIn("h${view.round}", 9), color = Soft, align = TextAlign.Center)
        }
        val special = if (view.double) "Letzte Frage: Sie zählt doppelt!" else view.specialText
        if (special.isNotEmpty()) {
            ShowText(
                special, 34,
                Modifier.popIn("d${view.round}", 8).background(GoldBrush, CircleShape).padding(horizontal = 34.dp, vertical = 14.dp),
                color = Ink, weight = FontWeight.Bold,
            )
        }
        if (view.settings.tone != null) { if (said != null) HostSays(said, if (LocalTallStage.current) 250 else 400) else ShowHost(null, Modifier.height(if (LocalTallStage.current) 250.dp else 400.dp).aspectRatio(HOST_SHAPE, matchHeightConstraintsFirst = true)) }
    }
}

/** Which question it is, and how long the round still goes when it is played by time. */
@Composable
private fun questionOf(view: QuizView, rounds: Int): String {
    if (rounds > 0) return "Frage ${view.round + 1} von $rounds"
    var minutes by remember { mutableStateOf(0L) }
    LaunchedEffect(view.playUntil, view.round) {
        while (true) {
            minutes = (view.playLeft(System.currentTimeMillis()) + 59_999) / 60_000
            delay(1_000)
        }
    }
    return "Frage ${view.round + 1}" + if (minutes > 0) " · noch $minutes Min." else ""
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Question(view: QuizView, rounds: Int, onPause: () -> Unit, onNext: () -> Unit, onStop: () -> Unit, self: QuizPlayer?, onAnswer: (Int) -> Unit, onGuess: (Long) -> Unit, onSolve: (List<Int>) -> Unit, said: String?) {
    val revealed = view.phase == QuizPhase.REVEAL
    val tall = LocalTallStage.current
    val main: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(if (tall) 16.dp else 20.dp)) {
            // Chance has the line at the top for as long as it has something to say.
            val fate = view.fate?.let { if (revealed) it.result.isNotEmpty() else view.played.isEmpty() } == true
            FlowRow(horizontalArrangement = if (tall) Arrangement.spacedBy(16.dp) else Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), modifier = Modifier.fillMaxWidth().alpha(if (fate) 0f else 1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ShowText(questionOf(view, rounds), 24, weight = FontWeight.Bold)
                ShowText(view.category, 24, color = Gold, weight = FontWeight.SemiBold)
                view.specialText.takeIf { it.isNotEmpty() }?.let { ShowText(it.substringBefore(':').substringBefore('?'), 21, color = Soft, weight = FontWeight.SemiBold) }
                if (view.times > 1) ShowText("zählt doppelt", 19, Modifier.background(GoldBrush, CircleShape).padding(horizontal = 16.dp, vertical = 5.dp), color = Ink, weight = FontWeight.Bold)
            }
            val info = if (revealed) view.choices.getOrNull(view.rightChoice ?: -1)?.takeIf { !view.voting }?.let { QuizInfo.of(view.question, it) } else null
            if (!tall) {
                val host = said.takeIf { revealed }
                val size = if (view.question.length > 180) 38 else if (view.question.length > 110) 46 else if (view.question.length > 60) 56 else 68
                val beside = host != null || info != null
                ShowText(
                    if (view.special == QuizSpecial.FOG && !revealed) throughFog(view) else view.question, if (beside) (size * 0.62f).toInt() else size,
                    Modifier.fillMaxWidth().popIn("q${view.round}"), color = if (beside) Soft else Light, weight = FontWeight.Bold, align = TextAlign.Center,
                )
                // In the middle what there is to see, and once the answer is out what there is to say about it.
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally)) {
                    if (host != null) Bubble(host, if (host.length < 70) 36 else 29, Modifier.weight(1f, fill = false))
                    if (view.clip?.picture == true) Still(view, revealed, Modifier.fillMaxHeight())
                    if (info != null) GoodToKnow(info, QuizInfo.source(view.question), Modifier.weight(1f, fill = false).widthIn(max = 720.dp))
                }
            }
            if (tall) Row((if (tall) Modifier.heightIn(min = 190.dp) else Modifier.weight(1f)).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tall) 20.dp else 36.dp)) {
                val host = said.takeIf { revealed }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val size = if (tall) (if (view.question.length > 70) 28 else 34) else if (view.question.length > 110) 38 else if (view.question.length > 60) 45 else 54
                    ShowText(if (view.special == QuizSpecial.FOG && !revealed) throughFog(view) else view.question, if (host != null) (size * 0.62f).toInt() else size, Modifier.popIn("q${view.round}"), color = if (host != null) Soft else Light, weight = FontWeight.Bold)
                    // The answer is out: now the host has the floor.
                    if (host != null) Bubble(host, 23)
                }
                if (view.clip?.picture == true) Still(view, revealed, Modifier.weight(if (tall) 1.2f else 1f))
                if (view.settings.tone == null && !view.relaxed) Clock(view, revealed, if (tall) 128 else 190)
                // He stands there all the time, with the clock on the front of his desk.
                else if (view.settings.tone != null) ShowHost(host, (if (tall) Modifier.height(230.dp) else Modifier.fillMaxHeight()).aspectRatio(HOST_SHAPE, matchHeightConstraintsFirst = true)) {
                    if (revealed) ShowText("A", if (tall) 34 else 58, color = Gold, weight = FontWeight.Black) else if (view.relaxed) ShowText("🧩", if (tall) 34 else 58) else Clock(view, false, if (tall) 62 else 104)
                }
            }
            val perRow = if (tall) 1 else 2
            if (revealed && tall) NextIn(view, rounds, Modifier.fillMaxWidth())
            if (info != null && tall) GoodToKnow(info, QuizInfo.source(view.question), Modifier.fillMaxWidth())
            view.task?.let { TaskBoard(view, it, revealed, self, onSolve) }
            view.estimate?.let { Guesses(view, it, revealed, self, onGuess) }
            view.choices.chunked(perRow).forEachIndexed { row, part ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    part.forEachIndexed { column, text ->
                        val index = row * perRow + column
                        val open = self != null && self.choice == null && !revealed
                        Answer(view, index, text, revealed, self?.choice == index, if (open) ({ onAnswer(index) }) else null, Modifier.weight(1f).popIn("a${view.round}", index + 2))
                    }
                }
            }
            val buttons: @Composable (Modifier) -> Unit = { place ->
                FlowRow(place, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (view.mayPass && self != null && self.choice == null && !revealed) Pill("🐔 Kneifen") { onAnswer(QuizGame.PASS) }
                    // Not one alone for all the others: how many want it stands beside it.
                    val may = view.screenDecides(self)
                    if (may) Pill((if (revealed) "Weiter" else "Auflösen") + if (view.skipsNow.isEmpty()) "" else " ${view.skipsNow.size}/${view.skipsNeeded}", start = true, onClick = onNext)
                    else if (view.skipsNow.isNotEmpty()) ShowText("${view.skipsNow.size} von ${view.skipsNeeded} wollen weiter", 19, color = Soft)
                    Pill("Pause", start = !may, onClick = onPause)
                    Pill("Runde abbrechen", onClick = onStop)
                }
            }
            if (tall) buttons(Modifier) else {
                // The stage: he on the left with the clock on his desk, the candidates beside him behind theirs.
                // The corner on the right belongs to the code for whoever drops out.
                Row(Modifier.fillMaxWidth().height(232.dp).padding(end = 104.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    if (view.settings.tone != null) ShowHost(said.takeIf { revealed }, Modifier.fillMaxHeight().aspectRatio(HOST_SHAPE, matchHeightConstraintsFirst = true)) {
                        if (revealed) ShowText("A", 38, color = Gold, weight = FontWeight.Black) else if (view.relaxed) ShowText("🧩", 38) else Clock(view, false, 74)
                    } else if (!view.relaxed) Clock(view, revealed, 170)
                    Desks(view, Modifier.weight(1f).fillMaxHeight()) { deskOf(view, it) }
                    Column(Modifier.width(210.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (revealed) NextIn(view, rounds, Modifier.fillMaxWidth())
                        buttons(Modifier)
                    }
                }
            }
        }
    }
    if (tall) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            main(Modifier.fillMaxWidth())
            Ranking(view, revealed, Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 44.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            main(Modifier.weight(1f).fillMaxHeight())
        }
    }
    if (revealed && view.players.any { it.choice == view.rightChoice }) Confetti("r${view.round}")
}

/** A number to guess: first only the call to guess, then the right number and who was how close. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Guesses(view: QuizView, estimate: QuizEstimate, revealed: Boolean, self: QuizPlayer?, onGuess: (Long) -> Unit) {
    val tall = LocalTallStage.current
    if (!revealed) {
        if (self != null && self.guess == null) {
            var typed by remember(view.round) { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f).background(Raised, CircleShape).padding(horizontal = 24.dp, vertical = 15.dp)) {
                    if (typed.isEmpty()) ShowText("Deine Zahl", 24, color = Soft)
                    BasicTextField(
                        typed, { text -> typed = text.filter(Char::isDigit).take(9) }, Modifier.fillMaxWidth(), singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        textStyle = TextStyle(color = Light, fontSize = 24.sp), cursorBrush = SolidColor(Gold),
                    )
                }
                Pill("Schätzen", strong = true) { typed.toLongOrNull()?.let(onGuess) }
            }
        } else {
            ShowText("Tippt eure Zahl am Handy ein. Wer am nächsten dran ist, bekommt am meisten.", if (tall) 24 else 30, color = Gold, weight = FontWeight.SemiBold)
        }
        return
    }
    ShowText(estimate.written(estimate.number), if (tall) 54 else 76, Modifier.popIn("n${view.round}", 2), color = Gold, weight = FontWeight.Black)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        view.players.filter { it.guess != null }.sortedBy { kotlin.math.abs(it.guess!! - estimate.number) }.take(if (tall) 8 else 10).forEachIndexed { place, player ->
            Row(
                Modifier.popIn("g${view.round}", place + 4).background(if (place == 0) GoldBrush else SolidColor(Raised), CircleShape).padding(horizontal = 18.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FaceText(player.avatar, player.name, 21, color = if (place == 0) Ink else Light)
                ShowText(estimate.written(player.guess!!), 21, color = if (place == 0) Ink else Gold, weight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answer(view: QuizView, index: Int, text: String, revealed: Boolean, own: Boolean, onClick: (() -> Unit)?, modifier: Modifier) {
    val tall = LocalTallStage.current
    val right = revealed && index == view.rightChoice
    val scale by animateFloatAsState(if (right) 1.06f else 1f, spring(0.45f, Spring.StiffnessLow), label = "right")
    val chosen = if (revealed) view.players.filter { it.choice == index } else emptyList()
    // Somebody fell for it: that one stays well visible, in red and with the names.
    val missed = revealed && !right && !view.voting && chosen.isNotEmpty()
    val fade by animateFloatAsState(if (revealed && !right && !missed && !view.voting) 0.28f else 1f, tween(350), label = "wrong")
    val color = if (right && !view.voting) Color(0xFF12935A) else if (missed) Color(0xFFB02A37) else if (revealed && !view.voting) Color(0xFF3A3A42) else AnswerColors[index]
    Row(
        modifier.scale(scale).alpha(fade).then(if (onClick != null) Modifier.press(RoundedCornerShape(26.dp), onClick = onClick) else Modifier).heightIn(min = if (tall) 92.dp else 124.dp)
            .background(Brush.verticalGradient(listOf(color, color.copy(red = color.red * 0.72f, green = color.green * 0.72f, blue = color.blue * 0.72f))), RoundedCornerShape(26.dp))
            .border(if (right) 7.dp else if (own || missed) 4.dp else 2.dp, if (right) Color(0xFF6BFFB3) else if (missed) Color(0xFFFF7B86) else if (own) Light else Color(0x33FFFFFF), RoundedCornerShape(26.dp)).padding(horizontal = 24.dp, vertical = if (tall) 10.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(Modifier.size(60.dp).background(Color(0x40000000), CircleShape), contentAlignment = Alignment.Center) {
            ShowText(if (revealed && !view.voting) (if (right) "✓" else "✕") else "ABCD"[index].toString(), 30, color = Color.White, weight = FontWeight.Black)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ShowText(text, if (tall) 27 else if (right) 40 else 32, color = Color.White, weight = if (right) FontWeight.Black else FontWeight.Bold)
            // Who chose this one.
            if (chosen.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (view.voting) ShowText("${chosen.size} ×", 25, color = Color.White, lines = 1)
                // With names as long as there is room for them.
                val named = if (tall) 3 else 4
                chosen.take(if (chosen.size > named) 8 else named).forEach { p ->
                    Row(Modifier.background(Color(0x47000000), CircleShape).padding(end = if (chosen.size > named) 0.dp else 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FacePicture(p.avatar, if (chosen.size > named) 46 else 54)
                        if (chosen.size <= named) ShowText(p.name, 22, color = Color.White, weight = FontWeight.SemiBold, lines = 1)
                    }
                }
                if (chosen.size > 8) ShowText("+${chosen.size - 8}", 25, color = Color.White, lines = 1)
            } else if (right && !view.voting) ShowText("Das wusste niemand", 21, color = Color.White)
        }
        if (right && !view.voting || missed) ShowText(if (right) "RICHTIG" else "FALSCH", if (tall) 17 else 22, Modifier.background(if (right) Color(0xFF6BFFB3) else Color(0xFFFF7B86), CircleShape).padding(horizontal = 16.dp, vertical = 6.dp), color = Ink, weight = FontWeight.Black, lines = 1)
    }
}

/** The game goes on by itself: how long until it does. */
@Composable
private fun NextIn(view: QuizView, rounds: Int, modifier: Modifier) {
    var left by remember(view.round) { mutableStateOf(view.revealMs) }
    LaunchedEffect(view.endsAt) {
        while (true) {
            left = view.left(System.currentTimeMillis())
            delay(50)
        }
    }
    Row(modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        ShowText(if (view.round + 1 < rounds || rounds == 0 && !view.double) "Nächste Frage in ${(left + 999) / 1000}" else (if (view.finaleAhead) "Das Finale beginnt in " else "Siegerehrung in ") + (left + 999) / 1000, 19, color = Soft)
        Canvas(Modifier.weight(1f).height(8.dp)) {
            val corner = androidx.compose.ui.geometry.CornerRadius(this.size.height / 2)
            drawRoundRect(Raised, cornerRadius = corner)
            drawRoundRect(Gold, size = Size(this.size.width * (left / view.revealMs.toFloat()).coerceIn(0f, 1f), this.size.height), cornerRadius = corner)
        }
    }
}

/** The seconds left, in a ring that runs empty and beats at the end. */
@Composable
private fun Clock(view: QuizView, revealed: Boolean, size: Int) {
    var left by remember(view.round) { mutableStateOf(view.millis) }
    LaunchedEffect(view.endsAt, revealed) {
        while (!revealed) {
            left = view.left(System.currentTimeMillis())
            delay(50)
        }
    }
    val hot = left <= 5_000 && !revealed
    val beat = if (hot) 1f + 0.10f * ((left % 1000) / 1000f) else 1f
    val part = (left / view.millis.toFloat()).coerceIn(0f, 1f)
    Box(Modifier.size(size.dp).scale(beat).alpha(if (revealed) 0.25f else 1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val ring = this.size.minDimension * 0.09f
            drawCircle(Color(0xAA17140E))
            drawArc(Raised, 0f, 360f, false, style = Stroke(ring))
            drawArc(if (hot) Red else Gold, -90f, 360f * part, false, style = Stroke(ring, cap = StrokeCap.Round))
        }
        ShowText("${(left + 999) / 1000}", (size * 0.36f).toInt(), color = if (hot) Red else Light, weight = FontWeight.Black, align = TextAlign.Center)
    }
}

@Composable
internal fun Ranking(view: QuizView, revealed: Boolean, modifier: Modifier) {
    Column(modifier.background(Panel, RoundedCornerShape(28.dp)).border(2.dp, Gold.copy(alpha = 0.25f), RoundedCornerShape(28.dp)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // While people still answer, the list must not give away who is right.
        val shown = if (revealed) view else view.copy(players = view.players.map { it.copy(score = it.score - it.lastPoints) })
        if (view.settings.teams) {
            shown.teamRanking.forEach { team ->
                Row(Modifier.fillMaxWidth().background(QuizTeams.color(team), RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 10.dp)) {
                    ShowText(QuizTeams.title(team), 24, Modifier.weight(1f), color = Ink, weight = FontWeight.Bold)
                    ShowText("${shown.teamScore(team)}", 24, color = Ink, weight = FontWeight.Black)
                }
            }
        }
        ShowText(if (revealed) "Punktestand" else "${view.players.count { it.choice != null }} von ${view.players.size} haben geantwortet", 18, color = Soft)
        shown.ranking.take(if (view.settings.teams) 11 - view.teamRanking.size else 11).forEach { player ->
            val answered = player.choice != null
            Row(
                Modifier.fillMaxWidth().alpha(if (player.away) 0.3f else if (!revealed && !answered) 0.5f else 1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Avatar(player, 46, if (!revealed && answered) Green else Gold.copy(alpha = 0.4f))
                Column(Modifier.weight(1f)) {
                    ShowText(player.name, 21, weight = FontWeight.Bold, lines = 1)
                    if (revealed && player.lastPoints < 0) ShowText("−${-player.lastPoints}", 16, color = Red, weight = FontWeight.SemiBold)
                    if (revealed && player.lastPoints > 0) {
                        ShowText("+${player.lastPoints}" + if (player.streak > 1) "  🔥 ${player.streak}" else "", 16, color = Green, weight = FontWeight.SemiBold)
                    }
                }
                ShowText("${player.score}", 23, color = Gold, weight = FontWeight.Bold)
            }
        }
    }
}

/* ---------------------------------------------------------------- the end */

@OptIn(ExperimentalLayoutApi::class)
private val WinnerLines = listOf(
    "Verneigt euch!", "Das Wohnzimmer gehört jetzt dir.", "Bitte keine Autogramme vor dem Abwasch.", "Die anderen waren auch dabei.", "Heute darfst du es allen unter die Nase reiben.",
    "Ab jetzt nur noch mit Titel ansprechen!", "Legende. Zumindest bis zur nächsten Runde.", "Der Rest räumt auf!", "So sehen Sieger aus!", "Applaus, Applaus, Applaus!",
)

/** How long the light wanders from face to face before it stops. */
private const val SUSPENSE_MS = 2_500L

/** Rockets over the whole picture, one after the other, for as long as [ms]. */
@Composable
private fun Fireworks(key: Any, ms: Int, modifier: Modifier = Modifier) {
    class Burst(val at: Float, val x: Float, val y: Float, val size: Float, val color: Color, val turn: Float)
    val bursts = remember(key) {
        val dice = Random(key.hashCode())
        val colors = listOf(Gold, Color(0xFFFF6FB5), Color(0xFF6FD3FF), Color(0xFF7CF2A4), Color(0xFFFF8A5B), Color(0xFFC79BFF))
        List(ms / 420) { n -> Burst(n * 0.42f + dice.nextFloat() * 0.25f, 0.08f + dice.nextFloat() * 0.84f, 0.10f + dice.nextFloat() * 0.42f, 0.13f + dice.nextFloat() * 0.13f, colors[n % colors.size], dice.nextFloat() * 20f) }
    }
    val time = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { time.animateTo(ms / 1000f, tween(ms, easing = LinearEasing)) }
    Canvas(modifier.fillMaxSize()) {
        val now = time.value
        bursts.forEach { b ->
            val age = now - b.at
            val x = size.width * b.x
            if (age in -0.55f..0f) {
                // On its way up.
                val up = 1f + age / 0.55f
                drawCircle(b.color, size.height * 0.004f, Offset(x, size.height * (1f - (1f - b.y) * up)))
            } else if (age in 0f..1.5f) {
                val open = 1f - (1f - age / 1.5f) * (1f - age / 1.5f) * (1f - age / 1.5f)
                val fade = (1f - age / 1.5f).coerceIn(0f, 1f)
                repeat(22) { n ->
                    val way = Math.toRadians(n * 360.0 / 22 + b.turn)
                    val far = size.height * b.size * open * (if (n % 2 == 0) 1f else 0.68f)
                    drawCircle(
                        if (n % 4 == 0) Color.White.copy(alpha = fade) else b.color.copy(alpha = fade), size.height * 0.0055f * (0.4f + fade),
                        Offset(x + (kotlin.math.cos(way) * far).toFloat(), size.height * b.y + (kotlin.math.sin(way) * far).toFloat() + size.height * 0.07f * age * age),
                    )
                }
            }
        }
    }
}

/** Before the ranking comes the one it is about: a light that wanders over all faces, and then the whole screen for the winner. */
@Composable
private fun WinnerMoment(view: QuizView) {
    val top = view.ranking.firstOrNull() ?: return
    val winners = when {
        view.settings.teams -> view.teamRanking.firstOrNull()?.let { team -> view.ranking.filter { it.team == team } }.orEmpty().ifEmpty { listOf(top) }
        else -> view.ranking.filter { it.score == top.score }.take(4)
    }
    val everybody = remember { view.players.filter { !it.out }.take(12) }
    val suspense = everybody.size > 1
    var there by remember { mutableStateOf(true) }
    var known by remember { mutableStateOf(!suspense) }
    var lit by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val gone = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }
    val flash = remember { Animatable(0f) }
    val beat = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (suspense) {
            // Fast at first, then slower and slower.
            val until = System.currentTimeMillis() + SUSPENSE_MS
            var step = 70L
            while (System.currentTimeMillis() + step < until) {
                lit = (lit + 1) % everybody.size
                delay(step)
                step = (step * 1.13f).toLong()
            }
            lit = everybody.indexOfFirst { it.id == top.id }.coerceAtLeast(0)
            delay((until - System.currentTimeMillis()).coerceAtLeast(0))
            known = true
        }
        kotlinx.coroutines.coroutineScope {
            launch { flash.snapTo(1f); flash.animateTo(0f, tween(700)) }
            launch { turn.animateTo(80f, tween(9_000, easing = LinearEasing)) }
            launch { repeat(14) { beat.animateTo(1f, tween(290)); beat.animateTo(0f, tween(320)) } }
            delay(8_000)
            gone.animateTo(1f, tween(600))
        }
        there = false
    }
    if (!there) return
    val tall = LocalTallStage.current
    val line = remember { WinnerLines.random() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - gone.value }.background(Brush.radialGradient(listOf(Color(0xFF3A2A12), Stage))), contentAlignment = Alignment.Center) {
        if (!known) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(44.dp)) {
                ShowText("Und der Sieg geht an …", if (tall) 34 else 58, Modifier.popIn("s1"), color = Light, weight = FontWeight.Bold, align = TextAlign.Center)
                FlowRow(
                    Modifier.padding(horizontal = 40.dp), horizontalArrangement = Arrangement.spacedBy(if (tall) 14.dp else 26.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(20.dp),
                    maxItemsInEachRow = if (tall) 3 else 6,
                ) {
                    everybody.forEachIndexed { i, p ->
                        val on = i == lit
                        Box(Modifier.graphicsLayer { val s = if (on) 1.16f else 0.92f; scaleX = s; scaleY = s; alpha = if (on) 1f else 0.32f }) { Avatar(p, if (tall) 96 else 156, if (on) Gold else Color.Transparent) }
                    }
                }
            }
            return@Box
        }
        // Rays of light behind the head.
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = turn.value; scaleX = 1.6f; scaleY = 1.6f }) {
            val far = size.maxDimension
            for (i in 0 until 14) drawArc(Gold.copy(alpha = if (i % 2 == 0) 0.17f else 0.07f), i * 360f / 14, 13f, true, topLeft = Offset(center.x - far, center.y - far), size = Size(far * 2, far * 2))
        }
        Fireworks("winner", 8_000)
        Column(Modifier.padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 12.dp else 14.dp)) {
            ShowText(if (winners.size > 1 && !view.settings.teams) "UNENTSCHIEDEN" else "SIEGER DES ABENDS", if (tall) 26 else 40, Modifier.popIn("w1"), color = Light, weight = FontWeight.Bold, align = TextAlign.Center)
            Row(Modifier.popIn("w2", 1), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Bottom) {
                winners.take(4).forEach { w ->
                    val face = if (winners.size > 1) (if (tall) 90 else 170) else if (tall) 190 else 310
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // The crown falls onto the head.
                        ShowText("👑", face / 3, Modifier.graphicsLayer { translationY = -flash.value * 260f + this.size.height * 0.28f; rotationZ = flash.value * -30f })
                        Box(contentAlignment = Alignment.Center) {
                            Canvas(Modifier.size(face.dp)) { drawCircle(Brush.radialGradient(listOf(Gold.copy(alpha = 0.55f), Color.Transparent), radius = size.minDimension * (0.72f + 0.12f * beat.value)), size.minDimension * (0.72f + 0.12f * beat.value)) }
                            Box(Modifier.graphicsLayer { val s = 1f + 0.045f * beat.value; scaleX = s; scaleY = s }) { Avatar(w, face, Gold) }
                        }
                    }
                }
            }
            ShowText(if (view.settings.teams) QuizTeams.title(view.teamRanking.firstOrNull() ?: 0) else winners.joinToString(" & ") { it.name }, if (tall) 54 else if (winners.size > 1) 72 else 112, Modifier.popIn("w3", 5), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
            ShowText("${top.score} Punkte · ${top.right} richtig", if (tall) 21 else 32, Modifier.popIn("w5", 9), color = Light, weight = FontWeight.SemiBold, align = TextAlign.Center)
            ShowText(line, if (tall) 21 else 32, Modifier.popIn("w4", 15), color = Soft, align = TextAlign.Center)
        }
        Confetti("winner")
        Canvas(Modifier.fillMaxSize()) { if (flash.value > 0f) drawRect(Color.White.copy(alpha = flash.value * 0.85f)) }
    }
}

/** A step of the podium: with a top one can stand on, an edge that shines, and its number. */
@Composable
private fun Step(place: Int, modifier: Modifier) {
    val (light, dark) = listOf(Color(0xFFFFD873) to Color(0xFFB97A12), Color(0xFFE4E8F0) to Color(0xFF7D8494), Color(0xFFE7A673) to Color(0xFF8A4E26))[place]
    val shine = remember { Animatable(-0.4f) }
    LaunchedEffect(Unit) {
        delay(1_800L + place * 350L)
        repeat(6) {
            shine.snapTo(-0.4f)
            shine.animateTo(1.4f, tween(1_100, easing = LinearEasing))
            delay(3_200)
        }
    }
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val top = minOf(size.height * 0.4f, size.width * 0.11f)
            val lid = Path().apply { moveTo(size.width * 0.07f, 0f); lineTo(size.width * 0.93f, 0f); lineTo(size.width, top); lineTo(0f, top); close() }
            drawRect(Brush.verticalGradient(listOf(light, dark, dark.copy(red = dark.red * 0.5f, green = dark.green * 0.5f, blue = dark.blue * 0.5f)), top, size.height), Offset(0f, top), Size(size.width, (size.height - top).coerceAtLeast(0f)))
            drawPath(lid, Brush.verticalGradient(listOf(light, light.copy(alpha = 0.75f)), 0f, top))
            drawRect(Color.White.copy(alpha = 0.55f), Offset(0f, top), Size(size.width, 3f))
            clipRect(top = top) {
                val x = size.width * shine.value
                drawPath(Path().apply { moveTo(x, top); lineTo(x + size.width * 0.16f, top); lineTo(x - size.width * 0.04f, size.height); lineTo(x - size.width * 0.20f, size.height); close() }, Color.White.copy(alpha = 0.26f))
            }
        }
        ShowText("${place + 1}", if (place == 0) 96 else 76, Modifier.padding(top = 34.dp), color = Color(0xFF1D1400).copy(alpha = 0.82f), weight = FontWeight.Black)
    }
}

@Composable
private fun Podium(view: QuizView, book: PlayerBook?, said: String?, best: List<QuizBest>, fresh: List<QuizBest>, onAgain: () -> Unit, onLobby: () -> Unit, onClose: () -> Unit) {
    val ranking = view.ranking
    val tall = LocalTallStage.current
    var numbers by remember { mutableStateOf(false) }
    var fame by remember { mutableStateOf(false) }
    val key = PlayerBook.quiz(view.settings.categories)
    Column(Modifier.fillMaxSize().padding(horizontal = if (tall) 28.dp else 56.dp, vertical = 44.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp)) {
        val title = if (view.settings.teams) {
            val best = view.teamRanking
            if (best.size > 1 && view.teamScore(best[0]) == view.teamScore(best[1])) "Unentschieden!" else "${QuizTeams.title(best.firstOrNull() ?: 0)} gewinnt!"
        } else {
            ranking.firstOrNull()?.let { "${it.name} gewinnt!" } ?: "Fertig!"
        }
        ShowText(title, if (tall) 52 else 74, Modifier.popIn("title", 14), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (tall) 10.dp else 20.dp)) {
            // Second, first, third: the winner stands in the middle and comes last.
            listOf(Triple(1, 0.54f, 1_000L), Triple(0, 0.86f, 2_000L), Triple(2, 0.36f, 100L)).forEach { (place, height, wait) ->
                val player = ranking.getOrNull(place) ?: return@forEach
                val rise = remember { Animatable(0f) }
                val counted = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    // Everybody climbs up once the winner has had the moment.
                    delay(wait + if (view.players.size > 1) SUSPENSE_MS + 7_600 else 7_600)
                    launch { counted.animateTo(1f, tween(1_400)) }
                    rise.animateTo(1f, spring(0.6f, Spring.StiffnessLow))
                }
                Column(Modifier.width(if (tall) 186.dp else 290.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Column(Modifier.alpha(rise.value.coerceIn(0f, 1f)), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (place == 0) ShowText("👑", 62)
                        Avatar(player, if (tall) (if (place == 0) 128 else 100) else if (place == 0) 190 else 140, listOf(Gold, Color(0xFFD5DAE4), Color(0xFFD9935C))[place])
                        ShowText(player.name, if (tall) 24 else 31, weight = FontWeight.Bold, lines = 1)
                        ShowText("${(player.score * counted.value).toInt()} Punkte" + (if (tall) "\n" else " · ") + "${player.right} richtig", 18, color = Soft, align = TextAlign.Center)
                    }
                    Spacer(Modifier.height(10.dp))
                    Step(place, Modifier.fillMaxWidth().fillMaxHeight((height * 1.12f * rise.value).coerceIn(0.01f, 1f)))
                }
            }
        }
        // Room for him to stand beside the winners, as long as there is no board.
        if (best.isEmpty() && !tall && view.settings.tone != null) StandingHost(said, Modifier.width(300.dp).fillMaxHeight())
        val awards = remember(view.stats) { QuizRecord.awards(view) }
        if (best.isEmpty() && !tall && awards.isNotEmpty()) Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            ShowText("Der Abend in Zahlen", 30, color = Gold, weight = FontWeight.Black)
            awards.forEachIndexed { i, line -> ShowText(line, 24, Modifier.popIn("award$i", 20 + i * 5).fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).padding(horizontal = 20.dp, vertical = 12.dp), weight = FontWeight.SemiBold) }
        }
        if (best.isNotEmpty() && !tall) Board(best, fresh, view.settings.minutes, Modifier.width(480.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
        }
        if (tall && best.isEmpty()) QuizRecord.awards(view).take(4).forEachIndexed { i, line -> ShowText(line, 19, Modifier.popIn("award$i", 20 + i * 5), align = TextAlign.Center) }
        if (best.isNotEmpty() && tall) Board(best.take(5), fresh, view.settings.minutes, Modifier.fillMaxWidth())
        if (said != null && (tall || best.isNotEmpty())) HostSays(said, 170)
        if (ranking.size > 3) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ranking.drop(3).forEachIndexed { i, p -> FaceText(p.avatar, "${i + 4}. ${p.name}  ${p.score}", 21, color = Soft) }
            }
        }
        // Behind the numbers nothing can be chosen.
        if (!numbers && !fame) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Noch eine Runde", strong = true, large = true, start = true, onClick = onAgain)
            if (view.stats.values.any { it.asked > 0 }) Pill("Statistik", large = true) { numbers = true }
            if (book != null && remember(book.changes) { book.top(key, 1) }.isNotEmpty()) Pill("Bestenliste", large = true) { fame = true }
            Pill("Einstellungen", large = true, onClick = onLobby)
            Pill("Schließen", large = true, onClick = onClose)
        }
    }
    // The fireworks go on a little above the podium.
    var party by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(if (view.players.size > 1) SUSPENSE_MS + 9_200 else 9_200)
        party = true
    }
    if (party) {
        Fireworks("podium", 12_000)
        Confetti("end")
    }
    WinnerMoment(view)
    if (numbers) Numbers(view) { numbers = false }
    if (fame && book != null) HallOfFame(book, key, when (key) { "music" -> GameLogo.MUSIC; "movies" -> GameLogo.MOVIES; else -> GameLogo.QUIZ }) { fame = false }
}

/** The whole evening in numbers, for everybody who wants to know exactly. */
@Composable
private fun Numbers(view: QuizView, onBack: () -> Unit) {
    val tall = LocalTallStage.current
    val people = view.ranking
    val awards = remember(view.stats) { QuizRecord.awards(view) }
    Column(
        Modifier.fillMaxSize().background(Color(0xF7101014)).padding(horizontal = if (tall) 28.dp else 64.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 14.dp else 18.dp),
    ) {
        ShowText("Statistik", if (tall) 42 else 54, color = Gold, weight = FontWeight.Black)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val dense = people.size > 9
            val size = if (dense) 18 else 22
            if (!tall) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuizRecord.columns.forEach { (name, wide) -> ShowText(name, 17, Modifier.weight(wide), color = Soft, lines = 1) }
            }
            people.forEachIndexed { i, p ->
                val cells = remember(view.stats) { QuizRecord.cells(view, p.id) }
                val row = Modifier.popIn("n$i", i).fillMaxWidth().background(Panel, RoundedCornerShape(16.dp)).padding(horizontal = 20.dp, vertical = if (dense) 5.dp else 11.dp)
                if (tall) Column(row, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FaceText(p.avatar, "${i + 1}. ${p.name}", 21, weight = FontWeight.Bold)
                    cells.forEachIndexed { c, text -> if (text != "–") ShowText("${QuizRecord.columns[c + 1].first}: $text", 17, color = Soft) }
                } else Row(row, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FaceText(p.avatar, "${i + 1}. ${p.name}", size, Modifier.weight(QuizRecord.columns[0].second), color = if (i == 0) Gold else Light, weight = FontWeight.Bold)
                    cells.forEachIndexed { c, text -> ShowText(text, size - 1, Modifier.weight(QuizRecord.columns[c + 1].second), lines = 1) }
                }
            }
            if (awards.isNotEmpty() && (tall || people.size <= 6)) {
                Spacer(Modifier.height(6.dp))
                awards.take(if (people.size <= 4) 7 else 4).forEach { ShowText(it, if (tall) 18 else 21, color = Light) }
            }
        }
        Pill("Zurück", strong = true, large = true, start = true, onClick = onBack)
    }
}

/** The best ten of a playing time; what came in just now is golden. */
@Composable
private fun Board(best: List<QuizBest>, fresh: List<QuizBest>, minutes: Int, modifier: Modifier) {
    Column(modifier.background(Panel, RoundedCornerShape(28.dp)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ShowText("Bestenliste · $minutes Minuten", 23, color = Gold, weight = FontWeight.Bold)
        best.forEachIndexed { place, entry ->
            val new = fresh.any { it == entry }
            Row(
                Modifier.fillMaxWidth().background(if (new) GoldBrush else SolidColor(Color.Transparent), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val color = if (new) Ink else Light
                ShowText("${place + 1}", 21, Modifier.width(30.dp), color = color, weight = FontWeight.Black)
                FacePicture(entry.face, 40)
                Column(Modifier.weight(1f)) {
                    ShowText(entry.name, 21, color = color, weight = FontWeight.Bold, lines = 1)
                    ShowText("${entry.rate} % richtig · ${entry.date}", 14, color = if (new) Ink else Soft, lines = 1)
                }
                ShowText("${entry.points}", 22, color = if (new) Ink else Gold, weight = FontWeight.Black)
            }
        }
    }
}

/* ---------------------------------------------------------------- small parts */

@Composable
internal fun Block(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ShowText(title, 23, weight = FontWeight.Bold)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choices(options: List<Pair<T, String>>, selected: T, onChoose: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        options.forEach { (value, label) -> Pill(label, value == selected) { onChoose(value) } }
    }
}

@Composable
private fun Tag(label: String, color: Color, onClick: () -> Unit) {
    ShowText(label, 15, Modifier.press(CircleShape, onClick = onClick).background(color, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp), color = Ink, weight = FontWeight.Bold)
}

@Composable
internal fun Pill(label: String, strong: Boolean = false, large: Boolean = false, start: Boolean = false, onClick: () -> Unit) {
    ShowText(
        label, if (large) 27 else 19,
        Modifier.press(CircleShape, start, onClick).background(if (strong) GoldBrush else Brush.verticalGradient(listOf(Raised, Raised)), CircleShape)
            .padding(horizontal = if (large) 38.dp else 22.dp, vertical = if (large) 17.dp else 11.dp),
        color = if (strong) Ink else Light, weight = FontWeight.Bold,
    )
}

private val LocalStill = androidx.compose.runtime.compositionLocalOf<androidx.compose.ui.graphics.ImageBitmap?> { null }

/** A game of its own out of the own songs or films. */
@Composable
private fun Modes(s: QuizSettings, onSettings: (QuizSettings) -> Unit) {
    Block("Modus") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Alles gemischt", s.categories.isEmpty()) { onSettings(s.copy(categories = emptySet())) }
            QuizSongs.modes.forEach { mode ->
                Pill(if (mode == QuizSongs.TITLE) "🎵 Nur Musik" else "🎬 Nur Filme", s.categories == setOf(mode)) { onSettings(s.copy(categories = setOf(mode))) }
            }
        }
    }
}

/** The still from the own film: tile by tile it comes out, and the answer shows all of it. */
@Composable
private fun Still(view: QuizView, revealed: Boolean, modifier: Modifier) {
    val picture = LocalStill.current
    val order = remember(view.clip) { (0 until STILL_ACROSS * STILL_DOWN).shuffled(kotlin.random.Random(view.clip.hashCode())) }
    val spot = remember(view.clip) { 0.3f + 0.4f * kotlin.random.Random(view.clip.hashCode()).nextFloat() }
    var open by remember(view.clip) { androidx.compose.runtime.mutableIntStateOf(2) }
    LaunchedEffect(view.clip, view.phase, view.endsAt) {
        while (view.phase == QuizPhase.QUESTION) {
            val gone = 1f - ((view.endsAt - System.currentTimeMillis()).toFloat() / view.millis).coerceIn(0f, 1f)
            open = (2 + gone * 1.15f * order.size).toInt().coerceAtMost(order.size)
            kotlinx.coroutines.delay(if (view.clip?.speed == 2f) 40 else 120)
        }
    }
    androidx.compose.foundation.layout.Box(modifier.aspectRatio(16f / 9f).clip(androidx.compose.foundation.shape.RoundedCornerShape(22.dp)).background(Ink)) {
        if (picture != null) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            // A portrait stays whole, or the head would be cut off.
            // Very near at first, then further and further away.
            val near = if (view.clip?.speed == 2f && !revealed) 1f + 6f * (1f - open.toFloat() / order.size) else 1f
            val scale = near * if (picture.height > picture.width) size.height / picture.height else maxOf(size.width / picture.width, size.height / picture.height)
            val w = (picture.width * scale).toInt()
            val h = (picture.height * scale).toInt()
            drawImage(
                picture, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) * (if (near > 1f) spot else 0.5f)).toInt(), ((size.height - h) * 0.45f).toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(w, h),
            )
            if (!revealed && view.clip?.speed != 2f) {
                val tile = androidx.compose.ui.geometry.Size(size.width / STILL_ACROSS, size.height / STILL_DOWN)
                order.drop(open).forEach { n ->
                    val x = n % STILL_ACROSS
                    val y = n / STILL_ACROSS
                    drawRect(if ((x + y) % 2 == 0) Color(0xFF1D1D20) else Color(0xFF161618), androidx.compose.ui.geometry.Offset(x * tile.width, y * tile.height), androidx.compose.ui.geometry.Size(tile.width + 1f, tile.height + 1f))
                }
            }
        }
    }
}

private const val STILL_ACROSS = 8
private const val STILL_DOWN = 5
