package com.nuvio.app.features.games

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// This file is the same in the PC, the TV and the phone app; what differs is in QuizPlatform.kt.

/** The same colours and signs as on the phones; the signs help whoever cannot tell the colours apart. */
private val CardColors = listOf(Color(0xFFC98A12), Color(0xFF2F6FD6), Color(0xFF219A63), Color(0xFFCF3F4C))
private val CardSigns = listOf("★", "●", "▲", "■")

/** The open table. It outlives its screen, like the quiz. */
internal class CardRoom(memory: QuizMemory, val players: PlayerBook, val handheld: Boolean = false) {
    var view by mutableStateOf(CardView())
        private set
    var sound by mutableStateOf(true)
    var voice by mutableStateOf(memory.get("voice") != "off")
    /** Whoever holds the phone that runs the game. */
    var self by mutableStateOf<String?>(null)
    val game = CardGame(onChange = {
        val before = view
        view = it
        // Played to the end, not stopped before.
        if (it.phase == CardPhase.END && before.phase != CardPhase.END && it.loser != null) {
            it.seats.filter { seat -> !seat.bot && !seat.out }.forEach { seat -> players.played(seat.id, PlayerBook.CARDS, won = seat.id == it.winner) }
        }
    })
    val server: CardServer? = runCatching { CardServer(game, GamePlayers.roomCode(memory), players).start() }.getOrNull()?.also { it.handheld = handheld }

    companion object {
        var open by mutableStateOf<CardRoom?>(null)
    }
}

@Composable
internal fun CardHost(room: CardRoom, memory: QuizMemory, onClose: () -> Unit) {
    val view = room.view
    val game = room.game
    val address = remember(room) { room.server?.address }
    val speak = rememberQuizVoice()
    LaunchedEffect(game) {
        while (true) {
            delay(100)
            game.tick()
        }
    }
    LaunchedEffect(view.moves, view.phase) {
        if (!room.sound) return@LaunchedEffect
        when (view.phase) {
            CardPhase.PLAY -> playSound(QuizSound.LOCK)
            CardPhase.ROUND -> playSound(QuizSound.RIGHT)
            CardPhase.END -> playSound(QuizSound.FANFARE)
            CardPhase.LOBBY -> Unit
        }
    }
    val count = view.seats.count { !it.bot }
    LaunchedEffect(count) { if (count > 0 && view.phase == CardPhase.LOBBY && room.sound) playSound(QuizSound.JOIN) }
    QuizMusicLoop(if (!room.sound || view.paused) null else if (view.phase == CardPhase.PLAY) QuizMusic.THINK else QuizMusic.LOBBY)
    LaunchedEffect(view.said) { view.said?.let { if (room.voice) speak(it) } }

    QuizBack { if (view.phase == CardPhase.LOBBY) onClose() else game.lobby() }
    val self = view.seats.firstOrNull { it.id == room.self }
    Box(Modifier.fillMaxSize().background(Stage)) {
        StageLights(moving = view.phase != CardPhase.PLAY)
        when {
            view.paused -> CardPause(view, address, game::resume, game::lobby)
            view.phase == CardPhase.LOBBY -> CardLobby(
                view, address, room, self, memory.get("name").orEmpty(), onClose,
                onVoice = { room.voice = !room.voice; memory.put("voice", if (room.voice) "on" else "off") },
                onJoin = { name ->
                    memory.put("name", name.trim())
                    room.self = game.join(name)?.also { room.players.adopt(it, GamePlayers.ownKey(memory), name) }
                },
            )
            view.phase == CardPhase.PLAY -> CardTable(view, game, self)
            else -> CardResult(view, room.players, onNext = game::next, onAgain = game::start, onLobby = game::lobby, onClose = onClose)
        }
    }
}

/* ---------------------------------------------------------------- before the game */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardLobby(view: CardView, address: String?, room: CardRoom, self: Seat?, ownName: String, onClose: () -> Unit, onVoice: () -> Unit, onJoin: (String) -> Unit) {
    val game = room.game
    val s = view.settings
    val ready = view.seats.count { !it.away } >= 2 && view.seats.any { !it.bot }
    val buttons: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.alpha(if (ready) 1f else 0.4f)) { Pill("Karten geben!", strong = true, large = true, start = true) { if (ready) game.start() } }
            Pill(if (room.sound) "Ton an" else "Ton aus") { room.sound = !room.sound }
            Pill("Schließen", onClick = onClose)
        }
    }
    val settings: @Composable () -> Unit = {
        if (LocalTallStage.current && self == null) CardSelfJoin(ownName, onJoin)
        Block(if (view.seats.none { !it.bot }) "Wer traut sich an den Tisch?" else "${view.seats.size} am Tisch") {
            if (view.seats.none { !it.bot }) ShowText("Scannt den Code und gebt euren Namen ein. Wer schon einmal da war, bekommt sein Profil zurück.", 20, color = Soft)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                view.seats.forEach { seat ->
                    Column(
                        Modifier.popIn(seat.id).alpha(if (seat.away) 0.45f else 1f).width(150.dp).background(Panel, RoundedCornerShape(22.dp)).padding(vertical = 14.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Face(seat, 76)
                        ShowText(seat.name, 20, weight = FontWeight.Bold, lines = 1)
                        val record = if (seat.bot) "spielt immer mit" else room.players.record(seat.id, PlayerBook.CARDS).ifEmpty { "zum ersten Mal hier" }
                        ShowText(record, 14, color = Soft, align = TextAlign.Center, lines = 2)
                        if (seat.id == view.leader) ShowText("👑 Spielleiter", 15, color = Gold, weight = FontWeight.SemiBold)
                        if (seat.id != self?.id && !seat.bot) ShowText("Entfernen", 14, Modifier.press(CircleShape) { game.remove(seat.id) }.padding(horizontal = 8.dp, vertical = 3.dp), color = Soft)
                    }
                }
            }
        }
        Block("Runden zum Sieg") { Choices(CardServer.WINS.map { it to "$it" }, s.wins) { game.change(s.copy(wins = it)) } }
        Block("Sekunden pro Zug") { Choices(CardServer.SECONDS.map { it to "$it" }, s.seconds) { game.change(s.copy(seconds = it)) } }
        Block("Extras") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Pill("🧛 Alucard spielt mit", s.bot) { game.change(s.copy(bot = !s.bot)) }
                Pill("Karten weitergeben", s.stack) { game.change(s.copy(stack = !s.stack)) }
                Pill("7 tauscht, 1 wandert", s.swap) { game.change(s.copy(swap = !s.swap)) }
                Pill("Reinwerfen", s.jump) { game.change(s.copy(jump = !s.jump)) }
                Pill("Ziehen, bis es passt", s.pull) { game.change(s.copy(pull = !s.pull)) }
                Pill("Sprüche", s.talk) { game.change(s.copy(talk = !s.talk)) }
                if (s.talk) Pill(if (room.voice) "🔊 spricht" else "🔇 nur Text", onClick = onVoice)
            }
            if (s.stack) ShowText("Auf „Zieh zwei“ darf „Zieh zwei“, auf die Arch-i-Karte eine Arch-i-Karte. Dann trifft alles den Nächsten.", 16, color = Soft)
        }
        Block("So geht’s") { game.rules.forEach { ShowText("·  $it", 18, color = Soft) } }
    }
    if (LocalTallStage.current) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    JoinCode(address, 300) { Logo(GameLogo.CARDS, 340) }
                }
                settings()
            }
            buttons()
        }
        return
    }
    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 44.dp), horizontalArrangement = Arrangement.spacedBy(52.dp)) {
        Column(
            Modifier.width(440.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) { JoinCode(address, 356) { Logo(GameLogo.CARDS, 340) } }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            buttons()
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(24.dp)) { settings() }
        }
    }
}

@Composable
private fun CardSelfJoin(ownName: String, onJoin: (String) -> Unit) {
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

/* ---------------------------------------------------------------- the table */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardTable(view: CardView, game: CardGame, self: Seat?) {
    val tall = LocalTallStage.current
    val people: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            view.seats.filter { it.id in view.counts }.forEach { seat -> AtTable(view, seat) }
        }
    }
    val middle: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tall) 22.dp else 40.dp)) {
            CardBack(if (tall) 130 else 210)
            view.top?.let { top -> Box(Modifier.popIn(top.id)) { CardFace(top, if (tall) 150 else 250, view.color) } }
        }
    }
    val state: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShowText("${view.name(view.turn)} ist dran", if (tall) 32 else 42, color = Gold, weight = FontWeight.Black, lines = 2)
            TurnClock(view)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShowText(
                    "${CardSigns[view.color.ordinal]} ${CardGame.colorName(view.color)}", 24,
                    Modifier.background(CardColors[view.color.ordinal], CircleShape).padding(horizontal = 22.dp, vertical = 8.dp), color = Color.White, weight = FontWeight.Bold,
                )
                ShowText(if (view.clockwise) "Reihum ➜" else "⬅ Reihum", 20, color = Soft)
            }
            if (view.pending > 0) ShowText("${view.pending} Karten warten!", 28, color = Red, weight = FontWeight.Black)
            ShowText(view.news, 23, color = Light)
        }
    }
    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Pause", start = true) { game.pause() }
            Pill("Spiel abbrechen") { game.lobby() }
        }
    }
    if (tall) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            people()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) { middle() }
            state()
            if (self != null) OwnHand(view, game, self.id)
            view.said?.let { AlucardSays(it, 104) }
            buttons()
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        people()
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Box(Modifier.weight(1f)) { view.said?.let { AlucardSays(it, 190) } ?: Alucard("", 190) }
            middle()
            Box(Modifier.width(400.dp)) { state() }
        }
        buttons()
    }
}

/** One player with a small fan of cards, so everyone sees at a glance who is close. */
@Composable
private fun AtTable(view: CardView, seat: Seat) {
    val count = view.counts[seat.id] ?: 0
    val turn = seat.id == view.turn
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.alpha(if (seat.out) 0.35f else 1f).background(if (turn) GoldBrush else SolidColor(Panel), shape).border(2.dp, if (count == 1) Red else Color(0x22FFFFFF), shape).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Face(seat, 54)
        Column {
            ShowText(seat.name, 20, color = if (turn) Ink else Light, weight = FontWeight.Bold, lines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.width((16 + 9 * (count.coerceIn(1, 10) - 1)).dp).height(24.dp)) {
                    val w = 16.dp.toPx()
                    val corner = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
                    repeat(count.coerceAtMost(10)) { i ->
                        val at = Offset(9.dp.toPx() * i, 0f)
                        drawRoundRect(Light, at, Size(w, size.height), corner)
                        drawRoundRect(Color(0xFF2A2A30), at + Offset(1.5.dp.toPx(), 1.5.dp.toPx()), Size(w - 3.dp.toPx(), size.height - 3.dp.toPx()), corner)
                    }
                }
                ShowText("$count", 20, color = if (turn) Ink else Gold, weight = FontWeight.Black)
                if (seat.id in view.called) ShowText("Archi!", 17, color = if (turn) Ink else Red, weight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun TurnClock(view: CardView) {
    var left by remember(view.turn, view.moves) { mutableStateOf(1f) }
    LaunchedEffect(view.endsAt, view.paused) {
        while (true) {
            left = view.left(System.currentTimeMillis()) / (view.settings.seconds * 1000f)
            delay(100)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        val corner = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(Raised, cornerRadius = corner)
        drawRoundRect(if (left < 0.25f) Red else Gold, size = Size(size.width * left.coerceIn(0f, 1f), size.height), cornerRadius = corner)
    }
}

/** For whoever plays on the phone that runs the game. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnHand(view: CardView, game: CardGame, id: String) {
    // Every move changes the view, and with it the hand.
    val hand = remember(view) { game.hand(id) }
    var wishFor by remember(view.moves) { mutableStateOf<PlayCard?>(null) }
    val card = wishFor
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (card != null) {
            ShowText("Welche Farbe wünschst du dir?", 26, color = Gold, weight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CardColor.entries.forEach { color ->
                    ShowText(
                        "${CardSigns[color.ordinal]} ${CardGame.colorName(color)}", 26,
                        Modifier.press(CircleShape) { game.play(id, card.id, color) }.background(CardColors[color.ordinal], CircleShape).padding(horizontal = 30.dp, vertical = 16.dp),
                        color = Color.White, weight = FontWeight.Bold,
                    )
                }
            }
            return@Column
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (view.turn == id && !game.hasDrawn(id)) Pill(if (view.pending > 0) "${view.pending} ziehen" else "Karte ziehen") { game.draw(id) }
            if (game.hasDrawn(id)) Pill("Behalten") { game.pass(id) }
            if (game.shouldCall(id)) Pill("Archi!", strong = true) { game.call(id) }
            Pill("Erwischt!") { game.catchOut(id) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            hand.forEach { own ->
                val open = game.fits(id, own)
                Box(
                    Modifier.alpha(if (open) 1f else 0.35f).then(
                        if (open) Modifier.press(RoundedCornerShape(18.dp)) { if (own.asksForColor && hand.size > 1) wishFor = own else game.play(id, own.id) } else Modifier,
                    ),
                ) { CardFace(own, 104) }
            }
        }
    }
}

/* ---------------------------------------------------------------- round and end */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardResult(view: CardView, book: PlayerBook, onNext: () -> Unit, onAgain: () -> Unit, onLobby: () -> Unit, onClose: () -> Unit) {
    val end = view.phase == CardPhase.END
    val tall = LocalTallStage.current
    val winner = view.seats.firstOrNull { it.id == view.winner }
    val loser = view.seats.firstOrNull { it.id == view.loser }
    var fame by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (tall) 28.dp else 56.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    ) {
        if (winner != null) {
            Box(Modifier.popIn("w${view.round}")) { Face(winner, if (tall) 120 else 150) }
            ShowText(if (end) "${winner.name} gewinnt!" else "Runde ${view.round} geht an ${winner.name}", if (tall) 46 else 66, Modifier.popIn("t${view.round}", 2), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
        } else {
            ShowText("Das war’s!", 66, color = Gold, weight = FontWeight.Black)
        }
        if (loser != null) {
            Row(Modifier.popIn("l${view.round}", 8), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                CardFace(PlayCard(0, CardKind.ARCHI), 84)
                ShowText("Tja, ${loser.name}, du hast die Arch-i-Karte!", if (tall) 25 else 32, color = Light, weight = FontWeight.Bold)
            }
        }
        view.said?.let { AlucardSays(it, if (tall) 104 else 140) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            view.ranking.forEach { seat ->
                val wins = view.wins[seat.id] ?: 0
                FaceText(seat.avatar, "${seat.name}  $wins ${if (wins == 1) "Sieg" else "Siege"}", 22, Modifier.background(Raised, CircleShape).padding(start = 8.dp, end = 20.dp, top = 6.dp, bottom = 6.dp))
            }
        }
        // Behind the list nothing can be chosen.
        if (!fame) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (end) {
                Pill("Noch ein Spiel", strong = true, large = true, start = true, onClick = onAgain)
                if (remember(book.changes) { book.top(PlayerBook.CARDS, 1) }.isNotEmpty()) Pill("Bestenliste", large = true) { fame = true }
                Pill("Einstellungen", large = true, onClick = onLobby)
                Pill("Schließen", large = true, onClick = onClose)
            } else {
                Pill("Nächste Runde", strong = true, large = true, start = true, onClick = onNext)
                Pill("Spiel abbrechen", large = true, onClick = onLobby)
            }
        }
    }
    if (winner != null) Confetti("c${view.round}$end")
    if (fame) HallOfFame(book, PlayerBook.CARDS, GameLogo.CARDS) { fame = false }
}

@Composable
private fun CardPause(view: CardView, address: String?, onResume: () -> Unit, onStop: () -> Unit) {
    val names = view.missing.joinToString(", ") { it.name }
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
        if (view.goesOnAt != null) {
            var count by remember { mutableStateOf(view.countdown(System.currentTimeMillis()) ?: 0) }
            LaunchedEffect(view.goesOnAt) {
                while (true) {
                    count = view.countdown(System.currentTimeMillis()) ?: 0
                    delay(100)
                }
            }
            ShowText("Weiter geht’s!", 50, weight = FontWeight.Bold)
            ShowText("$count", 200, Modifier.popIn("go$count"), color = Gold, weight = FontWeight.Black)
            return@Column
        }
        ShowText("Pause", 90, color = Gold, weight = FontWeight.Black)
        if (names.isNotEmpty()) {
            ShowText("Wir warten auf $names. Sobald alle zurück sind, geht es weiter. Die Karten bleiben, wie sie sind.", 28, align = TextAlign.Center)
            if (address != null) Box(Modifier.size(210.dp).background(GoldBrush, RoundedCornerShape(26.dp)).padding(10.dp)) { QuizCode(address, Modifier) }
        } else if (view.pausedBy != null) {
            ShowText("${view.name(view.pausedBy)} hat angehalten.", 28)
        }
        Pill(if (names.isEmpty()) "Weiter" else "Ohne $names weitermachen", strong = true, large = true, start = true, onClick = onResume)
        Pill("Spiel abbrechen", onClick = onStop)
    }
}

/* ---------------------------------------------------------------- drawings */

@Composable
internal fun Face(seat: Seat, size: Int) {
    Box(Modifier.size(size.dp).background(Raised, CircleShape).border(2.dp, Gold.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
        if (seat.bot) Alucard("", (size * 0.86f).toInt()) else FacePicture(seat.avatar, size)
    }
}

/** [color]: what was wished for, on a card that has none of its own. */
@Composable
internal fun CardFace(card: PlayCard, width: Int, color: CardColor? = null) {
    val own = card.color ?: color
    val fill = if (own == null) Brush.linearGradient(listOf(Color(0xFF1C1C20), Color(0xFF3A3A44))) else SolidColor(CardColors[own.ordinal])
    val sign = own?.let { CardSigns[it.ordinal] } ?: "✦"
    val shape = RoundedCornerShape((width * 0.14f).dp)
    Box(Modifier.width(width.dp).height((width * 1.4f).dp).background(fill, shape).border((width * 0.03f).coerceAtLeast(2f).dp, Light, shape).padding((width * 0.08f).dp)) {
        ShowText(sign, (width * 0.17f).toInt(), Modifier.align(Alignment.TopStart), color = Color.White)
        ShowText(sign, (width * 0.17f).toInt(), Modifier.align(Alignment.BottomEnd), color = Color.White)
        val face = when (card.kind) {
            CardKind.NUMBER -> "${card.number}"
            CardKind.SKIP -> "🚫"
            CardKind.TURN -> "🔄"
            CardKind.TWO -> "+2"
            CardKind.WISH -> "🎨"
            CardKind.ARCHI -> "+4"
            CardKind.BITE -> "🧛"
        }
        ShowText(face, (width * if (card.kind == CardKind.NUMBER) 0.56f else 0.42f).toInt(), Modifier.align(Alignment.Center), color = Color.White, weight = FontWeight.Black, align = TextAlign.Center)
        if (card.kind == CardKind.ARCHI) ShowText("ARCH-I", (width * 0.13f).toInt(), Modifier.align(Alignment.TopCenter).padding(top = (width * 0.17f).dp), color = Gold, weight = FontWeight.Black)
    }
}

private val LogoLight by lazy { hostPath("M61 10H68L25 60H84V68H12V62Z") }
private val LogoDark by lazy { hostPath("M58 34H72V90H58Z") }

@Composable
private fun CardBack(width: Int) {
    val shape = RoundedCornerShape((width * 0.14f).dp)
    Box(
        Modifier.width(width.dp).height((width * 1.4f).dp).background(Brush.linearGradient(listOf(Color(0xFF2E2E34), Color(0xFF101012))), shape).border((width * 0.03f).coerceAtLeast(2f).dp, Light, shape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size((width * 0.62f).dp)) {
            scale(size.minDimension / 100f, pivot = Offset.Zero) {
                drawPath(LogoLight, Color(0xFFECECEA))
                drawPath(LogoDark, Color(0xFF8C8C8A))
            }
        }
    }
}

@Composable
internal fun AlucardSays(line: String, size: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Alucard(line, size)
        Bubble(line, if (size > 150) 27 else 23, Modifier.weight(1f, fill = false))
    }
}

/** Graf Alucard. His mouth moves while he talks. */
@Composable
internal fun Alucard(line: String, size: Int) {
    val talk = remember(line) { Animatable(0f) }
    LaunchedEffect(line) {
        if (line.isEmpty()) return@LaunchedEffect
        repeat((line.length / 5).coerceIn(6, 30)) { talk.animateTo(if (it % 2 == 0) 1f else 0.1f, tween(130, easing = LinearEasing)) }
        talk.animateTo(0f, tween(150))
    }
    Canvas(Modifier.size(size.dp)) {
        val open = talk.value * 5f
        scale(this.size.minDimension / 140f, pivot = Offset.Zero) {
            AlucardArt.parts.forEach { (path, color) -> drawPath(path, color) }
            for (x in listOf(57f, 83f)) {
                drawOval(AlucardArt.ink, Offset(x - 4.6f, 42f), Size(9.2f, 12f))
                drawCircle(AlucardArt.pale, 1.6f, Offset(x + 1.4f, 45.8f))
            }
            if (open > 0.4f) drawOval(AlucardArt.ink, Offset(60f, 60f), Size(20f, 4f + open))
            else drawPath(AlucardArt.smile, AlucardArt.ink, style = Stroke(2.6f, cap = StrokeCap.Round))
            AlucardArt.fangs.forEach { drawPath(it, Color.White) }
        }
    }
}

/** Drawn on a field of 140 by 140. */
private object AlucardArt {
    val ink = Color(0xFF0B0B0C)
    val pale = Color(0xFFF2F2F2)
    private val hair = Color(0xFF45454D)
    private val collar = Color(0xFF5A5A64)

    val parts = listOf(
        hostPath("M44 76 L20 60 Q26 106 24 138 Q36 130 47 138 Q58 130 70 138 Q82 130 93 138 Q104 130 116 138 Q114 106 120 60 L96 76 Z") to Color(0xFF33333A),
        hostPath("M50 80 L90 80 L94 128 L46 128 Z") to ink,
        hostPath("M44 76 L20 60 L30 94 L54 82 Z M96 76 L120 60 L110 94 L86 82 Z") to collar,
        hostPath("M70 86 L60 80 L60 92 Z M70 86 L80 80 L80 92 Z") to Color(0xFFC8323C),
        hostPath("M37 40 L26 31 L31 50 Z M103 40 L114 31 L109 50 Z") to pale,
        hostPath("M36 46 C36 26 50 16 70 16 C90 16 104 26 104 46 C104 66 90 78 70 78 C50 78 36 66 36 46 Z") to pale,
        hostPath("M36 44 C34 8 56 4 70 4 C84 4 106 8 104 44 C100 32 90 26 81 26 L70 37 L59 26 C50 26 40 32 36 44 Z") to hair,
    )
    val smile = hostPath("M61 63 Q70 69 79 63")
    val fangs = listOf(hostPath("M64 64.6 L66.2 70.6 L68.6 65.6 Z"), hostPath("M76 64.6 L73.8 70.6 L71.4 65.6 Z"))
}
