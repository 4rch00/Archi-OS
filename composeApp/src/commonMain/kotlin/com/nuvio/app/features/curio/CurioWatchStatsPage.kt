package com.nuvio.app.features.curio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioBottomNavigationOverlayPadding
import com.nuvio.app.core.ui.glass.NuvioBackdrop
import com.nuvio.app.core.ui.glass.nuvioBackdropSource
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.MetaPreview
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
import nuvio.composeapp.generated.resources.curio_stats_empty
import nuvio.composeapp.generated.resources.curio_stats_episodes_label
import nuvio.composeapp.generated.resources.curio_stats_films_hours
import nuvio.composeapp.generated.resources.curio_stats_genre_titles
import nuvio.composeapp.generated.resources.curio_stats_health_title
import nuvio.composeapp.generated.resources.curio_stats_hours_unit
import nuvio.composeapp.generated.resources.curio_stats_level_word
import nuvio.composeapp.generated.resources.curio_stats_loading
import nuvio.composeapp.generated.resources.curio_stats_page_title
import nuvio.composeapp.generated.resources.curio_stats_genres_known
import nuvio.composeapp.generated.resources.curio_stats_rated_liked
import nuvio.composeapp.generated.resources.curio_stats_rated_loved
import nuvio.composeapp.generated.resources.curio_stats_rated_not_for_me
import nuvio.composeapp.generated.resources.curio_stats_ratings_title
import nuvio.composeapp.generated.resources.curio_stats_roll_like
import nuvio.composeapp.generated.resources.curio_stats_taste_none
import nuvio.composeapp.generated.resources.curio_stats_taste_sub
import nuvio.composeapp.generated.resources.curio_stats_taste_title
import nuvio.composeapp.generated.resources.curio_stats_titles_count
import nuvio.composeapp.generated.resources.curio_stats_titles_watched_label
import nuvio.composeapp.generated.resources.curio_stats_watch_time
import nuvio.composeapp.generated.resources.curio_stats_xp_next
import nuvio.composeapp.generated.resources.curio_stats_xp_progress
import nuvio.composeapp.generated.resources.curio_trait_balanced
import nuvio.composeapp.generated.resources.curio_trait_binge_ready
import nuvio.composeapp.generated.resources.curio_trait_film_fan
import nuvio.composeapp.generated.resources.curio_trait_series_devotee
import nuvio.composeapp.generated.resources.curio_trait_wide_taste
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

/** The purple ramp the taste bars use, biggest genre lightest. */
private val GenreRamp = listOf(
    Color(0xFFCDBCFF),
    Color(0xFFB49CFF),
    Color(0xFF9A7CF6),
    Color(0xFF8466E8),
    Color(0xFF6F50D8),
    Color(0xFF5B3FD0),
    Color(0xFF4A31B0),
)
private val RingStart = Color(0xFFCDBCFF)
private val RingEnd = Color(0xFF7A5CF0)
private val InkDark = Color(0xFF111111)
private val Ink2 = Color.White.copy(alpha = 0.72f)
private val Ink3 = Color.White.copy(alpha = 0.5f)
private val CardShape = RoundedCornerShape(30.dp)

/**
 * The Watch stats page, as the mockup draws it: a slow aurora behind glass cards. Your level and what it has earned,
 * how long you have watched, films against series, your taste (tap a genre to roll one like it), and your ratings.
 */
@Composable
internal fun CurioWatchStatsPage(
    stats: CurioWatchStats?,
    loading: Boolean,
    profileName: String?,
    avatarColorHex: String?,
    loved: Int = 0,
    liked: Int = 0,
    notForMe: Int = 0,
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onRollGenre: ((String) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val backdrop = rememberNuvioBackdrop()
    val pageColor = MaterialTheme.nuvio.colors.background
    Box(Modifier.fillMaxSize()) {
        // The aurora: four soft orbs the glass picks up as the cards scroll over them.
        Box(
            Modifier
                .fillMaxSize()
                .nuvioBackdropSource(backdrop)
                .background(pageColor)
                .drawBehind {
                    fun orb(color: Color, x: Float, y: Float, radius: Float) {
                        val center = Offset(size.width * x, size.height * y)
                        drawCircle(
                            brush = Brush.radialGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent), center = center, radius = radius),
                            radius = radius,
                            center = center,
                        )
                    }
                    orb(Color(0xFF5B3FD0), -0.05f, 0.12f, size.width * 0.75f)
                    orb(Color(0xFF2E6FD0), 1.05f, 0.36f, size.width * 0.68f)
                    orb(Color(0xFF8B3FB8), -0.02f, 0.64f, size.width * 0.75f)
                    orb(Color(0xFF5B3FD0), 1.0f, 0.9f, size.width * 0.68f)
                },
        )
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 14.dp, end = 14.dp, bottom = LocalNuvioBottomNavigationOverlayPadding.current + 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CurioGlassCircle(
                    backdrop = backdrop,
                    onClick = onClose,
                    contentDescription = stringResource(Res.string.action_back),
                    size = 44.dp,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Text(
                    text = stringResource(Res.string.curio_stats_page_title),
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = curioButtonFontFamily()),
                    fontWeight = FontWeight.Bold,
                )
            }
            when {
                loading -> CenteredMessage(stringResource(Res.string.curio_stats_loading))
                stats == null || (stats.totalWatchedMs <= 0L && stats.titlesWatched == 0) ->
                    CenteredMessage(stringResource(Res.string.curio_stats_empty))
                else -> {
                    LevelCard(stats, backdrop)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        GlassCard(backdrop, Modifier.weight(1f)) {
                            CardLabel(stringResource(Res.string.curio_stats_watch_time))
                            BigNumber(value = hoursOf(stats.totalWatchedMs), unit = stringResource(Res.string.curio_stats_hours_unit))
                            SubLine(stringResource(Res.string.curio_stats_titles_count, stats.titlesWatched))
                        }
                        GlassCard(backdrop, Modifier.weight(1f)) {
                            CardLabel(stringResource(Res.string.curio_stats_episodes_label))
                            BigNumber(value = stats.episodesWatched.toString(), unit = null)
                            SubLine(stringResource(Res.string.curio_stats_films_hours, hoursOf(stats.movieWatchedMs)))
                        }
                    }
                    BalanceCard(stats, backdrop)
                    TasteCard(stats, backdrop, onRollGenre)
                    RatingsCard(loved, liked, notForMe, backdrop)
                    HealthCard(stats, backdrop)
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Ink2, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

/** A glass card with the page's big corner. */
@Composable
private fun GlassCard(backdrop: NuvioBackdrop, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .curioGlass(backdrop, CardShape, blur = 20.dp)
            .padding(18.dp),
        content = { content() },
    )
}

@Composable
private fun CardLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = Ink3,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.1.sp,
        modifier = Modifier.padding(bottom = 12.dp),
    )
}

@Composable
private fun BigNumber(value: String, unit: String?) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = value,
            color = Color.White,
            style = MaterialTheme.typography.headlineLarge.copy(fontFamily = curioButtonFontFamily()),
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
        if (unit != null) {
            Text(
                text = unit,
                color = Ink2,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 3.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun SubLine(text: String) {
    Text(text, color = Ink2, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp), maxLines = 2)
}

// ── Level ──────────────────────────────────────────────────────────────────────────────────────────────

/** The level ring, what the level is called, the XP, and every title the levels unlock. */
@Composable
private fun LevelCard(stats: CurioWatchStats, backdrop: NuvioBackdrop) {
    val titleIndex = curioLevelTitleIndex(stats.level)
    GlassCard(backdrop, Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            LevelRing(stats.level, stats.levelProgress, Modifier.size(128.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = stringResource(LevelTitleRes[titleIndex]),
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge.copy(fontFamily = curioButtonFontFamily()),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(
                        Res.string.curio_stats_xp_progress,
                        formatCount(stats.xp - stats.levelFloorXp),
                        formatCount(stats.nextLevelXp - stats.levelFloorXp),
                    ),
                    color = Ink2,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(
                        Res.string.curio_stats_xp_next,
                        formatCount(stats.nextLevelXp - stats.xp),
                        stats.level + 1,
                    ),
                    color = Ink2,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CURIO_LEVEL_TITLE_STARTS.forEachIndexed { index, _ ->
                val current = index == titleIndex
                val done = index < titleIndex
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (current) Color.White else Color.White.copy(alpha = 0.07f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = when {
                            done -> Icons.Rounded.Check
                            current -> Icons.Rounded.AutoAwesome
                            else -> Icons.Rounded.Lock
                        },
                        contentDescription = null,
                        tint = if (current) InkDark else if (done) Ink2 else Ink3,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(LevelTitleRes[index]),
                        color = if (current) InkDark else if (done) Ink2 else Ink3,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The ring that fills as the level does, with the level number inside. */
@Composable
private fun LevelRing(level: Int, progress: Float, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 11.dp.toPx()
            val inset = stroke / 2f
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = arc, style = Stroke(stroke))
            rotate(-90f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(RingStart, RingEnd, RingStart)),
                    startAngle = 0f,
                    sweepAngle = 360f * progress.coerceIn(0.01f, 1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arc,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(Res.string.curio_stats_level_word).uppercase(),
                color = Ink3,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.1.sp,
            )
            Text(
                text = level.toString(),
                color = Color.White,
                style = MaterialTheme.typography.displaySmall.copy(fontFamily = curioButtonFontFamily()),
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

// ── Films and series ───────────────────────────────────────────────────────────────────────────────────

@Composable
private fun BalanceCard(stats: CurioWatchStats, backdrop: NuvioBackdrop) {
    val moviePercent = percentOf(stats.movieShare)
    val seriesPercent = percentOf(stats.seriesShare)
    GlassCard(backdrop, Modifier.fillMaxWidth()) {
        CardLabel(stringResource(Res.string.curio_stats_balance_title))
        Row(Modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (stats.movieShare > 0f) {
                Box(
                    Modifier
                        .weight(stats.movieShare)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFFCDBCFF), Color(0xFF9A7CF6)))),
                )
            }
            if (stats.seriesShare > 0f) {
                Box(
                    Modifier
                        .weight(stats.seriesShare)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF6F50D8), Color(0xFF4A31B0)))),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "$moviePercent% ${stringResource(Res.string.curio_stats_balance_movies).lowercase()} · ${hoursOf(stats.movieWatchedMs)} h",
                color = Ink2,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                "$seriesPercent% ${stringResource(Res.string.curio_stats_balance_series).lowercase()} · ${hoursOf(stats.seriesWatchedMs)} h",
                color = Ink2,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

// ── Taste ──────────────────────────────────────────────────────────────────────────────────────────────

/** The genres watched most, as bars. Tapping one opens it, with what it adds up to and a way to roll one like it. */
@Composable
private fun TasteCard(stats: CurioWatchStats, backdrop: NuvioBackdrop, onRollGenre: ((String) -> Unit)?) {
    var selected by remember { mutableStateOf(0) }
    val traits = curioTraitsOf(stats)
    GlassCard(backdrop, Modifier.fillMaxWidth()) {
        CardLabel(stringResource(Res.string.curio_stats_taste_title))
        if (stats.genres.isEmpty()) {
            Text(stringResource(Res.string.curio_stats_taste_none), color = Ink2, style = MaterialTheme.typography.bodyMedium)
            return@GlassCard
        }
        Text(
            stringResource(Res.string.curio_stats_taste_sub, stats.titlesWithGenres),
            color = Ink2,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        val top = stats.genres.first().share.coerceAtLeast(0.001f)
        stats.genres.forEachIndexed { index, genre ->
            val on = index == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable(role = Role.Button) { selected = index }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = genreLabel(genre.genre),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(84.dp),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.1f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((genre.share / top).coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .background(GenreRamp[index % GenreRamp.size]),
                    )
                }
                Text(
                    text = "${percentOf(genre.share)}%",
                    color = Ink2,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(38.dp),
                )
            }
        }
        val chosen = stats.genres.getOrNull(selected) ?: stats.genres.first()
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(0.75.dp).background(Color.White.copy(alpha = 0.12f)))
        Spacer(Modifier.height(14.dp))
        Text(
            text = "${genreLabel(chosen.genre)} · " + stringResource(Res.string.curio_stats_genre_titles, chosen.titles),
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (traits.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                traits.forEach { trait -> TraitChip(trait) }
            }
        }
        if (onRollGenre != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .curioPress(Role.Button) { onRollGenre(chosen.genre) }
                    .curioGlass(backdrop, CircleShape, tint = Color.White.copy(alpha = 0.18f), blur = 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Casino, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(Res.string.curio_stats_roll_like, genreLabel(chosen.genre)),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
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
    Text(
        text = label,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.1f))
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}

// ── Ratings and health ─────────────────────────────────────────────────────────────────────────────────

@Composable
private fun RatingsCard(loved: Int, liked: Int, notForMe: Int, backdrop: NuvioBackdrop) {
    GlassCard(backdrop, Modifier.fillMaxWidth()) {
        CardLabel(stringResource(Res.string.curio_stats_ratings_title))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RatingTile(CurioReaction.Loved, loved, stringResource(Res.string.curio_stats_rated_loved), Modifier.weight(1f))
            RatingTile(CurioReaction.Liked, liked, stringResource(Res.string.curio_stats_rated_liked), Modifier.weight(1f))
            RatingTile(CurioReaction.Hidden, notForMe, stringResource(Res.string.curio_stats_rated_not_for_me), Modifier.weight(1f))
        }
    }
}

@Composable
private fun RatingTile(reaction: CurioReaction, count: Int, label: String, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CurioRatingIcon(reaction, tint = Color.White)
        Text(
            text = count.toString(),
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall.copy(fontFamily = curioButtonFontFamily()),
            fontWeight = FontWeight.ExtraBold,
        )
        Text(text = label, color = Ink2, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** How much of what you have watched Curio can read the genres of, which is what its picks are built from. */
@Composable
private fun HealthCard(stats: CurioWatchStats, backdrop: NuvioBackdrop) {
    GlassCard(backdrop, Modifier.fillMaxWidth()) {
        CardLabel(stringResource(Res.string.curio_stats_health_title))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Res.string.curio_stats_titles_watched_label), color = Ink2, style = MaterialTheme.typography.bodyMedium)
            Text(stats.titlesWatched.toString(), color = Color.White, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(0.75.dp).background(Color.White.copy(alpha = 0.1f)))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Res.string.curio_stats_genres_known), color = Ink2, style = MaterialTheme.typography.bodyMedium)
            Text(stats.titlesWithGenres.toString(), color = Color.White, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
    }
}

// ── Pieces ─────────────────────────────────────────────────────────────────────────────────────────────

/** Hours, as the card shows them: one decimal under ten, whole above. */
private fun hoursOf(ms: Long): String {
    val hours = ms.coerceAtLeast(0L) / 3_600_000.0
    return if (hours >= 10.0) hours.roundToInt().toString() else ((hours * 10).roundToInt() / 10.0).toString()
}

/** Genre names as Curio shows them: each word capitalised. */
private fun genreLabel(genre: String): String =
    genre.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

private fun percentOf(share: Float?): Int = ((share ?: 0f) * 100f).roundToInt()

private fun formatCount(value: Long): String {
    val text = value.coerceAtLeast(0L).toString()
    return text.reversed().chunked(3).joinToString(",").reversed()
}
