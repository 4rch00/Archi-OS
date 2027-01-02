package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.home.StreamingServices
import com.nuvio.app.features.home.components.LoadStreamingServices
import com.nuvio.app.features.tmdb.TmdbSettingsRepository

private val grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The bar of streaming services on the start page: whether it is there, and who stands in it. */
@Composable
internal fun StreamingServicesRows(isTablet: Boolean) {
    val able = TmdbSettingsRepository.effectiveApiKey().isNotBlank()
    var choosing by remember { mutableStateOf(false) }
    SettingsSwitchRow(
        title = tr("Streaming services"),
        description = if (able) tr("A bar under the big picture. Tap a service to see its films and series. Who has what comes from JustWatch by way of TMDB.") else tr("Needs your own TMDB key: Settings, Services, TMDB."),
        checked = StreamingServices.on && able, enabled = able, isTablet = isTablet, onCheckedChange = StreamingServices::show,
    )
    if (able && StreamingServices.on) {
        SettingsGroupDivider(isTablet = isTablet)
        SettingsNavigationRow(title = tr("Choose the services"), description = StreamingServices.chosen.joinToString { it.name }.ifEmpty { null }, isTablet = isTablet, onClick = { choosing = true })
    }
    if (choosing) ServicesDialog { choosing = false }
}

@Composable
private fun ServicesDialog(onDismiss: () -> Unit) {
    LoadStreamingServices()
    val chosen = StreamingServices.chosen
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Streaming services")) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                item { Text(tr("Up to {0}. The arrows change the order.", StreamingServices.MOST), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)) }
                items(chosen + StreamingServices.all.filter { it !in chosen }, key = { it.id }) { s ->
                    val on = s in chosen
                    Row(Modifier.fillMaxWidth().clickable { StreamingServices.toggle(s.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { StreamingServices.toggle(s.id) })
                        AsyncImage(StreamingServices.iconOf(s), null, Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)), colorFilter = grey)
                        Text(s.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 12.dp))
                        if (on) {
                            IconButton(onClick = { StreamingServices.move(s.id, -1) }) { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = tr("Up")) }
                            IconButton(onClick = { StreamingServices.move(s.id, 1) }) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = tr("Down")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
    )
}
