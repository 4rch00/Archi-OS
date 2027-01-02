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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Go = Color(0xFF38C77F)

/** What lights up on somebody's desk. */
internal class DeskLight(val color: Color, /** Small, above the name. */ val text: String = "", val up: Boolean = false)

/**
 * The candidates, each behind a desk of their own, as in a real show: the lamp goes on with the answer,
 * afterwards it turns green or red and shows how fast somebody was and what it brought.
 */
@Composable
internal fun Desks(view: QuizView, modifier: Modifier, people: List<QuizPlayer> = view.players.filter { !it.out }, light: (QuizPlayer) -> DeskLight) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.BottomCenter) {
        val high = maxHeight
        val each = (maxWidth / people.size.coerceAtLeast(1)).coerceAtMost(190.dp)
        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.Bottom) { people.forEach { p -> Desk(p, light(p), each, high) } }
    }
}

@Composable
private fun Desk(player: QuizPlayer, light: DeskLight, width: Dp, height: Dp) {
    val jump = remember(player.id) { Animatable(0f) }
    LaunchedEffect(light.up, light.text) {
        if (light.up) repeat(2) {
            jump.animateTo(1f, tween(140))
            jump.animateTo(0f, spring(0.5f, Spring.StiffnessMedium))
        }
    }
    val slim = width < 120.dp
    val face = minOf(width.value * 0.84f, height.value * 0.50f).toInt()
    Column(Modifier.width(width).fillMaxHeight().padding(horizontal = if (slim) 3.dp else 8.dp).alpha(if (player.away) 0.35f else 1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        ShowText(light.text, if (slim) 17 else 22, color = if (light.color == Soft) Light else light.color, weight = FontWeight.Black, align = TextAlign.Center, lines = 1)
        Avatar(player, face, light.color)
        // The desk stands in front, so the head looks over it.
        Box(Modifier.fillMaxWidth().height(height * 0.34f).graphicsLayer { translationY = -face * density * 0.10f }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val top = size.height * 0.16f
                val front = Path().apply { moveTo(size.width * 0.06f, top); lineTo(size.width * 0.94f, top); lineTo(size.width * 0.86f, size.height); lineTo(size.width * 0.14f, size.height); close() }
                drawPath(front, Brush.verticalGradient(listOf(Color(0xFF3A2F4D), Color(0xFF17121F))))
                drawPath(front, light.color.copy(alpha = if (light.color == Soft) 0.10f else 0.34f))
                drawRoundRect(if (light.color == Soft) Color(0xFF6B6178) else light.color, Offset(0f, 0f), Size(size.width, top), androidx.compose.ui.geometry.CornerRadius(top / 2))
            }
            Column(Modifier.padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ShowText(player.name, if (slim) 16 else 21, weight = FontWeight.Bold, lines = 1)
                ShowText("${player.score}", if (slim) 15 else 19, color = Gold, weight = FontWeight.Bold, lines = 1)
            }
        }
    }
}

/** How a desk looks while an ordinary question is open, and after it. */
internal fun deskOf(view: QuizView, p: QuizPlayer): DeskLight {
    val answered = p.choice != null || p.guess != null
    if (view.phase != QuizPhase.REVEAL) return DeskLight(if (answered) Gold else Soft, if (answered) "✓" else "")
    val asked = !view.voting && view.choices.isNotEmpty()
    val won = if (p.lastPoints != 0) signed(p.lastPoints) else if (!asked) (if (view.voting) "" else if (answered) "0" else "…") else if (p.choice == null) "keine Antwort" else ""
    val right = p.lastPoints > 0 || !view.voting && p.choice == view.rightChoice && p.choice != null
    return DeskLight(if (right) Go else if (view.voting || p.choice == null) Soft else Red, listOf(if (!asked || p.choice == null) "" else if (right) "✓" else "✕ falsch", won).filter { it.isNotEmpty() }.joinToString(" "), up = right)
}

/** Something worth knowing about the answer. */
@Composable
internal fun GoodToKnow(text: String, source: String, modifier: Modifier) {
    val tall = LocalTallStage.current
    Column(modifier.popIn(text, 6).background(Color(0xE61A2733), RoundedCornerShape(26.dp)).border(2.dp, Color(0xFF5AC8FA).copy(alpha = 0.55f), RoundedCornerShape(26.dp)).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ShowText("💡 Gut zu wissen", if (tall) 19 else 22, color = Color(0xFF8FDBFF), weight = FontWeight.Bold)
        ShowText(text, if (tall) 20 else if (text.length > 170) 23 else 27, lines = 7)
        ShowText("Quelle: $source", 14, color = Soft)
    }
}

/* ---------------------------------------------------------------- the map */

/**
 * The map on the big screen: empty while people look for the place, and afterwards with everybody's pin
 * and a line to where it really is. [onPin]: whoever sits at this screen can tap it directly.
 */
@Composable
internal fun MapBoard(view: QuizView, show: Showdown, modifier: Modifier, onPin: ((Int) -> Unit)?) {
    val map = show.map ?: return
    val lands = remember(map) {
        map.land.map { p -> Path().apply { moveTo(p[0].toFloat(), p[1].toFloat()); for (i in 2 until p.size step 2) relativeLineTo(p[i].toFloat(), p[i + 1].toFloat()); close() } }
    }
    val done = show.stage == ShowStage.SHOW
    val pull = remember(show.step, done) { Animatable(0f) }
    LaunchedEffect(show.step, done) { if (done) pull.animateTo(1f, tween(1_300)) }
    val beat by rememberInfiniteTransition(label = "pin").animateFloat(0.6f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "beat")
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val shape = map.width.toFloat() / map.height
        val wide = maxWidth / maxHeight > shape
        Box(
            (if (wide) Modifier.fillMaxHeight().aspectRatio(shape, matchHeightConstraintsFirst = true) else Modifier.fillMaxWidth().aspectRatio(shape))
                .clip(RoundedCornerShape(24.dp)).background(Brush.verticalGradient(listOf(Color(0xFF12324F), Color(0xFF0B1E33))))
                .border(2.dp, Color(0x5590D5FF), RoundedCornerShape(24.dp))
                .then(if (onPin == null) Modifier else Modifier.pointerInput(show.step) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); val c = e.changes.first(); if (c.pressed && !c.previousPressed) { onPin(QuizMap.pin(c.position.x / size.width.toDouble(), c.position.y / size.height.toDouble())); c.consume() } } } }),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val k = size.width / map.width
                scale(k, pivot = Offset.Zero) {
                    lands.forEach { drawPath(it, Color(0xFF3F6B56)); drawPath(it, Color(0xFF9AD3B4), style = Stroke(1.1f / k.coerceAtLeast(0.6f))) }
                }
                val spot = show.spot?.takeIf { done }?.let { map.place(it) }?.let { (x, y) -> Offset((x * size.width).toFloat(), (y * size.height).toFloat()) } ?: return@Canvas
                show.picks.forEach { (_, pin) ->
                    val from = QuizMap.open(pin).let { (x, y) -> Offset((x * size.width).toFloat(), (y * size.height).toFloat()) }
                    drawLine(Color.White.copy(alpha = 0.7f), from, from + (spot - from) * pull.value, 3f)
                }
                drawCircle(Red.copy(alpha = 0.35f), 26f * beat, spot)
                drawCircle(Red, 11f, spot)
                drawCircle(Color.White, 4.5f, spot)
            }
            if (done) BoxWithConstraints(Modifier.fillMaxSize()) {
                view.players.filter { it.id in show.picks }.forEach { p ->
                    val (x, y) = QuizMap.open(show.picks.getValue(p.id))
                    Box(Modifier.offset(maxWidth * x.toFloat() - 21.dp, maxHeight * y.toFloat() - 21.dp).popIn("pin${show.step}${p.id}")) { Avatar(p, 42, Gold) }
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- the tournament */

/** Who meets whom, how it stands, and who is through: always there, so nobody asks what is going on. */
@Composable
internal fun CupTree(view: QuizView, cup: Cup, modifier: Modifier) {
    val tall = LocalTallStage.current
    val names = view.players.associateBy { it.id }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(if (tall) 10.dp else 26.dp), verticalAlignment = Alignment.CenterVertically) {
        val bracket: @Composable (String, List<String>, Boolean, Modifier) -> Unit = { title, ids, now, place ->
            val shape = RoundedCornerShape(24.dp)
            Column(place.background(if (now) Color(0xFF4A3712) else Panel, shape).border(3.dp, if (now) Gold else Color(0x22FFFFFF), shape).padding(if (tall) 10.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShowText(title, if (tall) 18 else 24, color = if (now) Gold else Soft, weight = FontWeight.Black)
                Row(horizontalArrangement = Arrangement.spacedBy(if (ids.size > 4) 6.dp else 16.dp)) {
                    if (ids.isEmpty()) ShowText("?", if (tall) 30 else 50, color = Soft, weight = FontWeight.Black)
                    ids.mapNotNull { names[it] }.forEach { p ->
                        val lost = cup.leg == 2 && title != "Finale" && p.id !in cup.finalists
                        Column(Modifier.alpha(if (lost) 0.35f else 1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Avatar(p, if (tall) 46 else if (ids.size > 4) 54 else 72, if (cup.winner == p.id) Go else Gold.copy(alpha = 0.5f))
                            ShowText(p.name, if (tall) 14 else 18, weight = FontWeight.Bold, lines = 1)
                            if (now) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { repeat(cup.questions) { n -> Box(Modifier.size(if (tall) 9.dp else 13.dp).background(if (n < (cup.wins[p.id] ?: 0)) Go else Color(0x44FFFFFF), CircleShape)) } }
                        }
                    }
                }
            }
        }
        if (cup.groups.size > 1) bracket("Halbfinale 1", cup.groups[0], cup.leg == 0, Modifier.weight(1f))
        bracket("Finale", cup.finalists, cup.leg == 2, Modifier.weight(1f))
        if (cup.groups.size > 1) bracket("Halbfinale 2", cup.groups[1], cup.leg == 1, Modifier.weight(1f))
    }
}

/* ---------------------------------------------------------------- the bomb */

/** What she thinks about all this. */
internal val BombTalk = listOf(
    "Ich fühle mich heute so … explosiv.", "Nicht schütteln!", "Mir ist ein bisschen warm.", "Ist das hier euer Ernst?", "Ich zähle mit. Ihr nicht.", "Bitte nicht werfen! Na gut.", "Halt mich. Nein, lass mich los!",
    "Ich bin nur nervös. Sehr nervös.", "Tick, tack, na, was fällt dir ein?", "Gleich knallt es, und ich war es nicht.", "Ich mag dich. Das wird dir noch leidtun.", "Schnell! Ich muss gleich niesen.",
    "Du hast schöne warme Hände.", "Ich habe einen kurzen Faden.", "Meine Mutter war eine Silvesterrakete.", "Kitzel mich nicht an der Schnur!", "Ups, das war knapp.", "Wer mich behält, darf mich behalten.",
)

/** A bomb with a face: the longer she burns, the redder and the angrier she gets. */
@Composable
internal fun AngryBomb(hot: HotBomb, modifier: Modifier) {
    val rush = rememberInfiniteTransition(label = "bomb")
    val beat by rush.animateFloat(0f, 1f, infiniteRepeatable(tween(230, easing = LinearEasing), RepeatMode.Reverse), label = "beat")
    val spin by rush.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spark")
    val anger by animateFloatAsState((hot.passes % 12 / 10f).coerceIn(0f, 1f), tween(300), label = "anger")
    val gold = hot.mood == HotMood.GOLD
    val fat = if (hot.mood == HotMood.FAT) 1.22f else 1f
    Canvas(modifier.graphicsLayer {
        val s = (0.95f + (0.05f + 0.07f * anger) * beat) * fat
        scaleX = s * if (hot.mood == HotMood.FAT) 1.12f else 1f
        scaleY = s
        rotationZ = (beat - 0.5f) * (6f + 12f * anger) * if (hot.mood == HotMood.NERVOUS) 2f else 1f
    }) {
        val r = size.minDimension * 0.33f
        val m = Offset(size.width * 0.47f, size.height * 0.60f)
        drawCircle(Brush.radialGradient(listOf(Red.copy(alpha = 0.25f + 0.5f * beat), Color.Transparent), m, r * 1.6f), r * 1.6f, m)
        val skin = if (gold) listOf(Color(0xFFFFE9A8), Color(0xFFB97A10)) else listOf(androidx.compose.ui.graphics.lerp(Color(0xFF76768A), Color(0xFFFF8A6B), anger), androidx.compose.ui.graphics.lerp(Color(0xFF1B1B24), Color(0xFF8E1414), anger))
        drawCircle(Brush.radialGradient(skin, m - Offset(r * 0.4f, r * 0.45f), r * 1.6f), r, m)
        drawOval(Color.White.copy(alpha = 0.35f), m - Offset(r * 0.62f, r * 0.74f), Size(r * 0.5f, r * 0.26f))
        // The cap, the cord, and what burns at its end.
        val neck = m + Offset(r * 0.62f, -r * 0.82f)
        drawCircle(Color(0xFF3A3A46), r * 0.27f, neck)
        val end = neck + Offset(r * 0.55f, -r * 0.5f)
        drawPath(Path().apply { moveTo(neck.x, neck.y); quadraticTo(neck.x + r * 0.1f, neck.y - r * 0.6f, end.x, end.y) }, Color(0xFFD9B98A), style = Stroke(r * 0.13f))
        for (i in 0 until 9) {
            val a = 2 * PI * (i / 9.0 + spin)
            val out = r * (0.22f + 0.22f * ((i * 7 + (spin * 9).toInt()) % 4) / 3f)
            drawLine(if (i % 2 == 0) Gold else Color(0xFFFF8A3D), end, end + Offset((cos(a) * out).toFloat(), (sin(a) * out).toFloat()), r * 0.06f)
        }
        drawCircle(Color.White, r * 0.12f, end)
        // Her face.
        val look = r * 0.07f * (beat - 0.5f)
        for (side in listOf(-1f, 1f)) {
            val eye = m + Offset(side * r * 0.34f, -r * 0.10f)
            drawCircle(Color.White, r * (0.21f + 0.05f * anger), eye)
            drawCircle(Color(0xFF15151C), r * 0.10f, eye + Offset(look * 2, r * 0.03f))
            drawLine(Color(0xFF15151C), eye + Offset(-side * r * 0.24f, -r * (0.16f - 0.10f * anger)), eye + Offset(side * r * 0.24f, -r * (0.26f + 0.10f * anger)), r * 0.09f)
        }
        val mouth = r * (0.10f + 0.20f * anger * beat + 0.06f * beat)
        drawOval(Color(0xFF15151C), m + Offset(-r * 0.28f, r * 0.30f), Size(r * 0.56f, mouth * 1.5f))
        if (anger > 0.3f) drawRect(Color.White, m + Offset(-r * 0.2f, r * 0.31f), Size(r * 0.4f, mouth * 0.35f))
    }
}

/** Somebody who had it a moment too long: soot in the face, and smoke above. */
@Composable
internal fun Blown(player: QuizPlayer, size: Int) {
    val smoke by rememberInfiniteTransition(label = "smoke").animateFloat(0f, 1f, infiniteRepeatable(tween(1_900, easing = LinearEasing)), label = "smoke")
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Avatar(player, size, Red)
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Brush.radialGradient(listOf(Color(0xCC0A0A0A), Color(0x990A0A0A), Color.Transparent), center, this.size.minDimension * 0.55f))
            for (i in 0 until 5) {
                val t = (smoke + i / 5f) % 1f
                drawCircle(Color(0xFF9A9AA4).copy(alpha = 0.5f * (1 - t)), this.size.width * (0.08f + 0.14f * t), Offset(this.size.width * (0.5f + 0.16f * sin(i * 2f + t * 5f)), this.size.height * (0.12f - 0.55f * t)))
            }
            for (side in listOf(-1f, 1f)) drawCircle(Color.White, this.size.width * 0.07f, center + Offset(side * this.size.width * 0.14f, -this.size.height * 0.06f))
            for (side in listOf(-1f, 1f)) drawCircle(Color.Black, this.size.width * 0.03f, center + Offset(side * this.size.width * 0.14f, -this.size.height * 0.06f))
        }
    }
}
