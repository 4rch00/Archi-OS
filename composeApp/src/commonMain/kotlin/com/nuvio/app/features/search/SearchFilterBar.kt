package com.nuvio.app.features.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_done
import nuvio.composeapp.generated.resources.search_area_all
import nuvio.composeapp.generated.resources.search_area_channels
import nuvio.composeapp.generated.resources.search_area_movies
import nuvio.composeapp.generated.resources.search_area_series
import nuvio.composeapp.generated.resources.search_year
import nuvio.composeapp.generated.resources.search_year_any
import nuvio.composeapp.generated.resources.search_year_exact
import nuvio.composeapp.generated.resources.search_year_from
import nuvio.composeapp.generated.resources.search_year_range
import nuvio.composeapp.generated.resources.search_year_to
import org.jetbrains.compose.resources.stringResource

/** One quiet line under the field: where to look, and from which year. */
@Composable
internal fun SearchFilterBar(
    filter: SearchFilter,
    onFilterChange: (SearchFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    var choosesYear by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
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
        FilterWord(
            text = filter.years?.let { if (it.first == it.last) "${it.first}" else "${it.first} – ${it.last}" }
                ?: stringResource(Res.string.search_year),
            chosen = filter.years != null,
            onClick = { choosesYear = true },
        )
    }
    if (choosesYear) {
        YearDialog(
            years = filter.years,
            onChoose = { onFilterChange(filter.copy(years = it)) },
            onDismiss = { choosesYear = false },
        )
    }
}

@Composable
private fun FilterWord(text: String, chosen: Boolean, onClick: () -> Unit) {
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
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun YearDialog(years: IntRange?, onChoose: (IntRange?) -> Unit, onDismiss: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    var range by remember { mutableStateOf(years != null && years.first != years.last) }
    var from by remember { mutableStateOf(years?.first?.toString().orEmpty()) }
    var to by remember { mutableStateOf(years?.last?.toString().orEmpty()) }
    fun digits(text: String) = text.filter(Char::isDigit).take(4)
    fun finish() {
        val first = from.toIntOrNull()?.takeIf { from.length == 4 }
        val last = if (range) to.toIntOrNull()?.takeIf { to.length == 4 } else first
        val start = first ?: last
        val end = last ?: first
        onChoose(if (start != null && end != null) minOf(start, end)..maxOf(start, end) else null)
        onDismiss()
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = tokens.colors.surfacePopover,
            modifier = Modifier.widthIn(max = 360.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterWord(stringResource(Res.string.search_year_exact), chosen = !range) { range = false }
                    FilterWord(stringResource(Res.string.search_year_range), chosen = range) { range = true }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    YearField(
                        label = stringResource(if (range) Res.string.search_year_from else Res.string.search_year),
                        value = from,
                        onValueChange = { from = digits(it) },
                        modifier = Modifier.weight(1f),
                    )
                    if (range) {
                        YearField(
                            label = stringResource(Res.string.search_year_to),
                            value = to,
                            onValueChange = { to = digits(it) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row {
                    TextButton(onClick = {
                        onChoose(null)
                        onDismiss()
                    }) {
                        Text(stringResource(Res.string.search_year_any), color = tokens.colors.textMuted)
                    }
                    Text(text = "", modifier = Modifier.weight(1f))
                    TextButton(onClick = ::finish) {
                        Text(stringResource(Res.string.action_done), color = tokens.colors.textPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun YearField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label) },
        placeholder = { Text("1999") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}
