package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.Reminder
import com.nuvio.app.livetv.reminders.LiveTvReminders
import com.nuvio.app.livetv.sports.ChannelMatch
import com.nuvio.app.livetv.sports.GameExtras
import com.nuvio.app.livetv.sports.GameState
import com.nuvio.app.livetv.sports.League
import com.nuvio.app.livetv.sports.LeagueKind
import com.nuvio.app.livetv.sports.Performer
import com.nuvio.app.livetv.sports.ScoringPlay
import com.nuvio.app.livetv.sports.Side
import com.nuvio.app.livetv.sports.Sport
import com.nuvio.app.livetv.sports.SportsCatalog
import com.nuvio.app.livetv.sports.SportsEvent
import com.nuvio.app.livetv.sports.SportsFollows
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.app.livetv.sports.SportsSettings
import com.nuvio.app.livetv.sports.Standing
import com.nuvio.app.livetv.sports.StatLine
import com.nuvio.app.livetv.sports.TableRow
import com.nuvio.app.livetv.sports.TeamInfo
import com.nuvio.app.livetv.sports.allowsOnMyChannels
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The Sports tab of the iOS Live TV screen: today's games (and the days around it) from the
 * shared [SportsRepository], grouped by league, with scores, live status and the best of your
 * channels showing each game. Tapping Play starts that channel in the screen's player; tapping a
 * game opens its page (scoreboard, your channels, scoring plays, stats and leaders). "My Teams"
 * shows what you follow, and "Follow" is where teams and whole leagues are followed/unfollowed
 * (saved by the repository's prefs, and used by its background reminders and score alerts).
 */
@Composable
internal fun IosLiveTvSportsTab(
    repo: SportsRepository,
    hasChannels: Boolean,
    use24Hour: Boolean,
    bottomPadding: Dp,
    onPlayChannel: (LiveChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Keeps scores and channel matching fresh while the Sports tab is open (like Android's SportsPage).
    DisposableEffect(repo) {
        repo.setViewing(true)
        onDispose { repo.setViewing(false) }
    }

    val events by repo.events.collectAsState()
    val known by repo.known.collectAsState()
    val matches by repo.matches.collectAsState()
    val loading by repo.loading.collectAsState()
    val matching by repo.matching.collectAsState()
    val problem by repo.problem.collectAsState()
    val updatedAt by repo.updatedAt.collectAsState()
    val sportsSettings by repo.settings.collectAsState()
    val follows by repo.follows.collectAsState()

    var mode by remember { mutableStateOf(IosSportsMode.Games) }
    var day by remember { mutableStateOf(0) }
    var selectedEventId by remember { mutableStateOf<String?>(null) }
    var followLeagueId by remember { mutableStateOf<String?>(null) }

    // The open game is re-read from the flows so its score and status stay live while it's open.
    val openedEvent = selectedEventId?.let { id ->
        known.firstOrNull { it.id == id } ?: events.firstOrNull { it.id == id }
    }
    if (openedEvent != null) {
        IosSportsGameDetail(
            repo = repo,
            event = openedEvent,
            matches = matches[openedEvent.id].orEmpty(),
            follows = follows,
            sportsSettings = sportsSettings,
            use24Hour = use24Hour,
            bottomPadding = bottomPadding,
            onBack = { selectedEventId = null },
            onPlayChannel = onPlayChannel,
            modifier = modifier,
        )
        return
    }

    val followLeague = followLeagueId?.let { SportsCatalog.league(it) }
    if (followLeague != null) {
        IosSportsFollowLeagueView(
            repo = repo,
            league = followLeague,
            follows = follows,
            bottomPadding = bottomPadding,
            onBack = { followLeagueId = null },
            modifier = modifier,
        )
        return
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IosSportsMode.entries.forEach { item ->
                LtvGroupChip(
                    label = item.label,
                    selected = mode == item,
                    onClick = { if (mode != item) mode = item },
                )
            }
        }
        when (mode) {
            IosSportsMode.Games -> IosSportsGamesList(
                repo = repo,
                events = events,
                matches = matches,
                loading = loading,
                matching = matching,
                problem = problem,
                updatedAt = updatedAt,
                sportsSettings = sportsSettings,
                follows = follows,
                day = day,
                onDayChange = { day = it },
                use24Hour = use24Hour,
                hasChannels = hasChannels,
                bottomPadding = bottomPadding,
                onRefresh = { repo.refreshNow() },
                onToggleLeague = { leagueId -> repo.toggleLeague(leagueId) },
                onOpenEvent = { selectedEventId = it.id },
                onPlayChannel = onPlayChannel,
            )

            IosSportsMode.MyTeams -> IosSportsMyTeamsList(
                known = known,
                matches = matches,
                follows = follows,
                sportsSettings = sportsSettings,
                use24Hour = use24Hour,
                bottomPadding = bottomPadding,
                onFollowTeams = { mode = IosSportsMode.Follow },
                onOpenEvent = { selectedEventId = it.id },
                onPlayChannel = onPlayChannel,
            )

            IosSportsMode.Follow -> IosSportsFollowView(
                repo = repo,
                known = known,
                follows = follows,
                sportsSettings = sportsSettings,
                bottomPadding = bottomPadding,
                onOpenLeague = { followLeagueId = it.id },
                onToggleLeague = { leagueId -> repo.toggleLeague(leagueId) },
                onToggleTeam = { team -> repo.toggleTeam(team) },
                onUnfollowTeam = { key ->
                    repo.updateFollows { f -> f.copy(teams = f.teams.filterNot { it.key == key }) }
                },
                onUnfollowLeague = { id ->
                    repo.updateFollows { f ->
                        f.copy(leagues = f.leagues - id, pins = f.pins - id)
                    }
                },
                onRemoveWord = { word -> repo.removeWord(word) },
            )
        }
    }
}

private enum class IosSportsMode(val label: String) {
    Games("Games"),
    MyTeams("My Teams"),
    Follow("Follow"),
}

private const val SPORTS_MIN_DAY = -1
private const val SPORTS_MAX_DAY = 6
private const val SPORTS_HOUR_MS = 3_600_000L
private const val SPORTS_DAY_MS = 24 * SPORTS_HOUR_MS

// ---- Games -------------------------------------------------------------------

@Composable
private fun IosSportsGamesList(
    repo: SportsRepository,
    events: List<SportsEvent>,
    matches: Map<String, List<ChannelMatch>>,
    loading: Boolean,
    matching: Boolean,
    problem: String?,
    updatedAt: Long,
    sportsSettings: SportsSettings,
    follows: SportsFollows,
    day: Int,
    onDayChange: (Int) -> Unit,
    use24Hour: Boolean,
    hasChannels: Boolean,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onToggleLeague: (String) -> Unit,
    onOpenEvent: (SportsEvent) -> Unit,
    onPlayChannel: (LiveChannel) -> Unit,
) {
    val from = remember(day) { repo.dayStart(day) }
    val to = remember(day) { repo.dayStart(day + 1) }
    val shown = remember(events, from, to, sportsSettings.onlyOnMyChannels, matches, follows) {
        events
            .filter { it.startMs in from until to }
            .filter { ev -> sportsSettings.allowsOnMyChannels(ev, follows, matches[ev.id]) }
    }
    val groups = remember(shown) { groupSportsByLeague(shown) }

    Column(Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items((SPORTS_MIN_DAY..SPORTS_MAX_DAY).toList(), key = { offset -> "sports-day:$offset" }) { offset ->
                val label = when (offset) {
                    -1 -> "Yesterday"
                    0 -> "Today"
                    1 -> "Tomorrow"
                    else -> {
                        val dt = Instant.fromEpochMilliseconds(repo.dayStart(offset))
                            .toLocalDateTime(TimeZone.currentSystemDefault())
                        "${SPORTS_SHORT_WEEKDAYS[dt.dayOfWeek.ordinal]} ${dt.day}"
                    }
                }
                LtvGroupChip(
                    label = label,
                    selected = day == offset,
                    onClick = { onDayChange(offset) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (loading || matching) {
                CircularProgressIndicator(
                    color = LiveTvIosColors.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = when {
                    loading -> "Updating scores…"
                    matching -> "Finding your channels…"
                    updatedAt > 0L -> "Updated ${formatGuideTime(updatedAt, use24Hour)}"
                    else -> "Scores from ESPN and your guide"
                },
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LtvPillButton(
                text = if (loading) "Updating…" else "Refresh",
                onClick = onRefresh,
                icon = Icons.Default.Refresh,
                enabled = !loading,
            )
        }
        val problemText = problem
        if (problemText != null) {
            LtvErrorBanner(
                text = problemText,
                onRetry = onRefresh,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp),
            )
        }
        if (!hasChannels) {
            Text(
                text = "Add a playlist to watch games. You can still see scores.",
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }

        when {
            shown.isEmpty() && loading -> LtvLoadingState(
                modifier = Modifier.fillMaxWidth().weight(1f),
                label = "Loading games…",
            )

            shown.isEmpty() -> LtvEmptyState(
                icon = Icons.Default.Search,
                title = "No games found for this day",
                message = if (day == 0) {
                    "Nothing on today for your leagues yet. Try another day or refresh."
                } else {
                    "Nothing scheduled on this day for your leagues. Try Today or refresh."
                },
                actionText = "Refresh",
                actionIcon = Icons.Default.Refresh,
                onAction = onRefresh,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
            ) {
                groups.forEach { group ->
                    item(key = "league:${group.leagueId}") {
                        val league = group.league
                        LtvSportsLeagueHeader(
                            leagueName = league?.name ?: group.leagueId,
                            sportIcon = league?.sport?.icon.orEmpty(),
                            followed = group.leagueId in follows.leagues,
                            onToggleFollow = { onToggleLeague(group.leagueId) },
                        )
                    }
                    items(group.events, key = { ev -> "event:${ev.id}" }) { ev ->
                        val best = matches[ev.id]?.firstOrNull()
                        LtvSportsGameCard(
                            ev = ev,
                            sport = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER,
                            best = best,
                            use24Hour = use24Hour,
                            hideScore = sportsSettings.hideScores,
                            onOpen = { onOpenEvent(ev) },
                            onPlayChannel = onPlayChannel,
                        )
                    }
                }
            }
        }
    }
}

/** Games of a day grouped by league, in the catalog's order; inside a league: live, upcoming, then results. */
private data class SportsLeagueGroup(
    val leagueId: String,
    val league: League?,
    val events: List<SportsEvent>,
)

private fun groupSportsByLeague(events: List<SportsEvent>): List<SportsLeagueGroup> {
    val order = SportsCatalog.all.withIndex().associate { (index, league) -> league.id to index }
    return events.groupBy { it.leagueId }
        .map { (leagueId, list) ->
            SportsLeagueGroup(
                leagueId = leagueId,
                league = SportsCatalog.league(leagueId),
                events = list.sortedWith(
                    compareBy<SportsEvent> { ev ->
                        when (ev.state) {
                            GameState.LIVE -> 0
                            GameState.PRE -> 1
                            GameState.POST -> 2
                            GameState.OFF -> 3
                        }
                    }.thenBy { it.startMs },
                ),
            )
        }
        .sortedBy { group -> order[group.leagueId] ?: Int.MAX_VALUE }
}

private fun isFollowedEvent(ev: SportsEvent, f: SportsFollows): Boolean =
    ev.leagueId in f.leagues || ev.leagueId in f.pins ||
        ev.sides.any { f.followsTeam(ev.leagueId, it.team.id) } ||
        (ev.word != null && f.words.any { it.equals(ev.word, ignoreCase = true) })

@Composable
private fun LtvSportsLeagueHeader(
    leagueName: String,
    sportIcon: String,
    followed: Boolean,
    onToggleFollow: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (sportIcon.isNotBlank()) {
            Text(text = sportIcon, fontSize = 14.sp, maxLines = 1)
        }
        Text(
            text = leagueName,
            color = LiveTvIosColors.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onToggleFollow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (followed) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (followed) "Unfollow $leagueName" else "Follow $leagueName",
                tint = if (followed) LiveTvIosColors.favorite else LiveTvIosColors.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun LtvSportsGameCard(
    ev: SportsEvent,
    sport: Sport,
    best: ChannelMatch?,
    use24Hour: Boolean,
    hideScore: Boolean,
    onOpen: () -> Unit,
    onPlayChannel: (LiveChannel) -> Unit,
    modifier: Modifier = Modifier,
    statusText: String? = null,
) {
    val live = ev.state == GameState.LIVE
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, if (live) LiveTvIosColors.live.copy(alpha = 0.45f) else LiveTvIosColors.border, shape)
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (ev.away != null && ev.home != null) {
                ev.ordered(sport).forEach { side ->
                    LtvSportsSideRow(side = side, showScore = ev.hasScore && !hideScore)
                }
            } else {
                Text(
                    text = ev.title.ifBlank { "Sports event" },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = ev.subtitle?.takeIf { it.isNotBlank() }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.widthIn(max = 112.dp),
        ) {
            if (live) LtvLiveBadge()
            Text(
                text = statusText ?: sportsStatusLabel(ev, use24Hour),
                color = if (live) LiveTvIosColors.accent else LiveTvIosColors.text,
                fontSize = 12.sp,
                fontWeight = if (live) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (best != null) {
                Text(
                    text = "On ${best.channel.name}",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (best != null) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(LiveTvIosColors.accent)
                    .clickable { onPlayChannel(best.channel) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Watch live",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun LtvSportsSideRow(
    side: Side,
    showScore: Boolean,
    modifier: Modifier = Modifier,
) {
    val base = teamBaseColor(side.team.color, side.team.altColor)
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (base != null) mixColor(base, LiveTvIosColors.surface, 0.74f) else LiveTvIosColors.surfaceRaised)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (base != null) {
            Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(base))
            Spacer(Modifier.width(7.dp))
        }
        val logo = side.team.logo
        if (!logo.isNullOrBlank()) {
            AsyncImage(
                model = logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(22.dp),
            )
        } else {
            Box(
                Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(LiveTvIosColors.surface),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = side.team.abbr.take(3).ifBlank { side.team.name.take(1) }.uppercase(),
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = side.team.name.ifBlank { side.team.fullName }.ifBlank { "Team" },
            color = LiveTvIosColors.text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = if (side.winner) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showScore) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = side.score.orEmpty(),
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

// ---- My Teams ----------------------------------------------------------------

@Composable
private fun IosSportsMyTeamsList(
    known: List<SportsEvent>,
    matches: Map<String, List<ChannelMatch>>,
    follows: SportsFollows,
    sportsSettings: SportsSettings,
    use24Hour: Boolean,
    bottomPadding: Dp,
    onFollowTeams: () -> Unit,
    onOpenEvent: (SportsEvent) -> Unit,
    onPlayChannel: (LiveChannel) -> Unit,
) {
    val nowMs = Clock.System.now().toEpochMilliseconds()
    val hasFollows = follows.teams.isNotEmpty() || follows.leagues.isNotEmpty() ||
        follows.pins.isNotEmpty() || follows.words.isNotEmpty()
    val followedLeagueCount = (follows.leagues + follows.pins).distinct().size
    val mine = remember(known, follows) { known.filter { isFollowedEvent(it, follows) } }
    val minuteBucket = nowMs / 60_000L
    val liveUpcoming = remember(mine, minuteBucket) {
        mine.filter { ev ->
            ev.state == GameState.LIVE ||
                (ev.state == GameState.PRE && ev.startMs in (nowMs - 3 * SPORTS_HOUR_MS)..(nowMs + 8 * SPORTS_DAY_MS))
        }.sortedWith(compareBy<SportsEvent> { if (it.state == GameState.LIVE) 0 else 1 }.thenBy { it.startMs })
            .take(24)
    }
    val results = remember(mine, minuteBucket) {
        mine.filter { it.state == GameState.POST && it.startMs >= nowMs - 2 * SPORTS_DAY_MS }
            .sortedByDescending { it.startMs }
            .take(10)
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (!hasFollows) {
                    "Nothing followed yet"
                } else {
                    "${follows.teams.size} team${if (follows.teams.size == 1) "" else "s"} · " +
                        "$followedLeagueCount league${if (followedLeagueCount == 1) "" else "s"}"
                },
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LtvPillButton(
                text = if (hasFollows) "Edit follows" else "Follow teams",
                onClick = onFollowTeams,
                icon = if (hasFollows) null else Icons.Default.StarBorder,
                accent = !hasFollows,
            )
        }
        when {
            !hasFollows -> LtvEmptyState(
                icon = Icons.Default.StarBorder,
                title = "Follow your teams",
                message = "Follow teams or whole leagues to see their games here and get reminders before they start.",
                actionText = "Follow teams",
                actionIcon = Icons.Default.StarBorder,
                onAction = onFollowTeams,
                modifier = Modifier.fillMaxSize(),
            )

            liveUpcoming.isEmpty() && results.isEmpty() -> LtvEmptyState(
                icon = Icons.Default.Refresh,
                title = "No games found right now",
                message = "Nothing on or coming up for what you follow yet. Scores and schedules fill in as the feeds load.",
                modifier = Modifier.fillMaxSize(),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
            ) {
                if (liveUpcoming.isNotEmpty()) {
                    item(key = "sports-mine-upcoming-header") {
                        LtvSportsSectionTitle(
                            text = "Live & Upcoming",
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                        )
                    }
                    items(liveUpcoming, key = { ev -> "mine:${ev.id}" }) { ev ->
                        val best = matches[ev.id]?.firstOrNull()
                        LtvSportsGameCard(
                            ev = ev,
                            sport = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER,
                            best = best,
                            use24Hour = use24Hour,
                            hideScore = sportsSettings.hideScores,
                            onOpen = { onOpenEvent(ev) },
                            onPlayChannel = onPlayChannel,
                            statusText = sportsWhenLabel(ev, use24Hour, nowMs),
                        )
                    }
                }
                if (results.isNotEmpty()) {
                    item(key = "sports-mine-results-header") {
                        LtvSportsSectionTitle(
                            text = "Recent results",
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
                        )
                    }
                    items(results, key = { ev -> "mine-result:${ev.id}" }) { ev ->
                        val best = matches[ev.id]?.firstOrNull()
                        LtvSportsGameCard(
                            ev = ev,
                            sport = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER,
                            best = best,
                            use24Hour = use24Hour,
                            hideScore = sportsSettings.hideScores,
                            onOpen = { onOpenEvent(ev) },
                            onPlayChannel = onPlayChannel,
                            statusText = sportsWhenLabel(ev, use24Hour, nowMs),
                        )
                    }
                }
            }
        }
    }
}

// ---- Follow teams & leagues --------------------------------------------------

@Composable
private fun IosSportsFollowView(
    repo: SportsRepository,
    known: List<SportsEvent>,
    follows: SportsFollows,
    sportsSettings: SportsSettings,
    bottomPadding: Dp,
    onOpenLeague: (League) -> Unit,
    onToggleLeague: (String) -> Unit,
    onToggleTeam: (TeamInfo) -> Unit,
    onUnfollowTeam: (String) -> Unit,
    onUnfollowLeague: (String) -> Unit,
    onRemoveWord: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    val leagues = remember(sportsSettings, follows, q) {
        if (q.length < 2) {
            repo.activeLeagues(sportsSettings, follows)
        } else {
            SportsCatalog.all.filter { it.name.contains(q, true) || it.short.contains(q, true) }.take(20)
        }
    }
    val teams = remember(known, q) {
        if (q.length < 2) {
            emptyList<TeamInfo>()
        } else {
            known.asSequence().flatMap { it.sides.asSequence() }.map { it.team }
                .filter { it.fullName.contains(q, true) || it.name.contains(q, true) || it.abbr.equals(q, true) }
                .distinctBy { it.key }
                .take(40)
                .toList()
        }
    }
    val followedLeagueIds = remember(follows) { (follows.leagues + follows.pins).distinct() }
    val hasFollows = follows.teams.isNotEmpty() || followedLeagueIds.isNotEmpty() || follows.words.isNotEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
    ) {
        item(key = "follow-search") {
            LtvSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search leagues or teams",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (q.length == 1) {
            item(key = "follow-hint") {
                Text(
                    text = "Type at least 2 letters to search teams and leagues.",
                    color = LiveTvIosColors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        if (q.isEmpty()) {
            if (hasFollows) {
                item(key = "follow-mine") {
                    LtvSettingsSection(title = "Following", modifier = Modifier.padding(horizontal = 16.dp)) {
                        var index = 0
                        follows.teams.forEach { team ->
                            if (index > 0) LtvDivider()
                            index += 1
                            LtvFollowRow(
                                title = team.name,
                                subtitle = SportsCatalog.league(team.leagueId)?.name,
                                logo = team.logo,
                                leadingText = team.abbr.take(3).ifBlank { team.name.take(1) },
                                followed = true,
                                onToggle = { onUnfollowTeam(team.key) },
                            )
                        }
                        followedLeagueIds.forEach { id ->
                            val league = SportsCatalog.league(id) ?: return@forEach
                            if (index > 0) LtvDivider()
                            index += 1
                            LtvFollowRow(
                                title = league.name,
                                subtitle = "${league.sport.label} · whole league",
                                logo = null,
                                leadingText = league.sport.icon,
                                followed = true,
                                onToggle = { onUnfollowLeague(id) },
                            )
                        }
                        follows.words.forEach { word ->
                            if (index > 0) LtvDivider()
                            index += 1
                            LtvFollowRow(
                                title = word,
                                subtitle = "Name followed",
                                logo = null,
                                leadingText = "\"",
                                followed = true,
                                onToggle = { onRemoveWord(word) },
                            )
                        }
                    }
                }
            }
            item(key = "follow-leagues-header") {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                    Text(
                        text = "Leagues",
                        color = LiveTvIosColors.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Tap a league to pick its teams, or tap the star to follow every game in it.",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
            if (leagues.isEmpty()) {
                item(key = "follow-leagues-empty") {
                    LtvInlineEmptyCard(
                        title = "No leagues to show",
                        message = "Search for a league or team above.",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            } else {
                items(leagues, key = { league -> "follow-league:${league.id}" }) { league ->
                    LtvFollowRow(
                        title = league.name,
                        subtitle = league.sport.label,
                        logo = null,
                        leadingText = league.sport.icon,
                        followed = league.id in follows.leagues,
                        onToggle = { onToggleLeague(league.id) },
                        onClick = { onOpenLeague(league) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
        if (q.length >= 2) {
            if (leagues.isNotEmpty()) {
                item(key = "follow-results-leagues-header") {
                    LtvSportsSectionTitle(
                        text = "Leagues",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                    )
                }
                items(leagues, key = { league -> "search-league:${league.id}" }) { league ->
                    LtvFollowRow(
                        title = league.name,
                        subtitle = league.sport.label,
                        logo = null,
                        leadingText = league.sport.icon,
                        followed = league.id in follows.leagues,
                        onToggle = { onToggleLeague(league.id) },
                        onClick = { onOpenLeague(league) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            if (teams.isNotEmpty()) {
                item(key = "follow-results-teams-header") {
                    LtvSportsSectionTitle(
                        text = "Teams",
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
                    )
                }
                items(teams, key = { team -> "search-team:${team.key}" }) { team ->
                    LtvFollowRow(
                        title = team.fullName.ifBlank { team.name },
                        subtitle = SportsCatalog.league(team.leagueId)?.name,
                        logo = team.logo,
                        leadingText = team.abbr.take(3).ifBlank { team.name.take(1) },
                        followed = follows.followedTeam(team) != null,
                        onToggle = { onToggleTeam(team) },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            if (leagues.isEmpty() && teams.isEmpty()) {
                item(key = "follow-results-empty") {
                    Text(
                        text = "No leagues or teams match \"$q\".",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

/** One team/league row with a follow star; [onClick] opens its detail (league rows), the star toggles following. */
@Composable
private fun LtvFollowRow(
    title: String,
    subtitle: String?,
    logo: String?,
    leadingText: String,
    followed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(LiveTvIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            if (!logo.isNullOrBlank()) {
                AsyncImage(
                    model = logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(3.dp),
                )
            } else {
                Text(
                    text = leadingText.ifBlank { title.trim().take(1).uppercase().ifBlank { "?" } },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = LiveTvIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (followed) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (followed) "Unfollow $title" else "Follow $title",
                tint = if (followed) LiveTvIosColors.favorite else LiveTvIosColors.textMuted,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

/** One league's follow page: follow/unfollow the whole league and follow its teams. */
@Composable
private fun IosSportsFollowLeagueView(
    repo: SportsRepository,
    league: League,
    follows: SportsFollows,
    bottomPadding: Dp,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var teams by remember(league.id) { mutableStateOf<List<TeamInfo>?>(null) }
    var failed by remember(league.id) { mutableStateOf(false) }
    var attempt by remember(league.id) { mutableStateOf(0) }
    var query by remember(league.id) { mutableStateOf("") }
    LaunchedEffect(league.id, attempt) {
        teams = null
        failed = false
        val loaded = runCatching { repo.teams(league) }.getOrNull()
        if (loaded == null) {
            failed = true
            teams = emptyList()
        } else {
            teams = loaded
        }
    }
    val followingLeague = league.id in follows.leagues
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onBack).padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = LiveTvIosColors.text,
                    modifier = Modifier.size(20.dp),
                )
                Text(text = "Follow", color = LiveTvIosColors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = league.name,
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "league-follow-header") {
                val shape = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(LiveTvIosColors.surface)
                        .border(1.dp, LiveTvIosColors.border, shape)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(LiveTvIosColors.surfaceRaised),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = league.sport.icon, fontSize = 18.sp, maxLines = 1)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = league.name,
                                color = LiveTvIosColors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val teamCount = teams?.size?.takeIf { it > 0 }
                            Text(
                                text = listOfNotNull(
                                    league.sport.label,
                                    teamCount?.let { "$it team${if (it == 1) "" else "s"}" },
                                ).joinToString(" · "),
                                color = LiveTvIosColors.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LtvPillButton(
                            text = if (followingLeague) "Unfollow league" else "Follow whole league",
                            onClick = { repo.toggleLeague(league.id) },
                            icon = if (followingLeague) Icons.Default.Star else Icons.Default.StarBorder,
                            accent = !followingLeague,
                        )
                        if (followingLeague) {
                            Text(
                                text = "You'll be reminded before its games.",
                                color = LiveTvIosColors.textSecondary,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (league.kind != LeagueKind.TEAMS) {
                        Text(
                            text = "This is a competition of events rather than teams. Follow the league to see its events and get reminders.",
                            color = LiveTvIosColors.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }
                }
            }
            if (league.kind == LeagueKind.TEAMS) {
                item(key = "league-follow-search") {
                    LtvSearchField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "Search teams",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                when {
                    failed -> item(key = "league-follow-failed") {
                        LtvErrorBanner(
                            text = "Couldn't load the teams for ${league.name}.",
                            onRetry = { attempt += 1 },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    teams == null -> item(key = "league-follow-loading") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                color = LiveTvIosColors.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    else -> {
                        val loadedTeams = teams.orEmpty()
                        val trimmed = query.trim()
                        val filtered = loadedTeams.filter { team ->
                            trimmed.isEmpty() || team.name.contains(trimmed, true) ||
                                team.fullName.contains(trimmed, true) || team.abbr.equals(trimmed, true)
                        }
                        if (filtered.isEmpty()) {
                            item(key = "league-follow-teams-empty") {
                                Text(
                                    text = if (trimmed.isEmpty()) {
                                        "No teams are listed for this league yet."
                                    } else {
                                        "No teams match \"$trimmed\"."
                                    },
                                    color = LiveTvIosColors.textSecondary,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        } else {
                            items(filtered, key = { team -> "league-team:${team.key}" }) { team ->
                                val subtitle = listOfNotNull(
                                    team.abbr.takeIf { it.isNotBlank() },
                                    team.record?.takeIf { it.isNotBlank() },
                                ).joinToString(" · ").takeIf { it.isNotBlank() }
                                LtvFollowRow(
                                    title = team.fullName.ifBlank { team.name },
                                    subtitle = subtitle,
                                    logo = team.logo,
                                    leadingText = team.abbr.take(3).ifBlank { team.name.take(1) },
                                    followed = follows.followedTeam(team) != null,
                                    onToggle = { repo.toggleTeam(team) },
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(LiveTvIosColors.surface),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- Game detail -------------------------------------------------------------

@Composable
private fun IosSportsGameDetail(
    repo: SportsRepository,
    event: SportsEvent,
    matches: List<ChannelMatch>,
    follows: SportsFollows,
    sportsSettings: SportsSettings,
    use24Hour: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onPlayChannel: (LiveChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val league = SportsCatalog.league(event.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = event.ordered(sport)
    val showScore = event.hasScore && !sportsSettings.hideScores
    val nowMs = Clock.System.now().toEpochMilliseconds()
    var plays by remember(event.id) { mutableStateOf<List<ScoringPlay>?>(null) }
    var extras by remember(event.id) { mutableStateOf<GameExtras?>(null) }
    var summaryLoaded by remember(event.id) { mutableStateOf(false) }
    var tab by remember(event.id) { mutableStateOf(0) }

    LaunchedEffect(event.id) {
        try {
            plays = runCatching { repo.scoringPlays(event) }.getOrDefault(emptyList())
            extras = runCatching { repo.gameExtras(event) }.getOrNull()
        } finally {
            summaryLoaded = true
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onBack).padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = LiveTvIosColors.text,
                    modifier = Modifier.size(20.dp),
                )
                Text(text = "Sports", color = LiveTvIosColors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = league?.name ?: "Sports",
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "sports-scoreboard") {
                IosSportsScoreboard(
                    event = event,
                    leagueName = league?.name,
                    venue = extras?.venue,
                    sides = sides,
                    showScore = showScore,
                    use24Hour = use24Hour,
                    nowMs = nowMs,
                    follows = follows,
                    onToggleTeam = { team -> repo.toggleTeam(team) },
                )
            }
            item(key = "sports-actions") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (event.state == GameState.PRE) {
                        val reminded = event.id in follows.reminders.map { it.eventId }
                        LtvGroupChip(
                            label = if (reminded) "Reminded" else "Remind me",
                            selected = reminded,
                            onClick = {
                                val was = repo.isReminded(event)
                                repo.toggleReminder(event)
                                val lead = sportsSettings.remindMinutes.coerceAtLeast(0) * 60_000L
                                val reminder = Reminder(
                                    channelKey = "sport:${event.id}",
                                    channelName = league?.name ?: "Sports",
                                    title = event.title,
                                    startMs = event.startMs + 2 * 60_000L - lead,
                                )
                                if (was) LiveTvReminders.cancel(reminder) else LiveTvReminders.schedule(reminder)
                            },
                        )
                    }
                    if ((event.state == GameState.PRE || event.state == GameState.LIVE) &&
                        !sportsSettings.hideScores &&
                        !repo.alertsFromFollows(event, follows)
                    ) {
                        val alerted = follows.alertGames.any { it.eventId == event.id }
                        LtvGroupChip(
                            label = if (alerted) "Score alerts on" else "Score alerts",
                            selected = alerted,
                            onClick = { repo.toggleGameAlerts(event) },
                        )
                    }
                }
            }
            item(key = "sports-channels-header") {
                LtvSportsSectionTitle(text = "Watch on your channels")
            }
            if (matches.isEmpty()) {
                item(key = "sports-channels-empty") {
                    Text(
                        text = "None of your channels are showing this one yet. Channel matches update as the guide loads.",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            } else {
                items(matches.take(12), key = { m -> "sports-channel:${m.channel.key}" }) { m ->
                    LtvSportsChannelRow(match = m, onClick = { onPlayChannel(m.channel) })
                }
            }
            item(key = "sports-tabs") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LtvGroupChip(label = "Game", selected = tab == 0, onClick = { tab = 0 })
                    LtvGroupChip(label = "Stats", selected = tab == 1, onClick = { tab = 1 })
                    LtvGroupChip(label = "Plays", selected = tab == 2, onClick = { tab = 2 })
                }
            }
            val loadedPlays = plays.orEmpty()
            val loadedExtras = extras
            when (tab) {
                0 -> {
                    if (!summaryLoaded) {
                        item(key = "sports-game-loading") {
                            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    color = LiveTvIosColors.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else {
                        val latest = loadedPlays.asReversed().take(4)
                        if (latest.isNotEmpty()) {
                            item(key = "sports-scoring-header") { LtvSportsSectionTitle(text = "Latest scoring") }
                            itemsIndexed(latest, key = { index, p -> "latest:$index:${p.clock}" }) { _, play ->
                                LtvSportsPlayRow(play = play)
                            }
                        }
                        val leaders = loadedExtras?.performers.orEmpty().take(4)
                        if (leaders.isNotEmpty()) {
                            item(key = "sports-leaders-header") { LtvSportsSectionTitle(text = "Leaders") }
                            items(leaders, key = { p -> "leader:${p.category}|${p.name}" }) { performer ->
                                LtvSportsPerformerRow(performer = performer)
                            }
                        }
                        if (event.standings.isNotEmpty()) {
                            item(key = "sports-standings-header") { LtvSportsSectionTitle(text = "Standings") }
                            items(event.standings, key = { s -> "standing:${s.pos}|${s.name}" }) { standing ->
                                LtvSportsStandingRow(standing = standing)
                            }
                        }
                        if (latest.isEmpty() && leaders.isEmpty() && event.standings.isEmpty()) {
                            item(key = "sports-game-none") {
                                Text(
                                    text = "No scoring updates or leaders for this game yet.",
                                    color = LiveTvIosColors.textSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }

                1 -> {
                    if (!summaryLoaded) {
                        item(key = "sports-stats-loading") {
                            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    color = LiveTvIosColors.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else {
                        val stats = loadedExtras?.stats.orEmpty()
                        if (stats.isNotEmpty()) {
                            item(key = "sports-stats-header") { LtvSportsSectionTitle(text = "Team stats") }
                            items(stats, key = { s -> "stat:${s.label}" }) { stat ->
                                LtvSportsStatBar(stat = stat)
                            }
                        }
                        val leaders = loadedExtras?.performers.orEmpty().take(6)
                        if (leaders.isNotEmpty()) {
                            item(key = "sports-stats-leaders-header") { LtvSportsSectionTitle(text = "Leaders") }
                            items(leaders, key = { p -> "stat-leader:${p.category}|${p.name}" }) { performer ->
                                LtvSportsPerformerRow(performer = performer)
                            }
                        }
                        val table = loadedExtras?.table.orEmpty()
                        if (table.isNotEmpty()) {
                            item(key = "sports-table-header") {
                                LtvSportsSectionTitle(text = loadedExtras?.tableTitle ?: "Table")
                            }
                            item(key = "sports-table") {
                                LtvSportsMiniTable(head = loadedExtras?.tableHead.orEmpty(), rows = table)
                            }
                        }
                        if (stats.isEmpty() && leaders.isEmpty() && table.isEmpty()) {
                            item(key = "sports-stats-none") {
                                Text(
                                    text = "No team stats for this game yet.",
                                    color = LiveTvIosColors.textSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }

                else -> {
                    if (!summaryLoaded) {
                        item(key = "sports-plays-loading") {
                            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    color = LiveTvIosColors.accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else if (loadedPlays.isEmpty()) {
                        item(key = "sports-plays-none") {
                            Text(
                                text = "No plays yet.",
                                color = LiveTvIosColors.textSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    } else {
                        itemsIndexed(loadedPlays.asReversed(), key = { index, p -> "play:$index:${p.clock}" }) { _, play ->
                            LtvSportsPlayRow(play = play)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IosSportsScoreboard(
    event: SportsEvent,
    leagueName: String?,
    venue: String?,
    sides: List<Side>,
    showScore: Boolean,
    use24Hour: Boolean,
    nowMs: Long,
    follows: SportsFollows,
    onToggleTeam: (TeamInfo) -> Unit,
) {
    val live = event.state == GameState.LIVE
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = listOfNotNull(leagueName, venue?.takeIf { it.isNotBlank() })
                    .joinToString(" · ")
                    .ifBlank { "Sports" },
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (live) LtvLiveBadge()
            Text(
                text = sportsStatusLabel(event, use24Hour),
                color = if (live) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        if (sides.size == 2) {
            sides.forEach { side ->
                IosSportsTeamBand(
                    side = side,
                    showScore = showScore,
                    followed = follows.followedTeam(side.team) != null,
                    onToggleFollow = { onToggleTeam(side.team) },
                )
            }
        } else {
            Text(
                text = event.title.ifBlank { "Sports event" },
                color = LiveTvIosColors.text,
                fontSize = 18.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = event.subtitle?.takeIf { it.isNotBlank() }
            if (subtitle != null) {
                Text(text = subtitle, color = LiveTvIosColors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = sportsStatusDetail(event, use24Hour, nowMs),
                color = if (live) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (event.broadcasts.isNotEmpty()) {
                Text(
                    text = event.broadcasts.take(3).joinToString(", "),
                    color = LiveTvIosColors.textMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 130.dp),
                )
            }
        }
        val situation = event.situation?.takeIf { it.isNotBlank() }
        if (situation != null) {
            Text(
                text = situation,
                color = LiveTvIosColors.accent,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun IosSportsTeamBand(
    side: Side,
    showScore: Boolean,
    followed: Boolean,
    onToggleFollow: () -> Unit,
) {
    val base = teamBaseColor(side.team.color, side.team.altColor)
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (base != null) mixColor(base, LiveTvIosColors.surface, 0.62f) else LiveTvIosColors.surfaceRaised)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (base != null) {
            Box(Modifier.width(4.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(base))
        }
        val logo = side.team.logo
        if (!logo.isNullOrBlank()) {
            AsyncImage(
                model = logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(34.dp),
            )
        } else {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(LiveTvIosColors.surface),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = side.team.abbr.take(3).ifBlank { side.team.name.take(1) }.uppercase(),
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = side.team.name.ifBlank { side.team.fullName }.ifBlank { "Team" },
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = if (side.winner) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val record = side.record?.takeIf { it.isNotBlank() }
                ?: side.team.record?.takeIf { it.isNotBlank() }
            if (record != null) {
                Text(
                    text = record,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onToggleFollow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (followed) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (followed) "Unfollow ${side.team.name}" else "Follow ${side.team.name}",
                tint = if (followed) LiveTvIosColors.favorite else LiveTvIosColors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        if (showScore) {
            Text(
                text = side.score ?: "–",
                color = LiveTvIosColors.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LtvSportsChannelRow(
    match: ChannelMatch,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel = match.channel
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(LiveTvIosColors.surfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            val logo = channel.logo
            if (!logo.isNullOrBlank()) {
                AsyncImage(
                    model = logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(3.dp),
                )
            } else {
                Text(
                    text = channel.name.trim().take(1).uppercase().ifBlank { "?" },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = channel.name.ifBlank { "Unnamed channel" },
                color = LiveTvIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                match.quality?.takeIf { it.isNotBlank() },
                if (match.sure) "Good match" else "Possible match",
                match.program?.displayTitle()?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            Text(
                text = subtitle,
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(LiveTvIosColors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "Watch ${channel.name}",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LtvSportsPlayRow(play: ScoringPlay, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = play.clock.ifBlank { "–" },
            color = LiveTvIosColors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.width(42.dp),
        )
        Column(Modifier.weight(1f)) {
            val scoreLine = listOfNotNull(
                play.teamAbbr?.takeIf { it.isNotBlank() },
                if (play.awayScore != null && play.homeScore != null) "${play.awayScore}–${play.homeScore}" else null,
            ).joinToString("  ·  ")
            if (scoreLine.isNotBlank()) {
                Text(
                    text = scoreLine,
                    color = LiveTvIosColors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Text(
                text = play.text,
                color = LiveTvIosColors.text,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LtvSportsPerformerRow(performer: Performer, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = performer.category,
                color = LiveTvIosColors.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = performer.name,
                color = LiveTvIosColors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = performer.line,
            color = LiveTvIosColors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 140.dp),
        )
    }
}

@Composable
private fun LtvSportsStandingRow(standing: Standing, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(LiveTvIosColors.surface)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = standing.pos.ifBlank { "–" },
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.width(28.dp),
        )
        Text(
            text = standing.name,
            color = LiveTvIosColors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val detail = standing.detail?.takeIf { it.isNotBlank() }
        if (detail != null) {
            Text(text = detail, color = LiveTvIosColors.textSecondary, fontSize = 12.sp, maxLines = 1)
        }
    }
}

private val SportsAwayBar = Color(0xFFE53935)
private val SportsHomeBar = Color(0xFF3A6EA5)

@Composable
private fun LtvSportsStatBar(stat: StatLine, modifier: Modifier = Modifier) {
    val away = stat.awayValue
    val home = stat.homeValue
    val total = (away ?: 0.0) + (home ?: 0.0)
    val awayFraction = if (total > 0.0) ((away ?: 0.0) / total).toFloat() else 0.5f
    Column(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stat.away,
                color = LiveTvIosColors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.widthIn(max = 64.dp),
            )
            Text(
                text = stat.label.uppercase(),
                color = LiveTvIosColors.textSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            )
            Text(
                text = stat.home,
                color = LiveTvIosColors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.widthIn(max = 64.dp),
            )
        }
        if (away != null && home != null && total > 0.0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(LiveTvIosColors.surfaceRaised),
            ) {
                Box(
                    Modifier
                        .weight(awayFraction.coerceAtLeast(0.02f))
                        .height(4.dp)
                        .background(SportsAwayBar),
                )
                Box(
                    Modifier
                        .weight((1f - awayFraction).coerceAtLeast(0.02f))
                        .height(4.dp)
                        .background(SportsHomeBar),
                )
            }
        }
    }
}

@Composable
private fun LtvSportsMiniTable(
    head: List<String>,
    rows: List<TableRow>,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "#",
                color = LiveTvIosColors.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(24.dp),
            )
            Text(
                text = "Team",
                color = LiveTvIosColors.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            head.take(3).forEach { label ->
                Text(
                    text = label,
                    color = LiveTvIosColors.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(34.dp),
                )
            }
        }
        rows.forEach { row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (row.mine) LiveTvIosColors.favorite.copy(alpha = 0.12f) else Color.Transparent)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.pos,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.width(24.dp),
                )
                Text(
                    text = row.team,
                    color = LiveTvIosColors.text,
                    fontSize = 11.sp,
                    fontWeight = if (row.mine) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = row.a,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(34.dp),
                )
                Text(
                    text = row.b,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(34.dp),
                )
                Text(
                    text = row.c,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(34.dp),
                )
            }
        }
    }
}

@Composable
private fun LtvSportsSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = LiveTvIosColors.text,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier,
    )
}

// ---- Formatting and colours --------------------------------------------------

private val SPORTS_SHORT_WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val SPORTS_SHORT_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "3:00 PM" / "15:00" for upcoming games, or a status like "Q3 · 4:12", "Final", "Postponed". */
private fun sportsStatusLabel(ev: SportsEvent, use24Hour: Boolean): String = when (ev.state) {
    GameState.PRE -> if (ev.hasTime) formatGuideTime(ev.startMs, use24Hour) else "Today"
    GameState.LIVE -> ev.status?.takeIf { it.isNotBlank() } ?: "LIVE"
    GameState.POST -> ev.status?.takeIf { it.isNotBlank() } ?: "Final"
    GameState.OFF -> ev.status?.takeIf { it.isNotBlank() } ?: "Postponed"
}

/** "Today" / "Yesterday" / "Tomorrow" / "Sat 20 Dec" for an event's local day. */
private fun sportsDayDate(ms: Long, nowMs: Long): String {
    val zone = TimeZone.currentSystemDefault()
    val dt = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
    return when (dt.date.toEpochDays() - today.toEpochDays()) {
        0L -> "Today"
        -1L -> "Yesterday"
        1L -> "Tomorrow"
        else -> "${SPORTS_SHORT_WEEKDAYS[dt.dayOfWeek.ordinal]} ${dt.day} ${SPORTS_SHORT_MONTHS[dt.month.ordinal]}"
    }
}

/** Status with its day, for lists that run across several days (My Teams). */
private fun sportsWhenLabel(ev: SportsEvent, use24Hour: Boolean, nowMs: Long): String = when (ev.state) {
    GameState.LIVE -> ev.status?.takeIf { it.isNotBlank() } ?: "LIVE"
    GameState.PRE -> {
        val date = sportsDayDate(ev.startMs, nowMs)
        if (ev.hasTime) "$date · ${formatGuideTime(ev.startMs, use24Hour)}" else date
    }

    GameState.POST -> "${ev.status?.takeIf { it.isNotBlank() } ?: "Final"} · ${sportsDayDate(ev.startMs, nowMs)}"
    GameState.OFF -> ev.status?.takeIf { it.isNotBlank() } ?: "Postponed"
}

private fun sportsStatusDetail(ev: SportsEvent, use24Hour: Boolean, nowMs: Long): String = when (ev.state) {
    GameState.LIVE -> "In progress"
    GameState.POST -> "FT · ${sportsDayDate(ev.startMs, nowMs)}"
    GameState.OFF -> ev.status?.takeIf { it.isNotBlank() } ?: "Postponed"
    GameState.PRE -> {
        val date = sportsDayDate(ev.startMs, nowMs)
        if (ev.hasTime) "$date · ${formatGuideTime(ev.startMs, use24Hour)}" else date
    }
}

/** A team's colour that reads on the dark palette (swaps to the alt colour for very bright/dark ones). */
private fun teamBaseColor(color: Long?, altColor: Long?): Color? {
    val main = color?.let { Color(it) }
    val alt = altColor?.let { Color(it) }
    val pick = when {
        main == null -> alt
        main.luminance() > 0.62f && alt != null && alt.luminance() < 0.62f -> alt
        else -> main
    }
    val base = pick ?: return null
    return if (base.luminance() < 0.04f && alt != null && alt.luminance() > base.luminance() + 0.05f) alt else base
}

private fun mixColor(start: Color, stop: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (stop.red - start.red) * f,
        green = start.green + (stop.green - start.green) * f,
        blue = start.blue + (stop.blue - start.blue) * f,
        alpha = start.alpha + (stop.alpha - start.alpha) * f,
    )
}
