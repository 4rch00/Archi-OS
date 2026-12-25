package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.CURIO_LEVEL_TITLE_STARTS
import com.nuvio.tv.core.curio.CurioGenreShare
import com.nuvio.tv.core.curio.CurioTrait
import com.nuvio.tv.core.curio.CurioWatchStats
import com.nuvio.tv.core.curio.curioLevelTitleIndex
import com.nuvio.tv.core.curio.curioTraitsOf
import com.nuvio.tv.ui.theme.InterFamily
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlin.math.roundToInt

/** The name of each title in [CURIO_LEVEL_TITLE_STARTS], in the same order. */
internal val LevelTitleRes = listOf(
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

/** The violet the cards in the taste section use. */
internal val CurioViolet = Color(0xFF9C6BFF)

/** Taste DNA slices, biggest genre first: one violet that fades with rank, so the order is the picture. */
private val SliceColors = listOf(
    Color(0xFF9C6BFF),
    Color(0xFF8E62E8),
    Color(0xFF8059D0),
    Color(0xFF7250B8),
    Color(0xFF6447A0),
    Color(0xFF563E88),
    Color(0xFF483570),
)
private val OthersColor = Color.White.copy(alpha = 0.2f)
private val DefaultAvatarColor = Color(0xFF1E88E5)
private val CardShape = RoundedCornerShape(14.dp)
private val PanelBackground = Color.White.copy(alpha = 0.06f)

/** The first screen is 438 dp tall in the design: the level and totals on the left, the ladder and Taste DNA on the right. */
private val FIRST_SCREEN_HEIGHT = 438.dp

/**
 * The Watch stats page, opened from the Curio header.
 *
 * Left is the viewer: level, traits, XP, watch time, titles, films against series and ratings. Right is what the
 * level unlocks, and the Taste DNA, a ranked strip and list of genres with a panel for the genre under focus. The
 * span switch in the header changes the totals, balance and Taste DNA; the level and XP always count everything.
 * One Down below the first screen are what Curio has learned and how its picks have done.
 */
@Composable
fun WatchStatsScreen(
    onClose: () -> Unit,
    standalone: Boolean = false,
    viewModel: WatchStatsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val taste by viewModel.taste.collectAsStateWithLifecycle()
    val health by viewModel.health.collectAsStateWithLifecycle()
    val ratings by viewModel.ratingCounts.collectAsStateWithLifecycle()
    val stats = state.stats
    val backFocus = remember { FocusRequester() }

    // The card of titles behind Loved, Liked or Not for me, open over the page. Closing puts focus back on its tile.
    var rated by remember { androidx.compose.runtime.mutableStateOf<RatedKind?>(null) }
    var lastRated by remember { androidx.compose.runtime.mutableStateOf<RatedKind?>(null) }
    val tileFocus = remember { RatedKind.entries.associateWith { FocusRequester() } }
    fun closeRated() {
        rated = null
    }
    androidx.activity.compose.BackHandler(enabled = rated != null) { closeRated() }
    LaunchedEffect(rated) {
        val open = rated
        if (open != null) {
            lastRated = open
        } else {
            lastRated?.let { kind ->
                withFrameNanos { }
                runCatching { tileFocus.getValue(kind).requestFocus() }
            }
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { backFocus.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        CurioBackdrop()
        Column(Modifier.fillMaxSize().padding(horizontal = StudioMargin).padding(top = 27.dp)) {
            // The header: back, the title, the span switch in the middle and the profile at the right.
            Box(Modifier.fillMaxWidth().height(34.dp)) {
                Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                    StudioButton(
                        label = stringResource(if (standalone) R.string.action_back else R.string.curio_stats_back),
                        onClick = onClose,
                        tone = StudioTone.Soft,
                        height = 34.dp,
                        horizontalPadding = 15.dp,
                        fontSize = 13.sp,
                        icon = Icons.Filled.ChevronLeft,
                        iconSize = 15.dp,
                        focusRequester = backFocus,
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = stringResource(R.string.curio_stats_page_title),
                        color = StudioInk, fontFamily = InterFamily, fontSize = 23.sp,
                        fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.015).em,
                    )
                }
                if (stats != null && !state.loading) {
                    RangeSwitch(state.range, viewModel::setRange, Modifier.align(Alignment.Center))
                }
                state.profile?.let { profile ->
                    Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                        ProfileAvatar(profile.name, profile.avatarColorHex, profile.avatarImageUrl, size = 26.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(profile.name, color = StudioInk2, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            if (stats == null || state.loading) {
                CenteredMessage(stringResource(R.string.curio_stats_loading))
            } else if (stats.titlesWatched == 0 && stats.totalWatchedMs == 0L) {
                CenteredMessage(stringResource(R.string.curio_stats_empty))
            } else {
                // Level and XP count everything; the rest follows the span chosen in the header.
                val shown = state.shown ?: stats
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(Modifier.fillMaxWidth().height(FIRST_SCREEN_HEIGHT), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        MePanel(stats, shown, state.profile, ratings, state.range, tileFocus, { rated = it }, Modifier.width(300.dp).fillMaxHeight(), showRatings = !standalone, standalone = standalone)
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            LadderPanel(stats, Modifier.fillMaxWidth().height(107.dp), standalone = standalone)
                            DnaPanel(
                                shown,
                                onRollLike = if (standalone) null else ({ genre -> CurioDicePreset.set(genre); onClose() }),
                                modifier = Modifier.fillMaxWidth().weight(1f)
                            )
                        }
                    }
                    if (!standalone) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            YourTasteCard(taste, Modifier.weight(0.6f))
                            HealthCard(health, Modifier.weight(0.4f))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
        rated?.let { kind ->
            val total = when (kind) {
                RatedKind.Loved -> ratings.first
                RatedKind.Liked -> ratings.second
                RatedKind.NotForMe -> ratings.third
            }
            // Read when the card opens: what is rated does not change while it is up.
            val titles = remember(kind) { viewModel.ratedTitles(kind) }
            RatedTitlesCard(kind = kind, total = total, titles = titles, onClose = ::closeRated)
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = StudioInk2, fontFamily = InterFamily, fontSize = 16.sp)
    }
}

// ── The viewer ─────────────────────────────────────────────────────────────────────────────────────────

/** The profile's ring and name, level, traits and XP, then the totals, the films and series balance, and the rating counts. */
@Composable
private fun MePanel(
    stats: CurioWatchStats,
    shown: CurioWatchStats,
    profile: WatchStatsProfile?,
    ratings: Triple<Int, Int, Int>,
    range: WatchStatsRange,
    tileFocus: Map<RatedKind, FocusRequester>,
    onOpenRated: (RatedKind) -> Unit,
    modifier: Modifier,
    showRatings: Boolean = true,
    standalone: Boolean = false,
) {
    val name = profile?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.curio_stats_profile_fallback)
    val titleIndex = curioLevelTitleIndex(stats.level)
    val traits = curioTraitsOf(stats)
    Column(modifier.clip(CardShape).background(PanelBackground).border(0.75.dp, Color.White.copy(alpha = 0.1f), CardShape).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    val inset = 2.dp.toPx()
                    val arc = Size(size.width - inset * 2, size.height - inset * 2)
                    drawArc(Color.White.copy(alpha = 0.14f), 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = arc, style = stroke)
                    drawArc(StudioAccent, -90f, 360f * stats.levelProgress.coerceAtLeast(0.02f), useCenter = false, topLeft = Offset(inset, inset), size = arc, style = stroke)
                }
                ProfileAvatar(name, profile?.avatarColorHex, profile?.avatarImageUrl, size = 56.dp)
            }
            Spacer(Modifier.width(13.dp))
            Column {
                Text(name, color = StudioInk, fontFamily = InterFamily, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = stringResource(R.string.curio_stats_level_line, stats.level, stringResource(levelTitleRes(titleIndex, standalone))),
                    color = StudioAccent, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
        }
        if (traits.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { traits.forEach { TraitChip(it) } }
        }
        Spacer(Modifier.height(11.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(stats.levelProgress.coerceIn(0f, 1f)).clip(CircleShape).background(StudioAccent))
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = stringResource(R.string.curio_stats_xp_progress, formatCount(stats.xp - stats.levelFloorXp), formatCount(stats.nextLevelXp - stats.levelFloorXp)) +
                " · " + stringResource(R.string.curio_stats_xp_next, formatCount(stats.nextLevelXp - stats.xp), stats.level + 1),
            color = StudioInk2, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Rule()
        Text(watchTimeLabel(shown.totalWatchedMs), color = StudioInk, fontFamily = InterFamily, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.025).em, maxLines = 1)
        Text(
            text = stringResource(R.string.curio_stats_watch_time) + if (range == WatchStatsRange.All) "" else " · " + stringResource(spanName(range)).lowercase(),
            color = StudioInk3, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(shown.titlesWatched.toString(), color = StudioInk, fontFamily = InterFamily, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                Text(stringResource(R.string.curio_stats_titles), color = StudioInk3, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f)) {
                Text(shown.episodesWatched.toString(), color = StudioInk, fontFamily = InterFamily, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                Text(stringResource(R.string.curio_stats_episodes), color = StudioInk3, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Rule()
        Text(stringResource(R.string.curio_stats_balance_films_title), color = StudioInk3, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)), horizontalArrangement = Arrangement.spacedBy(1.5.dp)) {
            if (shown.movieShare > 0f) Box(Modifier.weight(shown.movieShare).fillMaxHeight().background(StudioAccent))
            if (shown.seriesShare > 0f) Box(Modifier.weight(shown.seriesShare).fillMaxHeight().background(StudioAccent.copy(alpha = 0.5f)))
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(watchTimeLabel(shown.movieWatchedMs), color = StudioInk, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.curio_stats_balance_films) + " · " + percentOf(shown.movieShare) + "%", color = StudioInk3, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(watchTimeLabel(shown.seriesWatchedMs), color = StudioInk, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.curio_stats_balance_series) + " · " + percentOf(shown.seriesShare) + "%", color = StudioInk3, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.weight(1f))
        if (showRatings) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RatingTile(ratings.first, stringResource(R.string.curio_stats_rated_loved), Modifier.weight(1f), tileFocus.getValue(RatedKind.Loved), { onOpenRated(RatedKind.Loved) }) { ink -> DoubleThumbUpIcon(tint = ink, size = 11.dp) }
                RatingTile(ratings.second, stringResource(R.string.curio_stats_rated_liked), Modifier.weight(1f), tileFocus.getValue(RatedKind.Liked), { onOpenRated(RatedKind.Liked) }) { ink -> Icon(Icons.Filled.ThumbUp, null, tint = ink, modifier = Modifier.size(15.dp)) }
                RatingTile(ratings.third, stringResource(R.string.curio_stats_rated_not), Modifier.weight(1f), tileFocus.getValue(RatedKind.NotForMe), { onOpenRated(RatedKind.NotForMe) }) { ink -> Icon(Icons.Filled.ThumbDown, null, tint = ink, modifier = Modifier.size(15.dp)) }
            }
        }
    }
}

private fun levelTitleRes(index: Int, standalone: Boolean): Int =
    if (standalone && index == 7) R.string.profile_level_title_8 else LevelTitleRes[index.coerceIn(LevelTitleRes.indices)]

@Composable
private fun Rule() {
    Spacer(Modifier.height(9.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
    Spacer(Modifier.height(9.dp))
}

private fun spanName(range: WatchStatsRange): Int = when (range) {
    WatchStatsRange.Week -> R.string.curio_stats_range_week
    WatchStatsRange.Month -> R.string.curio_stats_range_month
    WatchStatsRange.All -> R.string.curio_stats_range_all
}

@Composable
private fun RatingTile(
    count: Int,
    label: String,
    modifier: Modifier,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    // A button: focus fills it white like the other Studio pills, and OK opens the titles behind the number.
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val ink = if (focused) StudioBase else StudioInk
    val sub = if (focused) StudioBase.copy(alpha = 0.7f) else StudioInk3
    // The icon sits beside the count, so the name underneath has the whole tile to itself ("Not for me" was cut short).
    Column(
        modifier
            .graphicsLayer { val s = if (focused) 1.05f else 1f; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(9.dp))
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.06f))
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon(if (focused) StudioBase else StudioInk2)
            Spacer(Modifier.width(6.dp))
            Text(count.toString(), color = ink, fontFamily = InterFamily, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
        Text(label, color = sub, fontFamily = InterFamily, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The profile's picture in a circle; the first letter of the name when there is no picture. */
@Composable
private fun ProfileAvatar(name: String, colorHex: String?, imageUrl: String?, size: Dp = 80.dp) {
    val accent = remember(colorHex) { parseAvatarColor(colorHex) }
    Box(
        Modifier.size(size).clip(CircleShape).background(accent.copy(alpha = 0.4f)),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(model = imageUrl, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(name.take(1).uppercase(), color = Color.White, fontFamily = InterFamily, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.ExtraBold)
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
        },
    )
    Box(
        Modifier
            .clip(CircleShape)
            .background(StudioAccent.copy(alpha = 0.2f))
            .border(0.75.dp, StudioAccent.copy(alpha = 0.55f), CircleShape)
            .padding(horizontal = 7.dp, vertical = 3.5.dp),
    ) {
        Text(label, color = StudioInk, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ── The ladder ─────────────────────────────────────────────────────────────────────────────────────────

/**
 * Every level title as a node on one line: the ones reached are lit, the one held now is a big white node, and the rest
 * are dim. Moving over a node says what it unlocks and how far away it is.
 */
@Composable
private fun LadderPanel(stats: CurioWatchStats, modifier: Modifier, standalone: Boolean = false) {
    val current = curioLevelTitleIndex(stats.level)
    var selected by remember { mutableIntStateOf(current) }
    val last = CURIO_LEVEL_TITLE_STARTS.lastIndex
    Column(modifier.clip(CardShape).background(PanelBackground).border(0.75.dp, Color.White.copy(alpha = 0.1f), CardShape).padding(horizontal = 18.dp, vertical = 12.dp)) {
        val title = stringResource(levelTitleRes(selected, standalone))
        val startLevel = CURIO_LEVEL_TITLE_STARTS[selected]
        // Worked out here, in a composable, because the annotated text below is built in a plain lambda.
        val caption = when {
            selected == current -> stringResource(R.string.curio_stats_held_now, startLevel)
            selected < current -> stringResource(R.string.curio_stats_unlocked_at, startLevel)
            else -> stringResource(R.string.curio_stats_xp_to_go, startLevel, formatCount(com.nuvio.tv.core.curio.curioXpToReach(startLevel) - stats.xp))
        }
        // As in the design: the heading on the left, what the focused level unlocks on the right, on one line.
        Row(verticalAlignment = Alignment.Bottom) {
            Text(stringResource(R.string.curio_stats_ladder_title), color = StudioInk, fontFamily = InterFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = StudioInk, fontWeight = FontWeight.Bold)) { append(title) }
                    append(" · ")
                    append(caption)
                },
                color = StudioInk2, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 9.dp).height(46.dp)) {
            val width = maxWidth
            fun position(index: Int): Dp = width * (index.toFloat() / last)
            // The line and how far along it the viewer is.
            Box(Modifier.align(Alignment.TopStart).offset(y = 13.dp).fillMaxWidth().height(2.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)))
            Box(Modifier.align(Alignment.TopStart).offset(y = 13.dp).width(position(current)).height(2.dp).clip(CircleShape).background(StudioAccent))
            CURIO_LEVEL_TITLE_STARTS.forEachIndexed { index, start ->
                val now = index == current
                val reached = index <= current
                LadderNode(
                    now = now, reached = reached,
                    onFocused = { selected = index },
                    modifier = Modifier.offset(x = position(index) - 15.dp),
                )
                Text(
                    text = stringResource(R.string.curio_stats_lv, if (now) stats.level else start),
                    color = if (now) StudioInk else if (reached) StudioInk2 else StudioInk3,
                    fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.offset(x = position(index) - 20.dp, y = 33.dp).width(40.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

/** One level on the ladder. Focus makes it a little bigger, with a white ring and a dark gap. */
@Composable
private fun LadderNode(now: Boolean, reached: Boolean, onFocused: () -> Unit, modifier: Modifier) {
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(
        modifier
            .size(30.dp)
            .graphicsLayer { val s = if (focused) 1.18f else 1f; scaleX = s; scaleY = s }
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        val dot = if (now) 20.dp else 12.dp
        Box(
            Modifier
                .size(dot)
                .then(if (focused) Modifier.border(2.dp, Color.White, CircleShape).padding(2.dp) else Modifier)
                .clip(CircleShape)
                .background(if (now) Color.White else if (reached) StudioAccent else Color(0xFF2D2D2D))
                .then(if (!reached && !focused) Modifier.border(1.5.dp, Color.White.copy(alpha = 0.28f), CircleShape) else Modifier)
                .then(if (now) Modifier.border(3.dp, StudioAccent, CircleShape) else Modifier),
        )
    }
}

// ── Taste DNA ──────────────────────────────────────────────────────────────────────────────────────────

/**
 * The genres as one strip and a ranked list, with a panel beside the list for the genre under focus: how much of the
 * viewing it is, a few of the titles in it, and a button that rolls one more like it.
 */
@Composable
private fun DnaPanel(stats: CurioWatchStats, onRollLike: ((String) -> Unit)?, modifier: Modifier) {
    var selected by remember { mutableIntStateOf(0) }
    var listFocused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val genres = stats.genres
    Column(modifier.clip(CardShape).background(PanelBackground).border(0.75.dp, Color.White.copy(alpha = 0.1f), CardShape).padding(horizontal = 18.dp, vertical = 13.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(stringResource(R.string.curio_stats_taste_title), color = StudioInk, fontFamily = InterFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                text = if (genres.isEmpty()) stringResource(R.string.curio_stats_taste_none) else stringResource(R.string.curio_stats_taste_sub, stats.titlesWithGenres),
                color = StudioInk3, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (genres.isEmpty()) return@Column
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(23.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            genres.forEachIndexed { index, genre ->
                Box(
                    Modifier.weight(genre.share).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                        .alpha(if (listFocused && index != selected) 0.34f else 1f)
                        .background(SliceColors[index.coerceAtMost(SliceColors.lastIndex)]),
                )
            }
            if (stats.othersShare > 0f) {
                Box(Modifier.weight(stats.othersShare).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(OthersColor).alpha(if (listFocused) 0.34f else 1f))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(17.dp)) {
            Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                val top = genres.first().share
                genres.forEachIndexed { index, genre ->
                    GenreRow(
                        genre = genre, color = SliceColors[index.coerceAtMost(SliceColors.lastIndex)], relative = genre.share / top,
                        onFocused = { selected = index; listFocused = true },
                        onBlurred = { listFocused = false },
                    )
                }
                if (stats.othersShare > 0f) {
                    Row(Modifier.fillMaxWidth().height(25.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.5.dp)).background(OthersColor))
                        Spacer(Modifier.width(7.dp))
                        Text(stringResource(R.string.curio_stats_others), color = StudioInk3, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text("${percentOf(stats.othersShare)}%", color = StudioInk3, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            GenreDrill(genres.getOrNull(selected.coerceIn(0, genres.lastIndex)), onRollLike, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/** One genre in the list: its colour, name, a small bar relative to the biggest genre, and its share. White under focus. */
@Composable
private fun GenreRow(genre: CurioGenreShare, color: Color, relative: Float, onFocused: () -> Unit, onBlurred: () -> Unit) {
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val ink = if (focused) StudioBase else StudioInk
    Row(
        Modifier
            .fillMaxWidth()
            .height(25.dp)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() else onBlurred() }
            .focusable()
            .graphicsLayer { val s = if (focused) 1.01f else 1f; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(7.dp))
            .background(if (focused) Color.White else Color.Transparent)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.5.dp)).background(color))
        Spacer(Modifier.width(7.dp))
        Text(localizedGenreLabel(genre.genre), color = ink, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
        Box(Modifier.width(75.dp).height(5.dp).clip(CircleShape).background(if (focused) StudioBase.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.12f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(relative.coerceIn(0f, 1f)).background(if (focused) StudioBase else StudioAccent))
        }
        Text("${percentOf(genre.share)}%", color = ink, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(43.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

/** The panel for the genre under focus: its share, a few of its titles, and Roll one like this. */
@Composable
private fun GenreDrill(genre: CurioGenreShare?, onRollLike: ((String) -> Unit)?, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(11.dp)).background(Color.White.copy(alpha = 0.05f)).border(0.75.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(11.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (genre == null) return@Column
        Text(localizedGenreLabel(genre.genre), color = StudioInk, fontFamily = InterFamily, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em, maxLines = 1)
        Text(
            text = androidx.compose.ui.res.pluralStringResource(R.plurals.curio_stats_genre_sub, genre.titles, percentOf(genre.share), genre.titles),
            color = StudioInk3, fontFamily = InterFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        )
        if (genre.examples.isNotEmpty()) {
            Spacer(Modifier.height(7.dp))
            Text(stringResource(R.string.curio_stats_watched_in_taste), color = StudioInk3, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(5.dp))
            // The watched titles in a row that scrolls left and right. Each poster takes focus, which scrolls the row, and
            // the line under it names the one in focus.
            var focusedName by remember(genre.genre) { androidx.compose.runtime.mutableStateOf<String?>(null) }
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.fillMaxWidth().height(86.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
                contentPadding = PaddingValues(horizontal = 3.dp),
            ) {
                items(genre.examples.size) { index ->
                    val title = genre.examples[index]
                    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
                    Box(
                        Modifier
                            .size(52.dp, 78.dp)
                            .graphicsLayer { val s = if (focused) 1.08f else 1f; scaleX = s; scaleY = s }
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .then(if (focused) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) focusedName = title.name else if (focusedName == title.name) focusedName = null
                            }
                            .focusable(),
                    ) {
                        if (title.poster != null) {
                            AsyncImage(model = title.poster, contentDescription = title.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            // No poster for this one: its first letters stand in (the name shows underneath when it is in focus).
                            PosterFallback(title.name, 15.sp, Modifier.fillMaxSize())
                        }
                    }
                }
                val more = genre.titles - genre.examples.size
                if (more > 0) {
                    item {
                        Box(Modifier.size(52.dp, 78.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.07f)), contentAlignment = Alignment.Center) {
                            Text("+$more", color = StudioInk2, fontFamily = InterFamily, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = focusedName ?: genre.examples.take(3).joinToString(", ") { it.name },
                color = StudioInk2, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.weight(1f))
        if (onRollLike != null) {
            StudioButton(
                label = stringResource(R.string.curio_stats_roll_like),
                onClick = { onRollLike(genre.genre) },
                // Soft, not the white Primary: focus turns a button solid white, so a white one showed no focus at all.
                tone = StudioTone.Soft,
                height = 30.dp,
                horizontalPadding = 13.dp,
                fontSize = 12.sp,
                icon = Icons.Filled.Casino,
                iconSize = 14.dp,
            )
        }
    }
}

// ── Pieces ─────────────────────────────────────────────────────────────────────────────────────────────

/** The span the page covers: a rounded group of three, the chosen one lit. Level and XP do not change with it. */
@Composable
private fun RangeSwitch(selected: WatchStatsRange, onSelect: (WatchStatsRange) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        WatchStatsRange.entries.forEach { span ->
            StudioButton(
                label = stringResource(spanName(span)),
                onClick = { onSelect(span) },
                tone = if (span == selected) StudioTone.Current else StudioTone.Plain,
                height = 28.dp,
                horizontalPadding = 13.dp,
                fontSize = 12.5.sp,
            )
        }
    }
}

/** A translucent card with a hairline edge, the shape every block on the page shares. */
@Composable
internal fun StatCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(CardShape)
            .background(PanelBackground)
            .border(0.75.dp, Color.White.copy(alpha = 0.1f), CardShape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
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

private fun parseAvatarColor(hex: String?): Color {
    if (hex.isNullOrBlank()) return DefaultAvatarColor
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(DefaultAvatarColor)
}

private fun percentOf(share: Float?): Int = ((share ?: 0f) * 100f).roundToInt()

private fun formatCount(value: Long): String = String.format("%,d", value.coerceAtLeast(0L))
