package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.home.HomeCatalogSettingsItem
import com.nuvio.app.features.home.HomeCatalogSettingsRepository

/** Mark several catalogs and move, hide or remove them in one go. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomescreenManyDialog(items: List<HomeCatalogSettingsItem>, onDismiss: () -> Unit) {
    var marked by remember { mutableStateOf(emptySet<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Mark several")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val some = marked.isNotEmpty()
                FlowRow {
                    TextButton(enabled = some, onClick = { HomeCatalogSettingsRepository.moveTogether(marked, toTop = true) }) { Text(tr("To the top")) }
                    TextButton(enabled = some, onClick = { HomeCatalogSettingsRepository.moveTogether(marked, toTop = false) }) { Text(tr("To the end")) }
                    TextButton(enabled = some, onClick = { HomeCatalogSettingsRepository.setRowsShown(marked.associateWith { false }); marked = emptySet() }) { Text(tr("Hide")) }
                    TextButton(enabled = some, onClick = { HomeCatalogSettingsRepository.removeCatalogs(marked); marked = emptySet() }) { Text(tr("Remove"), color = if (some) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline) }
                }
                Text(tr("Hidden rows only leave the home page. Removed ones are gone from the search and the categories too."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(items.filterNot { it.isPinnedToTop }, key = { it.key }) { item ->
                        val on = item.key in marked
                        fun flip() { marked = if (on) marked - item.key else marked + item.key }
                        Row(Modifier.fillMaxWidth().clickable { flip() }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = on, onCheckedChange = { flip() })
                            Column(Modifier.weight(1f)) {
                                Text(item.displayTitle, style = MaterialTheme.typography.bodyMedium)
                                Text(if (item.enabled) item.addonName else item.addonName + " · " + tr("Hidden"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
    )
}

/** The way back for removed catalogs. */
@Composable
internal fun RemovedCatalogsDialog(removed: Map<String, String>, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(tr("Removed catalogs")) },
    text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(removed.entries.toList(), key = { it.key }) { (key, name) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { HomeCatalogSettingsRepository.restoreCatalog(key) }) { Text(tr("Bring back")) }
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
)
