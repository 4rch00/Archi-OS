package com.nuvio.app.features.games

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/* ---------------------------------------------------------------- a new game */

/** What it is about, big enough for the sofa, and whose OK is still missing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Explained(view: QuizView, explain: QuizExplain, self: QuizPlayer?, onOkay: () -> Unit, onNext: () -> Unit) {
    if (explain.brief) return Announced(view, explain)
    val tall = LocalTallStage.current
    Column(
        Modifier.fillMaxSize().padding(if (tall) 28.dp else 64.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (tall) 16.dp else 24.dp, Alignment.CenterVertically),
    ) {
        if (!explain.pause) ShowText("Neues Spiel", if (tall) 22 else 28, color = Soft, weight = FontWeight.SemiBold)
        ShowText(explain.title, if (tall) 40 else 62, Modifier.popIn(explain.title), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
        explain.lines.forEachIndexed { i, line -> ShowText(if (explain.pause) line else "${i + 1}.  $line", if (tall) 22 else 32, Modifier.popIn("e$i", i * 4), weight = FontWeight.SemiBold, align = TextAlign.Center) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            view.players.filter { !it.out && !it.bot }.forEach { p ->
                val ready = p.id in explain.ready
                Column(Modifier.alpha(if (ready) 1f else 0.5f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(p, if (tall) 58 else 76, if (ready) Gold else Soft)
                    ShowText(if (ready) "✅ ${p.name}" else p.name, 19, weight = FontWeight.Bold, lines = 1)
                }
            }
        }
        ShowText(if (explain.pause) "Weiter geht es, wenn alle am Handy „Weiter“ tippen, oder gleich von selbst." else "Alles klar? Dann tippt am Handy auf „Verstanden“.", if (tall) 22 else 28, color = Gold, weight = FontWeight.SemiBold, align = TextAlign.Center)
        if (self != null && !self.out && self.id !in explain.ready) Pill(if (explain.pause) "👍 Weiter" else "👍 Verstanden", strong = true, large = true, start = true, onClick = onOkay)
        else Pill("Nicht warten", start = true, onClick = onNext)
    }
}

/** Everybody knows it already: its name, its rule, and three, two, one. */
@Composable
private fun Announced(view: QuizView, explain: QuizExplain) {
    val tall = LocalTallStage.current
    var count by remember { mutableStateOf(9) }
    LaunchedEffect(view.endsAt) {
        while (true) {
            count = ((view.left(System.currentTimeMillis()) + 999) / 1_000).toInt()
            delay(80)
        }
    }
    Column(Modifier.fillMaxSize().padding(if (tall) 28.dp else 64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 18.dp else 30.dp, Alignment.CenterVertically)) {
        ShowText(explain.title, if (tall) 46 else 92, color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
        explain.lines.forEach { ShowText(it, if (tall) 24 else 38, weight = FontWeight.SemiBold, align = TextAlign.Center) }
        ShowText(if (count in 1..3) "$count" else "", if (tall) 110 else 180, Modifier.popIn("count$count"), color = Light, weight = FontWeight.Black)
    }
}

/* ---------------------------------------------------------------- the buzzer */

@Composable
internal fun BuzzerStage(view: QuizView, buzz: Buzz, self: QuizPlayer?, onBuzz: (Int) -> Unit) {
    val tall = LocalTallStage.current
    val holder = view.players.firstOrNull { it.id == buzz.holder }
    val own = self != null && !self.out
    Column(
        Modifier.fillMaxSize().padding(if (tall) 28.dp else 56.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (tall) 18.dp else 26.dp, Alignment.CenterVertically),
    ) {
        ShowText("🔴 Buzzer-Frage ${buzz.step} von ${QuizGame.BUZZ_QUESTIONS}", if (tall) 24 else 32, color = Gold, weight = FontWeight.Bold)
        ShowText(buzz.question.text, if (tall) 32 else 52, Modifier.popIn("q${buzz.step}"), weight = FontWeight.Black, align = TextAlign.Center)
        when (buzz.stage) {
            BuzzStage.READ -> {
                ShowText(if (buzz.question.clip != null) "Hör erst zu …" else "Erst lesen …", if (tall) 30 else 46, color = Red, weight = FontWeight.Black, align = TextAlign.Center)
                ShowText("Wer vor Grün drückt, ist gesperrt und verliert ${QuizGame.BUZZ_EARLY} Punkte.", if (tall) 20 else 28, color = Soft, align = TextAlign.Center)
            }
            BuzzStage.OPEN -> {
                ShowText("🟢", if (tall) 40 else 64, Modifier.popIn("go${buzz.step}"))
                ShowText(if (buzz.wrong.isEmpty()) "Wer weiß es? Jetzt buzzern!" else "${holder?.name.orEmpty()} lag falsch: ${buzz.gained}. Wer weiß es besser?", if (tall) 26 else 38, color = Light, weight = FontWeight.Bold, align = TextAlign.Center)
                if (own && self!!.id !in buzz.locked) Pill("🔴 BUZZER", strong = true, large = true, start = true) { onBuzz(-1) }
                TimeLeft(view, if (buzz.wrong.isEmpty()) QuizGame.BUZZ_OPEN_MS else QuizGame.BUZZ_AGAIN_MS, Modifier.fillMaxWidth(0.7f))
            }
            BuzzStage.ANSWER -> if (holder != null) {
                Avatar(holder, if (tall) 110 else 150, Red)
                ShowText("${holder.name} war zuerst!", if (tall) 36 else 56, Modifier.popIn("b${buzz.turn}"), color = Gold, weight = FontWeight.Black)
                if (own && self!!.id == holder.id) OwnButtons(buzz.answers, onBuzz)
                TimeLeft(view, QuizGame.BUZZ_ANSWER_MS, Modifier.fillMaxWidth(0.7f))
            }
            BuzzStage.SHOW -> {
                ShowText("Richtig ist: ${buzz.question.right}", if (tall) 32 else 48, Modifier.popIn("s${buzz.turn}"), color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
                ShowText(if (holder != null && buzz.gained > 0) "${holder.name} bekommt +${buzz.gained}" else "Das wusste keiner.", if (tall) 24 else 34, color = Light, weight = FontWeight.Bold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            view.players.filter { !it.out }.take(if (tall) 6 else 12).forEach { p ->
                Column(Modifier.alpha(if (p.id in buzz.locked) 0.4f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(p, if (tall) 50 else 66, if (p.id == buzz.holder && buzz.stage == BuzzStage.ANSWER) Red else Soft)
                    ShowText((if (p.id in buzz.locked) "🔒 " else "") + p.name, 17, weight = FontWeight.Bold, lines = 1)
                    ShowText("${p.score}", 16, color = Soft)
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- the bomb */

/** Everybody stands in a ring, and the bomb flies from one to the next. */
@Composable
internal fun HotPotato(view: QuizView, hot: HotBomb, said: String?, self: QuizPlayer?, onHot: (Int) -> Unit) {
    val tall = LocalTallStage.current
    val people = view.players.filter { !it.out || it.id == hot.holder }
    val at = people.indexOfFirst { it.id == hot.holder }.coerceAtLeast(0)
    val holder = people.getOrNull(at) ?: return
    val own = self?.id == hot.holder && hot.stage == HotStage.RUN
    Row(Modifier.fillMaxSize().padding(if (tall) 24.dp else 40.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
    if (!tall && view.settings.tone != null) StandingHost(said, Modifier.width(320.dp).fillMaxHeight())
    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ShowText(if (hot.stage == HotStage.BOOM) "Bumm!" else "Bombe ${hot.lap} von ${QuizGame.HOT_LAPS}", if (tall) 54 else 72, Modifier.popIn("t${hot.stage == HotStage.BOOM}"), color = if (hot.stage == HotStage.BOOM) Red else Gold, weight = FontWeight.Black)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val face = if (people.size > 10) 84 else if (tall) 100 else 116
            val across = (maxWidth.value / 2 - face * 0.8f).coerceAtMost(if (tall) 250f else 480f)
            val down = maxHeight.value / 2 - face * 0.85f
            fun place(i: Int) = (2 * PI * i / people.size - PI / 2).let { Offset((cos(it) * across).toFloat(), (sin(it) * down).toFloat()) }
            people.forEachIndexed { i, player ->
                val spot = place(i)
                val has = player.id == hot.holder
                Column(Modifier.offset(spot.x.dp, spot.y.dp).alpha(if (has || hot.stage != HotStage.RUN) 1f else 0.75f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(player, face, if (has) Red else Gold.copy(alpha = 0.5f))
                    ShowText(player.name, 22, weight = FontWeight.Bold, lines = 1)
                    if (hot.stage == HotStage.BOOM) ShowText(if (has) (if (hot.lost > 0) "−${hot.lost}" else "nichts zu verlieren") else "+${QuizGame.SURVIVED}", 20, color = if (has) Red else Gold, weight = FontWeight.Bold)
                }
            }
            // It flies in a little arc and beats like a heart.
            val spot = place(at)
            val x by animateFloatAsState(spot.x * 0.72f, spring(0.75f, Spring.StiffnessLow), label = "x")
            val y by animateFloatAsState(spot.y * 0.60f, spring(0.55f, Spring.StiffnessLow), label = "y")
            if (hot.stage != HotStage.BOOM) Bomb(hot.stage == HotStage.RUN, Modifier.offset(x.dp, y.dp).size(if (tall) 110.dp else 140.dp))
            else Blast("${view.round}.${hot.lap}", Modifier.fillMaxSize())
            Column(Modifier.width(if (tall) 330.dp else 560.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    own && self != null -> {
                        ShowText(hot.task.text, if (tall) 26 else 34, weight = FontWeight.Bold, align = TextAlign.Center)
                        OwnButtons(hot.task.choices, onHot)
                    }
                    hot.stage == HotStage.INTRO -> ShowText("Wer sie hat, löst am Handy schnell eine kleine Aufgabe und wirft sie jemandem zu. ${holder.name} fängt an!", if (tall) 23 else 30, color = Light, weight = FontWeight.SemiBold, align = TextAlign.Center)
                    hot.stage == HotStage.RUN -> {
                        ShowText("${holder.name} hat sie!", if (tall) 32 else 46, Modifier.popIn("h${hot.passes}"), weight = FontWeight.Black, align = TextAlign.Center)
                        ShowText(hot.task.text, if (tall) 22 else 28, color = Soft, align = TextAlign.Center)
                    }
                    else -> ShowText("${holder.name} hat es erwischt!", if (tall) 32 else 46, Modifier.popIn("boom", 3), color = Light, weight = FontWeight.Black, align = TextAlign.Center)
                }
            }
        }
        if (tall && said != null) HostSays(said, 190)
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnButtons(labels: List<String>, onChoose: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        labels.forEachIndexed { i, label -> Pill(label, strong = true, large = true) { onChoose(i) } }
    }
}

@Composable
private fun Bomb(burning: Boolean, modifier: Modifier) {
    val beat by rememberInfiniteTransition(label = "bomb").animateFloat(0f, 1f, infiniteRepeatable(tween(260, easing = LinearEasing), RepeatMode.Reverse), label = "beat")
    Canvas(modifier.graphicsLayer { val s = 0.94f + 0.12f * beat; scaleX = s; scaleY = s }) {
        val r = size.minDimension * 0.34f
        val middle = Offset(size.width * 0.46f, size.height * 0.60f)
        drawCircle(Brush.radialGradient(listOf(Red.copy(alpha = 0.55f * beat), Color.Transparent), middle, r * 1.45f), r * 1.45f, middle)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF6A6A74), Color(0xFF1C1C22)), middle - Offset(r * 0.35f, r * 0.4f), r * 1.5f), r, middle)
        val neck = middle + Offset(r * 0.62f, -r * 0.82f)
        drawCircle(Color(0xFF3A3A42), r * 0.26f, neck)
        val end = neck + Offset(r * 0.45f, -r * 0.55f)
        drawLine(Color(0xFFD9B98A), neck, end, r * 0.13f)
        if (burning) {
            drawCircle(Gold.copy(alpha = 0.45f), r * (0.34f + 0.16f * beat), end)
            drawCircle(Color.White, r * 0.13f, end)
        }
    }
}

/** Rings and sparks that fly apart once. */
@Composable
private fun Blast(key: String, modifier: Modifier) {
    val time = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { time.animateTo(1f, tween(1_100)) }
    Canvas(modifier) {
        val t = time.value
        val far = size.minDimension * 0.75f * t
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 1 - t), Gold.copy(alpha = 0.8f * (1 - t)), Red.copy(alpha = 0.5f * (1 - t)), Color.Transparent), center, far.coerceAtLeast(1f)), far, center)
        for (i in 0 until 26) {
            val angle = 2 * PI * i / 26 + i % 3
            val out = far * (0.7f + (i % 5) * 0.16f)
            drawCircle((if (i % 2 == 0) Gold else Red).copy(alpha = 1 - t), 7f + i % 4 * 3, center + Offset((cos(angle) * out).toFloat(), (sin(angle) * out).toFloat()))
        }
    }
}

/* ---------------------------------------------------------------- the castle */

/** The finale: seven doors, and everybody decides on the phone how far to go. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CastleWalk(view: QuizView, castle: Castle, rules: List<String>, said: String?, self: QuizPlayer?, onCastle: (Boolean) -> Unit, onNext: () -> Unit) {
    val tall = LocalTallStage.current
    val main: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 16.dp else 20.dp)) {
            ShowText("Alucards Schloss", if (tall) 42 else 60, color = Gold, weight = FontWeight.Black)
            Doors(castle, Modifier.fillMaxWidth().height(if (tall) 110.dp else 190.dp))
            when (castle.stage) {
                CastleStage.INTRO -> {
                    rules.forEach { ShowText(it, if (tall) 21 else 27, color = Light, weight = FontWeight.SemiBold, align = TextAlign.Center) }
                    if (said != null) HostSays(said, if (tall) 180 else 230)
                }
                CastleStage.SHOW -> {
                    val find = castle.found.lastOrNull()
                    ShowText(find?.icon.orEmpty(), if (tall) 76 else 104, Modifier.popIn("i${castle.room}", 2))
                    ShowText(castle.text, if (tall) 26 else 36, Modifier.popIn("x${castle.room}", 4), color = if (find == CastleFind.ALUCARD) Red else Light, weight = FontWeight.Bold, align = TextAlign.Center)
                    if (said != null) HostSays(said, if (tall) 170 else 200) else Loot(view, castle)
                }
                CastleStage.CHOOSE -> {
                    if (self != null && self.id in castle.inside && self.id !in castle.choice) {
                        ShowText("Deine Beute: ${castle.loot[self.id] ?: 0}", 30, color = Gold, weight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Pill("🕯️ Tiefer hinein", large = !tall) { onCastle(true) }
                            Pill("🚪 Raus mit der Beute", strong = true, large = !tall) { onCastle(false) }
                        }
                    } else ShowText("Tiefer hinein oder raus mit der Beute? Entscheidet geheim am Handy!", if (tall) 26 else 36, weight = FontWeight.Bold, align = TextAlign.Center)
                    ShowText("Im nächsten Raum: ${castle.worth(castle.room + 1)} Punkte für jeden. Oder Alucard …", if (tall) 20 else 26, color = Soft, align = TextAlign.Center)
                    TimeLeft(view, QuizGame.CHOOSE_MS, Modifier.fillMaxWidth(if (tall) 1f else 0.7f))
                    Loot(view, castle)
                    if (!tall && view.settings.tone != null && view.players.size <= 8) ShowHost(null, Modifier.height(230.dp).width(159.dp))
                }
                CastleStage.DONE -> {
                    ShowText("Alle sind wieder draußen", if (tall) 32 else 44, Modifier.popIn("done"), weight = FontWeight.Black)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        view.players.sortedByDescending { castle.gain[it.id] ?: 0 }.forEachIndexed { i, player ->
                            val gain = castle.gain[player.id] ?: 0
                            Person(player, if (gain > 0) "+$gain" else if (gain < 0) "−${-gain}" else "±0", if (gain < 0) Red else Gold, Modifier.popIn(player.id, i + 2))
                        }
                    }
                }
            }
        }
    }
    if (tall) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            main(Modifier.fillMaxWidth())
            Ranking(view, true, Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                main(Modifier.weight(1f).fillMaxWidth())
                Pill("Überspringen", start = true, onClick = onNext)
            }
            SideRanking(view, true)
        }
    }
}

@Composable
internal fun Person(player: QuizPlayer, text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.background(Panel, CircleShape).padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Avatar(player, 52)
        Column {
            ShowText(player.name, 20, weight = FontWeight.Bold, lines = 1)
            ShowText(text, 19, color = color, weight = FontWeight.Bold)
        }
    }
}

/** Who is still inside with how much, and who got out. What somebody has chosen is not shown, only that. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Loot(view: QuizView, castle: Castle) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        view.players.filter { it.id in castle.inside }.forEach { player ->
            Person(player, "${castle.loot[player.id] ?: 0}" + if (player.id in castle.choice) "  ✓" else "", Gold)
        }
        view.players.filter { it.id in castle.left }.forEach { player -> Person(player, "draußen", Soft, Modifier.alpha(0.6f)) }
    }
}

@Composable
internal fun TimeLeft(view: QuizView, total: Long, modifier: Modifier) {
    var left by remember(view.endsAt) { mutableStateOf(total) }
    LaunchedEffect(view.endsAt) {
        while (true) {
            left = view.left(System.currentTimeMillis())
            delay(50)
        }
    }
    Canvas(modifier.height(12.dp)) {
        val corner = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(Raised, cornerRadius = corner)
        drawRoundRect(if (left < 4_000) Red else Gold, size = Size(size.width * (left / total.toFloat()).coerceIn(0f, 1f), size.height), cornerRadius = corner)
    }
}

/** The doors in a row: open ones show what was behind them, the next one glows. */
@Composable
private fun Doors(castle: Castle, modifier: Modifier) {
    val glow by rememberInfiniteTransition(label = "door").animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "glow")
    val arch = RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomStartPercent = 4, bottomEndPercent = 4)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(if (LocalTallStage.current) 8.dp else 16.dp)) {
        for (room in 1..Castle.ROOMS) {
            val find = castle.found.getOrNull(room - 1)
            val next = room == castle.room + 1 && castle.stage != CastleStage.DONE
            val wood = if (find == null) listOf(Color(0xFF5B3A1E), Color(0xFF2E1B0D)) else if (find == CastleFind.ALUCARD) listOf(Color(0xFF7A1730), Color(0xFF240710)) else listOf(Color(0xFFF0AB2E), Color(0xFF5B4312))
            Box(
                Modifier.weight(1f).fillMaxHeight().background(Brush.verticalGradient(wood), arch)
                    .border(if (next) 4.dp else 2.dp, if (next) Gold.copy(alpha = glow) else Color(0x55FFC857), arch),
                contentAlignment = Alignment.Center,
            ) {
                if (find != null) ShowText(find.icon, if (LocalTallStage.current) 30 else 54, Modifier.popIn("d$room")) else ShowText("$room", if (LocalTallStage.current) 24 else 42, color = Color(0xAAFFE3B0), weight = FontWeight.Black)
            }
        }
    }
}
