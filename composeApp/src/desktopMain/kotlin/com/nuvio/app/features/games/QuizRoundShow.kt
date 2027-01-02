package com.nuvio.app.features.games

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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/* ---------------------------------------------------------------- matching, sorting, picking */

/** What there is to choose from, and afterwards how it belongs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskBoard(view: QuizView, task: QuizTask, revealed: Boolean, self: QuizPlayer?, onSolve: (List<Int>) -> Unit) {
    val tall = LocalTallStage.current
    val size = if (tall) 21 else 27
    if (!revealed && self != null && self.solved == null) return OwnTask(view.round, task, onSolve)
    Column(verticalArrangement = Arrangement.spacedBy(if (tall) 10.dp else 14.dp)) {
        when {
            task.form == QuizForm.MATCH && !revealed -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (tall) 14.dp else 60.dp)) {
                listOf(task.left, task.items).forEachIndexed { side, texts ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        texts.forEachIndexed { i, text -> Chip(text, size, Modifier.fillMaxWidth().popIn("m${view.round}$side", i + side * 2), if (side == 0) Raised else Color(0xFF3D2E10)) }
                    }
                }
            }
            task.form == QuizForm.MATCH -> task.solved.chunked(if (tall) 1 else 2).forEachIndexed { row, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { pair.forEachIndexed { i, text -> Chip(text, size, Modifier.weight(1f).popIn("s${view.round}", row * 2 + i), Gold, Ink) } }
            }
            task.form == QuizForm.SORT && revealed -> FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                task.solved.forEachIndexed { i, text -> Chip(text, size, Modifier.popIn("s${view.round}", i * 2), Gold, Ink) }
            }
            else -> task.items.withIndex().chunked(if (tall) 2 else if (task.items.size > 6) 5 else 3).forEach { part ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    part.forEach { (i, text) ->
                        val hit = revealed && i in task.solution
                        val color = if (!hit) Raised else if (task.form == QuizForm.OUT) Red else Gold
                        Chip(text, if (tall) 20 else 24, Modifier.weight(1f).alpha(if (revealed && !hit && task.form == QuizForm.PICK) 0.35f else 1f).popIn("p${view.round}", i), color, if (hit) Ink else Light)
                    }
                }
            }
        }
        if (!revealed) {
            val done = view.players.firstOrNull { !it.bot && it.solved != null }
            ShowText(
                if (done == null) "${task.form.how} Ohne Zeitdruck: Die Uhr läuft erst, wenn jemand fertig ist." else "${done.name} ist fertig! Jetzt läuft die Uhr.",
                if (tall) 20 else 25, color = Gold, weight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun Chip(text: String, size: Int, modifier: Modifier, color: Color, ink: Color = Light) {
    Box(modifier.background(color, RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 15.dp), contentAlignment = Alignment.Center) {
        ShowText(text, size, color = ink, weight = FontWeight.Bold, align = TextAlign.Center)
    }
}

/** For whoever plays on the screen the game runs on. */
@Composable
private fun OwnTask(round: Int, task: QuizTask, onSolve: (List<Int>) -> Unit) {
    val places = when (task.form) {
        QuizForm.MATCH -> task.left
        QuizForm.SORT -> task.items.indices.map { "${it + 1}." }
        else -> emptyList()
    }
    var chosen by remember(round) { mutableStateOf<List<Int>>(if (places.isEmpty()) emptyList() else List(places.size) { -1 }) }
    val full = chosen.size == task.need && -1 !in chosen
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        places.forEachIndexed { i, place ->
            Row(
                Modifier.fillMaxWidth().press(RoundedCornerShape(14.dp)) { chosen = chosen.mapIndexed { k, v -> if (k == i) -1 else v } }
                    .background(Raised, RoundedCornerShape(14.dp)).border(2.dp, if (i == chosen.indexOf(-1)) Gold else Color.Transparent, RoundedCornerShape(14.dp)).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ShowText(place, 20, Modifier.weight(1f), weight = FontWeight.Bold)
                ShowText(task.items.getOrNull(chosen.getOrElse(i) { -1 }) ?: "…", 20, Modifier.weight(1f), color = Gold, weight = FontWeight.Bold)
            }
        }
        task.items.withIndex().chunked(2).forEach { part ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                part.forEach { (i, text) ->
                    val on = i in chosen
                    Chip(text, 20, Modifier.weight(1f).press(RoundedCornerShape(18.dp)) {
                        chosen = when {
                            places.isEmpty() -> if (on) chosen - i else if (chosen.size < task.need) chosen + i else chosen
                            on -> chosen.map { if (it == i) -1 else it }
                            else -> chosen.indexOf(-1).let { free -> if (free < 0) chosen else chosen.mapIndexed { k, v -> if (k == free) i else v } }
                        }
                    }, if (on) Gold else Raised, if (on) Ink else Light)
                }
            }
        }
        Box(Modifier.alpha(if (full) 1f else 0.35f)) { Pill("Fertig", strong = true, large = true) { if (full) onSolve(chosen) } }
    }
}

/** The question while the fog clears. */
@Composable
internal fun throughFog(view: QuizView): String {
    var part by remember(view.round) { mutableStateOf(0f) }
    LaunchedEffect(view.endsAt) {
        while (part < 1f) {
            part = ((1f - view.left(System.currentTimeMillis()) / view.millis.toFloat()) / FOG_CLEARS).coerceIn(0f, 1f)
            delay(120)
        }
    }
    return foggy(view.question, part)
}

/* ---------------------------------------------------------------- the race */

/** Everybody has a lane, and every right answer is a step ahead. */
@Composable
internal fun Race(view: QuizView, race: Sprint, said: String?, self: QuizPlayer?, onSprint: (Int, Boolean) -> Unit) {
    val tall = LocalTallStage.current
    val people = view.players.filter { !it.out }
    val goal = maxOf(10, people.maxOfOrNull { race.right(it.id) - race.wrong(it.id) } ?: 0)
    val main: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(if (tall) 14.dp else 18.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            ShowText("Wahr oder falsch?", if (tall) 46 else 72, Modifier.popIn("race"), color = Gold, weight = FontWeight.Black)
            when (race.stage) {
                SprintStage.INTRO -> {
                    ShowText("30 Sekunden, jeder in seinem Tempo am Handy. Richtig bringt ${Sprint.EACH} Punkte, falsch kostet ${Sprint.EACH}. Der Beste bekommt ${QuizGame.SPRINT_BEST} dazu.", if (tall) 24 else 34, weight = FontWeight.SemiBold, align = TextAlign.Center)
                    if (said != null) HostSays(said, if (tall) 190 else 300)
                }
                else -> {
                    people.take(if (tall) 9 else 10).forEach { p ->
                        val ahead = (race.right(p.id) - race.wrong(p.id)).coerceAtLeast(0)
                        val far by androidx.compose.animation.core.animateFloatAsState(0.16f + 0.84f * ahead / goal, label = "lane")
                        Box(Modifier.fillMaxWidth().height(if (people.size > 6 || tall) 48.dp else 66.dp).background(Raised, CircleShape), contentAlignment = Alignment.CenterStart) {
                            Row(
                                Modifier.fillMaxWidth(far.coerceIn(0.16f, 1f)).fillMaxHeight().background(GoldBrush, CircleShape).padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                ShowText(p.name, if (tall) 18 else 22, Modifier.weight(1f, fill = false), color = Ink, weight = FontWeight.Bold, lines = 1)
                                FacePicture(p.avatar, if (tall) 34 else 46)
                            }
                        }
                    }
                    if (race.stage == SprintStage.RUN) {
                        TimeLeft(view, QuizGame.SPRINT_MS, Modifier.fillMaxWidth())
                        val turn = race.done[self?.id].orEmpty().size
                        val claim = race.claims.getOrNull(turn)
                        if (self != null && claim != null) {
                            ShowText(claim.topic, 20, color = Soft)
                            ShowText(claim.text, 30, weight = FontWeight.Black, align = TextAlign.Center)
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Pill("✘ Falsch", large = true) { onSprint(turn, false) }
                                Pill("✔ Stimmt", strong = true, large = true) { onSprint(turn, true) }
                            }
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
    } else Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        main(Modifier.weight(1f).fillMaxHeight())
        SideRanking(view, true)
    }
}

/* ---------------------------------------------------------------- stealing */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Robbery(view: QuizView, theft: Theft, self: QuizPlayer?, onSteal: (Int) -> Unit) {
    val tall = LocalTallStage.current
    val thief = view.players.firstOrNull { it.id == theft.thief } ?: return
    val victim = view.players.firstOrNull { it.id == theft.victim }
    Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 24.dp else 34.dp, Alignment.CenterVertically)) {
        ShowText("Punkteklau!", if (tall) 58 else 92, Modifier.popIn("theft"), color = Gold, weight = FontWeight.Black)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tall) 20.dp else 60.dp)) {
            Thief(thief, if (theft.taken > 0) "+${theft.taken}" else "", Gold, tall)
            ShowText("🦊", if (tall) 60 else 110, Modifier.popIn("fox${victim?.id}"))
            if (victim != null) Box(Modifier.popIn(victim.id)) { Thief(victim, "−${theft.taken}", Red, tall) }
        }
        if (victim != null) ShowText("${thief.name} bestiehlt ${victim.name}!", if (tall) 32 else 50, weight = FontWeight.Bold, align = TextAlign.Center)
        else {
            ShowText("${thief.name} war am schnellsten. Wen trifft es?", if (tall) 30 else 44, weight = FontWeight.Bold, align = TextAlign.Center)
            FlowRow(Modifier.fillMaxWidth(if (tall) 1f else 0.8f), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                view.victims.forEachIndexed { i, p ->
                    if (self?.id == thief.id) Pill("${p.avatar} ${p.name}", strong = true, large = true) { onSteal(i) }
                    else Person(p, "${p.score}", Gold, Modifier.popIn(p.id, i))
                }
            }
            TimeLeft(view, QuizGame.STEAL_MS, Modifier.fillMaxWidth(if (tall) 1f else 0.5f))
        }
    }
}

@Composable
private fun Thief(player: QuizPlayer, text: String, color: Color, tall: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Avatar(player, if (tall) 130 else 190, color)
        ShowText(player.name, if (tall) 26 else 34, weight = FontWeight.Bold, lines = 1)
        ShowText(text, if (tall) 26 else 34, color = color, weight = FontWeight.Black)
    }
}

/* ---------------------------------------------------------------- the finales without the castle */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShowdownStage(view: QuizView, show: Showdown, said: String?, self: QuizPlayer?, onShow: (Int, Int) -> Unit, onNext: () -> Unit) {
    val tall = LocalTallStage.current
    val open = self != null && !self.out && self.id !in show.picks
    val main: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (tall) 18.dp else 26.dp, Alignment.CenterVertically)) {
            ShowText("${show.kind.icon} ${show.kind.title}", if (tall) 42 else 60, color = Gold, weight = FontWeight.Black, align = TextAlign.Center)
            when (show.stage) {
                ShowStage.INTRO -> {
                    show.rules.forEachIndexed { i, rule -> ShowText(rule, if (tall) 24 else 34, Modifier.popIn("r$i", i * 5), weight = FontWeight.SemiBold, align = TextAlign.Center) }
                    if (said != null) HostSays(said, if (tall) 180 else 260)
                }
                ShowStage.BET -> if (show.cup != null) {
                    CupTree(view, show.cup, Modifier.fillMaxWidth())
                    ShowText("Wer gewinnt das Finale?", if (tall) 34 else 56, Modifier.popIn("bet"), weight = FontWeight.Black, align = TextAlign.Center)
                    ShowText("Alle anderen tippen am Handy. Richtig getippt bringt ${ShowdownRules.CUP_TIP} Punkte.", if (tall) 22 else 30, color = Gold, weight = FontWeight.SemiBold, align = TextAlign.Center)
                    if (open && self!!.id !in show.cup.finalists) Options(show.options) { onShow(show.step, it) }
                    TimeLeft(view, ShowdownRules.CUP_BET_MS, Modifier.fillMaxWidth(0.7f))
                } else if (show.kind == FinaleKind.BOXES) {
                    ShowText("Frage ${show.step} von ${ShowdownRules.BOX_STEPS}: Der Erste mit der richtigen Antwort öffnet eine Kiste!", if (tall) 22 else 28, color = Gold, weight = FontWeight.Bold, align = TextAlign.Center)
                    Asked(show, open, onShow)
                    TimeLeft(view, ShowdownRules.ANSWER_MS, Modifier.fillMaxWidth(0.7f))
                    Everyone(view, show)
                } else {
                    ShowText("Frage ${show.step} von ${ShowdownRules.BET_STEPS}", 28, color = Soft)
                    ShowText(show.category, if (tall) 56 else 92, Modifier.popIn("b${show.step}"), weight = FontWeight.Black, align = TextAlign.Center)
                    ShowText("Wie viel traust du dir zu? Setz am Handy.", if (tall) 24 else 34, color = Gold, weight = FontWeight.SemiBold, align = TextAlign.Center)
                    if (open) Options(show.options) { onShow(show.step, it) }
                    TimeLeft(view, ShowdownRules.BET_MS, Modifier.fillMaxWidth(0.7f))
                    Everyone(view, show)
                }
                ShowStage.PLAY -> when (show.kind) {
                    FinaleKind.HIDE -> {
                        Rooms(show)
                        ShowText("Sucht euch am Handy ein Versteck. Psst!", if (tall) 26 else 38, weight = FontWeight.Bold, align = TextAlign.Center)
                        if (open) Options(show.options) { onShow(show.step, it) }
                        TimeLeft(view, ShowdownRules.HIDE_MS, Modifier.fillMaxWidth(0.7f))
                        Everyone(view, show)
                    }
                    FinaleKind.HIGHER -> {
                        ShowText(show.category, if (tall) 26 else 36, color = Soft, weight = FontWeight.SemiBold, align = TextAlign.Center)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (tall) 14.dp else 36.dp)) {
                            Versus(show.answers.getOrElse(0) { "" }, show.answers.getOrElse(1) { "" }, false, Modifier.weight(1f))
                            Versus(show.answers.getOrElse(2) { "" }, "?", true, Modifier.weight(1f).popIn("v${show.step}"))
                        }
                        if (open && show.alive(self!!.id)) Options(show.options) { onShow(show.step, it) }
                        else ShowText(show.options.joinToString("   oder   "), if (tall) 26 else 40, color = Gold, weight = FontWeight.Black)
                        TimeLeft(view, ShowdownRules.HIGHER_MS, Modifier.fillMaxWidth(0.7f))
                        Everyone(view, show)
                    }
                    FinaleKind.MAP -> {
                        ShowText("Ort ${show.step} von ${ShowdownRules.MAP_STEPS}  ·  ${show.category}", if (tall) 20 else 26, color = Soft, weight = FontWeight.SemiBold)
                        ShowText(show.question, if (tall) 34 else 50, Modifier.popIn("m${show.step}"), weight = FontWeight.Black, align = TextAlign.Center)
                        MapBoard(view, show, if (tall) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(), if (open) ({ pin -> onShow(show.step, pin) }) else null)
                        ShowText("Tippt auf die Karte auf eurem Handy!", if (tall) 20 else 26, color = Gold, weight = FontWeight.Bold)
                        TimeLeft(view, ShowdownRules.MAP_MS, Modifier.fillMaxWidth(0.7f))
                        if (tall) Everyone(view, show)
                    }
                    FinaleKind.CUP -> {
                        show.cup?.let { cup ->
                            CupTree(view, cup, Modifier.fillMaxWidth())
                            ShowText("${cup.title}  ·  Frage ${cup.question}" + if (cup.question > cup.questions) ": Verlängerung!" else " von ${cup.questions}", if (tall) 22 else 30, color = Gold, weight = FontWeight.Bold)
                        }
                        Asked(show, open, onShow)
                        TimeLeft(view, ShowdownRules.LAST_MS, Modifier.fillMaxWidth(0.7f))
                        Everyone(view, show)
                    }
                    FinaleKind.BOXES -> {
                        Boxes(view, show)
                        ShowText(show.text, if (tall) 26 else 38, weight = FontWeight.Bold, align = TextAlign.Center)
                        ShowText("Jetzt wird eine Kiste geöffnet …", if (tall) 22 else 28, color = Gold, weight = FontWeight.Bold)
                        if (open && self!!.id == show.holder) Options(show.options) { onShow(show.step, it) }
                        TimeLeft(view, ShowdownRules.HIDE_MS, Modifier.fillMaxWidth(0.7f))
                        Everyone(view, show)
                    }
                    else -> {
                        if (show.kind in FinaleKind.races) ShowText(if (show.kind == FinaleKind.TOWER) "Wer ist zuerst im ${ShowdownRules.FLOORS}. Stock?" else "${show.kind.icon} Frage ${show.step} von ${ShowdownRules.steps(show.kind)}", if (tall) 24 else 32, color = Gold, weight = FontWeight.Black)
                        if (show.kind == FinaleKind.CROWN) ShowText("Frage ${show.step} von ${ShowdownRules.CROWN_STEPS}   ·   👑 " + (view.players.firstOrNull { it.id == show.holder }?.name ?: "noch frei"), if (tall) 24 else 32, color = Gold, weight = FontWeight.Black)
                        Asked(show, open, onShow)
                        TimeLeft(view, if (show.kind == FinaleKind.LAST || show.kind == FinaleKind.CROWN || show.kind in FinaleKind.races) ShowdownRules.LAST_MS else ShowdownRules.ANSWER_MS, Modifier.fillMaxWidth(0.7f))
                        Everyone(view, show)
                    }
                }
                ShowStage.SHOW -> {
                    if (show.kind == FinaleKind.HIDE) Rooms(show)
                    show.cup?.let { CupTree(view, it, Modifier.fillMaxWidth()) }
                    if (show.kind == FinaleKind.MAP) {
                        MapBoard(view, show, if (tall) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(), null)
                        show.spot?.let { spot -> QuizInfo.of(show.question, spot.name) }?.let { GoodToKnow(it, QuizInfo.source(show.question), Modifier.widthIn(max = 1_000.dp)) }
                    }
                    if (show.kind == FinaleKind.BOXES && show.inside.isNotEmpty()) Boxes(view, show)
                    if (show.kind == FinaleKind.BET || show.kind == FinaleKind.CROWN || show.kind in FinaleKind.races) ShowText(show.question, if (tall) 24 else 34, color = Soft, weight = FontWeight.Bold, align = TextAlign.Center)
                    ShowText(show.text, if (tall) 32 else 48, Modifier.popIn("t${show.step}", 2), weight = FontWeight.Black, align = TextAlign.Center)
                    if (said != null && show.kind != FinaleKind.MAP) HostSays(said, if (tall) 150 else 190)
                    Everyone(view, show)
                }
                ShowStage.DONE -> {
                    ShowText("Das war das Finale!", if (tall) 34 else 50, Modifier.popIn("done"), weight = FontWeight.Black)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        view.players.sortedByDescending { show.gain[it.id] ?: 0 }.forEachIndexed { i, p -> Person(p, signed(show.gain[p.id] ?: 0), if ((show.gain[p.id] ?: 0) < 0) Red else Gold, Modifier.popIn(p.id, i + 2)) }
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
    } else Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            main(Modifier.weight(1f).fillMaxWidth())
            if (view.screenDecides(self)) Pill("Überspringen", start = true, onClick = onNext)
        }
        SideRanking(view, true)
    }
}

/** The question with its answers; on the device that runs the game they can be tapped. */
@Composable
private fun Asked(show: Showdown, open: Boolean, onShow: (Int, Int) -> Unit) {
    val tall = LocalTallStage.current
    ShowText(show.question, if (tall) 30 else 46, Modifier.popIn("q${show.step}"), weight = FontWeight.Bold, align = TextAlign.Center)
    if (open) Options(show.options) { onShow(show.step, it) }
    else show.answers.chunked(if (tall) 1 else 2).forEachIndexed { row, part ->
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { part.forEachIndexed { i, text -> Chip(text, if (tall) 24 else 32, Modifier.weight(1f).popIn("a${show.step}", row * 2 + i), Raised) } }
    }
}

internal fun signed(points: Int): String = if (points > 0) "+$points" else if (points < 0) "−${-points}" else "±0"

/** The candles of everybody, who has decided already, and what the last step brought. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Everyone(view: QuizView, show: Showdown) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        view.players.filter { !it.out }.forEach { player ->
            val mark = show.marks[player.id] ?: 0
            val lives = show.lives[player.id] ?: 0
            val candles = if (show.kind == FinaleKind.TOWER) "🗼 $lives" else if (show.kind == FinaleKind.CHAIN) (if (lives > 0) "🔥 $lives" else "") else if (show.kind == FinaleKind.HIGHER || show.kind == FinaleKind.LAST) (if (lives > 0) "dabei" else "raus") else if (show.kind != FinaleKind.HIDE) "" else if (lives > 0) "🕯️".repeat(lives) else "👻"
            val took = show.took[player.id]?.takeIf { show.stage == ShowStage.SHOW && show.kind != FinaleKind.HIDE && mark > 0 }?.let { if (show.kind == FinaleKind.MAP) "" else "⚡ " + QuizRecord.seconds(it) }.orEmpty()
            val far = show.away[player.id]?.takeIf { show.stage == ShowStage.SHOW }?.let { "$it km" }.orEmpty()
            val text = if (show.stage == ShowStage.SHOW) listOf(far, took, candles, if (mark != 0) signed(mark) else "").filter { it.isNotEmpty() }.joinToString("  ").ifEmpty { "±0" } else candles + if (player.id in show.picks) "  ✓" else if (candles.isEmpty()) "…" else ""
            Person(player, text, if (show.stage == ShowStage.SHOW && mark < 0) Red else Gold, Modifier.alpha(if (show.alive(player.id)) 1f else 0.6f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Options(labels: List<String>, onChoose: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        labels.forEachIndexed { i, label -> Pill(label, strong = true, large = true) { onChoose(i) } }
    }
}

/** The rooms of the house; afterwards who hid where, and where he looked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Rooms(show: Showdown) {
    val tall = LocalTallStage.current
    val names = @Composable { i: Int, room: String, modifier: Modifier ->
        val here = show.found == i
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier.background(if (here) Color(0xFF5A1A1A) else Raised, shape).border(3.dp, if (here) Red else Gold.copy(alpha = 0.35f), shape).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            ShowText(room, if (tall) 23 else 29, weight = FontWeight.Black)
            ShowText(if (here) "🧛" else "🚪", if (tall) 40 else 62, if (here) Modifier.popIn("v${show.step}", 3) else Modifier)
        }
    }
    show.options.withIndex().chunked(if (tall) 2 else 4).forEach { part ->
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { part.forEach { (i, room) -> names(i, room, Modifier.weight(1f).height(if (tall) 130.dp else 190.dp)) } }
    }
}

@Composable
private fun Versus(name: String, value: String, asked: Boolean, modifier: Modifier) {
    val tall = LocalTallStage.current
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier.height(if (tall) 170.dp else 230.dp).background(if (asked) Color(0xFF3D2E10) else Raised, shape).border(3.dp, if (asked) Gold else Color.Transparent, shape).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        ShowText(name, if (tall) 26 else 38, weight = FontWeight.Black, align = TextAlign.Center)
        ShowText(value, if (tall) 26 else 42, color = Gold, weight = FontWeight.Bold, align = TextAlign.Center)
    }
}

/** Six boxes in a row; once they are open, what is inside and who took it. */
@Composable
private fun Boxes(view: QuizView, show: Showdown) {
    val tall = LocalTallStage.current
    val shape = RoundedCornerShape(22.dp)
    (0 until 6).chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            row.forEach { i ->
                val find = show.inside.getOrNull(i)
                val who = if (find == null) emptyList() else view.players.filter { show.picks[it.id] == i }
                Column(
                    Modifier.weight(1f).height(if (tall) 128.dp else 150.dp).background(if (find == null || who.isEmpty()) Raised else if (find.points < 0) Color(0xFF5A1A1A) else Color(0xFF3D2E10), shape)
                        .border(3.dp, if (who.isEmpty()) Gold.copy(alpha = 0.25f) else Gold, shape).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    if (find == null) {
                        ShowText("🎁", if (tall) 40 else 56)
                        ShowText("${i + 1}", 26, color = Gold, weight = FontWeight.Black)
                    } else {
                        ShowText(find.text, if (tall) 18 else 25, Modifier.popIn("b${view.round}", i * 2), weight = FontWeight.Black, align = TextAlign.Center)
                        if (find.points != 0) ShowText(signed(find.points), if (tall) 18 else 24, color = if (find.points < 0) Red else Gold, weight = FontWeight.Bold)
                        if (who.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { who.take(6).forEach { FacePicture(it.avatar, if (tall) 28 else 42) } }
                    }
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- back into the game */

/** The points, and below them room for the small code. */
@Composable
internal fun SideRanking(view: QuizView, revealed: Boolean) {
    Column(Modifier.width(370.dp).fillMaxHeight().padding(bottom = 156.dp)) { Ranking(view, revealed, Modifier.fillMaxWidth().weight(1f, fill = false)) }
}

/** Always there during a round: whoever was thrown out scans it and is back in with all points. */
@Composable
internal fun WayBack(address: String, text: Boolean, size: Int, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(size.dp).background(GoldBrush, RoundedCornerShape(if (size > 100) 16.dp else 12.dp)).padding(if (size > 100) 6.dp else 4.dp)) { QuizCode(address, Modifier) }
        if (text) Column(Modifier.weight(1f)) {
            ShowText("Rausgeflogen?", 21, weight = FontWeight.Bold)
            ShowText("Code scannen, Platz und Punkte bleiben.", 17, color = Soft)
        }
    }
}

/* ---------------------------------------------------------------- settings */

/** One thing to switch on or off, with a sentence about what it does. */
@Composable
internal fun Switch(title: String, text: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.fillMaxWidth().press(shape, onClick = onClick).background(Panel).border(2.dp, if (on) Gold.copy(alpha = 0.6f) else Color(0x22FFFFFF), shape).heightIn(min = 84.dp).padding(horizontal = 26.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ShowText(title, 24, weight = FontWeight.Bold)
            ShowText(text, 18, color = Soft)
        }
        Box(Modifier.width(66.dp).height(36.dp).background(if (on) Gold else Color(0xFF4A4232), CircleShape).padding(5.dp), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(26.dp).background(if (on) Ink else Light, CircleShape))
        }
    }
}
