package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Manage VOD Groups, as on the TV: show or hide, rename, sort and reorder your provider's
 * movie and series groups. Changes are staged here and saved when you press Done; Cancel (or
 * closing the dialog) throws them away.
 */
@Composable
internal fun IptvVodGroupsDialog(
    items: List<VodItem>,
    settings: IptvSettings,
    onDismiss: () -> Unit,
    onSave: (IptvSettings) -> Unit,
) {
    var entries by remember(items, settings) { mutableStateOf(IptvVodGroups.entries(items, settings)) }
    var editingUid by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val listed = if (query.isBlank()) entries else entries.filter { entry ->
        entry.name.contains(query.trim(), ignoreCase = true) ||
            entry.defaultName.contains(query.trim(), ignoreCase = true)
    }

    fun indexOfUid(uid: String): Int = entries.indexOfFirst { it.uid == uid }

    fun move(uid: String, delta: Int) {
        val index = indexOfUid(uid)
        if (index < 0) return
        val target = index + delta
        if (target !in entries.indices) return
        entries = entries.toMutableList().also {
            val entry = it.removeAt(index)
            it.add(target, entry)
        }
    }

    fun cycleSort(uid: String) {
        val index = indexOfUid(uid)
        if (index < 0) return
        val entry = entries[index]
        val options = listOf<String?>(null) + IptvVodOrder.sortChoices.map { it.first }
        val current = entry.sort?.let { IptvVodOrder.nameOf(it) }
        val next = options[(options.indexOf(current) + 1) % options.size]
        entries = entries.toMutableList().also {
            it[index] = entry.copy(sort = next?.let { name -> IptvVodOrder.encode(name) })
        }
    }

    fun commitRename(uid: String) {
        val index = indexOfUid(uid)
        if (index < 0) {
            editingUid = null
            return
        }
        val entry = entries[index]
        val name = editingText.trim().ifBlank { entry.defaultName }
        entries = entries.toMutableList().also { it[index] = entry.copy(name = name) }
        editingUid = null
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = IptvPanel,
            contentColor = IptvText,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.width(660.dp).height(640.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(tr("Manage VOD groups"), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("Choose which movie and series groups show, their names and order. The eye hides a group; the arrows move it."),
                    fontSize = 11.5.sp,
                    color = IptvDim,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(tr("Search groups"), fontSize = 12.5.sp, color = IptvDim) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = IptvText),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                if (entries.isEmpty()) {
                    Text(
                        tr("No movie or series groups yet — they appear here once a playlist with on-demand titles loads."),
                        fontSize = 12.5.sp,
                        color = IptvMuted,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(listed, key = { _, e -> e.uid }) { _, entry ->
                            val index = indexOfUid(entry.uid)
                            val editing = editingUid == entry.uid
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(IptvRaised)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = {
                                        val at = indexOfUid(entry.uid)
                                        if (at >= 0) {
                                            entries = entries.toMutableList().also {
                                                it[at] = it[at].copy(visible = !it[at].visible)
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        if (entry.visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                                        contentDescription = if (entry.visible) tr("Hide group") else tr("Show group"),
                                        tint = if (entry.visible) IptvText else IptvDim,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Column(Modifier.weight(1f)) {
                                    if (editing) {
                                        OutlinedTextField(
                                            value = editingText,
                                            onValueChange = { editingText = it },
                                            singleLine = true,
                                            textStyle = androidx.compose.ui.text.TextStyle(
                                                fontSize = 13.sp,
                                                color = IptvText,
                                            ),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    } else {
                                        Text(
                                            entry.name,
                                            fontSize = 13.5.sp,
                                            color = if (entry.visible) IptvText else IptvDim,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        "${if (entry.kind == VodKind.SERIES) "Series" else "Movies"} · " +
                                            "${entry.count} titles" +
                                            if (entry.name != entry.defaultName) " · ${entry.defaultName}" else "",
                                        fontSize = 10.5.sp,
                                        color = IptvDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                TextButton(
                                    onClick = { cycleSort(entry.uid) },
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (entry.sort != null) IptvRaised else Color.Transparent,
                                        ),
                                ) {
                                    Text(
                                        entry.sort?.let { IptvVodOrder.label(it) } ?: "Default",
                                        fontSize = 11.5.sp,
                                        color = if (entry.sort != null) IptvText else IptvMuted,
                                        fontWeight = if (entry.sort != null) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                                if (editing) {
                                    IconButton(onClick = { commitRename(entry.uid) }, modifier = Modifier.size(32.dp)) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = tr("Save name"),
                                            tint = IptvText,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                } else {
                                    IconButton(
                                        onClick = {
                                            editingUid = entry.uid
                                            editingText = entry.name
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Edit,
                                            contentDescription = tr("Rename group"),
                                            tint = IptvMuted,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { move(entry.uid, -1) },
                                    enabled = index > 0,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.KeyboardArrowUp,
                                        contentDescription = tr("Move up"),
                                        tint = if (index > 0) IptvMuted else IptvDim,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { move(entry.uid, 1) },
                                    enabled = index < entries.lastIndex,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.KeyboardArrowDown,
                                        contentDescription = tr("Move down"),
                                        tint = if (index < entries.lastIndex) IptvMuted else IptvDim,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { entries = entries.map { it.copy(visible = true) } },
                    ) { Text(tr("Show all"), fontSize = 12.sp, color = IptvMuted) }
                    TextButton(
                        onClick = { entries = entries.map { it.copy(visible = false) } },
                    ) { Text(tr("Hide all"), fontSize = 12.sp, color = IptvMuted) }
                    TextButton(
                        onClick = {
                            entries = IptvVodGroups.entries(items, IptvVodGroups.reset(settings))
                            editingUid = null
                        },
                    ) { Text(tr("Reset"), fontSize = 12.sp, color = IptvMuted) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(tr("Cancel"), color = IptvMuted)
                    }
                    TextButton(
                        onClick = {
                            onSave(IptvVodGroups.applyTo(settings, IptvVodGroups.savedFrom(entries)))
                        },
                    ) {
                        Text(tr("Done"), color = IptvText, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
