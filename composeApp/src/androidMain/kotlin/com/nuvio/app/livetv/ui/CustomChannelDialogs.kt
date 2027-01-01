package com.nuvio.app.livetv.ui

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.SeriesChannels
import com.nuvio.app.livetv.data.SeriesEpisode
import com.nuvio.app.livetv.data.SeriesSchedule
import com.nuvio.app.livetv.data.toCustomEntry
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_series_channel_added_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_failed_notice
import org.jetbrains.compose.resources.getString

/** One season offered in the picker: its number and the playout items it would add. */
data class ChannelSeasonOption(val season: Int, val episodes: List<SeriesEpisode>)

/** The parent id a title is stored under in custom channels (its IMDb id when it has one). */
fun customParentId(meta: MetaDetails): String = SeriesChannels.canonicalId(meta.id, meta.imdbId)

/** Season options for a show, from its watchable episodes (specials excluded, as channels do). */
fun metaSeasonOptions(meta: MetaDetails): List<ChannelSeasonOption> {
    val parentId = customParentId(meta)
    return meta.videos.filter { it.available && it.id.isNotBlank() }
        .groupBy { it.season ?: 0 }
        .entries.sortedBy { it.key }
        .map { (season, videos) ->
            ChannelSeasonOption(
                season = season,
                episodes = videos.map { video ->
                    SeriesEpisode(
                        videoId = video.id,
                        season = video.season,
                        episode = video.episode,
                        title = video.title,
                        durationMs = SeriesSchedule.durationMsOrDefault(video.runtime, meta.runtime),
                        parentType = "series",
                        parentId = parentId,
                        parentTitle = meta.name
                    )
                }
            )
        }
}

/** The single playout item for a film, or null when this meta is not a film. */
fun metaMovieEntry(meta: MetaDetails): SeriesEpisode? {
    if (!meta.type.equals("movie", ignoreCase = true)) return null
    return SeriesEpisode(
        videoId = meta.id,
        season = null,
        episode = null,
        title = meta.name,
        durationMs = SeriesSchedule.durationMsOrDefault(null, meta.runtime, fallbackMinutes = 115),
        parentType = "movie",
        parentId = customParentId(meta),
        parentTitle = meta.name
    )
}

private fun formatMinutes(totalMinutes: Long): String {
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes / 60) % 24
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}

@Composable
private fun CheckRow(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = MaterialTheme.typography.bodyLarge, fontSize = 16.sp)
    }
}

/** The name editor both cards open: a button row in the card, a real text field only here. */
@Composable
private fun CustomNameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Channel name")) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
        },
    )
}

/**
 * "Add to a 24/7 channel" card: pick whole seasons (or the film), pick the channel (a new one,
 * named here, or an existing one), pick shuffle or in-order for a new channel, then Add.
 * [onConfirm] receives the target channel id (null for a new channel), its name when new, the
 * shuffle choice, and the playout items to add.
 */
@Composable
internal fun AddToChannelDialog(
    title: String,
    seasons: List<ChannelSeasonOption>,
    movie: SeriesEpisode?,
    existingChannels: List<CustomChannelDef>,
    initialChannelId: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (targetChannelId: String?, newName: String, shuffle: Boolean, entries: List<SeriesEpisode>) -> Unit,
) {
    var selectedSeasons by remember { mutableStateOf(seasons.map { it.season }.toSet()) }
    var movieIncluded by remember { mutableStateOf(true) }
    var targetIndex by remember {
        mutableStateOf(
            initialChannelId?.let { id -> existingChannels.indexOfFirst { it.id == id } + 1 }.takeIf { it != null && it > 0 } ?: 0
        )
    }
    var shuffle by remember { mutableStateOf(true) }
    var newName by remember { mutableStateOf(title) }
    var nameDialogVisible by remember { mutableStateOf(false) }

    val entries = seasons.filter { it.season in selectedSeasons }.flatMap { it.episodes } +
        listOfNotNull(movie.takeIf { movieIncluded })
    val totalMinutes = entries.sumOf { it.durationMs } / 60_000L
    val isNewChannel = targetIndex == 0

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (movie != null) tr("Add this film to a 24/7 channel") else tr("Pick seasons to add"),
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                if (movie != null) {
                    CheckRow(
                        text = "${if (movieIncluded) "✓" else "○"}  ${movie.title} · ${formatMinutes(movie.durationMs / 60_000L)}",
                        onClick = { movieIncluded = !movieIncluded },
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(seasons, key = { it.season }) { option ->
                            val checked = option.season in selectedSeasons
                            CheckRow(
                                text = "${if (checked) "✓" else "○"}  Season ${option.season} · ${option.episodes.size} episodes",
                                onClick = {
                                    selectedSeasons = if (checked) selectedSeasons - option.season else selectedSeasons + option.season
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(tr("Add to"), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 90.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    item(key = "new-channel") {
                        CheckRow(
                            text = "${if (isNewChannel) "●" else "○"}  + New channel",
                            onClick = { targetIndex = 0 },
                        )
                    }
                    items(existingChannels, key = { it.id }) { def ->
                        val index = existingChannels.indexOf(def) + 1
                        CheckRow(
                            text = "${if (targetIndex == index) "●" else "○"}  ${def.name} · ${def.entries.size} items",
                            onClick = { targetIndex = index },
                        )
                    }
                }
                if (isNewChannel) {
                    Spacer(Modifier.height(10.dp))
                    CheckRow(
                        text = "Shuffle: ${if (shuffle) "On" else "Off"}",
                        onClick = { shuffle = !shuffle },
                    )
                    Text(
                        if (shuffle) tr("Every episode once per pass, in a new order each pass.")
                        else tr("Episodes play in the order shown, starting from centre now."),
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    // The name is a button that opens the text dialog on purpose: an inline text field
                    // here would swallow the tap meant for Shuffle and pop the keyboard up instead.
                    CheckRow(
                        text = "Name: ${newName.ifBlank { title }}",
                        onClick = { nameDialogVisible = true },
                    )
                    if (nameDialogVisible) {
                        CustomNameDialog(
                            initial = newName,
                            onDismiss = { nameDialogVisible = false },
                            onConfirm = { value ->
                                newName = value.trim().ifBlank { title }
                                nameDialogVisible = false
                            },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onConfirm(
                                if (isNewChannel) null else existingChannels.getOrNull(targetIndex - 1)?.id,
                                newName.trim().ifBlank { title },
                                shuffle,
                                entries,
                            )
                        },
                    ) {
                        Text(tr("Add · {0} items · {1}", entries.size, formatMinutes(totalMinutes)))
                    }
                    TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
                }
            }
        }
    }
}

/** Picks a title from the catalogues already loaded, for building a channel in Settings. */
@Composable
internal fun CatalogTitlePickerDialog(
    items: List<MetaPreview>,
    onDismiss: () -> Unit,
    onPick: (MetaPreview) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(items, query) {
        val q = query.trim().lowercase()
        val matches = if (q.isEmpty()) items else items.filter { it.name.lowercase().contains(q) }
        matches.take(60)
    }
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(tr("Add a title"), fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(tr("Search titles")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(filtered, key = { "${it.type}:${it.id}" }) { item ->
                        CheckRow(text = "${item.name} · ${item.type}", onClick = { onPick(item) })
                    }
                }
            }
        }
    }
}

/**
 * Editing one custom channel: rename, shuffle on/off, remove whole titles, save (which restarts
 * the loop from now). [onAddTitle] hands off to the catalog picker in the caller.
 */
@Composable
internal fun EditCustomChannelDialog(
    def: CustomChannelDef,
    onDismiss: () -> Unit,
    onAddTitle: () -> Unit,
    onSave: (CustomChannelDef) -> Unit,
    onRemoveChannel: (() -> Unit)? = null,
) {
    var name by remember(def.id) { mutableStateOf(def.name) }
    var nameDialogVisible by remember(def.id) { mutableStateOf(false) }
    var shuffle by remember(def.id) { mutableStateOf(def.shuffle) }
    var removedParents by remember(def.id) { mutableStateOf(emptySet<String>()) }

    val titles = def.entries.groupBy { it.parentId }
        .entries.map { (parentId, entries) ->
            val title = entries.firstOrNull()?.parentTitle?.takeIf { it.isNotBlank() } ?: def.name
            Triple(parentId, title, entries.size)
        }
        .filter { it.first !in removedParents }

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(tr("Edit channel"), fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                Spacer(Modifier.height(12.dp))
                CheckRow(
                    text = "Shuffle: ${if (shuffle) "On" else "Off"}",
                    onClick = { shuffle = !shuffle },
                )
                Spacer(Modifier.height(6.dp))
                // Name is a button opening the text dialog on purpose (see AddToChannelDialog): an inline
                // field here would swallow the first tap and open the keyboard before anything else.
                CheckRow(
                    text = "Name: ${name.ifBlank { def.name }}",
                    onClick = { nameDialogVisible = true },
                )
                if (nameDialogVisible) {
                    CustomNameDialog(
                        initial = name,
                        onDismiss = { nameDialogVisible = false },
                        onConfirm = { value ->
                            name = value.trim().ifBlank { def.name }
                            nameDialogVisible = false
                        },
                    )
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(titles, key = { it.first }) { (parentId, title, count) ->
                        CheckRow(
                            text = tr("{0} · {1} items — Remove", title, count),
                            onClick = { removedParents = removedParents + parentId },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                CheckRow(text = tr("+ Add a title…"), onClick = onAddTitle)
                Text(tr("Saving restarts the channel from the beginning of the new lineup."), fontSize = 12.sp)
                if (onRemoveChannel != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onRemoveChannel)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                    ) {
                        Text(
                            tr("Remove this channel"),
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onSave(
                                def.copy(
                                    name = name.trim().ifBlank { def.name },
                                    shuffle = shuffle,
                                    entries = def.entries.filterNot { it.parentId in removedParents },
                                )
                            )
                        },
                    ) {
                        Text(tr("Save"))
                    }
                    TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
                }
            }
        }
    }
}

/** Fetches [item]'s meta, then shows the add-to-channel card for it (the host's dialog entry). */
@Composable
internal fun AddToChannelHost(
    item: MetaPreview,
    imdbId: String?,
    poster: String?,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var meta by remember(item.id) { mutableStateOf<MetaDetails?>(null) }
    var failed by remember(item.id) { mutableStateOf(false) }
    var customDefs by remember { mutableStateOf<List<CustomChannelDef>>(emptyList()) }
    LaunchedEffect(item.id) {
        customDefs = runCatching { LiveTv.get(context).repository.customChannels() }.getOrDefault(emptyList())
        val type = when {
            item.type.equals("tv", ignoreCase = true) || item.type.equals("anime", ignoreCase = true) -> "series"
            else -> item.type
        }
        val fetched = runCatching {
            MetaDetailsRepository.fetch(type = type, id = item.id)
                ?: imdbId?.takeIf { it != item.id }?.let { MetaDetailsRepository.fetch(type = type, id = it) }
        }.getOrNull()
        if (fetched == null) failed = true else meta = fetched
    }
    val loaded = meta
    when {
        failed -> LaunchedEffect(Unit) {
            NuvioToastController.show(
                getString(Res.string.live_tv_series_channel_failed_notice, item.name)
            )
            onDone()
        }
        loaded == null -> Dialog(onDismissRequest = onDone) {
            Card {
                Box(
                    Modifier.padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        }
        else -> AddToChannelDialog(
            title = loaded.name,
            seasons = remember(loaded.id) { metaSeasonOptions(loaded) },
            movie = remember(loaded.id) { metaMovieEntry(loaded) },
            existingChannels = customDefs,
            onDismiss = onDone,
            onConfirm = { targetId, newName, shuffle, entries ->
                scope.launch {
                    val repository = LiveTv.get(context).repository
                    val customEntries = entries.map { it.toCustomEntry() }
                    val ok = runCatching {
                        if (targetId == null) {
                            repository.createCustomChannel(newName, poster ?: loaded.poster, shuffle, customEntries) != null
                        } else {
                            repository.addEntriesToCustomChannel(targetId, customEntries)
                        }
                    }.getOrDefault(false)
                    if (ok) {
                        val channelName = newName.takeIf { targetId == null && it.isNotBlank() }
                            ?: customDefs.firstOrNull { it.id == targetId }?.name
                            ?: loaded.name
                        NuvioToastController.show(
                            getString(Res.string.live_tv_series_channel_added_notice, channelName)
                        )
                    } else {
                        NuvioToastController.show(
                            getString(Res.string.live_tv_series_channel_failed_notice, loaded.name)
                        )
                    }
                    onDone()
                }
            },
        )
    }
}
