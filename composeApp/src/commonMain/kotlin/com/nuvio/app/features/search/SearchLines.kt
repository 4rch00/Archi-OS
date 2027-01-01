package com.nuvio.app.features.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomeCatalogRowSection
import com.nuvio.app.features.home.components.PosterGridRow
import com.nuvio.app.features.home.showsChannels

private const val LINES = 2

/** What was found, in lines below each other instead of one long row; two to begin with, and more when asked. */
@Composable
internal fun SearchLines(
    section: HomeCatalogSection,
    columns: Int,
    padding: Dp,
    modifier: Modifier,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
) {
    if (section.showsChannels()) {
        HomeCatalogRowSection(section, modifier, watchedKeys = watchedKeys, fullyWatchedSeriesKeys = fullyWatchedSeriesKeys, onPosterClick = onPosterClick, onPosterLongClick = onPosterLongClick)
        return
    }
    var lines by rememberSaveable(section.key) { mutableStateOf(LINES) }
    Column(modifier.fillMaxWidth().padding(horizontal = padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(section.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        section.items.take(columns * lines).chunked(columns).forEach { line ->
            PosterGridRow(line, columns, watchedKeys = watchedKeys, fullyWatchedSeriesKeys = fullyWatchedSeriesKeys, onPosterClick = onPosterClick, onPosterLongClick = onPosterLongClick)
        }
        if (section.items.size > columns * lines) TextButton(onClick = { lines += LINES * 2 }) { Text(tr("Show more")) }
    }
}
