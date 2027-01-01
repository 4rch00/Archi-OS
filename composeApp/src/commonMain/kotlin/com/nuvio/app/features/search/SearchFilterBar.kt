package com.nuvio.app.features.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_done
import nuvio.composeapp.generated.resources.search_area_all
import nuvio.composeapp.generated.resources.search_area_channels
import nuvio.composeapp.generated.resources.search_area_movies
import nuvio.composeapp.generated.resources.search_area_series
import nuvio.composeapp.generated.resources.search_year
import nuvio.composeapp.generated.resources.search_year_any
import nuvio.composeapp.generated.resources.search_year_from
import nuvio.composeapp.generated.resources.search_year_to
import org.jetbrains.compose.resources.stringResource

private const val OLDEST_YEAR = 1900
private val WheelRow = 40.dp

/** One quiet line under the field: where to look, from which years, which genre and which add-on. */
@Composable
internal fun SearchFilterBar(
    filter: SearchFilter,
    wish: SearchWish,
    sources: List<String>,
    onFilterChange: (SearchFilter) -> Unit,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var choosesYear by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchArea.entries.forEach { area ->
            FilterWord(
                text = stringResource(
                    when (area) {
                        SearchArea.All -> Res.string.search_area_all
                        SearchArea.Movies -> Res.string.search_area_movies
                        SearchArea.Series -> Res.string.search_area_series
                        SearchArea.Channels -> Res.string.search_area_channels
                    },
                ),
                chosen = filter.area == area,
                onClick = { onFilterChange(filter.copy(area = area)) },
            )
        }
        // Channels have neither a year nor a genre.
        if (filter.area != SearchArea.Channels) {
            FilterWord(
                text = wish.years?.let(::yearsLabel) ?: stringResource(Res.string.search_year),
                chosen = wish.years != null,
                onClick = { choosesYear = true },
            )
            NuvioDropdownChip(
                title = tr("Genre"),
                label = wish.genre?.title ?: tr("Genre"),
                selectedKey = wish.genre?.name.orEmpty(),
                options = listOf(NuvioDropdownOption(key = "", label = tr("All genres"))) +
                    SearchGenre.entries.map { NuvioDropdownOption(key = it.name, label = it.title) }.sortedBy { it.label },
                onSelected = { option ->
                    onTextChange(searchText(SearchGenre.entries.firstOrNull { it.name == option.key }?.title.orEmpty(), wish.years))
                },
            )
            if (sources.size > 1) {
                NuvioDropdownChip(
                    title = tr("Search in"),
                    label = filter.source ?: tr("All catalogs"),
                    selectedKey = filter.source.orEmpty(),
                    options = listOf(NuvioDropdownOption(key = "", label = tr("All catalogs"))) +
                        sources.map { NuvioDropdownOption(key = it, label = it) },
                    onSelected = { onFilterChange(filter.copy(source = it.key.ifEmpty { null })) },
                )
            }
        }
    }
    if (choosesYear) {
        YearDialog(
            years = wish.years,
            onChoose = { onTextChange(searchText(wish.words, it)) },
            onDismiss = { choosesYear = false },
        )
    }
}

@Composable
internal fun FilterWord(text: String, chosen: Boolean, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Surface(
        color = if (chosen) tokens.colors.textPrimary else tokens.colors.surface,
        contentColor = if (chosen) MaterialTheme.colorScheme.background else tokens.colors.textMuted,
        shape = RoundedCornerShape(50),
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Two wheels, from and to; both on the same year means just that year. */
@Composable
private fun YearDialog(years: IntRange?, onChoose: (IntRange?) -> Unit, onDismiss: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val thisYear = remember { CurrentDateProvider.todayIsoDate().take(4).toInt() }
    val all = OLDEST_YEAR..thisYear + 1
    var from by remember { mutableIntStateOf((years?.first ?: 1990).coerceIn(all)) }
    var to by remember { mutableIntStateOf((years?.last ?: 1999).coerceIn(all)) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = tokens.colors.surfacePopover,
            modifier = Modifier.widthIn(max = 380.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (thisYear / 10 * 10 downTo 1950 step 10).forEach { start ->
                        FilterWord(tr("{0}s", start), chosen = from == start && to == minOf(start + 9, all.last)) {
                            from = start
                            to = minOf(start + 9, all.last)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    YearWheel(stringResource(Res.string.search_year_from), from, all, Modifier.weight(1f)) {
                        from = it
                        if (to < it) to = it
                    }
                    YearWheel(stringResource(Res.string.search_year_to), to, all, Modifier.weight(1f)) {
                        to = it
                        if (from > it) from = it
                    }
                }
                Row {
                    TextButton(onClick = {
                        onChoose(null)
                        onDismiss()
                    }) {
                        Text(stringResource(Res.string.search_year_any), color = tokens.colors.textMuted)
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        onChoose(from..to)
                        onDismiss()
                    }) {
                        Text(stringResource(Res.string.action_done), color = tokens.colors.textPrimary)
                    }
                }
            }
        }
    }
}

/** Turned with a finger or the mouse wheel; the year in the middle counts. */
@Composable
private fun YearWheel(label: String, year: Int, all: IntRange, modifier: Modifier, onYear: (Int) -> Unit) {
    val tokens = MaterialTheme.nuvio
    val state = rememberLazyListState(year - all.first)
    val scope = rememberCoroutineScope()
    val report by rememberUpdatedState(onYear)
    val half = with(LocalDensity.current) { WheelRow.roundToPx() / 2 }
    val middle by remember {
        derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > half) 1 else 0 }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { turning ->
            if (turning) return@collect
            // The mouse wheel stops anywhere.
            if (state.firstVisibleItemScrollOffset != 0) state.animateScrollToItem(middle)
            report(all.first + middle)
        }
    }
    LaunchedEffect(year) {
        if (!state.isScrollInProgress && middle != year - all.first) state.animateScrollToItem(year - all.first)
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted)
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxWidth().height(WheelRow)
                    .background(tokens.colors.textPrimary.copy(alpha = 0.1f), RoundedCornerShape(12.dp)),
            )
            LazyColumn(
                state = state,
                flingBehavior = rememberSnapFlingBehavior(state),
                contentPadding = PaddingValues(vertical = WheelRow * 2),
                modifier = Modifier.fillMaxWidth().height(WheelRow * 5),
            ) {
                items(all.last - all.first + 1) { index ->
                    val chosen = index == middle
                    Box(
                        Modifier.fillMaxWidth().height(WheelRow).clip(RoundedCornerShape(12.dp))
                            .clickable { scope.launch { state.animateScrollToItem(index) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${all.first + index}",
                            style = if (chosen) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                            color = if (chosen) tokens.colors.textPrimary else tokens.colors.textMuted,
                        )
                    }
                }
            }
        }
    }
}
