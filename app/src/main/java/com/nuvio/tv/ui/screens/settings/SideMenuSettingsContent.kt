package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.calendar.CalendarEntryPoint
import com.nuvio.tv.livetv.calendar.SideMenuPages
import com.nuvio.tv.domain.model.DiscoverLocation
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.SportsEntryPoint
import com.nuvio.tv.livetv.ui.focusedTextColor
import com.nuvio.tv.livetv.ui.liveCellColors
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/** One page's row in Menu & Features: a switch, or a choice when [value] is set. */
private data class PageRow(val title: String, val subtitle: String, val on: Boolean, val value: String? = null, val onClick: () -> Unit)

/**
 * Settings → Menu & Features: the one place that decides which pages are in the app (each
 * switch turns its whole feature on or off, not just its menu entry), their order in the side
 * menu, and the page the app opens on. Settings is always there, at the bottom.
 */
@Composable
fun SideMenuSettingsContent(initialFocusRequester: FocusRequester? = null) {
    val context = LocalContext.current
    val musicLabel = stringResource(R.string.music_nav_label)
    val entry = remember { EntryPointAccessors.fromApplication(context.applicationContext, CalendarEntryPoint::class.java) }
    val prefs = remember { entry.liveTvPreferences() }
    val sports = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java).sportsSettingsStore()
    }
    val calendar = remember { entry.calendarRepository() }
    val layout = remember { entry.layoutPreferences() }
    val onDemand = remember { entry.onDemandRepository() }
    val s by prefs.settings.collectAsStateWithLifecycle(initialValue = LiveTvSettings())
    val sportsSettings by sports.settings.collectAsStateWithLifecycle()
    val follows by calendar.follows.collectAsStateWithLifecycle()
    val discover by layout.discoverLocation.collectAsStateWithLifecycle(initialValue = DiscoverLocation.IN_SEARCH)
    val onDemandHas by onDemand.hasContent.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun update(t: (LiveTvSettings) -> LiveTvSettings) = scope.launch { prefs.updateSettings(t) }
    var dialog by remember { mutableStateOf<String?>(null) }

    val order = SideMenuPages.order(s.sideMenuOrder)
    val hidden = SideMenuPages.hidden(s.sideMenuHidden)
    val startRoute = com.nuvio.tv.livetv.startup.StartPage.routeFor(s, sportsSettings.showInSidebar)
    fun move(id: String, by: Int) {
        val list = order.toMutableList()
        val i = list.indexOf(id)
        val j = i + by
        if (i < 0 || j !in list.indices) return
        list.removeAt(i)
        list.add(j, id)
        update { it.copy(sideMenuOrder = list.joinToString(",")) }
    }
    fun setHidden(id: String, off: Boolean) = update {
        val now = SideMenuPages.hidden(it.sideMenuHidden)
        it.copy(sideMenuHidden = (if (off) now + id else now - id).joinToString(","))
    }

    // What each page's row says and does.
    fun rowFor(id: String): PageRow = when (id) {
        SideMenuPages.HOME -> {
            val off = id in hidden && startRoute != null
            PageRow(tr("Home"), if (startRoute == null) tr("Continue Watching, new-episode cards and your rows. To take Home off the menu, open the app on another page first (above).")
                else tr("Continue Watching, new-episode cards and your rows. Off: Home leaves the menu, and anything that would go back to Home goes to the page the app opens on."),
                !off) {
                if (!off && startRoute == null) {
                    LiveTvNotice.show("Pick another page in Open the App On first")
                    dialog = "start"
                } else setHidden(id, !off)
            }
        }
        SideMenuPages.CURIO -> PageRow(
            "Curio", "Picks and moods ranked by what you watch and rate. Off: the Curio page leaves the menu",
            id !in hidden
        ) { setHidden(id, id !in hidden) }
        SideMenuPages.SEARCH -> PageRow(tr("Search"), "Search movies, shows, channels and On Demand", id !in hidden) { setHidden(id, id !in hidden) }
        SideMenuPages.LIBRARY -> PageRow(tr("Library"), "Your saved movies and shows", id !in hidden) { setHidden(id, id !in hidden) }
        SideMenuPages.DISCOVER -> PageRow(
            tr("Discover"), "Browse by genre, network and more", discover != DiscoverLocation.OFF,
            value = when (discover) { DiscoverLocation.IN_SIDEBAR -> tr("In the menu"); DiscoverLocation.IN_SEARCH -> tr("Inside Search"); DiscoverLocation.OFF -> "Off" }
        ) { dialog = "discover" }
        SideMenuPages.CALENDAR -> {
            val mode = when { id in hidden -> "OFF"; s.calendarInMenu -> "ALWAYS"; else -> "BELL" }
            PageRow(
                tr("Calendar"),
                when (mode) {
                    "OFF" -> tr("Off: no bells on show pages, no new-episode cards on Home")
                    "ALWAYS" -> tr("Release dates of your shows and movies, bells on show pages and new-episode cards on Home")
                    else -> tr("Shows up in the menu by itself once your shows (watch history, Library or a bell) have episodes coming")
                },
                mode != "OFF",
                value = when (mode) { "OFF" -> "Off"; "ALWAYS" -> tr("Always in the menu"); else -> "Automatic" }
            ) { dialog = "calendar" }
        }
        SideMenuPages.LIVE_TV -> PageRow("Live TV", "The guide, Recordings, the Live TV row on Home and channels in Search", s.showInSidebar) {
            update { it.copy(showInSidebar = !it.showInSidebar) }
        }
        SideMenuPages.SPORTS -> PageRow(tr("Sports"), "The Sports page, game reminders and scores on the info bar", sportsSettings.showInSidebar) {
            sports.updateSettings { it.copy(showInSidebar = !it.showInSidebar) }
        }
        SideMenuPages.ON_DEMAND -> {
            val mode = when { !s.onDemandEnabled -> "OFF"; s.onDemandInSidebar -> "ON"; else -> "NO_MENU" }
            PageRow(
                tr("On Demand"),
                when {
                    mode == "OFF" -> tr("Off: no On Demand page, no On Demand in Search or in the stream list")
                    mode == "NO_MENU" -> tr("Not in the menu. Your provider's movies and series still show in Search and in the stream list")
                    onDemandHas -> tr("Your provider's movies and series: the page, in Search and in the stream list")
                    else -> tr("Your provider's movies and series. Shows up once they're imported (Settings → Live TV → On Demand)")
                },
                mode != "OFF",
                value = when (mode) { "OFF" -> "Off"; "NO_MENU" -> tr("Off the menu only"); else -> "On" }
            ) { dialog = "on_demand" }
        }
        SideMenuPages.RECORDINGS -> PageRow(
            tr("Recordings"),
            if (s.recordingsInSidebar) tr("In the menu once anything is recorded or set to record. Always in Live TV too (● by the guide's ⚙)")
            else tr("Off the menu only: recording still works, and Recordings is always in Live TV (● by the guide's ⚙)"),
            s.recordingsInSidebar
        ) { update { it.copy(recordingsInSidebar = !it.recordingsInSidebar) } }
        SideMenuPages.YOUTUBE -> PageRow(
            "OneTube",
            "The OneTube YouTube section: Home, subscriptions, search, playlists and playback",
            id !in hidden
        ) { setHidden(id, id !in hidden) }
        SideMenuPages.MUSIC -> PageRow(
            musicLabel,
            "YouTube Music browsing, playback, lyrics, downloads, library and party",
            id !in hidden
        ) { setHidden(id, id !in hidden) }
        SideMenuPages.MY_TV -> PageRow("My TV", "The TV's own inputs (HDMI, antenna) and the installed apps", id !in hidden) { setHidden(id, id !in hidden) }
        SideMenuPages.GAMES -> PageRow("Games", "Party games on the TV, with everyone's phone as the controller", id !in hidden) { setHidden(id, id !in hidden) }
        else -> PageRow(id, "", true) {}
    }

    val startChoices = buildList {
        add("HOME" to "Home")
        if (SideMenuPages.YOUTUBE !in hidden) add("YOUTUBE" to "OneTube")
        if (SideMenuPages.MUSIC !in hidden) add("MUSIC" to musicLabel)
        if (s.showInSidebar) add("LIVE_TV" to "Live TV")
        if (sportsSettings.showInSidebar) add("SPORTS" to "Sports")
        if (s.onDemandEnabled && s.onDemandInSidebar && onDemandHas) add("ON_DEMAND" to "On Demand")
        if (SideMenuPages.CALENDAR !in hidden) add("CALENDAR" to "Calendar")
        if (SideMenuPages.LIBRARY !in hidden) add("LIBRARY" to "Library")
        if (SideMenuPages.SEARCH !in hidden) add("SEARCH" to "Search")
    }
    val startLabel = if (startRoute == null) "Home" else startChoices.firstOrNull { it.first == s.openOn }?.second ?: "Home"

    val first = initialFocusRequester ?: remember { FocusRequester() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
        SettingsDetailHeader(
            title = tr("Menu & Features"),
            subtitle = tr("What's in the app, its order in the side menu, and the page it opens on. A page that's off is off everywhere.")
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            item(key = "start") {
                SettingsGroupCard(title = tr("When the App Starts")) {
                    SettingsActionRow(
                        title = tr("Open the App On"),
                        subtitle = tr("The app opens straight on this page; Back opens the menu as usual. Takes effect the next time the app starts."),
                        value = startLabel,
                        onClick = { dialog = "start" },
                        modifier = Modifier.focusRequester(first)
                    )
                }
            }
            item(key = "pages") {
                SettingsGroupCard(title = tr("Pages"), subtitle = tr("OK turns a page on or off. The arrows move it up or down the menu. Settings always stays at the bottom.")) {
                    order.forEachIndexed { index, id ->
                        val r = rowFor(id)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (r.value != null) {
                                SettingsActionRow(
                                    title = r.title,
                                    subtitle = r.subtitle,
                                    value = r.value,
                                    onClick = r.onClick,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                SettingsToggleRow(
                                    title = r.title,
                                    subtitle = r.subtitle,
                                    checked = r.on,
                                    onToggle = r.onClick,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            ArrowButton(up = true, enabled = index > 0) { move(id, -1) }
                            ArrowButton(up = false, enabled = index < order.lastIndex) { move(id, 1) }
                        }
                    }
                }
            }
            item(key = "look") {
                SettingsGroupCard(title = tr("How the Menu Looks")) {
                    val top = com.nuvio.tv.ui.components.MenuPlace.atTop(context)
                    SettingsActionRow(
                        title = stringResource(R.string.menu_place_title),
                        subtitle = stringResource(R.string.menu_place_hint),
                        value = stringResource(if (top) R.string.menu_place_top else R.string.menu_place_left),
                        onClick = { com.nuvio.tv.ui.components.MenuPlace.setTop(context, !top) }
                    )
                    SettingsToggleRow(
                        title = tr("Line Above Live TV"),
                        subtitle = tr("The thin line between Nuvio's pages and the Live TV pages. Off: the pages sit a little closer together."),
                        checked = s.sideMenuLine,
                        onToggle = { update { it.copy(sideMenuLine = !it.sideMenuLine) } }
                    )
                    SettingsToggleRow(
                        title = tr("Shrink the Menu to Fit"),
                        subtitle = tr("When there are more pages than fit on screen, the menu gets a little smaller so everything shows without scrolling. Off: the menu scrolls."),
                        checked = s.sideMenuFit,
                        onToggle = { update { it.copy(sideMenuFit = !it.sideMenuFit) } }
                    )
                }
            }
            item(key = "reset") {
                SettingsGroupCard {
                    SettingsActionRow(
                        title = tr("Put Back the Usual Order"),
                        subtitle = tr("Home, Discover, Search, Library, Calendar, Live TV, Sports, On Demand, Recordings"),
                        onClick = {
                            update { it.copy(sideMenuOrder = "") }
                            LiveTvNotice.show("Menu order put back")
                        }
                    )
                }
            }
        }
    }

    when (dialog) {
        "start" -> SettingsSingleChoiceDialog(
            title = tr("Open the App On"),
            options = startChoices.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = if (startRoute == null) "HOME" else s.openOn,
            onOptionSelected = { v ->
                update {
                    // Back to Home: Home goes back in the menu too.
                    if (v == "HOME") it.copy(openOn = v, sideMenuHidden = (SideMenuPages.hidden(it.sideMenuHidden) - SideMenuPages.HOME).joinToString(","))
                    else it.copy(openOn = v)
                }
                dialog = null
            },
            onDismiss = { dialog = null }
        )
        "discover" -> SettingsSingleChoiceDialog(
            title = tr("Discover"),
            options = listOf(
                SettingsPickerOption(DiscoverLocation.IN_SIDEBAR, "In the menu", "Its own page in the side menu"),
                SettingsPickerOption(DiscoverLocation.IN_SEARCH, "Inside Search", "A tab on the Search page"),
                SettingsPickerOption(DiscoverLocation.OFF, "Off", null)
            ),
            selectedValue = discover,
            onOptionSelected = { v -> scope.launch { layout.setDiscoverLocation(v) }; dialog = null },
            onDismiss = { dialog = null }
        )
        "on_demand" -> SettingsSingleChoiceDialog(
            title = tr("On Demand"),
            options = listOf(
                SettingsPickerOption("ON", "On", "In the menu, in Search and in the stream list"),
                SettingsPickerOption("NO_MENU", "Off the menu only", "No page in the menu; still in Search and in the stream list"),
                SettingsPickerOption("OFF", "Off", "Nowhere: no page, no Search results, not in the stream list")
            ),
            selectedValue = when { !s.onDemandEnabled -> "OFF"; s.onDemandInSidebar -> "ON"; else -> "NO_MENU" },
            onOptionSelected = { v ->
                update { it.copy(onDemandEnabled = v != "OFF", onDemandInSidebar = v == "ON") }
                dialog = null
            },
            onDismiss = { dialog = null }
        )
        "calendar" -> SettingsSingleChoiceDialog(
            title = tr("Calendar"),
            options = listOf(
                SettingsPickerOption("BELL", "Automatic", "In the menu once your shows have episodes coming"),
                SettingsPickerOption("ALWAYS", "Always in the menu", "Including Airing Today, before you follow anything"),
                SettingsPickerOption("OFF", "Off", "No Calendar, no bells, no new-episode cards on Home")
            ),
            selectedValue = when { SideMenuPages.CALENDAR in hidden -> "OFF"; s.calendarInMenu -> "ALWAYS"; else -> "BELL" },
            onOptionSelected = { v ->
                update {
                    val h = SideMenuPages.hidden(it.sideMenuHidden)
                    it.copy(
                        calendarInMenu = v == "ALWAYS",
                        sideMenuHidden = (if (v == "OFF") h + SideMenuPages.CALENDAR else h - SideMenuPages.CALENDAR).joinToString(",")
                    )
                }
                dialog = null
            },
            onDismiss = { dialog = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ArrowButton(up: Boolean, enabled: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val colors = liveCellColors(focused, Color.White.copy(alpha = 0.08f))
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier
            .size(46.dp)
            .clip(shape)
            .background(colors.background)
            .border(if (focused) 2.dp else 0.dp, colors.border, shape)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        androidx.tv.material3.Icon(
            if (up) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = androidx.compose.ui.res.stringResource(if (up) com.nuvio.tv.R.string.iptv_settings_move_up else com.nuvio.tv.R.string.iptv_settings_move_down),
            tint = focusedTextColor(focused).copy(alpha = if (enabled) 1f else 0.3f),
            modifier = Modifier.size(22.dp)
        )
    }
}

/** Settings → Calendar. */
@Composable
fun CalendarSettingsContent(initialFocusRequester: FocusRequester? = null) {
    val context = LocalContext.current
    val entry = remember { EntryPointAccessors.fromApplication(context.applicationContext, CalendarEntryPoint::class.java) }
    val prefs = remember { entry.liveTvPreferences() }
    val calendar = remember { entry.calendarRepository() }
    val s by prefs.settings.collectAsStateWithLifecycle(initialValue = LiveTvSettings())
    val follows by calendar.follows.collectAsStateWithLifecycle()
    val hiddenShows by calendar.hiddenShows.collectAsStateWithLifecycle()
    val state by calendar.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun update(t: (LiveTvSettings) -> LiveTvSettings) = scope.launch { prefs.updateSettings(t) }
    val countries = listOf(
        "US" to "United States", "CA" to "Canada", "GB" to "United Kingdom", "IE" to "Ireland", "AU" to "Australia",
        "NZ" to "New Zealand", "DE" to "Germany", "FR" to "France", "ES" to "Spain", "IT" to "Italy", "NL" to "Netherlands",
        "BE" to "Belgium", "SE" to "Sweden", "NO" to "Norway", "DK" to "Denmark", "FI" to "Finland", "BR" to "Brazil",
        "MX" to "Mexico", "AR" to "Argentina", "IN" to "India", "JP" to "Japan", "KR" to "South Korea", "ZA" to "South Africa"
    )
    val first = initialFocusRequester ?: remember { FocusRequester() }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
        SettingsDetailHeader(
            title = tr("Calendar"),
            subtitle = tr("When your shows' new episodes and your movies come out (shows whose bell you rang, your Library, and what you're watching)")
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            item(key = "home") {
                SettingsGroupCard(title = tr("On Home")) {
                    SettingsToggleRow(
                        tr("New Episode Cards"),
                        "A card in Continue Watching when a new episode of a show whose bell you rang is out. OK finds its sources.",
                        s.calendarNewEpisodeCards,
                        { update { it.copy(calendarNewEpisodeCards = !it.calendarNewEpisodeCards) } },
                        modifier = Modifier.focusRequester(first)
                    )
                    SettingsToggleRow(
                        tr("Your Shows in the Upcoming Row"),
                        "The next episodes of your shows in the coming week, in Home's Upcoming row",
                        s.calendarUpcomingRow,
                        { update { it.copy(calendarUpcomingRow = !it.calendarUpcomingRow) } }
                    )
                    SettingsToggleRow(
                        tr("New Upcoming Row"),
                        "Wide schedule cards and every show with an episode in the next 7 days. Off: the previous cards and filtering.",
                        s.calendarUpcomingNewRow,
                        { update { it.copy(calendarUpcomingNewRow = !it.calendarUpcomingNewRow) } }
                    )
                }
            }
            item(key = "detail_pages") {
                SettingsGroupCard(title = tr("Show and Movie Pages")) {
                    SettingsToggleRow(
                        tr("Live TV Options Button"),
                        "The Live TV button under the buttons on a show or movie page (record, remind, channel). Off hides it; recordings and reminders you already set stay.",
                        s.pageLiveTvOptions,
                        { update { it.copy(pageLiveTvOptions = !it.pageLiveTvOptions) } }
                    )
                }
            }
            item(key = "page") {
                SettingsGroupCard(title = tr("The Calendar")) {
                    SettingsToggleRow(
                        tr("Games for Teams You Follow"),
                        "Your Sports teams' games, with the channel showing them (not whole leagues). Scores follow Hide Scores in Sports settings",
                        s.calendarSports,
                        { update { it.copy(calendarSports = !it.calendarSports) } }
                    )
                    SettingsToggleRow(
                        tr("Hide Spoilers"),
                        "Episodes past the next one you'd watch don't show their titles or pictures",
                        s.calendarHideSpoilers,
                        { update { it.copy(calendarHideSpoilers = !it.calendarHideSpoilers) } }
                    )
                    SettingsActionRow(
                        title = tr("Opens In"),
                        subtitle = tr("The list by day, a week, or a month at a time"),
                        value = when (s.calendarView) { "MONTH" -> "Month"; "WEEK" -> "Week"; else -> "List" },
                        onClick = {
                            update {
                                it.copy(calendarView = when (it.calendarView) { "MONTH" -> "LIST"; "WEEK" -> "MONTH"; else -> "WEEK" })
                            }
                        }
                    )
                    SettingsActionRow(
                        title = tr("Picking an Episode in Your Guide"),
                        subtitle = tr("OK on an episode that's in your Live TV guide opens its Live TV options (watch, record, remind) or the show's page"),
                        value = if (s.calendarOkAction == "PAGE") tr("Show page") else tr("Live TV options"),
                        onClick = { update { it.copy(calendarOkAction = if (it.calendarOkAction == "PAGE") "LIVE" else "PAGE") } }
                    )
                    var savedOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    SettingsActionRow(
                        title = tr("Saved Channels"),
                        subtitle = tr("Channels you told the Calendar to use, for a network or for one show: change or forget them"),
                        value = tr("Open"),
                        onClick = { savedOpen = true }
                    )
                    if (savedOpen) com.nuvio.tv.livetv.calendar.CalendarSavedChannelsDialog(onDismiss = { savedOpen = false })
                    SettingsActionRow(
                        title = tr("Your Country"),
                        subtitle = tr("For Airing Today and movie release dates"),
                        value = countries.firstOrNull { it.first == s.calendarCountry }?.second ?: s.calendarCountry,
                        onClick = {
                            val i = countries.indexOfFirst { it.first == s.calendarCountry }
                            update { it.copy(calendarCountry = countries[(i + 1) % countries.size].first) }
                        }
                    )
                    SettingsToggleRow(
                        tr("Airing Today: Leave Out News and Talk Shows"),
                        "Also sports and panel shows",
                        s.calendarSkipNewsTalk,
                        { update { it.copy(calendarSkipNewsTalk = !it.calendarSkipNewsTalk) } }
                    )
                    SettingsToggleRow(
                        tr("Airing Today: Include Japanese Anime"),
                        "Anime that airs first in Japan is in neither the country list nor the " +
                            "streaming list, so it never appears without this",
                        s.calendarJapanAnime,
                        { update { it.copy(calendarJapanAnime = !it.calendarJapanAnime) } }
                    )
                }
            }
            item(key = "data") {
                SettingsGroupCard(title = tr("Your Shows")) {
                    SettingsActionRow(
                        title = tr("Look Up All Shows Again"),
                        subtitle = if (state.loading) tr("Looking up…") else
                            "${state.showCount} shows and movies on your Calendar · ${follows.size} bell${if (follows.size == 1) "" else "s"} rung" +
                                if (hiddenShows.isNotEmpty()) tr(" · {0} hidden", hiddenShows.size) else "",
                        onClick = {
                            calendar.refresh(force = true)
                            LiveTvNotice.show("Looking up your shows again")
                        }
                    )
                }
            }
        }
    }
}
