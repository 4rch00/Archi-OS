package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.contract.CurioDiceEra
import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceLength
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.ui.theme.InterFamily
import kotlinx.coroutines.delay
import kotlin.math.max

/** One answer to a question: what it says, the filter it would set, how many titles it leaves, and whether it is the current one. */
private class DiceChoice(val label: String, val filter: CurioDiceFilter, val count: Int, val chosen: Boolean)

private val CardShape = RoundedCornerShape(22.dp)
private val TileShape = RoundedCornerShape(15.dp)

/**
 * The questions, one card at a time: film or series, then the mood, then how long, and, when "More filters" is
 * chosen, genre and era. Every card has Any, and answering moves straight on, so three presses of OK roll a pick.
 * Each answer shows how many titles it leaves, and one that leaves none is dimmed and cannot be chosen, so the
 * filters can never match nothing. A card sits on a small stack, which is what is left to deal. After the last
 * question comes the Ready screen: the answers as buttons that reopen their question, and Roll the dice.
 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun DiceQuestions(state: DiceState, actions: DiceActions, reducedMotion: Boolean) {
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = state.step,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                } else {
                    val forward = targetState.ordinal >= initialState.ordinal
                    (slideInHorizontally(tween(320)) { if (forward) it / 6 else -it / 6 } + fadeIn(tween(320))) togetherWith
                        fadeOut(tween(140))
                }
            },
            label = "dice-step",
        ) { step ->
            if (step == DiceStep.Ready) ReadyScreen(state, actions) else QuestionScreen(step, state, actions)
        }
        QuestionsTopBar(state, Modifier.align(Alignment.TopStart))
    }
}

/** The dice mark and name at the top left, the progress dots in the middle, and the live count of matches. */
@Composable
private fun QuestionsTopBar(state: DiceState, modifier: Modifier) {
    val asking = state.step != DiceStep.Ready
    Box(modifier.fillMaxWidth().padding(horizontal = StudioMargin).padding(top = 27.dp).height(34.dp)) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Casino, contentDescription = null, tint = StudioInk, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.curio_dice_title), color = StudioInk, fontFamily = InterFamily, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        if (asking) {
            ProgressDots(state, Modifier.align(Alignment.Center))
            MatchPill(state, Modifier.align(Alignment.CenterEnd))
        }
    }
}

/** One dot per question; the one being asked is a long bar, the answered ones are bright. */
@Composable
private fun ProgressDots(state: DiceState, modifier: Modifier) {
    val questions = state.questions
    val current = questions.indexOf(state.step).coerceAtLeast(0)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        questions.forEachIndexed { index, _ ->
            Box(
                Modifier
                    .height(5.dp)
                    .width(if (index == current) 22.dp else 5.dp)
                    .clip(CircleShape)
                    .background(if (index <= current) StudioInk else Color.White.copy(alpha = 0.22f)),
            )
        }
    }
}

/** A ring that shows how much of the pool the answers leave, and the count beside it. */
@Composable
private fun MatchPill(state: DiceState, modifier: Modifier) {
    var ceiling by remember { mutableIntStateOf(1) }
    LaunchedEffect(state.matches) { ceiling = max(ceiling, state.matches) }
    val fraction = if (ceiling == 0) 0f else (state.matches.toFloat() / ceiling).coerceIn(0.04f, 1f)
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .padding(start = 7.dp, end = 13.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val stroke = Stroke(width = 3.dp.toPx())
            drawArc(Color.White.copy(alpha = 0.16f), 0f, 360f, useCenter = false, style = stroke)
            drawArc(StudioAccent, -90f, 360f * fraction, useCenter = false, style = stroke)
        }
        Spacer(Modifier.width(7.dp))
        val line = if (state.matches == 0) stringResource(R.string.curio_dice_no_matches)
        else pluralStringResource(R.plurals.curio_dice_matches, state.matches, state.matches)
        Text(
            line,
            color = if (state.matches == 0) Color(0xFFFFB4A9) else StudioInk,
            fontFamily = InterFamily,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

// ── A question ─────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun QuestionScreen(step: DiceStep, state: DiceState, actions: DiceActions) {
    val choices = choicesFor(step, state, actions)
    val requesters = remember(step) { choices.map { FocusRequester() } }
    val rollNow = remember(step) { FocusRequester() }
    // Focus starts on the current answer, so OK keeps it and moves on.
    LaunchedEffect(step) {
        delay(160)
        val start = choices.indexOfFirst { it.chosen && (it.count > 0 || it.filter.isAnyFor(step)) }.coerceAtLeast(0)
        runCatching { requesters.getOrNull(start)?.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        // What has been answered so far, as small chips above the card.
        val answered = state.questions.take(state.questions.indexOf(step).coerceAtLeast(0))
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = 73.dp).height(22.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            answered.forEach { question ->
                Row(
                    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).padding(start = 7.dp, end = 10.dp).height(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = StudioAccent, modifier = Modifier.size(10.dp))
                    Spacer(Modifier.width(4.5.dp))
                    Text(answerLabel(question, state.filter), color = StudioInk, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // The question sits straight on the page, with no card behind it, so the answers get the whole width.
        Box(Modifier.align(Alignment.TopCenter).padding(top = 103.dp).size(940.dp, 372.dp)) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 25.dp)) {
                    val position = state.questions.indexOf(step) + 1
                    Text(
                        text = stringResource(R.string.curio_dice_step_of, position, state.questions.size).uppercase(),
                        color = StudioInk3,
                        fontFamily = InterFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.14.em,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = stringResource(questionFor(step)),
                        color = StudioInk,
                        fontFamily = InterFamily,
                        fontSize = 32.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.02).em,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(text = stringResource(R.string.curio_dice_q_hint), color = StudioInk2, fontFamily = InterFamily, fontSize = 12.5.sp)
                    Spacer(Modifier.height(17.dp))
                    Choices(step, choices, requesters, rollNow, actions)
                }
                CardFooter(state, actions, rollNow, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/** The answers as the question's own face: big tiles for type, length and era, pills for mood and genre. */
@Composable
private fun Choices(step: DiceStep, choices: List<DiceChoice>, requesters: List<FocusRequester>, rollNow: FocusRequester, actions: DiceActions) {
    fun allowed(c: DiceChoice) = c.count > 0 || c.chosen || c.filter.isAnyFor(step)
    when (step) {
        DiceStep.Type, DiceStep.Length -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (step == DiceStep.Type) 11.dp else 10.dp)) {
                choices.forEachIndexed { index, choice ->
                    val (icon, sub, meter) = tileFace(step, choice, index)
                    AnswerTile(
                        choice = choice,
                        sub = sub,
                        icon = icon,
                        meter = meter,
                        height = 118.dp,
                        enabled = allowed(choice),
                        requester = requesters[index],
                        rollNow = rollNow,
                        onClick = { actions.onAnswer(choice.filter) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        DiceStep.Era -> {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                choices.chunked(4).forEachIndexed { rowIndex, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEachIndexed { col, choice ->
                            val index = rowIndex * 4 + col
                            AnswerTile(
                                choice = choice, sub = null, icon = null, meter = null, height = 75.dp,
                                enabled = allowed(choice), requester = requesters[index],
                                rollNow = if (rowIndex == (choices.size - 1) / 4) rollNow else null,
                                onClick = { actions.onAnswer(choice.filter) }, modifier = Modifier.weight(1f), large = true,
                            )
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        else -> {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                choices.chunked(4).forEachIndexed { rowIndex, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        row.forEachIndexed { col, choice ->
                            val index = rowIndex * 4 + col
                            AnswerPill(
                                choice = choice, step = step, enabled = allowed(choice), requester = requesters[index],
                                rollNow = if (rowIndex == (choices.size - 1) / 4) rollNow else null,
                                onClick = { actions.onAnswer(choice.filter) }, modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

private data class TileFace(val icon: androidx.compose.ui.graphics.vector.ImageVector?, val sub: String?, val meter: Float?)

@Composable
private fun tileFace(step: DiceStep, choice: DiceChoice, index: Int): TileFace = when (step) {
    DiceStep.Type -> if (choice.filter.anime) TileFace(Icons.Filled.AutoAwesome, stringResource(R.string.curio_dice_type_sub_anime), null) else when (choice.filter.kind) {
        CurioTitleKind.Movie -> TileFace(Icons.Filled.Movie, stringResource(R.string.curio_dice_type_sub_films), null)
        CurioTitleKind.Series -> TileFace(Icons.Filled.Tv, stringResource(R.string.curio_dice_type_sub_series), null)
        null -> TileFace(Icons.Filled.Devices, stringResource(R.string.curio_dice_type_sub_both), null)
    }
    else -> when (choice.filter.length) {
        CurioDiceLength.Under90 -> TileFace(null, stringResource(R.string.curio_dice_len_sub_short), 0.28f)
        CurioDiceLength.From90To120 -> TileFace(null, stringResource(R.string.curio_dice_len_sub_mid), 0.58f)
        CurioDiceLength.Over120 -> TileFace(null, stringResource(R.string.curio_dice_len_sub_long), 0.92f)
        null -> TileFace(Icons.Filled.Schedule, stringResource(R.string.curio_dice_len_sub_any), null)
    }
}

/** A big answer: an icon or a length meter, the label, and what it adds up to. */
@Composable
private fun AnswerTile(
    choice: DiceChoice,
    sub: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    meter: Float?,
    height: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    requester: FocusRequester,
    rollNow: FocusRequester?,
    onClick: () -> Unit,
    modifier: Modifier,
    large: Boolean = false,
) {
    StudioButton(
        label = "",
        onClick = onClick,
        modifier = modifier,
        tone = if (choice.chosen) StudioTone.Current else StudioTone.Soft,
        height = height,
        horizontalPadding = 0.dp,
        shape = TileShape,
        enabled = enabled,
        focusRequester = requester,
        focusDown = rollNow,
        content = { ink ->
            Box(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = if (large) 10.dp else 13.dp)) {
                if (choice.count > 0) {
                    Text(
                        choice.count.toString(), color = ink.copy(alpha = 0.6f), fontFamily = InterFamily, fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
                when {
                    meter != null -> Box(
                        Modifier.align(Alignment.TopStart).padding(top = 6.dp).fillMaxWidth(0.82f).height(6.dp).clip(CircleShape).background(ink.copy(alpha = 0.18f)),
                    ) { Box(Modifier.fillMaxHeight().fillMaxWidth(meter).clip(CircleShape).background(ink)) }
                    icon != null -> Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.align(Alignment.TopStart).size(34.dp))
                }
                Column(Modifier.align(if (large) Alignment.CenterStart else Alignment.BottomStart)) {
                    Text(
                        choice.label, color = ink, fontFamily = InterFamily, fontSize = if (large) 22.sp else 17.sp,
                        fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (sub != null) Text(sub, color = ink.copy(alpha = 0.6f), fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 2, lineHeight = 13.sp)
                }
            }
        },
    )
}

/** A small answer: a pill with the label, the count, and for moods the colour of the mood. */
@Composable
private fun AnswerPill(
    choice: DiceChoice,
    step: DiceStep,
    enabled: Boolean,
    requester: FocusRequester,
    rollNow: FocusRequester?,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    StudioButton(
        label = "",
        onClick = onClick,
        modifier = modifier,
        tone = if (choice.chosen) StudioTone.Current else StudioTone.Soft,
        height = 34.dp,
        horizontalPadding = 13.dp,
        enabled = enabled,
        focusRequester = requester,
        focusDown = rollNow,
        content = { ink ->
            val hue = if (step == DiceStep.Mood) choice.filter.mood?.let { MoodHues[it] } else null
            if (hue != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color.hsv(hue, 0.7f, 0.9f)))
                Spacer(Modifier.width(6.5.dp))
            }
            Text(
                choice.label, color = ink, fontFamily = InterFamily, fontSize = 13.5.sp,
                fontWeight = if (choice.chosen) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (choice.count > 0) {
                Spacer(Modifier.width(6.dp))
                Text(choice.count.toString(), color = ink.copy(alpha = 0.6f), fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

/** The covers of what the answers so far would give, and Roll now, along the foot of the card. */
@Composable
private fun CardFooter(state: DiceState, actions: DiceActions, rollNow: FocusRequester, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(78.dp)
            .drawBehind { drawLine(Color.White.copy(alpha = 0.1f), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 0.75.dp.toPx()) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy((-11).dp)) {
                state.preview.take(6).forEach { pick ->
                    Box(
                        Modifier.size(36.dp, 54.dp).clip(RoundedCornerShape(5.dp)).background(tintFor(pick.key))
                            .border(1.5.dp, Color(0xFF2A2A31), RoundedCornerShape(5.dp)),
                    ) {
                        pick.poster?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Text(
                pluralStringResource(R.plurals.curio_dice_matches, state.matches, state.matches),
                color = StudioInk2, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        StudioButton(
            label = stringResource(R.string.curio_dice_roll_now),
            onClick = actions.onRoll,
            tone = StudioTone.Soft,
            height = 32.dp,
            horizontalPadding = 14.dp,
            fontSize = 12.5.sp,
            icon = Icons.Filled.Casino,
            iconSize = 15.dp,
            enabled = state.canRoll,
            focusRequester = rollNow,
        )
    }
}

// ── Ready ──────────────────────────────────────────────────────────────────────────────────────────────

/** The summary: the answers, each reopening its question, the Roll button, and the die with a hand of covers. */
@Composable
private fun ReadyScreen(state: DiceState, actions: DiceActions) {
    val roll = remember { FocusRequester() }
    val loosen = remember { FocusRequester() }
    var throwKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.phase, state.step) {
        delay(160)
        runCatching { if (state.canRoll) roll.requestFocus() else loosen.requestFocus() }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = StudioMargin, top = 98.dp).width(450.dp)) {
            Text(
                text = stringResource(R.string.curio_dice_ready_title),
                color = StudioInk, fontFamily = InterFamily, fontSize = 46.sp, lineHeight = 46.sp,
                fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.03).em,
            )
            Spacer(Modifier.height(8.dp))
            val line = when {
                state.matches == 0 -> stringResource(R.string.curio_dice_ready_lede_none)
                state.fewMatches -> pluralStringResource(R.plurals.curio_dice_only_matches, state.matches, state.matches)
                else -> pluralStringResource(R.plurals.curio_dice_matches, state.matches, state.matches)
            }
            Text(
                text = line,
                color = if (state.matches == 0) Color(0xFFFFB4A9) else StudioInk2,
                fontFamily = InterFamily, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                state.questions.forEach { step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = questionName(step).uppercase(),
                            color = StudioInk3, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = 0.14.em, modifier = Modifier.width(75.dp),
                        )
                        StudioButton(
                            label = "",
                            onClick = { actions.onStep(step) },
                            tone = StudioTone.Soft,
                            height = 34.dp,
                            horizontalPadding = 14.dp,
                            modifier = Modifier.widthIn(min = 180.dp),
                            focusDown = roll,
                            content = { ink ->
                                if (step == DiceStep.Mood && state.filter.mood != null) {
                                    val hue = MoodHues[state.filter.mood] ?: 265f
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color.hsv(hue, 0.7f, 0.9f)))
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    answerLabel(step, state.filter), color = ink, fontFamily = InterFamily, fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(10.dp))
                                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(13.dp))
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                StudioButton(
                    label = stringResource(R.string.curio_dice_roll_the_dice),
                    onClick = { throwKey++; actions.onRoll() },
                    tone = StudioTone.Primary,
                    height = 48.dp,
                    horizontalPadding = 24.dp,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    icon = Icons.Filled.Casino,
                    iconSize = 23.dp,
                    enabled = state.canRoll,
                    focusRequester = roll,
                )
                if (!state.more) {
                    StudioButton(
                        label = stringResource(R.string.curio_dice_more),
                        onClick = actions.onMore,
                        tone = StudioTone.Soft,
                        height = 34.dp,
                        horizontalPadding = 15.dp,
                        fontSize = 13.sp,
                    )
                }
                state.loosen?.takeIf { state.matches < 5 }?.let { suggestion ->
                    StudioButton(
                        label = stringResource(R.string.curio_dice_try_without, stringResource(fieldLabel(suggestion.field))),
                        onClick = actions.onLoosen,
                        tone = StudioTone.Soft,
                        height = 34.dp,
                        horizontalPadding = 15.dp,
                        fontSize = 13.sp,
                        focusRequester = loosen,
                    )
                }
            }
        }
        // The die and the hand of covers it was dealt.
        Box(Modifier.offset(x = 500.dp, y = 75.dp).size(412.dp, 400.dp)) {
            CoverFan(state.preview, Modifier.align(Alignment.TopCenter).offset(y = 68.dp).size(412.dp, 172.dp))
            Box(
                Modifier
                    .align(Alignment.TopCenter).offset(y = 305.dp).size(150.dp, 20.dp)
                    .background(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent)), CircleShape),
            )
            DiceCube(Modifier.align(Alignment.TopCenter).offset(y = 180.dp).size(130.dp), throwKey = throwKey)
        }
    }
}

// ── Nothing matches ────────────────────────────────────────────────────────────────────────────────────

/** Nothing fits the answers: say so, name the answer to drop, and offer to change them. */
@Composable
internal fun DiceNoMatch(state: DiceState, actions: DiceActions) {
    val primary = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(160); runCatching { primary.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        QuestionsTopBar(state.copy(step = DiceStep.Ready), Modifier.align(Alignment.TopStart))
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 105.dp).widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(105.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().rotate(-9f)) {
                    val inset = 2.5.dp.toPx()
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.34f),
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        cornerRadius = CornerRadius(23.dp.toPx()),
                        style = Stroke(width = 2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
                    )
                }
                Icon(Icons.Filled.Search, contentDescription = null, tint = StudioInk3, modifier = Modifier.size(46.dp))
            }
            Spacer(Modifier.height(19.dp))
            Text(
                stringResource(R.string.curio_dice_nomatch_title), color = StudioInk, fontFamily = InterFamily,
                fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            val loosen = state.loosen
            val body = buildString {
                append(stringResource(R.string.curio_dice_nomatch_body))
                if (loosen != null) append(' ').append(stringResource(R.string.curio_dice_nomatch_drop, stringResource(fieldLabel(loosen.field)), loosen.matchesIfLoosened))
            }
            Text(body, color = StudioInk2, fontFamily = InterFamily, fontSize = 14.5.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                if (loosen != null) {
                    StudioButton(
                        label = stringResource(R.string.curio_dice_try_without, stringResource(fieldLabel(loosen.field))),
                        onClick = actions.onLoosen,
                        tone = StudioTone.Primary,
                        height = 42.dp,
                        horizontalPadding = 22.dp,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        icon = Icons.Filled.Refresh,
                        iconSize = 18.dp,
                        focusRequester = primary,
                    )
                }
                StudioButton(
                    label = stringResource(R.string.curio_dice_change_answers),
                    onClick = actions.onBack,
                    tone = StudioTone.Soft,
                    height = 34.dp,
                    horizontalPadding = 15.dp,
                    fontSize = 13.sp,
                    focusRequester = if (loosen == null) primary else null,
                )
            }
        }
    }
}

// ── Pieces ─────────────────────────────────────────────────────────────────────────────────────────────

private fun questionFor(step: DiceStep): Int = when (step) {
    DiceStep.Type -> R.string.curio_dice_q_type
    DiceStep.Mood -> R.string.curio_dice_q_mood
    DiceStep.Length -> R.string.curio_dice_q_length
    DiceStep.Genre -> R.string.curio_dice_q_genre
    DiceStep.Era -> R.string.curio_dice_q_era
    DiceStep.Ready -> R.string.curio_dice_ready_title
}

/** The short name of a question for the summary's rows. */
@Composable
private fun questionName(step: DiceStep): String = stringResource(
    when (step) {
        DiceStep.Type -> R.string.curio_dice_type
        DiceStep.Mood -> R.string.curio_dice_mood
        DiceStep.Length -> R.string.curio_dice_length
        DiceStep.Genre -> R.string.curio_dice_genre
        DiceStep.Era -> R.string.curio_dice_era
        DiceStep.Ready -> R.string.curio_dice_title
    },
)

/** Whether this filter leaves the question [step] unanswered (Any), which is always allowed. */
private fun CurioDiceFilter.isAnyFor(step: DiceStep): Boolean = when (step) {
    DiceStep.Type -> false
    DiceStep.Mood -> mood == null
    DiceStep.Length -> length == null
    DiceStep.Genre -> genre == null
    DiceStep.Era -> era == null
    DiceStep.Ready -> false
}

/** The answers on offer for a question, each with the count it would leave given the other answers so far. */
@Composable
private fun choicesFor(step: DiceStep, state: DiceState, actions: DiceActions): List<DiceChoice> {
    val f = state.filter
    fun choice(label: String, filter: CurioDiceFilter, chosen: Boolean) = DiceChoice(label, filter, actions.countFor(filter), chosen)
    return when (step) {
        DiceStep.Type -> listOf(
            choice(stringResource(R.string.curio_dice_films), f.copy(kind = CurioTitleKind.Movie, anime = false), !f.anime && f.kind == CurioTitleKind.Movie),
            choice(stringResource(R.string.curio_dice_series), f.copy(kind = CurioTitleKind.Series, anime = false), !f.anime && f.kind == CurioTitleKind.Series),
            choice(stringResource(R.string.curio_dice_both), f.copy(kind = null, anime = false), !f.anime && f.kind == null),
            choice(stringResource(R.string.curio_dice_anime), f.copy(kind = null, anime = true), f.anime),
        )
        DiceStep.Mood -> listOf(choice(stringResource(R.string.curio_dice_any_mood), f.copy(mood = null), f.mood == null)) +
            CurioMoodId.entries.filter { it != CurioMoodId.ForYou }.map { mood -> choice(moodLabel(mood), f.copy(mood = mood), f.mood == mood) }
        // Length lists the three lengths first and Any last, as the mockup does.
        DiceStep.Length -> CurioDiceLength.entries.map { len -> choice(stringResource(lengthLabel(len)), f.copy(length = len), f.length == len) } +
            choice(stringResource(R.string.curio_dice_any_length), f.copy(length = null), f.length == null)
        DiceStep.Genre -> listOf(choice(stringResource(R.string.curio_dice_any_genre), f.copy(genre = null), f.genre == null)) +
            state.genres.map { genre -> choice(genre, f.copy(genre = genre), f.genre == genre) }
        DiceStep.Era -> CurioDiceEra.entries.map { era -> choice(stringResource(eraLabel(era)), f.copy(era = era), f.era == era) } +
            choice(stringResource(R.string.curio_dice_any_era), f.copy(era = null), f.era == null)
        DiceStep.Ready -> emptyList()
    }
}

/** The answer to a question as the summary shows it: "Films", "Cozy", "Any length". */
@Composable
internal fun answerLabel(step: DiceStep, f: CurioDiceFilter): String = when (step) {
    DiceStep.Type -> if (f.anime) stringResource(R.string.curio_dice_anime) else when (f.kind) {
        CurioTitleKind.Movie -> stringResource(R.string.curio_dice_films)
        CurioTitleKind.Series -> stringResource(R.string.curio_dice_series)
        null -> stringResource(R.string.curio_dice_any_type)
    }
    DiceStep.Mood -> f.mood?.let { moodLabel(it) } ?: stringResource(R.string.curio_dice_any_mood)
    DiceStep.Length -> f.length?.let { stringResource(lengthLabel(it)) } ?: stringResource(R.string.curio_dice_any_length)
    DiceStep.Genre -> f.genre ?: stringResource(R.string.curio_dice_any_genre)
    DiceStep.Era -> f.era?.let { stringResource(eraLabel(it)) } ?: stringResource(R.string.curio_dice_any_era)
    DiceStep.Ready -> ""
}
