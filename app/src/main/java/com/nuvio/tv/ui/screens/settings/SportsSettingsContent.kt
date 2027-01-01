package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.ChannelLink
import com.nuvio.tv.livetv.sports.ChannelRegions
import com.nuvio.tv.livetv.sports.League
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEntryPoint
import com.nuvio.tv.livetv.sports.SportsScoreDelay
import com.nuvio.tv.livetv.sports.SportsAutoplay
import com.nuvio.tv.livetv.sports.SportsAutoplayMode
import com.nuvio.tv.livetv.sports.SportsSettings
import com.nuvio.tv.livetv.sports.SportsViewModel
import com.nuvio.tv.livetv.ui.LiveDialog
import com.nuvio.tv.livetv.ui.LiveFocusRow
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.livetv.ui.MenuItem
import com.nuvio.tv.livetv.ui.focusedTextColor
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay

private val REMIND_TIMES = listOf(0, 5, 10, 15, 30, 60)

private fun remindLabel(m: Int): String = if (m <= 0) tr("When it starts") else tr("{0} minutes before", m)

/** Sports, in Nuvio's settings (next to Live TV). */
@Composable
fun SportsSettingsContent(
    onOpenTeams: () -> Unit = {},
    initialFocusRequester: FocusRequester? = null
) {
    val context = LocalContext.current
    val store = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java).sportsSettingsStore()
    }
    val state by store.state.collectAsStateWithLifecycle()
    if (!state.loaded) {
        Box(Modifier.fillMaxSize())
        return
    }
    // The Sports page off with Scoring Alerts off too: nothing Sports is running, so this stays
    // a lightweight settings page (no SportsViewModel / SportsRepository). Scoring Alerts can
    // still be switched on by itself here; once on, the full page is shown (the alerts keep the
    // Sports score updates active even while the Sports page itself is off).
    if (!state.settings.showInSidebar && !state.settings.scoringAlerts) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            SettingsDetailHeader(
                title = tr("Sports"),
                subtitle = tr("Scores and schedules, and which of your channels show each game")
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
            ) {
                item(key = "off") {
                    SettingsGroupCard {
                        SettingsActionRow(
                            title = tr("Sports Is Turned Off"),
                            subtitle = tr("The Sports page, game reminders and scores on the info bar are off. It's switched on and off in Settings → Menu & Features."),
                            value = tr("Turn On"),
                            onClick = { store.updateSettings { it.copy(showInSidebar = true) } },
                            modifier = if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
                        )
                    }
                }
                item(key = "alerts") {
                    SettingsGroupCard(title = tr("Scoring Alerts")) {
                        SettingsToggleRow(
                            tr("Scoring Alerts for My Teams"),
                            "A small card in the corner when one of your teams scores, and the final score when the game ends, wherever you are in the app. Works with the Sports page off; on keeps Sports score updates running",
                            false,
                            { store.updateSettings { it.copy(scoringAlerts = true) } }
                        )
                    }
                }
            }
        }
        return
    }
    SportsSettingsContentActive(onOpenTeams, initialFocusRequester, viewModel = hiltViewModel())
}

@Composable
private fun SportsSettingsContentActive(
    onOpenTeams: () -> Unit = {},
    initialFocusRequester: FocusRequester? = null,
    viewModel: SportsViewModel = hiltViewModel()
) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val f by viewModel.follows.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }
    fun update(t: (SportsSettings) -> SportsSettings) = viewModel.repo.updateSettings(t)
    val region = SportsCatalog.regionOf(s)
    val shownCount = SportsCatalog.all.count { SportsCatalog.shown(it, s) }
    val links = s.networkChannels.size + s.teamChannels.size + s.leagueChannels.size + s.eventChannels.size
    val fixes = links + s.blocked.size

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = tr("Sports"),
            subtitle = tr("Scores and schedules, and which of your channels show each game")
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            if (!s.showInSidebar) item(key = "off") {
                SettingsGroupCard {
                    SettingsActionRow(
                        title = tr("Sports Is Turned Off"),
                        subtitle = tr("The Sports page, game reminders and scores on the info bar are off. It's switched on and off in Settings → Menu & Features."),
                        value = tr("Turn On"),
                        onClick = { update { it.copy(showInSidebar = true) } }
                    )
                }
            }
            item(key = "teams") {
                SettingsGroupCard(title = tr("Your Teams")) {
                    val names = (f.teams.map { it.name } + f.pins.mapNotNull { SportsCatalog.league(it)?.name } + f.words.map { "\"$it\"" })
                    SettingsActionRow(
                        title = tr("Teams and Leagues I Follow"),
                        subtitle = if (names.isEmpty()) tr("Nothing yet. Follow teams and leagues to see them on My Sports.")
                        else names.take(6).joinToString(", ") + if (names.size > 6) tr(" and {0} more", names.size - 6) else "",
                        value = if (names.isEmpty()) null else names.size.toString(),
                        leadingIcon = Icons.Default.Star,
                        onClick = onOpenTeams,
                        modifier = if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
                    )
                    SettingsActionRow(
                        title = tr("Arrange My Sports"),
                        subtitle = tr("The order of your teams' and leagues' rows on My Sports"),
                        leadingIcon = Icons.Default.Tune,
                        onClick = { com.nuvio.tv.livetv.sports.SportsLaunch.openArrange(); onOpenTeams() }
                    )
                    SettingsActionRow(
                        title = tr("Your Region"),
                        subtitle = tr("All Events shows your region's leagues, plus anything you follow"),
                        value = SportsCatalog.regionName(region) + if (s.region.isBlank()) tr(" (this TV)") else "",
                        leadingIcon = Icons.Default.Public,
                        onClick = { dialog = "region" }
                    )
                }
            }
            item(key = "watching") {
                SettingsGroupCard(title = tr("Watching")) {
                    SettingsToggleRow(
                        tr("Hide Scores"),
                        "For when you're watching on catch-up or later. Games show who's playing and when, but not the score",
                        s.hideScores,
                        { update { it.copy(hideScores = !it.hideScores) } }
                    )
                    if (!s.hideScores) {
                        SettingsActionRow(
                            title = tr("Score Delay"),
                            subtitle = tr("IPTV runs behind the live game. Scores, game clocks, results and scoring alerts wait this long so they don't show before you see it"),
                            value = SportsScoreDelay.label(s.scoreDelaySeconds),
                            leadingIcon = Icons.Default.Timer,
                            onClick = { dialog = "scoreDelay" }
                        )
                    }
                    SettingsToggleRow(
                        tr("Score on the Info Bar"),
                        "Shows the live score on Live TV's info bar while you watch a game",
                        s.scoreOnInfoBar,
                        { update { it.copy(scoreOnInfoBar = !it.scoreOnInfoBar) } }
                    )
                    if (s.scoreOnInfoBar) {
                        SettingsToggleRow(
                            tr("Game Card on the Info Panel"),
                            "Shows the game's card in the top right corner when you press OK while watching. Off: only the small score on the info bar",
                            s.cornerCard,
                            { update { it.copy(cornerCard = !it.cornerCard) } }
                        )
                    }
                    SettingsToggleRow(
                        tr("Pinned Scoreboards"),
                        "Pin up to 3 live games (from the info bar or a game's page) and their scores stay in the top-left corner while you watch. Off: the pin button is hidden",
                        s.pinnedScores,
                        { update { it.copy(pinnedScores = !it.pinnedScores) } }
                    )
                    SettingsToggleRow(
                        tr("Video Window in Sports"),
                        "Games play in a window on the Sports page while you browse. Off: games open full screen, and the page uses the whole width",
                        s.videoWindow,
                        { update { it.copy(videoWindow = !it.videoWindow) } }
                    )
                    SettingsToggleRow(
                        tr("Only Games on My Channels"),
                        "Shows only games carried by a channel from your Live TV playlists (matched in the guide, not by stream source). Games of teams you follow always show",
                        s.onlyOnMyChannels,
                        { update { it.copy(onlyOnMyChannels = !it.onlyOnMyChannels) } }
                    )
                    SettingsToggleRow(
                        tr("Best Channel First"),
                        "Puts 4K and FHD channels at the top of each game's list, then the rest",
                        s.bestChannelFirst,
                        { update { it.copy(bestChannelFirst = !it.bestChannelFirst) } }
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.iptv_sports_autoplay),
                        subtitle = stringResource(R.string.iptv_sports_autoplay_hint),
                        value = stringResource(s.gameAutoplay.titleResource()),
                        onClick = { dialog = "gameAutoplay" },
                    )
                    if (s.gameAutoplay == SportsAutoplayMode.CHECK) {
                        SettingsActionRow(
                            title = stringResource(R.string.iptv_sports_autoplay_limit),
                            subtitle = stringResource(R.string.iptv_sports_autoplay_limit_hint),
                            value = s.gameAutoplayChecks.toString(),
                            onClick = { dialog = "gameAutoplayChecks" },
                        )
                    }

                }
            }
            item(key = "reminders") {
                SettingsGroupCard(title = tr("Reminders")) {
                    if ((f.teams.isNotEmpty() || f.leagues.isNotEmpty()) && !s.scoringAlerts) {
                        SettingsActionRow(
                            title = tr("Goal Alerts Are Off"),
                            subtitle = tr("You follow teams or leagues but won't get a card when they score."),
                            value = tr("Turn On"),
                            leadingIcon = Icons.Default.Notifications,
                            onClick = { update { it.copy(scoringAlerts = true) } }
                        )
                    }
                    if (s.scoringAlerts && s.hideScores) {
                        SettingsActionRow(
                            title = tr("Goal Cards Are Hidden"),
                            subtitle = tr("Hide Scores is on, so scoring alerts can't appear."),
                            value = tr("Show"),
                            leadingIcon = Icons.Default.Notifications,
                            onClick = { update { it.copy(hideScores = false) } }
                        )
                    }
                    SettingsToggleRow(
                        tr("Remind Me About My Teams"),
                        "A message before your teams play, with a button to watch. Games you set a reminder on are always reminded",
                        s.remindMyTeams,
                        { update { it.copy(remindMyTeams = !it.remindMyTeams) } }
                    )
                    SettingsActionRow(
                        title = tr("How Early"),
                        subtitle = tr("When the reminder comes up"),
                        value = remindLabel(s.remindMinutes),
                        leadingIcon = Icons.Default.Notifications,
                        onClick = { dialog = "remind" }
                    )
                    SettingsToggleRow(
                        tr("Switch to the Game Automatically"),
                        "When a reminder goes off, Nuvio switches to the game a minute before it starts (with 10 seconds to cancel). Only while Nuvio is open. Each game's own choice on its page comes first",
                        s.autoSwitch,
                        { update { it.copy(autoSwitch = !it.autoSwitch) } }
                    )
                    SettingsToggleRow(
                        tr("Scoring Alerts for My Teams"),
                        "A small card in the corner when one of your teams scores, and the final score when the game ends, wherever you are in the app",
                        s.scoringAlerts,
                        { update { it.copy(scoringAlerts = !it.scoringAlerts) } }
                    )
                    SettingsToggleRow(
                        tr("OK Shows a Game's Channels"),
                        tr("OK on a game shows all its channels, hold OK to watch it in the video window. Off: the other way round"),
                        s.tapOpensGameInfo,
                        { update { it.copy(tapOpensGameInfo = !it.tapOpensGameInfo) } }
                    )
                }
            }
            item(key = "channels") {
                SettingsGroupCard(title = tr("Channels")) {
                    SettingsActionRow(
                        title = tr("Find Channels Again"),
                        subtitle = tr("Looks through your channels and guide for today's games now"),
                        leadingIcon = Icons.Default.Refresh,
                        onClick = { viewModel.repo.refreshNow(); LiveTvNotice.show("Updating Sports…") }
                    )
                    SettingsActionRow(
                        title = tr("Channels From"),
                        subtitle = tr("Each game lists only this region's (or language's) channels, with the others one click away. Also on each game's page"),
                        value = ChannelRegions.shortName(s.channelRegion),
                        leadingIcon = Icons.Default.Public,
                        onClick = { dialog = "channelRegion" }
                    )
                    SettingsActionRow(
                        title = tr("Search for games in"),
                        subtitle = tr("Which of your Live TV logins and lists Sports looks through. Channels you picked yourself always count."),
                        value = if (s.sourcesOff.isEmpty()) tr("All") else tr("{0} left out", s.sourcesOff.size),
                        leadingIcon = Icons.Default.LiveTv,
                        onClick = { dialog = "sources" }
                    )
                    SettingsActionRow(
                        title = tr("Preferred Channel Groups"),
                        subtitle = tr("Channels in these groups go to the top of every game's list (your UK sports channels, say). Without any, channels from your region come first"),
                        value = if (s.preferredGroups.isEmpty()) tr("None") else s.preferredGroups.size.toString(),
                        leadingIcon = Icons.Default.Star,
                        onClick = { dialog = "groups" }
                    )
                    SettingsActionRow(
                        title = tr("Your Channel Links"),
                        subtitle = tr("Channels you picked with Fix Channel for a network, a team, a league or one game. See them, or remove one"),
                        value = if (links == 0) tr("None") else links.toString(),
                        leadingIcon = Icons.Default.LiveTv,
                        onClick = { dialog = "links" }
                    )
                    SettingsActionRow(
                        title = tr("Forget My Channel Fixes"),
                        subtitle = tr("All channels you picked (or took off) with Fix Channel, including the ones used for whole networks"),
                        value = if (fixes == 0) "None" else fixes.toString(),
                        leadingIcon = Icons.Default.Refresh,
                        enabled = fixes > 0,
                        onClick = { dialog = "clear" }
                    )
                }
            }
            item(key = "about") {
                Text(
                    text = "Scores, schedules, team logos and colors come from ESPN's free public feed and FotMob's league data through our sports data service. Some event dates come from sporting-events.org" +
                        (if (SportsCatalog.SHARED_DATA_ENABLED) ", and wrestling/boxing schedules from WWE, AEW, TNA and boxing sources" else "") +
                        ". Darts, snooker, rugby and other sports they don't cover are found in your own TV guide.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary,
                    modifier = Modifier.padding(start = NuvioTheme.spacing.lg, end = NuvioTheme.spacing.lg)
                )
            }
        }
    }

    val close: () -> Unit = { dialog = null }
    when (dialog) {
        "gameAutoplay" -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.iptv_sports_autoplay),
            options = SportsAutoplayMode.entries.map { mode ->
                val description = when (mode) {
                    SportsAutoplayMode.OFF -> R.string.iptv_sports_autoplay_off_hint
                    SportsAutoplayMode.IMMEDIATE -> R.string.iptv_sports_autoplay_immediate_hint
                    SportsAutoplayMode.CHECK -> R.string.iptv_sports_autoplay_check_hint
                }
                SettingsPickerOption(mode, stringResource(mode.titleResource()), description = stringResource(description))
            },
            selectedValue = s.gameAutoplay,
            onOptionSelected = { mode -> update { it.copy(gameAutoplayChoice = mode) }; dialog = null },
            onDismiss = { dialog = null },
        )
        "gameAutoplayChecks" -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.iptv_sports_autoplay_limit),
            options = SportsAutoplay.checkChoices.map { SettingsPickerOption(it, it.toString()) },
            selectedValue = s.gameAutoplayChecks,
            onOptionSelected = { count -> update { it.copy(gameAutoplayChecks = count) }; dialog = null },
            onDismiss = { dialog = null },
        )
        "region" -> SettingsSingleChoiceDialog(
            title = tr("Your region"),
            options = listOf(SettingsPickerOption("", "Same as this TV (${SportsCatalog.regionName(SportsCatalog.deviceRegion())})")) +
                SportsCatalog.regions.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = s.region,
            onOptionSelected = { v -> update { it.copy(region = v) }; close() },
            onDismiss = close
        )
        "channelRegion" -> SettingsSingleChoiceDialog(
            title = tr("Channels from"),
            options = ChannelRegions.all.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = s.channelRegion,
            onOptionSelected = { v -> update { it.copy(channelRegion = v) }; close() },
            onDismiss = close
        )
        "scoreDelay" -> SettingsSingleChoiceDialog(
            title = tr("Score Delay"),
            options = SportsScoreDelay.CHOICES.map { SettingsPickerOption(it, SportsScoreDelay.label(it)) },
            selectedValue = s.scoreDelaySeconds,
            onOptionSelected = { v -> update { it.copy(scoreDelaySeconds = v) }; close() },
            onDismiss = close
        )
        "remind" -> SettingsSingleChoiceDialog(
            title = tr("Remind me"),
            options = REMIND_TIMES.map { SettingsPickerOption(it, remindLabel(it)) },
            selectedValue = s.remindMinutes,
            onOptionSelected = { v -> update { it.copy(remindMinutes = v) }; close() },
            onDismiss = close
        )
        "sources" -> SourcesDialog(
            viewModel = viewModel,
            off = s.sourcesOff,
            onToggle = { id -> update { cur -> cur.copy(sourcesOff = if (id in cur.sourcesOff) cur.sourcesOff - id else cur.sourcesOff + id) } },
            onDismiss = close
        )
        "groups" -> GroupsDialog(
            viewModel = viewModel,
            chosen = s.preferredGroups,
            onToggle = { g ->
                val key = g.lowercase().trim()
                update { cur -> cur.copy(preferredGroups = if (key in cur.preferredGroups) cur.preferredGroups - key else cur.preferredGroups + key) }
            },
            onDismiss = close
        )
        "leagues" -> LeaguesDialog(s, onToggle = { l -> update { cur -> SportsCatalog.toggleShown(l, cur) } }, onDismiss = close)
        "links" -> LinksDialog(s, viewModel, onForgetAll = { dialog = "clear" }, onDismiss = close)
        "clear" -> {
            val first = remember { FocusRequester() }
            LiveDialog(onDismiss = close, width = 480.dp) {
                LiveText(tr("Forget your channel fixes?"), size = 20.sp, weight = FontWeight.Bold)
                LiveText(
                    tr("Sports goes back to finding channels by itself. Your teams and settings stay."),
                    color = NuvioTheme.colors.TextSecondary, size = 13.sp, maxLines = 3
                )
                Spacer(Modifier.height(12.dp))
                MenuItem(tr("Forget Them")) { viewModel.repo.clearFixes(); close() }
                MenuItem(tr("Cancel"), Modifier.focusRequester(first)) { close() }
            }
            LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
        }
    }
}

@Composable
private fun LeaguesDialog(s: SportsSettings, onToggle: (League) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val leagues = remember(s.region) { SportsCatalog.ordered(s) }
    LiveDialog(onDismiss = onDismiss, width = 620.dp) {
        LiveText(tr("Leagues on the Sports page"), size = 20.sp, weight = FontWeight.Bold)
        LiveText(
            tr("OK turns one on or off. Leagues you follow a team in always show."),
            color = NuvioTheme.colors.TextSecondary, size = 13.sp
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(leagues, key = { it.id }) { l ->
                val on = SportsCatalog.shown(l, s)
                LiveFocusRow(
                    modifier = (if (l == leagues.first()) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    onClick = { onToggle(l) }
                ) { focused ->
                    LiveText(if (on) "✓" else " ", color = focusedTextColor(focused), size = 16.sp, weight = FontWeight.Bold)
                    LiveText("${l.sport.icon}  ${l.name}", color = focusedTextColor(focused), size = 15.sp, modifier = Modifier.weight(1f))
                    LiveText(
                        if (l.guideOnly) tr("From your guide") else l.sport.label,
                        color = if (focused) focusedTextColor(true) else NuvioTheme.colors.TextSecondary, size = 12.sp
                    )
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
}

/** Your channel groups (most channels first, sports-looking ones at the top); OK ticks one. */
@Composable
private fun GroupsDialog(viewModel: SportsViewModel, chosen: Set<String>, onToggle: (String) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val groups = remember {
        viewModel.repo.channelsForPicker()
            .filter { it.group.isNotBlank() }
            .groupingBy { it.group }.eachCount()
            .entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.key.contains("sport", ignoreCase = true) }
                    .thenBy { it.key.lowercase() }
            )
            .map { it.key to it.value }
    }
    LiveDialog(onDismiss = onDismiss, width = 620.dp) {
        LiveText(tr("Preferred channel groups"), size = 20.sp, weight = FontWeight.Bold)
        LiveText(
            tr("OK ticks a group. Its channels go to the top of each game's list, above channels from elsewhere. Channels you picked with Fix Channel still come first."),
            color = NuvioTheme.colors.TextSecondary, size = 13.sp, maxLines = 3
        )
        Spacer(Modifier.height(10.dp))
        if (groups.isEmpty()) LiveText(tr("No channel groups yet. Add a playlist in Live TV first."), color = NuvioTheme.colors.TextSecondary, size = 13.sp)
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(groups, key = { it.first }) { (g, n) ->
                val on = g.lowercase().trim() in chosen
                LiveFocusRow(
                    modifier = (if (g == groups.first().first) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    onClick = { onToggle(g) }
                ) { focused ->
                    LiveText(if (on) "✓" else " ", color = focusedTextColor(focused), size = 16.sp, weight = FontWeight.Bold)
                    LiveText(g, color = focusedTextColor(focused), size = 15.sp, modifier = Modifier.weight(1f))
                    LiveText("$n", color = if (focused) focusedTextColor(true) else NuvioTheme.colors.TextSecondary, size = 12.sp)
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
}

/** Your logins and lists, each with a tick: does Sports look for games in it? */
@Composable
private fun SourcesDialog(viewModel: SportsViewModel, off: Set<String>, onToggle: (String) -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val sources = remember {
        viewModel.repo.channelsForPicker().groupingBy { it.sourceId to it.sourceName }.eachCount().entries.sortedByDescending { it.value }.map { Triple(it.key.first, it.key.second, it.value) }
    }
    LiveDialog(onDismiss = onDismiss, width = 620.dp) {
        LiveText(tr("Search for games in"), size = 20.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        if (sources.isEmpty()) LiveText(tr("No channel groups yet. Add a playlist in Live TV first."), color = NuvioTheme.colors.TextSecondary, size = 13.sp)
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(sources, key = { it.first }) { (id, name, count) ->
                LiveFocusRow(
                    modifier = (if (id == sources.first().first) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                    onClick = { onToggle(id) }
                ) { focused ->
                    LiveText(if (id in off) " " else "✓", color = focusedTextColor(focused), size = 16.sp, weight = FontWeight.Bold)
                    LiveText(name, color = focusedTextColor(focused), size = 15.sp, modifier = Modifier.weight(1f))
                    LiveText("$count", color = if (focused) focusedTextColor(true) else NuvioTheme.colors.TextSecondary, size = 12.sp)
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
}

/** Your channel links, by kind; OK removes one. */
@Composable
private fun LinksDialog(s: SportsSettings, viewModel: SportsViewModel, onForgetAll: () -> Unit, onDismiss: () -> Unit) {
    val links = remember(s.networkChannels, s.teamChannels, s.leagueChannels, s.eventChannels) { viewModel.repo.channelLinks() }
    val requesters = remember(links) { links.map { FocusRequester() } }
    val forgetAll = remember { FocusRequester() }
    // Where focus goes after a removal (the row that took its place), or -1 on opening.
    var focusAt by remember { mutableStateOf(-1) }
    LiveDialog(onDismiss = onDismiss, width = 620.dp) {
        LiveText(tr("Your channel links"), size = 20.sp, weight = FontWeight.Bold)
        LiveText(
            tr("OK removes a link. Its games go back to finding their channel by themselves."),
            color = NuvioTheme.colors.TextSecondary, size = 13.sp, maxLines = 2
        )
        Spacer(Modifier.height(10.dp))
        if (links.isEmpty()) LiveText(
            tr("No links yet. On a game, hold OK → Fix Channel, pick the right channel, then choose a network or a team to keep using it."),
            color = NuvioTheme.colors.TextSecondary, size = 13.sp, maxLines = 3
        )
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            links.forEachIndexed { i, l ->
                if (i == 0 || links[i - 1].kind != l.kind) item(key = "h:" + l.kind.name) {
                    LiveText(
                        l.kind.heading.uppercase(), color = NuvioTheme.colors.TextSecondary, size = 11.sp, weight = FontWeight.Bold,
                        modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp, bottom = 4.dp)
                    )
                }
                item(key = l.kind.name + ":" + l.key) {
                    LiveFocusRow(
                        modifier = Modifier.focusRequester(requesters[i]).fillMaxWidth(),
                        onClick = {
                            viewModel.repo.removeLink(l)
                            LiveTvNotice.show("Removed: ${l.label}")
                            focusAt = i
                        }
                    ) { focused ->
                        LiveText(l.label, color = focusedTextColor(focused), size = 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        LiveText(
                            l.channelName ?: tr("Channel no longer in your playlists"),
                            color = if (focused) focusedTextColor(true) else NuvioTheme.colors.TextSecondary, size = 12.sp, maxLines = 1
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        MenuItem(tr("Forget All Channel Fixes"), Modifier.focusRequester(forgetAll)) { onForgetAll() }
    }
    LaunchedEffect(links) {
        delay(80)
        val target = when {
            links.isEmpty() -> forgetAll
            focusAt < 0 -> requesters.first()
            else -> requesters[focusAt.coerceAtMost(links.size - 1)]
        }
        runCatching { target.requestFocus() }
    }
}

private fun SportsAutoplayMode.titleResource(): Int = when (this) {
    SportsAutoplayMode.OFF -> R.string.iptv_sports_autoplay_off
    SportsAutoplayMode.IMMEDIATE -> R.string.iptv_sports_autoplay_immediate
    SportsAutoplayMode.CHECK -> R.string.iptv_sports_autoplay_check
}
