package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioAsyncImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The Calendar's top-level tabs, matching the TV app. */
internal enum class CalendarTab(val label: String) {
    UPCOMING(tr("Upcoming")),
    RECENT(tr("Recently aired")),
    ON_TV(tr("Airing today")),
    FOLLOWING(tr("Following")),
}

/** What the Upcoming/Recently aired rows are filtered to. */
internal enum class CalendarFilter(val label: String) {
    ALL(tr("All")),
    SHOWS(tr("Shows")),
    MOVIES(tr("Movies")),
    AIRING("On my TV"),
}

/** The layout of the rows. */
internal enum class CalendarViewMode(val label: String) {
    LIST(tr("List")),
    WEEK(tr("Week")),
    MONTH(tr("Month")),
}

/** TV's measurements, so the two screens read the same. */
private val CalendarCardWidth = 208.dp
private val CalendarCardShape = RoundedCornerShape(12.dp)
private const val CalendarCardAspect = 16f / 9f
private val CalendarHeroHeight = 212.dp
private val CalendarBackdropHeight = 332.dp

/** TV indents the hero, tabs and filters by 64dp, not the card rows' 64dp scroll padding. */
private val CalendarContentPadding = 64.dp

/** The card rows scroll under the same 64dp edge, ending at 40dp. */
private val CalendarRowStart = 64.dp
private val CalendarRowEnd = 40.dp

/**
 * The Calendar, built the way the TV app builds it.
 *
 * The backdrop is the hero's artwork, bleeding across the top right of the screen and faded out
 * with a `DstIn` mask (not a bordered banner); the tabs and filters sit under it, then one row of
 * 16:9 cards per day. Desktop drops only the remote-specific parts: focus rings, DPAD stepping,
 * and the scroll-hold pacing.
 */
@Composable
internal fun CalendarDesktopScreen(
    onBack: () -> Unit,
    guideDays: List<IptvCalendarDay>,
    reminderIds: Set<String>,
    recordingIds: Set<String>,
    onPlayAiring: (IptvCalendarEntry) -> Unit,
    onToggleReminder: (IptvCalendarEntry) -> Unit,
    onToggleRecord: (IptvCalendarEntry) -> Unit,
    onOpenTitle: (CalendarItem) -> Unit,
) {
    var tab by remember { mutableStateOf(CalendarTab.UPCOMING) }
    var filter by remember { mutableStateOf(CalendarFilter.ALL) }
    var view by remember { mutableStateOf(CalendarViewMode.LIST) }
    var focusKey by remember { mutableStateOf<String?>(null) }
    val topChromePadding = com.nuvio.app.LocalDesktopTopChromePadding.current

    LaunchedEffect(Unit) { IptvCalendarRepository.load() }

    val releaseItems = IptvCalendarRepository.items
    val isLoading = IptvCalendarRepository.isLoading
    val error = IptvCalendarRepository.lastError
    val today = remember { LocalDate.now() }

    val (upcoming, recent) = remember(releaseItems, today) { groupCalendarItems(releaseItems, today) }

    val kindFilter = when (filter) {
        CalendarFilter.SHOWS -> setOf(CalendarItemKind.EPISODE)
        CalendarFilter.MOVIES -> setOf(CalendarItemKind.MOVIE)
        CalendarFilter.AIRING -> setOf(CalendarItemKind.AIRING)
        CalendarFilter.ALL -> emptySet()
    }

    val groups = remember(upcoming, recent, tab, filter) {
        val source = if (tab == CalendarTab.RECENT) recent else upcoming
        source.mapNotNull { group ->
            val items = filterCalendarItems(group.items, "", kindFilter)
            if (items.isEmpty()) null else group.copy(items = items)
        }
    }

    val hero = groups.asSequence()
        .flatMap { it.items.asSequence() }
        .firstOrNull { it.key == focusKey }
        ?: groups.firstOrNull()?.items?.firstOrNull()

    Box(Modifier.fillMaxSize().background(IptvBackground)) {
        // The artwork sits behind everything, like the TV app's backdrop.
        CalendarBackdrop(hero)

        Column(Modifier.fillMaxSize().padding(top = topChromePadding ?: 0.dp)) {
            error?.let { message ->
                Text(
                    message,
                    fontSize = 11.5.sp,
                    color = Color(0xFFFF8A9B),
                    modifier = Modifier.padding(horizontal = CalendarContentPadding, vertical = 4.dp),
                )
            }

            if (isLoading && releaseItems.isEmpty() && tab != CalendarTab.ON_TV) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = IptvAccent, strokeWidth = 2.dp)
                }
                return@Column
            }

            if (tab == CalendarTab.UPCOMING || tab == CalendarTab.RECENT) {
                CalendarHero(hero, today, isLoading, onOpenTitle)
            } else {
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier.padding(start = CalendarContentPadding, end = CalendarContentPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        when (tab) {
                            CalendarTab.FOLLOWING -> "Following"
                            CalendarTab.ON_TV -> tr("Airing today")
                            else -> "Calendar"
                        },
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        when {
                            tab == CalendarTab.FOLLOWING ->
                                "${IptvCalendarFollows.follows.distinctBy { it.key }.size} with the bell on"
                            isLoading -> tr("Looking up release dates…")
                            else -> tr("Programs from your Live TV guide")
                        },
                        fontSize = 13.sp,
                        color = IptvMuted,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            CalendarTabs(
                tab = tab,
                onTab = { tab = it; focusKey = null },
                filter = filter,
                onFilter = { filter = it },
                view = view,
                onView = { view = it },
                isLoading = isLoading,
                onRefresh = { IptvCalendarRepository.load(force = true) },
            )

            when (tab) {
                CalendarTab.ON_TV -> OnTvRows(
                    days = guideDays,
                    reminderIds = reminderIds,
                    recordingIds = recordingIds,
                    onPlay = onPlayAiring,
                    onToggleReminder = onToggleReminder,
                    onToggleRecord = onToggleRecord,
                )

                CalendarTab.FOLLOWING -> FollowingRow(
                    releases = releaseItems,
                    onOpenTitle = onOpenTitle,
                    onUnfollow = { follow -> IptvCalendarFollows.remove(follow.contentId, follow.contentType) },
                )

                CalendarTab.UPCOMING, CalendarTab.RECENT -> when (view) {
                    CalendarViewMode.MONTH -> MonthGrid(releaseItems, today, onOpenTitle)
                    CalendarViewMode.WEEK -> WeekGrid(releaseItems, today, onOpenTitle)
                    CalendarViewMode.LIST -> DayRows(
                        groups = groups,
                        today = today,
                        emptyMessage = if (tab == CalendarTab.RECENT) {
                            "Nothing aired recently."
                        } else {
                            "Nothing upcoming. Follow shows in your Library to fill the calendar."
                        },
                        onFocus = { focusKey = it.key },
                        onOpenTitle = onOpenTitle,
                    )
                }
            }
        }

        // Floats over the backdrop instead of taking a row of its own: the TV app has no
        // header here, and a bar above the hero pushed everything down.
        Box(
            Modifier.align(Alignment.TopStart)
                .padding(start = 8.dp, top = 6.dp)
                .size(34.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = tr("Back"),
                tint = IptvMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- backdrop

/**
 * The hero's artwork, bleeding from the top-right and faded on two edges with a `DstIn` mask,
 * which is how the TV app gets a soft blend into the page instead of a hard banner edge.
 */
@Composable
private fun CalendarBackdrop(item: CalendarItem?) {
    val art = item?.background ?: item?.poster
    if (art == null) return
    Box(Modifier.fillMaxWidth().height(CalendarBackdropHeight)) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.74f)
                .fillMaxHeight()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    // Left edge: clear to solid across the first 60%.
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.18f to Color.Black.copy(alpha = 0.25f),
                            0.42f to Color.Black.copy(alpha = 0.75f),
                            0.62f to Color.Black,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                    // Bottom: solid to clear over the last 45%.
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black,
                            0.55f to Color.Black,
                            0.8f to Color.Black.copy(alpha = 0.45f),
                            1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            NuvioAsyncImage(
                model = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// ---------------------------------------------------------------- hero

@Composable
private fun CalendarHero(
    item: CalendarItem?,
    today: LocalDate,
    loading: Boolean,
    onOpenTitle: (CalendarItem) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .height(CalendarHeroHeight)
            .clickable(enabled = item != null) { item?.let(onOpenTitle) }
            .padding(start = CalendarContentPadding, top = 26.dp, end = 40.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (item == null) {
            Text(tr("Calendar"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, fontFamily = com.nuvio.app.core.ui.headingFont)
            Text(
                if (loading) tr("Looking up release dates…") else tr("Nothing to show yet."),
                fontSize = 15.sp,
                color = IptvMuted,
            )
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!item.hasAired) CalendarChip("NEW", IptvLive, Color.White)
            CalendarChip(calendarSoonText(item, today).uppercase(), Color.White.copy(alpha = 0.16f), Color.White)
        }
        Text(
            item.title.uppercase(),
            fontSize = 28.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(560.dp),
        )
        val line = calendarHeroLine(item)
        if (line.isNotBlank()) {
            Text(
                line,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(560.dp),
            )
        }
        Text(
            listOfNotNull(
                calendarDayWord(item.day, today),
                item.cardTimeLabel()?.takeIf { it.contains(":") },
                item.runtimeMin?.let { "$it min" },
            ).joinToString(" \u00B7 "),
            fontSize = 13.sp,
            color = IptvMuted,
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun FollowButton(item: CalendarItem) {
    val followed = IptvCalendarFollows.isFollowed(item.contentId, item.contentType)
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(IptvRaised)
            .clickable {
                IptvCalendarFollows.toggle(
                    CalendarFollowedTitle(
                        contentId = item.contentId,
                        contentType = item.contentType,
                        name = item.title,
                        poster = item.poster,
                        background = item.background,
                        addonBaseUrl = item.addonBaseUrl,
                    ),
                )
            }
            .padding(horizontal = 13.dp, vertical = 6.dp),
    ) {
        Text(
            if (followed) "Following" else "Follow",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (followed) IptvStar else IptvMuted,
        )
    }
}

// ---------------------------------------------------------------- tabs and filters

@Composable
private fun CalendarTabs(
    tab: CalendarTab,
    onTab: (CalendarTab) -> Unit,
    filter: CalendarFilter,
    onFilter: (CalendarFilter) -> Unit,
    view: CalendarViewMode,
    onView: (CalendarViewMode) -> Unit,
    isLoading: Boolean,
    onRefresh: () -> Unit,
) {
    val showsFilters = tab == CalendarTab.UPCOMING || tab == CalendarTab.RECENT
    Row(
        Modifier.fillMaxWidth().padding(start = CalendarContentPadding - 8.dp, end = 32.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CalendarTab.entries.forEach { candidate ->
            CalendarTabButton(candidate.label, candidate == tab) { onTab(candidate) }
        }
        Spacer(Modifier.weight(1f))
        if (showsFilters) {
            Segment(
                options = CalendarViewMode.entries.map { it.name to it.label },
                selected = view.name,
                onSelect = { name -> CalendarViewMode.entries.firstOrNull { it.name == name }?.let(onView) },
            )
            Spacer(Modifier.width(6.dp))
        }
        RefreshButton(isLoading = isLoading, onClick = onRefresh)
    }
    if (showsFilters) {
        Row(
            Modifier.padding(start = CalendarContentPadding, end = CalendarContentPadding, top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CalendarFilter.entries.forEach { candidate ->
                CalendarFilterChip(candidate.label, candidate == filter) { onFilter(candidate) }
            }
        }
    }
}

/**
 * A tab, as the TV draws it: plain text with an accent underline under the one you are on —
 * not a pill. 15sp, semibold when selected.
 */
@Composable
private fun CalendarTabButton(text: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) IptvText else IptvMuted,
        )
        Spacer(Modifier.height(3.dp))
        // The underline is always laid out, so selecting a tab does not shift the row.
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) IptvAccent else Color.Transparent),
        )
    }
}

/**
 * List · Week · Month in one control, as on the TV: a rounded track with the selected segment
 * filled in the accent and bolded.
 */
@Composable
private fun Segment(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(IptvRaised)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (isSelected) IptvAccent else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 11.dp, vertical = 4.dp),
            ) {
                Text(
                    label,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) Color.White else IptvMuted,
                )
            }
        }
    }
}

/** The circular refresh on the tab row's right end. */
@Composable
private fun RefreshButton(isLoading: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(50))
            .background(IptvRaised)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            CircularProgressIndicator(color = IptvMuted, strokeWidth = 1.5.dp, modifier = Modifier.size(14.dp))
        } else {
            Icon(
                Icons.Filled.Refresh,
                contentDescription = tr("Refresh"),
                tint = IptvMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * A filter chip, matching the TV's quieter `Pill`: 12sp, a light accent wash when selected
 * rather than a solid fill, so the filters read as secondary to the tabs.
 */
@Composable
private fun CalendarFilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) IptvAccent.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) IptvText else IptvMuted,
        )
    }
}

// ---------------------------------------------------------------- day rows

@Composable
private fun DayRows(
    groups: List<CalendarDayGroup>,
    today: LocalDate,
    emptyMessage: String,
    onFocus: (CalendarItem) -> Unit,
    onOpenTitle: (CalendarItem) -> Unit,
) {
    if (groups.isEmpty()) {
        CalendarEmpty(emptyMessage)
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        groups.forEach { group ->
            item(key = "day-${group.date}") {
                Column {
                    CalendarDayHeader(group.date, group.items.size, today)
                    LazyRow(
                        contentPadding = PaddingValues(
                            start = CalendarRowStart,
                            end = CalendarRowEnd,
                            top = 6.dp,
                            bottom = 4.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(group.items, key = { it.key }) { item ->
                            ReleaseCard(
                                item = item,
                                today = today,
                                onFocus = { onFocus(item) },
                                onClick = { onOpenTitle(item) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDayHeader(date: LocalDate, count: Int, today: LocalDate) {
    Row(
        Modifier.padding(start = CalendarContentPadding, end = CalendarContentPadding, bottom = 2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(calendarDayWord(date, today), fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text(
            date.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault())),
            fontSize = 13.sp,
            color = IptvMuted,
        )
        Spacer(Modifier.width(8.dp))
        Text("\u00B7 $count", fontSize = 13.sp, color = IptvMuted)
    }
}

/**
 * One 16:9 card: art, a dark bottom edge so the name reads, the time top-left, a state tag
 * top-right and the title across the bottom. Matches the TV app's `WideCard`.
 */
@Composable
private fun ReleaseCard(
    item: CalendarItem,
    today: LocalDate,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    Column(Modifier.width(CalendarCardWidth), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(CalendarCardWidth, CalendarCardWidth / CalendarCardAspect)
                .clip(CalendarCardShape)
                .background(IptvPanel)
                .clickable {
                    onFocus()
                    onClick()
                },
        ) {
            val art = item.cardArt()
            if (art != null) {
                NuvioAsyncImage(
                    model = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().background(IptvRaised))
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f)),
                ),
            )
            Row(
                Modifier.align(Alignment.TopStart).padding(7.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item.cardTimeLabel()?.let { label ->
                    CalendarChip(label, Color.Black.copy(alpha = 0.78f), Color.White)
                }
            }
            Box(Modifier.align(Alignment.TopEnd).padding(7.dp)) {
                when {
                    item.isToday -> CalendarChip("TODAY", IptvLive, Color.White)
                    !item.hasAired -> CalendarChip("NEW", IptvLive, Color.White)
                    else -> Unit
                }
            }
            Text(
                item.title.uppercase(),
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 9.dp, vertical = 7.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                calendarCardCaption(item, today),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = IptvMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 2.dp),
            )
            BellIcon(
                active = IptvCalendarFollows.isFollowed(item.contentId, item.contentType),
                onClick = {
                    IptvCalendarFollows.toggle(
                        CalendarFollowedTitle(
                            contentId = item.contentId,
                            contentType = item.contentType,
                            name = item.title,
                            poster = item.poster,
                            background = item.background,
                            addonBaseUrl = item.addonBaseUrl,
                        ),
                    )
                },
            )
        }
    }
}

// ---------------------------------------------------------------- Live TV

@Composable
private fun OnTvRows(
    days: List<IptvCalendarDay>,
    reminderIds: Set<String>,
    recordingIds: Set<String>,
    onPlay: (IptvCalendarEntry) -> Unit,
    onToggleReminder: (IptvCalendarEntry) -> Unit,
    onToggleRecord: (IptvCalendarEntry) -> Unit,
) {
    if (days.isEmpty()) {
        CalendarEmpty(tr("Nothing upcoming in your guide."))
        return
    }
    val today = LocalDate.now()
    LazyColumn(
        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        days.forEach { day ->
            item(key = "tv-${day.date}") {
                Column {
                    CalendarDayHeader(day.date, day.entries.size, today)
                    LazyRow(
                        contentPadding = PaddingValues(
                            start = CalendarRowStart,
                            end = CalendarRowEnd,
                            top = 6.dp,
                            bottom = 4.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // A guide can list the same show twice.
                        items(day.entries.distinctBy { it.channelKey to it.startMs }, key = { "${it.channelKey}|${it.startMs}" }) { entry ->
                            AiringCard(
                                entry = entry,
                                hasReminder = entry.id in reminderIds,
                                isRecording = entry.id in recordingIds,
                                onPlay = { onPlay(entry) },
                                onToggleReminder = { onToggleReminder(entry) },
                                onToggleRecord = { onToggleRecord(entry) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiringCard(
    entry: IptvCalendarEntry,
    hasReminder: Boolean,
    isRecording: Boolean,
    onPlay: () -> Unit,
    onToggleReminder: () -> Unit,
    onToggleRecord: () -> Unit,
) {
    Column(Modifier.width(CalendarCardWidth), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(CalendarCardWidth, CalendarCardWidth / CalendarCardAspect)
                .clip(CalendarCardShape)
                .background(IptvPanel)
                .clickable(onClick = onPlay),
        ) {
            entry.channelLogo?.let { logo ->
                NuvioAsyncImage(
                    model = logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.align(Alignment.Center).size(56.dp),
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f)),
                ),
            )
            Row(Modifier.align(Alignment.TopStart).padding(7.dp)) {
                CalendarChip(entryTimeLabel(entry), Color.Black.copy(alpha = 0.78f), Color.White)
            }
            Box(Modifier.align(Alignment.TopEnd).padding(7.dp)) {
                when {
                    entry.isLive -> CalendarChip("LIVE", IptvLive, Color.White)
                    isRecording -> CalendarChip("REC", IptvLive, Color.White)
                    hasReminder -> CalendarChip("SET", IptvStar, Color(0xFF111111))
                    else -> Unit
                }
            }
            Row(
                Modifier.align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    entry.title.uppercase(),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                CalendarChip(entry.channelName.take(14), Color.White.copy(alpha = 0.9f), Color(0xFF111111))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("{0} · {1} min", entry.channelName, entry.durationMs / 60_000),
                fontSize = 12.sp,
                color = IptvMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            BellIcon(active = hasReminder, onClick = onToggleReminder)
            RecordIcon(active = isRecording, onClick = onToggleRecord)
        }
    }
}

// ---------------------------------------------------------------- following

@Composable
private fun FollowingRow(
    releases: List<CalendarItem>,
    onOpenTitle: (CalendarItem) -> Unit,
    onUnfollow: (CalendarFollowedTitle) -> Unit,
) {
    val follows = IptvCalendarFollows.follows
    val rows = remember(follows, releases) {
        buildFollowingRows(follows, releases, System.currentTimeMillis())
    }
    if (rows.isEmpty()) {
        CalendarEmpty(tr("You are not following anything yet. Use Follow on a title to add it here."))
        return
    }
    val today = LocalDate.now()
    Column {
        CalendarDayHeader(today, rows.size, today)
        LazyRow(
            contentPadding = PaddingValues(
                start = CalendarRowStart,
                            end = CalendarRowEnd,
                top = 6.dp,
                bottom = 8.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(rows, key = { it.follow.key }) { row ->
                Column(Modifier.width(CalendarCardWidth), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(CalendarCardWidth, CalendarCardWidth / CalendarCardAspect)
                            .clip(CalendarCardShape)
                            .background(IptvPanel)
                            .clickable { row.item?.let(onOpenTitle) },
                    ) {
                        val art = row.follow.background ?: row.follow.poster
                        if (art != null) {
                            NuvioAsyncImage(
                                model = art,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    0.4f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = 0.88f),
                                ),
                            ),
                        )
                        Box(Modifier.align(Alignment.TopEnd).padding(7.dp)) {
                            if (row.state == CalendarFollowingState.ON_NOW) {
                                CalendarChip(tr("ON NOW"), IptvLive, Color.White)
                            }
                        }
                        Text(
                            row.follow.name.uppercase(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart)
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            followingStateLabel(row),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = IptvMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        BellIcon(active = true, onClick = { onUnfollow(row.follow) })
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- month and week

@Composable
private fun MonthGrid(
    items: List<CalendarItem>,
    today: LocalDate,
    onOpenTitle: (CalendarItem) -> Unit,
) {
    var month by remember { mutableStateOf(java.time.YearMonth.now()) }
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    val grid = remember(items, month, today) { buildCalendarMonthGrid(month, items, today) }
    val selectedItems = remember(grid, selected) {
        selected?.let { date -> grid.cells.firstOrNull { it.date == date }?.items.orEmpty() }.orEmpty()
    }
    Column(Modifier.fillMaxSize().padding(horizontal = CalendarContentPadding, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { month = month.minusMonths(1) }) {
                Text("\u2039", fontSize = 18.sp, color = IptvMuted)
            }
            Text(
                month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            TextButton(onClick = { month = month.plusMonths(1) }) {
                Text("\u203A", fontSize = 18.sp, color = IptvMuted)
            }
            Spacer(Modifier.weight(1f))
            if (month != java.time.YearMonth.now()) {
                TextButton(onClick = { month = java.time.YearMonth.now() }) {
                    Text(tr("This month"), fontSize = 11.5.sp, color = IptvMuted)
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { label ->
                Text(
                    label,
                    fontSize = 10.sp,
                    color = IptvDim,
                    modifier = Modifier.weight(1f).padding(start = 3.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Column(Modifier.weight(1f)) {
            grid.weeks().forEach { week ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    week.forEach { cell ->
                        val isSelected = cell.date == selected
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    when {
                                        isSelected -> IptvAccent.copy(alpha = 0.18f)
                                        cell.inMonth -> IptvPanel
                                        else -> IptvPanel.copy(alpha = 0.35f)
                                    },
                                )
                                .border(
                                    1.dp,
                                    when {
                                        isSelected -> IptvAccent.copy(alpha = 0.55f)
                                        cell.isToday -> IptvAccent.copy(alpha = 0.4f)
                                        else -> IptvBorderSoft
                                    },
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { selected = if (isSelected) null else cell.date }
                                .padding(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${cell.date.dayOfMonth}",
                                    fontSize = 11.sp,
                                    fontWeight = if (cell.isToday) FontWeight.Bold else FontWeight.Normal,
                                    color = when {
                                        cell.isToday -> IptvAccent
                                        cell.inMonth -> IptvText
                                        else -> IptvDim
                                    },
                                )
                                if (!cell.isEmpty) {
                                    Spacer(Modifier.width(3.dp))
                                    Text("\u00B7 ${cell.items.size}", fontSize = 9.sp, color = IptvMuted)
                                }
                            }
                            cell.items.take(2).forEach { cellItem ->
                                Text(
                                    cellItem.title,
                                    fontSize = 9.sp,
                                    color = if (cell.inMonth) IptvMuted else IptvDim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (selectedItems.isNotEmpty()) {
            Text(calendarDayLabel(selectedItems.first().day), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(selectedItems, key = { it.key }) { item ->
                    ReleaseCard(item = item, today = today, onFocus = {}, onClick = { onOpenTitle(item) })
                }
            }
        }
    }
}

@Composable
private fun WeekGrid(
    items: List<CalendarItem>,
    today: LocalDate,
    onOpenTitle: (CalendarItem) -> Unit,
) {
    var anchor by remember { mutableStateOf(today) }
    val days = remember(items, anchor, today) { buildCalendarWeek(anchor, items, today) }
    Column(Modifier.fillMaxSize().padding(horizontal = CalendarContentPadding, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { anchor = anchor.minusWeeks(1) }) {
                Text("\u2039", fontSize = 18.sp, color = IptvMuted)
            }
            Text(
                weekRangeLabel(anchor),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            TextButton(onClick = { anchor = anchor.plusWeeks(1) }) {
                Text("\u203A", fontSize = 18.sp, color = IptvMuted)
            }
            Spacer(Modifier.weight(1f))
            if (anchor != today) {
                TextButton(onClick = { anchor = today }) {
                    Text(tr("This week"), fontSize = 11.5.sp, color = IptvMuted)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            days.forEach { day ->
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(IptvPanel.copy(alpha = 0.85f))
                        .border(
                            1.dp,
                            if (day.isToday) IptvAccent.copy(alpha = 0.5f) else IptvBorderSoft,
                            RoundedCornerShape(10.dp),
                        )
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        shortWeekdayLabel(day.date),
                        fontSize = 10.5.sp,
                        color = if (day.isToday) IptvAccent else IptvDim,
                        fontWeight = if (day.isToday) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text("${day.date.dayOfMonth}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (day.items.isEmpty()) {
                        Text("\u2014", fontSize = 10.sp, color = IptvDim)
                    } else {
                        day.items.forEach { item ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(IptvRaised)
                                    .clickable { onOpenTitle(item) }
                                    .padding(horizontal = 5.dp, vertical = 3.dp),
                            ) {
                                Text(item.title, fontSize = 9.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- chrome

/** A tag, matching the TV app's `LiveTag`: 5dp corners, 6x1dp padding, 10sp ExtraBold. */
@Composable
private fun CalendarChip(text: String, background: Color, foreground: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        Text(
            text.uppercase(),
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            color = foreground,
            maxLines = 1,
        )
    }
}

@Composable
private fun BellIcon(active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) IptvStar.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (active) Icons.Filled.NotificationsActive else Icons.Filled.Notifications,
            contentDescription = if (active) tr("Remove reminder") else tr("Set reminder"),
            tint = if (active) IptvStar else IptvMuted,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
private fun RecordIcon(active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) IptvLive.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.DateRange,
            contentDescription = if (active) tr("Cancel recording") else "Record",
            tint = if (active) IptvLive else IptvMuted,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
private fun CalendarEmpty(message: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.6f)
            .padding(horizontal = CalendarContentPadding)
            .clip(RoundedCornerShape(14.dp))
            .background(IptvPanel)
            .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.DateRange, contentDescription = null, tint = IptvDim, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(10.dp))
        Text(message, fontSize = 12.5.sp, color = IptvMuted)
    }
}

// ---------------------------------------------------------------- labels

/** TV's episode code reads "S2 · E9", not "S2E9". */
internal fun calendarEpisodeCode(season: Int?, episode: Int?): String? =
    if (season == null || episode == null) null else "S$season \u00B7 E$episode"

/** The card's picture: the episode's own still wins, as on the TV. */
internal fun CalendarItem.cardArt(): String? = episodeImage ?: background ?: poster

/** A real clock time when the entry has one, else what kind of release it is. */
internal fun CalendarItem.cardTimeLabel(use24Hour: Boolean = false): String? = when {
    streaming -> "Streaming"
    airMs > dayStartMs -> Instant.ofEpochMilli(airMs)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(DateTimeFormatter.ofPattern(if (use24Hour) "HH:mm" else "h:mm a", Locale.getDefault()))
    kind == CalendarItemKind.GAME -> null
    kind == CalendarItemKind.MOVIE -> tr("At home")
    else -> "Streaming"
}

/** The line under the hero's title: the episode code, then its name. */
internal fun calendarHeroLine(item: CalendarItem): String =
    listOfNotNull(
        calendarEpisodeCode(item.season, item.episode),
        item.episodeTitle,
    ).joinToString(" \u00B7 ")

/** The line under a card: the episode code, or what kind of entry it is. */
internal fun calendarCardCaption(item: CalendarItem, today: LocalDate): String = when (item.kind) {
    CalendarItemKind.MOVIE -> calendarEpisodeCode(null, null) ?: "Movie"
    CalendarItemKind.GAME -> calendarDayWord(item.day, today)
    CalendarItemKind.AIRING -> item.subtitle.orEmpty()
    CalendarItemKind.EPISODE -> calendarEpisodeCode(item.season, item.episode) ?: ""
}

/** "Today", "Tomorrow", "In 5 days", "2 days ago" — the TV app's wording. */
internal fun calendarSoonText(item: CalendarItem, today: LocalDate): String {
    val days = ChronoUnit.DAYS.between(today, item.day)
    return when {
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        days > 1L -> tr("In {0} days", days)
        days == -1L -> "Yesterday"
        else -> tr("{0} days ago", -days)
    }
}

/** "Today", "Tomorrow", a weekday within the coming week, else the date. */
internal fun calendarDayWord(day: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, day)) {
    0L -> "Today"
    1L -> "Tomorrow"
    -1L -> "Yesterday"
    in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))
    else -> day.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.getDefault()))
}

internal fun calendarItemKindLabel(item: CalendarItem): String = when (item.kind) {
    CalendarItemKind.EPISODE -> "Episode"
    CalendarItemKind.MOVIE -> "Film"
    CalendarItemKind.AIRING -> "On TV"
    CalendarItemKind.GAME -> "Game"
}

/** "Today", "Tomorrow", else "Fri 6 Mar". */
internal fun calendarDayLabel(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    today.minusDays(1) -> "Yesterday"
    else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
}

internal fun weekRangeLabel(anchor: LocalDate): String {
    val monday = anchor.minusDays(((anchor.dayOfWeek.value + 6) % 7).toLong())
    val sunday = monday.plusDays(6)
    val format = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    return "${monday.format(format)} \u2013 ${sunday.format(format)}"
}

internal fun shortWeekdayLabel(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault()))
