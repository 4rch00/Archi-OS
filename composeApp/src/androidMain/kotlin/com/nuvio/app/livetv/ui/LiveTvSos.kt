package com.nuvio.app.livetv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.SosPlan
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.parental.ParentalControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The SOS plan for [channel]; null until it is worked out. Locked groups stay out of it. */
@Composable
internal fun rememberSosPlan(channel: LiveChannel?): List<LiveChannel>? {
    val context = LocalContext.current.applicationContext
    val live = remember { LiveTv.get(context) }
    var found by remember(channel?.key) { mutableStateOf<List<LiveChannel>?>(null) }
    LaunchedEffect(channel?.key) {
        if (channel == null) return@LaunchedEffect
        found = withContext(Dispatchers.Default) {
            val user = live.userState.value
            val settings = live.prefs.settings.first()
            val open = live.store.displayChannels.value.filter {
                it.sourceId !in user.hiddenPlaylists && it.groupId !in user.lockedGroups &&
                    !(settings.parentalPin.length >= 4 && settings.lockAdultContent && ParentalControls.isAdult(it.group))
            }
            SosPlan.of(channel, open, live.repository.programs.value, System.currentTimeMillis())
        }
    }
    return found
}

/** Where else [channel] can be watched right now. */
@Composable
internal fun LiveTvSosDialog(channel: LiveChannel, onPick: (LiveChannel) -> Unit, onDismiss: () -> Unit) {
    val found = rememberSosPlan(channel)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.sos_title, channel.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (found?.isEmpty() == true) Res.string.sos_none else Res.string.sos_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(found.orEmpty(), key = { it.key }) { other ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(other) }.padding(vertical = 10.dp, horizontal = 4.dp)) {
                            Text(other.name, style = MaterialTheme.typography.bodyLarge)
                            Text(other.sourceName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_done)) } },
    )
}
