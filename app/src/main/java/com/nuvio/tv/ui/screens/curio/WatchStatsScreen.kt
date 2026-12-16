package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.CURIO_LEVEL_TITLE_STARTS
import com.nuvio.tv.core.curio.CurioTrait
import com.nuvio.tv.core.curio.CurioWatchStats
import com.nuvio.tv.core.curio.curioLevelTitleIndex
import com.nuvio.tv.core.curio.curioTraitsOf
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlin.math.roundToInt

/** The name of each title in [CURIO_LEVEL_TITLE_STARTS], in the same order. */
private val LevelTitleRes = listOf(
    R.string.curio_level_title_1,
    R.string.curio_level_title_2,
    R.string.curio_level_title_3,
    R.string.curio_level_title_4,
    R.string.curio_level_title_5,
    R.string.curio_level_title_6,
    R.string.curio_level_title_7,
    R.string.curio_level_title_8,
    R.string.curio_level_title_9,
)

/** Donut slices, biggest genre first, in the same spread of colours the mobile Taste DNA uses. */
private val SliceColors = listOf(
    Color(0xFFFF6B8A), // rose
    Color(0xFFFFA040), // orange
    Color(0xFFFFD54F), // yellow
    Color(0xFF4DC3B8), // teal
    Color(0xFF42A5F5), // blue
    Color(0xFF9C6BFF), // violet
    Color(0xFFE070F0), // pink
)
private val OthersColor = Color(0xFF8E8E9A)
private val MovieColor = Color(0xFFFF6B8A)
private val SeriesColor = Color(0xFF4DC3B8)
private val XpStart = Color(0xFFFF6B8A)
private val XpEnd = Color(0xFF9C6BFF)
private val DefaultAvatarColor = Color(0xFF1E88E5)

private val CardShape = RoundedCornerShape(16.dp)
private val PillShape = RoundedCornerShape(14.dp)

/**
 * The Watch stats page, opened from the Curio header.
 *
 * Top: the profile's picture and level, with the XP towards the next one and the headline numbers.
 * Below: the Taste DNA on the left, and the films-against-series balance and the title ladder on the right.
 * Everything fits a 1080p screen except the title ladder, which scrolls and opens at the level held now.
 */
@Composable
fun WatchStatsScreen(
    onClose: () -> Unit,
    viewModel: WatchStatsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val stats = state.stats
    val backFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { backFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        CurioBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .padding(
                    start = NuvioTheme.spacing.xl,
                    end = NuvioTheme.spacing.xl,
                    top = NuvioTheme.spacing.sm,
                    bottom = NuvioTheme.spacing.sm,
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassChip(
                    label = stringResource(R.string.curio_stats_back),
                    selected = false,
                    onSelect = onClose,
                    focusRequester = backFocus,
                )
                Spacer(Modifier.width(NuvioTheme.spacing.md))
                Text(
                    text = stringResource(R.string.curio_stats_page_title),
                    color = NuvioTheme.colors.TextPrimary,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                )
            }
            Spacer(Modifier.height(NuvioTheme.spacing.sm))

            if (stats == null || state.loading) {
                CenteredMessage(stringResource(R.string.curio_stats_loading))
            } else if (stats.titlesWatched == 0 && stats.totalWatchedMs == 0L) {
                CenteredMessage(stringResource(R.string.curio_stats_empty))
            } else {
                HeroCard(stats = stats, profile = state.profile)
                Spacer(Modifier.height(NuvioTheme.spacing.sm))
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                ) {
                    TasteCard(stats, Modifier.weight(0.56f).fillMaxHeight())
                    Column(
                        Modifier.weight(0.44f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                    ) {
                        BalanceCard(stats)
                        LevelLadder(
                            level = stats.level,
                            currentIndex = curioLevelTitleIndex(stats.level),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/** The profile's picture, name and level, the XP towards the next level, and the three headline numbers. */
@Composable
private fun HeroCard(stats: CurioWatchStats, profile: WatchStatsProfile?) {
    val name = profile?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.curio_stats_profile_fallback)
    val titleIndex = curioLevelTitleIndex(stats.level)
    StatCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
        ) {
            ProfileAvatar(
                name = name,
                colorHex = profile?.avatarColorHex,
                imageUrl = profile?.avatarImageUrl,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
                Text(
                    text = name,
                    color = NuvioTheme.colors.TextPrimary,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.curio_stats_level_line,
                        stats.level,
                        stringResource(LevelTitleRes[titleIndex]),
                    ),
                    color = XpEnd,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                XpBar(fraction = stats.levelProgress)
                Text(
                    text = stringResource(
                        R.string.curio_stats_xp_progress,
                        formatCount(stats.xp - stats.levelFloorXp),
                        formatCount(stats.nextLevelXp - stats.levelFloorXp),
                    ) + "  ·  " + stringResource(
                        R.string.curio_stats_xp_next,
                        formatCount(stats.nextLevelXp - stats.xp),
                        stats.level + 1,
                    ),
                    color = NuvioTheme.colors.TextSecondary,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MetricPill(
                value = watchTimeLabel(stats.totalWatchedMs),
                label = stringResource(R.string.curio_stats_watch_time),
            )
            MetricPill(
                value = stats.titlesWatched.toString(),
                label = stringResource(R.string.curio_stats_titles),
            )
            MetricPill(
                value = stats.episodesWatched.toString(),
                label = stringResource(R.string.curio_stats_episodes),
            )
        }
    }
}

/** The profile's picture in a circle; the first letter of the name when there is no picture. */
@Composable
private fun ProfileAvatar(name: String, colorHex: String?, imageUrl: String?) {
    val accent = remember(colorHex) { parseAvatarColor(colorHex) }
    Box(
        Modifier
            .size(80.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.35f))
            .border(2.dp, Color.White.copy(alpha = 0.28f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.take(1).uppercase(),
                color = Color.White,
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            )
        }
    }
}

/** A small rounded tile with one headline number and its label, sitting in the hero card. */
@Composable
private fun MetricPill(value: String, label: String) {
    Column(
        Modifier
            .width(150.dp)
            .clip(PillShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), PillShape)
            .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            color = NuvioTheme.colors.TextPrimary,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The XP bar, filled to how far the viewer is through the current level. */
@Composable
private fun XpBar(fraction: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color.White.copy(alpha = 0.12f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(XpStart, XpEnd))),
        )
    }
}

/** The Taste DNA: a donut of the genres watched most, the colours beside it, and the traits this viewing earns. */
@Composable
private fun TasteCard(stats: CurioWatchStats, modifier: Modifier) {
    val traits = curioTraitsOf(stats)
    StatCard(modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.curio_stats_taste_title),
            color = NuvioTheme.colors.TextPrimary,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
        )
        Text(
            text = stringResource(R.string.curio_stats_taste_sub, stats.titlesWithGenres),
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        if (stats.genres.isEmpty()) {
            Text(
                text = stringResource(R.string.curio_stats_taste_none),
                color = NuvioTheme.colors.TextSecondary,
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl),
            ) {
                GenreDonut(stats)
                GenreLegend(stats, Modifier.weight(1f))
            }
        }
        if (traits.isNotEmpty()) {
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                traits.forEach { trait -> TraitChip(trait) }
            }
        }
    }
}

@Composable
private fun TraitChip(trait: CurioTrait) {
    val label = stringResource(
        when (trait) {
            CurioTrait.Balanced -> R.string.curio_trait_balanced
            CurioTrait.FilmFan -> R.string.curio_trait_film_fan
            CurioTrait.SeriesDevotee -> R.string.curio_trait_series_devotee
            CurioTrait.BingeReady -> R.string.curio_trait_binge_ready
            CurioTrait.WideTaste -> R.string.curio_trait_wide_taste
        }
    )
    Box(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(XpEnd.copy(alpha = 0.18f))
            .border(1.dp, XpEnd.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            .padding(horizontal = NuvioTheme.spacing.md, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = NuvioTheme.colors.TextPrimary,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

/** The donut: one arc per genre, then a grey arc for the rest, with the biggest genre in the middle. */
@Composable
private fun GenreDonut(stats: CurioWatchStats) {
    val top = stats.genres.firstOrNull()
    val topName = top?.let { localizedGenreLabel(it.genre) }
    Box(Modifier.size(168.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = 28.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            var start = -90f
            stats.genres.forEachIndexed { index, genre ->
                val sweep = genre.share * 360f
                if (sweep > 0f) {
                    drawArc(
                        color = SliceColors[index % SliceColors.size],
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx),
                    )
                }
                start += sweep
            }
            val others = stats.othersShare * 360f
            if (others > 0f) {
                drawArc(
                    color = OthersColor,
                    startAngle = start,
                    sweepAngle = others,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${percentOf(top?.share)}%",
                color = NuvioTheme.colors.TextPrimary,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            )
            if (topName != null) {
                Text(
                    text = topName,
                    color = NuvioTheme.colors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The genres with their colour and percentage, and Others last. */
@Composable
private fun GenreLegend(stats: CurioWatchStats, modifier: Modifier) {
    val names = stats.genres.map { localizedGenreLabel(it.genre) }
    val othersName = stringResource(R.string.curio_stats_others)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        stats.genres.forEachIndexed { index, genre ->
            LegendRow(
                color = SliceColors[index % SliceColors.size],
                name = names[index],
                percent = percentOf(genre.share),
            )
        }
        LegendRow(color = OthersColor, name = othersName, percent = percentOf(stats.othersShare))
    }
}

@Composable
private fun LegendRow(color: Color, name: String, percent: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(NuvioTheme.spacing.sm))
        Text(
            text = name,
            color = NuvioTheme.colors.TextPrimary,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$percent%",
            color = NuvioTheme.colors.TextSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Films against series, as one bar with the two shares and their percentages under it. */
@Composable
private fun BalanceCard(stats: CurioWatchStats) {
    val moviePercent = percentOf(stats.movieShare)
    val seriesPercent = percentOf(stats.seriesShare)
    val moviesLabel = stringResource(R.string.curio_stats_balance_movies)
    val seriesLabel = stringResource(R.string.curio_stats_balance_series)
    StatCard(Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.curio_stats_balance_title),
            color = NuvioTheme.colors.TextPrimary,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        Row(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.12f)),
        ) {
            if (stats.movieShare > 0f) {
                Box(Modifier.weight(stats.movieShare).fillMaxHeight().background(MovieColor))
            }
            if (stats.seriesShare > 0f) {
                Box(Modifier.weight(stats.seriesShare).fillMaxHeight().background(SeriesColor))
            }
        }
        Spacer(Modifier.height(NuvioTheme.spacing.xs))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "$moviesLabel $moviePercent%",
                color = MovieColor,
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = "$seriesLabel $seriesPercent%",
                color = SeriesColor,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Every level and the title it unlocks. The reached ones are lit, the one held now is marked, and the rest are dim. */
@Composable
private fun LevelLadder(level: Int, currentIndex: Int, modifier: Modifier) {
    StatCard(modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.curio_stats_ladder_title),
            color = NuvioTheme.colors.TextPrimary,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        // The ladder has more titles than fit the card, so it scrolls; it opens scrolled to the
        // level held now, with the levels above and below a short flick away.
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex.coerceIn(0, CURIO_LEVEL_TITLE_STARTS.lastIndex))
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            itemsIndexed(CURIO_LEVEL_TITLE_STARTS) { index, start ->
                val reached = level >= start
                val isCurrent = index == currentIndex
                val tint = when {
                    isCurrent -> XpEnd
                    reached -> NuvioTheme.colors.TextPrimary
                    else -> NuvioTheme.colors.TextSecondary.copy(alpha = 0.5f)
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.curio_stats_lv, start),
                        color = tint,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.width(72.dp),
                    )
                    Text(
                        text = stringResource(LevelTitleRes[index]),
                        color = tint,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = when {
                            isCurrent -> stringResource(R.string.curio_stats_current)
                            reached -> ""
                            else -> stringResource(R.string.curio_stats_locked)
                        },
                        color = tint,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

/** A translucent card with a hairline edge, the shape every block on the page shares. */
@Composable
private fun StatCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(CardShape)
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), CardShape)
            .padding(NuvioTheme.spacing.md),
        content = content,
    )
}

/**
 * Watch time label with mobile's rounding: total time is rounded to the nearest hour, then shown
 * as days/hours (or the shorter unit), prefixed with "~" because fallbacks are estimates.
 */
@Composable
private fun watchTimeLabel(ms: Long): String {
    val totalMinutes = (ms / 60_000L).coerceAtLeast(0L)
    if (totalMinutes <= 0L) return stringResource(R.string.curio_stats_duration_m, 0L)
    if (totalMinutes < 60L) return "~" + stringResource(R.string.curio_stats_duration_m, totalMinutes)
    val totalHours = (totalMinutes + 30L) / 60L
    val days = totalHours / 24L
    val hours = totalHours % 24L
    return "~" + when {
        days > 0L && hours > 0L -> stringResource(R.string.curio_stats_duration_dh, days, hours)
        days > 0L -> stringResource(R.string.curio_stats_duration_d, days)
        else -> stringResource(R.string.curio_stats_duration_h, totalHours)
    }
}

/** The profile's colour from its stored hex code, or the default blue when it cannot be read. */
private fun parseAvatarColor(hex: String?): Color {
    if (hex.isNullOrBlank()) return DefaultAvatarColor
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(DefaultAvatarColor)
}

private fun percentOf(share: Float?): Int = ((share ?: 0f) * 100f).roundToInt()

private fun formatCount(value: Long): String = String.format("%,d", value.coerceAtLeast(0L))
