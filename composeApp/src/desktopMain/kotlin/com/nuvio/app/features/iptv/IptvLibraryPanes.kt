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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioAsyncImage
import java.nio.file.Path
import java.util.Locale

/** The episode list of one series, grouped by season. */
@Composable
internal fun IptvSeriesEpisodesPane(
    series: VodItem,
    loading: Boolean,
    onBack: () -> Unit,
    onPlayEpisode: (VodEpisode) -> Unit,
) {
    val seasons = remember(series.key, series.episodes) {
        series.episodes.distinctBy { Triple(it.season, it.number, it.url) }.groupBy { it.season }.toSortedMap()
    }
    var meta by remember(series.key) { mutableStateOf<VodMeta?>(null) }
    LaunchedEffect(series.key) { meta = IptvVodMetadata.metaFor(series) }
    val shown = IptvVodMetadata.enriched(series, meta)
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("Back"), fontSize = 12.sp, color = IptvDim) }
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier.width(46.dp).aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(vodTileColor(shown.name)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    vodInitials(shown.name),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
                shown.logo?.takeIf { it.isNotBlank() }?.let { url ->
                    NuvioAsyncImage(
                        model = url,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(shown.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(
                    when {
                        loading -> tr("Loading episodes…")
                        series.episodes.isEmpty() -> tr("No episodes listed for this series")
                        else -> listOfNotNull(vodMetaLine(shown).ifBlank { null }, shown.group)
                            .joinToString(" · ")
                    },
                    fontSize = 11.5.sp,
                    color = IptvDim,
                )
            }
            Text("${series.episodes.size}", fontSize = 12.sp, color = IptvDim)
        }
        if (!shown.plot.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                shown.plot,
                fontSize = 12.5.sp,
                color = IptvMuted,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))

        if (series.episodes.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(IptvPanel)
                    .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.VideoLibrary, contentDescription = null, tint = IptvDim, modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(10.dp))
                Text(
                    if (loading) tr("Fetching the episode list from your provider…")
                    else tr("This series has no episode list. Movies in your playlist open directly."),
                    fontSize = 12.5.sp,
                    color = IptvMuted,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                seasons.forEach { (season, episodes) ->
                    item(key = "season-$season") {
                        Text(
                            tr("Season {0}", season),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = IptvMuted,
                            modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                        )
                    }
                    items(episodes, key = { "${it.season}-${it.number}-${it.url}" }) { episode ->
                        EpisodeRow(episode = episode, onClick = { onPlayEpisode(episode) })
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: VodEpisode, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(IptvPanel)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!episode.image.isNullOrBlank()) {
            Box(
                Modifier.width(64.dp).aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(IptvRaised),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = IptvMuted, modifier = Modifier.size(16.dp))
                NuvioAsyncImage(
                    model = episode.image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        } else {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).background(IptvRaised),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = IptvMuted, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${episode.number}. ${episode.title}",
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!episode.plot.isNullOrBlank()) {
                Text(
                    episode.plot,
                    fontSize = 10.5.sp,
                    color = IptvDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        episode.durationSeconds?.takeIf { it > 0 }?.let { seconds ->
            Text(formatVodDuration(seconds.toLong()), fontSize = 10.5.sp, color = IptvDim)
        }
    }
}

/**
 * How a movie or series page is ordered and whether duplicates are merged (the TV's On Demand
 * settings, vod_default_sort and vod_merge_duplicates). A saved choice can carry a Shuffle seed
 * ("SHUFFLE:<seed>"), renewed each time Shuffle is picked, so the order stays put while you scroll.
 */
internal object IptvVodOrder {
    /** The sort orders, as (saved value, label) — the TV's VodSort list. */
    val sortChoices: List<Pair<String, String>> = listOf(
        "DEFAULT" to "Provider's Order",
        "NAME_AZ" to "A–Z",
        "NAME_ZA" to "Z–A",
        "NEWEST" to "Newest Release",
        "OLDEST" to "Oldest Release",
        "RECENTLY_ADDED" to "Recently Added",
        "RATING" to "Highest Rated",
        "SHUFFLE" to "Shuffle",
    )

    /** The saved choice as a plain sort name (a Shuffle seed comes off). */
    fun nameOf(sort: String?): String {
        val name = sort?.substringBefore(':')?.trim().orEmpty()
        return sortChoices.firstOrNull { it.first == name }?.first ?: "DEFAULT"
    }

    fun label(sort: String?): String =
        sortChoices.firstOrNull { it.first == nameOf(sort) }?.second ?: sortChoices.first().second

    /** A fresh saved choice for [name]; Shuffle gets a new seed so each pick is a new order. */
    fun encode(name: String): String =
        if (nameOf(name) == "SHUFFLE") "SHUFFLE:${1L + kotlin.random.Random.nextLong(1_999_999_999L)}" else nameOf(name)

    private fun seedOf(sort: String): Long = sort.substringAfter(':', "").toLongOrNull() ?: 1L

    /**
     * The items in the order the page shows them. Merging keeps the first copy of each title and
     * notes on it how many copies there are; titles without a year (or a rating) go last.
     */
    fun arrange(items: List<VodItem>, sort: String, merge: Boolean): List<VodItem> {
        val merged = if (merge) {
            val counts = items.groupingBy { dupKey(it) }.eachCount()
            items.distinctBy { dupKey(it) }.map { it.copy(copies = counts[dupKey(it)] ?: 1) }
        } else {
            items
        }
        return when (nameOf(sort)) {
            "NAME_AZ" -> merged.sortedBy { titleKey(it.name) }
            "NAME_ZA" -> merged.sortedByDescending { titleKey(it.name) }
            "NEWEST" -> merged.sortedWith(
                compareBy<VodItem> { it.year == null }.thenByDescending { it.year ?: 0 }
                    .thenByDescending { it.addedEpochSec },
            )
            "OLDEST" -> merged.sortedWith(
                compareBy<VodItem> { it.year == null }.thenBy { it.year ?: Int.MAX_VALUE }
                    .thenBy { it.addedEpochSec },
            )
            "RECENTLY_ADDED" -> merged.sortedByDescending { it.addedEpochSec }
            "RATING" -> merged.sortedWith(
                compareBy<VodItem> { it.rating == null || it.rating <= 0.0 }
                    .thenByDescending { it.rating ?: 0.0 }
                    .thenBy { titleKey(it.name) },
            )
            "SHUFFLE" -> merged.shuffled(kotlin.random.Random(seedOf(sort)))
            else -> merged
        }
    }

    /** What makes two entries the same title: the TMDB id when there is one, otherwise name and year. */
    internal fun dupKey(item: VodItem): String =
        item.tmdbId.validTmdbId().takeIf { it.isNotBlank() }?.let { "t$it" }
            ?: "n${titleKey(item.name)}|${item.year ?: ""}"

    /** A title as duplicates are matched: letters and digits only, in lower case. */
    internal fun titleKey(name: String): String = name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}

/**
 * The Movies and Series pages, Nuvio-home style as on the TV: one poster row per provider
 * group, in your group order with your names (hidden groups left out), each row opening its
 * full group ("See all") in a grid. The header carries the default sort and Manage VOD groups.
 */
@Composable
internal fun IptvVodHomePane(
    title: String,
    subtitle: String,
    kind: VodKind,
    items: List<VodItem>,
    settings: IptvSettings,
    emptyMessage: String,
    onSettingsChange: (IptvSettings) -> Unit,
    onOpen: (VodItem) -> Unit,
) {
    // Saveable: coming back from a title's details page lands on the same group grid.
    var seeAllUid by rememberSaveable(kind) { mutableStateOf<String?>(null) }
    var showManage by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    val entries = remember(items, settings) {
        IptvVodGroups.entries(items, settings).filter { it.kind == kind }
    }
    val visible = remember(items, settings) { IptvVodGroups.visibleItems(items, settings) }
    val kindItems = remember(visible, kind) { visible.filter { it.kind == kind } }
    // One grouping pass for every section (a big catalogue has hundreds of thousands of titles;
    // filtering the whole list per group made scrolling through the rows crawl).
    val byUid = remember(visible) { visible.groupBy { it.categoryUid() } }
    val seeAll = entries.firstOrNull { it.uid == seeAllUid && it.visible }

    if (showManage) {
        IptvVodGroupsDialog(
            items = items,
            settings = settings,
            onDismiss = { showManage = false },
            onSave = {
                onSettingsChange(it)
                showManage = false
            },
        )
    }

    if (seeAll != null) {
        IptvVodGridPane(
            title = seeAll.name,
            subtitle = "${byUid[seeAll.uid]?.size ?: 0} titles",
            movies = byUid[seeAll.uid].orEmpty(),
            onBack = { seeAllUid = null },
            onPlay = onOpen,
            sort = seeAll.sort ?: settings.vodDefaultSort,
            merge = settings.vodMergeDuplicates,
        )
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(subtitle, fontSize = 11.5.sp, color = IptvDim)
            }
            Text("${kindItems.size}", fontSize = 12.sp, color = IptvDim)
            Spacer(Modifier.width(14.dp))
            Box {
                TextButton(onClick = { sortMenuOpen = true }) {
                    Text(
                        tr("Sort: {0}", IptvVodOrder.label(settings.vodDefaultSort)),
                        fontSize = 12.sp,
                        color = IptvMuted,
                    )
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = IptvMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    IptvVodOrder.sortChoices.forEach { (value, label) ->
                        DropdownMenuItem(
                            text = { Text(label, fontSize = 12.5.sp) },
                            onClick = {
                                sortMenuOpen = false
                                onSettingsChange(settings.copy(vodDefaultSort = IptvVodOrder.encode(value)))
                            },
                        )
                    }
                }
            }
            TextButton(onClick = { showManage = true }) {
                val hiddenGroups = entries.count { !it.visible }
                Text(
                    if (hiddenGroups > 0) tr("Manage groups ({0} hidden)", hiddenGroups) else tr("Manage groups"),
                    fontSize = 12.sp,
                    color = IptvMuted,
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        if (kindItems.isEmpty()) {
            VodEmptyPanel(
                if (entries.isEmpty()) emptyMessage
                else tr("Every group is hidden. Open Manage groups to show one again."),
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                entries.filter { it.visible }.forEach { entry ->
                    item(key = "head-${entry.uid}") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                entry.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("${entry.count}", fontSize = 11.5.sp, color = IptvDim)
                            TextButton(onClick = { seeAllUid = entry.uid }) {
                                Text(tr("See all"), fontSize = 12.sp, color = IptvMuted)
                            }
                        }
                    }
                    item(key = "row-${entry.uid}") {
                        val groupItems = remember(byUid[entry.uid], entry.sort, settings.vodDefaultSort, settings.vodMergeDuplicates) {
                            IptvVodOrder.arrange(
                                byUid[entry.uid].orEmpty(),
                                entry.sort ?: settings.vodDefaultSort,
                                settings.vodMergeDuplicates,
                            )
                        }
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth().height(278.dp),
                        ) {
                            items(groupItems, key = { it.key }) { item ->
                                Box(Modifier.width(148.dp)) {
                                    VodCard(movie = item, onClick = { onOpen(item) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VodEmptyPanel(message: String) {
    Column(
        Modifier.fillMaxWidth().height(260.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(IptvPanel)
            .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.VideoLibrary,
            contentDescription = null,
            tint = IptvDim,
            modifier = Modifier.size(34.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(message, fontSize = 12.5.sp, color = IptvMuted)
    }
}

/** One group's full poster grid ("See all" on a row). */
@Composable
internal fun IptvVodGridPane(
    title: String,
    subtitle: String,
    movies: List<VodItem>,
    onBack: (() -> Unit)? = null,
    onPlay: (VodItem) -> Unit,
    sort: String = "DEFAULT",
    merge: Boolean = false,
) {
    val shown = remember(movies, sort, merge) { IptvVodOrder.arrange(movies, sort, merge) }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                TextButton(onClick = onBack) { Text(tr("Back"), fontSize = 12.sp, color = IptvDim) }
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                Text(subtitle, fontSize = 11.5.sp, color = IptvDim)
            }
            Text("${shown.size}", fontSize = 12.sp, color = IptvDim)
        }
        Spacer(Modifier.height(14.dp))

        if (shown.isEmpty()) {
            VodEmptyPanel(tr("No titles in this group."))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(168.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(shown, key = { it.key }) { movie ->
                    VodCard(movie = movie, onClick = { onPlay(movie) })
                }
            }
        }
    }
}

/** The facts under a poster, Nuvio-home style: year · ★rating · length · first genre. */
internal fun vodMetaLine(item: VodItem): String = listOfNotNull(
    item.year?.toString(),
    item.rating?.takeIf { it > 0 }?.let { "★${formatVodRating(it)}" },
    item.durationSeconds?.takeIf { it > 0 }?.let { formatVodDuration(it.toLong()) },
    item.genre?.split(",")?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() },
).joinToString(" · ")

internal fun formatVodRating(rating: Double): String =
    if (rating == rating.toInt().toDouble()) rating.toInt().toString()
    else String.format(Locale.US, "%.1f", rating)

@Composable
private fun VodCard(movie: VodItem, onClick: () -> Unit) {
    // The matched title's poster (Home's artwork, incl. your custom poster picture) replaces
    // the provider's once looked up; the provider's shows meanwhile. Cached on this computer.
    var meta by remember(movie.key) { mutableStateOf<VodMeta?>(null) }
    LaunchedEffect(movie.key) {
        meta = IptvVodMetadata.metaFor(movie)
    }
    val shown = IptvVodMetadata.enriched(movie, meta)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .background(vodTileColor(movie.name)),
        ) {
            Text(
                vodInitials(movie.name),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                modifier = Modifier.align(Alignment.Center),
            )
            shown.logo?.takeIf { it.isNotBlank() }?.let { url ->
                NuvioAsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            vodQualityOf(movie.name)?.let { quality ->
                Box(
                    Modifier.align(Alignment.TopStart).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        quality,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }
            if (shown.copies > 1) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        "${shown.copies} copies",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            movie.name,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
        val metaLine = vodMetaLine(shown)
        if (metaLine.isNotBlank()) {
            Text(
                metaLine,
                fontSize = 10.5.sp,
                color = IptvDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Copies in the order their posters line up: best quality first, then source and group. */
internal fun sortVodCopies(copies: List<VodItem>): List<VodItem> =
    copies.sortedWith(
        compareByDescending<VodItem> { vodQualityRank(vodQualityOf(it.name)) }
            .thenBy { it.sourceName.lowercase(Locale.ROOT) }
            .thenBy { it.group.lowercase(Locale.ROOT) },
    )

private fun vodQualityRank(quality: String?): Int = when {
    quality == null -> 0
    quality.startsWith("4K") -> 4
    quality.startsWith("Full HD") -> 3
    quality.startsWith("HD") -> 2
    quality.startsWith("SD") -> 1
    else -> 0
}

/** Group/source labels without pictographs (the adult groups carry an emoji that renders badly at small sizes). */
private fun stripSupplementaryEmoji(text: String): String {
    val out = StringBuilder()
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        if (codePoint < 0x1F000) out.appendCodePoint(codePoint)
        index += Character.charCount(codePoint)
    }
    return out.toString().trim()
}

/** One copy as a poster in the Versions rows; clicking it plays that copy. */
@Composable
private fun VodVersionPoster(
    copy: VodItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(vodTileColor(copy.name))
                .border(
                    2.dp,
                    if (selected) IptvAccent else Color.Transparent,
                    RoundedCornerShape(10.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                vodInitials(copy.name),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
            )
            copy.logo?.takeIf { it.isNotBlank() }?.let { url ->
                NuvioAsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            vodQualityOf(copy.name)?.let { quality ->
                Box(
                    Modifier.align(Alignment.TopStart).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        quality,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            listOfNotNull(
                vodQualityOf(copy.name),
                copy.sourceName.takeIf { it.isNotBlank() }?.let(::stripSupplementaryEmoji),
                copy.group.takeIf { it.isNotBlank() }?.let(::stripSupplementaryEmoji),
            ).filter { !it.isNullOrBlank() }.joinToString(" · "),
            fontSize = 10.sp,
            color = IptvDim,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp),
        )
    }
}

/**
 * A movie's own page, as on the TV: artwork and facts up top, Play, and — when the same title
 * came from several playlists or qualities — a poster row of its copies; clicking one plays it.
 */
@Composable
internal fun IptvVodDetailPane(
    item: VodItem,
    copies: List<VodItem>,
    onBack: () -> Unit,
    onPlay: (VodItem) -> Unit,
) {
    var meta by remember(item.key) { mutableStateOf<VodMeta?>(null) }
    LaunchedEffect(item.key) { meta = IptvVodMetadata.metaFor(item) }
    val shown = IptvVodMetadata.enriched(item, meta)
    val orderedCopies = remember(copies) { sortVodCopies(copies) }
    var selectedKey by remember(item.key, orderedCopies) {
        mutableStateOf(orderedCopies.firstOrNull()?.key ?: item.key)
    }
    val selected = orderedCopies.firstOrNull { it.key == selectedKey }
        ?: orderedCopies.firstOrNull() ?: item
    val scroll = rememberScrollState()
    val hasVersions = orderedCopies.size > 1

    // With versions, the header stays put and their grid fills the rest of the window
    // (several poster rows visible at once); without, the whole page scrolls as before.
    Column(
        Modifier.fillMaxSize()
            .then(if (hasVersions) Modifier else Modifier.verticalScroll(scroll))
            .padding(horizontal = 24.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("Back"), fontSize = 12.sp, color = IptvDim) }
            Spacer(Modifier.width(4.dp))
            Text(tr("Movies"), fontSize = 11.5.sp, color = IptvDim)
        }
        Spacer(Modifier.height(10.dp))

        Box(
            Modifier.fillMaxWidth().height(230.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(vodTileColor(shown.name)),
        ) {
            (shown.backdrop ?: shown.logo)?.takeIf { it.isNotBlank() }?.let { url ->
                NuvioAsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                Modifier.fillMaxWidth().height(64.dp).align(Alignment.BottomCenter)
                    .background(Color(0xB3000000)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    shown.name,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.Top) {
            Box(
                Modifier.width(104.dp).aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(vodTileColor(shown.name)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    vodInitials(shown.name),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                )
                shown.logo?.takeIf { it.isNotBlank() }?.let { url ->
                    NuvioAsyncImage(
                        model = url,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(shown.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                val metaLine = vodMetaLine(shown)
                if (metaLine.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(metaLine, fontSize = 12.5.sp, color = IptvMuted)
                }
                val genre = shown.genre?.takeIf { it.isNotBlank() }
                if (genre != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(genre, fontSize = 12.sp, color = IptvDim)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${selected.sourceName} · ${selected.group}",
                    fontSize = 11.5.sp,
                    color = IptvDim,
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { onPlay(selected) }) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(tr("Play"), fontSize = 13.sp)
                }
            }
        }

        if (!shown.plot.isNullOrBlank()) {
            Spacer(Modifier.height(16.dp))
            Text(
                shown.plot,
                fontSize = 13.sp,
                color = IptvMuted,
                lineHeight = 19.sp,
                maxLines = if (hasVersions) 3 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (hasVersions) {
            Spacer(Modifier.height(20.dp))
            Text(
                tr("Versions · {0}", orderedCopies.size),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            // Copies as posters in an adaptive grid filling the rest of the window, best
            // quality first; clicking one plays it (no trip back up to the Play button).
            // Lazy, so a title with hundreds of copies doesn't compose them all up front.
            LazyVerticalGrid(
                columns = GridCells.Adaptive(124.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                items(orderedCopies, key = { it.key }) { copy ->
                    VodVersionPoster(
                        copy = copy,
                        selected = copy.key == selected.key,
                        onClick = {
                            selectedKey = copy.key
                            onPlay(copy)
                        },
                    )
                }
            }
        } else {
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = IptvMuted,
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
    )
}

internal fun formatVodDuration(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun vodInitials(name: String): String {
    val words = name.split(' ', '-', ':', '|', '/').filter { it.isNotBlank() }
    return if (words.size >= 2) {
        "${words[0].first()}${words[1].first()}".uppercase(Locale.US)
    } else {
        name.trim().take(2).uppercase(Locale.US)
    }
}

private fun vodTileColor(name: String): Color {
    val palette = listOf(
        Color(0xFF4A1F2A), Color(0xFF1F2A4A), Color(0xFF1F4A3D), Color(0xFF3D1F4A),
        Color(0xFF4A3A1F), Color(0xFF1F3D4A), Color(0xFF2F4A1F), Color(0xFF4A281F),
    )
    return palette[(name.hashCode() and 0x7fffffff) % palette.size]
}
