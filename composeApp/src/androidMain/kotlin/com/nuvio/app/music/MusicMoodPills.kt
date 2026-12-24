package com.nuvio.app.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The moods on Home. Each one opens Search with its own query. */
internal enum class MusicMood(val labelRes: StringResource, val queryRes: StringResource) {
    FOCUS(Res.string.music_mood_focus, Res.string.music_mood_query_focus),
    ENERGY(Res.string.music_mood_energy, Res.string.music_mood_query_energy),
    CHILL(Res.string.music_mood_chill, Res.string.music_mood_query_chill),
    THROWBACK(Res.string.music_mood_throwback, Res.string.music_mood_query_throwback),
}

/** The resting pill colour from the design: a little lighter than a card. */
private val MoodPillIdle = Color(0xFF1C1C1F)

/**
 * The row of mood pills under the Home hero. One is white (selected); tapping a pill selects it
 * and hands its search query to [onMood]. The selection is not kept after leaving Home.
 */
@Composable
internal fun MusicMoodPills(
    onMood: (query: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = MusicMood.entries.map { stringResource(it.labelRes) }
    val queries = MusicMood.entries.map { stringResource(it.queryRes) }
    val groupDescription = stringResource(Res.string.music_mood_row_description)
    var selectedIndex by rememberSaveable { mutableIntStateOf(0) }
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup()
            .semantics { contentDescription = groupDescription },
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(items = labels, key = { index, _ -> "mood-$index" }) { index, label ->
            MoodPill(
                label = label,
                selected = index == selectedIndex,
                onClick = {
                    selectedIndex = index
                    onMood(queries[index])
                },
            )
        }
    }
}

@Composable
private fun MoodPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val background by animateColorAsState(
        targetValue = if (selected) Color.White else MoodPillIdle,
        animationSpec = motionTween<Color>(200),
        label = "moodPillBackground",
    )
    val content by animateColorAsState(
        targetValue = if (selected) Color.Black else MusicPalette.text,
        animationSpec = motionTween<Color>(200),
        label = "moodPillContent",
    )
    val fade = motionTween<Float>(200)
    val sizeSpec = motionTween<IntSize>(200)
    // The touch target is 44 dp tall; the pill itself is the design's 40 dp.
    Box(
        Modifier
            .height(44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(RoundedCornerShape(musicCorner(22.dp)))
            .semantics {
                role = Role.Button
                this.selected = selected
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(musicCorner(20.dp)))
                .background(background)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(fade) + expandHorizontally(sizeSpec),
                exit = fadeOut(fade) + shrinkHorizontally(sizeSpec),
            ) {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(19.dp),
                )
            }
            Text(
                text = label,
                color = content,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/**
 * Shrinks a control slightly while it is pressed, like the design's buttons. Follows the Music
 * animation speed and stays still when animation is off.
 */
@Composable
internal fun Modifier.musicPressScale(source: InteractionSource, pressedScale: Float = 0.96f): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = motionTween<Float>(150),
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
