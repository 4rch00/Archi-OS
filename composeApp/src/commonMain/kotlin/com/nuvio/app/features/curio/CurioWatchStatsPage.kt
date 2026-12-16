package com.nuvio.app.features.curio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_back
import nuvio.composeapp.generated.resources.curio_level_title_1
import nuvio.composeapp.generated.resources.curio_level_title_2
import nuvio.composeapp.generated.resources.curio_level_title_3
import nuvio.composeapp.generated.resources.curio_level_title_4
import nuvio.composeapp.generated.resources.curio_level_title_5
import nuvio.composeapp.generated.resources.curio_level_title_6
import nuvio.composeapp.generated.resources.curio_level_title_7
import nuvio.composeapp.generated.resources.curio_level_title_8
import nuvio.composeapp.generated.resources.curio_level_title_9
import nuvio.composeapp.generated.resources.curio_stats_balance_movies
import nuvio.composeapp.generated.resources.curio_stats_balance_series
import nuvio.composeapp.generated.resources.curio_stats_balance_title
import nuvio.composeapp.generated.resources.curio_stats_current
import nuvio.composeapp.generated.resources.curio_stats_duration_dh
import nuvio.composeapp.generated.resources.curio_stats_duration_hm
import nuvio.composeapp.generated.resources.curio_stats_duration_m
import nuvio.composeapp.generated.resources.curio_stats_empty
import nuvio.composeapp.generated.resources.curio_stats_episodes
import nuvio.composeapp.generated.resources.curio_stats_ladder_title
import nuvio.composeapp.generated.resources.curio_stats_level_line
import nuvio.composeapp.generated.resources.curio_stats_loading
import nuvio.composeapp.generated.resources.curio_stats_locked
import nuvio.composeapp.generated.resources.curio_stats_lv
import nuvio.composeapp.generated.resources.curio_stats_others
import nuvio.composeapp.generated.resources.curio_stats_page_title
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.settings.ProfileInsightsBody
import nuvio.composeapp.generated.resources.curio_stats_profile_fallback
import nuvio.composeapp.generated.resources.curio_stats_profile_title
import nuvio.composeapp.generated.resources.profile_insights_stat_completed
import nuvio.composeapp.generated.resources.profile_insights_stat_continue
import nuvio.composeapp.generated.resources.profile_insights_stat_library
import nuvio.composeapp.generated.resources.profile_insights_stat_upcoming
import nuvio.composeapp.generated.resources.curio_stats_taste_none
import nuvio.composeapp.generated.resources.curio_stats_taste_sub
import nuvio.composeapp.generated.resources.curio_stats_taste_title
import nuvio.composeapp.generated.resources.curio_stats_titles
import nuvio.composeapp.generated.resources.curio_stats_watch_time
import nuvio.composeapp.generated.resources.curio_stats_xp_next
import nuvio.composeapp.generated.resources.curio_stats_xp_progress
import nuvio.composeapp.generated.resources.curio_trait_balanced
import nuvio.composeapp.generated.resources.curio_trait_binge_ready
import nuvio.composeapp.generated.resources.curio_trait_film_fan
import nuvio.composeapp.generated.resources.curio_trait_series_devotee
import nuvio.composeapp.generated.resources.curio_trait_wide_taste
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.nuvio
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val LevelTitleRes: List<StringResource> = listOf(
    Res.string.curio_level_title_1,
    Res.string.curio_level_title_2,
    Res.string.curio_level_title_3,
    Res.string.curio_level_title_4,
    Res.string.curio_level_title_5,
    Res.string.curio_level_title_6,
    Res.string.curio_level_title_7,
    Res.string.curio_level_title_8,
    Res.string.curio_level_title_9,
)

/** Donut slices, biggest genre first. */
private val SliceColors = listOf(
    Color(0xFFFF6B8A),
    Color(0xFFFFA040),
    Color(0xFFFFD54F),
    Color(0xFF4DC3B8),
    Color(0xFF42A5F5),
    Color(0xFF9C6BFF),
    Color(0xFFE070F0),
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
 * The Watch stats page, opened from the Curio header. Stacked for a phone: the profile and its level, the Taste DNA,
 * the movie and series balance, and the title ladder.
 */
@Composable
internal fun CurioWatchStatsPage(
    stats: CurioWatchStats?,
    loading: Boolean,
    profileName: String?,
    avatarColorHex: String?,
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.nuvio.colors.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = LocalNuvioBottomNavigationOverlayPadding.current),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(Res.string.action_back),
                    tint = MaterialTheme.nuvio.colors.textPrimary,
                )
            }
            Text(
                text = stringResource(Res.string.curio_stats_page_title),
                color = MaterialTheme.nuvio.colors.textPrimary,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(8.dp))

        // The profile's own watch stats, ported verbatim: same engine, same sections,
        // same numbers as Settings → Profile (collections open from the hero chips).
        // Curio's XP bar and level title ride inside that hero as its footer, and the
        // level ladder closes the page.
        val curioStats = stats
        ProfileInsightsBody(
            isTablet = false,
            onSwitchProfile = null,
            onEditProfile = null,
            onPosterClick = onPosterClick,
            onBack = null,
            heroFooter = {
                if (curioStats != null && !loading) {
                    XpStrip(curioStats)
                }
            },
        )
        if (curioStats != null && !loading) {
            Spacer(Modifier.height(12.dp))
            LevelLadder(level = curioStats.level, currentIndex = curioLevelTitleIndex(curioStats.level))
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = MaterialTheme.nuvio.colors.textSecondary,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun HeroCard(stats: CurioWatchStats, profileName: String?, avatarColorHex: String?) {
    val name = profileName?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.curio_stats_profile_fallback)
    val titleIndex = curioLevelTitleIndex(stats.level)
    StatCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ProfileAvatar(name = name, colorHex = avatarColorHex)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = name,
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        Res.string.curio_stats_level_line,
                        stats.level,
                        stringResource(LevelTitleRes[titleIndex]),
                    ),
                    color = XpEnd,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        XpBar(fraction = stats.levelProgress)
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(
                Res.string.curio_stats_xp_progress,
                formatCount(stats.xp - stats.levelFloorXp),
                formatCount(stats.nextLevelXp - stats.levelFloorXp),
            ) + "  ·  " + stringResource(
                Res.string.curio_stats_xp_next,
                formatCount(stats.nextLevelXp - stats.xp),
                stats.level + 1,
            ),
            color = MaterialTheme.nuvio.colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricPill(
                value = watchTimeLabel(stats.totalWatchedMs),
                label = stringResource(Res.string.curio_stats_watch_time),
                modifier = Modifier.weight(1f),
            )
            MetricPill(
                value = stats.titlesWatched.toString(),
                label = stringResource(Res.string.curio_stats_titles),
                modifier = Modifier.weight(1f),
            )
            MetricPill(
                value = stats.episodesWatched.toString(),
                label = stringResource(Res.string.curio_stats_episodes),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ProfileAvatar(name: String, colorHex: String?) {
    val accent = remember(colorHex) { parseAvatarColor(colorHex) }
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.35f))
            .border(2.dp, Color.White.copy(alpha = 0.28f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.take(1).uppercase(),
            color = Color.White,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
        )
    }
}

@Composable
private fun MetricPill(value: String, label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Column(
        modifier
            .clip(PillShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), PillShape)
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            color = MaterialTheme.nuvio.colors.textPrimary,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            color = MaterialTheme.nuvio.colors.textSecondary,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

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
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(XpStart, XpEnd))),
        )
    }
}

/** The Taste DNA: a donut of the genres watched most, the colours beside it, and the traits this viewing earns. */
@Composable
private fun TasteCard(stats: CurioWatchStats) {
    val traits = curioTraitsOf(stats)
    StatCard(Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.curio_stats_taste_title),
            color = MaterialTheme.nuvio.colors.textPrimary,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
        )
        Text(
            text = stringResource(Res.string.curio_stats_taste_sub, stats.titlesWithGenres),
            color = MaterialTheme.nuvio.colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.height(12.dp))
        if (stats.genres.isEmpty()) {
            Text(
                text = stringResource(Res.string.curio_stats_taste_none),
                color = MaterialTheme.nuvio.colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                GenreDonut(stats)
                GenreLegend(stats, Modifier.weight(1f))
            }
        }
        if (traits.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                traits.forEach { trait -> TraitChip(trait) }
            }
        }
    }
}

@Composable
private fun TraitChip(trait: CurioTrait) {
    val label = stringResource(
        when (trait) {
            CurioTrait.Balanced -> Res.string.curio_trait_balanced
            CurioTrait.FilmFan -> Res.string.curio_trait_film_fan
            CurioTrait.SeriesDevotee -> Res.string.curio_trait_series_devotee
            CurioTrait.BingeReady -> Res.string.curio_trait_binge_ready
            CurioTrait.WideTaste -> Res.string.curio_trait_wide_taste
        },
    )
    Box(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(XpEnd.copy(alpha = 0.18f))
            .border(1.dp, XpEnd.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = MaterialTheme.nuvio.colors.textPrimary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

/** The donut: one arc per genre, then a grey arc for the rest, with the biggest genre in the middle. */
@Composable
private fun GenreDonut(stats: CurioWatchStats) {
    val top = stats.genres.firstOrNull()
    val topName = top?.let { genreLabel(it.genre) }
    Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val strokePx = 24.dp.toPx()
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
                color = MaterialTheme.nuvio.colors.textPrimary,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            )
            if (topName != null) {
                Text(
                    text = topName,
                    color = MaterialTheme.nuvio.colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GenreLegend(stats: CurioWatchStats, modifier: Modifier) {
    val othersName = stringResource(Res.string.curio_stats_others)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        stats.genres.forEachIndexed { index, genre ->
            LegendRow(
                color = SliceColors[index % SliceColors.size],
                name = genreLabel(genre.genre),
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
        Spacer(Modifier.width(8.dp))
        Text(
            text = name,
            color = MaterialTheme.nuvio.colors.textPrimary,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$percent%",
            color = MaterialTheme.nuvio.colors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Films against series, as one bar with the two shares and their percentages under it. */
@Composable
private fun BalanceCard(stats: CurioWatchStats) {
    val moviePercent = percentOf(stats.movieShare)
    val seriesPercent = percentOf(stats.seriesShare)
    val moviesLabel = stringResource(Res.string.curio_stats_balance_movies)
    val seriesLabel = stringResource(Res.string.curio_stats_balance_series)
    StatCard(Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.curio_stats_balance_title),
            color = MaterialTheme.nuvio.colors.textPrimary,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.12f)),
        ) {
            if (stats.movieShare > 0f) {
                Box(Modifier.weight(stats.movieShare).fillMaxSize().background(MovieColor))
            }
            if (stats.seriesShare > 0f) {
                Box(Modifier.weight(stats.seriesShare).fillMaxSize().background(SeriesColor))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = "$moviesLabel $moviePercent%", color = MovieColor, style = MaterialTheme.typography.labelLarge)
            Text(text = "$seriesLabel $seriesPercent%", color = SeriesColor, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Level title + XP bar, drawn inside the profile hero footer on this page. */
@Composable
private fun XpStrip(stats: CurioWatchStats) {
    val titleIndex = curioLevelTitleIndex(stats.level)
    Column(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(
                Res.string.curio_stats_level_line,
                stats.level,
                stringResource(LevelTitleRes[titleIndex]),
            ),
            color = XpEnd,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        XpBar(fraction = stats.levelProgress)
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(
                Res.string.curio_stats_xp_progress,
                formatCount(stats.xp - stats.levelFloorXp),
                formatCount(stats.nextLevelXp - stats.levelFloorXp),
            ) + "  ·  " + stringResource(
                Res.string.curio_stats_xp_next,
                formatCount(stats.nextLevelXp - stats.xp),
                stats.level + 1,
            ),
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Every level and the title it unlocks. The reached ones are lit, the one held now is marked, the rest are dim. */
@Composable
private fun LevelLadder(level: Int, currentIndex: Int) {
    StatCard(Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.curio_stats_ladder_title),
            color = MaterialTheme.nuvio.colors.textPrimary,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(8.dp))
        CURIO_LEVEL_TITLE_STARTS.forEachIndexed { index, start ->
            val reached = level >= start
            val isCurrent = index == currentIndex
            val tint = when {
                isCurrent -> XpEnd
                reached -> MaterialTheme.nuvio.colors.textPrimary
                else -> MaterialTheme.nuvio.colors.textSecondary.copy(alpha = 0.5f)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.curio_stats_lv, start),
                    color = tint,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.width(64.dp),
                )
                Text(
                    text = stringResource(LevelTitleRes[index]),
                    color = tint,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = when {
                        isCurrent -> stringResource(Res.string.curio_stats_current)
                        reached -> ""
                        else -> stringResource(Res.string.curio_stats_locked)
                    },
                    color = tint,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/** A translucent card with a hairline edge, the shape every block on the page shares. */
@Composable
private fun StatCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .clip(CardShape)
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), CardShape)
            .padding(14.dp),
        content = { content() },
    )
}

@Composable
private fun watchTimeLabel(ms: Long): String {
    val totalMinutes = ms / 60_000L
    val days = totalMinutes / (60L * 24L)
    val hours = (totalMinutes / 60L) % 24L
    val minutes = totalMinutes % 60L
    return when {
        days > 0L -> stringResource(Res.string.curio_stats_duration_dh, days, hours)
        hours > 0L -> stringResource(Res.string.curio_stats_duration_hm, hours, minutes)
        else -> stringResource(Res.string.curio_stats_duration_m, minutes)
    }
}

/** Genre names as Curio shows them: each word capitalised. */
private fun genreLabel(genre: String): String =
    genre.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

private fun parseAvatarColor(hex: String?): Color {
    if (hex.isNullOrBlank()) return DefaultAvatarColor
    val clean = hex.removePrefix("#")
    val value = clean.toLongOrNull(16) ?: return DefaultAvatarColor
    return if (clean.length == 6) Color((0xFF000000 or value).toInt()) else DefaultAvatarColor
}

private fun percentOf(share: Float?): Int = ((share ?: 0f) * 100f).roundToInt()

private fun formatCount(value: Long): String {
    val text = value.coerceAtLeast(0L).toString()
    return text.reversed().chunked(3).joinToString(",").reversed()
}
