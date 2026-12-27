package com.nuvio.app.features.games

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// This file is the same in the PC, the TV and the phone app; what differs is in QuizPlatform.kt.

/** The same as on the phones: blue, gold, green, red, and black for the special one. */
private val TileColors = listOf(Color(0xFF2F6FD6), Color(0xFFC98A12), Color(0xFF219A63), Color(0xFFCF3F4C), Color(0xFF2C2A2C))
private val BallColors = listOf(Color(0xFF5B9BFF), Color(0xFFFFC857), Color(0xFF4FD38C), Color(0xFFFF6B78), Color(0xFFC792FF), Color(0xFF7FE3EF))
private val Inks = listOf(Color(0xFF1D1D22), Color(0xFFD23B46), Color(0xFF2563C9), Color(0xFF1F8A55), Color(0xFFC98A12))

/** One of the small games. It outlives its screen, like the quiz. */
internal class PartyRoom(val kind: PartyKind, private val memory: QuizMemory, val players: PlayerBook, val handheld: Boolean = false) {
    var view by mutableStateOf(PartyView())
        private set
    var sound by mutableStateOf(true)
    var voice by mutableStateOf(memory.get("voice") != "off")
    val game = PartyGame(kind, words = WordCheck::ask, onChange = {
        val before = view
        view = it
        if (it.options != before.options && before.options.isNotEmpty()) memory.put("set-${kind.key}", it.options.entries.joinToString(" ") { (key, value) -> "$key=$value" })
        // Played to the end, not stopped before.
        if (it.phase == PartyPhase.END && before.phase == PartyPhase.PLAY && it.complete) {
            it.seats.filter { seat -> !seat.bot && !seat.out && seat.id in it.points }.forEach { seat -> players.played(seat.id, kind.key, won = seat.id in it.winners, points = (it.points[seat.id] ?: 0).toLong()) }
        }
    })
    val server: PartyServer? = runCatching { PartyServer(game, GamePlayers.roomCode(memory), players).start() }.getOrNull()?.also { it.handheld = handheld }

    init {
        // The way it was played last time.
        memory.get("set-${kind.key}").orEmpty().split(' ').forEach { part -> part.substringAfter('=', "").toIntOrNull()?.let { game.option(part.substringBefore('='), it) } }
    }

    fun speaks(on: Boolean) {
        voice = on
        memory.put("voice", if (on) "on" else "off")
    }

    companion object {
        var open by mutableStateOf<PartyRoom?>(null)
    }
}

@Composable
internal fun PartyHost(room: PartyRoom, onClose: () -> Unit) {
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
    LaunchedEffect(view.phase) { if (room.sound) when (view.phase) { PartyPhase.PLAY -> playSound(QuizSound.READY); PartyPhase.END -> playSound(QuizSound.FANFARE); PartyPhase.LOBBY -> Unit } }
    val title = view.stage.firstNotNullOfOrNull { (it as? Block.Title)?.text }
    LaunchedEffect(title) { if (title != null && view.phase == PartyPhase.PLAY && room.sound) playSound(QuizSound.LOCK) }
    val count = view.seats.count { !it.bot }
    LaunchedEffect(count) { if (count > 0 && view.phase == PartyPhase.LOBBY && room.sound) playSound(QuizSound.JOIN) }
    LaunchedEffect(view.said) { view.said?.let { if (room.voice) speak(it) } }

    QuizBack { if (view.phase == PartyPhase.LOBBY) onClose() else game.lobby() }
    Box(Modifier.fillMaxSize().background(Stage)) {
        StageLights(moving = view.phase != PartyPhase.PLAY)
        when {
            view.paused -> PartyPause(view, address, game::resume, game::lobby)
            view.phase == PartyPhase.LOBBY -> PartyLobby(room, view, address, onClose)
            view.phase == PartyPhase.PLAY -> PartyStage(view, onPause = { game.pause() }, onFinish = game::finish)
            else -> PartyResult(view, onAgain = game::start, onLobby = game::lobby, onClose = onClose)
        }
    }
}

/* ---------------------------------------------------------------- before the game */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PartyLobby(room: PartyRoom, view: PartyView, address: String?, onClose: () -> Unit) {
    val game = room.game
    val kind = room.kind
    val needed = remember(view) { game.needed }
    val buttons: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.alpha(if (needed == 0) 1f else 0.4f)) { Pill("Los geht’s!", strong = true, large = true, start = true) { if (needed == 0) game.start() } }
            Pill(if (room.sound) "Ton an" else "Ton aus") { room.sound = !room.sound }
            Pill("Schließen", onClick = onClose)
        }
    }
    val settings: @Composable () -> Unit = {
        val people = view.seats.count { !it.bot }
        Block(if (people == 0) "Wer spielt mit?" else "${view.seats.size} am Tisch") {
            if (people == 0) ShowText("Scannt den Code und gebt euren Namen ein. Wer schon einmal da war, bekommt sein Profil zurück.", 20, color = Soft)
            else if (needed > 0) ShowText(if (needed == 1) "Es fehlt noch 1 Mitspieler." else "Es fehlen noch $needed Mitspieler.", 20, color = Gold, weight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                view.seats.forEach { seat ->
                    Column(
                        Modifier.popIn(seat.id).alpha(if (seat.away) 0.45f else 1f).width(150.dp).background(Panel, RoundedCornerShape(22.dp)).padding(vertical = 14.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Face(seat, 76)
                        ShowText(seat.name, 20, weight = FontWeight.Bold, align = TextAlign.Center, lines = 2)
                        ShowText(if (seat.bot) "spielt mit" else room.players.record(seat.id, kind.key).ifEmpty { "zum ersten Mal hier" }, 14, color = Soft, align = TextAlign.Center, lines = 2)
                        if (seat.id == view.leader) ShowText("👑 Spielleiter", 15, color = Gold, weight = FontWeight.SemiBold)
                        if (!seat.bot) ShowText("Entfernen", 14, Modifier.press(CircleShape) { game.remove(seat.id) }.padding(horizontal = 8.dp, vertical = 3.dp), color = Soft)
                    }
                }
            }
        }
        kind.options.filter { option -> option.onlyWhen?.let { view.options[it.first] == it.second } != false }.forEach { option ->
            val now = view.options[option.key] ?: option.standard
            Block(option.title) {
                if (option.multi) FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    option.choices.forEach { (bit, label) -> Pill(label, now shr bit and 1 == 1) { game.option(option.key, now xor (1 shl bit)) } }
                } else Choices(option.choices, now) { game.option(option.key, it) }
            }
        }
        Block("Extras") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (kind.bot) Pill("🧛 Alucard spielt mit", view.withBot) { game.bot(!view.withBot) }
                Pill("Sprüche", view.talk) { game.talk(!view.talk) }
                if (view.talk) Pill(if (room.voice) "🔊 spricht" else "🔇 nur Text") { room.speaks(!room.voice) }
            }
        }
        Block("So geht’s") { kind.rules.forEach { ShowText("·  $it", 18, color = Soft) } }
    }
    if (LocalTallStage.current) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) { JoinCode(address, 300) { Logo(kind.logo, 340) } }
                settings()
            }
            buttons()
        }
        return
    }
    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 44.dp), horizontalArrangement = Arrangement.spacedBy(52.dp)) {
        Column(Modifier.width(440.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) { JoinCode(address, 356) { Logo(kind.logo, 340) } }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            buttons()
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(24.dp)) { settings() }
        }
    }
}

/* ---------------------------------------------------------------- the game */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartyStage(view: PartyView, onPause: () -> Unit, onFinish: () -> Unit) {
    val tall = LocalTallStage.current
    Column(Modifier.fillMaxSize().padding(horizontal = if (tall) 28.dp else 56.dp, vertical = if (tall) 24.dp else 34.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        PartyClock(view)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            view.seats.filter { it.id in view.points }.forEach { seat ->
                Row(
                    Modifier.alpha(if (seat.out) 0.35f else 1f).background(Panel, CircleShape).padding(start = 6.dp, end = 18.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Face(seat, 40)
                    ShowText(seat.name, 19, weight = FontWeight.Bold, lines = 1)
                    ShowText("${view.points[seat.id] ?: 0}", 19, color = Gold, weight = FontWeight.Black)
                }
            }
        }
        Fitted(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                view.stage.forEach { PartyBlock(it, tall) }
            }
        }
        // On a phone he gets the whole width, the buttons go below him.
        if (tall) view.said?.let { AlucardSays(it, 84) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { if (!tall) view.said?.let { AlucardSays(it, 104) } }
            Pill("Pause", start = true, onClick = onPause)
            Pill("Beenden", onClick = onFinish)
        }
    }
}

/** Shows everything there is: a little is shown large, and what would be too high gets smaller instead of being cut off. */
@Composable
private fun Fitted(modifier: Modifier, content: @Composable () -> Unit) {
    Layout({ Box { content() } }, modifier) { measurables, constraints ->
        val width = (constraints.maxWidth / LARGE).toInt()
        val placeable = measurables.single().measure(Constraints(minWidth = width, maxWidth = width))
        val factor = minOf(LARGE, constraints.maxHeight.toFloat() / placeable.height.coerceAtLeast(1))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.placeWithLayer((constraints.maxWidth - width) / 2, ((constraints.maxHeight - placeable.height * factor) / 2).toInt().coerceAtLeast(0)) {
                scaleX = factor
                scaleY = factor
                transformOrigin = TransformOrigin(0.5f, 0f)
            }
        }
    }
}

private const val LARGE = 1.3f

@Composable
private fun PartyClock(view: PartyView) {
    // The room is kept, so nothing jumps between a turn with and one without a clock.
    var left by remember(view.endsAt) { mutableStateOf(1f) }
    LaunchedEffect(view.endsAt) {
        while (view.timed) {
            left = view.left(System.currentTimeMillis()) / view.total.coerceAtLeast(1).toFloat()
            delay(100)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(10.dp).alpha(if (view.timed) 1f else 0f)) {
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(Raised, cornerRadius = corner)
        drawRoundRect(if (left < 0.25f) Red else Gold, size = Size(size.width * left.coerceIn(0f, 1f), size.height), cornerRadius = corner)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PartyBlock(block: Block, tall: Boolean) {
    val spread = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)
    when (block) {
        is Block.Title -> ShowText(block.text, if (tall) 34 else 46, color = Light, weight = FontWeight.Black, align = TextAlign.Center)
        is Block.Line -> if (block.text.isNotEmpty()) ShowText(
            block.text, if (tall) 21 else 26, align = TextAlign.Center,
            color = when (block.tone) { Tone.SOFT -> Soft; Tone.PLAIN -> Light; Tone.GOLD -> Gold; Tone.RED -> Red },
            weight = if (block.tone == Tone.GOLD || block.tone == Tone.RED) FontWeight.Bold else FontWeight.Normal,
        )
        is Block.Big -> ShowText(block.text, if (block.text.length > 6) (if (tall) 52 else 80) else (if (tall) 90 else 130), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
        is Block.Tiles -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (block.title.isNotEmpty()) ShowText(block.title, 20, color = Soft)
            FlowRow(horizontalArrangement = spread, verticalArrangement = Arrangement.spacedBy(12.dp)) { block.tiles.forEach { PartyTile(it, tall) } }
        }
        is Block.Dice -> FlowRow(horizontalArrangement = spread, verticalArrangement = Arrangement.spacedBy(14.dp)) { block.dice.forEach { DieFace(it, if (tall) 84 else 130) } }
        is Block.People -> FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            block.rows.forEach { row ->
                val shape = RoundedCornerShape(16.dp)
                Column(Modifier.alpha(if (row.out) 0.45f else 1f).widthIn(max = 560.dp).background(Raised, shape).border(2.dp, if (row.on) Gold else Color.Transparent, shape).padding(horizontal = 18.dp, vertical = 9.dp)) {
                    ShowText(row.name, 23, weight = FontWeight.Bold)
                    ShowText(row.text, 21, color = if (row.on) Gold else Soft)
                }
            }
        }
        is Block.Drawing -> block.strokes?.let { Sketch(it, if (tall) 540 else 560) }
        is Block.Golf -> GolfField(block, if (tall) 584 else 1000)
        // Only for the phones.
        is Block.Choices, is Block.Ask, is Block.Form, is Block.Secret -> Unit
    }
}

@Composable
private fun PartyTile(tile: Tile, tall: Boolean) {
    val shape = RoundedCornerShape(16.dp)
    val word = tile.label.length > 3
    Column(
        Modifier.then(if (word) Modifier.widthIn(min = 120.dp, max = 520.dp) else Modifier.widthIn(min = if (tall) 84.dp else 108.dp).height(if (tall) 112.dp else 146.dp))
            .background(if (tile.color < 0) Raised else TileColors[tile.color.coerceAtMost(4)], shape)
            .border(3.dp, if (tile.on) Gold else Color(0x33FFFFFF), shape).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (tile.label.isNotEmpty()) ShowText(tile.label, if (word) (if (tall) 22 else 27) else (if (tall) 40 else 54), color = Color.White, weight = FontWeight.Black, align = TextAlign.Center)
        if (tile.small.isNotEmpty()) ShowText(tile.small, 16, color = Color.White, align = TextAlign.Center)
    }
}

private val Pips = listOf(emptyList(), listOf(4), listOf(0, 8), listOf(0, 4, 8), listOf(0, 2, 6, 8), listOf(0, 2, 4, 6, 8), listOf(0, 2, 3, 5, 6, 8))

@Composable
private fun DieFace(die: Die, width: Int) {
    Canvas(Modifier.size(width.dp)) {
        drawRoundRect(if (die.held) Gold else Light, cornerRadius = CornerRadius(size.width * 0.2f))
        Pips.getOrElse(die.value) { emptyList() }.forEach { at ->
            drawCircle(Ink, size.width * 0.09f, Offset(size.width * (0.24f + 0.26f * (at % 3)), size.height * (0.24f + 0.26f * (at / 3))))
        }
    }
}

@Composable
private fun Sketch(strokes: List<String>, width: Int) {
    // Read once each, only the new ones cost anything.
    val read = remember { HashMap<String, Triple<Color, Float, FloatArray>?>() }
    val lines = strokes.mapNotNull { text ->
        read.getOrPut(text) {
            val part = text.split(';')
            val points = part.getOrNull(2)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
            if (points == null || points.size < 2) null else Triple(Inks.getOrElse(part[0].toIntOrNull() ?: 0) { Inks[0] }, part[1].toFloatOrNull() ?: 14f, points)
        }
    }
    Canvas(Modifier.size(width.dp).background(Light, RoundedCornerShape(24.dp))) {
        val k = size.width / 1000f
        lines.forEach { (color, thick, points) ->
            val path = Path()
            path.moveTo(points[0] * k, points[1] * k)
            if (points.size < 4) path.lineTo(points[0] * k + 0.5f, points[1] * k)
            for (i in 2 until points.size - 1 step 2) path.lineTo(points[i] * k, points[i + 1] * k)
            drawPath(path, color, style = Stroke(thick * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun GolfField(golf: Block.Golf, width: Int) {
    val shot = golf.shot
    var at by remember(shot?.id) { mutableStateOf(if (shot == null) -1f else 0f) }
    LaunchedEffect(shot?.id) {
        if (shot == null) return@LaunchedEffect
        val start = withFrameMillis { it }
        val last = shot.path.size / 2 - 1f
        while (at < last) at = withFrameMillis { ((it - start) / Golf.SAMPLE_MS.toFloat()).coerceAtMost(last) }
        at = -1f
    }
    Canvas(Modifier.width(width.dp).aspectRatio(1000f / 560f)) {
        val k = size.width / 1000f
        val round = CornerRadius(10f * k)
        fun box(r: FloatArray, color: Color) = drawRoundRect(color, Offset(r[0] * k, r[1] * k), Size((r[2] - r[0]) * k, (r[3] - r[1]) * k), round)
        fun disc(x: Float, y: Float, radius: Float, color: Color) = drawCircle(color, radius * k, Offset(x * k, y * k))
        val course = golf.course
        drawRoundRect(Color(0xFF1D5A37), cornerRadius = CornerRadius(24f * k))
        course.sand.forEach { box(it, Color(0xFFC9A861)) }
        course.blood.forEach { box(it, Color(0xFF7D1420)) }
        disc(course.holeX, course.holeY, Golf.HOLE, Color(0xFF08130C))
        course.walls.forEach { box(it, Color(0xFF4B3323)) }
        course.bumpers.forEach { (x, y, r) ->
            disc(x, y, r, Color(0xFF17171B))
            disc(x - r * 0.33f, y - r * 0.1f, r * 0.13f, Color(0xFFE5484D))
            disc(x + r * 0.33f, y - r * 0.1f, r * 0.13f, Color(0xFFE5484D))
        }
        golf.balls.forEachIndexed { i, ball ->
            val rolling = shot != null && shot.ball == i && at >= 0f
            if (ball.done && !rolling) return@forEachIndexed
            var x = ball.x
            var y = ball.y
            if (rolling) {
                val path = shot!!.path
                val from = at.toInt().coerceAtMost(path.size / 2 - 1)
                val to = (from + 1).coerceAtMost(path.size / 2 - 1)
                val part = at - from
                x = path[2 * from] + (path[2 * to] - path[2 * from]) * part
                y = path[2 * from + 1] + (path[2 * to + 1] - path[2 * from + 1]) * part
            }
            disc(x + 2, y + 3, Golf.BALL, Color(0x66000000))
            disc(x, y, Golf.BALL, BallColors[ball.color % BallColors.size])
            if (ball.turn) drawCircle(Color.White, 17f * k, Offset(x * k, y * k), style = Stroke(3f * k))
        }
        drawRoundRect(Color(0xFF6B4A33), cornerRadius = CornerRadius(24f * k), style = Stroke(8f * k))
    }
}

/* ---------------------------------------------------------------- pause and end */

@Composable
private fun PartyPause(view: PartyView, address: String?, onResume: () -> Unit, onStop: () -> Unit) {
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
            ShowText("Wir warten auf $names. Sobald alle zurück sind, geht es weiter.", 28, align = TextAlign.Center)
            if (address != null) Box(Modifier.size(210.dp).background(GoldBrush, RoundedCornerShape(26.dp)).padding(10.dp)) { QuizCode(address, Modifier) }
        } else if (view.pausedBy != null) {
            ShowText("${view.name(view.pausedBy)} hat angehalten.", 28)
        }
        Pill(if (names.isEmpty()) "Weiter" else "Ohne $names weitermachen", strong = true, large = true, start = true, onClick = onResume)
        Pill("Spiel abbrechen", onClick = onStop)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartyResult(view: PartyView, onAgain: () -> Unit, onLobby: () -> Unit, onClose: () -> Unit) {
    val tall = LocalTallStage.current
    val winners = view.seats.filter { it.id in view.winners }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (tall) 28.dp else 56.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { winners.take(6).forEach { Box(Modifier.popIn(it.id)) { Face(it, if (tall) 90 else 130) } } }
        ShowText(
            when (winners.size) { 0 -> "Das war’s!"; 1 -> "${winners[0].name} gewinnt!"; else -> winners.joinToString(" & ") { it.name } + " gewinnen!" },
            if (tall) 40 else if (winners.size > 2) 44 else 62, Modifier.popIn("winner", 2), color = Gold, weight = FontWeight.Black, align = TextAlign.Center,
        )
        ShowText(view.ending, if (tall) 22 else 28, align = TextAlign.Center)
        view.said?.let { AlucardSays(it, if (tall) 104 else 140) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            view.ranking.forEach { seat -> ShowText("${seat.avatar} ${seat.name}  ${view.points[seat.id] ?: 0}", 22, Modifier.background(Raised, CircleShape).padding(horizontal = 20.dp, vertical = 10.dp), weight = FontWeight.SemiBold) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Noch ein Spiel", strong = true, large = true, start = true, onClick = onAgain)
            Pill("Einstellungen", large = true, onClick = onLobby)
            Pill("Schließen", large = true, onClick = onClose)
        }
    }
    if (winners.isNotEmpty()) Confetti("party${view.moves}")
}
