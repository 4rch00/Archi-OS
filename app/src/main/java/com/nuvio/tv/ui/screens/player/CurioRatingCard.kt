package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.CurioReaction
import com.nuvio.tv.ui.screens.curio.CurioBase
import com.nuvio.tv.ui.screens.curio.DoubleThumbUpIcon
import com.nuvio.tv.ui.screens.curio.GlassChip
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * "How was it?" at the end of a film or a season.
 *
 * Deliberately small and out of the way: it sits over the credits, which are still playing, and
 * asks one question that can be answered with a single press. It never blocks the picture and it
 * never comes back once answered, including "not for me".
 *
 * Drawn in Curio's own glass, the same panel and buttons as the Curio page and its poster menu, so a rating
 * given here looks like a rating given there. Which title it is for sits under the question.
 *
 * Only shown when there is nothing to watch next, so a season's middle episodes never ask. When it shows is
 * decided by the caller; this only draws it.
 */
@Composable
fun CurioRatingCard(
    title: String,
    onReaction: (CurioReaction) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val loveFocus = remember { FocusRequester() }
    val shape = RoundedCornerShape(14.dp)

    // The card arrives on its own, so focus has to be put on it deliberately; otherwise the
    // remote is still pointed at the player controls underneath.
    LaunchedEffect(title) {
        withFrameNanos { }
        runCatching { loveFocus.requestFocus() }
    }

    Column(
        modifier = modifier
            .width(420.dp)
            .clip(shape)
            .background(CurioBase.copy(alpha = 0.9f), shape)
            .background(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.03f))),
                shape,
            )
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.12f))),
                shape,
            )
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.curio_rate_question),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.66f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(NuvioTheme.spacing.md))

        // Love it first and focused, so the usual answer is one press away; Left and Right reach the others.
        Row(
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassChip(
                label = stringResource(R.string.curio_rate_love),
                selected = false,
                onSelect = { onReaction(CurioReaction.Loved) },
                iconSlot = { DoubleThumbUpIcon() },
                focusRequester = loveFocus,
            )
            GlassChip(
                label = stringResource(R.string.curio_rate_like),
                selected = false,
                onSelect = { onReaction(CurioReaction.Liked) },
                icon = Icons.Filled.ThumbUp,
            )
            GlassChip(
                label = stringResource(R.string.curio_rate_not_for_me),
                selected = false,
                onSelect = { onReaction(CurioReaction.Hidden) },
                icon = Icons.Filled.ThumbDown,
            )
        }

        Spacer(Modifier.height(NuvioTheme.spacing.xs))
        Text(
            text = stringResource(R.string.curio_rate_dismiss_hint),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.4f),
            textAlign = TextAlign.Center,
        )
    }
}
