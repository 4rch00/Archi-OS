package com.nuvio.app.features.playlists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAddCheckCircle
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.components.HomePosterCard
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.library.toMetaPreview
import com.nuvio.app.features.servers.ServerCatalog
import com.nuvio.app.features.watching.application.WatchingState
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** "Add to playlist" for the page of a title. */
@Composable
internal fun AddToPlaylistButton(item: MetaPreview, modifier: Modifier = Modifier) {
    TextButton(onClick = { Playlists.pickFor(item) }, modifier = modifier) {
        Icon(Icons.Default.PlaylistAddCheckCircle, null)
        Text(stringResource(Res.string.playlist_add), Modifier.padding(start = 8.dp))
    }
}

/** Stands once in the app and asks for the playlists whenever [Playlists.pickFor] is called. */
@Composable
internal fun PlaylistPickerHost() {
    val item = Playlists.picking.collectAsStateWithLifecycle().value ?: return
    val playlists by Playlists.all.collectAsStateWithLifecycle()
    var name by remember(item) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { Playlists.pickFor(null) },
        title = { Text(stringResource(Res.string.playlist_which)) },
        text = {
            Column {
                Text(item.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(playlists, key = { it.id }) { playlist ->
                        val on = item in playlist
                        CheckRow(playlist.name, on) {
                            Playlists.change(playlist.id) { if (on) it.without(setOf(item.stableKey())) else it.with(listOf(item)) }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(Res.string.playlist_new)) })
                    TextButton(enabled = name.isNotBlank(), onClick = { Playlists.create(name, listOf(item)); name = "" }) { Text(stringResource(Res.string.playlist_create)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Playlists.pickFor(null) }) { Text(stringResource(Res.string.playlist_done)) } },
    )
}

@Composable
private fun CheckRow(text: String, on: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onCheckedChange = { onToggle() })
        Text(text, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The playlists as rows of posters, like everything else in the library. */
internal fun LazyListScope.playlistsContent(
    playlists: List<Playlist>,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    onOpen: ((MetaPreview) -> Unit)?,
    onLongClick: ((MetaPreview) -> Unit)?,
) {
    fun seen(item: MetaPreview) = WatchingState.isPosterWatched(watchedKeys, item, fullyWatchedSeriesKeys)
    item(key = "playlist-actions") { PlaylistActions(::seen) }
    if (playlists.isEmpty()) {
        item(key = "playlist-empty") {
            HomeEmptyStateCard(stringResource(Res.string.playlist_empty), stringResource(Res.string.playlist_empty_hint), Modifier.padding(horizontal = 16.dp))
        }
    }
    items(playlists, key = { "playlist:${it.id}" }) { playlist ->
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            var editing by remember { mutableStateOf(false) }
            val unseen = playlist.items.filterNot(::seen)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(playlist.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(Res.string.playlist_count, playlist.items.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (playlist.items.isNotEmpty() && onOpen != null) {
                    IconButton(onClick = { onOpen(unseen.firstOrNull() ?: playlist.items.first()) }) { Icon(Icons.Default.PlayArrow, stringResource(Res.string.playlist_next)) }
                    IconButton(onClick = { onOpen(unseen.ifEmpty { playlist.items }.random()) }) { Icon(Icons.Default.Shuffle, stringResource(Res.string.playlist_random)) }
                }
                IconButton(onClick = { editing = true }) { Icon(Icons.Default.Edit, stringResource(Res.string.playlist_edit)) }
            }
            if (playlist.items.isEmpty()) {
                Text(stringResource(Res.string.playlist_no_titles), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(playlist.items, key = { it.stableKey() }) { item ->
                    HomePosterCard(
                        item = item, isWatched = seen(item),
                        onClick = onOpen?.let { open -> { open(item) } }, onLongClick = onLongClick?.let { show -> { show(item) } },
                    )
                }
            }
            if (editing) PlaylistEditor(playlist) { editing = false }
        }
    }
}

@Composable
private fun PlaylistActions(seen: (MetaPreview) -> Boolean) {
    var creating by remember { mutableStateOf(false) }
    var wheel by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = { creating = true }) {
            Icon(Icons.Default.Add, null)
            Text(stringResource(Res.string.playlist_new), Modifier.padding(start = 6.dp))
        }
        TextButton(onClick = { wheel = true }) {
            Icon(Icons.Default.Shuffle, null)
            Text(stringResource(Res.string.wheel_title), Modifier.padding(start = 6.dp))
        }
    }
    if (creating) NameDialog(stringResource(Res.string.playlist_new), { creating = false }) { Playlists.create(it); creating = false }
    if (wheel) WheelDialog(seen) { wheel = false }
}

@Composable
private fun NameDialog(title: String, onDismiss: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(Res.string.playlist_name)) }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onName(name) }) { Text(stringResource(Res.string.playlist_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistEditor(playlist: Playlist, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(playlist.name) }
    var marked by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf(false) }
    fun close() {
        if (name.isNotBlank() && name.trim() != playlist.name) Playlists.change(playlist.id) { it.copy(name = name.trim()) }
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = ::close,
        title = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.playlist_name)) }) },
        text = {
            Column {
                Text(stringResource(Res.string.playlist_edit_hint), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(playlist.items, key = { it.stableKey() }) { item ->
                        val key = item.stableKey()
                        CheckRow(item.name, key in marked) { marked = if (key in marked) marked - key else marked + key }
                    }
                }
                FlowRow {
                    TextButton(enabled = marked.isNotEmpty(), onClick = { Playlists.change(playlist.id) { it.moved(marked, -1) } }) { Text(stringResource(Res.string.playlist_up)) }
                    TextButton(enabled = marked.isNotEmpty(), onClick = { Playlists.change(playlist.id) { it.moved(marked, 1) } }) { Text(stringResource(Res.string.playlist_down)) }
                    TextButton(enabled = marked.isNotEmpty(), onClick = { Playlists.change(playlist.id) { it.without(marked) }; marked = emptySet() }) { Text(stringResource(Res.string.playlist_remove)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::close) { Text(stringResource(Res.string.playlist_done)) } },
        dismissButton = {
            TextButton(onClick = { if (deleting) { Playlists.delete(playlist.id); onDismiss() } else deleting = true }) {
                Text(stringResource(if (deleting) Res.string.playlist_delete_sure else Res.string.playlist_delete), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

private enum class WheelSource { LIBRARY, HOME, SERVERS }

private suspend fun WheelSource.titles(): List<MetaPreview> = when (this) {
    WheelSource.LIBRARY -> {
        LibraryRepository.ensureLoaded()
        LibraryRepository.uiState.value.items.map { it.toMetaPreview() }
    }
    WheelSource.HOME -> HomeRepository.uiState.value.sections.flatMap { it.items }
    WheelSource.SERVERS -> ServerCatalog.libraries().flatMap { library ->
        try {
            ServerCatalog.librarySection(library, WHEEL_SERVER_LIMIT).items
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WheelDialog(seen: (MetaPreview) -> Boolean, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(WheelKind.BOTH) }
    var source by remember { mutableStateOf(WheelSource.LIBRARY) }
    var unseen by remember { mutableStateOf(true) }
    var count by remember { mutableIntStateOf(5) }
    var spins by remember { mutableIntStateOf(0) }
    var rolling by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<List<MetaPreview>?>(null) }
    val wheelName = stringResource(Res.string.wheel_title)
    var name by remember { mutableStateOf(wheelName) }

    LaunchedEffect(spins) {
        if (spins == 0) return@LaunchedEffect
        result = null
        rolling = "…"
        val pool = source.titles()
        val found = spinWheel(pool, kind, count, { unseen && seen(it) })
        if (found.isNotEmpty()) {
            // Runs fast, then slower and slower, like a real wheel.
            repeat(14) { turn ->
                rolling = pool.random().name
                delay(40L + turn * 14L)
            }
        }
        rolling = null
        result = found
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(wheelName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val found = result
                when {
                    rolling != null -> Text(rolling.orEmpty(), Modifier.fillMaxWidth().padding(vertical = 40.dp), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    found != null -> {
                        if (found.isEmpty()) Text(stringResource(Res.string.wheel_nothing))
                        else {
                            if (found.size < count) Text(stringResource(Res.string.wheel_less, found.size), style = MaterialTheme.typography.bodySmall)
                            LazyColumn(Modifier.heightIn(max = 260.dp)) {
                                items(found, key = { it.stableKey() }) { Text("•  ${it.name}", Modifier.padding(vertical = 3.dp)) }
                            }
                            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.playlist_name)) })
                        }
                    }
                    else -> {
                        Text(stringResource(Res.string.wheel_what), fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(WheelKind.BOTH to Res.string.wheel_both, WheelKind.FILMS to Res.string.wheel_films, WheelKind.SERIES to Res.string.wheel_series).forEach { (value, label) ->
                                FilterChip(kind == value, { kind = value }, { Text(stringResource(label)) })
                            }
                        }
                        Text(stringResource(Res.string.wheel_from), fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(WheelSource.LIBRARY to Res.string.wheel_library, WheelSource.HOME to Res.string.wheel_home, WheelSource.SERVERS to Res.string.wheel_servers).forEach { (value, label) ->
                                if (value != WheelSource.SERVERS || ServerCatalog.libraries().isNotEmpty()) FilterChip(source == value, { source = value }, { Text(stringResource(label)) })
                            }
                        }
                        CheckRow(stringResource(Res.string.wheel_unseen), unseen) { unseen = !unseen }
                        Text(stringResource(Res.string.wheel_count, count), fontWeight = FontWeight.SemiBold)
                        Slider(count.toFloat(), { count = it.roundToInt() }, valueRange = 1f..50f)
                    }
                }
            }
        },
        confirmButton = {
            if (!result.isNullOrEmpty()) TextButton(enabled = name.isNotBlank(), onClick = { Playlists.create(name, result.orEmpty()); onDismiss() }) { Text(stringResource(Res.string.wheel_save)) }
            else if (result == null) TextButton(enabled = rolling == null, onClick = { spins++ }) { Text(stringResource(Res.string.wheel_spin)) }
        },
        dismissButton = {
            if (!result.isNullOrEmpty()) TextButton(onClick = { spins++ }) { Text(stringResource(Res.string.wheel_again)) }
            else if (result != null) TextButton(onClick = { result = null }) { Text(stringResource(Res.string.action_back)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
}

private const val WHEEL_SERVER_LIMIT = 200
