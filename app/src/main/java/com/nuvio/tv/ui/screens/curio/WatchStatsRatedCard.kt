package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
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
import androidx.compose.runtime.withFrameNanos
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.contract.CurioRatedTitle
import com.nuvio.tv.ui.theme.InterFamily

/** How many posters the card shows; the rest are counted in a "+N" tile. Two rows of six. */
private const val RATED_COLUMNS = 6
private const val RATED_SHOWN = 12

/**
 * The titles behind Loved, Liked or Not for me, as a card over the Watch stats page, not a screen of its own. The
 * posters rise in one after another. Back or Close puts focus back on the tile it was opened from; the Close button
 * is the only thing on it that takes focus, so the remote cannot wander off to the page underneath.
 */
@Composable
internal fun RatedTitlesCard(
    kind: RatedKind,
    total: Int,
    titles: List<CurioRatedTitle>,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { closeFocus.requestFocus() }
    }
    val shown = titles.take(RATED_SHOWN)
    val more = (total - shown.size).coerceAtLeast(0)

    // The card itself comes in a little: it fades and settles from slightly smaller.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(260, easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f))) }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(620.dp)
                .graphicsLayer {
                    alpha = enter.value
                    val s = 0.96f + 0.04f * enter.value
                    scaleX = s
                    scaleY = s
                }
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1B1B1D))
                .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                .padding(horizontal = 20.dp, vertical = 17.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(StudioAccent.copy(alpha = 0.26f)),
                    contentAlignment = Alignment.Center,
                ) {
                    when (kind) {
                        RatedKind.Loved -> DoubleThumbUpIcon(tint = StudioInk, size = 17.dp)
                        RatedKind.Liked -> Icon(Icons.Filled.ThumbUp, null, tint = StudioInk, modifier = Modifier.size(19.dp))
                        RatedKind.NotForMe -> Icon(Icons.Filled.ThumbDown, null, tint = StudioInk, modifier = Modifier.size(19.dp))
                    }
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            when (kind) {
                                RatedKind.Loved -> R.string.curio_stats_rated_loved
                                RatedKind.Liked -> R.string.curio_stats_rated_liked
                                RatedKind.NotForMe -> R.string.curio_stats_rated_not
                            },
                        ),
                        color = StudioInk, fontFamily = InterFamily, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.01).em, maxLines = 1,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.curio_stats_rated_titles, total, total) + " · " + stringResource(
                            when (kind) {
                                RatedKind.Loved -> R.string.curio_stats_rated_line_loved
                                RatedKind.Liked -> R.string.curio_stats_rated_line_liked
                                RatedKind.NotForMe -> R.string.curio_stats_rated_line_not
                            },
                        ),
                        color = StudioInk3, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                StudioButton(
                    label = stringResource(R.string.curio_stats_rated_close),
                    onClick = onClose,
                    tone = StudioTone.Soft,
                    icon = Icons.Filled.Close,
                    iconSize = 14.dp,
                    focusRequester = closeFocus,
                    focusUp = closeFocus, focusDown = closeFocus, focusLeft = closeFocus, focusRight = closeFocus,
                )
            }
            Spacer(Modifier.height(15.dp))
            if (shown.isEmpty()) {
                Text(
                    text = stringResource(if (total > 0) R.string.curio_stats_rated_unknown else R.string.curio_stats_rated_empty),
                    color = StudioInk3, fontFamily = InterFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 34.dp),
                )
            } else {
                val cells = shown.size + if (more > 0) 1 else 0
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    (0 until cells).chunked(RATED_COLUMNS).forEach { rowIndexes ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowIndexes.forEach { index ->
                                RatedCell(
                                    index = index,
                                    title = shown.getOrNull(index),
                                    more = more,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            // A short last row keeps its cells the same width as the others.
                            repeat(RATED_COLUMNS - rowIndexes.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * What stands in for a poster Curio has none of: the title's first letters on a soft violet tile. The name is always
 * shown next to it, so the tile only has to say "there is a title here" without breaking a long name over a narrow box.
 */
@Composable
internal fun PosterFallback(name: String, fontSize: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) {
    val initials = name.split(' ', ':', '-').filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        .take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Box(
        modifier.background(StudioAccent.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, color = StudioInk2, fontFamily = InterFamily, fontSize = fontSize, fontWeight = FontWeight.ExtraBold)
    }
}

/** One poster with its name under it, rising in after the ones before it. The last cell can be the "+N" tile. */
@Composable
private fun RatedCell(index: Int, title: CurioRatedTitle?, more: Int, modifier: Modifier) {
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        // Starts a beat after the card, then each poster a little after the one before it.
        kotlinx.coroutines.delay(90L + index * 42L)
        rise.animateTo(1f, tween(460, easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.18f)))
    }
    Column(
        modifier.graphicsLayer {
            val v = rise.value
            alpha = (v * 1.8f).coerceIn(0f, 1f)
            val s = 0.7f + 0.3f * v
            scaleX = s
            scaleY = s
            translationY = (1f - v) * 23.dp.toPx()
        },
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(7.dp)).background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                title == null -> Text("+$more", color = StudioInk2, fontFamily = InterFamily, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                title.poster != null -> AsyncImage(model = title.poster, contentDescription = title.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else -> PosterFallback(title.name, 20.sp, Modifier.fillMaxSize())
            }
        }
        Text(
            text = title?.name.orEmpty(),
            color = StudioInk, fontFamily = InterFamily, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).height(14.dp),
        )
    }
}
