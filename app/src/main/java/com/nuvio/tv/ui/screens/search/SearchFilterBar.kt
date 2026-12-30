package com.nuvio.tv.ui.screens.search

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Icon
import com.nuvio.tv.core.i18n.tr
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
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

/** One quiet line under the field: where to look, from which years, which genre and which catalog. */
@Composable
internal fun SearchFilterBar(
    area: SearchArea,
    onAreaChange: (SearchArea) -> Unit,
    wish: SearchWish,
    /** Year and genre go into the text of the field. */
    onTextChange: (String) -> Unit,
    sources: List<String>,
    source: String?,
    onSourceChange: (String?) -> Unit,
    entryFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester,
    onMoveDown: () -> Boolean,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf("") }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTheme.spacing.xxxl)
            .focusGroup()
            .onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                native.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && native.action == KeyEvent.ACTION_DOWN && onMoveDown()
            },
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        val up = Modifier.focusProperties { up = upFocusRequester }
        SearchArea.entries.forEach { one ->
            FilterWord(
                text = searchAreaTitle(one),
                chosen = area == one,
                onClick = { onAreaChange(one) },
                modifier = (if (area == one) Modifier.focusRequester(entryFocusRequester) else Modifier).then(up)
            )
        }
        // Channels have neither a year nor a genre.
        if (area != SearchArea.Channels) {
            FilterWord(wish.years?.let(::yearsLabel) ?: stringResource(R.string.search_year), wish.years != null, { open = "year" }, up)
            FilterWord(wish.genre?.title ?: tr("Genre"), wish.genre != null, { open = "genre" }, up)
            if (sources.size > 1) FilterWord(source ?: tr("All catalogs"), source != null, { open = "source" }, up)
        }
    }
    when (open) {
        "year" -> YearDialog(
            years = wish.years,
            onChoose = { onTextChange(searchText(wish.words, it)); open = "" },
            onDismiss = { open = "" }
        )
        "genre" -> ChoiceDialog(
            title = tr("Genre"),
            all = tr("All genres"),
            choices = remember { SearchGenre.entries.map { it.title }.sorted() },
            chosen = wish.genre?.title,
            onChoose = { onTextChange(searchText(it.orEmpty(), wish.years)); open = "" },
            onDismiss = { open = "" }
        )
        "source" -> ChoiceDialog(
            title = tr("Search in"),
            all = tr("All catalogs"),
            choices = sources,
            chosen = source,
            onChoose = { onSourceChange(it); open = "" },
            onDismiss = { open = "" }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun FilterWord(text: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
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
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        }
        Text(text = text, maxLines = 1)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChoiceDialog(
    title: String, all: String, choices: List<String>, chosen: String?, onChoose: (String?) -> Unit, onDismiss: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    NuvioDialog(onDismiss = onDismiss, title = title, width = 640.dp, usePlatformDefaultWidth = false) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            (listOf<String?>(null) + choices).forEach { choice ->
                FilterWord(
                    text = choice ?: all,
                    chosen = choice == chosen,
                    onClick = { onChoose(choice) },
                    modifier = if (choice == chosen) Modifier.focusRequester(first) else Modifier
                )
            }
        }
    }
}

/** Two wheels for the remote: up and down turn, left and right change between them, OK goes on. */
@Composable
private fun YearDialog(years: IntRange?, onChoose: (IntRange?) -> Unit, onDismiss: () -> Unit) {
    val thisYear = remember { Year.now().value }
    val all = OLDEST_YEAR..thisYear + 1
    var from by remember { mutableIntStateOf((years?.first ?: 1990).coerceIn(all)) }
    var to by remember { mutableIntStateOf((years?.last ?: 1999).coerceIn(all)) }
    val fromFocus = remember { FocusRequester() }
    val toFocus = remember { FocusRequester() }
    val showFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fromFocus.requestFocus() } }
    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.search_year), width = 640.dp, usePlatformDefaultWidth = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (thisYear / 10 * 10 downTo 1970 step 10).forEach { start ->
                FilterWord(tr("{0}s", start), chosen = from == start && to == minOf(start + 9, all.last), onClick = {
                    from = start
                    to = minOf(start + 9, all.last)
                    runCatching { showFocus.requestFocus() }
                })
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl, Alignment.CenterHorizontally)
        ) {
            YearWheel(stringResource(R.string.search_year_from), from, all, Modifier.focusRequester(fromFocus), onNext = { toFocus.requestFocus() }) {
                from = it
                if (to < it) to = it
            }
            YearWheel(stringResource(R.string.search_year_to), to, all, Modifier.focusRequester(toFocus), onNext = { showFocus.requestFocus() }) {
                to = it
                if (from > it) from = it
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(stringResource(R.string.search_year_show), chosen = true, onClick = { onChoose(from..to) }, modifier = Modifier.focusRequester(showFocus))
            FilterWord(stringResource(R.string.search_year_any), chosen = false, onClick = { onChoose(null) })
        }
    }
}

@Composable
private fun YearWheel(label: String, year: Int, all: IntRange, modifier: Modifier, onNext: () -> Unit, onYear: (Int) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.labelMedium)
        Column(
            modifier = modifier
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    // Held down it turns faster.
                    val step = when { native.repeatCount > 24 -> 5; native.repeatCount > 8 -> 2; else -> 1 }
                    val pressed = native.action == KeyEvent.ACTION_DOWN
                    when (native.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> { if (pressed) onYear((year - step).coerceIn(all)); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { if (pressed) onYear((year + step).coerceIn(all)); true }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (!pressed) runCatching(onNext); true }
                        else -> false
                    }
                }
                .focusable()
                .width(150.dp)
                .background(if (focused) NuvioTheme.colors.FocusBackground else NuvioTheme.colors.BackgroundCard, RoundedCornerShape(18.dp))
                .border(2.dp, if (focused) NuvioTheme.colors.FocusRing else NuvioTheme.colors.Border, RoundedCornerShape(18.dp))
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            (-2..2).forEach { away ->
                val shown = year + away
                Text(
                    text = if (shown in all) "$shown" else "",
                    style = if (away == 0) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
                    fontWeight = if (away == 0) FontWeight.Bold else FontWeight.Normal,
                    color = NuvioTheme.colors.TextPrimary,
                    modifier = Modifier.padding(vertical = 2.dp).graphicsLayer {
                        alpha = when (away) { 0 -> 1f; -1, 1 -> 0.55f; else -> 0.25f }
                    }
                )
            }
        }
    }
}
