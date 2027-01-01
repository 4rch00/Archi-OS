package com.nuvio.app.features.iptv
import com.nuvio.app.core.i18n.tr
import androidx.compose.material.icons.filled.History
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import com.nuvio.app.core.ui.CoverNativeVideo
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.graphiteBackdrop
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import com.nuvio.app.core.ui.secondaryClickAt
import com.nuvio.app.features.player.desktop.DesktopPlayerFullscreen
import com.nuvio.app.features.player.desktop.PlayerVideoActiveEffect
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.SubtitleTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser
private val channelTileColors = listOf(
Color(0xFFE53935),
Color(0xFF1E88E5),
Color(0xFF26A69A),
Color(0xFF8E24AA),
Color(0xFF43A047),
Color(0xFF00ACC1),
Color(0xFF7CB342),
Color(0xFFF4511E),
Color(0xFF5E35B1),
Color(0xFFFB8C00),
Color(0xFFD81B60),
Color(0xFF3949AB),)
/** So long without a new drop after another try, and it counts as playing. */
private const val SHOWS_AGAIN_MS = 12_000L

internal data class PlaybackTarget(
val url: String,
val headers: Map<String, String>,
val title: String,
/** A separate audio stream (YouTube's adaptive audio); null when the video already carries its sound. */
val audioUrl: String? = null,
/** This is a Live TV recording (possibly from the share), not a channel. */
val isRecording: Boolean = false,
/** A replay from the provider's archive: it has a length, so it gets a seek bar. */
val isArchive: Boolean = false,)/** Live TV and on-demand playback for the desktop app. */
@Composable
internal fun IptvDesktopScreen(
onBack: () -> Unit,
initialSearch: String? = null,
favoriteChannelRequest: String? = null,
onFavoriteChannelHandled: () -> Unit = {
},
/** Opens a matched movie on the standard details page (Home's), or null when unavailable. */
onOpenMeta: (com.nuvio.app.features.home.MetaPreview) -> Unit = {
},) {
val sources = remember {
    mutableStateListOf<IptvSource>().apply {
        addAll(IptvSourceStore.load()) } }
val scope = rememberCoroutineScope()
val mainScroll = rememberScrollState()
val guide = IptvSession.guide
val loading = IptvSession.loading
// Saveable, not remembered: opening a matched title's details page unmounts this screen
// (the nav stack keeps its saveable state), and coming back must land on the same tab,
// group and search — the library spot you left, not the Live tab.
var onDemand by rememberSaveable {
    mutableStateOf(false) }
var seriesOnly by rememberSaveable {
    mutableStateOf(false) }
var activeTab by rememberSaveable {
    mutableStateOf("live") }
// Favourites come first: Live TV opens on them whenever there are any.
fun startGroup() = if (IptvFavoritesStore.load().isNotEmpty() || IptvTvFavorites.load().isNotEmpty()) "Favorites" else "All"
var selectedGroup by rememberSaveable {
    mutableStateOf(startGroup()) }
var selectedKey by rememberSaveable {
    mutableStateOf<String?>(null) }
var selectedMovieKey by rememberSaveable {
    mutableStateOf<String?>(null) }
/** The channel whose guide is being chosen by hand, if any. */
var guidePickerFor by remember {
    mutableStateOf<LiveChannel?>(null) }
/** The series whose episode list is open, if any (by key, so it survives the details page). */
var openSeriesKey by rememberSaveable {
    mutableStateOf<String?>(null) }
val openSeriesState = openSeriesKey?.let { key -> guide.movies.firstOrNull { it.key == key } }
var seriesLoading by remember {
    mutableStateOf(false) }
/** The movie whose own page is open, if any (by key, like the series). */
var openMovieKey by rememberSaveable {
    mutableStateOf<String?>(null) }
val openMovieState = openMovieKey?.let { key -> guide.movies.firstOrNull { it.key == key } }
/** Where the guide's left column is. */
var guidePlace by rememberSaveable { mutableStateOf(BrowserPlace.Start.save()) }
val channelListState = rememberLazyListState()
var search by rememberSaveable(initialSearch) {
    mutableStateOf(initialSearch.orEmpty()) }
var showAddSource by remember {
    mutableStateOf(false) }
var showAddonChannels by remember { mutableStateOf(false) }
var showFavoritesEditor by remember { mutableStateOf(false) }
var showSources by remember {
    mutableStateOf(false) }
var editingSource by remember {
    mutableStateOf<IptvSource?>(null) }
/** What a new source is, when it was chosen before the dialog opened. */
/** The last channel starts by itself once per visit. */
var autoPlayed by remember { mutableStateOf(false) }
var playing by remember {
    mutableStateOf<PlaybackTarget?>(null) }
// Player full screen (expand button / double-click / F11 with a channel playing) is
// DesktopPlayerFullscreen: it fills the window and hides the Live TV chrome + app navigation,
// while leaving it returns to the window state it came from (windowed, or F11 browsing).
// The programme a replay is playing, with the key of its channel (null when playing live).
var replaying by remember {
    mutableStateOf<Pair<String, EpgProgram>?>(null) }
// Multiview: up to four channels at once, shown in place of the single player.
// Four slots, one per tile; an empty slot is a tile with no channel yet.
var multiview by remember {
    mutableStateOf<List<PlaybackTarget?>?>(null) }
var playbackError by remember {
    mutableStateOf<String?>(null) }
var now by remember {
    mutableStateOf(System.currentTimeMillis()) }
var recordings by remember {
    mutableStateOf(IptvRecorder.recordings()) }
var smbConfig by remember {
    mutableStateOf(IptvSmbStore.load()) }
var sharedRecordings by remember {
    mutableStateOf<List<SharedRecording>>(emptyList()) }
var scanningShared by remember {
    mutableStateOf(false) }
/** Which share scan is current; a late result from an older one is ignored. */
var shareScanToken by remember {
    mutableStateOf(0L) }
var recordingsMessage by remember {
    mutableStateOf<String?>(null) }
var showRecordingSettings by remember {
    mutableStateOf(false) }
var exportProgress by remember {
    mutableStateOf<IptvRecordingExport.Progress?>(null) }
var exportTitle by remember {
    mutableStateOf<String?>(null) }
/** Reads the share's recording folders (the TV's and the phone's layouts). */
fun scanShare() {
    val config = smbConfig
    if (config == null) {
        sharedRecordings = emptyList()
        scanningShared = false
        return
    }
// A scan that was abandoned (cancelled, or the share settings changed under it) used to
// leave this flag set, and every later Refresh then returned silently — the list only came
// back after restarting the app. Refreshing now always supersedes an older scan instead.
val token = ++shareScanToken
scanningShared = true
scope.launch {
    val result = withContext(Dispatchers.IO) {
        runCatching {
            IptvSharedRecordings.scan(config) } }
    // An older scan finishing late must not overwrite a newer one's list or clear its flag.
    if (token != shareScanToken) return@launch
    result.onSuccess {
        sharedRecordings = it
    }.onFailure {
    recordingsMessage = "Couldn't read the share: ${it.message ?: it.javaClass.simpleName}"
}
scanningShared = false
}
}
fun refreshRecordings() {
    recordings = IptvRecorder.recordings()
    scanShare()
}
fun runRecordingJob(title: String, block: suspend ((IptvRecordingExport.Progress) -> Unit) -> Result<IptvRecordingExport.Info>) {
    if (exportProgress != null) return
    exportTitle = title
    scope.launch {
        exportProgress = IptvRecordingExport.Progress(tr("Starting"), 0L, 0L)
        val result = block {
            exportProgress = it }
        exportProgress = null
        exportTitle = null
        result.onSuccess {
            recordingsMessage = "Saved to ${it.destination}"
            recordings = IptvRecorder.recordings()
            if (smbConfig != null) scanShare()
        }.onFailure {
        recordingsMessage = it.message ?: it.javaClass.simpleName
    }
}
}
// This computer's favourites, and the TVs' (synced, in their form; matched to channels below).
val profiles by com.nuvio.app.features.profiles.ProfileRepository.state.collectAsState()
// Another profile came: its own list, never the one shown until now.
var ownFavorites by remember(profiles.activeProfile?.profileIndex) {
    mutableStateOf(IptvFavoritesStore.load()) }
var tvFavorites by remember(profiles.activeProfile?.profileIndex) {
    mutableStateOf(IptvTvFavorites.load()) }
var settings by remember {
    mutableStateOf(IptvSettingsStore.load()) }
var showSettings by remember {
    mutableStateOf(false) }
var playRetry by remember {
    mutableStateOf(0) }
var reconnecting by remember {
    mutableStateOf(false) }
// How often the channel on now has dropped in a row, and when it last did.
val drops = remember { intArrayOf(0) }
val droppedAt = remember { longArrayOf(0L) }
var playingChannel by remember { mutableStateOf<LiveChannel?>(null) }
// Copies of the channel that were already tried since one was picked by hand.
val triedCopies = remember { HashSet<String>() }
val channelMemory = remember { ChannelMemory(IptvSourceStore.dataDir().resolve("channel-memory.txt").toFile()) }
var livePlayerController by remember {
    mutableStateOf<PlayerEngineController?>(null) }
var liveSubtitleTracks by remember {
    mutableStateOf<List<SubtitleTrack>>(emptyList()) }
var liveCaptionsEnabled by remember {
    mutableStateOf(false) }
// What ran for a while without a drop is remembered as working.
LaunchedEffect(playing, playRetry) {
    val target = playing ?: return@LaunchedEffect
    val channel = playingChannel?.takeIf { it.name == target.title && !target.isArchive && !target.isRecording } ?: return@LaunchedEffect
    delay(SHOWS_AGAIN_MS)
    // It plays again: the reason why it did not is over.
    if (!reconnecting) playbackError = null
    delay(ChannelMemory.RUNS_WELL_MS - SHOWS_AGAIN_MS)
    if (playbackError == null && !reconnecting) withContext(Dispatchers.IO) { channelMemory.worked(channel.key) }
}
fun onLivePlayerReady(controller: PlayerEngineController) {
    livePlayerController = controller
    liveSubtitleTracks = controller.getSubtitleTracks()
    liveCaptionsEnabled = liveSubtitleTracks.any {
        it.isSelected }
}
fun toggleLiveCaptions() {
    val controller = livePlayerController ?: return
    val tracks = controller.getSubtitleTracks().ifEmpty {
        liveSubtitleTracks }
    liveSubtitleTracks = tracks
    if (liveCaptionsEnabled) {
        controller.setSubtitleVisible(false)
        controller.selectSubtitleTrack(-1)
        liveCaptionsEnabled = false
    }
else {
    val track = tracks.firstOrNull {
        it.isSelected } ?: tracks.firstOrNull() ?: return
    controller.selectSubtitleTrack(track.index)
    controller.setSubtitleVisible(true)
    liveCaptionsEnabled = true
}
}
LaunchedEffect(activeTab, smbConfig) {
    if (activeTab == "recordings") scanShare()
}
// The TVs' order first (their Favourites group), then this computer's stars in the order starred.
val favoriteOrder = remember(guide.channels, ownFavorites, tvFavorites) {
    (IptvTvFavorites.orderedMatches(guide.channels, tvFavorites) + ownFavorites).distinct()
}
val favorites = remember(favoriteOrder) {
    favoriteOrder.toSet() }
/** Both lists belong together: a profile's first change also saves the one it started with. */
fun saveFavorites(own: Set<String>, tv: List<String>) {
    if (own.toList() == ownFavorites.toList() && tv == tvFavorites) return
    ownFavorites = own
    IptvFavoritesStore.save(own)
    tvFavorites = tv
    IptvTvFavorites.save(tv)
}
/** Star or unstar: kept in both forms, so it reaches the TVs too. */
fun persistFavorites(next: Set<String>) {
    val added = next - favorites
    val removed = favorites - next
    val byKey = guide.channels.associateBy {
        it.key }
    var own = ownFavorites
    var tv = tvFavorites
    val tvNames = IptvTvFavorites.tvNames(guide.channels, added.mapNotNull(byKey::get))
    added.forEach {
        key ->
        own = own + key
        byKey[key]?.let {
            tv = tv + (tvNames[key] ?: IptvTvFavorites.keyFor(it)) }
    }
removed.forEach {
    key ->
    own = own - key
    byKey[key]?.let {
        tv = IptvTvFavorites.without(tv, it) }
}
saveFavorites(own, tv)
}
/** The favourites as edited in the list, in this order. Those of playlists not loaded now are kept. */
fun saveFavoriteOrder(keys: List<String>) {
    val byKey = guide.channels.associateBy { it.key }
    val tv = IptvTvFavorites.reordered(guide.channels, tvFavorites, keys.mapNotNull(byKey::get))
    val own = LinkedHashSet(keys + ownFavorites.filter { it !in byKey })
    saveFavorites(own, tv)
}
/** Shown while this profile has none of its own: it can start a list, or take over the first profile's. */
val favoritesOffer = remember(guide.channels, favorites.isEmpty(), profiles.activeProfile?.profileIndex) {
    val first = profiles.profiles.firstOrNull { it.profileIndex == 1 }?.name?.trim()
    if (IptvFavoriteLists.activeProfile <= 1 || first.isNullOrEmpty() || ownFavorites.isNotEmpty() || tvFavorites.isNotEmpty()) return@remember null
    val own = IptvFavoritesStore.load(1)
    val tv = IptvTvFavorites.load(1)
    val count = (IptvTvFavorites.orderedMatches(guide.channels, tv) + own).distinct().size
    if (count == 0) null else FavoritesOffer(first, count) { saveFavorites(own, tv) }
}
fun refreshSources(ids: Set<String>) = IptvSession.refreshSources(sources.toList(), ids)
fun refresh() {
    IptvSession.refresh(sources.toList().filter { it.enabled })
}
/** Reads only what is not here yet: after removing a source or turning it off, that is nothing. */
fun readMissing() = IptvSession.ensureLoaded(sources.toList().filter { it.enabled }, Long.MAX_VALUE)
// A synced copy from another device was written here: show it.
var syncedGuides by remember {
    mutableStateOf(IptvGuideSourceStore.load()) }
LaunchedEffect(com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.appliedCount) {
    if (com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.appliedCount == 0) return@LaunchedEffect
    ownFavorites = IptvFavoritesStore.load()
    tvFavorites = IptvTvFavorites.load()
    settings = IptvSettingsStore.load()
    val freshSources = IptvSourceStore.load()
    val freshGuides = IptvGuideSourceStore.load()
    if (freshSources != sources.toList() || freshGuides != syncedGuides) {
        sources.clear()
        sources.addAll(freshSources)
        syncedGuides = freshGuides
        readMissing()
    }
}
LiveTvCloudPromptHost()
fun changeRecordingFolder() {
    val chooser = JFileChooser().apply {
        dialogTitle = "Choose recordings folder"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
        currentDirectory = runCatching {
            IptvRecorder.directory.toFile() }.getOrNull()
    }
if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
    IptvRecordingStore.setFolder(chooser.selectedFile.toPath())
    recordings = IptvRecorder.recordings()
}
}
// Hidden groups must not be selectable or visible in the guide, list or
// search. Compute these before the selection effect so it cannot keep a
// hidden channel/movie selected.
val visibleChannels = remember(
guide.channels,
settings.autoReconnect,
favorites,
settings.hideAdultGroups,
settings.hiddenGroups,
settings.nameRemovals,
settings.cleanGroupNames,
) {
    val hidden = settings.hiddenGroups.toSet()
    // Another login of the same provider stays behind the first one, ready to step in.
    val same = if (settings.autoReconnect) SameProvider.of(guide.channels) else null
    guide.channels.asSequence()
    .filter { same == null || !same.hides(it) || it.key in favorites || it.key in settings.recentChannelKeys }
    .filter {
        !settings.hideAdultGroups || !isAdultGroup(it.group) }
    .map {
        channel ->
        val group = if (settings.cleanGroupNames) cleanIptvGroupName(channel.group) else channel.group
        val name = cleanIptvChannelName(channel.name, settings.nameRemovals)
        // Read the quality from the raw name: cleaning may remove "FHD" and the like.
        val quality = channel.quality ?: qualityOf(channel.name)
        if (group == channel.group && name == channel.name && quality == channel.quality) channel
        else channel.copy(group = group, name = name, quality = quality)
    }
.filter {
    it.group !in hidden }
.toList()
}
val visibleMovies = remember(guide.movies, settings.hideAdultGroups, settings.vodShown) {
    if (settings.vodShown != true) emptyList()
    else if (!settings.hideAdultGroups) guide.movies
    else guide.movies.filter {
        !isAdultGroup(it.group) }
}
// Cached across section changes: only loads on first entry or when stale.
LaunchedEffect(sources.size) {
    // Settings → Update channels and guide: how old the cached lists may get.
    val hours = settings.playlistRefreshHours
    IptvSession.ensureLoaded(sources.toList().filter { it.enabled }, if (hours <= 0) Long.MAX_VALUE else hours * 3_600_000L)
}
LaunchedEffect(IptvSession.loadCount) {
    if (visibleChannels.isEmpty() && visibleMovies.isEmpty()) return@LaunchedEffect
    if (selectedKey != null && visibleChannels.none { it.key == selectedKey }) {
        val saved = settings.lastChannelKey
        selectedKey = if (
        settings.rememberLastChannel &&
        visibleChannels.any {
            it.key == saved }
        ) {
            saved
        }
    else {
        visibleChannels.firstOrNull()?.key
    }
}
if (visibleMovies.none { it.key == selectedMovieKey }) {
    selectedMovieKey = visibleMovies.firstOrNull()?.key
}
recordings = IptvRecorder.recordings()
}
LaunchedEffect(Unit) {
    var wasRecording = IptvRecorder.recording
    while (true) {
        delay(1_000)
        val isRecording = IptvRecorder.recording
        // Every second only while the recording time runs; otherwise the page rests.
        val time = System.currentTimeMillis()
        if (isRecording || time - now >= 10_000L) now = time
        if (wasRecording && !isRecording) recordings = IptvRecorder.recordings()
        wasRecording = isRecording
    }
}
val offsetMs = settings.epgOffsetMinutes * 60_000L
val shiftedPrograms = remember(guide.programs, guide.channels, offsetMs) {
    val told = withoutEmptyListings(guide.programs, guide.channels)
    if (offsetMs == 0L) {
        told
    }
else {
    told.mapValues {
        (_, list) ->
        list.map {
            it.copy(startMs = it.startMs - offsetMs, stopMs = it.stopMs - offsetMs)
        }
}
}
}
val timeFormat = remember(settings.use24HourClock) {
    val pattern = if (settings.use24HourClock) "HH:mm" else "h:mm a"
    {
        timestamp: Long -> SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestamp)) }
}
androidx.compose.runtime.DisposableEffect(Unit) {
    IptvCalendarScheduler.start()
    onDispose {
        IptvCalendarScheduler.stop() }
}
// A finished recording is written to the share in the background; re-read the list then, so it
// appears without waiting for a manual Refresh (or an app restart).
androidx.compose.runtime.DisposableEffect(Unit) {
    IptvRecorder.onPublished = {
        scope.launch {
            recordings = IptvRecorder.recordings()
            scanShare()
        }
}
onDispose {
    IptvRecorder.onPublished = null }
}
/**     * What a recording is called, matching the TV: the programme on now, or the channel's name     * when the guide has no listing for it.     *     * Both apps name the share folder from this, so a desktop recording and a TV recording of the     * same programme land under the same kind of name instead of "24/7: Family Matters" versus     * "Family Matters".     */
fun recordingTitle(channel: LiveChannel): String =
shiftedPrograms[channel.key]
?.firstOrNull {
    it.isLive(now) }
?.title
?.takeIf {
    it.isNotBlank() }
?: channel.name
val selected = remember(visibleChannels, selectedKey) { visibleChannels.firstOrNull { it.key == selectedKey } }
val selectedMovie = remember(visibleMovies, selectedMovieKey) { visibleMovies.firstOrNull { it.key == selectedMovieKey } }
val programs = selected?.let {
    shiftedPrograms[it.key] }.orEmpty()
val currentProgram = programs.firstOrNull {
    it.isLive(now) }
val nextProgram = programs.filter {
    it.startMs > now }.minByOrNull {
    it.startMs }
val recording = IptvRecorder.recording
val recordedSeconds = if (recording) {
    ((now - IptvRecorder.startedAtMs) / 1000L).coerceAtLeast(0L)
}
else {
    0L
}
val sortedChannels = remember(visibleChannels, settings.channelSort, settings.customGroupOrder, settings.customChannelOrder, settings.sequentialNumbers) {
    when (settings.channelSort) {
        "az" -> visibleChannels.sortedBy {
            it.name.lowercase(Locale.getDefault()) }
        "custom" -> if (
        settings.customGroupOrder.isEmpty() &&
        settings.customChannelOrder.isEmpty()
        ) {
            visibleChannels
        }
    else {
        orderChannelsByCustom(visibleChannels, settings)
    }
"provider" -> visibleChannels
else -> visibleChannels.sortedBy {
    it.number }
}.let {
ordered ->
// Settings → Sequential numbers: 1, 2, 3… in list order.
if (settings.sequentialNumbers) ordered.mapIndexed {
    index, channel -> channel.copy(number = index + 1) }
else ordered
}
}
val channelGroups = remember(visibleChannels, settings.showFavoritesGroup, settings.showRecentGroup, settings.showAllGroup, settings.groupSort, settings.customGroupOrder) {
    val names = LinkedHashSet<String>(minOf(visibleChannels.size, 512))
    visibleChannels.forEach {
        channel ->
        if (channel.group.isNotBlank()) names.add(channel.group)
    }
val ordered = when (settings.groupSort) {
    "az" -> names.sortedBy {
        it.lowercase(Locale.getDefault()) }
    "custom" -> {
        val rank = settings.customGroupOrder.withIndex().associate {
            it.value to it.index }
        names.sortedWith(compareBy {
            rank[it] ?: Int.MAX_VALUE })
    }
else -> names.toList()
}
buildList {
    if (settings.showFavoritesGroup) add("Favorites")
    if (settings.showRecentGroup) add("Recent")
    if (settings.showAllGroup) add("All")
    addAll(ordered)
}
}
val sourceGroups = remember(visibleChannels, settings.cleanGroupNames, settings.nameRemovals, channelGroups) {
    // Each playlist's categories follow the group order above (the custom "Your order" when set),
    // so a drag in the sidebar shows up straight away.
    val groupRank = channelGroups.withIndex().associate { it.value to it.index }
    visibleChannels
    .groupBy(LiveChannel::sourceId)
    .map {
        (sourceId, channelsForSource) ->
        val label = channelsForSource.firstOrNull()?.sourceName?.ifBlank {
            sourceId } ?: sourceId
        val sourceGroupNames = channelsForSource.map {
            it.group }.filter(String::isNotBlank).distinct()
            .sortedBy { groupRank[it] ?: Int.MAX_VALUE }
        sourceId to (label to sourceGroupNames)
    }
.sortedBy {
    it.second.first.lowercase(Locale.getDefault()) }
}
val movieGroups = remember(visibleMovies) {
    listOf("All") + visibleMovies.map {
        it.group }.filter {
        it.isNotBlank() }.distinct()
}
val groups = if (onDemand) movieGroups else channelGroups
LaunchedEffect(groups) {
    if (selectedGroup !in groups) selectedGroup = if ("All" in groups) "All" else groups.firstOrNull() ?: "All"
}
val filteredChannels = remember(sortedChannels, shiftedPrograms, selectedGroup, search, favorites, favoriteOrder, settings.recentChannelKeys.takeIf { selectedGroup == "Recent" }) {
    val query = search.trim()
    val queryBlank = query.isEmpty()
    val nowMs = System.currentTimeMillis()
    val recentRank = settings.recentChannelKeys.withIndex().associate {
        it.value to it.index }
    val favoriteRank = favoriteOrder.withIndex().associate {
        it.value to it.index }
    // A typed search reaches every channel in every playlist, not just the group on screen.
    val source = if (!queryBlank) sortedChannels else when (selectedGroup) {
        "Recent" -> sortedChannels.filter {
            it.key in recentRank }.sortedBy {
            recentRank[it.key] }
        // Favourites keep their own order (TV order, then starred order), whatever the channel sort.
        "Favorites" -> sortedChannels.filter {
            it.key in favoriteRank }.sortedBy {
            favoriteRank[it.key] }
        else -> sortedChannels
    }
source.filter {
    channel ->
    val groupMatch = when (selectedGroup) {
        "All", "Recent" -> true
        "Favorites" -> channel.key in favorites
        else -> channel.group == selectedGroup
    }
if (queryBlank && !groupMatch) return@filter false
if (queryBlank) return@filter true
channel.name.contains(query, ignoreCase = true) ||
shiftedPrograms[channel.key]?.any {
    it.isLive(nowMs) && it.title.contains(query, ignoreCase = true) } == true
}
}
val filteredMovies = remember(visibleMovies, selectedGroup, search, seriesOnly, activeTab) {
    // The sidebar lists whichever catalogue the open tab shows, so the Movies tab is not
    // padded with series titles and its count matches what it displays.
    val tabKind = when {
        activeTab == "series" -> VodKind.SERIES
        activeTab == "movies" -> VodKind.MOVIE
        else -> null
    }
visibleMovies.filter {
    movie ->
    (tabKind == null || movie.kind == tabKind) &&
    (selectedGroup == "All" || movie.group == selectedGroup) &&
    (!seriesOnly || movie.kind == VodKind.SERIES) &&
    (search.isBlank() || movie.name.contains(search, ignoreCase = true))
}
}
// Both catalogues together, for the group lists the Movies and Series pages share (Manage VOD groups).
val vodItems = remember(visibleMovies, search) {
    visibleMovies.filter {
        search.isBlank() || it.name.contains(search, ignoreCase = true) }
}
val groupCounts = remember(groups, visibleChannels, favorites, visibleMovies, filteredMovies, onDemand, settings.recentChannelKeys.size) {
    if (onDemand) {
        val movieCounts = filteredMovies.groupingBy {
            it.group }.eachCount()
        groups.associateWith {
            group ->
            if (group == "All") filteredMovies.size else movieCounts[group] ?: 0
        }
}
else {
    val channelCounts = visibleChannels.groupingBy {
        it.group }.eachCount()
    val favoriteCount = if ("Favorites" in groups) {
        visibleChannels.count {
            it.key in favorites }
    }
else {
    0
}
val recentKeys = settings.recentChannelKeys.toSet()
groups.associateWith {
    group ->
    when (group) {
        "All" -> visibleChannels.size
        "Favorites" -> favoriteCount
        "Recent" -> visibleChannels.count {
            it.key in recentKeys }
        else -> channelCounts[group] ?: 0
    }
}
}
}
    // Per-source category counts. `groupCounts` is keyed by group name alone, which double
    // counts when two playlists share a category name, so the rail needs its own map.
    val groupCountsBySource = remember(visibleChannels, settings.cleanGroupNames, settings.nameRemovals) {
        visibleChannels
            .groupBy(LiveChannel::sourceId)
            .mapValues { (_, channelsForSource) ->
                channelsForSource.groupingBy { it.group }.eachCount()
            }
    }

// Four empty tiles: each one gets a channel from its own "Choose channel" button.
fun openMultiview() {
    multiview = List(4) {
        null }
}
fun chooseTile(index: Int, target: PlaybackTarget?) {
    multiview = multiview?.toMutableList()?.also {
        it[index] = target }
}
fun play(channel: LiveChannel, byItself: Boolean = false, instead: Boolean = false) {
    if (!instead) {
        triedCopies.clear()
        com.nuvio.app.features.sports.StallWatch.calm()
    }
    autoPlayed = true
    playingChannel = channel
    drops[0] = 0
    playbackError = null
    replaying = null
    if (IptvStreamLinks.needsLink(channel)) {
        // These channels have no link until they are opened: ask the add-on or portal for it now.
        scope.launch {
            val link = runCatching { IptvStreamLinks.resolve(channel) }.getOrNull()
            // Another channel was chosen while this one was being looked up.
            if (selectedKey != null && selectedKey != channel.key) return@launch
            if (link == null) {
                playbackError = getString(Res.string.live_trouble_no_stream, channel.name)
            } else {
                playing = PlaybackTarget(link, emptyMap(), channel.name)
            }
        }
    } else {
        playing = PlaybackTarget(channel.url, playbackHeaders(channel.headers, channel.drm), channel.name)
    }
    // The "Open channels full screen" switch: go full screen as the channel starts.
    if (settings.openChannelsFullScreen && !byItself) DesktopPlayerFullscreen.enter()
    // Settings → Recent group: newest first, last 30 channels.
    val recent = (listOf(channel.key) + settings.recentChannelKeys.filter {
        it != channel.key }).take(30)
    if (recent != settings.recentChannelKeys) {
        settings = settings.copy(recentChannelKeys = recent)
        // Beside it: nothing holds up the next channel.
        IptvSettingsStore.saveSoon(settings)
    }
}
/** The same station from another login or provider takes over, if there is one. */
suspend fun leaveForCopy(channel: LiveChannel, target: PlaybackTarget): Boolean {
    triedCopies += channel.key
    val copy = withContext(Dispatchers.Default) {
        channelMemory.failed(channel.key)
        val same = SameProvider.of(guide.channels)
        val copies = SosPlan.copies(channel, guide.channels).filter { it.key !in triedCopies }.sortedBy { !same.together(channel.sourceId, it.sourceId) }
        channelMemory.order(copies) { it.key }.firstOrNull()
    }
    if (copy == null || playing != target) return false
    IptvCalendarScheduler.showNotice(getString(Res.string.live_copy_took_over, channel.name, copy.sourceName))
    selectedKey = copy.key
    reconnecting = false
    play(copy, byItself = true, instead = true)
    return true
}
// A channel that hangs says nothing by itself: no picture after a while, or a picture that keeps standing still.
LaunchedEffect(playing, playRetry, livePlayerController) {
    val target = playing ?: return@LaunchedEffect
    val controller = livePlayerController as? com.nuvio.app.features.player.desktop.NativePlayerController ?: return@LaunchedEffect
    val channel = playingChannel?.takeIf { it.name == target.title && !target.isArchive && !target.isRecording } ?: return@LaunchedEffect
    var hangs = com.nuvio.app.features.sports.StallWatch()
    var picture = false
    var waited = 0
    while (true) {
        delay(1_000)
        if (reconnecting || !settings.autoReconnect) continue
        val state = withContext(Dispatchers.IO) { controller.streamState() }
        val standing = state == com.nuvio.app.features.player.desktop.NativePlayerController.StreamState.STANDING
        if (standing || state == com.nuvio.app.features.player.desktop.NativePlayerController.StreamState.PICTURE) picture = true
        val time = System.currentTimeMillis()
        val hung = hangs.note(standing, time) || (!picture && ++waited == 15)
        if (!hung) continue
        hangs = com.nuvio.app.features.sports.StallWatch()
        if (withContext(Dispatchers.IO) { LiveRetry.hasNetwork() } && leaveForCopy(channel, target)) {
            com.nuvio.app.features.sports.StallWatch.left(time)
            return@LaunchedEffect
        }
    }
}
androidx.compose.runtime.SideEffect { LiveLeave.playing = playing?.let { it.title.ifBlank { playingChannel?.name.orEmpty() } } }
DisposableEffect(Unit) { onDispose { LiveLeave.playing = null } }
/** Ends the picture and frees the connection to the provider; the channel stays selected. */
fun stopPlaying() {
    autoPlayed = true
    playing = null
    replaying = null
    reconnecting = false
    playbackError = null
    if (DesktopPlayerFullscreen.active) DesktopPlayerFullscreen.exit()
}
LaunchedEffect(activeTab, visibleChannels) {
    if (autoPlayed || activeTab != "live" || !settings.autoPlayLastChannel || onDemand) return@LaunchedEffect
    if (playing != null || multiview != null || favoriteChannelRequest != null || !initialSearch.isNullOrBlank()) return@LaunchedEffect
    val key = settings.recentChannelKeys.firstOrNull() ?: return@LaunchedEffect
    val channel = visibleChannels.firstOrNull { it.key == key } ?: return@LaunchedEffect
    selectedKey = key
    // In its place on the page: who wants the whole screen takes it, or switches it on in the settings.
    play(channel, byItself = true)
}
LaunchedEffect(favoriteChannelRequest, IptvSession.loadCount) {
    val key = favoriteChannelRequest ?: return@LaunchedEffect
    val channel = visibleChannels.firstOrNull {
        it.key == key } ?: return@LaunchedEffect
    activeTab = "live"
    onDemand = false
    selectedKey = channel.key
    play(channel)
    onFavoriteChannelHandled()
}
/**     * Opens a series' episode list. A series has no link of its own, so its episodes are fetched     * the first time it is opened and kept for the next time.     */
fun openSeries(series: VodItem) {
    selectedMovieKey = series.key
    openSeriesKey = series.key
    if (series.episodes.isNotEmpty()) return
    val source = sources.firstOrNull {
        it.id == series.sourceId }
    if (source == null || series.seriesId.isBlank()) return
    seriesLoading = true
    scope.launch {
        val episodes = withContext(Dispatchers.IO) {
            IptvLoader.loadSeriesEpisodes(source, series.seriesId)
        }
    val detailed = withContext(Dispatchers.IO) {
        IptvLoader.loadSeriesDetails(source, series.seriesId, series.copy(episodes = episodes))
    }
    IptvSession.addEpisodes(series.key, episodes)
    IptvSession.addSeriesDetails(detailed)
    // The open series is looked up by key, so the guide update above is enough.
seriesLoading = false
}
}
fun playMovie(movie: VodItem) {
    if (movie.kind == VodKind.SERIES) {
        openSeries(movie)
        return
    }
selectedMovieKey = movie.key
onDemand = true
playing = PlaybackTarget(movie.url, playbackHeaders(movie.headers, movie.drm), movie.name)
playbackError = null
activeTab = "live"
}
fun playFromStart(channel: LiveChannel, program: EpgProgram) {
    if (!settings.catchupEnabled) return
    val catchup = channel.catchup ?: return
    val url = CatchupUrlBuilder.build(channel.url, catchup, program.startMs, program.stopMs)
    ?: channel.url
    replaying = channel.key to program
    playing = PlaybackTarget(
        url,
        playbackHeaders(channel.headers, channel.drm),
        "${channel.name} (from start)",
        isArchive = true,
    )
    playbackError = null
}
fun renameGroup(title: String, name: String?) {
    settings = settings.copy(
        groupNames = if (name == null) settings.groupNames - title else settings.groupNames + (title to name),
    )
    IptvSettingsStore.save(settings)
}
/** Dragging a category in the list: its new place becomes "Your order", which the TVs share. */
fun moveGroup(from: String, to: String) {
    val titles = groups.filter { it != "Favorites" && it != "Recent" && it != "All" }.toMutableList()
    val fromIndex = titles.indexOf(from)
    val toIndex = titles.indexOf(to)
    if (fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex) {
        titles.removeAt(fromIndex)
        titles.add(toIndex, from)
        settings = settings.copy(groupSort = "custom", customGroupOrder = titles)
        IptvSettingsStore.save(settings)
    }
}
/** The left column, the same in Live TV and in the guide. */
val browserItems = remember(channelGroups, sourceGroups, onDemand, groupCounts, groupCountsBySource) {
    playlistRailItems(
        groups = channelGroups,
        sourceGroups = sourceGroups,
        groupCounts = if (onDemand) emptyMap() else groupCounts,
        groupCountsBySource = groupCountsBySource,
        // The column opens a source as a step of its own, so nothing is folded away.
        collapsedSources = emptyList(),
    )
}
fun goTab(tab: String) {
    activeTab = tab
    if (tab == "guide" || tab == "live") onDemand = false
    // The guide shows the same column, so it opens on the same list.
    selectedGroup = if (tab == "live" || tab == "guide") startGroup() else "All"
    if (tab == "guide") guidePlace = (if (selectedGroup == "All") BrowserPlace.Start else BrowserPlace.Channels(null)).save()
    scope.launch {
        mainScroll.animateScrollTo(0) }
}
val playerFullscreen = DesktopPlayerFullscreen.active
val liveVideoActive = (playing != null && activeTab == "live") || multiview != null
PlayerVideoActiveEffect(liveVideoActive)
val topChromePadding = com.nuvio.app.LocalDesktopTopChromePadding.current
com.nuvio.app.PlayerFullscreenPlaybackEffect(playerFullscreen && liveVideoActive)
val multiFull = multiview
if (playerFullscreen && multiFull != null) {
    Box(Modifier.fillMaxSize().background(Color.Black).padding(8.dp)) {
        LiveMultiview(
        tiles = multiFull,
        channels = visibleChannels,
        fullscreen = true,
        onChoose = ::chooseTile,
        onClose = {
            multiview = null },
        onToggleFullscreen = {
            DesktopPlayerFullscreen.toggle() },
        modifier = Modifier.fillMaxSize(),
        )
    }
return
}
Surface(Modifier.fillMaxSize().graphiteBackdrop(), color = Color.Transparent, contentColor = IptvText) {
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    Column(
        Modifier.fillMaxSize().padding(top = topChromePadding ?: 0.dp).pointerInput(Unit) {
            // Any press anywhere takes focus off the search field, so it can close.
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                        focusManager.clearFocus()
                    }
                }
            }
        },
    ) {
        if (!(playerFullscreen && playing != null)) {
            LiveTvHeader(
                activeTab = activeTab,
                vod = settings.vodShown == true,
                search = search,
                clockText = timeFormat(now),
                dayText = dayLabel(now),
                onTab = ::goTab,
                onSearch = {
                    search = it },
                onEditFavorites = { showFavoritesEditor = true },
                onSettings = {
                    showSettings = true },
            )
            HorizontalDivider(color = IptvBorderSoft)
        }
    IptvCalendarScheduler.notice?.let {
        message ->
        LaunchedEffect(message) {
            kotlinx.coroutines.delay(8_000)
            IptvCalendarScheduler.dismissNotice()
        }
    Row(
    Modifier.fillMaxWidth().background(IptvRaised).padding(horizontal = 20.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
        Icons.Filled.NotificationsActive,
        contentDescription = null,
        tint = IptvStar,
        modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(message, fontSize = 12.sp, color = IptvText, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(
        onClick = {
            IptvCalendarScheduler.dismissNotice() },
        ) {
            Text(tr("Dismiss"), fontSize = 11.5.sp, color = IptvMuted)
        }
}
HorizontalDivider(color = IptvBorderSoft)
}
Box(Modifier.weight(1f).fillMaxWidth()) {
    when (activeTab) {
        "guide" -> {
        val place = BrowserPlace.restore(guidePlace)
        val sourceId = (place as? BrowserPlace.Channels)?.sourceId?.takeIf { search.isBlank() }
        IptvGuidePane(
        modifier = Modifier.fillMaxSize(),
        channels = remember(filteredChannels, sourceId) {
            if (sourceId == null) filteredChannels else filteredChannels.filter { it.sourceId == sourceId } },
        programs = shiftedPrograms,
        // While a list is open the guide itself shows its channels; the column only helps to choose one.
        title = if (search.isNotBlank()) stringResource(Res.string.live_search_results)
            else if (place !is BrowserPlace.Channels) null
            else if (selectedGroup == "All") sources.firstOrNull { it.id == sourceId }?.name ?: stringResource(Res.string.live_all_channels)
            else settings.groupNames[selectedGroup] ?: groupLabel(selectedGroup),
        onBack = {
            if (search.isNotBlank()) search = ""
            else {
                val folders = IptvSourceFolders.of(sources.toList())
                guidePlace = (if (sourceId == null) BrowserPlace.Start
                    else BrowserPlace.ofSource(sourceId, browserItems).first.takeIf { it is BrowserPlace.Groups } ?: BrowserPlace.above(sourceId, browserItems, folders)).save()
            }
        },
        browser = {
            IptvChannelBrowser(
                place = place,
                onPlace = { guidePlace = it.save() },
                items = browserItems,
                sourceKinds = sources.associate { it.id to it.kind },
                selectedGroup = selectedGroup,
                channels = filteredChannels,
                programs = shiftedPrograms,
                selectedChannel = selected,
                favorites = favorites,
                now = now,
                settings = settings,
                loading = loading,
                search = search,
                width = ChannelListSize.of(settings.channelListSize).column,
                onClearSearch = { search = "" },
                onSelectGroup = { selectedGroup = it },
                // The first click shows its programmes, the next one plays it.
                onPlay = { channel ->
                    if (selectedKey == channel.key) {
                        play(channel)
                        activeTab = "live"
                    } else {
                        selectedKey = channel.key
                    }
                },
                onToggleFavorite = { channel ->
                    persistFavorites(if (channel.key in favorites) favorites - channel.key else favorites + channel.key)
                },
                onEditFavorites = { showFavoritesEditor = true },
                onHideRecent = {
                    settings = settings.copy(showRecentGroup = false)
                    IptvSettingsStore.save(settings)
                },
                favoritesOffer = favoritesOffer,
                onRenameGroup = ::renameGroup,
                onMoveGroup = ::moveGroup,
                onAddSource = {
                    editingSource = null
                    showAddSource = true
                },
                onAddonChannels = { showAddonChannels = true },
                onRefreshSources = ::refreshSources,
                folders = IptvSourceFolders.of(sources),
                onManageSources = { showSources = true },
            )
        },
    selectedChannel = selected,
    favorites = favorites,
    now = now,
    settings = settings,
    timeFormat = timeFormat,
    onSelect = {
        channel -> selectedKey = channel.key },
    onReplay = {
        channel, program ->
        selectedKey = channel.key
        playFromStart(channel, program) },
    onWatch = {
        channel ->
        selectedKey = channel.key
        play(channel)
        activeTab = "live"
    },
onToggleFavorite = {
    channel ->
    persistFavorites(
    if (channel.key in favorites) favorites - channel.key else favorites + channel.key,
    )
},
recording = recording,
onRecord = {
    if (recording) {
        IptvRecorder.stop()
        recordings = IptvRecorder.recordings()
    }
else if (selected != null) {
    scope.launch {
        IptvRecorder.start(
            name = recordingTitle(selected),
            url = IptvStreamLinks.toRecord(selected.url, selected.key),
            headers = selected.headers,
            channelName = selected.name,
        )
    }
}
},
)
}
"movies" -> {
    val open = openMovieState
    if (open != null) {
        val copies = if (settings.vodMergeDuplicates) {
            vodItems.filter {
                it.kind == VodKind.MOVIE && IptvVodOrder.dupKey(it) == IptvVodOrder.dupKey(open) }
        } else {
            listOf(open)
        }
        IptvVodDetailPane(
            item = open,
            copies = copies.ifEmpty { listOf(open) },
            onBack = { openMovieKey = null },
            onPlay = ::playMovie,
        )
    } else {
        IptvVodHomePane(
            title = tr("Movies"),
            subtitle = tr("On-demand titles from your playlists"),
            kind = VodKind.MOVIE,
            items = vodItems,
            settings = settings,
            emptyMessage = "No movies found in your playlists.",
            onSettingsChange = {
                settings = it
                IptvSettingsStore.save(it)
            },
            onOpen = { item ->
                selectedMovieKey = item.key
                scope.launch {
                    // Matched to Nuvio's own metadata? Open the standard details page (its
                    // stream list includes this provider's copy as "On Demand"); otherwise
                    // the provider's own page.
                    val meta = IptvVodMetadata.metaFor(item)
                    val preview = meta?.let { IptvVodMetadata.matchedPreview(item, it) }
                    if (preview != null) {
                        onOpenMeta(preview)
                    } else {
                        openMovieKey = item.key
                    }
                }
            },
        )
    }
}
"series" -> {
    val open = openSeriesState
    if (open != null) {
        IptvSeriesEpisodesPane(
        series = open,
        loading = seriesLoading,
        onBack = {
            openSeriesKey = null },
        onPlayEpisode = {
            episode ->
            playing = PlaybackTarget(episode.url, emptyMap(), "${open.name} · ${episode.title}")
            playbackError = null
            activeTab = "live"
        },
    )
}
else {
    IptvVodHomePane(
        title = tr("Series"),
        subtitle = tr("Shows from your provider's series catalogue"),
        kind = VodKind.SERIES,
        items = vodItems,
        settings = settings,
        emptyMessage = "No series found. Your provider may not publish a series catalogue.",
        onSettingsChange = {
            settings = it
            IptvSettingsStore.save(it)
        },
        onOpen = ::openSeries,
    )
}
}
"recordings" -> IptvRecordingsPane(
recordings = recordings,
shared = sharedRecordings,
scheduled = IptvCalendarPlans.plans.filter { it.kind == IptvCalendarPlan.RECORD },
recordingTitle = if (IptvRecorder.recording) IptvRecorder.activeName else null,
recordingChannel = IptvRecorder.activeChannelName,
recordingStartedMs = IptvRecorder.startedAtMs,
nowMs = now,
onStopRecording = {
    IptvRecorder.stop()
    recordings = IptvRecorder.recordings()
},
onCancelScheduled = { id -> IptvCalendarPlans.remove(id) },
smbConfigured = smbConfig != null,
smbLabel = smbConfig?.label,
scanning = scanningShared,
scanError = recordingsMessage,
busy = exportProgress,
busyTitle = exportTitle,
onPlay = {
    path ->
    playing = PlaybackTarget(
    path.toUri().toString(), emptyMap(), path.fileName.toString(), isRecording = true,
    )
    playbackError = null
    onDemand = false
    activeTab = "live"
},
onDelete = {
    IptvRecorder.delete(it)
    recordings = IptvRecorder.recordings()
},
onRefresh = ::refreshRecordings,
onOpenFolder = {
    runCatching {
        Desktop.getDesktop().open(IptvRecorder.directory.toFile()) }
},
onChangeFolder = ::changeRecordingFolder,
onExportLocal = {
    path ->
    recordingsMessage = null
    runRecordingJob(path.fileName.toString()) {
        progress ->
        IptvRecordingExport.exportLocal(path, progress)
    }
},
onPlayShared = {
    rec ->
    val config = smbConfig
    if (config == null) {
        recordingsMessage = "Set up the SMB share first."
    }
else {
    playing = PlaybackTarget(
    IptvRecordingServer.urlFor(rec.id, config, rec.shareDir),
    emptyMap(),
    rec.title,
    isRecording = true,
    )
    playbackError = null
    onDemand = false
    activeTab = "live"
}
},
onCombineShared = {
    rec, toShare ->
    val config = smbConfig
    if (config == null) {
        recordingsMessage = "Set up the SMB share first."
    }
else {
    recordingsMessage = null
    runRecordingJob(rec.title) {
        progress ->
        IptvRecordingExport.combineShared(config, rec, toShare, progress)
    }
}
},
onExportShared = {
    rec, toShare ->
    val config = smbConfig
    if (config == null) {
        recordingsMessage = "Set up the SMB share first."
    }
else {
    recordingsMessage = null
    runRecordingJob(rec.title) {
        progress ->
        IptvRecordingExport.exportShared(config, rec, toShare, progress)
    }
}
},
onDeleteShared = {
    rec ->
    val config = smbConfig
    if (config == null) {
        recordingsMessage = "Set up the SMB share first."
    }
else {
    scope.launch {
        val ok = withContext(Dispatchers.IO) {
            IptvSmbClient.deleteRecursively(config, rec.shareDir)
        }
    if (ok) {
        recordingsMessage = "Deleted \"${rec.title}\" from the share"
        scanShare()
    }
else {
    recordingsMessage = "Couldn't delete \"${rec.title}\" from the share"
}
}
}
},
onRecordingSettings = {
    showRecordingSettings = true },
)
else -> {
    // The Live tab: player and programme info on top, EPG grid below, playlist rail on the left.
    // Movies and Series use the same player row and simply have no schedule to show.
    IptvLiveTab(
        channels = if (onDemand) filteredChannels else filteredChannels,
        programs = shiftedPrograms,
        railItems = browserItems,
        selectedGroup = selectedGroup,
        selectedChannel = selected,
        selectedMovie = selectedMovie,
        onDemand = onDemand,
        fullscreen = playerFullscreen && playing != null,
        onExitFullscreen = { DesktopPlayerFullscreen.exit() },
        currentProgram = currentProgram,
        nextProgram = nextProgram,
        now = now,
        favorites = favorites,
        timeFormat = timeFormat,
        settings = settings,
        sourceKinds = remember(sources.toList()) { sources.associate { it.id to it.kind } },
        loading = loading,
        search = search,
        onClearSearch = { search = "" },
        onSettings = {
            settings = it
            IptvSettingsStore.save(it)
        },
        onAddSource = {
            editingSource = null
            showAddSource = true
        },
        onAddonChannels = { showAddonChannels = true },
        onRefreshSources = ::refreshSources,
        folders = remember(sources.toList()) { IptvSourceFolders.of(sources) },
        onStopPlaying = if (playing != null) ::stopPlaying else null,
        recording = recording,
        recordedSeconds = recordedSeconds,
        recordingError = IptvRecorder.error,
        recordingIsHls = IptvRecorder.recordingHls,
        playbackError = playbackError,
        // Selecting in the grid only retargets the player and the info panel. It must not
        // rewrite the group filter: doing so made the reset effect discard the selection, which
        // is why clicking a channel appeared to do nothing.
        onSelectChannel = { channel -> selectedKey = channel.key },
        onRenameGroup = ::renameGroup,
        onMoveGroup = ::moveGroup,
        // A single click in the guide both selects the channel and starts it playing.
        onPlayChannel = { channel ->
            selectedKey = channel.key
            play(channel)
        },
        onToggleFavorite = { channel ->
            persistFavorites(
                if (channel.key in favorites) favorites - channel.key else favorites + channel.key,
            )
        },
        onEditFavorites = { showFavoritesEditor = true },
        onHideRecent = {
            settings = settings.copy(showRecentGroup = false)
            IptvSettingsStore.save(settings)
        },
        favoritesOffer = favoritesOffer,
        onSelectGroup = { group ->
            onDemand = false
            selectedGroup = group
        },
        onManageSources = { showSources = true },
        onStopRecording = {
            IptvRecorder.stop()
            recordings = IptvRecorder.recordings()
        },
        onStartRecording = {
            if (IptvRecorder.recording) {
                IptvRecorder.stop()
                recordings = IptvRecorder.recordings()
            } else if (selected != null) {
                scope.launch {
                    IptvRecorder.start(
                        name = recordingTitle(selected),
                        url = IptvStreamLinks.toRecord(selected.url, selected.key),
                        headers = selected.headers,
                        channelName = selected.name,
                    )
                }
            }
        },
        // Scheduling goes through the plan store, which the scheduler fires when the programme
        // starts. A programme already under way starts recording immediately instead, since a
        // plan whose start has passed would fire on the next tick anyway.
        onRecordOnce = {
            val channel = selected
            val program = currentProgram
            if (channel != null && program != null) {
                if (program.isLive(now)) {
                    IptvRecorder.start(
                        name = program.title.ifBlank { recordingTitle(channel) },
                        url = channel.url,
                        headers = channel.headers,
                        channelName = channel.name,
                    )
                } else {
                    IptvRecordScheduling.save(
                        listOf(IptvRecordScheduling.oncePlan(channel, program)),
                    )
                    recordingsMessage = "Scheduled \"${program.title}\""
                }
            }
        },
        // The schedule list's dots. Scheduling only: nothing here touches the recorder, so a
        // planned recording never occupies the recorder or blocks further planning.
        onScheduleProgram = { program, series ->
            val channel = selected
            if (channel != null) {
                // Schedule helpers post an overlap warning as the notice; read it back so the
                // confirmation is shown together with it rather than replacing it.
                IptvCalendarScheduler.dismissNotice()
                if (series) {
                    val count = IptvRecordScheduling.scheduleSeries(
                        channel = channel,
                        episode = program,
                        upcoming = programs,
                        now = now,
                    )
                    val conflict = IptvCalendarScheduler.notice
                    val text = "Scheduled $count showing${if (count == 1) "" else "s"} of \"${program.title}\""
                    IptvCalendarScheduler.showNotice(listOfNotNull(text, conflict).joinToString(" "))
                } else {
                    val on = IptvRecordScheduling.toggleOnce(channel, program)
                    val conflict = IptvCalendarScheduler.notice
                    val text = if (on) tr("Scheduled \"{0}\"", program.title) else tr("Cancelled \"{0}\"", program.title)
                    IptvCalendarScheduler.showNotice(listOfNotNull(text, conflict).joinToString(" "))
                }
            }
        },
        onRecordSeries = {
            val channel = selected
            val program = currentProgram
            if (channel != null && program != null) {
                val plans = IptvRecordScheduling.seriesPlans(
                    channel = channel,
                    episode = program,
                    upcoming = programs,
                    now = now,
                )
                IptvCalendarScheduler.dismissNotice()
                IptvRecordScheduling.save(plans)
                val conflict = IptvCalendarScheduler.notice
                val text = "Scheduled ${plans.size} showing${if (plans.size == 1) "" else "s"} of \"${program.title}\""
                IptvCalendarScheduler.showNotice(listOfNotNull(text, conflict).joinToString(" "))
            }
        },
        onWatchFromStart = {
            if (selected != null && currentProgram != null) playFromStart(selected, currentProgram)
        },
        onReplay = { channel, program ->
            selectedKey = channel.key
            playFromStart(channel, program)
        },
        replaying = replaying?.takeIf { it.first == selected?.key }?.second,
        livePlaying = selected != null && playing != null && replaying == null &&
            playing?.title == selected?.name,
    ) { modifier ->
        IptvPlayerSurface(
            modifier = modifier,
            playing = playing,
            selected = selected,
            onDemand = onDemand,
            currentProgram = currentProgram,
            playRetry = playRetry,
            hideForDialog = showSettings || showAddSource || showSources || showRecordingSettings || showFavoritesEditor,
            settings = settings,
            onLivePlayerReady = ::onLivePlayerReady,
            onReconnect = { message ->
                val time = System.currentTimeMillis()
                // It ran well for a while: this is a new trouble, not the old one.
                if (time - droppedAt[0] > 3 * 60_000L) drops[0] = 0
                if (settings.autoReconnect && !reconnecting && drops[0] < LiveRetry.MAX_TRIES) {
                    reconnecting = true
                    drops[0] += 1
                    droppedAt[0] = time
                    val target = playing
                    val channel = playingChannel
                    scope.launch {
                        // Third drop in a row: it isn't a hiccup. The same station from elsewhere takes over, if there is one.
                        // With another login of the same provider there is no need to wait: it has the very same channel.
                        val same = SameProvider.of(guide.channels)
                        val twin = channel != null && guide.channels.any { it.key !in triedCopies && same.together(channel.sourceId, it.sourceId) && it.name == channel.name }
                        if (drops[0] == (if (twin) 1 else LiveRetry.TRIES_BEFORE_COPY) && channel != null && target != null && channel.name == target.title &&
                            !target.isArchive && !target.isRecording && withContext(Dispatchers.IO) { LiveRetry.hasNetwork() }
                        ) {
                            if (leaveForCopy(channel, target)) return@launch
                        }
                        if (target != null && drops[0] >= LiveRetry.TRIES_BEFORE_REASON) {
                            val (trouble, code) = withContext(Dispatchers.IO) { LiveRetry.why(target.url, target.headers) }
                            val number = code?.toString().orEmpty()
                            if (playing == target) playbackError = when (trouble) {
                                LiveRetry.Trouble.OFFLINE -> getString(Res.string.live_trouble_offline)
                                LiveRetry.Trouble.REFUSED -> getString(Res.string.live_trouble_refused, number)
                                LiveRetry.Trouble.BUSY -> getString(Res.string.live_trouble_busy, number)
                                LiveRetry.Trouble.GONE -> getString(Res.string.live_trouble_gone, number)
                                LiveRetry.Trouble.SERVER -> getString(Res.string.live_trouble_server, number)
                                LiveRetry.Trouble.CODE -> getString(Res.string.live_trouble_code, number)
                                LiveRetry.Trouble.UNREACHABLE -> getString(Res.string.live_trouble_unreachable)
                                LiveRetry.Trouble.BROKEN -> getString(Res.string.live_trouble_broken)
                            }
                        }
                        delay(LiveRetry.delayMs(drops[0]))
                        droppedAt[0] = System.currentTimeMillis()
                        if (target != null && playing == target) {
                            // Links of add-ons and portals run out: ask for a fresh one instead of knocking with the old.
                            if (channel != null && channel.name == target.title && !target.isArchive && !target.isRecording && IptvStreamLinks.needsLink(channel)) {
                                val link = runCatching { IptvStreamLinks.resolve(channel) }.getOrNull()
                                if (link != null && playing == target) playing = target.copy(url = link)
                            }
                            playRetry += 1
                        }
                        reconnecting = false
                    }
                } else {
                    playbackError = message
                }
            },
            onStop = ::stopPlaying,
            onPickChannel = { selected?.let { play(it) } },
            onPlayerControlsEvent = { type, value ->
                DesktopPlayerFullscreen.handlePlayerControlsEvent(type, value)
            },
        )
    }
}
}
}
}
}
// The video windows sit above Compose, so they hide while a dialog is open over them.
CoverNativeVideo(covering = showSettings || showAddSource || showSources || showRecordingSettings || showAddonChannels || showFavoritesEditor)
// Asked once, and only when there is an access that has movies and series.
if (settings.vodShown == null && !showAddSource && (sources.any { it.enabled && it.kind.equals("xtream", true) } || guide.movies.isNotEmpty())) {
    AskForVod { shown ->
        settings = settings.copy(vodShown = shown)
        IptvSettingsStore.save(settings)
        if (shown) refresh()
    }
}
if (showSettings) {
    val orderGroups = remember(visibleChannels) {
        visibleChannels.map {
            it.group }.filter {
            it.isNotBlank() }.distinct()
    }
val orderChannels = remember(visibleChannels) {
    visibleChannels.groupBy {
        it.group } }
IptvSettingsDialog(
settings = settings,
groups = orderGroups,
channelsByGroup = orderChannels,
onChange = {
    val vodChanged = it.vodShown != settings.vodShown
    settings = it
    IptvSettingsStore.save(it)
    if (vodChanged) {
        if (activeTab == "movies" || activeTab == "series") goTab("live")
        refresh()
    }
},
onDismiss = {
    showSettings = false },
onManageSources = {
    showSettings = false
    showSources = true
},
onRefreshPlaylists = { refresh() },
// Drops the saved guide first, so the next load downloads every guide again.
onRefreshGuide = {
    IptvGuideCache.clear()
    refresh()
},
)
}
if (showRecordingSettings) {
    IptvRecordingSettingsDialog(
    onDismiss = {
        showRecordingSettings = false },
    onSaved = {
        config ->
        smbConfig = config
        recordingsMessage = null
        if (config == null) {
            sharedRecordings = emptyList()
            scanningShared = false
        }
    else {
        // Read the share as soon as it is set up; otherwise its recordings only
        // appeared after a restart.
        scanShare()
    }
},
)
}
guidePickerFor?.let {
    channel ->
    IptvGuidePickerDialog(
    channelName = channel.name,
    channelKey = channel.key,
    onDismiss = {
        guidePickerFor = null
        // The override is applied when the playlists are read, so re-read them.
        refresh()
    },
)
}
if (showAddSource) {
    AddSourceDialog(
    existing = editingSource,
    onDismiss = {
        showAddSource = false
        editingSource = null
    },
onAdd = {
    source ->
    val target = editingSource
    if (target != null) {
        val index = sources.indexOfFirst {
            it.id == target.id }
        if (index >= 0) sources[index] = source else sources += source
    }
else {
    sources += source
}
IptvSourceStore.save(sources)
showAddSource = false
editingSource = null
refresh()
},
)
}
if (showFavoritesEditor) {
    // A playlist can hold a channel twice under one name; favourites go by name, so it is one choice.
    val byKey = remember(guide.channels) { guide.channels.associateBy { it.key } }
    fun sameChannel(c: LiveChannel) = byKey[c.key]?.let { "${it.sourceId}|${it.name}" } ?: c.key
    val pickable = remember(visibleChannels, byKey) { visibleChannels.distinctBy(::sameChannel) }
    IptvFavoritesDialog(
        channels = pickable,
        groups = channelGroups.filter { it != "Favorites" && it != "Recent" && it != "All" },
        groupNames = settings.groupNames,
        current = remember {
            val shown = visibleChannels.associateBy { it.key }
            val pickableByName = pickable.associateBy(::sameChannel)
            favoriteOrder.mapNotNull { key ->
                val c = shown[key] ?: byKey[key] ?: return@mapNotNull null
                pickableByName[sameChannel(c)] ?: c
            }.distinctBy { it.key }
        },
        others = profiles.profiles.takeIf { IptvFavoriteLists.activeProfile > 1 }?.firstOrNull { it.profileIndex == 1 }?.let { first ->
            first.name to remember(pickable) {
                (IptvTvFavorites.orderedMatches(guide.channels, IptvTvFavorites.load(1)) + IptvFavoritesStore.load(1)).mapNotNull(byKey::get).distinctBy(::sameChannel)
            }
        },
        onDismiss = { showFavoritesEditor = false },
        onSave = { chosen ->
            // Emptied on purpose: then those of sources that are not loaded now go as well.
            if (chosen.isEmpty() && favoriteOrder.any(byKey::containsKey)) saveFavorites(emptySet(), emptyList()) else saveFavoriteOrder(chosen.map { it.key })
            showFavoritesEditor = false
        },
    )
}
if (showAddonChannels) {
    AddonChannelsDialog(
        catalogs = IptvAddonChannels.availableCatalogs(),
        isOn = { catalog -> sources.any { IptvAddonChannels.isSourceFor(it, catalog) && it.enabled } },
        onToggle = { catalog, on ->
            // One source per catalog, matched the way the TV matches its add-on playlist. Turning it off
            // keeps the source (switched off), as the TV keeps its playlist, so nothing is deleted anywhere.
            val index = sources.indexOfFirst { IptvAddonChannels.isSourceFor(it, catalog) }
            // When it changed travels with it: the most recent on/off change wins across devices.
            val now = System.currentTimeMillis()
            if (index >= 0) {
                sources[index] = sources[index].copy(enabled = on, enabledAt = now)
            } else if (on) {
                sources.add(
                    IptvSource(
                        id = IptvAddonChannels.sourceId(catalog.manifestUrl, catalog.catalogId, catalog.catalogType),
                        name = "${catalog.addonName} · ${catalog.catalogName}",
                        url = catalog.manifestUrl,
                        kind = "addon",
                        catalogId = catalog.catalogId,
                        catalogType = IptvAddonChannels.liveType(catalog.catalogType),
                        enabledAt = now,
                    ),
                )
            }
            IptvSourceStore.save(sources)
            readMissing()
        },
        onDismiss = { showAddonChannels = false },
    )
}
if (showSources) {
    IptvSourcesDialog(
    sources = sources.toList(),
    onDismiss = {
        showSources = false },
    onRefresh = ::refreshSources,
    onEdit = {
        source ->
        showSources = false
        editingSource = source
        showAddSource = true
    },
onRemove = {
    gone ->
    val ids = gone.mapTo(HashSet()) { it.id }
    sources.removeAll { it.id in ids }
    IptvSourceStore.save(sources)
    readMissing()
},
onToggle = { lists, on ->
    val ids = lists.mapTo(HashSet()) { it.id }
    sources.indices.forEach { index ->
        if (sources[index].id in ids && sources[index].enabled != on) {
            sources[index] = sources[index].copy(enabled = on, enabledAt = System.currentTimeMillis())
        }
    }
    IptvSourceStore.save(sources)
    readMissing()
},
onAdd = {
    showSources = false
    editingSource = null
    showAddSource = true
},
onAddonChannels = {
    showSources = false
    showAddonChannels = true
},
)
}}/** Closing the question without an answer means channels only; the settings can change it. */
@Composable
private fun AskForVod(onAnswer: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { onAnswer(false) },
    title = { Text(stringResource(Res.string.live_vod_ask_title)) },
    text = { Text(stringResource(Res.string.live_vod_ask_text), fontSize = 14.sp, color = IptvMuted) },
    confirmButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(Res.string.live_vod_only_channels), color = IptvText) } },
    dismissButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(Res.string.live_vod_show), color = IptvMuted) } },
)

/* ------------------------------------------------------------------ header */
@Composable
private fun LiveTvHeader(
activeTab: String,
/** Movies and series of the IPTV access are wanted. */
vod: Boolean,
search: String,
clockText: String,
dayText: String,
onTab: (String) -> Unit,
onSearch: (String) -> Unit,
onEditFavorites: () -> Unit,
onSettings: () -> Unit,) {
    val tabs = listOfNotNull(
        "live" to "Live TV",
        "guide" to stringResource(Res.string.live_tab_guide),
        ("movies" to stringResource(Res.string.live_tab_movies)).takeIf { vod },
        ("series" to stringResource(Res.string.live_tab_series)).takeIf { vod },
        "recordings" to stringResource(Res.string.live_tab_recordings),
    )
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0x33000000))) {
        val headerWidth = maxWidth
        // Five tabs fit beside the search field; the Calendar moved to its own section.
        val compactHeader = headerWidth < 1440.dp
        Box(
        Modifier.fillMaxWidth()
        .height(if (compactHeader) 104.dp else 64.dp)
        .padding(horizontal = 18.dp),
        ) {
            if (compactHeader) {
                // Keep the tabs on their own row on scaled/narrow Windows displays so the
                // right-hand search field can never cover the Recordings tab.
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LiveTvBrand()
                        Spacer(Modifier.weight(1f))
                        HeaderSearch(
                        value = search,
                        placeholder = stringResource(Res.string.live_search_hint),
                        width = (headerWidth * 0.28f).coerceIn(160.dp, 250.dp),
                        onValueChange = onSearch,
                        )
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(clockText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(dayText, fontSize = 9.sp, color = IptvDim)
                    }
                HeaderIconButton(onClick = onEditFavorites) {
    Icon(
    Icons.Filled.Star,
    contentDescription = tr("Edit favorites"),
    tint = IptvStar,
    modifier = Modifier.size(19.dp),
    )
}
HeaderIconButton(onClick = onSettings) {
                    Icon(
                    Icons.Filled.Settings,
                    contentDescription = tr("Live TV settings"),
                    tint = IptvMuted,
                    modifier = Modifier.size(18.dp),
                    )
                }
    }
Row(
Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
horizontalArrangement = Arrangement.spacedBy(4.dp),
verticalAlignment = Alignment.CenterVertically,
) {
    tabs.forEach {
        (id, label) ->
        HeaderTab(label, activeTab == id) {
            onTab(id) }
    }
}
}
}
else {
    Box(Modifier.fillMaxSize()) {
        LiveTvBrand(Modifier.align(Alignment.CenterStart))
        Row(
        Modifier.align(Alignment.Center),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach {
                (id, label) ->
                HeaderTab(label, activeTab == id) {
                    onTab(id) }
            }
    }
Row(
Modifier.align(Alignment.CenterEnd),
verticalAlignment = Alignment.CenterVertically,
) {
    HeaderSearch(
    value = search,
    placeholder = stringResource(Res.string.live_search_hint),
    width = 272.dp,
    onValueChange = onSearch,
    )
Spacer(Modifier.width(14.dp))
Column(horizontalAlignment = Alignment.End) {
    Text(clockText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Text(dayText, fontSize = 9.5.sp, color = IptvDim)
}
Spacer(Modifier.width(6.dp))
HeaderIconButton(onClick = onEditFavorites) {
    Icon(
    Icons.Filled.Star,
    contentDescription = tr("Edit favorites"),
    tint = IptvStar,
    modifier = Modifier.size(19.dp),
    )
}
HeaderIconButton(onClick = onSettings) {
    Icon(
    Icons.Filled.Settings,
    contentDescription = tr("Live TV settings"),
    tint = IptvMuted,
    modifier = Modifier.size(18.dp),
    )
}
}
}
}
}}}
/** A 34dp header icon button that shows a soft circle while the pointer is over it. */
@Composable
private fun HeaderIconButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier.size(34.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (hovered) IptvRaised else Color.Transparent)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun LiveTvBrand(modifier: Modifier = Modifier) {
    Row(
    modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        androidx.compose.foundation.Image(
        painter = org.jetbrains.compose.resources.painterResource(
        nuvio.composeapp.generated.resources.Res.drawable.nuvio_one_logo,
        ),
        contentDescription = "Archi OS",
        modifier = Modifier.size(34.dp),
        )
        Column {
            Text("Live TV", fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
            Text("4RCHI0S", fontSize = 9.sp, letterSpacing = 1.5.sp, color = IptvDim)
        }
}}
@Composable
private fun HeaderTab(label: String, active: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
    Modifier.clip(RoundedCornerShape(999.dp))
    .background(
        when {
            active -> IptvText
            hovered -> IptvRaised
            else -> Color.Transparent
        },
    )
    .hoverable(interaction)
    .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    .padding(horizontal = 13.dp, vertical = 6.dp),
    ) {
        Text(
        label,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = when {
            active -> Color(0xFF101012)
            hovered -> IptvText
            else -> IptvMuted
        },
        )
    }}/* ------------------------------------------------------------------ pieces */
@Composable
internal fun IptvChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
    Modifier.clip(RoundedCornerShape(999.dp))
    .background(if (selected) Color.White else IptvPanel)
    .border(1.dp, if (selected) Color.White else IptvBorder, RoundedCornerShape(999.dp))
    .clickable(onClick = onClick)
    .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
        label,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (selected) Color(0xFF0A0A0E) else IptvMuted,
        )
    }}
/**
 * A magnifier that opens into a search field. It starts open when there is already a query,
 * closes again when the field is left empty, and the × clears the query and closes it. Clicking
 * a result leaves the query, so the next result can be tried.
 */
@Composable
private fun HeaderSearch(
    value: String,
    placeholder: String,
    width: Dp,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(value.isNotEmpty()) }
    var hadFocus by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val currentValue by androidx.compose.runtime.rememberUpdatedState(value)
    val searchScope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(expanded) {
        if (expanded) {
            // Focus once the field has started opening, so the caret lands in it.
            kotlinx.coroutines.delay(120)
            runCatching { focusRequester.requestFocus() }
        }
    }
    // The magnifier stays put on the right; the pill and field grow out to its left.
    val pillColor by androidx.compose.animation.animateColorAsState(
        if (expanded) IptvPanel else Color.Transparent,
        androidx.compose.animation.core.tween(220),
    )
    val pillBorder by androidx.compose.animation.animateColorAsState(
        if (expanded) IptvBorder else Color.Transparent,
        androidx.compose.animation.core.tween(220),
    )
    Row(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(pillColor)
            .border(1.dp, pillBorder, RoundedCornerShape(999.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = expanded,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                androidx.compose.animation.expandHorizontally(
                    expandFrom = Alignment.End,
                    animationSpec = androidx.compose.animation.core.tween(260),
                ),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) +
                androidx.compose.animation.shrinkHorizontally(
                    shrinkTowards = Alignment.End,
                    animationSpec = androidx.compose.animation.core.tween(220),
                ),
        ) {
            Row(
                Modifier.width(width).padding(start = 12.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, color = IptvDim, fontSize = 13.sp)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(color = IptvText, fontSize = 13.sp),
                        cursorBrush = SolidColor(IptvAccent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { state ->
                                focused = state.isFocused
                                if (state.isFocused) {
                                    hadFocus = true
                                } else if (hadFocus) {
                                    // Leaving the field empty closes it. The short delay lets a click
                                    // on the × or the magnifier finish first.
                                    searchScope.launch {
                                        kotlinx.coroutines.delay(150)
                                        if (!focused && currentValue.isBlank()) {
                                            expanded = false
                                        }
                                    }
                                }
                            },
                    )
                }
                IconButton(
                    onClick = {
                        onValueChange("")
                        expanded = false
                    },
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = tr("Clear search"),
                        tint = IptvMuted,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        HeaderIconButton(
            onClick = {
                if (expanded) {
                    runCatching { focusRequester.requestFocus() }
                } else {
                    expanded = true
                }
            },
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = tr("Search channels"),
                tint = if (expanded) IptvDim else IptvMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SearchBox(value: String, placeholder: String, onValueChange: (String) -> Unit) {
    Row(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(999.dp))
    .background(IptvPanel)
    .border(1.dp, IptvBorder, RoundedCornerShape(999.dp))
    .padding(horizontal = 12.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = IptvDim, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(9.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, color = IptvDim, fontSize = 13.sp)
            }
        BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = IptvText, fontSize = 13.sp),
        cursorBrush = SolidColor(IptvAccent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth(),
        )
    }
}}

/** How a built-in group is shown ("Recent" is kept as the id: it is what's saved). */
@Composable
internal fun groupLabel(group: String): String = when (group) {
    "Recent" -> stringResource(Res.string.live_recent)
    "Favorites" -> favoritesTitle()
    else -> group}

/** With the profile's name when there is more than one: everyone has favorites of their own. */
@Composable
private fun favoritesTitle(): String {
    val profiles = com.nuvio.app.features.profiles.ProfileRepository.state.value.profiles
    val owner = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        .let { id -> profiles.takeIf { it.size > 1 }?.firstOrNull { it.profileIndex == id }?.name?.trim() }
    val title = stringResource(Res.string.live_favorites)
    return if (owner.isNullOrEmpty()) title else "$title · $owner"
}
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun QuickGroupChips(
groups: List<String>,
selected: String,
counts: Map<String, Int>,
onSelect: (String) -> Unit,) {
    // All is in the Group dropdown already.
    val pinned = listOf("Favorites", "Recent").filter {
        it in groups }
    if (pinned.isEmpty()) return
    // Wraps to a second line rather than squeezing a chip when the pane is narrow.
    androidx.compose.foundation.layout.FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        pinned.forEach {
            group ->
            val active = group == selected
            Row(
            Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (active) IptvAccent else IptvRaised)
            .clickable {
                onSelect(group) }
            .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                when (group) {
                    "Favorites" -> Icon(Icons.Filled.Star, contentDescription = null, tint = if (active) Color.White else Color(0xFFFFC857), modifier = Modifier.size(14.dp))
                    "Recent" -> Icon(Icons.Filled.History, contentDescription = null, tint = if (active) Color.White else IptvMuted, modifier = Modifier.size(14.dp))
                    else -> Unit
                }
            Text(
            groupLabel(group),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) Color.White else IptvText,
            maxLines = 1,
            softWrap = false,
            )
            counts[group]?.let {
                Text(
                compactCount(it),
                fontSize = 11.sp,
                color = if (active) Color.White.copy(alpha = 0.8f) else IptvDim,
                maxLines = 1,
                softWrap = false,
                )
            }
    }
}
}}/** 62395 -> "62.4k", 1200000 -> "1.2M": short enough for a chip. */
private fun compactCount(n: Int): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
    n >= 10_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0).replace(".0k", "k")
    else -> n.toString()}
@Composable
private fun GroupSelector(
groups: List<String>,
sourceGroups: List<Pair<String, Pair<String, List<String>>>>,
collapsedSources: List<String>,
onToggleSource: (String) -> Unit,
selected: String,
counts: Map<String, Int>,
onSelect: (String) -> Unit,) {
    var open by remember {
        mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val density = LocalDensity.current
    val windowHeight = with(density) {
        LocalWindowInfo.current.containerSize.height.toDp() }
    val popupMaxHeight = (windowHeight * 0.68f).coerceIn(220.dp, 620.dp)
    LaunchedEffect(open) {
        if (open) {
            val index = groups.indexOf(selected)
            if (index > 0) listState.scrollToItem(index)
        }
}
Box(Modifier.fillMaxWidth()) {
    Row(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(9.dp))
    .background(IptvPanel)
    .border(1.dp, if (open) Color(0xFF3A3A48) else IptvBorder, RoundedCornerShape(9.dp))
    .clickable {
        open = true }
    .padding(horizontal = 12.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(tr("Group"), fontSize = 11.sp, color = IptvDim)
        Text(
        groupLabel(selected),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = IptvText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
        )
        counts[selected]?.let {
            Text("$it", fontSize = 11.sp, color = IptvDim)
        }
    Icon(
    Icons.Filled.ArrowDropDown,
    contentDescription = tr("Choose group"),
    tint = IptvMuted,
    modifier = Modifier.size(19.dp),
    )
}
if (open) {
    androidx.compose.ui.window.Popup(
    alignment = Alignment.TopStart,
    offset = androidx.compose.ui.unit.IntOffset(0, 46),
    onDismissRequest = {
        open = false },
    properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Column(
        Modifier.width(340.dp)
        .heightIn(max = popupMaxHeight)
        .clip(RoundedCornerShape(10.dp))
        .background(IptvPanel)
        .border(1.dp, IptvBorder, RoundedCornerShape(10.dp)),
        ) {
            Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                "GROUPS",
                fontSize = 9.5.sp,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.ExtraBold,
                color = IptvDim,
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                onClick = {
                    scope.launch {
                        listState.animateScrollToItem(0) } },
                enabled = listState.firstVisibleItemIndex > 0,
                ) {
                    Text(tr("Top"), fontSize = 11.sp, color = IptvMuted)
                }
        }
    HorizontalDivider(color = IptvBorderSoft)
    Box(Modifier.fillMaxWidth()) {
        LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth()
        .heightIn(max = (popupMaxHeight - 52.dp).coerceAtLeast(160.dp))
        .padding(end = 10.dp),
        ) {
            val builtInGroups = groups.filter {
                it in setOf("Favorites", "Recent", "All") }
            items(builtInGroups, key = {
                "builtin:$it" }) {
                group ->
                Row(
                Modifier.fillMaxWidth()
                .clickable {
                    onSelect(group)
                    open = false
                }
            .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (group == selected) {
                    Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = IptvAccent,
                    modifier = Modifier.size(17.dp),
                    )
                }
            else {
                Spacer(Modifier.size(17.dp))
            }
        Text(
        groupLabel(group),
        fontSize = 13.sp,
        fontWeight = if (group == selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (group == selected) IptvText else IptvText.copy(alpha = 0.78f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
        )
        counts[group]?.let {
            Text("$it", fontSize = 11.sp, color = IptvDim)
        }
}
}
sourceGroups.forEach {
    (sourceId, sourceInfo) ->
    val (sourceName, sourceGroupNames) = sourceInfo
    item(key = "source:$sourceId") {
        Row(
        Modifier.fillMaxWidth()
        .clickable {
            onToggleSource(sourceId) }
        .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
            if (sourceId in collapsedSources) "▸" else "▾",
            fontSize = 12.sp,
            color = IptvAccent,
            )
            Text(
            sourceName,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = IptvText.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            )
        }
}
if (sourceId !in collapsedSources) {
    items(sourceGroupNames.filter {
        it in groups }, key = {
        "$sourceId:$it" }) {
        group ->
        Row(
        Modifier.fillMaxWidth()
        .clickable {
            onSelect(group)
            open = false
        }
    .padding(start = 28.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (group == selected) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = IptvAccent, modifier = Modifier.size(17.dp))
        }
    else {
        Spacer(Modifier.size(17.dp))
    }
Text(
group,
fontSize = 12.5.sp,
fontWeight = if (group == selected) FontWeight.SemiBold else FontWeight.Normal,
color = if (group == selected) IptvText else IptvText.copy(alpha = 0.78f),
maxLines = 1,
overflow = TextOverflow.Ellipsis,
modifier = Modifier.weight(1f),
)
counts[group]?.let {
    Text("$it", fontSize = 11.sp, color = IptvDim) }
}
}
}
}
}
NuvioDesktopVerticalScrollbar(
state = listState,
modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp),
)
}
}
}
}
}}
@Composable
internal fun StatusBadge(text: String, background: Color, foreground: Color = Color.White) {
    Box(
    Modifier.clip(RoundedCornerShape(4.dp)).background(background)
    .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
        text.uppercase(Locale.US),
        fontSize = 9.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.7.sp,
        color = foreground,
        )
    }}
@Composable
internal fun ChannelLogo(name: String, logo: String?, size: Dp) {
    val color = channelTileColors[(name.hashCode() and 0x7fffffff) % channelTileColors.size]
    Box(
    Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(color),
    contentAlignment = Alignment.Center,
    ) {
        Text(
        initialsOf(name),
        color = Color.White,
        fontWeight = FontWeight.Bold,
        fontSize = (size.value * 0.31f).sp,
        letterSpacing = (-0.4).sp,
        )
        logo?.takeIf {
            it.isNotBlank() }?.let {
            url ->
            NuvioAsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            )
        }
}}
@Composable
internal fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, color: Color = IptvAccent) {
    Box(
    modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp))
    .background(Color(0x26FFFFFF)),
    ) {
        Box(
        Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight()
        .clip(RoundedCornerShape(999.dp))
        .background(color),
        )
    }}
@Composable
private fun ChannelRow(
channel: LiveChannel,
program: EpgProgram?,
selected: Boolean,
favorite: Boolean,
now: Long,
showName: Boolean,
showNumber: Boolean,
showLogo: Boolean,
showQuality: Boolean,
compact: Boolean,
outlineSelected: Boolean,
onClick: () -> Unit,
onToggleFavorite: () -> Unit,
onAssignGuide: () -> Unit = {
},) {
val quality = channel.quality ?: qualityOf(channel.name)
Row(
Modifier.fillMaxWidth()
.clip(RoundedCornerShape(10.dp))
.background(if (selected) Color(0xFF17171F) else Color.Transparent)
.then(
if (selected && outlineSelected) {
    Modifier.border(1.dp, Color(0xFF33333F), RoundedCornerShape(10.dp))
}
else {
    Modifier
},
)
.secondaryClickAt {
    onAssignGuide() }
.clickable(onClick = onClick)
.padding(horizontal = 10.dp, vertical = if (compact) 5.dp else 9.dp),
verticalAlignment = Alignment.CenterVertically,
horizontalArrangement = Arrangement.spacedBy(11.dp),
) {
    if (showLogo) {
        ChannelLogo(channel.name, channel.logo, if (compact) 38.dp else 46.dp)
    }
Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (showName) {
            Text(
            channel.name,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
            )
        }
    else if (showNumber) {
        Text(
        "${channel.number}",
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = IptvText,
        )
    }
if (showQuality) {
    quality?.let {
        StatusBadge(it, Color(0x1FFFFFFF), Color(0xFFDCDCE6)) }
}
}
if (!compact) {
    Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showNumber && showName) {
            Text("${channel.number}", fontSize = 10.sp, color = IptvDim)
            Text("·", fontSize = 10.sp, color = IptvDim)
        }
    Text(
    program?.title ?: channel.group,
    fontSize = 11.5.sp,
    color = IptvMuted,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.weight(1f),
    )
}
}
program?.let {
    ProgressLine(programProgress(it, now), Modifier.fillMaxWidth().padding(top = 2.dp))
}
}
IconButton(onClick = onToggleFavorite, modifier = Modifier.size(30.dp)) {
    Icon(
    Icons.Filled.Star,
    contentDescription = if (favorite) tr("Remove favorite") else tr("Add favorite"),
    tint = if (favorite) IptvStar else IptvDim,
    modifier = Modifier.size(16.dp),
    )
}
}}
@Composable
private fun MovieRow(movie: VodItem, selected: Boolean, onClick: () -> Unit) {
    Row(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(10.dp))
    .background(if (selected) Color(0xFF17171F) else Color.Transparent)
    .clickable(onClick = onClick)
    .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        ChannelLogo(movie.name, movie.logo, 46.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
            movie.name,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            )
            Text(
            buildString {
                append(movie.group)
                movie.durationSeconds?.takeIf {
                    it > 0 }?.let {
                    append(" · ").append(formatDuration(it.toLong()))
                }
        },
    fontSize = 11.5.sp,
    color = IptvMuted,
    maxLines = 1,
    )
}
}}
@Composable
private fun PlayerShell(
height: Dp,
live: Boolean,
channel: LiveChannel?,
movie: VodItem?,
progress: Float?,
programStart: Long?,
programStop: Long?,
canWatchFromStart: Boolean,
showNowLine: Boolean,
timeFormat: (Long) -> String,
onWatchFromStart: () -> Unit,
player: @Composable (Modifier) -> Unit,) {
    Column(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(16.dp))
    .background(Color(0x14FFFFFF))
    .border(1.dp, IptvBorderSoft, RoundedCornerShape(16.dp)),
    ) {
        Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val name = channel?.name ?: movie?.name
            if (name != null) {
                ChannelLogo(name, channel?.logo ?: movie?.logo, 30.dp)
                Text(
                name,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                )
            }
        if (live) StatusBadge("Live", IptvLive)
        val quality = channel?.let { it.quality ?: qualityOf(it.name) } ?: movie?.name?.let(::qualityOf)
        quality?.let {
            StatusBadge(it, Color(0x1FFFFFFF), Color(0xFFDCDCE6)) }
        Spacer(Modifier.weight(1f))
        channel?.group?.takeIf {
            it.isNotBlank() }?.let {
            StatusBadge(it, Color(0x14FFFFFF), Color(0xFFB9B9C6))
        }
    if (canWatchFromStart) {
        TextButton(onClick = onWatchFromStart) {
            Text(tr("Watch from start"), fontSize = 12.sp, color = IptvMuted)
        }
}
}
Box(
Modifier.fillMaxWidth().height(height).background(Color.Black),
contentAlignment = Alignment.Center,
) {
    player(Modifier.fillMaxSize())
}
if (live && showNowLine && progress != null && programStart != null && programStop != null) {
    Row(
    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(timeFormat(programStart), fontSize = 11.sp, color = IptvDim)
        ProgressLine(progress, Modifier.weight(1f), IptvAccent)
        Text(timeFormat(programStop), fontSize = 11.sp, color = IptvDim)
    }
}
}}
@Composable
private fun TitleRow(
title: String,
channelName: String?,
channelNumber: Int?,
timeRange: String?,
live: Boolean,
watchLabel: String,
recordLabel: String,
recording: Boolean,
favorite: Boolean,
showLiveActions: Boolean,
onWatch: () -> Unit,
onRecord: () -> Unit,
onFavorite: () -> Unit,
onGuide: () -> Unit,) {
    Row(
    Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            // LIVE sits above the title, on one line, instead of squeezed into the channel row.
            if (live) StatusBadge("Live", IptvLive)
            Text(
            title,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                channelName?.let {
                    Text(it, fontSize = 12.5.sp, color = IptvMuted) }
                channelNumber?.let {
                    StatusBadge("$it", Color(0x1FFFFFFF), Color(0xFFDCDCE6)) }
                timeRange?.let {
                    Text(it, fontSize = 12.sp, color = IptvDim) }
            }
    }
Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    ActionPill(watchLabel, Icons.Filled.PlayArrow, primary = true, onClick = onWatch)
    if (showLiveActions) {
        ActionPill(
        recordLabel,
        Icons.Filled.RadioButtonChecked,
        primary = false,
        tint = if (recording) IptvLive else IptvText,
        onClick = onRecord,
        )
        ActionPill(
        if (favorite) "Favorited" else "Favorite",
        Icons.Filled.Star,
        primary = false,
        tint = if (favorite) IptvStar else IptvText,
        onClick = onFavorite,
        )
        ActionPill("Guide", Icons.Filled.List, primary = false, onClick = onGuide)
    }
}
}}
@Composable
private fun ActionPill(
label: String,
icon: ImageVector,
primary: Boolean,
tint: Color = IptvText,
onClick: () -> Unit,) {
    Row(
    Modifier.clip(RoundedCornerShape(999.dp))
    .background(if (primary) IptvAccent else IptvRaised)
    .border(1.dp, if (primary) Color.Transparent else IptvBorder, RoundedCornerShape(999.dp))
    .clickable(onClick = onClick)
    .padding(horizontal = 14.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
        icon,
        contentDescription = null,
        tint = if (primary) Color.White else tint,
        modifier = Modifier.size(15.dp),
        )
        Text(
        label,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (primary) Color.White else tint,
        )
    }}
@Composable
internal fun InfoCard(
label: String,
title: String,
body: String?,
meta: String?,
progress: Float?,
modifier: Modifier,
bodyMaxLines: Int = 3,) {
    Column(
    modifier.clip(RoundedCornerShape(14.dp))
    .background(IptvPanel)
    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp))
    .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
        label.uppercase(Locale.US),
        fontSize = 10.sp,
        letterSpacing = 1.3.sp,
        color = IptvDim,
        )
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        body?.takeIf {
            it.isNotBlank() }?.let {
            Text(it, fontSize = 12.sp, color = IptvMuted, maxLines = bodyMaxLines, overflow = TextOverflow.Ellipsis)
        }
    meta?.let {
        Text(it, fontSize = 11.5.sp, color = IptvDim) }
    progress?.let {
        ProgressLine(it, Modifier.fillMaxWidth().padding(top = 3.dp)) }
}}
@Composable
internal fun RecordStrip(recording: Boolean, seconds: Long, channelName: String?, error: String?, onStop: () -> Unit, isHls: Boolean = false) {
    Row(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(12.dp))
    .background(Color(0xFF101016))
    .border(1.dp, IptvBorderSoft, RoundedCornerShape(12.dp))
    .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(999.dp)).background(if (recording) IptvLive else IptvDim))
        Column(Modifier.weight(1f)) {
            Text(
            when {
                recording && isHls -> tr("Recording HLS {0}", formatDuration(seconds))
                recording -> tr("Recording {0}", formatDuration(seconds))
                error != null -> tr("Recording stopped")
                else -> tr("Ready to record")
            },
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = when {
            recording -> Color(0xFFFF8A9B)
            error != null -> Color(0xFFFF8A9B)
            else -> IptvMuted
        },
    )
    if (error != null) {
        Text(error, fontSize = 11.sp, color = Color(0xFFFF8A9B), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
else channelName?.let {
    Text(
    if (isHls) tr("{0} · following the playlist", it) else it,
    fontSize = 11.sp,
    color = IptvDim,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    )
}
}
if (recording) {
    TextButton(onClick = onStop) {
        Text(tr("Stop"), fontSize = 12.sp, color = IptvMuted) }
}
}}
@Composable
private fun RecordingsCard(
recordings: List<Path>,
onRefresh: () -> Unit,
onOpenFolder: () -> Unit,
onChangeFolder: () -> Unit,
onPlay: (Path) -> Unit,
onDelete: (Path) -> Unit,) {
    Column(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(14.dp))
    .background(IptvPanel)
    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp))
    .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Recordings"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh) {
                Text(tr("Refresh"), fontSize = 12.sp, color = IptvMuted) }
            TextButton(onClick = onChangeFolder) {
                Text(tr("Change folder"), fontSize = 12.sp, color = IptvMuted) }
            TextButton(onClick = onOpenFolder) {
                Text(tr("Open folder"), fontSize = 12.sp, color = IptvMuted) }
        }
    if (recordings.isEmpty()) {
        Text(
        tr("No recordings yet."),
        fontSize = 12.sp,
        color = IptvDim,
        modifier = Modifier.padding(vertical = 6.dp),
        )
    }
else {
    recordings.forEach {
        path ->
        RecordingRow(path = path, onPlay = {
            onPlay(path) }, onDelete = {
            onDelete(path) })
    }
}
}}
@Composable
private fun GuideCard(
programs: List<EpgProgram>,
now: Long,
catchup: CatchupInfo?,
channelUrl: String?,
showTimes: Boolean,
showDetails: Boolean,
showNowLine: Boolean,
timeFormat: (Long) -> String,
onPlayFromArchive: (EpgProgram) -> Unit,) {
    Column(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(14.dp))
    .background(IptvPanel)
    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp))
    .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Guide", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("${programs.size} programs", fontSize = 11.sp, color = IptvDim)
        }
    Spacer(Modifier.height(6.dp))
    programs.take(40).forEach {
        program ->
        val archiveUrl = channelUrl?.takeIf {
            it.isNotBlank() }?.let {
            url ->
            catchup
            ?.takeIf {
                CatchupUrlBuilder.isAvailable(it, program.startMs, now) }
            ?.let {
                CatchupUrlBuilder.build(url, it, program.startMs, program.stopMs) }
        }
    Row(
    Modifier.fillMaxWidth()
    .clip(RoundedCornerShape(8.dp))
    .clickable(enabled = archiveUrl != null) {
        onPlayFromArchive(program) }
    .padding(vertical = 8.dp, horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showTimes) {
            Text(
            timeFormat(program.startMs),
            fontSize = 11.5.sp,
            color = IptvDim,
            modifier = Modifier.width(46.dp),
            )
        }
    Column(Modifier.weight(1f)) {
        Text(
        program.title,
        fontSize = 12.5.sp,
        fontWeight = if (program.isLive(now)) FontWeight.Bold else FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        )
        if (showDetails) {
            program.description?.takeIf {
                it.isNotBlank() }?.let {
                Text(it, fontSize = 11.sp, color = IptvDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
    }
}
if (showNowLine && program.isLive(now)) StatusBadge("Live", IptvLive)
if (archiveUrl != null) Text(tr("Replay"), fontSize = 10.5.sp, color = IptvMuted)
}
HorizontalDivider(color = IptvBorderSoft)
}
}}
@Composable
private fun RecordingRow(path: Path, onPlay: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(path.fileName.toString(), maxLines = 1, fontSize = 12.sp)
            Text(
            "${runCatching { path.toFile().length() / 1024 / 1024 }.getOrDefault(0L)} MB",
            color = IptvDim,
            fontSize = 10.5.sp,
            )
        }
    TextButton(onClick = onPlay) {
        Text(tr("Play"), fontSize = 12.sp) }
    TextButton(onClick = onDelete) {
        Text(tr("Delete"), fontSize = 12.sp, color = IptvMuted) }
}}

/** Turn installed addons' live catalogs on or off as Live TV sources. */
@Composable
private fun AddonChannelsDialog(
    catalogs: List<IptvAddonChannels.LiveCatalog>,
    isOn: (IptvAddonChannels.LiveCatalog) -> Boolean,
    onToggle: (IptvAddonChannels.LiveCatalog, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Addon channels")) },
        text = {
            Column(
                Modifier.width(470.dp).height(420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    tr("Live TV catalogs from your installed addons. Turn one on to add its channels to the guide."),
                    color = IptvMuted,
                    fontSize = 12.sp,
                )
                if (catalogs.isEmpty()) {
                    Text(
                        tr("No live catalogs found. Install an addon with a TV, sports or events catalog, then reopen this list."),
                        color = IptvDim,
                        fontSize = 12.sp,
                    )
                }
                catalogs.forEach { catalog ->
                    val on = isOn(catalog)
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onToggle(catalog, !on) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(
                            checked = on,
                            onCheckedChange = { onToggle(catalog, it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                "${catalog.addonName} · ${catalog.catalogName}",
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(catalog.catalogType, fontSize = 11.sp, color = IptvDim)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
    )
}

/* ------------------------------------------------------------------ helpers */
internal fun qualityOf(name: String): String? {
    val match = QualityPattern.find(name) ?: return null
    return match.value.uppercase(Locale.US)}
private val AdultGroupPattern = Regex(
"""\b(?:adult|xxx+|porn|18\s*\+)""",
RegexOption.IGNORE_CASE,)
private val QualityPattern = Regex("\\b(4K|UHD|FHD|HD|SD)\\b", RegexOption.IGNORE_CASE)
internal fun isAdultGroup(group: String): Boolean = AdultGroupPattern.containsMatchIn(group)
internal fun orderChannelsByCustom(
channels: List<LiveChannel>,
settings: IptvSettings,): List<LiveChannel> {
    val groupRank = settings.customGroupOrder.withIndex().associate {
        it.value to it.index }
    val channelRank = settings.customChannelOrder.mapValues {
        (_, keys) ->
        keys.withIndex().associate {
            it.value to it.index }
    }
return channels.sortedWith(
compareBy(
{
    groupRank[it.group] ?: Int.MAX_VALUE },
{
    channelRank[it.group]?.get(it.key) ?: Int.MAX_VALUE },
),
)}
private fun initialsOf(name: String): String {
    val words = name.split(' ', '-', '|', '/').filter {
        it.isNotBlank() }
    val letters = if (words.size >= 2) {
        listOf(words[0].first(), words[1].first())
    }
else {
    name.trim().take(2).toList()
}
return letters.joinToString("").uppercase(Locale.US)}
internal fun programProgress(program: EpgProgram, now: Long): Float {
    val total = program.stopMs - program.startMs
    if (total <= 0L) return 0f
    return ((now - program.startMs).toFloat() / total).coerceIn(0f, 1f)}
internal fun programMinutes(program: EpgProgram): Int =
((program.stopMs - program.startMs) / 60_000L).toInt().coerceAtLeast(1)
internal fun clock(timestamp: Long): String =
SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
private fun dayLabel(timestamp: Long): String =
SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(timestamp))
internal fun formatDuration(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, s)
    }
else {
    "%02d:%02d".format(m, s)
}}
private val iptvGroupPrefix = Regex("""^\s*[|\[(]?\s*[A-Za-z]{2,3}\s*[|\]):\-–]+\s*""")/** "US| Sports" -> "Sports", "[UK] News" -> "News", "|EN| Movies" -> "Movies". */
internal fun cleanIptvGroupName(group: String): String {
    val cleaned = iptvGroupPrefix.replace(group, "").trim()
    return cleaned.ifBlank {
        group }}/** Takes the user's cleanup words off the start or end of a channel name. */
internal fun cleanIptvChannelName(name: String, removals: List<String>): String {
    if (removals.isEmpty()) return name
    var result = name.trim()
    var changed = true
    while (changed) {
        changed = false
        for (word in removals) {
            val w = word.trim()
            if (w.isEmpty()) continue
            val start = Regex("""^\s*[|:\-–]?\s*${Regex.escape(w)}\s*[|:\-–]?\s+""", RegexOption.IGNORE_CASE)
            val end = Regex("""\s+[|:\-–(\[]?\s*${Regex.escape(w)}\s*[)\]]?\s*$""", RegexOption.IGNORE_CASE)
            val next = result.replace(start, "").replace(end, "").trim()
            if (next != result && next.isNotBlank()) {
                result = next
                changed = true
            }
    }
}
return result}
