package com.nuvio.tv.games

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.livetv.ui.KeepScreenAwake
import kotlinx.coroutines.delay

private val Back = Color(0xFF0B0B0D)
private val Panel = Color(0xFF17171A)
private val Raised = Color(0xFF232327)
private val Light = Color(0xFFF5F5F7)
private val Soft = Color(0xFFA0A0A8)
/** The same four colours as on the phones. */
private val AnswerColors = listOf(Color(0xFF3E6FB0), Color(0xFFA97A22), Color(0xFF38805A), Color(0xFFB0484F))
private val TeamNames = listOf("Team Grau", "Team Weiß")

/** Party games: the TV shows the game, everyone's phone is the controller. The same pages as on the PC. */
@Composable
fun GamesScreen() {
    var open by remember { mutableStateOf(false) }
    KeepScreenAwake(on = open)
    BoxWithConstraints(Modifier.fillMaxSize().background(Back)) {
        // Laid out for a 1600 wide screen, like on the PC, and shrunk as a whole to fit this one.
        val density = LocalDensity.current
        val factor = (maxWidth / 1600.dp).coerceIn(0.3f, 1.5f)
        CompositionLocalProvider(LocalDensity provides Density(density.density * factor, 1f)) {
            if (open) QuizHost(onClose = { open = false }) else GamesHome { open = true }
        }
    }
}

/** Clickable with the remote: a ring around it shows where you are. */
@Composable
private fun Modifier.remoteClick(shape: Shape, start: Boolean = false, onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    if (start) LaunchedEffect(Unit) {
        delay(80)
        runCatching { requester.requestFocus() }
    }
    return this.focusRequester(requester).onFocusChanged { focused = it.isFocused }
        .border(4.dp, if (focused) Color(0xFFBFC6D4) else Color.Transparent, shape).padding(7.dp)
        .clip(shape).clickable(onClick = onClick)
}

@Composable
internal fun GamesHome(onQuiz: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Column {
            Text("Games", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Light)
            Text("Der große Bildschirm zeigt das Spiel, eure Handys sind die Steuerung.", fontSize = 15.sp, color = Soft)
        }
        Column(
            Modifier.width(480.dp).remoteClick(RoundedCornerShape(20.dp), start = true, onClick = onQuiz).background(Panel).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnswerColors.forEach { Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(it)) }
            }
            Text("Archi’s Quiz Time", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Light)
            Text(
                "${QuizQuestions.all.size} Fragen aus ${QuizQuestions.categories.size} Kategorien. Wer schnell und richtig antwortet, bekommt mehr Punkte. Bis ${QuizGame.MAX_PLAYERS} Leute.",
                fontSize = 15.sp, lineHeight = 22.sp, color = Soft,
            )
        }
        Text("Weitere Spiele kommen noch.", fontSize = 14.sp, color = Soft)
    }
}

@Composable
private fun QuizHost(onClose: () -> Unit) {
    var view by remember { mutableStateOf(QuizView()) }
    val game = remember { QuizGame(onChange = { view = it }) }
    val server = remember { runCatching { QuizServer(game).start() }.getOrNull() }
    DisposableEffect(Unit) { onDispose { server?.stop() } }
    LaunchedEffect(game) {
        while (true) {
            delay(150)
            game.tick()
        }
    }
    // Back: out of a round to the lobby, out of the lobby to the games.
    BackHandler { if (view.phase == QuizPhase.LOBBY) onClose() else game.lobby() }
    QuizStage(
        view = view, rounds = game.rounds, address = server?.address,
        onSettings = game::change, onStart = game::start, onNext = game::next, onLobby = game::lobby,
        onTeam = game::changeTeam, onRemove = game::remove, onClose = onClose,
    )
}

@Composable
internal fun QuizStage(
    view: QuizView,
    rounds: Int,
    address: String?,
    onSettings: (QuizSettings) -> Unit,
    onStart: () -> Unit,
    onNext: () -> Unit,
    onLobby: () -> Unit,
    onTeam: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClose: () -> Unit,
) {
    when (view.phase) {
        QuizPhase.LOBBY -> Lobby(view, address, onSettings, onStart, onTeam, onRemove, onClose)
        QuizPhase.QUESTION, QuizPhase.REVEAL -> Question(view, rounds, onNext, onLobby)
        QuizPhase.END -> Podium(view, onStart, onLobby, onClose)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lobby(
    view: QuizView,
    address: String?,
    onSettings: (QuizSettings) -> Unit,
    onStart: () -> Unit,
    onTeam: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClose: () -> Unit,
) {
    val s = view.settings
    Row(Modifier.fillMaxSize().padding(36.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        Column(
            Modifier.width(360.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Text("Mitspielen", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Light)
            if (address == null) {
                Text("Das Quiz konnte im Netzwerk nicht starten. Schließ es und versuch es noch einmal.", fontSize = 15.sp, color = Soft, textAlign = TextAlign.Center)
            } else {
                val code = remember(address) { QrCodeGenerator.generate(address, 600, 2).asImageBitmap() }
                Image(code, contentDescription = "QR-Code", modifier = Modifier.size(320.dp))
                Text("Mit der Handykamera scannen oder im Browser öffnen:", fontSize = 13.5.sp, color = Soft, textAlign = TextAlign.Center)
                Text(address.removePrefix("http://"), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Light, textAlign = TextAlign.Center)
                Text(
                    "Geht die Seite nicht auf? Das Handy muss im selben WLAN sein wie der Fernseher, nicht im Gäste-WLAN.",
                    fontSize = 12.5.sp, lineHeight = 18.sp, color = Soft, textAlign = TextAlign.Center,
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Archi’s Quiz Time", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Light, modifier = Modifier.weight(1f))
                // At the top on the TV: the remote starts here, and it works as soon as someone has joined.
                Box(Modifier.alpha(if (view.players.isEmpty()) 0.4f else 1f)) {
                    Pill("Los geht's", strong = true, large = true, start = true) { if (view.players.isNotEmpty()) onStart() }
                }
                Pill("Schließen", onClick = onClose)
            }
            Block(if (view.players.isEmpty()) "Noch niemand da" else "${view.players.size} dabei") {
                if (view.players.isEmpty()) {
                    Text("Wer den Code scannt und seinen Namen eingibt, taucht hier auf.", fontSize = 15.sp, color = Soft)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        view.players.forEach { player ->
                            Row(
                                Modifier.clip(CircleShape).background(Raised).padding(start = 18.dp, end = 8.dp).heightIn(min = 60.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(player.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Light)
                                if (s.teams) Tag(TeamNames[player.team], player.team == 1) { onTeam(player.id) }
                                Text("✕", fontSize = 14.sp, color = Soft, modifier = Modifier.remoteClick(CircleShape) { onRemove(player.id) }.padding(6.dp))
                            }
                        }
                    }
                }
            }
            Block("Spielart") {
                Choices(listOf(false to "Jeder gegen jeden", true to "Zwei Teams"), s.teams) { onSettings(s.copy(teams = it)) }
                if (s.teams) Text("OK auf dem Team neben einem Namen wechselt es.", fontSize = 13.sp, color = Soft)
            }
            Block("Fragen") { Choices(listOf(5, 10, 15, 20).map { it to "$it" }, s.rounds) { onSettings(s.copy(rounds = it)) } }
            Block("Zeit pro Frage") { Choices(listOf(10, 20, 30).map { it to "$it Sekunden" }, s.seconds) { onSettings(s.copy(seconds = it)) } }
            Block("Kategorien") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Alle", s.categories.isEmpty()) { onSettings(s.copy(categories = emptySet())) }
                    QuizQuestions.categories.forEach { category ->
                        val on = category in s.categories
                        Pill(category, on) { onSettings(s.copy(categories = if (on) s.categories - category else s.categories + category)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Question(view: QuizView, rounds: Int, onNext: () -> Unit, onStop: () -> Unit) {
    val revealed = view.phase == QuizPhase.REVEAL
    Row(Modifier.fillMaxSize().padding(36.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Frage ${view.round + 1} von $rounds", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Light)
                Text(view.category, fontSize = 17.sp, color = Soft)
                Spacer(Modifier.weight(1f))
                Text("${view.players.count { it.choice != null }} von ${view.players.size} haben geantwortet", fontSize = 15.sp, color = Soft)
            }
            TimeBar(view, revealed)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(view.question, fontSize = 42.sp, lineHeight = 54.sp, fontWeight = FontWeight.Bold, color = Light, textAlign = TextAlign.Center)
            }
            view.choices.chunked(2).forEachIndexed { row, pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    pair.forEachIndexed { column, text ->
                        val index = row * 2 + column
                        val right = index == view.rightChoice
                        Row(
                            Modifier.weight(1f).heightIn(min = 104.dp).alpha(if (revealed && !right) 0.28f else 1f)
                                .clip(RoundedCornerShape(18.dp)).background(AnswerColors[index])
                                .then(if (right) Modifier.border(4.dp, Light, RoundedCornerShape(18.dp)) else Modifier)
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(text, fontSize = 25.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f))
                            if (revealed) {
                                Text("${view.players.count { it.choice == index }}", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(if (revealed) "Weiter" else "Auflösen", strong = revealed, start = true, onClick = onNext)
                Pill("Runde abbrechen", onClick = onStop)
            }
        }
        Ranking(view, revealed, Modifier.width(300.dp).fillMaxHeight())
    }
}

@Composable
private fun TimeBar(view: QuizView, revealed: Boolean) {
    var target by remember(view.round) { mutableStateOf(1f) }
    val left = (view.endsAt - System.currentTimeMillis()).coerceAtLeast(0L).toInt()
    LaunchedEffect(view.round) { target = 0f }
    val shown by animateFloatAsState(target, tween(if (target == 0f) left else 0, easing = LinearEasing), label = "time")
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Raised)) {
        if (!revealed) Box(Modifier.fillMaxWidth(shown.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Light))
    }
}

@Composable
private fun Ranking(view: QuizView, revealed: Boolean, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Panel).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (view.settings.teams) {
            listOf(0, 1).sortedByDescending { points(view, it, revealed) }.forEach { team ->
                Entry(TeamNames[team], points(view, team, revealed), null, big = true)
            }
            Spacer(Modifier.height(8.dp))
        }
        Text("Punkte", fontSize = 14.sp, color = Soft)
        // While people still answer, the list must not give away who is right.
        val list = if (revealed) view.ranking else view.players.sortedByDescending { it.score - it.lastPoints }
        list.forEach { player ->
            Entry(
                player.name, if (revealed) player.score else player.score - player.lastPoints,
                when {
                    revealed && player.lastPoints > 0 -> "+${player.lastPoints}"
                    !revealed && player.choice != null -> "✓"
                    else -> null
                },
            )
        }
    }
}

private fun points(view: QuizView, team: Int, revealed: Boolean): Int =
    if (revealed) view.teamScore(team) else view.copy(players = view.players.map { it.copy(score = it.score - it.lastPoints) }).teamScore(team)

@Composable
private fun Entry(name: String, points: Int, extra: String?, big: Boolean = false) {
    Row(Modifier.fillMaxWidth().height(if (big) 46.dp else 38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            name, fontSize = if (big) 20.sp else 17.sp, fontWeight = if (big) FontWeight.Bold else FontWeight.SemiBold, color = Light,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (extra != null) Text(extra, fontSize = 14.sp, color = Color(0xFF6CC794), modifier = Modifier.padding(horizontal = 8.dp))
        Text("$points", fontSize = if (big) 20.sp else 17.sp, color = Soft)
    }
}

@Composable
private fun Podium(view: QuizView, onAgain: () -> Unit, onLobby: () -> Unit, onClose: () -> Unit) {
    val ranking = view.ranking
    Column(Modifier.fillMaxSize().padding(36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
        val title = if (view.settings.teams) {
            val (a, b) = view.teamScore(0) to view.teamScore(1)
            if (a == b) "Unentschieden!" else "${TeamNames[if (a > b) 0 else 1]} gewinnt!"
        } else {
            ranking.firstOrNull()?.let { "${it.name} gewinnt!" } ?: "Fertig!"
        }
        Text(title, fontSize = 46.sp, fontWeight = FontWeight.Bold, color = Light, textAlign = TextAlign.Center)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Second, first, third: the winner stands in the middle.
            listOf(1 to 0.66f, 0 to 0.9f, 2 to 0.48f).forEach { (place, height) ->
                val player = ranking.getOrNull(place) ?: return@forEach
                Column(Modifier.width(230.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Text(player.name, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Light, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${player.score} Punkte · ${player.right} richtig", fontSize = 14.sp, color = Soft)
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight(height * 0.8f).clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                            .background(if (place == 0) Light else Raised).padding(top = 18.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) { Text("${place + 1}", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = if (place == 0) Color(0xFF101012) else Soft) }
                }
            }
        }
        if (ranking.size > 3) {
            Text(
                ranking.drop(3).mapIndexed { i, p -> "${i + 4}. ${p.name} (${p.score})" }.joinToString("    "),
                fontSize = 16.sp, color = Soft, textAlign = TextAlign.Center,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Noch eine Runde", strong = true, large = true, start = true, onClick = onAgain)
            Pill("Einstellungen", large = true, onClick = onLobby)
            Pill("Schließen", large = true, onClick = onClose)
        }
    }
}

@Composable
private fun Block(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Light)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(options: List<Pair<T, String>>, selected: T, onChoose: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) -> Pill(label, value == selected) { onChoose(value) } }
    }
}

@Composable
private fun Tag(label: String, light: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (light) Color(0xFF101012) else Light,
        modifier = Modifier.remoteClick(CircleShape, onClick = onClick).background(if (light) Light else Color(0xFF55555E)).padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

@Composable
private fun Pill(label: String, strong: Boolean = false, large: Boolean = false, start: Boolean = false, onClick: () -> Unit) {
    Text(
        label, fontSize = if (large) 19.sp else 15.sp, fontWeight = FontWeight.SemiBold, color = if (strong) Color(0xFF101012) else Light,
        modifier = Modifier.remoteClick(CircleShape, start, onClick).background(if (strong) Light else Raised)
            .padding(horizontal = if (large) 30.dp else 19.dp, vertical = if (large) 15.dp else 10.dp),
    )
}
