package com.nuvio.tv.ui.screens.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.ui.screens.settings.MemoryBudget
import com.nuvio.tv.ui.theme.NuvioTheme

/** How many catalogs the start page begins with and how many come with every "more"; a weak stick gets fewer. */
internal val firstHomeRows: Int get() = if (MemoryBudget.isLowRamTier) 4 else 6
internal val moreHomeRows: Int get() = if (MemoryBudget.isLowRamTier) 2 else 4

/** Collections and the Live TV rows always show; only catalogs are counted. The second value: there are more. */
internal fun limitHomeRows(rows: List<HomeRow>, wanted: Int): Pair<List<HomeRow>, Boolean> {
    var catalogs = 0
    val shown = rows.filter { row -> (row !is HomeRow.Catalog && row !is HomeRow.PlaceholderCatalog) || ++catalogs <= wanted }
    return shown to (catalogs > wanted)
}

/** Brings the next catalogs; null when all of them are there. */
internal val LocalMoreHomeRows = compositionLocalOf<(() -> Unit)?> { null }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun MoreHomeRowsButton(onMore: () -> Unit, startPadding: Dp) {
    val focus = LocalFocusManager.current
    Button(
        onClick = {
            // Back to the last row: the new ones come right below it.
            focus.moveFocus(FocusDirection.Up)
            onMore()
        },
        modifier = Modifier.padding(start = startPadding, top = 4.dp, bottom = 4.dp),
        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
        colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)
    ) { Text(tr("Show more categories"), style = MaterialTheme.typography.titleSmall) }
}
