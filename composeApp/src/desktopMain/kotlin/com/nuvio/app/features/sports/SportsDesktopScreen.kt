package com.nuvio.app.features.sports

import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.SectionPalette

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.graphiteBackdrop
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.ui.LocalNuvioPlatformDensity
import com.nuvio.app.core.ui.CoverNativeVideo
import com.nuvio.app.features.iptv.EpgProgram
import com.nuvio.app.features.iptv.IptvStreamCheck
import com.nuvio.app.features.iptv.IptvSession
import com.nuvio.app.features.iptv.LiveMultiview
import com.nuvio.app.features.iptv.PlaybackTarget
import com.nuvio.app.features.iptv.IptvSourceStore
import com.nuvio.app.features.iptv.LiveChannel
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.desktop.DesktopPlayerFullscreen
import com.nuvio.app.features.player.desktop.NativePlayerController
import com.nuvio.app.features.player.desktop.NativePlayerHost
import com.nuvio.app.features.player.desktop.PlayerVideoActiveEffect
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SportsPanel: Color get() = SectionPalette.surface
private val SportsPanelRaised: Color get() = SectionPalette.raised
private val SportsBorder: Color get() = SectionPalette.border
private val SportsAccent = Color(0xFFECECEE)
private val SportsLive = Color(0xFFE53935)
private val SportsMuted: Color get() = SectionPalette.muted
private val SportsDim: Color get() = SectionPalette.muted

private enum class SportsMode { HUB, TEAM, EVENT }

@Composable
internal fun SportsDesktopScreen(
    onBack: () -> Unit,
    onWatch: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sectionNavigation = com.nuvio.app.LocalDesktopSectionNavigation.current
    var mode by remember { mutableStateOf(SportsMode.HUB) }
    var dayIndex by remember { mutableStateOf(0) }

    val iptvSources = remember { IptvSourceStore.load() }
    LaunchedEffect(iptvSources.size) {
        IptvSession.ensureLoaded(iptvSources)
    }
    val sourcesOff = remember(sourcesChanged) { SportsSettings.sourcesOff() }
    val allChannels = IptvSession.guide.channels
    val iptvChannels = remember(allChannels, sourcesOff) { if (sourcesOff.isEmpty()) allChannels else allChannels.filter { it.sourceId !in sourcesOff } }
    val iptvPrograms = IptvSession.guide.programs
    // Games the installed sports addons list now, found without adding them as Live TV sources.
    var addonGameChannels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    LaunchedEffect(Unit) {
        while (true) {
            addonGameChannels = runCatching { SportsAddonGames.channels() }.getOrDefault(addonGameChannels)
            delay(SportsAddonGames.REFRESH_MS)
        }
    }
    // What the game matching looks through: the Live TV channels plus the addon games. An add-on game is
    // the same channel by its add-on address, type and item, whatever source id it was saved under.
    val gameChannels = remember(iptvChannels, addonGameChannels) {
        (iptvChannels + addonGameChannels).distinctBy(SportsAddonGames::sameGameKey)
    }
    var inlineChannel by remember { mutableStateOf<LiveChannel?>(null) }
    // When a channel breaks off, the next one offered for the same game takes over.
    var offeredChannels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var watchedGame by remember { mutableStateOf<SportsEvent?>(null) }
    var broken by remember { mutableStateOf<Set<String>>(emptySet()) }
    var switchNotice by remember { mutableStateOf<String?>(null) }
    fun onBroken(channel: LiveChannel) {
        if (inlineChannel?.key != channel.key || offeredChannels.none { it.key == channel.key }) return
        IptvStreamCheck.noteBreak(channel.key)
        broken = broken + channel.key
        val game = watchedGame
        scope.launch {
            val finds = if (game == null) emptyList() else withContext(Dispatchers.Default) { findSportsChannels(game, gameChannels, iptvPrograms, limit = 400) }
            if (inlineChannel?.key != channel.key) return@launch
            // Only what certainly shows this very game takes over by itself.
            val next = standInsFor(channel, finds).firstOrNull { it.key !in broken && IptvStreamCheck.known(it.key)?.level != IptvStreamCheck.Level.DEAD }
            switchNotice = if (next == null) tr("{0} keeps hanging. No other channel surely shows this game, so pick one from the list.", channel.name) else tr("{0} kept hanging. Now on {1}.", channel.name, next.name)
            if (next != null) inlineChannel = next
        }
    }
    // Multiview: four tiles, one per slot; an empty slot is a tile still waiting for a channel.
    var multiview by remember { mutableStateOf<List<PlaybackTarget?>?>(null) }
    // The single inline player is drawn at the root over the measured video slot (or fills the
    // window in fullscreen), so fullscreen toggles never move/rebuild the native player.
    var inlinePlayerBounds by remember { mutableStateOf<Rect?>(null) }
    var inlinePlayerSlot by remember { mutableStateOf<Any?>(null) }
    var sportsRootBounds by remember { mutableStateOf<Rect?>(null) }

    /** Which leagues show and in which order (see [SportsLeagueChoice]). */
    var changes by remember { mutableStateOf(SportsSettings.leagueChanges()) }
    var topLeagues by remember { mutableStateOf(SportsSettings.topLeagues()) }
    var showCategories by remember { mutableStateOf(false) }
    var showClubs by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<String?>(null) }
    var pickedLeague by remember(pick) { mutableStateOf<String?>(null) }
    /** The day's games by category, each shown as soon as it is there. */
    var gamesBySport by remember { mutableStateOf<Map<String, List<SportsEvent>>>(emptyMap()) }
    val games = remember(gamesBySport, changes) {
        val on = SportsLeagueChoice.leagues(changes)
        gamesBySport.filterKeys { sport -> on.any { it.sport == sport } }.values.flatten()
            .filter { game -> SportsCatalog.league(game.leagueId.orEmpty())?.let { it in on } ?: true }.distinctBy { it.id }
    }
    var conferences by remember { mutableStateOf<List<SportsEvent>>(emptyList()) }
    LaunchedEffect(games, iptvPrograms) {
        conferences = withContext(Dispatchers.Default) { SportsConference.events(games, iptvPrograms) }.also(SportsRepository::cacheEvents)
    }
    val dayEvents = remember(games, conferences) { games + conferences }
    var hubLoading by remember { mutableStateOf(false) }

    var teamId by remember { mutableStateOf<String?>(null) }
    var teamData by remember { mutableStateOf<TeamPageData?>(null) }
    var teamLoading by remember { mutableStateOf(false) }

    var eventId by remember { mutableStateOf<String?>(null) }
    var eventData by remember { mutableStateOf<EventPageData?>(null) }
    var eventLoading by remember { mutableStateOf(false) }

    var pins by remember { mutableStateOf(SportsSettings.pinnedTeams()) }
    var hideScores by remember { mutableStateOf(SportsSettings.hideScores()) }
    var autoRefreshMinutes by remember { mutableStateOf(SportsSettings.autoRefreshMinutes()) }
    var showSettings by remember { mutableStateOf(false) }
    var reminders by remember { mutableStateOf(SportsSettings.reminders()) }
    var channelFixEvent by remember { mutableStateOf<SportsEvent?>(null) }
    var recordEvent by remember { mutableStateOf<SportsEvent?>(null) }
    var dueReminder by remember { mutableStateOf<SportsReminder?>(null) }
    var armedSwitch by remember { mutableStateOf<Pair<SportsEvent, LiveChannel>?>(null) }
    var switchCountdown by remember { mutableStateOf<Pair<SportsEvent, LiveChannel>?>(null) }
    val handledReminderIds = remember { mutableSetOf<String>() }
    val handledSwitchIds = remember { mutableSetOf<String>() }

    LaunchedEffect(Unit) { SportsDvrScheduler.start() }

    suspend fun loadGames() {
        hubLoading = true
        val date = LocalDate.now().plusDays(dayIndex.toLong())
        kotlinx.coroutines.coroutineScope {
            val on = SportsLeagueChoice.leagues(changes)
            on.map { it.sport }.distinct().forEach { sport ->
                launch {
                    runCatching { SportsRepository.eventsForDay(sport, on, date) }
                        .onSuccess { found -> gamesBySport = gamesBySport + (sport to found) }
                }
            }
        }
        hubLoading = false
    }

    fun refreshHub() {
        scope.launch { loadGames() }
    }

    LaunchedEffect(dayIndex) { gamesBySport = emptyMap() }
    LaunchedEffect(changes, dayIndex) {
        loadGames()
        // Scores move while something is on; otherwise as often as chosen in the settings.
        while (true) {
            val live = dayIndex == 0 && gamesBySport.values.any { games -> games.any { it.isLive } }
            if (!live && autoRefreshMinutes <= 0) {
                delay(5 * 60_000L)
                continue
            }
            delay(if (live) 60_000L else autoRefreshMinutes * 60_000L)
            if (mode == SportsMode.HUB) loadGames()
        }
    }

    // One club's games, and the next match day where the chosen day has none.
    var clubGames by remember(pick) { mutableStateOf<List<SportsEvent>?>(null) }
    val club = SportsClubs.of(pick, pins)
    LaunchedEffect(club?.id) {
        while (club != null) {
            clubGames = runCatching { SportsRepository.clubGames(club) }.getOrDefault(clubGames.orEmpty())
            delay(if (clubGames.orEmpty().any { it.isLive }) 60_000L else 10 * 60_000L)
        }
    }
    val onDay = remember(dayEvents, pick, pickedLeague, changes, topLeagues) { SportsPick.of(dayEvents, pick, pickedLeague, changes, topLeagues) }
    var nextGames by remember(pick, pickedLeague, dayIndex, changes) { mutableStateOf<Pair<LocalDate, List<SportsEvent>>?>(null) }
    LaunchedEffect(pick, pickedLeague, dayIndex, changes, hubLoading, onDay.games.isEmpty()) {
        if (SportsTab.of(pick) == null || hubLoading || onDay.games.isNotEmpty()) { nextGames = null; return@LaunchedEffect }
        val wanted = onDay.leagues.filter { pickedLeague == null || it.id == pickedLeague }
        nextGames = runCatching { SportsRepository.nextMatchDay(wanted, LocalDate.now().plusDays(dayIndex.toLong())) }.getOrNull()
    }

    LaunchedEffect(mode, eventId) {
        if (mode != SportsMode.EVENT) return@LaunchedEffect
        while (true) {
            val current = eventData?.event ?: break
            if (!current.isLive) break
            delay(60_000)
            eventData = runCatching { SportsRepository.eventPage(current.id) }
                .getOrElse { EventPageData() }
        }
    }

    fun openTeam(id: String) {
        teamId = id
        teamData = null
        mode = SportsMode.TEAM
        scope.launch {
            teamLoading = true
            teamData = runCatching { SportsRepository.teamPage(id) }.getOrElse { TeamPageData() }
            teamLoading = false
        }
    }

    fun openEvent(id: String) {
        eventId = id
        eventData = null
        mode = SportsMode.EVENT
        scope.launch {
            eventLoading = true
            eventData = runCatching { SportsRepository.eventPage(id) }.getOrElse { EventPageData() }
            eventLoading = false
        }
    }

    fun playGame(event: SportsEvent) {
        scope.launch {
            val channel = withContext(Dispatchers.Default) {
                matchSportsChannels(event, gameChannels, iptvPrograms, System.currentTimeMillis(), limit = 1).firstOrNull()
            }
            if (channel != null) {
                inlineChannel = channel
            } else {
                onWatch(withContext(Dispatchers.Default) { bestSportsWatchQuery(event, gameChannels, iptvPrograms) })
            }
        }
    }

    fun togglePin(team: SportsTeamInfo) {
        pins = if (pins.any { it.id == team.id }) {
            pins.filterNot { it.id == team.id }
        } else {
            pins + PinnedTeam(team.id, team.name, team.badgeUrl)
        }
        SportsSettings.setPinnedTeams(pins)
    }

    fun chooseMultiviewTile(index: Int, target: PlaybackTarget?) {
        multiview = multiview?.toMutableList()?.also { it[index] = target }
    }

    val playerFullscreen = DesktopPlayerFullscreen.active
    val hasVideo = inlineChannel != null || multiview != null
    PlayerVideoActiveEffect(hasVideo)
    val topChromePadding = com.nuvio.app.LocalDesktopTopChromePadding.current
    com.nuvio.app.PlayerFullscreenPlaybackEffect(playerFullscreen && hasVideo)
    val multiFull = multiview
    if (playerFullscreen && multiFull != null) {
        Box(Modifier.fillMaxSize().background(Color.Black).padding(8.dp)) {
            LiveMultiview(
                tiles = multiFull,
                channels = iptvChannels,
                fullscreen = true,
                onChoose = ::chooseMultiviewTile,
                onClose = { multiview = null },
                onToggleFullscreen = { DesktopPlayerFullscreen.toggle() },
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }
    // Placeholder passed into the panes: it only measures where the video slot is on screen.
    // The one native player is drawn at the root over that slot (or filling the window in
    // fullscreen), so toggling fullscreen never moves or rebuilds it.
    val inlinePlayer: @Composable (LiveChannel, Modifier) -> Unit = { _, modifier ->
        val token = remember { Any() }
        DisposableEffect(token) {
            inlinePlayerSlot = token
            onDispose {
                if (inlinePlayerSlot === token) {
                    inlinePlayerSlot = null
                    inlinePlayerBounds = null
                }
            }
        }
        Box(
            modifier.onGloballyPositioned { coordinates ->
                if (inlinePlayerSlot === token) {
                    inlinePlayerBounds = coordinates.boundsInRoot()
                }
            },
        )
    }

    val multi = multiview
    Box(Modifier.fillMaxSize().onGloballyPositioned { sportsRootBounds = it.boundsInRoot() }) {
    Surface(Modifier.fillMaxSize().graphiteBackdrop(), color = Color.Transparent, contentColor = Color.White) {
        Column(Modifier.fillMaxSize().padding(top = topChromePadding ?: 0.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (multi != null) {
                    LiveMultiview(
                        tiles = multi,
                        channels = iptvChannels,
                        fullscreen = false,
                        onChoose = ::chooseMultiviewTile,
                        onClose = { multiview = null },
                        onToggleFullscreen = { DesktopPlayerFullscreen.toggle() },
                        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
                    )
                } else {
                    when (mode) {
                    SportsMode.HUB -> GamesPane(
                        day = dayIndex,
                        onDay = { dayIndex = it },
                        pick = pick,
                        onPick = { pick = it },
                        clubs = pins,
                        onAddClub = { showClubs = true },
                        others = SportsCatalog.sports.filter { sport -> SportsTab.entries.none { it.sport == sport.apiName } && games.any { it.sport == sport.apiName } },
                        picked = clubGames?.let { SportsPick(it) } ?: nextGames?.let { SportsPick(it.second, onDay.leagues, onDay.counts) } ?: onDay,
                        league = pickedLeague,
                        onLeague = { pickedLeague = it },
                        top = topLeagues,
                        onOrder = { order ->
                            topLeagues = order + topLeagues.filter { it !in order }
                            SportsSettings.setTopLeagues(topLeagues)
                        },
                        nextDay = nextGames?.first?.takeIf { club == null },
                        loading = if (club != null) clubGames == null else hubLoading,
                        hideScores = hideScores,
                        onOpen = ::openEvent,
                        onCategories = { showCategories = true },
                        onSettings = { showSettings = true },
                    )

                    SportsMode.TEAM -> TeamPane(
                        teamId = teamId,
                        data = teamData,
                        loading = teamLoading,
                        pinned = teamId != null && pins.any { it.id == teamId },
                        hideScores = hideScores,
                        onBack = {
                            teamId = null
                            teamData = null
                            mode = SportsMode.HUB
                        },
                        onTogglePin = {
                            teamData?.team?.let { togglePin(it) }
                        },
                        onOpenEvent = ::openEvent,
                        onWatch = onWatch,
                    )

                    SportsMode.EVENT -> EventPane(
                        data = eventData,
                        loading = eventLoading,
                        hideScores = hideScores,
                        channels = gameChannels,
                        programs = iptvPrograms,
                        channelsLoading = IptvSession.loading,
                        onPlayChannel = {
                            broken = emptySet()
                            switchNotice = null
                            inlineChannel = it
                        },
                        onOffered = { offeredChannels = it; watchedGame = eventData?.event },
                        inlineChannel = inlineChannel,
                        hideVideo = showSettings,
                        reminder = eventData?.event?.let { current -> reminders.firstOrNull { it.eventId == current.id } },
                        recordingRequest = eventData?.event?.let { SportsDvrScheduler.requestFor(it.id) },
                        isRecording = eventData?.event?.let { SportsDvrScheduler.activeEventId == it.id && com.nuvio.app.features.iptv.IptvRecorder.recording } == true,
                        recordingMessage = switchNotice ?: SportsDvrScheduler.message,
                        remindersAutoSwitch = SportsSettings.remindersAutoSwitch(),
                        onToggleReminder = { current -> reminders = SportsSettings.toggleReminder(current) },
                        onToggleAutoSwitch = { current, enabled ->
                            reminders = SportsSettings.setReminderAutoSwitch(current, enabled)
                        },
                        onFixChannel = { channelFixEvent = it },
                        onRecord = { recordEvent = it },
                        onCancelRecord = { SportsDvrScheduler.cancel(it.id) },
                        onPlayGame = ::playGame,
                        onPlayHighlight = { video ->
                            scope.launch {
                                com.nuvio.app.features.youtube.OneTubeDebugLog.line(
                                    "highlight play clicked id=${video.id} source=${video.source} yt=${video.youtubeId}",
                                )
                                val source = SportsHighlights.playablePlayback(video)
                                if (source == null) {
                                    // Inline extraction gave up: hand YouTube highlights to the
                                    // OneTube section player, which resolves them its own way.
                                    val ytId = video.youtubeId
                                    if (ytId != null) {
                                        sectionNavigation?.openYouTubeVideo?.invoke(
                                            com.nuvio.app.features.home.HomeYouTubeContinueWatchingItem(
                                                videoId = ytId,
                                                title = video.title,
                                                author = null,
                                                thumbnailUrl = "https://i.ytimg.com/vi/$ytId/hqdefault.jpg",
                                                positionMs = 0L,
                                                durationMs = (video.seconds ?: 0).toLong() * 1000L,
                                                progressFraction = 0f,
                                            ),
                                        )
                                    }
                                    return@launch
                                }
                                com.nuvio.app.features.youtube.OneTubeDebugLog.line(
                                    "highlight play source=${video.source} kind=${video.kind} url=${source.videoUrl.take(90)} audio=${source.audioUrl != null}",
                                )
                                inlineChannel = LiveChannel(
                                    key = "video:" + video.id,
                                    sourceId = SportsHighlights.SOURCE_ID,
                                    sourceName = video.source,
                                    name = video.title,
                                    tvgId = null,
                                    tvgName = null,
                                    logo = video.youtubeId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
                                    group = video.source,
                                    number = 0,
                                    url = source.videoUrl,
                                    headers = source.headers,
                                    catchup = null,
                                    drm = null,
                                    audioUrl = source.audioUrl,
                                )
                            }
                        },
                        onBack = {
                            mode = when {
                                teamId != null && teamData != null -> SportsMode.TEAM
                                else -> SportsMode.HUB
                            }
                        },
                        onOpenTeam = ::openTeam,
                        inlinePlayer = inlinePlayer,
                    )

                    }
                }
            }
        }
    }

    // The one native player, at a fixed place in the tree: over the measured video slot, or
    // filling the window in fullscreen. Only its offset and size change between the two, so the
    // controller, host and stream stay alive when fullscreen is toggled.
    val fullscreenChannel = inlineChannel
    if (fullscreenChannel != null) {
        val root = sportsRootBounds
        val target = if (playerFullscreen) root else inlinePlayerBounds
        if (root != null && target != null) {
            val density = LocalDensity.current
            // One player for every channel tried here: another one goes into the same picture.
            run {
                SportsInlinePlayer(
                    fullscreenChannel,
                    onClose = { inlineChannel = null },
                    onBroken = { onBroken(fullscreenChannel) },
                    modifier = Modifier
                        .offset(
                            x = with(density) { (target.left - root.left).toDp() },
                            y = with(density) { (target.top - root.top).toDp() },
                        )
                        .size(
                            width = with(density) { target.width.toDp() },
                            height = with(density) { target.height.toDp() },
                        ),
                )
            }
        }
        if (playerFullscreen) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SportsBadge("Live", SportsLive)
                Text(
                    fullscreenChannel.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
    }
    }

    // The video windows sit above Compose, so they hide while a dialog is open over them.
    CoverNativeVideo(
        covering = showSettings || showCategories || showClubs || channelFixEvent != null || recordEvent != null ||
            dueReminder != null || switchCountdown != null,
    )
    if (showCategories) {
        SportsCategoriesDialog(
            changes = changes,
            onChanges = {
                changes = it
                SportsSettings.setLeagueChanges(it)
            },
            onDismiss = { showCategories = false },
        )
    }
    if (showClubs) {
        SportsClubsDialog(
            clubs = pins,
            onClubs = { next ->
                (next - pins.toSet()).lastOrNull()?.let { pick = SportsClubs.pick(it) }
                if (club != null && club !in next) pick = null
                pins = next
                SportsSettings.setPinnedTeams(next)
            },
            onDismiss = { showClubs = false },
        )
    }
    if (showSettings) {
        SportsSettingsDialog(
            hideScores = hideScores,
            onHideScores = {
                hideScores = it
                SportsSettings.setHideScores(it)
            },
            autoRefreshMinutes = autoRefreshMinutes,
            onAutoRefresh = {
                autoRefreshMinutes = it
                SportsSettings.setAutoRefreshMinutes(it)
            },
            onClearCache = {
                SportsRepository.clearCache()
                refreshHub()
            },
            pins = pins,
            onPins = {
                pins = it
                SportsSettings.setPinnedTeams(it)
            },
            channelGroups = remember(iptvChannels) { iptvChannels.map { it.group }.distinct().sorted() },
            onDismiss = {
                showSettings = false
                refreshHub()
            },
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            val now = System.currentTimeMillis()
            val knownEvents = (dayEvents + listOfNotNull(eventData?.event)).distinctBy { it.id }
            reminders.firstOrNull { reminder ->
                reminder.eventId !in handledReminderIds && now >= reminder.startMs - 15 * 60_000L &&
                    now < reminder.startMs + 10 * 60_000L
            }?.let { reminder ->
                handledReminderIds += reminder.eventId
                dueReminder = reminder
            }
            reminders.firstOrNull { reminder ->
                val event = knownEvents.firstOrNull { it.id == reminder.eventId }
                val auto = reminder.autoSwitch ?: SportsSettings.remindersAutoSwitch()
                auto && event != null && reminder.eventId !in handledSwitchIds &&
                    now >= reminder.startMs - 70_000L && now < reminder.startMs
            }?.let { reminder ->
                val event = knownEvents.firstOrNull { it.id == reminder.eventId } ?: return@let
                val manuallyPickedKey = SportsSettings.pickedChannel(event.id)
                val channel = manuallyPickedKey?.let { key -> gameChannels.firstOrNull { it.key == key } }
                if (channel != null) {
                    handledSwitchIds += reminder.eventId
                    armedSwitch = event to channel
                    if (dueReminder?.eventId == reminder.eventId) dueReminder = null
                }
            }
            val expired = reminders.filter { it.startMs < now - 3 * 60 * 60_000L }
            if (expired.isNotEmpty()) {
                reminders = reminders - expired.toSet()
                SportsSettings.saveReminders(reminders)
            }
        }
    }

    LaunchedEffect(armedSwitch) {
        val armed = armedSwitch ?: return@LaunchedEffect
        val switchAt = maxOf(armed.first.startEpochMs ?: System.currentTimeMillis(), System.currentTimeMillis() + 10_000L)
        delay((switchAt - 10_000L - System.currentTimeMillis()).coerceAtLeast(0L))
        if (armedSwitch != armed) return@LaunchedEffect
        switchCountdown = armed
        delay(10_000L)
        if (switchCountdown == armed) {
            inlineChannel = armed.second
            reminders = reminders.filterNot { it.eventId == armed.first.id }
            SportsSettings.saveReminders(reminders)
            switchCountdown = null
            armedSwitch = null
        }
    }
    channelFixEvent?.let { event ->
        FixSportsChannelDialog(
            event = event,
            channels = gameChannels,
            matches = matchSportsChannels(event, gameChannels, iptvPrograms),
            onPickForGame = { key ->
                SportsSettings.pickChannel(event.id, key)
                channelFixEvent = null
            },
            onPickForTeam = { teamId, key ->
                SportsSettings.setTeamChannel(teamId, key)
                channelFixEvent = null
            },
            onPickForLeague = { leagueId, key ->
                SportsSettings.setLeagueChannel(leagueId, key)
                channelFixEvent = null
            },
            onBlock = { key -> SportsSettings.blockChannel(event.id, key) },
            onUnblock = { key -> SportsSettings.unblockChannel(event.id, key) },
            onDismiss = { channelFixEvent = null },
        )
    }
    recordEvent?.let { event ->
        SportsRecordDialog(
            event = event,
            channels = remember(event.id, gameChannels) { matchSportsChannels(event, gameChannels, iptvPrograms) + gameChannels },
            onSchedule = { channel, minutes -> SportsDvrScheduler.schedule(event, channel, minutes) },
            onDismiss = { recordEvent = null },
        )
    }
    dueReminder?.let { reminder ->
        val event = (dayEvents + listOfNotNull(eventData?.event)).firstOrNull { it.id == reminder.eventId }
        AlertDialog(
            onDismissRequest = { dueReminder = null },
            title = { Text(tr("Game reminder")) },
            text = { Text(tr("{0} is starting soon.", reminder.title)) },
            confirmButton = {
                TextButton(onClick = {
                    dueReminder = null
                    if (event != null) openEvent(event.id)
                }) { Text(tr("Open game")) }
            },
            dismissButton = {
                Row {
                    if (event != null) TextButton(onClick = {
                        matchSportsChannels(event, gameChannels, iptvPrograms).firstOrNull()?.let { inlineChannel = it }
                        dueReminder = null
                    }) { Text(tr("Watch")) }
                    TextButton(onClick = { dueReminder = null }) { Text(tr("Dismiss")) }
                }
            },
        )
    }
    switchCountdown?.let { (event, channel) ->
        AlertDialog(
            onDismissRequest = {
                reminders = reminders.filterNot { it.eventId == event.id }
                SportsSettings.saveReminders(reminders)
                switchCountdown = null
                armedSwitch = null
            },
            title = { Text(tr("Switching to the game")) },
            text = { Text(tr("{0} starts soon. Switching to {1} in a few seconds.", event.title, channel.name)) },
            confirmButton = {
                TextButton(onClick = {
                    inlineChannel = channel
                    reminders = reminders.filterNot { it.eventId == event.id }
                    SportsSettings.saveReminders(reminders)
                    switchCountdown = null
                    armedSwitch = null
                }) { Text(tr("Switch now")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    reminders = reminders.filterNot { it.eventId == event.id }
                    SportsSettings.saveReminders(reminders)
                    switchCountdown = null
                    armedSwitch = null
                }) { Text(tr("Cancel")) }
            },
        )
    }
}

/* --------------------------------------------------------------------- rail */

@Composable
private fun SportsInlinePlayer(channel: LiveChannel, onClose: () -> Unit, onBroken: () -> Unit, modifier: Modifier = Modifier) {
    val latestClose by androidx.compose.runtime.rememberUpdatedState(onClose)
    val latestBroken by androidx.compose.runtime.rememberUpdatedState(onBroken)
    /** Tried once more before giving the channel up. */
    var attempt by remember(channel.key) { mutableStateOf(0) }
    var failed by remember(channel.key) { mutableStateOf(0) }

    /** Another channel takes over, or, when none surely shows the same, this one is opened again. */
    suspend fun giveWay() {
        latestBroken()
        delay(4_000)
        if (attempt < 8) attempt += 1
    }
    val platformDensity = LocalNuvioPlatformDensity.current
    val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
    val host = remember { NativePlayerHost() }
    val controller = remember(host) { NativePlayerController(host) }
    val playerFullscreen = DesktopPlayerFullscreen.active

    DisposableEffect(controller) {
        // The player's own fullscreen button, double-click and F11 drive the video fullscreen.
        controller.setControlCallbacks(
            onAction = { action ->
                if (action == com.nuvio.app.features.player.PlayerControlsAction.Back) {
                    // × leaves full screen first, then closes the picture.
                    if (DesktopPlayerFullscreen.active) DesktopPlayerFullscreen.exit() else latestClose()
                    true
                } else {
                    false
                }
            },
            onEvent = { type, value ->
                if (type == "pageScroll") {
                    SportsPageScroll.steps.tryEmit(value.toFloat())
                    true
                } else if (type == "stop") {
                    if (DesktopPlayerFullscreen.active) DesktopPlayerFullscreen.exit()
                    latestClose()
                    true
                } else {
                    DesktopPlayerFullscreen.handlePlayerControlsEvent(type, value)
                }
            },
            onScrubChange = { false },
            onScrubFinished = { false },
        )
        onDispose { controller.dispose() }
    }
    LaunchedEffect(controller, playerFullscreen, channel.key) {
        // Keep the controls' fullscreen icon in step with the video fullscreen.
        controller.updateControls(
            com.nuvio.app.features.iptv.livePlayerControlsState(
                title = channel.name,
                isArchive = channel.sourceId == SportsHighlights.SOURCE_ID,
                controlsFullscreen = playerFullscreen,
                closable = true,
            ).copy(pipLabel = "", scrollsPage = true),
        )
    }

    // An addon channel has no link until it is opened: ask its addon for the stream first.
    var streamUrl by remember(channel.key) { mutableStateOf(channel.url) }
    LaunchedEffect(channel.key) {
        if (streamUrl.isBlank()) {
            streamUrl = runCatching { com.nuvio.app.features.iptv.IptvStreamLinks.resolve(channel) }.getOrNull().orEmpty()
            if (streamUrl.isBlank()) latestBroken()
        }
    }

    LaunchedEffect(channel.key, failed) {
        if (failed == 0) return@LaunchedEffect
        delay(2_000)
        if (attempt == 0) attempt = 1 else giveWay()
    }
    LaunchedEffect(controller, channel.key, streamUrl, attempt) {
        if (streamUrl.isBlank()) return@LaunchedEffect
        // YouTube adaptive streams starve as one long mpv download; the trailer player feeds
        // them through the local ranged proxy instead. Non-YouTube URLs pass through unchanged.
        val proxiedVideoUrl = com.nuvio.app.features.youtube.YouTubeStreamProxy.wrap(streamUrl, channel.headers) ?: streamUrl
        val proxiedAudioUrl = channel.audioUrl?.let {
            com.nuvio.app.features.youtube.YouTubeStreamProxy.wrap(it, channel.headers) ?: it
        }
        val onError: (String?) -> Unit = { message ->
            com.nuvio.app.features.youtube.OneTubeDebugLog.line(
                "sportsInlinePlayer error channel=${channel.key} url=${streamUrl.take(90)} error=$message",
            )
            if (message != null && channel.sourceId != SportsHighlights.SOURCE_ID) failed += 1
        }
        // The first try goes into the player that is already there, the second one starts afresh.
        val switched = attempt == 0 && controller.switchSource(
            sourceUrl = proxiedVideoUrl,
            sourceHeaders = channel.headers,
            sourceAudioUrl = proxiedAudioUrl,
            decoderPriority = playerSettings.decoderPriority,
            nvidiaRtxSuperResolutionEnabled = playerSettings.nvidiaRtxSuperResolutionEnabled,
            onError = onError,
        )
        if (!switched) controller.attach(
            sourceUrl = proxiedVideoUrl,
            sourceHeaders = channel.headers,
            sourceAudioUrl = proxiedAudioUrl,
            playWhenReady = true,
            initialPositionMs = 0L,
            decoderPriority = playerSettings.decoderPriority,
            nvidiaRtxSuperResolutionEnabled = playerSettings.nvidiaRtxSuperResolutionEnabled,
            onError = onError,
        )
        // A dead stream says nothing by itself: no picture after a while counts as broken.
        if (channel.sourceId == SportsHighlights.SOURCE_ID) return@LaunchedEffect
        delay(3_000)
        var gaveUp = 0
        var waited = 0
        var picture = false
        val hangs = StallWatch()
        while (true) {
            when (val state = withContext(Dispatchers.IO) { controller.streamState() }) {
                NativePlayerController.StreamState.PICTURE, NativePlayerController.StreamState.STANDING -> {
                    picture = true
                    gaveUp = 0
                    val hung = hangs.note(state == NativePlayerController.StreamState.STANDING, System.currentTimeMillis())
                    if (hung && SportsSettings.nextWhenHanging()) {
                        giveWay()
                        return@LaunchedEffect
                    }
                }
                NativePlayerController.StreamState.GAVE_UP -> if (++gaveUp >= 2) {
                    failed += 1
                    return@LaunchedEffect
                }
                else -> if (!picture && ++waited >= 18) {
                    giveWay()
                    return@LaunchedEffect
                }
            }
            delay(1_000)
        }
    }

    // Diagnostics: a highlight that stays black prints why here (no handle yet, still loading,
    // playing at some size, or shrunk to 1dp behind a cover) instead of failing silently.
    LaunchedEffect(controller, channel.key, streamUrl) {
        com.nuvio.app.features.youtube.OneTubeDebugLog.line(
            "sportsInlinePlayer attach channel=${channel.key} url=${streamUrl.take(90)} " +
                "cover=${com.nuvio.app.core.ui.NativeVideoCover.active} " +
                "hostDisplayable=${host.isDisplayable} hostSize=${host.width}x${host.height}",
        )
        for (waitMs in listOf(2_000L, 4_000L, 6_000L, 13_000L)) {
            delay(waitMs)
            val snapshot = withContext(Dispatchers.IO) {
                runCatching { controller.snapshot().toString() + " " + controller.debugStats() }
                    .getOrDefault("snapshot-failed")
            }
            com.nuvio.app.features.youtube.OneTubeDebugLog.line(
                "sportsInlinePlayer poll channel=${channel.key} cover=${com.nuvio.app.core.ui.NativeVideoCover.active} " +
                    "hostDisplayable=${host.isDisplayable} hostSize=${host.width}x${host.height} $snapshot",
            )
        }
    }

    // Place and size come in the page's own scale; only the video window inside uses the screen's.
    // Measured in the wrong one, the picture sat beside its place and too small.
    androidx.compose.foundation.layout.Box(modifier.background(Color.Black)) {
        // Covered by a menu or dialog: keep the video out of the way (see NativeVideoCover).
        CompositionLocalProvider(LocalDensity provides platformDensity) {
            SwingPanel(
                factory = { host },
                modifier = if (com.nuvio.app.core.ui.NativeVideoCover.active) {
                    Modifier.align(androidx.compose.ui.Alignment.BottomEnd).requiredSize(1.dp)
                } else {
                    Modifier.fillMaxSize()
                },
                background = Color.Black,
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: String, live: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
    ) {
        if (live) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(SportsLive))
        }
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.7.sp,
        )
        Text(count, fontSize = 11.sp, color = SportsMuted)
    }
}

@Composable
private fun EmptyPanel(text: String) {
    Box(
        Modifier.fillMaxWidth().height(110.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SportsPanel)
            .border(1.dp, SportsBorder, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 12.sp, color = SportsMuted)
    }
}

@Composable
internal fun TeamMark(name: String?, badge: String?, color: Color, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (badge.isNullOrBlank()) {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(size * 0.24f)).background(color)
                    .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(size * 0.24f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    sportsTeamAbbr(name.orEmpty()),
                    fontSize = (size.value * 0.28f).sp,
                    fontWeight = FontWeight.Black,
                    color = if (color.luminance() > 0.62f) Color(0xFF0B0B0C) else Color.White,
                    maxLines = 1,
                )
            }
        } else {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = badge,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(1.dp),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}

private fun eventClock(event: SportsEvent): String {
    val millis = event.startEpochMs
    if (millis != null) {
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
    }
    event.time?.take(5)?.takeIf { it.isNotBlank() }?.let { return it }
    rawInstant(event.date)?.let { instant ->
        return instant.atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
    }
    return "TBD"
}

private fun shortEventDate(event: SportsEvent): String {
    val millis = event.startEpochMs
    if (millis != null) {
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
    }
    rawInstant(event.date)?.let { instant ->
        return instant.atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
    }
    val raw = event.date.orEmpty()
    return if ('T' in raw) raw.substringBefore('T') else raw
}

/** Feeds write `2026-11-16T15:00Z` (no seconds); Instant.parse rejects it. */
private fun rawInstant(value: String?): Instant? {
    val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { Instant.parse(raw) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
}

@Composable
private fun SportsTab(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (active) SportsAccent else SportsPanel)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) Color(0xFF0B0B0C) else SportsMuted,
        )
    }
}

@Composable
private fun MatchRow(event: SportsEvent, hideScores: Boolean, onClick: () -> Unit) {
    val homeColor = sportsTeamColor(event.homeTeam.orEmpty(), event.homeColor, event.homeAltColor)
    val awayColor = sportsTeamColor(event.awayTeam.orEmpty(), event.awayColor, event.awayAltColor)
    Row(
        Modifier.fillMaxWidth().height(60.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SportsPanel)
            .border(1.dp, if (event.isLive) SportsLive.copy(alpha = 0.4f) else SportsBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(4.dp).fillMaxHeight()) {
            Box(Modifier.fillMaxWidth().weight(1f).background(homeColor))
            Box(Modifier.fillMaxWidth().weight(1f).background(awayColor))
        }
        Column(Modifier.width(86.dp).padding(start = 10.dp)) {
            Text(
                if (event.isLive) "LIVE" else if (event.isFinished) "FT" else eventClock(event),
                fontSize = 10.5.sp,
                fontWeight = if (event.isLive) FontWeight.Bold else FontWeight.SemiBold,
                color = if (event.isLive) SportsLive else Color.White,
            )
            Text(
                shortEventDate(event),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
            )
        }
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            TeamMark(event.homeTeam, event.homeBadge, homeColor, 22.dp)
            Text(
                event.homeTeam ?: "TBD",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!hideScores && (event.isLive || event.isFinished)) {
                Text("${event.homeScore ?: 0}", fontSize = 15.sp, fontWeight = FontWeight.Black)
            }
        }
        Text("v", fontSize = 10.5.sp, color = SportsMuted, modifier = Modifier.padding(horizontal = 8.dp))
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (!hideScores && (event.isLive || event.isFinished)) {
                Text("${event.awayScore ?: 0}", fontSize = 15.sp, fontWeight = FontWeight.Black)
            }
            Text(
                event.awayTeam ?: "TBD",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TeamMark(event.awayTeam, event.awayBadge, awayColor, 22.dp)
        }
        Spacer(Modifier.width(10.dp))
    }
}

@Composable
private fun TeamPane(
    teamId: String?,
    data: TeamPageData?,
    loading: Boolean,
    pinned: Boolean,
    hideScores: Boolean,
    onBack: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenEvent: (String) -> Unit,
    onWatch: (String) -> Unit,
) {
    val teamColor = sportsTeamColor(
        data?.team?.name ?: teamId.orEmpty(),
        data?.team?.color,
        data?.team?.altColor,
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SportsPanel)
                .background(
                    Brush.horizontalGradient(
                        0f to teamColor.copy(alpha = 0.55f),
                        0.6f to teamColor.copy(alpha = 0.14f),
                        1f to Color.Transparent,
                    ),
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr("Back"),
                    tint = SportsMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            TeamMark(data?.team?.name, data?.team?.badgeUrl, teamColor, 64.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    data?.team?.name ?: "Team",
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        data?.team?.leagueName,
                        data?.team?.stadium,
                        data?.team?.country,
                    ).joinToString(" · "),
                    fontSize = 11.sp,
                    color = SportsDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = SportsAccent, strokeWidth = 2.dp)
            }
            data?.team?.name?.let { name ->
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(SportsAccent)
                        .clickable { onWatch(name) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF0B0B0C),
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        tr("Watch"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF0B0B0C),
                    )
                }
            }
            Row(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(if (pinned) SportsAccent.copy(alpha = 0.18f) else SportsPanel)
                    .border(1.dp, if (pinned) SportsAccent.copy(alpha = 0.5f) else SportsBorder, RoundedCornerShape(999.dp))
                    .clickable(onClick = onTogglePin)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Filled.Star,
                    contentDescription = null,
                    tint = if (pinned) SportsAccent else SportsMuted,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    if (pinned) "Following" else "Follow",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (pinned) Color.White else SportsMuted,
                )
            }
        }

        data?.team?.description?.takeIf { it.isNotBlank() }?.let {
            Text(it, fontSize = 11.5.sp, color = SportsMuted, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }

        if (data != null) {
            if (data.next.isNotEmpty()) {
                SectionHeader(tr("Next matches"), "${data.next.size}")
                data.next.forEach { event -> MatchRow(event, hideScores) { onOpenEvent(event.id) } }
            }
            if (data.last.isNotEmpty()) {
                SectionHeader(tr("Recent results"), "${data.last.size}")
                data.last.forEach { event -> MatchRow(event, hideScores) { onOpenEvent(event.id) } }
            }
            if (!loading && data.next.isEmpty() && data.last.isEmpty()) {
                EmptyPanel(tr("No fixtures listed for this team right now."))
            }
        } else if (!loading) {
            EmptyPanel(tr("Team details are not available."))
        }
    }
}

/* -------------------------------------------------------------------- event */

@Composable
private fun EventGameActions(
    event: SportsEvent?,
    channels: List<LiveChannel>,
    reminder: SportsReminder?,
    recordingRequest: SportsRecordRequest?,
    isRecording: Boolean,
    remindersAutoSwitch: Boolean,
    onToggleReminder: (SportsEvent) -> Unit,
    onToggleAutoSwitch: (SportsEvent, Boolean) -> Unit,
    onRecord: (SportsEvent) -> Unit,
    onCancelRecord: (SportsEvent) -> Unit,
) {
    val current = event ?: return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!current.isLive && !current.isFinished && current.startEpochMs != null) {
            TextButton(onClick = { onToggleReminder(current) }) {
                Text(if (reminder != null) tr("🔔 Reminder set") else tr("🔔 Remind me"))
            }
            if (reminder != null) {
                val auto = reminder.autoSwitch ?: remindersAutoSwitch
                TextButton(onClick = { onToggleAutoSwitch(current, !auto) }) {
                    Text(if (auto) tr("⏩ Auto-switch on") else tr("⏩ Auto-switch"))
                }
            }
        }
        if (!current.isFinished && current.startEpochMs != null && channels.isNotEmpty()) {
            TextButton(onClick = {
                if (recordingRequest != null || isRecording) onCancelRecord(current) else onRecord(current)
            }) {
                Text(if (recordingRequest != null || isRecording) tr("● Recording set") else tr("● Record"))
            }
        }
    }
}

@Composable
private fun SportsRecordDialog(
    event: SportsEvent,
    channels: List<LiveChannel>,
    onSchedule: (LiveChannel, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = remember(channels) { channels.distinctBy { it.key }.take(20) }
    var selectedKey by remember(event.id) {
        mutableStateOf(
            SportsSettings.pickedChannel(event.id)
                ?: SportsSettings.teamChannel(event.homeTeamId)
                ?: SportsSettings.teamChannel(event.awayTeamId)
                ?: SportsSettings.leagueChannel(event.leagueId)
                ?: choices.firstOrNull()?.key,
        )
    }
    var minutes by remember(event.id) { mutableStateOf(180) }
    val selected = choices.firstOrNull { it.key == selectedKey }
    val start = event.startEpochMs ?: System.currentTimeMillis()
    val startsAt = if (event.isLive) System.currentTimeMillis() else
        (start - maxOf(5, com.nuvio.app.features.iptv.IptvSettingsStore.load().recordPreMinutes) * 60_000L)
            .coerceAtLeast(System.currentTimeMillis())
    val hls = selected?.url?.substringBefore('?')?.endsWith(".m3u8", ignoreCase = true) == true
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Record {0}", event.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Choose a channel and recording length. The app must stay open at the scheduled time; desktop recording needs a direct stream URL (not HLS)."), color = SportsMuted)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp)) {
                    items(choices, key = { it.key }) { channel ->
                        TextButton(onClick = { selectedKey = channel.key }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                (if (channel.key == selectedKey) "✓  " else "") + channel.name + " · " + channel.group,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { minutes = (minutes - 30).coerceAtLeast(60) }) { Text(tr("− 30 min")) }
                    Text("${minutes / 60}h ${minutes % 60}m")
                    TextButton(onClick = { minutes = (minutes + 30).coerceAtMost(360) }) { Text(tr("+ 30 min")) }
                }
                Text(
                    if (hls) tr("This channel uses HLS and can't be recorded by the desktop DVR.")
                    else if (event.isLive) tr("Starts now · stops after the selected length (plus Live TV padding).")
                    else tr("Starts at {0} · stops after the selected length (plus Live TV padding).", eventTimeFormatter.format(Instant.ofEpochMilli(startsAt).atZone(ZoneId.systemDefault()))),
                    color = if (hls) SportsLive else SportsMuted,
                    fontSize = 11.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { selected?.let { onSchedule(it, minutes) }; onDismiss() },
                enabled = selected != null && !hls,
            ) { Text(if (event.isLive) "Record" else tr("Schedule recording")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun FixSportsChannelDialog(
    event: SportsEvent,
    channels: List<LiveChannel>,
    matches: List<LiveChannel>,
    onPickForGame: (String) -> Unit,
    onPickForTeam: (String, String) -> Unit,
    onPickForLeague: (String, String) -> Unit,
    onBlock: (String) -> Unit,
    onUnblock: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember(event.id) { mutableStateOf("") }
    var selectedKey by remember(event.id) { mutableStateOf(SportsSettings.pickedChannel(event.id)) }
    val blockedKeys = remember(event.id) { androidx.compose.runtime.mutableStateListOf<String>().apply {
        addAll(SportsSettings.blockedChannels(event.id))
    } }
    val visible = remember(channels, matches, query) {
        val q = query.trim()
        if (q.isBlank()) {
            // Default: only the channels that actually carry this game. Everything else
            // is reachable by typing in the search box.
            matches.distinctBy { it.key }
        } else {
            (matches + channels).distinctBy { it.key }
                .filter { it.name.contains(q, ignoreCase = true) || it.group.contains(q, ignoreCase = true) }
        }
    }
    val selected = visible.firstOrNull { it.key == selectedKey } ?: channels.firstOrNull { it.key == selectedKey }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Fix channel")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Choose the right channel, or block a wrong match for this game."), color = SportsMuted)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(tr("Search channels")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (query.isBlank() && matches.isEmpty()) {
                    Text(
                        tr("No channels were found for this game. Search above to pick one."),
                        color = SportsMuted,
                        fontSize = 12.sp,
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(visible, key = { it.key }) { channel ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { selectedKey = channel.key }, modifier = Modifier.weight(1f)) {
                                Text(
                                    (if (selectedKey == channel.key) "✓  " else "") + channel.name +
                                        channel.group.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            when {
                                channel.key in blockedKeys -> TextButton(onClick = {
                                    onUnblock(channel.key)
                                    blockedKeys.remove(channel.key)
                                }) { Text(tr("Allow again")) }
                                channel in matches -> TextButton(onClick = {
                                    onBlock(channel.key)
                                    blockedKeys.add(channel.key)
                                }) { Text(tr("Not this")) }
                            }
                        }
                    }
                }
                selected?.let { channel ->
                    Text(tr("Use {0} for:", channel.name), fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onPickForGame(channel.key) }) { Text(tr("This game")) }
                        event.homeTeamId?.let { id ->
                            TextButton(onClick = { onPickForTeam(id, channel.key) }) { Text("${event.homeTeam ?: "Home"} games") }
                        }
                        event.awayTeamId?.let { id ->
                            TextButton(onClick = { onPickForTeam(id, channel.key) }) { Text("${event.awayTeam ?: "Away"} games") }
                        }
                        event.leagueId?.let { id ->
                            TextButton(onClick = { onPickForLeague(id, channel.key) }) { Text(tr("League")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
    )
}

/** The picture is a window of its own and swallows the wheel: what is scrolled over it moves the page through here. */
private object SportsPageScroll {
    val steps = kotlinx.coroutines.flow.MutableSharedFlow<Float>(extraBufferCapacity = 64, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
}

@Composable
internal fun EventPane(
    data: EventPageData?,
    loading: Boolean,
    hideScores: Boolean,
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    channelsLoading: Boolean,
    onPlayChannel: (LiveChannel) -> Unit,
    /** The channels offered for this game, in the order shown. */
    onOffered: (List<LiveChannel>) -> Unit = {},
    inlineChannel: LiveChannel?,
    hideVideo: Boolean,
    reminder: SportsReminder?,
    recordingRequest: SportsRecordRequest?,
    isRecording: Boolean,
    recordingMessage: String?,
    remindersAutoSwitch: Boolean,
    onToggleReminder: (SportsEvent) -> Unit,
    onToggleAutoSwitch: (SportsEvent, Boolean) -> Unit,
    onFixChannel: (SportsEvent) -> Unit,
    onRecord: (SportsEvent) -> Unit,
    onCancelRecord: (SportsEvent) -> Unit,
    onPlayGame: (SportsEvent) -> Unit,
    onPlayHighlight: (SportsHighlightVideo) -> Unit = {},
    onBack: () -> Unit,
    onOpenTeam: (String) -> Unit,
    inlinePlayer: @Composable (LiveChannel, Modifier) -> Unit,
) {
    val event = data?.event
    val homeColor = sportsTeamColor(event?.homeTeam.orEmpty(), event?.homeColor, event?.homeAltColor)
    val awayColor = sportsTeamColor(event?.awayTeam.orEmpty(), event?.awayColor, event?.awayAltColor)

    var highlights by remember(event?.id) { mutableStateOf<List<SportsHighlightVideo>>(emptyList()) }
    var highlightsLoading by remember(event?.id) { mutableStateOf(false) }
    LaunchedEffect(event?.id) {
        val current = event ?: return@LaunchedEffect
        if (!current.isFinished) return@LaunchedEffect
        highlightsLoading = true
        highlights = runCatching { SportsHighlights.load(current, data?.videos.orEmpty()) }.getOrDefault(emptyList())
        highlightsLoading = false
    }

    val now = rememberNow()
    // Looking through every channel takes a moment, so not while drawing.
    var matched by remember(event?.id) { mutableStateOf<List<LiveChannel>?>(null) }
    LaunchedEffect(event, channels, programs, now / 60_000L, hideVideo) {
        val current = event ?: return@LaunchedEffect
        matched = withContext(Dispatchers.Default) {
            runCatching {
                // More than are shown, so German ones further down are not cut off.
                SportsLanguage.sections(matchSportsChannels(current, channels, programs, now, limit = 400))
                    .flatMap { (_, own) -> own.take(EventChannelLimit) }
            }.getOrDefault(emptyList())
        }
    }

    // The first of every language are tried in the background, then the list is put in order once.
    var checkedOrder by remember(event?.id) { mutableStateOf<List<LiveChannel>?>(null) }
    val soon = event != null && !event.isFinished && (event.isLive || (event.startEpochMs ?: Long.MAX_VALUE) - now < 60 * 60_000L)
    LaunchedEffect(event?.id, soon, matched?.map { it.key }, inlineChannel?.key) {
        val found = matched.orEmpty()
        if (!soon || found.isEmpty()) return@LaunchedEffect
        // The channel that was just started gets its connection first.
        delay(4_000)
        IptvStreamCheck.run(SportsLanguage.sections(found).flatMap { it.second.take(8) }.take(24), inlineChannel)
        checkedOrder = SportsLanguage.sections(found).flatMap { IptvStreamCheck.sorted(it.second) }
    }
    val offered = checkedOrder?.takeIf { order -> order.size == matched?.size && matched?.all { it in order } == true } ?: matched
    LaunchedEffect(offered) { onOffered(offered.orEmpty()) }

    val page = rememberScrollState()
    val density = LocalDensity.current.density
    LaunchedEffect(page) { SportsPageScroll.steps.collect { page.dispatchRawDelta(it * density) } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 1050.dp
        if (wide) {
            // The game with its picture right below and, beside both, the channels showing it over the
            // whole height. Everything else (stats, scoring, players) follows further down.
            val listWidth = (maxWidth * 0.31f).coerceIn(360.dp, 520.dp)
            val pageHeight = (maxHeight - 76.dp).coerceAtLeast(460.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(page)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EventTopRow(event, loading, onBack)
                Row(Modifier.fillMaxWidth().height(pageHeight), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        EventScoreCard(event, hideScores, homeColor, awayColor, Modifier.fillMaxWidth().height(EventScoreHeight), true, onOpenTeam)
                        EventVideoPanel(
                            event,
                            inlineChannel,
                            hideVideo,
                            onPlayGame,
                            inlinePlayer = inlinePlayer,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                    EventChannelsPanel(
                        event, offered, programs, now, inlineChannel, channelsLoading, channels.isNotEmpty(),
                        onPlayChannel, onFixChannel, onPlayGame, Modifier.width(listWidth).fillMaxHeight(),
                    )
                }
                EventGameActions(event, channels, reminder, recordingRequest, isRecording, remindersAutoSwitch,
                    onToggleReminder, onToggleAutoSwitch, onRecord, onCancelRecord)
                recordingMessage?.let { Text(it, color = SportsMuted, fontSize = 11.sp) }
                if (event?.isFinished == true) {
                    SectionHeader("HIGHLIGHTS", "${highlights.size}")
                    HighlightsPanel(highlights, highlightsLoading, onPlayHighlight)
                }
                event?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 11.5.sp, color = SportsMuted, maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
                data?.errors?.firstOrNull()?.let {
                    Text(it, fontSize = 11.sp, color = Color(0xFFFF8A9B))
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(page)
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EventTopRow(event, loading, onBack)
                EventScoreCard(event, hideScores, homeColor, awayColor, onOpenTeam = onOpenTeam)
                EventChannelsPanel(
                    event, offered, programs, now, inlineChannel, channelsLoading, channels.isNotEmpty(),
                    onPlayChannel, onFixChannel, onPlayGame, Modifier.fillMaxWidth().height(340.dp),
                )
                EventVideoPanel(event, inlineChannel, hideVideo, onPlayGame, inlinePlayer = inlinePlayer)
                EventGameActions(event, channels, reminder, recordingRequest, isRecording, remindersAutoSwitch,
                    onToggleReminder, onToggleAutoSwitch, onRecord, onCancelRecord)
                recordingMessage?.let { Text(it, color = SportsMuted, fontSize = 11.sp) }
                if (event?.isFinished == true) {
                    SectionHeader("HIGHLIGHTS", "${highlights.size}")
                    HighlightsPanel(highlights, highlightsLoading, onPlayHighlight)
                }
                event?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 11.5.sp, color = SportsMuted, maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
                data?.errors?.firstOrNull()?.let {
                    Text(it, fontSize = 11.sp, color = Color(0xFFFF8A9B))
                }
            }
        }
    }
}

@Composable
private fun EventTopRow(
    event: SportsEvent?,
    loading: Boolean,
    onBack: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconButton(onClick = onBack, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = tr("Back"),
                tint = SportsMuted,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                event?.leagueName ?: "Match",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            event?.let {
                Text(formatEventTime(it), fontSize = 11.5.sp, color = SportsMuted)
            }
        }
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = SportsAccent, strokeWidth = 2.dp)
        }
    }
}

/** Height of the game above its picture. */
private val EventScoreHeight = 146.dp
/** So many channels are offered for one game. */
private const val EventChannelLimit = 15

private val QualityInFront = Regex("""^\s*[(\[]?(4K|UHD|FHD|HD|SD)[)\]]?\s*[:|\-]\s*""", RegexOption.IGNORE_CASE)
/** Playlists like to put a picture in front of the name. */
private val SignsInFront = Regex("""^[^\p{L}\p{N}(\[]+""")
private val QualityBehind = Regex("""\s+[(\[]?(4K|UHD|FHD|HD|SD)[)\]]?\s*$""", RegexOption.IGNORE_CASE)

/** "(FHD) : TNT SPORT 2" -> "TNT SPORT 2": the quality has its own badge in the list. */
internal fun sportsChannelLabel(name: String): String =
    name.replace(SignsInFront, "").replace(QualityInFront, "").replace(QualityBehind, "").trim().ifBlank { name }

/** The programme on now, unless the guide only repeats the channel's name. */
internal fun sportsProgramLine(channelName: String, title: String?): String? {
    fun plain(text: String) = text.lowercase().filter(Char::isLetterOrDigit)
    val shown = title?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return shown.takeIf { plain(it) != plain(channelName) && plain(sportsChannelLabel(it)) != plain(sportsChannelLabel(channelName)) }
}

/** What the background try found: a dot that says how well the channel runs. */
@Composable
private fun StreamSign(key: String) {
    val health = IptvStreamCheck.results[key]
    when {
        IptvStreamCheck.running[key] == true ->
            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = SportsMuted, strokeWidth = 1.5.dp)
        health != null -> {
            val (color, label) = when (health.level) {
                IptvStreamCheck.Level.GOOD -> Color(0xFF5FD38D) to "Good"
                IptvStreamCheck.Level.FAIR -> Color(0xFFFFCE54) to "Fair"
                IptvStreamCheck.Level.DEAD -> Color(0xFFE05A4F) to "Offline"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(999.dp)).background(color))
                Text(if (health.level == IptvStreamCheck.Level.GOOD && health.height != null) "${health.height}p" else label, fontSize = 11.5.sp, color = SportsMuted)
            }
        }
    }
}

/** The channels showing this game. One click plays it in the picture below. */
@Composable
private fun EventChannelsPanel(
    event: SportsEvent?,
    /** Null while they are being looked for. */
    matched: List<LiveChannel>?,
    programs: Map<String, List<EpgProgram>>,
    now: Long,
    playing: LiveChannel?,
    loading: Boolean,
    hasChannels: Boolean,
    onPlay: (LiveChannel) -> Unit,
    onFix: (SportsEvent) -> Unit,
    onSearch: (SportsEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(SportsPanel)
            .border(1.dp, SportsBorder, RoundedCornerShape(16.dp)).padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Watch on"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            matched?.size?.takeIf { it > 0 }?.let { Text("$it", fontSize = 12.sp, color = SportsMuted) }
            Spacer(Modifier.weight(1f))
            if (event != null && hasChannels) {
                Text(
                    if (matched.isNullOrEmpty()) tr("Pick a channel") else tr("Wrong channel?"),
                    fontSize = 11.5.sp,
                    color = SportsMuted,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onFix(event) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        if (matched.isNullOrEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                Text(
                    when {
                        loading || (matched == null && hasChannels) -> tr("Looking through your channels…")
                        !hasChannels -> tr("Add a source in Live TV to watch from here.")
                        else -> tr("None of your channels seems to show this game.")
                    },
                    fontSize = 12.5.sp,
                    color = SportsMuted,
                )
                if (event != null && hasChannels && matched != null && !loading) {
                    Text(
                        tr("Search in Live TV"),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onSearch(event) }.padding(vertical = 4.dp),
                    )
                }
            }
            return@Column
        }
        // One section per language, German always first; every channel says which source it is from.
        val languages = remember(matched) { SportsLanguage.sections(matched) }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            languages.forEachIndexed { index, (language, own) ->
                item(key = "language:$language") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = if (index == 0) 6.dp else 16.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            languageTitle(language),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (language == SportsLanguage.GERMAN) Color.White else SportsMuted,
                        )
                        Text("${own.size}", fontSize = 11.5.sp, color = SportsDim)
                        Box(Modifier.weight(1f).height(1.dp).background(SportsBorder))
                    }
                }
                items(own, key = { it.key }) { channel ->
                    val on = channel.key == playing?.key
                    val title = programs[channel.key]?.firstOrNull { it.isLive(now) }?.title
                    Row(
                        Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) Color(0x2BFFFFFF) else Color(0x0AFFFFFF))
                            .clickable { onPlay(channel) }.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                    ) {
                        SportsImage(channel.logo, channel.name, 50.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                sportsChannelLabel(channel.name),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOfNotNull(channel.sourceName.ifBlank { null }, sportsProgramLine(channel.name, title) ?: channel.group.ifBlank { null })
                                    .joinToString("  ·  "),
                                fontSize = 12.sp,
                                color = SportsMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        (channel.quality ?: com.nuvio.app.features.iptv.qualityOf(channel.name))?.let {
                            SportsBadge(it, Color(0x1FFFFFFF), SportsMuted)
                        }
                        if (on) Text(tr("Playing"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White) else StreamSign(channel.key)
                    }
                }
            }
        }
    }
}

@Composable
private fun EventScoreCard(
    event: SportsEvent?,
    hideScores: Boolean,
    homeColor: Color = SportsMuted,
    awayColor: Color = SportsMuted,
    modifier: Modifier = Modifier.fillMaxWidth(),
    /** Less space around it: for the page with the picture below. */
    compact: Boolean = false,
    onOpenTeam: (String) -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(SportsPanel)
            .background(
                Brush.horizontalGradient(
                    0f to sportsBandColor(homeColor).copy(alpha = 0.50f),
                    0.5f to Color.Transparent,
                    1f to sportsBandColor(awayColor).copy(alpha = 0.50f),
                ),
            )
            .border(1.dp, SportsBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = if (compact) 10.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 16.dp, Alignment.CenterVertically),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (event?.isLive == true) SportsBadge("Live", SportsLive)
            else if (event?.isFinished == true) SportsBadge(tr("Full time"), Color(0x22FFFFFF), SportsMuted)
            event?.status?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 11.sp, color = SportsMuted)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreSide(event?.homeTeam, event?.homeBadge, Modifier.weight(1f)) {
                event?.homeTeamId?.let(onOpenTeam)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (!hideScores && (event?.hasScore == true || event?.isLive == true) &&
                    (event?.isLive == true || event?.isFinished == true)
                ) {
                    Text(
                        "${event?.homeScore ?: 0} - ${event?.awayScore ?: 0}",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                } else if (event?.isLive == true) {
                    Text("Live", fontSize = 20.sp, color = SportsMuted)
                } else {
                    Text("vs", fontSize = 20.sp, color = SportsMuted)
                }
                event?.venue?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 11.sp, color = SportsMuted)
                }
            }
            ScoreSide(event?.awayTeam, event?.awayBadge, Modifier.weight(1f)) {
                event?.awayTeamId?.let(onOpenTeam)
            }
        }
    }
}

@Composable
private fun EventVideoPanel(
    event: SportsEvent?,
    channel: LiveChannel?,
    hideVideo: Boolean,
    onPlayGame: (SportsEvent) -> Unit,
    inlinePlayer: @Composable (LiveChannel, Modifier) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
) {
    val homeColor = sportsTeamColor(event?.homeTeam.orEmpty(), event?.homeColor, event?.homeAltColor)
    val awayColor = sportsTeamColor(event?.awayTeam.orEmpty(), event?.awayColor, event?.awayAltColor)
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .background(
                Brush.linearGradient(
                    listOf(
                        sportsBandColor(homeColor).copy(alpha = 0.30f),
                        Color(0xFF101012),
                        sportsBandColor(awayColor).copy(alpha = 0.26f),
                    ),
                ),
            )
            .border(1.dp, SportsBorder, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (channel != null) {
            inlinePlayer(channel, if (hideVideo) Modifier.size(1.dp) else Modifier.fillMaxSize())
            Row(
                Modifier.align(Alignment.BottomStart).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SportsBadge("Live", SportsLive)
                Text(
                    channel.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Column(
                Modifier.align(Alignment.BottomStart).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (event?.isLive == true) SportsBadge("Live", SportsLive)
                Text(event?.leagueName.orEmpty(), fontSize = 10.5.sp, color = Color.White.copy(alpha = 0.85f))
                Text(
                    listOfNotNull(event?.homeTeam, event?.awayTeam).joinToString("  v  ").ifBlank { event?.title.orEmpty() },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                event?.let {
                    Text(formatEventTime(it), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.9f))
                }
            }
            if (event?.isLive == true) {
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(SportsAccent)
                        .clickable { onPlayGame(event) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color(0xFF0B0B0C), modifier = Modifier.size(15.dp))
                    Text(tr("Watch live"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0B0B0C))
                }
            }
        }
    }
}

/** Condensed/recap/highlight/play rows for a finished game, each playing in the inline player. */
@Composable
private fun HighlightsPanel(
    videos: List<SportsHighlightVideo>,
    loading: Boolean,
    onPlay: (SportsHighlightVideo) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SportsPanel)
            .border(1.dp, SportsBorder, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (loading && videos.isEmpty()) {
            Row(
                Modifier.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = SportsAccent, strokeWidth = 2.dp)
                Text(tr("Loading highlights…"), fontSize = 11.5.sp, color = SportsMuted)
            }
        } else if (videos.isEmpty()) {
            Text(tr("No highlights found for this game."), fontSize = 11.5.sp, color = SportsMuted, modifier = Modifier.padding(6.dp))
        } else {
            videos.forEach { video ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onPlay(video) }
                        .padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.width(92.dp).height(52.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(SportsPanelRaised),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (video.youtubeId != null) {
                            AsyncImage(
                                model = "https://i.ytimg.com/vi/${video.youtubeId}/hqdefault.jpg",
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(video.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(SportsHighlights.detail(video), fontSize = 10.5.sp, color = SportsMuted, maxLines = 1)
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(SportsAccent)
                            .clickable { onPlay(video) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(tr("Play"), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0B0B0C))
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreSide(name: String?, badge: String?, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(enabled = name != null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SportsImage(badge, name.orEmpty(), 54.dp)
        Text(
            name ?: "TBD",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SportsSettingsDialog(
    hideScores: Boolean,
    onHideScores: (Boolean) -> Unit,
    autoRefreshMinutes: Int,
    onAutoRefresh: (Int) -> Unit,
    onClearCache: () -> Unit,
    pins: List<PinnedTeam>,
    onPins: (List<PinnedTeam>) -> Unit,
    channelGroups: List<String>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Sports settings")) },
        text = {
            SportsSettingsBody(
                hideScores = hideScores,
                onHideScores = onHideScores,
                autoRefreshMinutes = autoRefreshMinutes,
                onAutoRefresh = onAutoRefresh,
                onClearCache = onClearCache,
                pins = pins,
                onPins = onPins,
                channelGroups = channelGroups,
                modifier = Modifier.width(470.dp).heightIn(max = 560.dp),
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
    )
}

/**
 * Sports settings for Settings → Sections → Sports: the same options as the gear menu in Sports,
 * saved to [SportsSettings]. Channel groups come from the Live TV channels loaded this session.
 */
@Composable
internal fun SportsSettingsPage(modifier: Modifier = Modifier) {
    var hideScores by remember { mutableStateOf(SportsSettings.hideScores()) }
    var autoRefreshMinutes by remember { mutableStateOf(SportsSettings.autoRefreshMinutes()) }
    var pins by remember { mutableStateOf(SportsSettings.pinnedTeams()) }
    val channels = com.nuvio.app.features.iptv.IptvSession.guide.channels
    val groups = remember(channels) { channels.map { it.group }.distinct().sorted() }
    SportsSettingsBody(
        hideScores = hideScores,
        onHideScores = {
            hideScores = it
            SportsSettings.setHideScores(it)
        },
        autoRefreshMinutes = autoRefreshMinutes,
        onAutoRefresh = {
            autoRefreshMinutes = it
            SportsSettings.setAutoRefreshMinutes(it)
        },
        onClearCache = { SportsRepository.clearCache() },
        pins = pins,
        onPins = {
            pins = it
            SportsSettings.setPinnedTeams(it)
        },
        channelGroups = groups,
        modifier = modifier,
    )
}

@Composable
private fun SettingSwitch(title: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!on) }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(hint, fontSize = 11.sp, color = SportsDim)
        }
        Box(
            Modifier.width(38.dp).height(22.dp).clip(RoundedCornerShape(999.dp)).background(if (on) Color(0xFFECECEE) else SportsPanelRaised),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier.padding(horizontal = 3.dp).size(16.dp).clip(RoundedCornerShape(999.dp))
                    .background(if (on) Color(0xFF101012) else SportsMuted),
            )
        }
    }
}

/** The Sports options themselves, shared by the gear dialog and the Settings page. */
@Composable
private fun SportsSettingsBody(
    hideScores: Boolean,
    onHideScores: (Boolean) -> Unit,
    autoRefreshMinutes: Int,
    onAutoRefresh: (Int) -> Unit,
    onClearCache: () -> Unit,
    pins: List<PinnedTeam>,
    onPins: (List<PinnedTeam>) -> Unit,
    channelGroups: List<String>,
    modifier: Modifier,
) {
    var scoreDelay by remember { mutableStateOf(SportsSettings.scoreDelayMinutes()) }
    var region by remember { mutableStateOf(SportsSettings.channelRegion()) }
    var preferred by remember { mutableStateOf(SportsSettings.preferredGroups()) }
    var groupQuery by remember { mutableStateOf("") }
            Column(
                modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SettingSwitch(tr("Hide scores"), "Spoiler-free browsing: scores only appear on the match page", hideScores, onHideScores)
                var nextWhenHanging by remember { mutableStateOf(SportsSettings.nextWhenHanging()) }
                SettingSwitch(
                    tr("Next channel when one hangs"),
                    "Stands still for 10 seconds or three times in a minute: the next channel of the game takes over, the same language first",
                    nextWhenHanging,
                ) {
                    nextWhenHanging = it
                    SportsSettings.setNextWhenHanging(it)
                }

                Column {
                    Text(tr("Auto refresh"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        tr("How often the hub reloads today's matches"),
                        fontSize = 11.sp,
                        color = SportsDim,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 2, 5, 10).forEach { minutes ->
                            val active = autoRefreshMinutes == minutes
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(if (active) SportsAccent else SportsPanel)
                                    .clickable { onAutoRefresh(minutes) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    if (minutes == 0) "Off" else "$minutes min",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) Color(0xFF0B0B0C) else SportsMuted,
                                )
                            }
                        }
                    }
                }

                SportsSettingChips(
                    title = tr("Score delay"),
                    description = tr("IPTV runs behind the live game. Scores, clocks and results wait this long so they don't show before you see them."),
                    options = listOf(0, 1, 2, 3, 5, 10).map { (if (it == 0) "Off" else "$it min") to it },
                    selected = scoreDelay,
                    onSelect = {
                        scoreDelay = it
                        SportsSettings.setScoreDelayMinutes(it)
                    },
                )

                SportsSettingChips(
                    title = tr("Channels from"),
                    description = tr("Each game lists this region's (or language's) channels first."),
                    options = listOf("Any" to "") + SportsChannelRegions.map { it.first to it.first },
                    selected = region,
                    onSelect = {
                        region = it
                        SportsSettings.setChannelRegion(it)
                    },
                )

                SearchedSources()

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("Preferred channel groups"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(
                        tr("Channels in these Live TV groups go to the top of every game's list (your UK sports channels, say)."),
                        fontSize = 11.sp,
                        color = SportsDim,
                    )
                    if (preferred.isNotEmpty()) {
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            preferred.forEach { group ->
                                Box(
                                    Modifier.clip(RoundedCornerShape(999.dp))
                                        .background(SportsAccent)
                                        .clickable {
                                            preferred = preferred - group
                                            SportsSettings.setPreferredGroups(preferred)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text("$group  ✕", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF0B0B0C))
                                }
                            }
                        }
                    }
                    if (channelGroups.isEmpty()) {
                        Text(tr("Add a Live TV playlist to pick its groups here."), fontSize = 11.sp, color = SportsDim)
                    } else {
                        androidx.compose.material3.OutlinedTextField(
                            value = groupQuery,
                            onValueChange = { groupQuery = it },
                            placeholder = { Text(tr("Find a group to add"), fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val matches = channelGroups
                            .filter { it !in preferred }
                            .filter { groupQuery.isBlank() || it.contains(groupQuery, ignoreCase = true) }
                            .sortedByDescending { it.contains("sport", ignoreCase = true) }
                            .take(8)
                        matches.forEach { group ->
                            Text(
                                "+ $group",
                                fontSize = 12.sp,
                                color = SportsMuted,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        preferred = preferred + group
                                        SportsSettings.setPreferredGroups(preferred)
                                        groupQuery = ""
                                    }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                if (pins.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(tr("Arrange My Sports"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(tr("The order of your teams' rows on My Sports"), fontSize = 11.sp, color = SportsDim)
                        pins.forEachIndexed { index, team ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(team.name, fontSize = 12.5.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                TextButton(
                                    onClick = {
                                        val list = pins.toMutableList()
                                        java.util.Collections.swap(list, index, index - 1)
                                        onPins(list)
                                    },
                                    enabled = index > 0,
                                ) { Text("▲", fontSize = 11.sp) }
                                TextButton(
                                    onClick = {
                                        val list = pins.toMutableList()
                                        java.util.Collections.swap(list, index, index + 1)
                                        onPins(list)
                                    },
                                    enabled = index < pins.lastIndex,
                                ) { Text("▼", fontSize = 11.sp) }
                            }
                        }
                    }
                }

                TextButton(onClick = onClearCache) {
                    Text(tr("Clear cached sports data"), fontSize = 12.sp, color = SportsMuted)
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "DATA",
                        fontSize = 9.5.sp,
                        letterSpacing = 1.3.sp,
                        color = SportsDim,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        tr("Schedules, scores, tables and results come from ") +
                            SportsDataClient.credits.joinToString(", ") + ".",
                        fontSize = 10.5.sp,
                        color = SportsDim,
                    )
                    Text(
                        tr("Data is unofficial and may be delayed or incomplete."),
                        fontSize = 10.5.sp,
                        color = SportsDim,
                    )
                }
            }
}

/* ------------------------------------------------------------------ pieces */
@Composable
private fun SportsBadge(text: String, background: Color, foreground: Color = Color.White) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp)).background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text.uppercase(Locale.US),
            fontSize = 8.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.6.sp,
            color = foreground,
        )
    }
}

@Composable
private fun SportsImage(url: String?, fallback: String, size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(SportsPanelRaised),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            fallback.trim().take(2).uppercase(Locale.US).ifBlank { "?" },
            fontSize = (size.value * 0.3f).sp,
            fontWeight = FontWeight.Bold,
            color = SportsMuted,
        )
        url?.takeIf { it.isNotBlank() }?.let {
            AsyncImage(
                model = it,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

private val eventTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE d MMM · HH:mm", Locale.getDefault())

private fun formatEventTime(event: SportsEvent): String {
    val millis = event.startEpochMs
    if (millis != null) {
        return eventTimeFormatter.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    }
    return listOfNotNull(event.date, event.time).joinToString(" ").ifBlank { "Time TBD" }
}

/** Re-reads the clock so live badges and progress bars appear without a refresh. */
@Composable
private fun rememberNow(periodMs: Long = 30_000L): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(periodMs)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** A labelled row of choice chips in Sports settings. */
@Composable
private fun <T> SportsSettingChips(
    title: String,
    description: String,
    options: List<Pair<String, T>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(description, fontSize = 11.sp, color = SportsDim)
        Spacer(Modifier.height(8.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (label, value) ->
                val active = value == selected
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (active) SportsAccent else SportsPanel)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        label,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) Color(0xFF0B0B0C) else SportsMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun languageTitle(language: SportsLanguage): String = when (language) {
    SportsLanguage.GERMAN -> tr("German")
    SportsLanguage.ENGLISH -> tr("English")
    SportsLanguage.SPANISH -> tr("Spanish")
    SportsLanguage.FRENCH -> tr("French")
    SportsLanguage.ITALIAN -> tr("Italian")
    SportsLanguage.PORTUGUESE -> tr("Portuguese")
    SportsLanguage.TURKISH -> tr("Turkish")
    SportsLanguage.ARABIC -> tr("Arabic")
    SportsLanguage.DUTCH -> tr("Dutch")
    SportsLanguage.POLISH -> tr("Polish")
    SportsLanguage.OTHER -> tr("Other languages")
}

/** Counts up with every tap below, so the page behind looks again. */
private var sourcesChanged by mutableStateOf(0)

/** Your logins and lists as words to tap: does Sports look for games in it? */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SearchedSources() {
    val sources = remember { IptvSourceStore.load().filter { it.enabled } }
    if (sources.size < 2) return
    var off by remember { mutableStateOf(SportsSettings.sourcesOff()) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Search for games in"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text(tr("Which of your Live TV logins and lists Sports looks through."), fontSize = 11.sp, color = SportsDim)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            sources.forEach { source ->
                val on = source.id !in off
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(if (on) SportsAccent else Color(0x1AFFFFFF))
                        .clickable { off = if (on) off + source.id else off - source.id; SportsSettings.setSourcesOff(off); sourcesChanged++ }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) { Text(source.name, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color(0xFF0B0B0C) else SportsDim) }
            }
        }
    }
}
