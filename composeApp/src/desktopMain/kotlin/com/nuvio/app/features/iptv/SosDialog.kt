package com.nuvio.app.features.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.nuvio.app.SafeEffect as LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.CoverNativeVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Where else [channel] can be watched (see [SosPlan]). A click plays it in the same picture. */
@Composable
internal fun SosDialog(channel: LiveChannel, playingKey: String?, now: Long, onPlay: (LiveChannel) -> Unit, onDismiss: () -> Unit) {
    val guide = IptvSession.guide
    var found by remember(channel.key) { mutableStateOf<List<LiveChannel>?>(null) }
    LaunchedEffect(channel.key) { found = withContext(Dispatchers.Default) { SosPlan.of(channel, guide.channels, guide.programs, now) } }
    CoverNativeVideo(covering = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1B1F),
        title = { Text(stringResource(Res.string.sos_title, channel.name), color = IptvText, fontSize = 20.sp) },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(if (found?.isEmpty() == true) Res.string.sos_none else Res.string.sos_hint), fontSize = 13.sp, color = IptvDim)
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(found.orEmpty(), key = { it.key }) { other ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (other.key == playingKey) Color(0x2EFFFFFF) else Color(0x0DFFFFFF))
                                .clickable { onPlay(other); onDismiss() }.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ChannelTile(other.name, other.logo, 40.dp)
                            Column(Modifier.weight(1f)) {
                                Text(other.name, fontSize = 14.sp, color = IptvText)
                                Text(other.sourceName, fontSize = 12.sp, color = IptvDim, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_done), color = IptvText) } },
    )
}
