package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.CurioReaction
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch

/** How long the drawer waits after focus leaves it before closing, so moving between its choices never shuts it. */
private const val DRAWER_CLOSE_PAUSE_MS = 150L

/** The rounded shape of the long drawer, and of the options inside it. */
private val DrawerShape = RoundedCornerShape(8.dp)

/** The font for the Curio buttons: Sora, the one koianime.lol uses for its buttons. */
internal val CurioButtonFont = FontFamily(
    Font(R.font.sora_regular, FontWeight.Normal),
    Font(R.font.sora_medium, FontWeight.Medium),
    Font(R.font.sora_semibold, FontWeight.SemiBold),
    Font(R.font.sora_bold, FontWeight.Bold),
)

/**
 * The Rate control. Clicking Rate opens one long glass drawer to its right, holding the three ratings. The drawer
 * is laid over the row, so it never pushes the other buttons. Choosing a rating closes the drawer, and Rate
 * pulses once to show what was chosen, like Netflix's rating buttons. [vertical] stacks the ratings below Rate,
 * for the poster menu.
 */
@Composable
internal fun CurioRateChoices(
    onRate: (CurioReaction) -> Unit,
    focusDown: FocusRequester? = null,
    vertical: Boolean = false,
    /** The rating already given to the title, shown on the Rate button in place of "Rate". */
    currentRating: CurioReaction? = null,
) {
    if (vertical) {
        RateStacked(onRate = onRate, focusDown = focusDown)
    } else {
        RateDrawer(onRate = onRate, focusDown = focusDown, currentRating = currentRating)
    }
}

/** Rate with the drawer opening to its right, laid over the row so the other buttons stay where they are. */
@Composable
private fun RateDrawer(
    onRate: (CurioReaction) -> Unit,
    focusDown: FocusRequester?,
    currentRating: CurioReaction?,
) {
    var open by remember { mutableStateOf(false) }
    // Which of Rate and its ratings hold focus. The drawer closes only when none does, after a short pause.
    var focusedIds by remember { mutableStateOf(setOf<String>()) }
    fun setFocus(id: String, gained: Boolean) {
        focusedIds = if (gained) focusedIds + id else focusedIds - id
    }
    LaunchedEffect(focusedIds, open) {
        if (open && focusedIds.isEmpty()) {
            delay(DRAWER_CLOSE_PAUSE_MS)
            if (focusedIds.isEmpty()) open = false
        }
    }
    val rateFocus = remember { FocusRequester() }
    val firstChoice = remember { FocusRequester() }
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var rateWidthPx by remember { mutableIntStateOf(0) }
    val gapPx = with(density) { 8.dp.roundToPx() }

    // The chosen rating: Rate pulses once, then the drawer stays closed.
    fun choose(reaction: CurioReaction) {
        open = false
        // Focus goes back to Rate before the drawer's options leave, so focus is never lost.
        runCatching { rateFocus.requestFocus() }
        scope.launch {
            scale.animateTo(1.15f, tween(durationMillis = 140))
            scale.animateTo(1f, tween(durationMillis = 260))
        }
        onRate(reaction)
    }

    Box(Modifier) {
        Box(Modifier.onSizeChanged { rateWidthPx = it.width }) {
            // Once rated, the button shows that rating, so the choice is confirmed on screen.
            val loveIcon: (@Composable () -> Unit)? = if (currentRating == CurioReaction.Loved) {
                { DoubleThumbUpIcon() }
            } else {
                null
            }
            GlassChip(
                label = stringResource(
                    when (currentRating) {
                        CurioReaction.Hidden -> R.string.curio_rate_not_for_me
                        CurioReaction.Liked -> R.string.curio_rate_like
                        CurioReaction.Loved -> R.string.curio_rate_love
                        else -> R.string.curio_action_rate
                    },
                ),
                selected = open,
                // A rated title is cleared by pressing its rating again, and Rate comes back.
                onSelect = {
                    if (currentRating != null) choose(CurioReaction.Cleared) else open = !open
                },
                icon = if (loveIcon != null) {
                    null
                } else if (currentRating == CurioReaction.Hidden) {
                    Icons.Filled.ThumbDown
                } else {
                    Icons.Filled.ThumbUp
                },
                iconSlot = loveIcon,
                focusRequester = rateFocus,
                focusDown = focusDown,
                focusRight = if (open) firstChoice else null,
                onFocusChange = { gained -> setFocus("rate", gained) },
                modifier = Modifier.graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
            )
        }
        if (open) {
            // Zero-size and placed to the right of Rate, so the drawer draws over the row without moving it.
            Box(
                Modifier.layout { measurable, _ ->
                    val placeable = measurable.measure(Constraints())
                    layout(0, 0) { placeable.placeRelative(rateWidthPx + gapPx, 0) }
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .height(34.dp)
                        .clip(DrawerShape)
                        .background(Color.White.copy(alpha = 0.14f), DrawerShape)
                        .border(1.dp, Color.White.copy(alpha = 0.5f), DrawerShape)
                        .padding(horizontal = 4.dp),
                ) {
                    DrawerOption(
                        label = stringResource(R.string.curio_rate_not_for_me),
                        icon = { Icon(Icons.Filled.ThumbDown, null, tint = Color.White, modifier = Modifier.size(18.dp)) },
                        focusRequester = firstChoice,
                        focusLeft = rateFocus,
                        onFocusChange = { setFocus("hidden", it) },
                        onClick = { choose(CurioReaction.Hidden) },
                    )
                    DrawerOption(
                        label = stringResource(R.string.curio_rate_like),
                        icon = { Icon(Icons.Filled.ThumbUp, null, tint = Color.White, modifier = Modifier.size(18.dp)) },
                        onFocusChange = { setFocus("liked", it) },
                        onClick = { choose(CurioReaction.Liked) },
                    )
                    DrawerOption(
                        label = stringResource(R.string.curio_rate_love),
                        icon = { DoubleThumbUpIcon() },
                        onFocusChange = { setFocus("loved", it) },
                        onClick = { choose(CurioReaction.Loved) },
                    )
                }
            }
        }
    }
}

/** A rating inside the drawer: its icon and label, with a soft highlight when focused. */
@Composable
private fun DrawerOption(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester? = null,
    focusLeft: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(if (focusLeft != null) Modifier.focusProperties { left = focusLeft } else Modifier)
            .onFocusChanged {
                focused = it.isFocused
                onFocusChange(it.isFocused)
            }
            .drawBehind { if (focused) drawFocusHalo() }
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (focused) Color.White.copy(alpha = 0.32f) else Color.Transparent,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        icon()
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = CurioButtonFont,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            ),
        )
    }
}

/** The vertical version for the poster menu: Rate, with the three ratings stacked below it once it is clicked. */
@Composable
private fun RateStacked(onRate: (CurioReaction) -> Unit, focusDown: FocusRequester?) {
    var open by remember { mutableStateOf(false) }
    val firstChoice = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { if (!it.hasFocus) open = false },
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
    ) {
        GlassChip(
            label = stringResource(R.string.curio_action_rate),
            selected = open,
            onSelect = { open = !open },
            icon = Icons.Filled.ThumbUp,
            focusDown = if (open) firstChoice else focusDown,
            modifier = Modifier.fillMaxWidth(),
        )
        if (open) {
            GlassChip(
                label = stringResource(R.string.curio_rate_not_for_me),
                selected = false,
                onSelect = { open = false; onRate(CurioReaction.Hidden) },
                icon = Icons.Filled.ThumbDown,
                focusRequester = firstChoice,
                focusDown = focusDown,
                modifier = Modifier.fillMaxWidth(),
            )
            GlassChip(
                label = stringResource(R.string.curio_rate_like),
                selected = false,
                onSelect = { open = false; onRate(CurioReaction.Liked) },
                icon = Icons.Filled.ThumbUp,
                focusDown = focusDown,
                modifier = Modifier.fillMaxWidth(),
            )
            GlassChip(
                label = stringResource(R.string.curio_rate_love),
                selected = false,
                onSelect = { open = false; onRate(CurioReaction.Loved) },
                iconSlot = { DoubleThumbUpIcon() },
                focusDown = focusDown,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Two thumbs up side by side, for Love it. */
@Composable
internal fun DoubleThumbUpIcon(tint: Color = Color.White, size: androidx.compose.ui.unit.Dp = 16.dp) {
    Box(Modifier.size(width = size + 6.dp, height = size + 2.dp)) {
        Icon(
            imageVector = Icons.Filled.ThumbUp,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size).align(Alignment.CenterStart),
        )
        Icon(
            imageVector = Icons.Filled.ThumbUp,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size).align(Alignment.CenterEnd),
        )
    }
}
