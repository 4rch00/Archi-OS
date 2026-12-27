package com.nuvio.app.features.details.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.home.MetaPreview

/**
 * The film before and the one after it in a film series. The list is in order of release and holds
 * the film itself; it goes by its number, else by name and year.
 */
internal fun filmParts(id: String, name: String, year: String?, series: List<MetaPreview>): Pair<MetaPreview?, MetaPreview?> {
    val at = series.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        ?: series.indexOfFirst { it.name.equals(name, ignoreCase = true) && (year == null || it.releaseInfo?.take(4) == year.take(4)) }.takeIf { it >= 0 }
        ?: series.withIndex().filter { year != null && it.value.releaseInfo?.take(4) == year.take(4) }.singleOrNull()?.index
        ?: return null to null
    return series.getOrNull(at - 1) to series.getOrNull(at + 1)
}

/** "Before it" and "After it" for a film of a series; nothing for any other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilmParts(meta: MetaDetails, onOpen: ((MetaPreview) -> Unit)?, modifier: Modifier = Modifier) {
    if (onOpen == null || meta.collectionItems.size < 2) return
    val (before, after) = remember(meta.id, meta.collectionItems) { filmParts(meta.id, meta.name, meta.releaseInfo, meta.collectionItems) }
    if (before == null && after == null) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        before?.let { Part(tr("‹ The film before"), it, onOpen) }
        after?.let { Part(tr("The sequel ›"), it, onOpen) }
    }
}

@Composable
private fun Part(what: String, film: MetaPreview, onOpen: (MetaPreview) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = { onOpen(film) }, shape = RoundedCornerShape(14.dp), color = colors.onBackground.copy(alpha = 0.08f), contentColor = colors.onBackground,
        border = BorderStroke(1.dp, colors.onBackground.copy(alpha = 0.10f)),
    ) {
        Column(Modifier.widthIn(max = 230.dp).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(what, style = MaterialTheme.typography.labelSmall, color = colors.onBackground.copy(alpha = 0.6f))
            Text(film.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
