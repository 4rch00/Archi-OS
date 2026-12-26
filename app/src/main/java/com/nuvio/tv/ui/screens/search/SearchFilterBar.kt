package com.nuvio.tv.ui.screens.search

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.Year

private const val OLDEST_YEAR = 1900

@Composable
internal fun searchAreaTitle(area: SearchArea): String = stringResource(
    when (area) {
        SearchArea.All -> R.string.search_area_all
        SearchArea.Movies -> R.string.search_area_movies
        SearchArea.Series -> R.string.search_area_series
        SearchArea.Channels -> R.string.search_area_channels
    }
)

/** One quiet line under the field: where to look, and from which year. */
@Composable
internal fun SearchFilterBar(
    filter: SearchFilter,
    onFilterChange: (SearchFilter) -> Unit,
    entryFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester,
    onMoveDown: () -> Boolean,
    modifier: Modifier = Modifier
) {
    var choosesYear by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTheme.spacing.xxxl)
            .focusGroup()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                native.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN &&
                    native.action == android.view.KeyEvent.ACTION_DOWN && onMoveDown()
            },
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        SearchArea.entries.forEach { area ->
            FilterWord(
                text = searchAreaTitle(area),
                chosen = filter.area == area,
                onClick = { onFilterChange(filter.copy(area = area)) },
                modifier = Modifier
                    .then(if (filter.area == area) Modifier.focusRequester(entryFocusRequester) else Modifier)
                    .focusProperties { up = upFocusRequester }
            )
        }
        FilterWord(
            text = filter.years?.let { if (it.first == it.last) "${it.first}" else "${it.first} – ${it.last}" }
                ?: stringResource(R.string.search_year),
            chosen = filter.years != null,
            onClick = { choosesYear = true },
            modifier = Modifier.focusProperties { up = upFocusRequester }
        )
    }
    if (choosesYear) {
        YearDialog(
            years = filter.years,
            onChoose = {
                onFilterChange(filter.copy(years = it))
                choosesYear = false
            },
            onDismiss = { choosesYear = false }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun FilterWord(text: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = if (chosen) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.BackgroundCard,
            contentColor = if (chosen) NuvioTheme.colors.Background else NuvioTheme.colors.TextSecondary,
            focusedContainerColor = if (chosen) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.FocusBackground,
            focusedContentColor = if (chosen) NuvioTheme.colors.Background else NuvioTheme.colors.TextPrimary
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.06f),
        shape = ButtonDefaults.shape(RoundedCornerShape(50))
    ) {
        Text(text = text, maxLines = 1)
    }
}

/** Years without a keyboard: one year, or from and to, in steps of one and ten. */
@Composable
private fun YearDialog(years: IntRange?, onChoose: (IntRange?) -> Unit, onDismiss: () -> Unit) {
    val thisYear = remember { Year.now().value }
    var range by remember { mutableStateOf(years != null && years.first != years.last) }
    var from by remember { mutableIntStateOf(years?.first?.coerceIn(OLDEST_YEAR, thisYear) ?: thisYear) }
    var to by remember { mutableIntStateOf(years?.last?.coerceIn(OLDEST_YEAR, thisYear) ?: thisYear) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.search_year)) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(
                text = stringResource(R.string.search_year_exact),
                chosen = !range,
                onClick = { range = false },
                modifier = if (range) Modifier else Modifier.focusRequester(firstFocus)
            )
            FilterWord(
                text = stringResource(R.string.search_year_range),
                chosen = range,
                onClick = {
                    if (!range && from == to) from = (to - 9).coerceAtLeast(OLDEST_YEAR)
                    range = true
                },
                modifier = if (range) Modifier.focusRequester(firstFocus) else Modifier
            )
        }
        YearSteps(from, thisYear, if (range) stringResource(R.string.search_year_from) else null) {
            from = it
            if (!range || to < it) to = it
        }
        if (range) {
            YearSteps(to, thisYear, stringResource(R.string.search_year_to)) {
                to = it
                if (from > it) from = it
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(
                text = stringResource(R.string.search_year_show),
                chosen = true,
                onClick = { onChoose(if (range) from..to else from..from) }
            )
            FilterWord(
                text = stringResource(R.string.search_year_any),
                chosen = false,
                onClick = { onChoose(null) }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun YearSteps(year: Int, thisYear: Int, label: String?, onChange: (Int) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        if (label != null) {
            Text(
                text = label,
                color = NuvioTheme.colors.TextSecondary,
                modifier = Modifier.widthIn(min = 40.dp)
            )
        }
        listOf(-10, -1).forEach { step ->
            FilterWord("−${-step}", chosen = false, onClick = { onChange((year + step).coerceAtLeast(OLDEST_YEAR)) })
        }
        Text(
            text = "$year",
            style = MaterialTheme.typography.headlineSmall,
            color = NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 72.dp)
        )
        listOf(1, 10).forEach { step ->
            FilterWord("+$step", chosen = false, onClick = { onChange((year + step).coerceAtMost(thisYear)) })
        }
    }
}
