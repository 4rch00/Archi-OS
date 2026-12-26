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
private val LiveRed = Color(0xFFFF4D5E)

/** What is on a day, in the order one looks for it. */
internal enum class GameState(val title: StringResource) {
    LIVE(Res.string.sports_live_now), NEXT(Res.string.sports_coming_up), OVER(Res.string.sports_finished)
}

internal fun gameSections(events: List<SportsEvent>): List<Pair<GameState, List<Pair<String, List<SportsEvent>>>>> =
    events.groupBy { if (it.isLive) GameState.LIVE else if (it.isFinished) GameState.OVER else GameState.NEXT }.toSortedMap().map { (state, own) ->
        // The leagues in the order of the catalogue, so the big ones stand first.
        val rank = SportsCatalog.leagues.withIndex().associate { it.value.id to it.index }
        state to own.groupBy { it.leagueId ?: it.leagueName.orEmpty() }.toList()
            .sortedWith(compareBy({ rank[it.first] ?: Int.MAX_VALUE }, { it.second.first().leagueName.orEmpty() }))
            .map { (id, games) ->
                val name = SportsCatalog.leagues.firstOrNull { it.id == id }?.shortName ?: games.first().leagueName ?: "Other games"
                name to games.sortedBy { it.startEpochMs ?: Long.MAX_VALUE }
            }
    }

/** The Sports page: the day's games and nothing else. A click opens a game with its channels. */
@Composable
internal fun GamesPane(
    day: Int,
    onDay: (Int) -> Unit,
    /** The categories switched on. */
    sports: List<SportCategory>,
    selected: String?,
    onSelect: (String?) -> Unit,
    events: List<SportsEvent>,
    loading: Boolean,
    hideScores: Boolean,
    onOpen: (String) -> Unit,
    onCategories: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(Res.string.sports_title), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Bright)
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
        val present = sports.filter { sport -> events.any { it.sport == sport.apiName } }
        if (present.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(null) + present).forEach { sport ->
                    val on = selected == sport?.apiName
                    Text(
                        sport?.let { "${it.icon}  ${sportTitle(it)}" } ?: stringResource(Res.string.sports_all),
                        fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = if (on) Bright else Quiet,
                        modifier = Modifier.clip(CircleShape).background(if (on) Color(0x2EFFFFFF) else Color.Transparent)
                            .border(1.dp, if (on) Color(0xFF4A4A52) else Color(0xFF26262A), CircleShape)
                            .clickable { onSelect(sport?.apiName) }.padding(horizontal = 15.dp, vertical = 8.dp),
                    )
                }
            }
        }
        val shown = events.filter { selected == null || it.sport == selected }
        val sections = remember(shown) { gameSections(shown) }
        if (sections.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(if (loading) Res.string.sports_looking else if (sports.isEmpty()) Res.string.sports_none_on else Res.string.sports_no_games),
                    fontSize = 15.sp, color = Quiet,
                )
            }
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            sections.forEach { (state, leagues) ->
                item(key = "state:$state", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (state == GameState.LIVE) Box(Modifier.size(9.dp).background(LiveRed, CircleShape))
                        Text(stringResource(state.title), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Bright)
                    }
                }
                leagues.forEach { (league, games) ->
                    item(key = "league:$state:$league:${games.first().id}", span = { GridItemSpan(maxLineSpan) }) {
                        Text(league, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Quiet, modifier = Modifier.padding(top = 4.dp))
                    }
                    items(games, key = { "$state:${it.id}" }) { game -> GameTile(game, hideScores) { onOpen(game.id) } }
                }
            }
        }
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

/** Which sports are shown and, one step further, which of their leagues. */
@Composable
internal fun SportsCategoriesDialog(
    enabled: Set<String>,
    hiddenLeagues: Set<String>,
    onSport: (String, Boolean) -> Unit,
    onLeague: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var open by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1B1F),
        title = { Text(stringResource(Res.string.sports_show_hide), color = Bright) },
        text = {
            Column(Modifier.width(440.dp).heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                SportsCatalog.sports.forEach { sport ->
                    val on = sport.apiName in enabled
                    val leagues = SportsCatalog.leaguesForSport(sport.apiName)
                    ToggleRow("${sport.icon}  ${sportTitle(sport)}", on, 15.5f, leading = {
                        val folded = open != sport.apiName
                        if (leagues.size > 1) Icon(if (folded) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Quiet, modifier = Modifier.size(20.dp))
                        else Spacer(Modifier.size(20.dp))
                    }, onOpen = { if (leagues.size > 1) open = if (open == sport.apiName) null else sport.apiName }) { onSport(sport.apiName, it) }
                    if (open == sport.apiName) leagues.forEach { league ->
                        ToggleRow(league.name, on && league.id !in hiddenLeagues, 13.5f, leading = { Spacer(Modifier.width(44.dp)) }, enabled = on) { onLeague(league.id, it) }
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
    enabled: Boolean = true,
    onOpen: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled) { if (onOpen != null) onOpen() else onChange(!on) }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading()
        Text(label, Modifier.weight(1f), fontSize = size.sp, color = if (on) Bright else Quiet)
        Switch(
            checked = on, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF101012), checkedTrackColor = Bright, uncheckedThumbColor = Quiet, uncheckedTrackColor = Color(0xFF26262A)),
        )
    }
}
