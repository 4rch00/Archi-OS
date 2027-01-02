package com.nuvio.app.features.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.OutlinedTextField
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import java.time.LocalDate
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

private val Card = Color(0x12FFFFFF)
private val CardHover = Color(0x20FFFFFF)
private val Bright = Color(0xFFF3F3F5)
private val Quiet = Color(0xFF9A9AA2)
private val LiveRed = Color(0xFFE53935)

/** What is on, in the order one looks for it. */
internal enum class GameState(val title: StringResource) {
    LIVE(Res.string.sports_live_now), NEXT(Res.string.sports_coming_up), OVER(Res.string.sports_finished);

    companion object {
        fun of(event: SportsEvent) = if (event.isLive) LIVE else if (event.isFinished) OVER else NEXT
    }
}

/** One sport of a day: its leagues in your order, in each the running games first, then by time. */
internal class SportBlock(val tab: SportsTab?, val sport: SportCategory?, val leagues: List<Pair<String, List<SportsEvent>>>)

internal fun sportBlocks(events: List<SportsEvent>, top: List<String> = emptyList()): List<SportBlock> {
    val place = SportsLeagueChoice.places(top)
    fun tab(event: SportsEvent): SportsTab? {
        val ids = SportsConference.leaguesOf(event.leagueId) ?: setOf(event.leagueId)
        return SportsTab.entries.firstOrNull { tab -> tab.ids.any(ids::contains) } ?: SportsTab.FOOTBALL.takeIf { it.sport == event.sport }
    }
    return events.groupBy { event -> tab(event) to event.sport.takeIf { tab(event) == null } }.map { (kind, games) ->
        val leagues = games.groupBy { it.leagueId ?: it.leagueName.orEmpty() }.toList()
            .sortedWith(compareBy({ place(it.first) }, { it.second.first().leagueName.orEmpty() }))
            .map { (id, own) ->
                val name = SportsCatalog.leagues.firstOrNull { it.id == id }?.shortName ?: own.first().leagueName ?: ""
                name to own.sortedWith(compareBy({ GameState.of(it) }, { it.startEpochMs ?: Long.MAX_VALUE }))
            }
        SportBlock(kind.first, SportsCatalog.sports.firstOrNull { it.apiName == kind.second }, leagues)
    }.sortedBy { it.tab?.ordinal ?: (100 + SportsCatalog.sports.indexOf(it.sport)) }
}

/** One club's games come from several days, so they stand by their day. */
internal fun clubSections(events: List<SportsEvent>): List<Pair<GameState, List<Pair<String, List<SportsEvent>>>>> =
    events.groupBy(GameState::of).toSortedMap().map { (state, own) ->
        state to own.sortedBy { it.startEpochMs }.let { if (state == GameState.OVER) it.reversed() else it }
            .groupBy { game -> game.day()?.let(DayName::format).orEmpty() }.toList()
    }

/** The Sports page: the day's games and nothing else. A click opens a game with its channels. */
@Composable
internal fun GamesPane(
    day: Int,
    onDay: (Int) -> Unit,
    /** The button that is on: a [SportsTab], a club or one of the [others]; null shows everything. */
    pick: String?,
    onPick: (String?) -> Unit,
    clubs: List<PinnedTeam>,
    onAddClub: () -> Unit,
    /** Other sports with games this day. */
    others: List<SportCategory>,
    /** What is behind the button this day. */
    picked: SportsPick,
    league: String?,
    onLeague: (String?) -> Unit,
    /** The well known leagues in your order. */
    top: List<String>,
    onOrder: (List<String>) -> Unit,
    /** Nothing this day: the day [picked] is from instead. */
    nextDay: LocalDate?,
    loading: Boolean,
    hideScores: Boolean,
    onOpen: (String) -> Unit,
    onCategories: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(Res.string.sports_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont, color = Bright)
            Row(Modifier.clip(CircleShape).background(Card).padding(4.dp)) {
                listOf(-1 to Res.string.sports_yesterday, 0 to Res.string.sports_today, 1 to Res.string.sports_tomorrow).forEach { (offset, label) ->
                    val on = day == offset
                    Text(
                        stringResource(label), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color(0xFF101012) else Quiet,
                        modifier = Modifier.clip(CircleShape).background(if (on) Bright else Color.Transparent).clickable { onDay(offset) }.padding(horizontal = 16.dp, vertical = 7.dp),
                    )
                }
            }
            if (loading) CircularProgressIndicator(Modifier.size(16.dp), color = Quiet, strokeWidth = 2.dp)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(CircleShape).background(Card).clickable(onClick = onCategories).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Tune, contentDescription = null, tint = Bright, modifier = Modifier.size(16.dp))
                Text(stringResource(Res.string.sports_show_hide), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Bright)
            }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = stringResource(Res.string.sports_settings), tint = Quiet, modifier = Modifier.size(19.dp)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(Res.string.sports_all), pick == null) { onPick(null) }
            SportsTab.entries.forEach { tab -> Chip("${tab.icon}  ${tabTitle(tab)}", pick == tab.key) { onPick(tab.key) } }
            clubs.take(SportsClubs.SHOWN).forEach { club -> Chip(club.name, pick == SportsClubs.pick(club), logo = club.badgeUrl) { onPick(SportsClubs.pick(club)) } }
            Chip(stringResource(Res.string.sports_add_club), false, onClick = onAddClub)
            others.forEach { sport -> Chip("${sport.icon}  ${sportTitle(sport)}", pick == sport.apiName) { onPick(sport.apiName) } }
        }
        SportsTab.of(pick)?.takeIf { picked.leagues.size > 1 }?.let { tab -> LeagueRow(tab, picked, league, onLeague, onOrder) }
        // The page stays on the chosen day; another match day only for whoever asks for it.
        var showNext by remember(pick, league, day) { mutableStateOf(false) }
        val games = if (nextDay == null || showNext) picked.games else emptyList()
        if (showNext && nextDay != null) Text(stringResource(Res.string.sports_next_match_day, DayName.format(nextDay)), fontSize = 13.5.sp, color = Quiet, modifier = Modifier.padding(top = 8.dp))
        val club = SportsClubs.of(pick, clubs) != null
        if (games.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                if (!loading) com.nuvio.app.core.ui.AlucardAsleep(height = 130.dp)
                Text(
                    stringResource(if (loading) Res.string.sports_looking else if (club) Res.string.sports_club_no_games else Res.string.sports_no_games),
                    fontSize = 15.sp, color = Quiet,
                )
                if (nextDay != null && !loading) Chip(stringResource(Res.string.sports_next_match_day, DayName.format(nextDay)), true) { showNext = true }
            }
            return@Column
        }
        val byClub = remember(games, club) { if (club) clubSections(games) else emptyList() }
        val blocks = remember(games, top, club) { if (club) emptyList() else sportBlocks(games, top) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            fun leagues(group: String, leagues: List<Pair<String, List<SportsEvent>>>) = leagues.forEach { (league, own) ->
                // "NBA" under "NBA" would only say it twice.
                if (!league.equals(group, ignoreCase = true)) item(key = "league:$group:$league:${own.first().id}", span = { GridItemSpan(maxLineSpan) }) {
                    Text(league, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Quiet, modifier = Modifier.padding(top = 6.dp))
                }
                items(own, key = { it.id }) { game -> GameTile(game, hideScores) { onOpen(game.id) } }
            }
            fun title(key: String, live: Boolean = false, text: @Composable () -> String) = item(key = key, span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (live) Box(Modifier.size(9.dp).background(LiveRed, CircleShape))
                    Text(text(), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont, color = Bright)
                }
            }
            byClub.forEach { (state, days) ->
                title("state:$state", live = state == GameState.LIVE) { stringResource(state.title) }
                leagues("$state", days)
            }
            blocks.forEach { block ->
                val key = block.tab?.key ?: block.sport?.apiName.orEmpty()
                // Behind a sport's own button its name stands there already.
                if (pick == null) title("sport:$key") {
                    block.tab?.let { "${it.icon}  ${tabTitle(it)}" } ?: block.sport?.let { "${it.icon}  ${sportTitle(it)}" }.orEmpty()
                }
                leagues(key, block.leagues)
            }
        }
    }
}

private val DayName: DateTimeFormatter get() = DateTimeFormatter.ofPattern("EEEE, d. MMMM", java.util.Locale.getDefault())

@Composable
private fun tabTitle(tab: SportsTab): String = when (tab) {
    SportsTab.FOOTBALL -> stringResource(Res.string.sports_tab_football)
    SportsTab.EUROPE -> stringResource(Res.string.sports_tab_europe)
    SportsTab.NFL -> "NFL"
    SportsTab.NBA -> "NBA"
}

@Composable
private fun Chip(label: String, on: Boolean, modifier: Modifier = Modifier, logo: String? = null, onClick: () -> Unit) {
    Row(
        modifier.clip(CircleShape).background(if (on) Bright else Color.Transparent).border(1.dp, if (on) Bright else Color(0xFF2C2C31), CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (!logo.isNullOrBlank()) AsyncImage(logo, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, maxLines = 1, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = if (on) Color(0xFF101012) else Color(0xFFC9C9CF))
    }
}

/** A tab's leagues; the well known ones can be pulled to where they belong. */
@Composable
private fun LeagueRow(tab: SportsTab, picked: SportsPick, league: String?, onLeague: (String?) -> Unit, onOrder: (List<String>) -> Unit) {
    val own by rememberUpdatedState(picked.leagues.map { it.id }.filter { it in tab.ids })
    val save by rememberUpdatedState(onOrder)
    var held by remember(tab) { mutableStateOf<String?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(stringResource(Res.string.sports_all), league == null) { onLeague(null) }
        picked.leagues.forEach { one ->
            key(one.id) {
                val pull = if (one.id !in own || own.size < 2) Modifier else Modifier.pointerInput(one.id) {
                    val step = 64.dp.toPx()
                    var moved = 0f
                    detectDragGestures(onDragStart = { held = one.id; moved = 0f }, onDragEnd = { held = null }, onDragCancel = { held = null }) { change, amount ->
                        change.consume()
                        moved += amount.x
                        val by = if (moved > step) 1 else if (moved < -step) -1 else 0
                        if (by != 0) {
                            moved = 0f
                            val from = own.indexOf(one.id)
                            if (from >= 0 && from + by in own.indices) save(own.toMutableList().apply { add(from + by, removeAt(from)) })
                        }
                    }
                }
                val count = picked.counts[one.id] ?: 0
                Chip(one.shortName + if (count > 0) " · $count" else "", league == one.id || held == one.id, pull) { onLeague(one.id) }
            }
        }
        if (own.size > 1) Text(stringResource(Res.string.sports_move_hint), fontSize = 12.sp, color = Color(0xFF6E6E76), modifier = Modifier.padding(start = 6.dp))
    }
}

/** Your clubs: find one, add it, take it off again. */
@Composable
internal fun SportsClubsDialog(clubs: List<PinnedTeam>, onClubs: (List<PinnedTeam>) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<SportsTeamSearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        if (query.isBlank()) { found = emptyList(); searching = false; return@LaunchedEffect }
        searching = true
        delay(250)
        found = runCatching { SportsRepository.searchTeams(query.trim(), limit = 12) }.getOrDefault(emptyList())
        searching = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1B1F),
        title = { Text(stringResource(Res.string.sports_your_clubs), color = Bright) },
        text = {
            Column(Modifier.width(440.dp).heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                clubs.forEach { club -> ClubRow(club.name, club.badgeUrl, null, "✕") { onClubs(clubs - club) } }
                OutlinedTextField(
                    query, { query = it }, placeholder = { Text(stringResource(Res.string.sports_find_club)) }, singleLine = true,
                    trailingIcon = if (searching) ({ CircularProgressIndicator(Modifier.size(16.dp), color = Quiet, strokeWidth = 2.dp) }) else null,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
                found.filter { hit -> clubs.none { it.id == hit.team.id } }.forEach { hit ->
                    ClubRow(hit.team.name, hit.team.badgeUrl, hit.leagueName, "＋") {
                        onClubs(clubs + PinnedTeam(hit.team.id, hit.team.name, hit.team.badgeUrl))
                        query = ""
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_done), color = Bright) } },
    )
}

@Composable
private fun ClubRow(name: String, badge: String?, league: String?, sign: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TeamMark(name, badge, sportsTeamColor(name, null, null), 28.dp)
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, color = Bright, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (league != null) Text(league, fontSize = 12.sp, color = Quiet, maxLines = 1)
        }
        Text(sign, fontSize = 17.sp, color = Quiet)
    }
}

private val Clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun GameTile(event: SportsEvent, hideScores: Boolean, onOpen: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scores = !hideScores && event.hasScore && (event.isLive || event.isFinished)
    Row(
        Modifier.fillMaxWidth().height(86.dp).alpha(if (event.isFinished) 0.72f else 1f).clip(RoundedCornerShape(16.dp))
            .background(if (hovered) CardHover else Card).clickable(interactionSource = interaction, indication = null, onClick = onOpen)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (event.homeTeam != null && event.awayTeam != null) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                TeamLine(event.homeTeam, event.homeBadge, event.homeScore.takeIf { scores }, ahead = (event.homeScore ?: 0) >= (event.awayScore ?: 0))
                TeamLine(event.awayTeam, event.awayBadge, event.awayScore.takeIf { scores }, ahead = (event.awayScore ?: 0) >= (event.homeScore ?: 0))
            }
        } else {
            Text(event.title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Bright, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.width(1.dp).fillMaxHeight(0.55f).background(Color(0x1FFFFFFF)))
        Box(Modifier.width(58.dp), contentAlignment = Alignment.Center) {
            val start = event.startEpochMs?.let { Clock.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }
            when {
                event.isLive -> Text(event.status?.substringBefore(' ')?.takeIf { it.isNotBlank() && it.length <= 7 } ?: "Live", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = LiveRed, maxLines = 1)
                event.isFinished -> Text(stringResource(Res.string.sports_finished), fontSize = 12.5.sp, color = Quiet)
                else -> Text(start ?: stringResource(Res.string.sports_soon), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Bright)
            }
        }
    }
}

@Composable
private fun TeamLine(name: String, badge: String?, score: Int?, ahead: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        TeamMark(name, badge, sportsTeamColor(name, null, null), 25.dp)
        Text(name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Bright, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (score != null) Text("$score", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (ahead) Bright else Quiet)
    }
}

@Composable
internal fun sportTitle(sport: SportCategory): String =
    stringArrayResource(Res.array.sport_titles).getOrElse(SportsCatalog.sports.indexOf(sport)) { sport.label }

/** Everything the app knows, by sport; only the well known leagues are on from the start. */
@Composable
internal fun SportsCategoriesDialog(changes: Set<String>, onChanges: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1B1F),
        title = { Text(stringResource(Res.string.sports_show_hide), color = Bright) },
        text = {
            Column(Modifier.width(440.dp).heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                SportsCatalog.sports.forEach { sport ->
                    val leagues = SportsCatalog.leaguesForSport(sport.apiName)
                    val folded = open != sport.apiName
                    ToggleRow("${sport.icon}  ${sportTitle(sport)}", leagues.any { SportsLeagueChoice.shown(it.id, changes) }, 15.5f, leading = {
                        if (leagues.size > 1) Icon(if (folded) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Quiet, modifier = Modifier.size(20.dp))
                        else Spacer(Modifier.size(20.dp))
                    }, onOpen = { if (leagues.size > 1) open = sport.apiName.takeIf { folded } }) { on ->
                        // On brings a sport's best known league back, not a dozen college ones with it.
                        onChanges(if (on) SportsLeagueChoice.set(leagues.first().id, true, changes) else leagues.fold(changes) { all, league -> SportsLeagueChoice.set(league.id, false, all) })
                    }
                    if (!folded) leagues.forEach { league ->
                        ToggleRow(league.name, SportsLeagueChoice.shown(league.id, changes), 13.5f, leading = { Spacer(Modifier.width(44.dp)) }) { onChanges(SportsLeagueChoice.set(league.id, it, changes)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_done), color = Bright) } },
    )
}

@Composable
private fun ToggleRow(
    label: String,
    on: Boolean,
    size: Float,
    leading: @Composable () -> Unit,
    onOpen: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { if (onOpen != null) onOpen() else onChange(!on) }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading()
        Text(label, Modifier.weight(1f), fontSize = size.sp, color = if (on) Bright else Quiet)
        Switch(
            checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF101012), checkedTrackColor = Bright, uncheckedThumbColor = Quiet, uncheckedTrackColor = Color(0xFF26262A)),
        )
    }
}
