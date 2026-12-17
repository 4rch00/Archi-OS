package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.data.CatchupUrlBuilder
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.LiveTvStatus
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.PlaylistSource
import io.ktor.http.Url
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

// ---- Guide helpers -----------------------------------------------------------

/** Stable key for a reminder on one channel's programme, matching [com.nuvio.app.livetv.model.Reminder]. */
internal fun guideReminderId(channelKey: String, startMs: Long): String = "$channelKey|$startMs"

/** Stable key for a scheduled recording on one channel's programme (channel + start time). */
internal fun guideRecordId(channelKey: String, startMs: Long): String = "$channelKey|$startMs"

private val guideSeriesTitleMarks =
    Regex("""\s*[\[(](new|live|hd|repeat|rpt|r)[\])]""", RegexOption.IGNORE_CASE)

/**
 * Stable key for a series rule on one channel's show: the same cleaned, normalised title the
 * recording scheduler stores for its series rules, so the Guide's series button can tell
 * whether a show is already set to record every airing.
 */
internal fun guideSeriesKey(channelKey: String, title: String): String {
    val cleaned = title.replace(guideSeriesTitleMarks, "").trim().ifBlank { title.trim() }
    return "$channelKey|" + LiveTvRepository.normalize(cleaned)
}

/** "20:05" on a 24-hour clock, "8:05 PM" otherwise, in the device's time zone. */
internal fun formatGuideTime(epochMs: Long, use24Hour: Boolean): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    val minute = dt.minute.toString().padStart(2, '0')
    if (use24Hour) return "${dt.hour.toString().padStart(2, '0')}:$minute"
    val hour12 = if (dt.hour % 12 == 0) 12 else dt.hour % 12
    val suffix = if (dt.hour < 12) "AM" else "PM"
    return "$hour12:$minute $suffix"
}

/** What is on a channel right now and what follows it. */
internal data class GuideNowNext(
    val current: EpgProgram?,
    val next: EpgProgram?,
) {
    val hasData: Boolean get() = current != null || next != null
}

/**
 * Picks the programme covering [nowMs] and the next one starting after it out of a channel's
 * listings. `LiveTvRepository.programs` is keyed by [LiveChannel.key] and sorted by start time
 * without overlaps, so a binary search finds the show on now.
 */
internal fun guideNowNext(programs: List<EpgProgram>?, nowMs: Long): GuideNowNext {
    if (programs.isNullOrEmpty()) return GuideNowNext(null, null)
    var lo = 0
    var hi = programs.size - 1
    var started = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (programs[mid].startMs <= nowMs) {
            started = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    val current = if (started >= 0) programs[started].takeIf { it.stopMs > nowMs } else null
    var nextIndex = started + 1
    while (nextIndex < programs.size && programs[nextIndex].stopMs <= nowMs) nextIndex += 1
    val next = programs.getOrNull(nextIndex)?.takeIf { it.startMs > nowMs }
    return GuideNowNext(current, next)
}

/** Just the server part of a link (no path or query), for the subtitle under a source's name. */
internal fun urlHostLabel(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    return runCatching {
        val address = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        val parsed = Url(address)
        val port = parsed.specifiedPort
        val host = if (port > 0 && port != 80 && port != 443) "${parsed.host}:$port" else parsed.host
        host.takeIf { it.isNotBlank() } ?: trimmed
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: trimmed.substringAfter("://").substringBefore('/')
}

/** Group names with how many channels each one has, sorted A–Z (shared by the Channels and Guide lists). */
internal fun liveTvGroupCounts(channels: List<LiveChannel>): List<Pair<String, Int>> =
    channels.groupBy { it.group.ifBlank { "Other" } }
        .map { entry -> entry.key to entry.value.size }
        .sortedBy { it.first.lowercase() }

// ---- Guide tab ---------------------------------------------------------------

/**
 * The Guide tab: what's on now and next for every channel, built from the channels list and the
 * repository's guide listings (`programs`, keyed by [LiveChannel.key]). A ticker moves "now"
 * along every 30 seconds. Tapping a card plays the channel, the same as the Channels tab.
 */
@Composable
internal fun IosLiveTvGuideTab(
    channels: List<LiveChannel>,
    playlists: List<PlaylistSource>?,
    programs: Map<String, List<EpgProgram>>,
    status: LiveTvStatus,
    settings: LiveTvSettings,
    query: String,
    selectedGroup: String?,
    hideWithoutGuide: Boolean,
    onQueryChange: (String) -> Unit,
    onSelectedGroupChange: (String?) -> Unit,
    onHideWithoutGuideChange: (Boolean) -> Unit,
    bottomPadding: Dp,
    onAddSource: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onRefresh: () -> Unit,
    onChannelClick: (LiveChannel) -> Unit,
    onPlayCatchup: (LiveChannel, EpgProgram) -> Unit = { _, _ -> },
    onArchiveNeeded: (List<LiveChannel>) -> Unit = {},
    remindedKeys: Set<String> = emptySet(),
    onToggleReminder: (LiveChannel, EpgProgram) -> Unit = { _, _ -> },
    scheduledKeys: Set<String> = emptySet(),
    onToggleRecord: ((LiveChannel, EpgProgram) -> Unit)? = null,
    seriesKeys: Set<String> = emptySet(),
    onToggleSeries: ((LiveChannel, EpgProgram) -> Unit)? = null,
    lockedGroupChips: List<Pair<String, Int>> = emptyList(),
    onLockedGroupClick: (String) -> Unit = {},
) {
    val sources = playlists
    if (sources == null) {
        LtvLoadingState(modifier = Modifier.fillMaxSize(), label = "Loading…")
        return
    }
    if (sources.isEmpty()) {
        LtvEmptyState(
            icon = Icons.Default.DateRange,
            title = "No playlists yet",
            message = "Add an M3U playlist, an Xtream login or a Stalker portal. Its guide (EPG) listings then appear here.",
            actionText = "Add playlist",
            actionIcon = Icons.Default.Add,
            onAction = onAddSource,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    val enabledSources = sources.filter { it.liveEnabled }
    // A playlist that has never finished a refresh (and hasn't failed) is still being fetched.
    val waitingForFirstLoad = enabledSources.any { it.lastUpdatedMs == 0L && it.lastError == null }
    val initialLoading = channels.isEmpty() && (status.loading || !status.loadedOnce || waitingForFirstLoad)
    when {
        initialLoading -> LtvLoadingState(
            modifier = Modifier.fillMaxSize(),
            label = status.message?.takeIf { it.isNotBlank() } ?: "Loading channels…",
        )
        channels.isEmpty() && enabledSources.isEmpty() -> LtvEmptyState(
            icon = Icons.Default.Tv,
            title = "No active playlists",
            message = "Every playlist is turned off. Turn one on in the Playlists tab to load its channels and guide.",
            actionText = "Open Playlists",
            onAction = onOpenPlaylists,
            modifier = Modifier.fillMaxSize(),
        )
        // Every channel is in a hidden group or locked group: the browser still shows the locked
        // group chips (and its "no channels" state), so only show "no channels found" when there
        // is nothing to unlock either.
        channels.isEmpty() && lockedGroupChips.isEmpty() -> {
            val failed = enabledSources.firstOrNull { it.lastError != null }
            if (failed != null) {
                LtvErrorState(
                    title = "Couldn't load channels",
                    message = "${failed.name}: ${failed.lastError.orEmpty()}",
                    onRetry = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LtvEmptyState(
                    icon = Icons.Default.Tv,
                    title = "No channels found",
                    message = "Your playlists loaded but have no live channels. Check the link or login in the Playlists tab.",
                    actionText = "Refresh",
                    actionIcon = Icons.Default.Refresh,
                    onAction = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        else -> IosGuideBrowser(
            channels = channels,
            programs = programs,
            status = status,
            settings = settings,
            query = query,
            selectedGroup = selectedGroup,
            hideWithoutGuide = hideWithoutGuide,
            onQueryChange = onQueryChange,
            onSelectedGroupChange = onSelectedGroupChange,
            onHideWithoutGuideChange = onHideWithoutGuideChange,
            failedSource = enabledSources.firstOrNull { it.lastError != null },
            bottomPadding = bottomPadding,
            onRefresh = onRefresh,
            onChannelClick = onChannelClick,
            onPlayCatchup = onPlayCatchup,
            onArchiveNeeded = onArchiveNeeded,
            remindedKeys = remindedKeys,
            onToggleReminder = onToggleReminder,
            scheduledKeys = scheduledKeys,
            onToggleRecord = onToggleRecord,
            seriesKeys = seriesKeys,
            onToggleSeries = onToggleSeries,
            lockedGroupChips = lockedGroupChips,
            onLockedGroupClick = onLockedGroupClick,
        )
    }
}

@Composable
private fun IosGuideBrowser(
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    status: LiveTvStatus,
    settings: LiveTvSettings,
    query: String,
    selectedGroup: String?,
    hideWithoutGuide: Boolean,
    onQueryChange: (String) -> Unit,
    onSelectedGroupChange: (String?) -> Unit,
    onHideWithoutGuideChange: (Boolean) -> Unit,
    failedSource: PlaylistSource?,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onChannelClick: (LiveChannel) -> Unit,
    onPlayCatchup: (LiveChannel, EpgProgram) -> Unit,
    onArchiveNeeded: (List<LiveChannel>) -> Unit,
    remindedKeys: Set<String>,
    onToggleReminder: (LiveChannel, EpgProgram) -> Unit,
    scheduledKeys: Set<String>,
    onToggleRecord: ((LiveChannel, EpgProgram) -> Unit)?,
    seriesKeys: Set<String>,
    onToggleSeries: ((LiveChannel, EpgProgram) -> Unit)?,
    lockedGroupChips: List<Pair<String, Int>>,
    onLockedGroupClick: (String) -> Unit,
) {
    val groups = remember(channels) { liveTvGroupCounts(channels) }
    LaunchedEffect(groups, selectedGroup) {
        if (selectedGroup != null && groups.none { it.first == selectedGroup }) onSelectedGroupChange(null)
    }
    val hasGuideData = remember(channels, programs) {
        channels.any { channel -> !programs[channel.key].isNullOrEmpty() }
    }

    // Wall clock for "now": moves the current programme, its progress bar and the next show along.
    var nowMs by remember { mutableStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = Clock.System.now().toEpochMilliseconds()
        }
    }

    val guide = remember(channels, programs, selectedGroup, query, hideWithoutGuide, nowMs) {
        buildGuideRows(channels, programs, selectedGroup, query, hideWithoutGuide, nowMs)
    }

    // The channel whose past programmes are open (the "Catch up" picker), when one is.
    var catchupChannel by remember { mutableStateOf<LiveChannel?>(null) }
    // Ask for the Xtream catch-up archive for the first channels in the guide (fills in past
    // listings when the guide file doesn't go far enough back; no-op for other sources).
    LaunchedEffect(channels) {
        if (channels.isNotEmpty()) onArchiveNeeded(channels.take(12))
    }
    val catchup = catchupChannel
    if (catchup != null) {
        LaunchedEffect(catchup.key) { onArchiveNeeded(listOf(catchup)) }
        IosGuideCatchupView(
            channel = catchup,
            programs = programs[catchup.key].orEmpty(),
            nowMs = nowMs,
            use24Hour = settings.use24HourClock,
            bottomPadding = bottomPadding,
            onBack = { catchupChannel = null },
            onPlay = { program -> onPlayCatchup(catchup, program) },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        LtvSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = "Search channels or shows",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "guide-group-all") {
                LtvGroupChip(
                    label = "All",
                    count = channels.size,
                    showCount = settings.showGroupCounts,
                    selected = selectedGroup == null,
                    onClick = { onSelectedGroupChange(null) },
                )
            }
            items(groups, key = { entry -> "guide-group:${entry.first}" }) { entry ->
                val name = entry.first
                val count = entry.second
                LtvGroupChip(
                    label = name,
                    count = count,
                    showCount = settings.showGroupCounts,
                    selected = selectedGroup == name,
                    onClick = { onSelectedGroupChange(if (selectedGroup == name) null else name) },
                )
            }
            // Locked groups keep a chip (with a lock) so their PIN prompt can be opened right here.
            items(lockedGroupChips, key = { entry -> "guide-locked:${entry.first}" }) { entry ->
                LtvGroupChip(
                    label = entry.first,
                    count = entry.second,
                    showCount = settings.showGroupCounts,
                    selected = false,
                    icon = Icons.Default.Lock,
                    onClick = { onLockedGroupClick(entry.first) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        if (hasGuideData) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LtvGroupChip(
                    label = "Hide channels without guide",
                    selected = hideWithoutGuide,
                    onClick = { onHideWithoutGuideChange(!hideWithoutGuide) },
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "Now ${formatGuideTime(nowMs, settings.use24HourClock)}",
                    color = LiveTvIosColors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        val loadingNotice = if (status.loading || status.quiet) {
            status.message?.takeIf { it.isNotBlank() } ?: "Updating playlists and guide…"
        } else {
            null
        }
        if (loadingNotice != null || failedSource != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (loadingNotice != null) {
                    LtvLoadingBanner(text = loadingNotice)
                }
                if (failedSource != null) {
                    LtvErrorBanner(
                        text = "${failedSource.name}: ${failedSource.lastError.orEmpty()}",
                        onRetry = onRefresh,
                    )
                }
            }
        }

        val trimmedQuery = query.trim()
        when {
            !hasGuideData -> {
                if (channels.isEmpty() && lockedGroupChips.isNotEmpty()) {
                    LtvEmptyState(
                        icon = Icons.Default.Lock,
                        title = "All channels are locked",
                        message = "Enter your PIN on a locked group above to open its channels and guide rows.",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (status.loading || status.quiet || !status.loadedOnce) {
                    LtvLoadingState(
                        modifier = Modifier.fillMaxSize(),
                        label = status.message?.takeIf { it.isNotBlank() } ?: "Loading guide…",
                    )
                } else {
                    LtvEmptyState(
                        icon = Icons.Default.DateRange,
                        title = "No guide data yet",
                        message = "Guide listings fill in from the EPG link inside your playlist (url-tvg) or from an EPG source you add in the Playlists tab.",
                        actionText = "Refresh guide",
                        actionIcon = Icons.Default.Refresh,
                        onAction = onRefresh,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            guide.rows.isEmpty() && channels.isEmpty() && lockedGroupChips.isNotEmpty() -> LtvEmptyState(
                icon = Icons.Default.Lock,
                title = "All channels are locked",
                message = "Enter your PIN on a locked group above to open its channels and guide rows.",
                modifier = Modifier.fillMaxSize(),
            )
            guide.rows.isEmpty() && guide.hiddenByGuideFilter > 0 -> LtvEmptyState(
                icon = Icons.Default.DateRange,
                title = "No guide data here",
                message = if (trimmedQuery.isNotEmpty()) {
                    "No channels matching \"$trimmedQuery\" have guide listings yet. Turn off \"Hide channels without guide\" to see every channel."
                } else {
                    "The channels in this group don't have guide listings yet. Turn off \"Hide channels without guide\" to see them."
                },
                actionText = "Show all channels",
                onAction = { onHideWithoutGuideChange(false) },
                modifier = Modifier.fillMaxSize(),
            )
            guide.rows.isEmpty() && trimmedQuery.isNotEmpty() -> LtvEmptyState(
                icon = Icons.Default.Search,
                title = "No channels match \"$trimmedQuery\"",
                message = "Try a different channel or show name, or clear the search.",
                modifier = Modifier.fillMaxSize(),
            )
            guide.rows.isEmpty() -> LtvEmptyState(
                icon = Icons.Default.Search,
                title = "No channels in this group",
                message = "Pick another group above.",
                modifier = Modifier.fillMaxSize(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
            ) {
                items(
                    items = guide.rows,
                    key = { row -> row.channel.key },
                    contentType = { "guide-channel" },
                ) { row ->
                    LtvGuideChannelRow(
                        row = row,
                        nowMs = nowMs,
                        use24Hour = settings.use24HourClock,
                        showLogo = settings.showChannelLogos,
                        showNumber = settings.showChannelNumbers,
                        onClick = { onChannelClick(row.channel) },
                        catchupAvailable = row.channel.catchup != null,
                        onCatchUp = { catchupChannel = row.channel },
                        remindedKeys = remindedKeys,
                        onToggleReminder = { program -> onToggleReminder(row.channel, program) },
                        scheduledKeys = scheduledKeys,
                        onToggleRecord = onToggleRecord,
                        seriesKeys = seriesKeys,
                        onToggleSeries = onToggleSeries,
                    )
                }
            }
        }
    }
}

/** One channel's row in the guide list: channel, what's on now, its progress and what's next. */
@Composable
private fun LtvGuideChannelRow(
    row: GuideRow,
    nowMs: Long,
    use24Hour: Boolean,
    showLogo: Boolean,
    showNumber: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    catchupAvailable: Boolean = false,
    onCatchUp: (() -> Unit)? = null,
    remindedKeys: Set<String> = emptySet(),
    onToggleReminder: ((EpgProgram) -> Unit)? = null,
    scheduledKeys: Set<String> = emptySet(),
    onToggleRecord: ((LiveChannel, EpgProgram) -> Unit)? = null,
    seriesKeys: Set<String> = emptySet(),
    onToggleSeries: ((LiveChannel, EpgProgram) -> Unit)? = null,
) {
    val channel = row.channel
    val current = row.current
    val next = row.next
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(LiveTvIosColors.surfaceRaised),
                contentAlignment = Alignment.Center,
            ) {
                val logo = channel.logo
                if (showLogo && !logo.isNullOrBlank()) {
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
                val subtitle = liveTvChannelSubtitle(channel, showNumber)
                if (subtitle.isNotBlank()) {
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
            when {
                channel.addon != null -> LtvTag(text = "ADD-ON")
                channel.drm != null -> LtvTag(text = "DRM")
                else -> Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = LiveTvIosColors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (current != null) {
            Text(
                text = current.displayTitle().ifBlank { "Untitled" },
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "${formatGuideTime(current.startMs, use24Hour)} – ${formatGuideTime(current.stopMs, use24Hour)}",
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            GuideProgressBar(progress = current.progress(nowMs))
        } else {
            Text(
                text = if (next != null) "Nothing on now" else "No guide data",
                color = LiveTvIosColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (next != null) {
            Spacer(Modifier.height(7.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LtvTag(text = "NEXT")
                Text(
                    text = "${formatGuideTime(next.startMs, use24Hour)} · ${next.displayTitle().ifBlank { "Untitled" }}",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onToggleReminder != null) {
                    val reminded = guideReminderId(channel.key, next.startMs) in remindedKeys
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (reminded) LiveTvIosColors.accent.copy(alpha = 0.18f)
                                else Color.Transparent
                            )
                            .clickable { onToggleReminder(next) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (reminded) Icons.Default.Notifications else Icons.Default.NotificationsNone,
                            contentDescription = if (reminded) "Remove reminder" else "Remind me",
                            tint = if (reminded) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (onToggleRecord != null) {
                    val recorded = guideRecordId(channel.key, next.startMs) in scheduledKeys
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (recorded) LiveTvIosColors.accent.copy(alpha = 0.18f)
                                else Color.Transparent
                            )
                            .clickable { onToggleRecord(channel, next) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (recorded) Icons.Default.FiberManualRecord else Icons.Default.RadioButtonUnchecked,
                            contentDescription = if (recorded) "Cancel recording" else "Record programme",
                            tint = if (recorded) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                            modifier = Modifier.size(if (recorded) 15.dp else 18.dp),
                        )
                    }
                }
                if (onToggleSeries != null) {
                    val seriesSet = guideSeriesKey(channel.key, next.title) in seriesKeys
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (seriesSet) LiveTvIosColors.accent.copy(alpha = 0.18f)
                                else Color.Transparent
                            )
                            .clickable { onToggleSeries(channel, next) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Autorenew,
                            contentDescription = if (seriesSet) "Stop series recording" else "Record series",
                            tint = if (seriesSet) LiveTvIosColors.accent else LiveTvIosColors.textSecondary,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }
        if (catchupAvailable && onCatchUp != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = LiveTvIosColors.textMuted,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "Past shows available",
                    color = LiveTvIosColors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                LtvPillButton(text = "Catch up", onClick = onCatchUp, icon = Icons.Default.History)
            }
        }
    }
}

// ---- Catch-up (past programmes) ----------------------------------------------

/** Past programmes of one channel that its catch-up archive can replay, newest first. */
@Composable
private fun IosGuideCatchupView(
    channel: LiveChannel,
    programs: List<EpgProgram>,
    nowMs: Long,
    use24Hour: Boolean,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onPlay: (EpgProgram) -> Unit,
) {
    val catchup = channel.catchup
    val past = remember(programs, catchup, nowMs / 60_000L) {
        if (catchup == null) {
            emptyList()
        } else {
            programs
                .filter { it.stopMs <= nowMs && CatchupUrlBuilder.isAvailable(catchup, it.startMs, nowMs) }
                .sortedByDescending { it.startMs }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = LiveTvIosColors.text,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Guide",
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                text = channel.name.ifBlank { "Catch up" },
                color = LiveTvIosColors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LtvTag(text = "CATCH UP")
        }
        Text(
            text = "Pick a past programme to replay from the start.",
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (past.isEmpty()) {
            val days = (catchup?.days ?: 0).coerceAtLeast(1)
            LtvEmptyState(
                icon = Icons.Default.History,
                title = "No past programmes to replay",
                message = if (catchup == null) {
                    "This channel doesn't offer catch-up."
                } else {
                    "Finished programmes from the last $days day${if (days == 1) "" else "s"} show up here once the guide has them."
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(top = 4.dp, bottom = bottomPadding + 24.dp),
            ) {
                items(past, key = { program -> "catchup:${program.startMs}" }) { program ->
                    LtvCatchupProgramRow(
                        program = program,
                        use24Hour = use24Hour,
                        onClick = { onPlay(program) },
                    )
                }
            }
        }
    }
}

/** One finished programme in the catch-up picker; tapping replays it from the archive. */
@Composable
private fun LtvCatchupProgramRow(
    program: EpgProgram,
    use24Hour: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = program.displayTitle().ifBlank { "Untitled" },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${formatGuideTime(program.startMs, use24Hour)} – ${formatGuideTime(program.stopMs, use24Hour)}",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "Replay",
                tint = LiveTvIosColors.accent,
                modifier = Modifier.size(22.dp),
            )
        }
        val description = program.description?.takeIf { it.isNotBlank() }
        if (description != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = description,
                color = LiveTvIosColors.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Thin progress bar for the programme on now (no animation between ticks, cheap to draw). */
@Composable
private fun GuideProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val fraction = progress.coerceIn(0f, 1f)
    val shape = RoundedCornerShape(2.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(shape)
            .background(LiveTvIosColors.surfaceRaised),
    ) {
        if (fraction > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .clip(shape)
                    .background(LiveTvIosColors.accent),
            )
        }
    }
}

// ---- Guide rows --------------------------------------------------------------

private data class GuideRow(
    val channel: LiveChannel,
    val current: EpgProgram?,
    val next: EpgProgram?,
)

private class GuideRowSet(
    val rows: List<GuideRow>,
    /** Channels that matched the group/search but were left out by "Hide channels without guide". */
    val hiddenByGuideFilter: Int,
)

private fun buildGuideRows(
    channels: List<LiveChannel>,
    programs: Map<String, List<EpgProgram>>,
    selectedGroup: String?,
    query: String,
    hideWithoutGuide: Boolean,
    nowMs: Long,
): GuideRowSet {
    val q = query.trim().lowercase()
    val rows = ArrayList<GuideRow>()
    var hidden = 0
    for (channel in channels) {
        if (selectedGroup != null && channel.group.ifBlank { "Other" } != selectedGroup) continue
        val nowNext = guideNowNext(programs[channel.key], nowMs)
        if (hideWithoutGuide && !nowNext.hasData) {
            if (q.isEmpty() || channel.name.lowercase().contains(q)) hidden += 1
            continue
        }
        if (q.isNotEmpty()) {
            val inName = channel.name.lowercase().contains(q)
            val inNow = nowNext.current?.displayTitle()?.lowercase()?.contains(q) == true
            val inNext = nowNext.next?.displayTitle()?.lowercase()?.contains(q) == true
            if (!inName && !inNow && !inNext) continue
        }
        rows += GuideRow(channel, nowNext.current, nowNext.next)
    }
    return GuideRowSet(rows, hidden)
}

// ---- EPG source card (Playlists tab) -----------------------------------------

/** One user-added guide (XMLTV) source in the Playlists tab. */
@Composable
internal fun LtvEpgSourceCard(
    source: EpgSource,
    onToggleEnabled: (Boolean) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = source.name.ifBlank { "Guide" },
                        color = if (source.enabled) LiveTvIosColors.text else LiveTvIosColors.textMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!source.enabled) {
                        LtvTag(text = "OFF")
                    }
                }
                Spacer(Modifier.height(3.dp))
                val details = listOfNotNull(
                    urlHostLabel(source.url).takeIf { it.isNotBlank() },
                    "${source.programCount} programme${if (source.programCount == 1) "" else "s"}"
                        .takeIf { source.programCount > 0 },
                ).joinToString(" · ").ifBlank { "Waiting for the first update" }
                Text(
                    text = details,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = source.enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = LiveTvIosColors.accent,
                    checkedBorderColor = LiveTvIosColors.accent,
                    uncheckedThumbColor = LiveTvIosColors.textSecondary,
                    uncheckedTrackColor = LiveTvIosColors.surfaceRaised,
                    uncheckedBorderColor = LiveTvIosColors.border,
                ),
            )
        }
        val error = source.lastError
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = error,
                color = LiveTvIosColors.error,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Spacer(Modifier.weight(1f))
            LtvPillButton(
                text = "Remove",
                onClick = onRemove,
                icon = Icons.Default.Delete,
            )
        }
    }
}

// ---- Add guide (EPG) dialog --------------------------------------------------

/** Small centered dialog for adding an XMLTV guide link (name + URL), styled like [LtvConfirmDialog]. */
@Composable
internal fun IosAddEpgDialog(
    submitting: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: (name: String, url: String) -> Unit,
) {
    PlatformBackHandler(enabled = !submitting) { onDismiss() }

    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val ready = url.isNotBlank() && !submitting
    val submit: () -> Unit = {
        if (ready) onSubmit(name, url)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(enabled = !submitting, onClick = onDismiss)
            .imePadding()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, shape)
                // Swallow taps on the card so they don't reach the dimmed backdrop.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
        ) {
            Text(
                text = "Add guide (EPG)",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Paste an XMLTV link (.xml or .xml.gz). Its listings fill in the Guide tab for channels in your playlists.",
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(14.dp))
            LtvTextField(
                label = "Name (optional)",
                value = name,
                onValueChange = { name = it },
                placeholder = "My guide",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            LtvTextField(
                label = "XMLTV link",
                value = url,
                onValueChange = { url = it },
                placeholder = "example.com/epg.xml",
                keyboardType = KeyboardType.Uri,
                modifier = Modifier.fillMaxWidth(),
            )
            val message = error
            if (!message.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = message,
                    color = LiveTvIosColors.error,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss, enabled = !submitting)
                LtvPillButton(
                    text = if (submitting) "Adding…" else "Add guide",
                    onClick = submit,
                    accent = true,
                    enabled = ready,
                )
            }
        }
    }
}
