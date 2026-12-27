package com.nuvio.tv.livetv.ui

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.livetv.data.CustomChannelDef
import com.nuvio.tv.livetv.data.SeriesChannels
import com.nuvio.tv.livetv.data.SeriesEpisode
import com.nuvio.tv.livetv.data.SeriesSchedule

/** One season offered in the picker: its number and the playout items it would add. */
data class ChannelSeasonOption(val season: Int, val episodes: List<SeriesEpisode>)

/** The parent id a title is stored under in custom channels (its IMDb id when it has one). */
fun customParentId(meta: Meta): String = SeriesChannels.canonicalId(meta.id, meta.imdbId)

/** Season options for a show, from its watchable episodes (specials excluded, as channels do). */
fun metaSeasonOptions(meta: Meta): List<ChannelSeasonOption> {
    val parentId = customParentId(meta)
    return meta.watchableEpisodes().groupBy { it.season ?: 0 }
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
fun metaMovieEntry(meta: Meta): SeriesEpisode? {
    if (!meta.apiType.equals("movie", ignoreCase = true)) return null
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

/**
 * "Add to a 24/7 channel" card: pick whole seasons (or the film), pick the channel (a new one,
 * named here, or an existing one), pick shuffle or in-order for a new channel, then Add.
 * [onConfirm] receives the target channel id (null for a new channel), its name when new, the
 * shuffle choice, and the playout items to add.
 */
@Composable
fun AddToChannelDialog(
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
    val firstFocus = remember { FocusRequester() }

    val entries = seasons.filter { it.season in selectedSeasons }.flatMap { it.episodes } +
        listOfNotNull(movie.takeIf { movieIncluded })
    val totalMinutes = entries.sumOf { it.durationMs } / 60_000L
    val isNewChannel = targetIndex == 0

    LiveDialog(onDismiss = onDismiss, width = 460.dp, pad = 14.dp) {
        LiveText(title, size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        LiveText(
            if (movie != null) tr("Add this film to a 24/7 channel") else tr("Pick seasons to add"),
            size = 13.sp,
        )
        Spacer(Modifier.height(12.dp))
        if (movie != null) {
            LiveFocusRow(
                modifier = Modifier.fillMaxWidth().focusRequester(firstFocus),
                selected = movieIncluded,
                onClick = { movieIncluded = !movieIncluded },
            ) { focused ->
                LiveText(
                    "${if (movieIncluded) "✓" else "○"}  ${movie.title} · ${formatMinutes(movie.durationMs / 60_000L)}",
                    color = focusedTextColor(focused),
                    size = 16.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(seasons, key = { it.season }) { option ->
                    val checked = option.season in selectedSeasons
                    val first = option.season == seasons.firstOrNull()?.season
                    LiveFocusRow(
                        modifier = Modifier.fillMaxWidth().then(if (first) Modifier.focusRequester(firstFocus) else Modifier),
                        selected = checked,
                        onClick = {
                            selectedSeasons = if (checked) selectedSeasons - option.season else selectedSeasons + option.season
                        },
                    ) { focused ->
                        LiveText(
                            "${if (checked) "✓" else "○"}  Season ${option.season} · ${option.episodes.size} episodes",
                            color = focusedTextColor(focused),
                            size = 16.sp,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        LiveText(tr("Add to"), size = 14.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 90.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item(key = "new-channel") {
                LiveFocusRow(
                    modifier = Modifier.fillMaxWidth(),
                    selected = isNewChannel,
                    onClick = { targetIndex = 0 },
                ) { focused ->
                    LiveText(
                        "${if (isNewChannel) "●" else "○"}  + New channel",
                        color = focusedTextColor(focused),
                        size = 16.sp,
                    )
                }
            }
            items(existingChannels, key = { it.id }) { def ->
                val index = existingChannels.indexOf(def) + 1
                LiveFocusRow(
                    modifier = Modifier.fillMaxWidth(),
                    selected = targetIndex == index,
                    onClick = { targetIndex = index },
                ) { focused ->
                    LiveText(
                        "${if (targetIndex == index) "●" else "○"}  ${def.name} · ${def.entries.size} items",
                        color = focusedTextColor(focused),
                        size = 16.sp,
                    )
                }
            }
        }
        if (isNewChannel) {
            Spacer(Modifier.height(10.dp))
            LiveFocusRow(
                modifier = Modifier.fillMaxWidth(),
                selected = shuffle,
                onClick = { shuffle = !shuffle },
            ) { focused ->
                LiveText(
                    "Shuffle: ${if (shuffle) "On" else "Off"}",
                    color = focusedTextColor(focused),
                    size = 16.sp,
                )
            }
            LiveText(
                if (shuffle) tr("Every episode once per pass, in a new order each pass.")
                else tr("Episodes play in the order shown, starting from centre now."),
                size = 12.sp,
            )
            Spacer(Modifier.height(6.dp))
            // The name is a button that opens the text dialog on purpose: an inline text field
            // here would swallow the OK meant for Shuffle and pop the keyboard up instead.
            LiveFocusRow(
                modifier = Modifier.fillMaxWidth(),
                onClick = { nameDialogVisible = true },
            ) { focused ->
                LiveText(
                    "Name: ${newName.ifBlank { title }}",
                    color = focusedTextColor(focused),
                    size = 16.sp,
                )
            }
            if (nameDialogVisible) {
                TextInputDialog(
                    title = tr("Channel name"),
                    initial = newName,
                    hint = tr("Channel name"),
                    confirmLabel = "OK",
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
            LiveFocusRow(
                modifier = Modifier.weight(1f),
                onClick = {
                    onConfirm(
                        if (isNewChannel) null else existingChannels.getOrNull(targetIndex - 1)?.id,
                        newName.trim().ifBlank { title },
                        shuffle,
                        entries,
                    )
                },
            ) { focused ->
                LiveText(
                    tr("Add · {0} items · {1}", entries.size, formatMinutes(totalMinutes)),
                    color = focusedTextColor(focused),
                    size = 16.sp,
                )
            }
            LiveFocusRow(onClick = onDismiss) { focused ->
                LiveText(tr("Cancel"), color = focusedTextColor(focused), size = 16.sp)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
}

/** Picks a title from the catalogues already loaded, for building a channel in Settings. */
@Composable
fun CatalogTitlePickerDialog(
    items: List<MetaPreview>,
    onDismiss: () -> Unit,
    onPick: (MetaPreview) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val fieldFocus = remember { FocusRequester() }
    val filtered = remember(items, query) {
        val q = query.trim().lowercase()
        val matches = if (q.isEmpty()) items else items.filter { it.name.lowercase().contains(q) }
        matches.take(60)
    }
    LiveDialog(onDismiss = onDismiss, width = 460.dp, pad = 14.dp) {
        LiveText(tr("Add a title"), size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        LiveTextField(
            value = query,
            onValueChange = { query = it },
            hint = tr("Search titles"),
            focusRequester = fieldFocus,
            onDone = {},
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            items(filtered, key = { "${it.type}:${it.id}" }) { item ->
                MenuItem("${item.name} · ${item.apiType}") { onPick(item) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
}

/**
 * Editing one custom channel: rename, shuffle on/off, remove whole titles, save (which restarts
 * the loop from now). [onAddTitle] hands off to the catalog picker in the caller.
 */
@Composable
fun EditCustomChannelDialog(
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
    val firstFocus = remember { FocusRequester() }

    val titles = def.entries.groupBy { it.parentId }
        .entries.map { (parentId, entries) ->
            val title = entries.firstOrNull()?.parentTitle?.takeIf { it.isNotBlank() } ?: def.name
            Triple(parentId, title, entries.size)
        }
        .filter { it.first !in removedParents }

    LiveDialog(onDismiss = onDismiss, width = 460.dp, pad = 14.dp) {
        LiveText(tr("Edit channel"), size = 18.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        LiveFocusRow(
            modifier = Modifier.fillMaxWidth().focusRequester(firstFocus),
            selected = shuffle,
            onClick = { shuffle = !shuffle },
        ) { focused ->
            LiveText("Shuffle: ${if (shuffle) "On" else "Off"}", color = focusedTextColor(focused), size = 16.sp)
        }
        Spacer(Modifier.height(6.dp))
        // Name is a button opening the text dialog on purpose (see AddToChannelDialog): an inline
        // field here would swallow the first OK and open the keyboard before anything else.
        LiveFocusRow(
            modifier = Modifier.fillMaxWidth(),
            onClick = { nameDialogVisible = true },
        ) { focused ->
            LiveText("Name: ${name.ifBlank { def.name }}", color = focusedTextColor(focused), size = 16.sp)
        }
        if (nameDialogVisible) {
            TextInputDialog(
                title = tr("Channel name"),
                initial = name,
                hint = tr("Channel name"),
                confirmLabel = "OK",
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
                LiveFocusRow(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { removedParents = removedParents + parentId },
                ) { focused ->
                    LiveText(
                        tr("{0} · {1} items — Remove", title, count),
                        color = focusedTextColor(focused),
                        size = 16.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        LiveFocusRow(modifier = Modifier.fillMaxWidth(), onClick = onAddTitle) { focused ->
            LiveText(tr("+ Add a title…"), color = focusedTextColor(focused), size = 16.sp)
        }
        LiveText(tr("Saving restarts the channel from the beginning of the new lineup."), size = 12.sp)
        if (onRemoveChannel != null) {
            Spacer(Modifier.height(10.dp))
            LiveFocusRow(modifier = Modifier.fillMaxWidth(), onClick = onRemoveChannel) { focused ->
                LiveText(tr("Remove this channel"), color = focusedTextColor(focused), size = 16.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveFocusRow(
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
            ) { focused ->
                LiveText(tr("Save"), color = focusedTextColor(focused), size = 16.sp)
            }
            LiveFocusRow(onClick = onDismiss) { focused ->
                LiveText(tr("Cancel"), color = focusedTextColor(focused), size = 16.sp)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
}
