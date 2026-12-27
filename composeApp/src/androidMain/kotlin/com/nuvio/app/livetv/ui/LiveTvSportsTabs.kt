package com.nuvio.app.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.livetv.sports.League
import com.nuvio.app.livetv.sports.Sport
import com.nuvio.app.livetv.sports.SportsCatalog
import com.nuvio.app.livetv.sports.SportsClubs
import com.nuvio.app.livetv.sports.SportsFollows
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.app.livetv.sports.SportsSettings
import com.nuvio.app.livetv.sports.SportsTab
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun sportsTabLabel(tab: SportsTab): String = when (tab) {
    SportsTab.FOOTBALL -> stringResource(Res.string.sports_tab_football)
    SportsTab.EUROPE -> stringResource(Res.string.sports_tab_europe)
    SportsTab.NFL -> "NFL"
    SportsTab.NBA -> "NBA"
}

/** What most people come for, your clubs, and whatever else you switched on. */
@Composable
internal fun SportsTabs(pick: String?, onPick: (String?) -> Unit, follows: SportsFollows, others: List<Sport>, onAddClub: () -> Unit, onLeagues: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SportsChip(stringResource(Res.string.collections_tab_all), pick == null) { onPick(null) }
        SportsTab.entries.forEach { tab -> SportsChip("${tab.icon} ${sportsTabLabel(tab)}", pick == tab.key) { onPick(tab.key) } }
        follows.teams.take(SportsClubs.SHOWN).forEach { team -> SportsChip(team.name, pick == SportsClubs.pick(team), logo = team.logo) { onPick(SportsClubs.pick(team)) } }
        SportsChip(stringResource(Res.string.sports_add_club), false, onClick = onAddClub)
        others.forEach { sport -> SportsChip("${sport.icon} ${sport.label}", pick == sport.name) { onPick(sport.name) } }
        SportsChip(stringResource(Res.string.sports_leagues_on_off), false, onClick = onLeagues)
    }
}

/** A tab's leagues. Hold one of the well known ones and pull it to where it belongs. */
@Composable
internal fun SportsLeagueRow(tab: SportsTab, leagues: List<League>, counts: Map<String, Int>, league: String?, onLeague: (String?) -> Unit, onOrder: (List<String>) -> Unit) {
    val own by rememberUpdatedState(leagues.filter { it.id in tab.ids }.map { it.id })
    val save by rememberUpdatedState(onOrder)
    var held by remember(tab) { mutableStateOf<String?>(null) }
    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SportsChip(stringResource(Res.string.collections_tab_all), league == null) { onLeague(null) }
            leagues.forEach { l ->
                key(l.id) {
                    val pull = if (l.id !in own || own.size < 2) Modifier else Modifier.pointerInput(l.id) {
                        val step = 64.dp.toPx()
                        var moved = 0f
                        detectDragGesturesAfterLongPress(onDragStart = { held = l.id; moved = 0f }, onDragEnd = { held = null }, onDragCancel = { held = null }) { change, amount ->
                            change.consume()
                            moved += amount.x
                            val by = if (moved > step) 1 else if (moved < -step) -1 else 0
                            val from = own.indexOf(l.id)
                            if (by != 0) {
                                moved = 0f
                                if (from >= 0 && from + by in own.indices) save(own.toMutableList().apply { add(from + by, removeAt(from)) })
                            }
                        }
                    }
                    val count = counts[l.id] ?: 0
                    SportsChip(l.name + if (count > 0) " · $count" else "", league == l.id || held == l.id, pull) { onLeague(l.id) }
                }
            }
        }
        if (own.size > 1) {
            Text(
                stringResource(Res.string.sports_move_hint), style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun SportsChip(label: String, selected: Boolean, modifier: Modifier = Modifier, logo: String? = null, onClick: () -> Unit) {
    Row(
        modifier.clip(CircleShape).background(if (selected) Color(0xFFF3F3F5) else Color(0x14FFFFFF)).border(1.dp, Color(0x22FFFFFF), CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (!logo.isNullOrEmpty()) AsyncImage(logo, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge, color = if (selected) Color(0xFF101012) else LocalContentColor.current)
    }
}

/** Everything the app knows; only the well known leagues are on from the start. */
@Composable
internal fun SportsLeaguesDialog(repo: SportsRepository, settings: SportsSettings, onDismiss: () -> Unit) {
    var open by remember { mutableStateOf<Sport?>(null) }
    val groups = remember { SportsCatalog.ordered(settings).groupBy { it.sport }.toList() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.sports_leagues_on_off)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                groups.forEach { (sport, leagues) ->
                    item(key = sport.name) {
                        val on = leagues.count { SportsCatalog.shown(it, settings) }
                        Row(Modifier.fillMaxWidth().clickable { open = sport.takeIf { open != it } }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text((if (open == sport) "▾  " else "▸  ") + sport.icon + "  " + sport.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            if (on > 0) Text("$on", color = LocalContentColor.current.copy(alpha = 0.6f))
                        }
                    }
                    if (open == sport) items(leagues, key = { it.id }) { l ->
                        Row(Modifier.fillMaxWidth().padding(start = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(l.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(SportsCatalog.shown(l, settings), onCheckedChange = { repo.updateSettings { s -> SportsCatalog.toggleShown(l, s) } })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_done)) } },
    )
}
