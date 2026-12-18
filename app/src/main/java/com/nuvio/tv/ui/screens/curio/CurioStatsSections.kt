package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.ui.theme.InterFamily
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.contract.CurioHealth
import com.nuvio.tv.core.curio.contract.CurioTasteBar
import com.nuvio.tv.core.curio.contract.CurioTasteSummary
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.roundToInt

/** How many bars each taste group shows, so the card keeps a steady height. */
private const val TASTE_BARS = 4

/**
 * A stats card the remote can land on. It is read-only, but it takes focus so Down from the top of the page
 * scrolls the page to it. It shows nothing when focused: there is nothing to press, so no glow or ring.
 */
@Composable
private fun FocusStatCard(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.focusable()) {
        content()
    }
}

/**
 * "Your taste": what Curio has learned from the profile's history and ratings. Genres, decades and languages as
 * short bars, and one line about what the profile has been into lately.
 */
@Composable
internal fun YourTasteCard(taste: CurioTasteSummary?, modifier: Modifier = Modifier) {
    FocusStatCard(modifier) {
        StatCard(Modifier.fillMaxWidth().fillMaxHeight()) {
            Text(
                text = stringResource(R.string.curio_taste_title),
                color = StudioInk,
                fontFamily = InterFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
            if (taste == null) {
                Spacer(Modifier.height(NuvioTheme.spacing.sm))
                Text(
                    text = stringResource(R.string.curio_taste_learning),
                    color = StudioInk3,
                    style = MaterialTheme.typography.bodyLarge,
                )
                return@StatCard
            }
            taste.lately?.let {
                Text(
                    text = it,
                    color = CurioViolet,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            Spacer(Modifier.height(NuvioTheme.spacing.md))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)) {
                TasteBars(stringResource(R.string.curio_taste_genres), taste.genres, Modifier.weight(1f))
                TasteBars(stringResource(R.string.curio_taste_decades), taste.decades, Modifier.weight(1f))
                TasteBars(stringResource(R.string.curio_taste_languages), taste.languages, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TasteBars(title: String, bars: List<CurioTasteBar>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            color = StudioInk3,
            style = MaterialTheme.typography.labelLarge,
        )
        val top = bars.maxOfOrNull { it.share }?.takeIf { it > 0f } ?: 1f
        bars.take(TASTE_BARS).forEach { bar ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = bar.label,
                        color = StudioInk,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${(bar.share * 100f).roundToInt()}%",
                        color = StudioInk3,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.12f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((bar.share / top).coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(CurioViolet),
                    )
                }
            }
        }
    }
}

/**
 * "How Curio is doing": the last 30 days of its picks, as plain counts. Shown is how many picks reached the
 * screen, then how many were opened, played and finished, and how many were rated or hidden.
 */
@Composable
internal fun HealthCard(health: CurioHealth?, modifier: Modifier = Modifier) {
    FocusStatCard(modifier) {
        StatCard(Modifier.fillMaxWidth().fillMaxHeight()) {
            Text(
                text = stringResource(R.string.curio_health_title),
                color = StudioInk,
                fontFamily = InterFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.curio_health_sub),
                color = StudioInk3,
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.height(NuvioTheme.spacing.md))
            if (health == null || health.shown == 0) {
                Text(
                    text = stringResource(R.string.curio_health_none),
                    color = StudioInk3,
                    style = MaterialTheme.typography.bodyLarge,
                )
                return@StatCard
            }
            val cells = listOf(
                R.string.curio_health_shown to health.shown,
                R.string.curio_health_opened to health.opened,
                R.string.curio_health_played to health.played,
                R.string.curio_health_finished to health.finished,
                R.string.curio_health_rated to health.rated,
                R.string.curio_health_hidden to health.hidden,
            )
            cells.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                    pair.forEach { (label, value) ->
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
                        ) {
                            Text(
                                text = value.toString(),
                                color = StudioInk,
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            )
                            Text(
                                text = stringResource(label),
                                color = StudioInk3,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
