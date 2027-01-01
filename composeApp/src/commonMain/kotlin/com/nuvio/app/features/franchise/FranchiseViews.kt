package com.nuvio.app.features.franchise

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watched.WatchedRepository
import kotlinx.coroutines.delay

private val CARD = RoundedCornerShape(14.dp)
private val POSTER = RoundedCornerShape(10.dp)
private val SEEN = Color(0xFF3FB37F)

@Composable
private fun rememberSeen(): Seen {
    val watched by WatchedRepository.uiState.collectAsState()
    val whole by WatchedRepository.fullyWatchedSeriesKeys.collectAsState()
    return remember(watched.items, whole) { Seen(watched.items, whole.mapTo(HashSet()) { it.lowercase() }) }
}

/** The road maps on the start page: the ones begun come first. */
@Composable
internal fun FranchiseRow(profileId: Int, padding: Dp, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(profileId) { FranchiseRepository.load() }
    val choices by FranchiseRepository.choices.collectAsState()
    val packs by FranchiseRepository.packs.collectAsState()
    val seen = rememberSeen()
    if (!choices.shown || packs.isEmpty()) return
    val cards = remember(choices, packs, seen) {
        FranchiseRepository.all(choices, packs).filter { it.id !in choices.hidden }.map { f ->
            val stops = f.stops(f.route(choices.routes[f.id]))
            Triple(f, stops, stops.map(seen::of))
        }.sortedByDescending { (f, stops, state) -> val done = state.count { it == StopState.SEEN }; if (state.any { it != StopState.NEW } && done < stops.size) 2 else if (f.own) 1 else 0 }
    }
    var creating by remember { mutableStateOf(false) }
    if (creating) OwnFranchiseDialog(onDismiss = { creating = false })
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = padding), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Franchises in the right order"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { creating = true }) { Text(tr("Own franchise")) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = padding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { it.first.id }) { (f, stops, state) ->
                val done = state.count { it == StopState.SEEN }
                Box(
                    Modifier.width(250.dp).height(140.dp).clip(CARD).background(MaterialTheme.colorScheme.surfaceVariant).clickable { onOpen(f.id) }
                ) {
                    Row(Modifier.fillMaxSize()) {
                        // The next three to watch are the picture.
                        val at = state.indexOfFirst { it != StopState.SEEN }.coerceAtLeast(0).coerceAtMost((stops.size - 3).coerceAtLeast(0))
                        stops.drop(at).take(3).forEach { AsyncImage(it.poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight()) }
                    }
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0.25f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.92f))))
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(f.name, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
                                if (done > 0) Box(Modifier.fillMaxWidth(done / stops.size.toFloat()).fillMaxHeight().background(SEEN))
                            }
                            Text("$done/${stops.size}", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f))
                        }
                    }
                }
            }
        }
    }
}

/** One franchise: every stop in its order, what has been seen, and what comes next. */
@Composable
internal fun FranchisePage(id: String, padding: Dp, onOpenTitle: (MetaPreview) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val choices by FranchiseRepository.choices.collectAsState()
    val packs by FranchiseRepository.packs.collectAsState()
    val seen = rememberSeen()
    PlatformBackHandler(enabled = true, onBack = onClose)
    val franchise = remember(id, choices, packs) { FranchiseRepository.all(choices, packs).firstOrNull { it.id == id } }
    var again by remember { mutableStateOf(false) }
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (franchise == null) return@Box
        if (again) OwnFranchiseDialog(onDismiss = { again = false }, old = franchise)
        val route = franchise.route(choices.routes[id])
        val stops = remember(franchise, route) { franchise.stops(route) }
        val state = remember(stops, seen) { stops.map(seen::of) }
        val next = state.indexOfFirst { it != StopState.SEEN }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 132.dp), modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = padding, end = padding, top = 28.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onClose, contentPadding = PaddingValues(0.dp)) { Text("‹ " + tr("Back")) }
                    Text(franchise.name, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("{0} of {1} watched", state.count { it == StopState.SEEN }, stops.size) + (stops.getOrNull(next)?.let { "  ·  " + tr("Next: {0}", it.title) }.orEmpty()),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        franchise.routes.forEach { r -> Word(tr(r.name), r.id == route.id) { FranchiseRepository.choose(id, r.id) } }
                        if (franchise.own) {
                            Word(tr("Look it up again"), false) { again = true }
                            Word(tr("Delete"), false) { FranchiseRepository.remove(id); onClose() }
                        } else Word(tr("Hide"), false) { FranchiseRepository.setHidden(id, true); onClose() }
                    }
                }
            }
            itemsIndexed(stops, key = { _, n -> n.key }) { index, node ->
                Column(Modifier.clip(POSTER).clickable { onOpenTitle(node.preview()) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(POSTER).background(MaterialTheme.colorScheme.surfaceVariant)
                            .then(if (index == next) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, POSTER) else Modifier)
                    ) {
                        AsyncImage(node.poster, contentDescription = node.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = if (state[index] == StopState.SEEN) 0.45f else 1f)
                        Box(Modifier.padding(7.dp).size(26.dp).clip(CircleShape).background(if (state[index] == StopState.SEEN) SEEN else Color.Black.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
                            if (state[index] == StopState.SEEN) Icon(Icons.Rounded.Check, contentDescription = tr("Watched"), tint = Color.White, modifier = Modifier.size(17.dp))
                            else Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = Color.White)
                        }
                    }
                    Text(node.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(node.year.takeIf { it > 0 }?.toString(), node.seasons.takeIf { it.isNotEmpty() }?.let { tr("Season {0}", it.joinToString()) }, tr("Started").takeIf { state[index] == StopState.STARTED }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
    }
}

@Composable
private fun Word(text: String, chosen: Boolean, onClick: () -> Unit) = Text(
    text, style = MaterialTheme.typography.labelLarge, color = if (chosen) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.clip(POSTER).background(if (chosen) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp)
)

/** A name is enough: what belongs to it is looked up, in the order of its story. */
@Composable
internal fun OwnFranchiseDialog(onDismiss: () -> Unit, old: Franchise? = null) {
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var found by remember { mutableStateOf<List<FranchiseFind>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(name) {
        found = null
        left = emptySet()
        searching = name.trim().length >= 2
        if (!searching) return@LaunchedEffect
        delay(900)
        found = FranchiseRepository.find(name.trim(), Locale.current.language).orEmpty()
        searching = false
    }
    val list = found.orEmpty()
    val chosen = list.filter { it.id !in left }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Own franchise")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Attack on Titan") })
                Text(
                    when {
                        searching -> tr("Searching…")
                        found == null -> tr("Type its name, for example Naruto or Saw.")
                        list.isEmpty() -> tr("Nobody keeps a list under this name. Try the full or the English name.")
                        else -> tr("These belong to it, in the order of the story. Take out or move what you like.")
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list, key = { it.id }) { t ->
                        val at = list.indexOf(t)
                        fun move(by: Int) { if (at + by in list.indices) found = list.toMutableList().apply { add(at + by, removeAt(at)) } }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(t.id !in left, { on -> left = if (on) left - t.id else left + t.id })
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${t.year} · " + if (t.movie) tr("Film") else if (t.seasons.isNotEmpty()) tr("Season {0}", t.seasons.joinToString()) else tr("Series"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { move(-1) }) { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = tr("Up")) }
                            IconButton(onClick = { move(1) }) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = tr("Down")) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = { FranchiseRepository.add(name.trim(), chosen, old?.id ?: "own-${chosen.first().id}-${name.trim().hashCode()}"); onDismiss() }) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}
