package com.nuvio.app.features.curio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.glass.NuvioBackdrop
import com.nuvio.app.core.ui.glass.isLiquidGlassAvailable
import com.nuvio.app.core.ui.glass.nuvioBackdropSource
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_dice_any_era
import nuvio.composeapp.generated.resources.curio_dice_any_genre
import nuvio.composeapp.generated.resources.curio_dice_any_length
import nuvio.composeapp.generated.resources.curio_dice_any_mood
import nuvio.composeapp.generated.resources.curio_dice_anime
import nuvio.composeapp.generated.resources.curio_dice_anything
import nuvio.composeapp.generated.resources.curio_dice_change_answers
import nuvio.composeapp.generated.resources.curio_dice_close
import nuvio.composeapp.generated.resources.curio_dice_drop
import nuvio.composeapp.generated.resources.curio_dice_empty
import nuvio.composeapp.generated.resources.curio_dice_era_2000s
import nuvio.composeapp.generated.resources.curio_dice_era_2010s
import nuvio.composeapp.generated.resources.curio_dice_era_70s
import nuvio.composeapp.generated.resources.curio_dice_era_80s
import nuvio.composeapp.generated.resources.curio_dice_era_90s
import nuvio.composeapp.generated.resources.curio_dice_era_recent
import nuvio.composeapp.generated.resources.curio_dice_films
import nuvio.composeapp.generated.resources.curio_dice_in_deck
import nuvio.composeapp.generated.resources.curio_dice_len_long
import nuvio.composeapp.generated.resources.curio_dice_len_mid
import nuvio.composeapp.generated.resources.curio_dice_len_short
import nuvio.composeapp.generated.resources.curio_dice_loading
import nuvio.composeapp.generated.resources.curio_dice_name_era
import nuvio.composeapp.generated.resources.curio_dice_name_genre
import nuvio.composeapp.generated.resources.curio_dice_name_length
import nuvio.composeapp.generated.resources.curio_dice_name_mood
import nuvio.composeapp.generated.resources.curio_dice_name_type
import nuvio.composeapp.generated.resources.curio_dice_no_matches
import nuvio.composeapp.generated.resources.curio_dice_nomatch_body
import nuvio.composeapp.generated.resources.curio_dice_nomatch_drop
import nuvio.composeapp.generated.resources.curio_dice_nomatch_title
import nuvio.composeapp.generated.resources.curio_dice_not_for_me
import nuvio.composeapp.generated.resources.curio_dice_nothing_matches
import nuvio.composeapp.generated.resources.curio_dice_one_match
import nuvio.composeapp.generated.resources.curio_dice_picks_match
import nuvio.composeapp.generated.resources.curio_dice_play
import nuvio.composeapp.generated.resources.curio_dice_reset
import nuvio.composeapp.generated.resources.curio_dice_roll_again
import nuvio.composeapp.generated.resources.curio_dice_roll_the_dice
import nuvio.composeapp.generated.resources.curio_dice_rolled_before
import nuvio.composeapp.generated.resources.curio_dice_rolling
import nuvio.composeapp.generated.resources.curio_dice_series
import nuvio.composeapp.generated.resources.curio_dice_skip
import nuvio.composeapp.generated.resources.curio_dice_title
import nuvio.composeapp.generated.resources.curio_dice_try_without
import nuvio.composeapp.generated.resources.curio_dice_your_pick
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

private val DiceInk = Color(0xFF111111)
private val DiceInk2 = Color.White.copy(alpha = 0.72f)
private val DiceInk3 = Color.White.copy(alpha = 0.5f)
private val DiceWarn = Color(0xFFFFB4A9)
private val DiceCover = Color(0xFF2A2A30)

/** One answer to a question: what it says, the filter it would set, how many titles it leaves, and whether it is the current one. */
private class DiceChoice(
    val label: String,
    val filter: CurioDiceFilter,
    val count: Int,
    val chosen: Boolean,
    val isAny: Boolean,
    val mood: CurioMood? = null,
)

/**
 * Roll the dice, as one glass sheet over a blurred poster, the way the mockup draws it. The five questions are rows of
 * chips you can scroll sideways and tap: type, then mood, length, genre and era. Each row appears when the one before it
 * is answered, and every answer shows how many titles it leaves. A hand of covers shows what is left, and one big button
 * rolls: a reel of covers that settles on a pick.
 */
@Composable
internal fun CurioDiceScreen(
    model: CurioDiceModel,
    loading: Boolean,
    empty: Boolean,
    onClose: () -> Unit,
    onPlay: (MetaPreview) -> Unit,
    onDetails: (MetaPreview) -> Unit,
    onNotForMe: (MetaPreview) -> Unit,
) {
    val backdrop = rememberNuvioBackdrop()
    val pageColor = MaterialTheme.nuvio.colors.background
    val mood = model.filter.mood ?: CurioMood.ForYou
    val glow = curioMoodColor(mood, 0.75f, 0.5f, 1f)
    val glassAvailable = isLiquidGlassAvailable()
    PlatformBackHandler(enabled = true) { if (!model.back()) onClose() }

    val art = (model.current ?: model.landing ?: model.preview.firstOrNull())?.item?.let { it.poster ?: it.banner }

    // Swiping the top of the sheet down closes it; letting go early springs it back.
    val scope = rememberCoroutineScope()
    val dragY = remember { Animatable(0f) }
    val dismissAt = with(LocalDensity.current) { 120.dp.toPx() }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(model.phase) {
        // A firm tick when the reel lands on a pick.
        if (model.phase == DicePhase.Reveal) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val dragHandle = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = {
                if (dragY.value > dismissAt) onClose() else scope.launch { dragY.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)) }
            },
            onDragCancel = { scope.launch { dragY.animateTo(0f) } },
        ) { change, amount ->
            change.consume()
            scope.launch { dragY.snapTo((dragY.value + amount).coerceAtLeast(0f)) }
        }
    }
    // The screen behind must not get touches. The root takes them after the controls have had theirs; consuming them
    // on the final pass instead would make every control read a finger's small movement as a cancelled tap.
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        // What the sheet's glass reads from: the pick's poster, blurred and tinted with the mood.
        Box(Modifier.fillMaxSize().nuvioBackdropSource(backdrop).background(pageColor)) {
            if (art != null) {
                AsyncImage(
                    model = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .scale(1.25f)
                        .then(if (glassAvailable) Modifier.blur(18.dp) else Modifier)
                        .alpha(if (glassAvailable) 1f else 0.22f),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(glow.copy(alpha = 0.55f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(0.5f * 1000f, 0f),
                            radius = 1100f,
                        ),
                    )
                    .background(Color(0xFF08080A).copy(alpha = 0.55f)),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                // The card ends above the navigation bar, not behind it.
                .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = nuvioSafeBottomPadding(10.dp))
                .graphicsLayer { translationY = dragY.value }
                .curioGlass(backdrop, RoundedCornerShape(38.dp), tint = Color.White.copy(alpha = 0.07f), blur = 34.dp)
                .padding(top = 6.dp),
        ) {
            SheetHeader(model, backdrop, onClose, dragHandle)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    empty -> DiceMessage(stringResource(Res.string.curio_dice_empty))
                    loading || model.dice == null -> DiceLoading()
                    else -> DiceBody(model, backdrop, glow, onPlay, onDetails, onNotForMe)
                }
            }
        }
    }
}

@Composable
private fun DiceLoading() {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        NuvioLoadingIndicator()
        Spacer(Modifier.height(14.dp))
        Text(stringResource(Res.string.curio_dice_loading), color = DiceInk2, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DiceMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = DiceInk2, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

/** The dice mark and what the sheet is doing, with a close button. */
@Composable
private fun SheetHeader(model: CurioDiceModel, backdrop: NuvioBackdrop, onClose: () -> Unit, dragHandle: Modifier) {
    val title = when (model.phase) {
        DicePhase.Spinning -> stringResource(Res.string.curio_dice_rolling)
        DicePhase.Reveal -> stringResource(Res.string.curio_dice_your_pick)
        else -> stringResource(Res.string.curio_dice_title)
    }
    Column(dragHandle.fillMaxWidth()) {
        // The grab handle: drag the sheet from here, or from the title, to close it.
        Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f)))
        }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Casino, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(9.dp))
            Text(
                title,
                color = Color.White,
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = curioButtonFontFamily()),
                fontWeight = FontWeight.Bold,
            )
        }
        CurioGlassCircle(
            backdrop = backdrop,
            onClick = onClose,
            contentDescription = stringResource(Res.string.curio_dice_close),
            size = 44.dp,
        ) {
            Icon(Icons.Rounded.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
    }
}

// ── Body ───────────────────────────────────────────────────────────────────────────────────────────────

private const val FILTERS_VIEW = 0
private const val SPIN_VIEW = 1
private const val REVEAL_VIEW = 2
private const val NO_MATCH_VIEW = 3

/** The screen the dice is on, with a fade between the questions, the reel and the pick. */
@Composable
private fun DiceBody(
    model: CurioDiceModel,
    backdrop: NuvioBackdrop,
    glow: Color,
    onPlay: (MetaPreview) -> Unit,
    onDetails: (MetaPreview) -> Unit,
    onNotForMe: (MetaPreview) -> Unit,
) {
    val view = when (model.phase) {
        DicePhase.Filters -> FILTERS_VIEW
        DicePhase.Spinning -> SPIN_VIEW
        DicePhase.Reveal -> REVEAL_VIEW
        DicePhase.NoMatch -> NO_MATCH_VIEW
    }
    AnimatedContent(
        targetState = view,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(140)) },
        label = "dice-view",
    ) { target ->
        when (target) {
            SPIN_VIEW -> SpinScreen(model)
            REVEAL_VIEW -> RevealScreen(model, backdrop, onPlay, onDetails, onNotForMe)
            NO_MATCH_VIEW -> NoMatchScreen(model, backdrop)
            else -> QuestionsSheet(model, backdrop, glow)
        }
    }
}

// ── The questions ──────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun matchesText(count: Int): String = when (count) {
    0 -> stringResource(Res.string.curio_dice_no_matches)
    1 -> stringResource(Res.string.curio_dice_one_match)
    else -> stringResource(Res.string.curio_dice_picks_match, count)
}

/** The count, the rows of questions, the hand of covers, and the Roll button. */
@Composable
private fun QuestionsSheet(model: CurioDiceModel, backdrop: NuvioBackdrop, glow: Color) {
    Column(Modifier.fillMaxSize()) {
        CountRow(model, backdrop)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 150.dp)) {
                model.questions.forEachIndexed { index, step ->
                    AnimatedVisibility(
                        visible = index < model.unlocked,
                        enter = fadeIn(tween(320)) + expandVertically(tween(320)),
                        exit = fadeOut(tween(120)),
                    ) {
                        QuestionRail(step, model, backdrop)
                    }
                }
            }
            // The hand of covers rests just above the button, as in the mockup.
            CoverDeck(model.preview, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(150.dp))
        }
        RollFooter(model, glow)
    }
}

/** How many titles match, and Reset, or the one answer to drop when nothing does. */
@Composable
private fun CountRow(model: CurioDiceModel, backdrop: NuvioBackdrop) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 10.dp).height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            matchesText(model.matches),
            color = if (model.matches == 0) DiceWarn else Color.White,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        val loosen = model.loosen?.takeIf { model.matches == 0 }
        Text(
            text = if (loosen != null) {
                stringResource(Res.string.curio_dice_drop, questionName(loosen.step).lowercase())
            } else {
                stringResource(Res.string.curio_dice_reset)
            },
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .height(40.dp)
                .curioPress(Role.Button) { if (loosen != null) model.loosen() else model.reset() }
                .curioGlass(backdrop, CircleShape, blur = 14.dp)
                .padding(horizontal = 16.dp)
                .wrapContentHeight(Alignment.CenterVertically),
        )
    }
}

/** One question: its name and a row of answers. */
@Composable
private fun QuestionRail(step: DiceStep, model: CurioDiceModel, backdrop: NuvioBackdrop) {
    val choices = choicesFor(step, model)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(
            questionName(step).uppercase(),
            color = DiceInk3,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.1.sp,
            modifier = Modifier.padding(start = 20.dp, bottom = 7.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            choices.forEach { choice ->
                RailChip(choice, backdrop) { model.answer(choice.filter, step) }
            }
        }
    }
}

/** An answer: a glass pill with the label, how many titles it leaves, and, for moods, the colour of the mood. */
@Composable
private fun RailChip(choice: DiceChoice, backdrop: NuvioBackdrop, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val enabled = choice.count > 0 || choice.chosen || choice.isAny
    val ink = if (choice.chosen) DiceInk else Color.White
    Row(
        Modifier
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .then(
                if (enabled) {
                    Modifier.curioPress(Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    }
                } else {
                    Modifier
                },
            )
            .curioGlass(backdrop, CircleShape, lit = choice.chosen, blur = 14.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        choice.mood?.let { mood ->
            Box(Modifier.size(9.dp).clip(CircleShape).background(curioMoodColor(mood, 0.75f, 0.6f)))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            choice.label,
            color = ink,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (!choice.isAny && choice.count > 0) {
            Spacer(Modifier.width(7.dp))
            Text(
                choice.count.toString(),
                color = ink.copy(alpha = 0.62f),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** A hand of covers of what the answers leave, fanned out. */
@Composable
private fun CoverDeck(picks: List<CurioPick>, modifier: Modifier) {
    val shown = picks.take(7)
    Box(modifier.padding(bottom = 6.dp), contentAlignment = Alignment.BottomCenter) {
        shown.forEachIndexed { index, pick ->
            val k = index - (shown.size - 1) / 2f
            Box(
                Modifier
                    .offset(x = (k * 54).dp, y = (abs(k) * 7).dp)
                    .rotate(k * 6f)
                    .shadow(10.dp, RoundedCornerShape(14.dp))
                    .size(78.dp, 117.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DiceCover),
            ) {
                pick.item.poster?.let {
                    AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** The big button along the foot: Roll the dice. */
@Composable
private fun RollFooter(model: CurioDiceModel, glow: Color) {
    val haptic = LocalHapticFeedback.current
    val enabled = model.canRoll
    Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .alpha(if (enabled) 1f else 0.4f)
                .then(if (enabled) Modifier.shadow(18.dp, CircleShape, ambientColor = glow, spotColor = glow) else Modifier)
                .then(
                    if (enabled) {
                        Modifier.curioPress(Role.Button) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            model.roll()
                        }
                    } else {
                        Modifier
                    },
                )
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color.White, Color(0xFFD9CDFC)))),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Casino, contentDescription = null, tint = DiceInk, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (enabled) stringResource(Res.string.curio_dice_roll_the_dice) else stringResource(Res.string.curio_dice_nothing_matches),
                color = DiceInk,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = curioButtonFontFamily()),
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
            )
        }
    }
}

/** A glass pill with an icon and a label. */
@Composable
private fun DiceGlassButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    backdrop: NuvioBackdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .height(48.dp)
            .curioPress(Role.Button, onClick)
            .curioGlass(backdrop, CircleShape, blur = 14.dp)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// ── Nothing matches ────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun NoMatchScreen(model: CurioDiceModel, backdrop: NuvioBackdrop) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = DiceInk3, modifier = Modifier.size(52.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(Res.string.curio_dice_nomatch_title),
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall.copy(fontFamily = curioButtonFontFamily()),
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        val loosen = model.loosen
        val body = buildString {
            append(stringResource(Res.string.curio_dice_nomatch_body))
            if (loosen != null) {
                append(' ')
                append(stringResource(Res.string.curio_dice_nomatch_drop, questionName(loosen.step).lowercase(), loosen.matchesIfLoosened))
            }
        }
        Text(body, color = DiceInk2, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(22.dp))
        if (loosen != null) {
            DiceGlassButton(
                label = stringResource(Res.string.curio_dice_try_without, questionName(loosen.step).lowercase()),
                icon = Icons.Rounded.Refresh,
                backdrop = backdrop,
                onClick = { model.loosen() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
        }
        DiceGlassButton(
            label = stringResource(Res.string.curio_dice_change_answers),
            icon = Icons.Rounded.Casino,
            backdrop = backdrop,
            onClick = { model.back() },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ── The reel ───────────────────────────────────────────────────────────────────────────────────────────

private val ReelPosterWidth = 150.dp
private val ReelPosterHeight = 225.dp
private val ReelGap = 14.dp
private val ReelWindowHeight = 270.dp

/** Covers sliding past from right to left, slowing to a stop on the pick in the middle. */
@Composable
private fun SpinScreen(model: CurioDiceModel) {
    val density = LocalDensity.current
    val landing = model.landing
    val strip = remember(model.rollId) { model.reel.take(16) + listOfNotNull(landing) }
    val offset = remember(model.rollId) { Animatable(0f) }
    Column(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { model.skipReel() } },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(ReelWindowHeight)
                .clipToBounds()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.2f to Color.Black,
                            0.8f to Color.Black,
                            1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            val windowPx = with(density) { maxWidth.toPx() }
            LaunchedEffect(model.rollId, windowPx) {
                val step = with(density) { (ReelPosterWidth + ReelGap).toPx() }
                // The first cover starts in the middle, the strip runs left, and the last cover, the pick, stops there.
                val start = (windowPx - with(density) { ReelPosterWidth.toPx() }) / 2f
                val end = start - (strip.size - 1) * step
                offset.snapTo(start)
                offset.animateTo(end, tween(2500, easing = CubicBezierEasing(0.1f, 0.75f, 0.12f, 1f)))
            }
            Row(
                Modifier
                    .align(Alignment.CenterStart)
                    .wrapContentWidth(align = Alignment.Start, unbounded = true)
                    .graphicsLayer { translationX = offset.value },
                horizontalArrangement = Arrangement.spacedBy(ReelGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                strip.forEach { pick ->
                    Box(
                        Modifier
                            .shadow(12.dp, RoundedCornerShape(20.dp))
                            .size(ReelPosterWidth, ReelPosterHeight)
                            .clip(RoundedCornerShape(20.dp))
                            .background(DiceCover),
                    ) {
                        pick.item.poster?.let {
                            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(Res.string.curio_dice_in_deck, model.matches),
            color = DiceInk2,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(Res.string.curio_dice_skip),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(role = Role.Button) { model.skipReel() }
                .padding(horizontal = 18.dp, vertical = 12.dp),
        )
    }
}

// ── The pick ───────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun RevealScreen(
    model: CurioDiceModel,
    backdrop: NuvioBackdrop,
    onPlay: (MetaPreview) -> Unit,
    onDetails: (MetaPreview) -> Unit,
    onNotForMe: (MetaPreview) -> Unit,
) {
    val pick = model.current ?: return
    val item = pick.item
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
            Box(
                Modifier
                    .shadow(16.dp, RoundedCornerShape(20.dp))
                    .width(128.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(DiceCover)
                    .clickable(role = Role.Button) { onDetails(item) },
            ) {
                (item.poster ?: item.banner)?.let {
                    AsyncImage(model = it, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.name,
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = curioButtonFontFamily()),
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val kindLabel = curioTypeLabel(if (curioKindOf(item.type) == CurioKind.Series) CurioContentType.Series else CurioContentType.Movies)
                val meta = listOfNotNull(
                    CurioDice.yearOf(item)?.toString(),
                    kindLabel,
                    item.runtime?.takeIf { it.isNotBlank() },
                ).joinToString("  •  ")
                Text(meta, color = DiceInk2, style = MaterialTheme.typography.labelMedium, maxLines = 2)
                val rating = curioRatingOf(item)
                val line = listOfNotNull(
                    rating?.let { "★ ${((it * 10).toInt() / 10.0)}" },
                    item.ageRating?.takeIf { it.isNotBlank() },
                ).joinToString("  •  ")
                if (line.isNotBlank()) {
                    Text(line, color = Color(0xFFFFD24D), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        CurioReasonChip(text = curioReasonText(pick), backdrop = backdrop)
        item.description?.takeIf { it.isNotBlank() }?.let { text ->
            Text(text, color = DiceInk2, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        CurioPlayPill(
            label = stringResource(Res.string.curio_dice_play),
            onClick = { onPlay(item) },
            modifier = Modifier.fillMaxWidth().height(54.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DiceGlassButton(
                label = stringResource(Res.string.curio_dice_roll_again),
                icon = Icons.Rounded.Casino,
                backdrop = backdrop,
                onClick = { model.roll() },
                modifier = Modifier.weight(1f),
            )
            DiceGlassButton(
                label = stringResource(Res.string.curio_dice_not_for_me),
                icon = Icons.Rounded.ThumbDown,
                backdrop = backdrop,
                onClick = {
                    onNotForMe(item)
                    model.notForMe()
                },
                modifier = Modifier.weight(1f),
            )
        }
        if (model.showHistory) {
            Text(
                stringResource(Res.string.curio_dice_rolled_before).uppercase(),
                color = DiceInk3,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.1.sp,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                model.history.asReversed().forEach { earlier ->
                    Box(
                        Modifier
                            .size(64.dp, 96.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(DiceCover)
                            .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) { model.goTo(earlier) },
                    ) {
                        earlier.item.poster?.let {
                            AsyncImage(model = it, contentDescription = earlier.item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}

// ── Pieces ─────────────────────────────────────────────────────────────────────────────────────────────

/** The short name of a question. */
@Composable
private fun questionName(step: DiceStep): String = stringResource(
    when (step) {
        DiceStep.Type -> Res.string.curio_dice_name_type
        DiceStep.Mood -> Res.string.curio_dice_name_mood
        DiceStep.Length -> Res.string.curio_dice_name_length
        DiceStep.Genre -> Res.string.curio_dice_name_genre
        DiceStep.Era, DiceStep.Ready -> Res.string.curio_dice_name_era
    },
)

/** A genre as it is shown: each word capitalised. */
private fun diceGenreLabel(genre: String): String =
    genre.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

@Composable
private fun lengthLabel(length: CurioDiceLength): String = stringResource(
    when (length) {
        CurioDiceLength.Under90 -> Res.string.curio_dice_len_short
        CurioDiceLength.From90To120 -> Res.string.curio_dice_len_mid
        CurioDiceLength.Over120 -> Res.string.curio_dice_len_long
    },
)

@Composable
private fun eraLabel(era: CurioDiceEra): String = stringResource(
    when (era) {
        CurioDiceEra.Seventies -> Res.string.curio_dice_era_70s
        CurioDiceEra.Eighties -> Res.string.curio_dice_era_80s
        CurioDiceEra.Nineties -> Res.string.curio_dice_era_90s
        CurioDiceEra.TwoThousands -> Res.string.curio_dice_era_2000s
        CurioDiceEra.TwentyTens -> Res.string.curio_dice_era_2010s
        CurioDiceEra.Recent -> Res.string.curio_dice_era_recent
    },
)

/** The answers on offer for a question, each with the count it would leave given the other answers so far. */
@Composable
private fun choicesFor(step: DiceStep, model: CurioDiceModel): List<DiceChoice> {
    val f = model.filter
    fun choice(label: String, filter: CurioDiceFilter, chosen: Boolean, isAny: Boolean = false, mood: CurioMood? = null) =
        DiceChoice(label, filter, model.countFor(filter), chosen, isAny, mood)

    return when (step) {
        DiceStep.Type -> listOf(
            choice(stringResource(Res.string.curio_dice_anything), f.copy(kind = null, anime = false), !f.anime && f.kind == null, isAny = true),
            choice(stringResource(Res.string.curio_dice_films), f.copy(kind = CurioKind.Movie, anime = false), !f.anime && f.kind == CurioKind.Movie),
            choice(stringResource(Res.string.curio_dice_series), f.copy(kind = CurioKind.Series, anime = false), !f.anime && f.kind == CurioKind.Series),
            choice(stringResource(Res.string.curio_dice_anime), f.copy(kind = null, anime = true), f.anime),
        )
        DiceStep.Mood -> listOf(choice(stringResource(Res.string.curio_dice_any_mood), f.copy(mood = null), f.mood == null, isAny = true)) +
            CurioMood.entries.filter { it != CurioMood.ForYou && it != CurioMood.Quick }.map { mood ->
                choice(curioMoodLabel(mood), f.copy(mood = mood), f.mood == mood, mood = mood)
            }
        DiceStep.Length -> listOf(choice(stringResource(Res.string.curio_dice_any_length), f.copy(length = null), f.length == null, isAny = true)) +
            CurioDiceLength.entries.map { length -> choice(lengthLabel(length), f.copy(length = length), f.length == length) }
        DiceStep.Genre -> listOf(choice(stringResource(Res.string.curio_dice_any_genre), f.copy(genre = null), f.genre == null, isAny = true)) +
            model.genres.map { genre -> choice(diceGenreLabel(genre), f.copy(genre = genre), f.genre == genre) }
        DiceStep.Era, DiceStep.Ready -> listOf(choice(stringResource(Res.string.curio_dice_any_era), f.copy(era = null), f.era == null, isAny = true)) +
            CurioDiceEra.entries.map { era -> choice(eraLabel(era), f.copy(era = era), f.era == era) }
    }
}
