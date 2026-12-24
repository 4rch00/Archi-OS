package com.nuvio.app.features.curio

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.glass.NuvioBackdrop
import com.nuvio.app.core.ui.glass.liquidGlassSurface
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_mood_desc_cozy
import nuvio.composeapp.generated.resources.curio_mood_desc_family
import nuvio.composeapp.generated.resources.curio_mood_desc_feel_good
import nuvio.composeapp.generated.resources.curio_mood_desc_for_you
import nuvio.composeapp.generated.resources.curio_mood_desc_funny
import nuvio.composeapp.generated.resources.curio_mood_desc_gritty
import nuvio.composeapp.generated.resources.curio_mood_desc_hidden_gems
import nuvio.composeapp.generated.resources.curio_mood_desc_international
import nuvio.composeapp.generated.resources.curio_mood_desc_mind_bending
import nuvio.composeapp.generated.resources.curio_mood_desc_moving
import nuvio.composeapp.generated.resources.curio_mood_desc_quick
import nuvio.composeapp.generated.resources.curio_mood_desc_romantic
import nuvio.composeapp.generated.resources.curio_mood_desc_scary
import nuvio.composeapp.generated.resources.curio_mood_desc_strange
import nuvio.composeapp.generated.resources.curio_mood_desc_thriller
import nuvio.composeapp.generated.resources.curio_picks_count
import nuvio.composeapp.generated.resources.curio_picks_one
import nuvio.composeapp.generated.resources.curio_stats_level
import nuvio.composeapp.generated.resources.curio_dice_roll
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/*
 * The glass kit for the Curio page. Every surface goes through [curioGlass], which uses the app's liquid glass when the
 * phone supports it and the glass setting is on, and a plain dark pane otherwise, as the navigation bar does.
 */

/** The hue of each mood, in degrees. They match the phone mockup. */
internal fun curioMoodHue(mood: CurioMood): Float = when (mood) {
    CurioMood.ForYou -> 265f
    CurioMood.FeelGood -> 42f
    CurioMood.Cozy -> 24f
    CurioMood.Funny -> 52f
    CurioMood.Romantic -> 335f
    CurioMood.Moving -> 215f
    CurioMood.Scary -> 358f
    CurioMood.Thriller -> 8f
    CurioMood.Gritty -> 18f
    CurioMood.MindBending -> 262f
    CurioMood.Strange -> 290f
    CurioMood.HiddenGems -> 168f
    CurioMood.Family -> 130f
    CurioMood.International -> 192f
    CurioMood.Quick -> 205f
}

internal fun curioMoodColor(
    mood: CurioMood,
    saturation: Float = 0.8f,
    lightness: Float = 0.6f,
    alpha: Float = 1f,
): Color = Color.hsl(curioMoodHue(mood), saturation, lightness, alpha)

private val GlassFallback = Color(0xFF2A2A30)
private val GlassFallbackLit = Color(0xFFF1F1F1)
private val GlassInk = Color(0xFF111111)

/** A glass surface: liquid glass over [backdrop] where supported, a dark pane where not, with a hairline edge. */
@Composable
internal fun Modifier.curioGlass(
    backdrop: NuvioBackdrop?,
    shape: Shape,
    lit: Boolean = false,
    tint: Color = Color.White.copy(alpha = 0.10f),
    blur: Dp = 18.dp,
    lens: Dp = 0.dp,
): Modifier {
    val ready = backdrop?.takeIf { it.isReady }
    val surfaceTint = if (lit) Color.White.copy(alpha = 0.92f) else tint
    return this
        .liquidGlassSurface(
            backdrop = ready,
            shape = shape,
            tint = surfaceTint,
            fallback = if (lit) GlassFallbackLit else GlassFallback,
            blurRadius = blur,
            refractionHeight = lens,
            refractionAmount = lens * 1.5f,
            withVibrancy = true,
            withHighlight = true,
            withShadow = false,
        )
        .border(0.75.dp, Color.White.copy(alpha = if (lit) 0.5f else 0.16f), shape)
}

/** A tap target that squashes a little while pressed. */
@Composable
internal fun Modifier.curioPress(role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "curio-press",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(interactionSource = source, indication = null, role = role, onClick = onClick)
}

/** A round glass button. [lit] fills it white, for a state that is on. */
@Composable
internal fun CurioGlassCircle(
    backdrop: NuvioBackdrop?,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    lit: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .curioPress(onClick = onClick)
            .curioGlass(backdrop, CircleShape, lit = lit, lens = 8.dp)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** The one solid button on the hero: white, with dark text. */
@Composable
internal fun CurioPlayPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(50.dp)
            .curioPress(onClick = onClick)
            .clip(CircleShape)
            .background(Color.White),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = GlassInk,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = GlassInk,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = curioButtonFontFamily(),
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            ),
            maxLines = 1,
        )
    }
}

/** Roll the dice, as a glass pill with the dice mark. */
@Composable
internal fun CurioRollPill(onClick: () -> Unit, backdrop: NuvioBackdrop?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(44.dp)
            .curioPress(onClick = onClick)
            .curioGlass(backdrop, CircleShape, lens = 8.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Casino,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(Res.string.curio_dice_roll),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = curioButtonFontFamily(), fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}

/** The line that says why the title is here, as a small glass pill. */
@Composable
internal fun CurioReasonChip(text: String, backdrop: NuvioBackdrop?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(32.dp)
            .curioGlass(backdrop, CircleShape, blur = 14.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = curioButtonFontFamily(), fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The level, with a ring for how far through it the profile is. Opens Watch stats. */
@Composable
internal fun CurioLevelChip(
    level: Int,
    progress: Float,
    onClick: () -> Unit,
    backdrop: NuvioBackdrop?,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(Res.string.curio_stats_level, level)
    Row(
        modifier = modifier
            .height(44.dp)
            .curioPress(onClick = onClick)
            .curioGlass(backdrop, CircleShape, lens = 8.dp)
            .padding(start = 7.dp, end = 14.dp)
            .semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 3.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)
                drawArc(
                    color = Color.White.copy(alpha = 0.22f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke),
                )
                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            Text(
                text = level.toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = curioButtonFontFamily(), fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

/**
 * The type choice as one glass control with a lens that slides to the chosen type, a little springy. The segments are
 * sized by their label so Documentary has room.
 */
@Composable
internal fun CurioTypeSegmented(
    selected: CurioContentType,
    onSelect: (CurioContentType) -> Unit,
    mood: CurioMood,
    backdrop: NuvioBackdrop?,
    modifier: Modifier = Modifier,
) {
    val types = CurioContentType.entries
    val labels = types.map { curioTypeLabel(it) }
    val bounds = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val index = types.indexOf(selected)
    val target = bounds[index]
    val density = LocalDensity.current
    val left by animateFloatAsState(
        targetValue = target?.first ?: 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "curio-lens-x",
    )
    val width by animateFloatAsState(
        targetValue = target?.second ?: 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "curio-lens-w",
    )
    val glow = curioMoodColor(mood, 0.8f, 0.6f, 0.55f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .curioGlass(backdrop, CircleShape, lens = 10.dp)
            .padding(4.dp),
    ) {
        if (target != null) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(left.roundToInt(), 0) }
                    .width(with(density) { width.toDp() })
                    .fillMaxHeight()
                    .shadow(10.dp, CircleShape, ambientColor = glow, spotColor = glow)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE4DEF5)))),
            )
        }
        Row(modifier = Modifier.fillMaxSize()) {
            types.forEachIndexed { i, type ->
                val on = i == index
                Box(
                    modifier = Modifier
                        .weight(labels[i].length.coerceAtLeast(3) + 4f)
                        .fillMaxHeight()
                        .onGloballyPositioned { bounds[i] = it.positionInParent().x to it.size.width.toFloat() }
                        .curioPress(role = Role.Tab) { onSelect(type) }
                        .semantics { this.selected = on },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labels[i],
                        color = if (on) GlassInk else Color.White.copy(alpha = 0.88f),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = curioButtonFontFamily(),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
    }
}

/** The mood choices: a glass chip each, tinted by its own colour, with the chosen one filled white. */
@Composable
internal fun CurioMoodRow(
    selected: CurioMood,
    onSelect: (CurioMood) -> Unit,
    backdrop: NuvioBackdrop?,
    modifier: Modifier = Modifier,
) {
    val moods = CurioMood.entries.filterNot { it == CurioMood.Quick }
    val listState = rememberLazyListState()
    LaunchedEffect(selected) {
        listState.animateScrollToItem(moods.indexOf(selected).coerceAtLeast(0))
    }
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(moods) { _, mood ->
            val on = mood == selected
            val label = curioMoodLabel(mood)
            Row(
                modifier = Modifier
                    .height(44.dp)
                    .curioPress(role = Role.RadioButton) { onSelect(mood) }
                    .curioGlass(
                        backdrop = backdrop,
                        shape = CircleShape,
                        lit = on,
                        tint = curioMoodColor(mood, 0.7f, 0.5f, 0.22f),
                    )
                    .padding(horizontal = 15.dp)
                    .semantics { this.selected = on },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .background(
                            if (on) curioMoodColor(mood, 0.8f, 0.45f) else curioMoodColor(mood, 0.85f, 0.62f),
                            CircleShape,
                        ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = label,
                    color = if (on) GlassInk else Color.White,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = curioButtonFontFamily(),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/** What the mood means, in one line, with how many picks it leaves. */
@Composable
internal fun CurioMoodLine(mood: CurioMood, count: Int, modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = curioMoodDescription(mood),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (count == 1) stringResource(Res.string.curio_picks_one) else stringResource(Res.string.curio_picks_count, count),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = tokens.colors.textPrimary,
            maxLines = 1,
        )
    }
}

@Composable
internal fun curioMoodDescription(mood: CurioMood): String = stringResource(
    when (mood) {
        CurioMood.ForYou -> Res.string.curio_mood_desc_for_you
        CurioMood.FeelGood -> Res.string.curio_mood_desc_feel_good
        CurioMood.Cozy -> Res.string.curio_mood_desc_cozy
        CurioMood.Funny -> Res.string.curio_mood_desc_funny
        CurioMood.Romantic -> Res.string.curio_mood_desc_romantic
        CurioMood.Moving -> Res.string.curio_mood_desc_moving
        CurioMood.Scary -> Res.string.curio_mood_desc_scary
        CurioMood.Thriller -> Res.string.curio_mood_desc_thriller
        CurioMood.Gritty -> Res.string.curio_mood_desc_gritty
        CurioMood.MindBending -> Res.string.curio_mood_desc_mind_bending
        CurioMood.Strange -> Res.string.curio_mood_desc_strange
        CurioMood.HiddenGems -> Res.string.curio_mood_desc_hidden_gems
        CurioMood.Family -> Res.string.curio_mood_desc_family
        CurioMood.International -> Res.string.curio_mood_desc_international
        CurioMood.Quick -> Res.string.curio_mood_desc_quick
    },
)
