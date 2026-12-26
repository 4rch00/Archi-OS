package com.nuvio.app.features.addons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.window.Dialog
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.displayLabel
import com.nuvio.app.features.home.homeRowKeys
import com.nuvio.app.features.home.suggestedHomeRows
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_done
import nuvio.composeapp.generated.resources.new_source_all
import nuvio.composeapp.generated.resources.new_source_none
import nuvio.composeapp.generated.resources.new_source_rows_hint
import nuvio.composeapp.generated.resources.new_source_rows_title
import org.jetbrains.compose.resources.stringResource

/** Asks which catalogs of a new source belong on the start page, instead of filling it with all of them. */
@Composable
internal fun NewSourceRowsDialog(
    manifest: AddonManifest,
    onDone: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val rows = remember(manifest) { manifest.homeRowKeys() }
    var chosen by remember(manifest) { mutableStateOf(manifest.suggestedHomeRows()) }
    fun finish() {
        HomeCatalogSettingsRepository.setRowsShown(rows.associate { (key, _) -> key to (key in chosen) })
        onDone()
    }
    Dialog(onDismissRequest = ::finish) {
        Surface(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = tokens.colors.surfacePopover,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(Res.string.new_source_rows_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.colors.textPrimary,
                )
                Text(
                    text = stringResource(Res.string.new_source_rows_hint, manifest.name),
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
                LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 420.dp)) {
                    items(rows, key = { (key, _) -> key }) { (key, catalog) ->
                        val shown = key in chosen
                        fun toggle() {
                            chosen = if (shown) chosen - key else chosen + key
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(onClick = ::toggle).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = catalog.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = tokens.colors.textPrimary,
                                )
                                Text(
                                    text = catalog.type.displayLabel(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.colors.textMuted,
                                )
                            }
                            Switch(checked = shown, onCheckedChange = { toggle() })
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = { chosen = rows.mapTo(mutableSetOf()) { it.first } }) {
                        Text(stringResource(Res.string.new_source_all), color = tokens.colors.textMuted)
                    }
                    TextButton(onClick = { chosen = emptySet() }) {
                        Text(stringResource(Res.string.new_source_none), color = tokens.colors.textMuted)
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
