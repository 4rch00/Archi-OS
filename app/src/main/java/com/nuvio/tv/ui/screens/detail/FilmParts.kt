package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.theme.NuvioTheme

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
@Composable
internal fun FilmParts(meta: Meta, series: List<MetaPreview>, onFocused: () -> Unit, onOpen: (MetaPreview) -> Unit, modifier: Modifier = Modifier) {
    if (series.size < 2) return
    val (before, after) = remember(meta.id, series) { filmParts(meta.id, meta.name, meta.releaseInfo, series) }
    if (before == null && after == null) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        before?.let { Part(tr("‹ The film before"), it, onFocused, onOpen) }
        after?.let { Part(tr("The sequel ›"), it, onFocused, onOpen) }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Part(what: String, film: MetaPreview, onFocused: () -> Unit, onOpen: (MetaPreview) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = { onOpen(film) },
        modifier = Modifier.onFocusChanged { if (it.isFocused) onFocused() },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.08f), focusedContainerColor = Color.White.copy(alpha = 0.24f), contentColor = Color.White, focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)),
    ) {
        Column(Modifier.widthIn(max = 260.dp).padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(what, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.65f))
            Text(film.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
