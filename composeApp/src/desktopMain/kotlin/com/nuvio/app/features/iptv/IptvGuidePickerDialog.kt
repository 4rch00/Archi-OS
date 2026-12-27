package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Points one channel at a guide channel by hand.
 *
 * Automatic matching goes by the channel's `tvg-id` and then its name, which misses when a
 * provider's ids differ from the guide's; this overrides it. "Automatic" clears the override and
 * "No guide" keeps the channel out of the guide entirely.
 */
@Composable
internal fun IptvGuidePickerDialog(
    channelName: String,
    channelKey: String,
    onDismiss: () -> Unit,
) {
    var query by remember(channelKey) { mutableStateOf(channelName.take(24)) }
    var applied by remember(channelKey) { mutableStateOf(false) }

    // The choices are the guide channels already loaded, so opening the picker downloads nothing.
    val names = IptvSession.guide.guideChannelNames
    val current = remember(applied, channelKey) { IptvGuideAssignmentStore.load()[channelKey] }
    val matches = remember(names, query, applied) {
        val q = query.trim().lowercase()
        if (q.length < 2) {
            emptyList()
        } else {
            names.entries.asSequence()
                .filter { (id, list) -> id.lowercase().contains(q) || list.any { it.lowercase().contains(q) } }
                .take(80)
                .map { (id, list) -> id to (list.firstOrNull() ?: id) }
                .toList()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(520.dp)
                .heightIn(max = 620.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(IptvPanel)
                .border(1.dp, IptvBorderSoft, RoundedCornerShape(14.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(tr("Guide for {0}", channelName), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    current == null -> tr("Matched automatically")
                    current == IptvGuideAssignmentStore.NONE -> tr("No guide, set by hand")
                    else -> tr("Set by hand: {0}", current)
                },
                fontSize = 11.5.sp,
                color = IptvDim,
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(tr("Search the guide"), fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            PickerRow(tr("Automatic (match it for me)")) {
                IptvGuideAssignmentStore.set(channelKey, null)
                applied = true
                onDismiss()
            }
            PickerRow(tr("No guide for this channel")) {
                IptvGuideAssignmentStore.set(channelKey, IptvGuideAssignmentStore.NONE)
                applied = true
                onDismiss()
            }

            if (names.isEmpty()) {
                Text(
                    tr("No guide listings are loaded yet. Add a guide under Settings › Guide, then refresh."),
                    fontSize = 11.5.sp,
                    color = IptvDim,
                )
            } else if (matches.isEmpty()) {
                Text(
                    if (query.trim().length < 2) tr("Type at least two letters to search the guide.")
                    else tr("No guide channel matches \"{0}\".", query.trim()),
                    fontSize = 11.5.sp,
                    color = IptvDim,
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(matches, key = { it.first }) { (id, name) ->
                        PickerRow("$name  ·  $id") {
                            IptvGuideAssignmentStore.set(channelKey, id)
                            applied = true
                            onDismiss()
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            Row {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(tr("Close"), fontSize = 12.sp, color = IptvAccent) }
            }
        }
    }
}

@Composable
private fun PickerRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
