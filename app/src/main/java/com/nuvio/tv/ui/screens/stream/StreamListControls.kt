package com.nuvio.tv.ui.screens.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.R
import com.nuvio.tv.core.player.StreamHdrKind
import com.nuvio.tv.core.player.StreamListFilters
import com.nuvio.tv.core.player.StreamResolutionBucket
import com.nuvio.tv.core.player.StreamSizeLimit
import com.nuvio.tv.core.player.StreamSourceKind
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.DebridStreamEncode
import com.nuvio.tv.livetv.sports.SportsDialog
import com.nuvio.tv.livetv.sports.SportsLook
import com.nuvio.tv.livetv.sports.SportsMenuRow
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch

/**
 * Sort and Filters icon buttons, in line with the resume pill at the top right of the sources card.
 * Both open their sheets from here.
 */
@Composable
internal fun StreamListIconRow(
    listSort: StreamListSort,
    instantOnly: Boolean,
    listFilters: StreamListFilters,
    rememberChoices: Boolean,
    onSortSelected: (StreamListSort) -> Unit,
    onInstantOnlyChanged: (Boolean) -> Unit,
    onFiltersChanged: (StreamListFilters) -> Unit,
    onRememberChanged: (Boolean) -> Unit,
    onClearFilters: () -> Unit,
    showLoadingLabel: Boolean = false,
    modifier: Modifier = Modifier
) {
    var sheet by remember { mutableStateOf<ListSheet?>(null) }
    var ordering by remember { mutableStateOf(false) }
    // The badge counts Instant only and each filter group in use.
    val activeFilters = (if (instantOnly) 1 else 0) + listFilters.activeCount

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showLoadingLabel) {
            LiveText(
                stringResource(R.string.source_picker_loading),
                color = SportsLook.Dim,
                size = 13.sp,
                maxLines = 1
            )
        }
        IconControl(
            icon = Icons.Filled.SwapVert,
            description = stringResource(sortLabelRes(listSort)),
            onClick = { sheet = ListSheet.SORT }
        )
        IconControl(
            icon = Icons.Filled.FilterList,
            description = stringResource(R.string.stream_list_filters),
            badge = activeFilters.takeIf { it > 0 }?.toString(),
            onClick = { sheet = ListSheet.FILTERS }
        )
        IconControl(
            icon = Icons.Filled.FormatListNumbered,
            description = stringResource(R.string.source_order_title),
            onClick = { ordering = true }
        )
    }
    if (ordering) com.nuvio.tv.ui.screens.addon.SourceOrderDialog(onDismiss = { ordering = false })

    when (sheet) {
        ListSheet.SORT -> SortSheet(
            current = listSort,
            rememberOn = rememberChoices,
            onSelect = {
                onSortSelected(it)
                sheet = null
            },
            onRememberChanged = onRememberChanged,
            onDismiss = { sheet = null }
        )
        ListSheet.FILTERS -> FiltersSheet(
            instantOnly = instantOnly,
            listFilters = listFilters,
            onInstantOnlyChanged = onInstantOnlyChanged,
            onDebridFirstChanged = { onFiltersChanged(listFilters.copy(debridFirst = it)) },
            onOpenGroup = { sheet = it },
            onClear = {
                onClearFilters()
                sheet = null
            },
            onDismiss = { sheet = null }
        )
        ListSheet.PICK_SOURCE -> SourcePickSheet(
            current = listFilters.source,
            onSelect = {
                onFiltersChanged(listFilters.copy(source = it))
                sheet = ListSheet.FILTERS
            },
            onDismiss = { sheet = ListSheet.FILTERS }
        )
        ListSheet.PICK_RESOLUTION -> MultiPickSheet(
            title = stringResource(R.string.stream_list_filter_resolution),
            options = StreamResolutionBucket.entries.map { it to stringResource(resolutionLabelRes(it)) },
            selected = listFilters.resolutions,
            onToggle = { onFiltersChanged(listFilters.copy(resolutions = listFilters.resolutions.toggled(it))) },
            onAny = { onFiltersChanged(listFilters.copy(resolutions = emptySet())) },
            onDismiss = { sheet = ListSheet.FILTERS }
        )
        ListSheet.PICK_HDR -> MultiPickSheet(
            title = stringResource(R.string.stream_list_filter_hdr),
            options = StreamHdrKind.entries.map { it to stringResource(hdrLabelRes(it)) },
            selected = listFilters.hdr,
            onToggle = { onFiltersChanged(listFilters.copy(hdr = listFilters.hdr.toggled(it))) },
            onAny = { onFiltersChanged(listFilters.copy(hdr = emptySet())) },
            onDismiss = { sheet = ListSheet.FILTERS }
        )
        ListSheet.PICK_SIZE -> SizePickSheet(
            current = listFilters.sizeLimit,
            onSelect = {
                onFiltersChanged(listFilters.copy(sizeLimit = it))
                sheet = ListSheet.FILTERS
            },
            onDismiss = { sheet = ListSheet.FILTERS }
        )
        ListSheet.PICK_CODEC -> MultiPickSheet(
            title = stringResource(R.string.stream_list_filter_codec),
            options = CodecOptions.map { it to it.label },
            selected = listFilters.codecs,
            onToggle = { onFiltersChanged(listFilters.copy(codecs = listFilters.codecs.toggled(it))) },
            onAny = { onFiltersChanged(listFilters.copy(codecs = emptySet())) },
            onDismiss = { sheet = ListSheet.FILTERS }
        )
        null -> Unit
    }
}

/**
 * Play best under the addon filter chips, then the active filter chips and the count line above the streams.
 * Sort and Filters live in [StreamListIconRow].
 */
@Composable
internal fun StreamListControls(
    listSort: StreamListSort,
    instantOnly: Boolean,
    listFilters: StreamListFilters,
    shownCount: Int,
    totalCount: Int,
    canPlayBest: Boolean,
    onPlayBest: () -> Unit,
    bestDetail: String? = null,
    playBestEnabled: Boolean = true,
    onInstantOnlyChanged: (Boolean) -> Unit,
    onFiltersChanged: (StreamListFilters) -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    // First Play best on this TV: offer one connection speed test (Settings can rerun it).
    val context = androidx.compose.ui.platform.LocalContext.current
    val speedTestScope = androidx.compose.runtime.rememberCoroutineScope()
    var speedTest by remember { mutableStateOf<SpeedTestStep?>(null) }
    // Set before the coroutine starts, so a quick second tap on Test now cannot start a second test.
    val speedTestBusy = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        // Play best switched off in Settings: no button, the list stays sorted as before.
        if (playBestEnabled) {
            PlayBestButton(
                enabled = canPlayBest,
                detail = bestDetail,
                onClick = {
                    if (com.nuvio.tv.core.player.StreamThroughputStore.shouldAskSpeedTest()) {
                        speedTest = SpeedTestStep.Ask
                    } else {
                        onPlayBest()
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
        }
        val step = speedTest
        if (step != null) {
            SpeedTestPrompt(
                running = step == SpeedTestStep.Running,
                resultMbps = (step as? SpeedTestStep.Done)?.mbps,
                onRun = {
                    if (speedTestBusy.compareAndSet(false, true)) {
                        speedTest = SpeedTestStep.Running
                        speedTestScope.launch {
                            // A failed test (no network, speed server unreachable) must not crash the app.
                            val mbps = try {
                                com.nuvio.tv.core.network.LineSpeedTest.measureDownloadMbps(context)
                            } catch (_: Exception) {
                                0.0
                            }
                            // Saved as the baseline; a failed test still stops the question from coming back.
                            if (mbps > 0.0) {
                                com.nuvio.tv.core.player.StreamThroughputStore.saveBaseline(mbps)
                            } else {
                                com.nuvio.tv.core.player.StreamThroughputStore.dismissSpeedTestPrompt()
                            }
                            speedTest = SpeedTestStep.Done(mbps)
                            speedTestBusy.set(false)
                        }
                    }
                },
                onNotNow = {
                    if (step == SpeedTestStep.Ask) {
                        // First-run question: never ask again, and play as usual.
                        com.nuvio.tv.core.player.StreamThroughputStore.dismissSpeedTestPrompt()
                        speedTest = null
                        onPlayBest()
                    } else {
                        // Result card closed (Back): just close it.
                        speedTest = null
                    }
                },
                onContinue = {
                    speedTest = null
                    onPlayBest()
                }
            )
        }
        if (instantOnly || listFilters.isActive) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (instantOnly) {
                    FilterChip(
                        label = stringResource(R.string.stream_list_instant_only),
                        onClick = { onInstantOnlyChanged(false) }
                    )
                }
                if (listFilters.isActive) {
                    FilterChip(
                        label = filterSummary(listFilters),
                        onClick = { onFiltersChanged(StreamListFilters()) }
                    )
                }
                Spacer(Modifier.weight(1f))
                LiveText(
                    stringResource(R.string.stream_list_clear_all),
                    color = SportsLook.Dim,
                    size = 13.sp,
                    modifier = Modifier.clickable(onClick = onClearFilters)
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        LiveText(
            stringResource(
                R.string.stream_list_count,
                shownCount,
                totalCount,
                stringResource(orderLabelRes(listSort))
            ),
            color = SportsLook.Dim,
            size = 12.sp,
            weight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

private enum class ListSheet { SORT, FILTERS, PICK_SOURCE, PICK_RESOLUTION, PICK_HDR, PICK_CODEC, PICK_SIZE }

/** The speed test card's steps: the first-run question, the running test, then the result (0 Mbps = failed). */
private sealed interface SpeedTestStep {
    data object Ask : SpeedTestStep
    data object Running : SpeedTestStep
    data class Done(val mbps: Double) : SpeedTestStep
}

@Composable
private fun IconControl(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    badge: String? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = Modifier
            .size(40.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (focused) NuvioTheme.colors.FocusBackground.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.12f))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else Color.White.copy(alpha = 0.25f),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
        if (badge != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(NuvioTheme.colors.Secondary),
                contentAlignment = Alignment.Center
            ) {
                LiveText(badge, color = Color.White, size = 9.sp, weight = FontWeight.Bold)
            }
        }
    }
}

/**
 * One line for the Play best button after the title: the top pick's resolution, codec, HDR, Instant and size,
 * like "1080p · AVC · HDR10 · Instant · 11.7 GB". Null when the link has none of these.
 */
fun bestMatchDetail(stream: com.nuvio.tv.domain.model.Stream): String? {
    val facts = com.nuvio.tv.core.debrid.DirectDebridStreamFilter.factsFor(
        stream,
        com.nuvio.tv.core.player.QualityRules.DEFAULT
    )
    val parts = mutableListOf<String>()
    if (facts.resolution != com.nuvio.tv.domain.model.DebridStreamResolution.UNKNOWN) parts += facts.resolution.label
    if (facts.encode != com.nuvio.tv.domain.model.DebridStreamEncode.UNKNOWN) parts += facts.encode.label
    val hdrTags = setOf(
        com.nuvio.tv.domain.model.DebridStreamVisualTag.HDR_DV,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.DV_ONLY,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.HDR_ONLY,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.HDR10_PLUS,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.HDR10,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.DV,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.HDR,
        com.nuvio.tv.domain.model.DebridStreamVisualTag.HLG
    )
    com.nuvio.tv.domain.model.DebridStreamVisualTag.defaultOrder
        .firstOrNull { it in facts.visualTags && it in hdrTags }
        ?.let { parts += it.label }
    if (com.nuvio.tv.core.debrid.DirectDebridStreamFilter.isInstantCandidate(stream)) parts += "Instant"
    // Same unit as the card size badge (StreamBadgeChips): binary GB, so both lines show the same number.
    facts.size?.let { parts += String.format(java.util.Locale.US, "%.1f GB", it / (1024.0 * 1024.0 * 1024.0)) }
    return parts.joinToString(" · ").ifBlank { null }
}

@Composable
private fun PlayBestButton(enabled: Boolean, detail: String?, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .height(36.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(18.dp))
            .background(if (focused) NuvioTheme.colors.FocusBackground.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.08f))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color.White else Color.White.copy(alpha = 0.25f),
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        LiveText(
            stringResource(R.string.stream_list_play_best),
            color = Color.White,
            size = 13.sp,
            weight = FontWeight.SemiBold,
            maxLines = 1
        )
        if (detail != null) {
            LiveText(
                "  |  ",
                color = Color.White.copy(alpha = 0.45f),
                size = 13.sp,
                maxLines = 1
            )
            LiveText(
                detail,
                color = Color.White.copy(alpha = 0.8f),
                size = 12.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FilterChip(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (focused) NuvioTheme.colors.FocusBackground.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(18.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiveText(label, color = Color.White, size = 13.sp, weight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        LiveText("✕", color = Color.White.copy(alpha = 0.7f), size = 12.sp, maxLines = 1)
    }
}

@Composable
private fun SortSheet(
    current: StreamListSort,
    rememberOn: Boolean,
    onSelect: (StreamListSort) -> Unit,
    onRememberChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    SportsDialog(onDismiss = onDismiss, width = 560.dp) {
        LiveText(stringResource(R.string.stream_list_sort_title), size = 18.sp, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        sortOptions().forEach { (sort, label, desc) ->
            SportsMenuRow(
                label = (if (sort == current) "● " else "○ ") + stringResource(label),
                detail = stringResource(desc),
                onClick = { onSelect(sort) }
            )
        }
        Spacer(Modifier.height(8.dp))
        SportsMenuRow(
            label = stringResource(R.string.stream_list_remember) + "  ·  " +
                stringResource(if (rememberOn) R.string.stream_list_on else R.string.stream_list_off),
            detail = stringResource(R.string.stream_list_remember_desc),
            onClick = { onRememberChanged(!rememberOn) }
        )
    }
}

/** The Filters sheet: Instant only, debrid first, and one row per group that opens its own picker. */
@Composable
private fun FiltersSheet(
    instantOnly: Boolean,
    listFilters: StreamListFilters,
    onInstantOnlyChanged: (Boolean) -> Unit,
    onDebridFirstChanged: (Boolean) -> Unit,
    onOpenGroup: (ListSheet) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val anyLabel = stringResource(R.string.stream_list_filter_any)
    SportsDialog(onDismiss = onDismiss, width = 560.dp) {
        LiveText(stringResource(R.string.stream_list_filters), size = 18.sp, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        SportsMenuRow(
            label = stringResource(R.string.stream_list_filter_source) + ":  " +
                stringResource(sourceLabelRes(listFilters.source)),
            onClick = { onOpenGroup(ListSheet.PICK_SOURCE) }
        )
        SportsMenuRow(
            label = stringResource(R.string.stream_list_filter_resolution) + ":  " +
                groupSummary(listFilters.resolutions.map { stringResource(resolutionLabelRes(it)) }, anyLabel),
            onClick = { onOpenGroup(ListSheet.PICK_RESOLUTION) }
        )
        SportsMenuRow(
            label = stringResource(R.string.stream_list_filter_hdr) + ":  " +
                groupSummary(listFilters.hdr.map { stringResource(hdrLabelRes(it)) }, anyLabel),
            onClick = { onOpenGroup(ListSheet.PICK_HDR) }
        )
        SportsMenuRow(
            label = stringResource(R.string.stream_list_filter_codec) + ":  " +
                groupSummary(listFilters.codecs.map { it.label }, anyLabel),
            onClick = { onOpenGroup(ListSheet.PICK_CODEC) }
        )
        SportsMenuRow(
            label = stringResource(R.string.stream_list_filter_size) + ":  " +
                listFilters.sizeLimit?.let { stringResource(sizeLimitLabelRes(it)) }.orEmpty().ifEmpty { anyLabel },
            onClick = { onOpenGroup(ListSheet.PICK_SIZE) }
        )
        SportsMenuRow(
            label = (if (listFilters.debridFirst) "● " else "○ ") + stringResource(R.string.stream_list_filter_debrid_first),
            detail = stringResource(R.string.stream_list_filter_debrid_first_desc),
            onClick = { onDebridFirstChanged(!listFilters.debridFirst) }
        )
        SportsMenuRow(
            label = (if (instantOnly) "● " else "○ ") + stringResource(R.string.stream_list_instant_only),
            detail = stringResource(R.string.stream_list_instant_only_desc),
            onClick = { onInstantOnlyChanged(!instantOnly) }
        )
        SportsMenuRow(label = stringResource(R.string.stream_list_clear_all), onClick = onClear)
    }
}

/** Single choice: where the links come from. */
@Composable
private fun SourcePickSheet(
    current: StreamSourceKind,
    onSelect: (StreamSourceKind) -> Unit,
    onDismiss: () -> Unit
) {
    SportsDialog(onDismiss = onDismiss, width = 560.dp) {
        LiveText(stringResource(R.string.stream_list_filter_source), size = 18.sp, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        sourceOptions().forEach { (kind, label, desc) ->
            SportsMenuRow(
                label = (if (kind == current) "● " else "○ ") + stringResource(label),
                detail = stringResource(desc),
                onClick = { onSelect(kind) }
            )
        }
    }
}

/** Single choice: the largest file to list. "Any" lifts the cap. */
@Composable
private fun SizePickSheet(
    current: StreamSizeLimit?,
    onSelect: (StreamSizeLimit?) -> Unit,
    onDismiss: () -> Unit
) {
    SportsDialog(onDismiss = onDismiss, width = 560.dp) {
        LiveText(stringResource(R.string.stream_list_filter_size), size = 18.sp, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        SportsMenuRow(
            label = (if (current == null) "● " else "○ ") + stringResource(R.string.stream_list_filter_any),
            detail = stringResource(R.string.stream_list_filter_size_any_desc),
            onClick = { onSelect(null) }
        )
        StreamSizeLimit.entries.forEach { limit ->
            SportsMenuRow(
                label = (if (limit == current) "● " else "○ ") + stringResource(sizeLimitLabelRes(limit)),
                onClick = { onSelect(limit) }
            )
        }
    }
}

/** Several choices: tap to pick or unpick each one; "Any" clears the group. */
@Composable
private fun <T> MultiPickSheet(
    title: String,
    options: List<Pair<T, String>>,
    selected: Set<T>,
    onToggle: (T) -> Unit,
    onAny: () -> Unit,
    onDismiss: () -> Unit
) {
    SportsDialog(onDismiss = onDismiss, width = 520.dp) {
        LiveText(title, size = 18.sp, weight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        SportsMenuRow(
            label = (if (selected.isEmpty()) "● " else "○ ") + stringResource(R.string.stream_list_filter_any),
            onClick = onAny
        )
        options.forEach { (value, label) ->
            SportsMenuRow(
                label = (if (value in selected) "● " else "○ ") + label,
                onClick = { onToggle(value) }
            )
        }
    }
}

/** The codecs offered in the Filters sheet. */
private val CodecOptions = listOf(DebridStreamEncode.AVC, DebridStreamEncode.HEVC, DebridStreamEncode.AV1)

private fun <T> Set<T>.toggled(item: T): Set<T> = if (item in this) this - item else this + item

/** "Any" when nothing is picked, otherwise the picked labels. */
private fun groupSummary(labels: List<String>, anyLabel: String): String =
    if (labels.isEmpty()) anyLabel else labels.joinToString(", ")

/** One line for the active-filter chip, like "Debrid only · 1080p · HDR10 and HDR10+ · HEVC". */
@Composable
private fun filterSummary(filters: StreamListFilters): String {
    val parts = mutableListOf<String>()
    if (filters.source != StreamSourceKind.ANY) parts += stringResource(sourceLabelRes(filters.source))
    filters.resolutions.forEach { parts += stringResource(resolutionLabelRes(it)) }
    filters.hdr.forEach { parts += stringResource(hdrLabelRes(it)) }
    filters.codecs.forEach { parts += it.label }
    filters.sizeLimit?.let { parts += stringResource(sizeLimitLabelRes(it)) }
    if (filters.debridFirst) parts += stringResource(R.string.stream_list_filter_debrid_first)
    return parts.joinToString(" · ")
}

private fun sortOptions(): List<Triple<StreamListSort, Int, Int>> = listOf(
    Triple(StreamListSort.BEST_QUALITY_FIRST, R.string.stream_list_sort_best, R.string.stream_list_sort_best_desc),
    Triple(StreamListSort.HIGHEST_QUALITY, R.string.stream_list_sort_quality, R.string.stream_list_sort_quality_desc),
    Triple(StreamListSort.SMALLEST_FILE, R.string.stream_list_sort_smallest, R.string.stream_list_sort_smallest_desc),
    Triple(StreamListSort.LARGEST_FILE, R.string.stream_list_sort_largest, R.string.stream_list_sort_largest_desc),
    Triple(StreamListSort.SOURCE_ORDER, R.string.stream_list_sort_addon, R.string.stream_list_sort_addon_desc)
)

private fun sourceOptions(): List<Triple<StreamSourceKind, Int, Int>> = listOf(
    Triple(StreamSourceKind.ANY, R.string.stream_list_filter_source_any, R.string.stream_list_filter_source_any_desc),
    Triple(StreamSourceKind.DEBRID, R.string.stream_list_filter_source_debrid, R.string.stream_list_filter_source_debrid_desc),
    Triple(StreamSourceKind.HTTP, R.string.stream_list_filter_source_http, R.string.stream_list_filter_source_http_desc)
)

private fun sourceLabelRes(kind: StreamSourceKind): Int = when (kind) {
    StreamSourceKind.ANY -> R.string.stream_list_filter_source_any
    StreamSourceKind.DEBRID -> R.string.stream_list_filter_source_debrid
    StreamSourceKind.HTTP -> R.string.stream_list_filter_source_http
}

private fun resolutionLabelRes(bucket: StreamResolutionBucket): Int = when (bucket) {
    StreamResolutionBucket.UHD_4K -> R.string.stream_list_filter_res_4k
    StreamResolutionBucket.QHD_1440 -> R.string.stream_list_filter_res_1440
    StreamResolutionBucket.FHD_1080 -> R.string.stream_list_filter_res_1080
    StreamResolutionBucket.HD_720 -> R.string.stream_list_filter_res_720
    StreamResolutionBucket.SD -> R.string.stream_list_filter_res_sd
}

private fun sizeLimitLabelRes(limit: StreamSizeLimit): Int = when (limit) {
    StreamSizeLimit.GB_5 -> R.string.stream_list_filter_size_5
    StreamSizeLimit.GB_10 -> R.string.stream_list_filter_size_10
    StreamSizeLimit.GB_20 -> R.string.stream_list_filter_size_20
    StreamSizeLimit.GB_40 -> R.string.stream_list_filter_size_40
}

private fun hdrLabelRes(kind: StreamHdrKind): Int = when (kind) {
    StreamHdrKind.DOLBY_VISION -> R.string.stream_list_filter_hdr_dv
    StreamHdrKind.HDR10 -> R.string.stream_list_filter_hdr_hdr10
    StreamHdrKind.HLG -> R.string.stream_list_filter_hdr_hlg
    StreamHdrKind.SDR -> R.string.stream_list_filter_hdr_sdr
}

private fun sortLabelRes(sort: StreamListSort): Int = when (sort) {
    StreamListSort.BEST_QUALITY_FIRST -> R.string.stream_list_sort_best
    StreamListSort.HIGHEST_QUALITY -> R.string.stream_list_sort_quality
    StreamListSort.SMALLEST_FILE -> R.string.stream_list_sort_smallest
    StreamListSort.LARGEST_FILE -> R.string.stream_list_sort_largest
    StreamListSort.SOURCE_ORDER -> R.string.stream_list_sort_addon
}

private fun orderLabelRes(sort: StreamListSort): Int = when (sort) {
    StreamListSort.BEST_QUALITY_FIRST -> R.string.stream_list_order_best
    StreamListSort.HIGHEST_QUALITY -> R.string.stream_list_order_quality
    StreamListSort.SMALLEST_FILE -> R.string.stream_list_order_smallest
    StreamListSort.LARGEST_FILE -> R.string.stream_list_order_largest
    StreamListSort.SOURCE_ORDER -> R.string.stream_list_order_addon
}
