package com.nuvio.app.features.franchise

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.nuvioDesktopDragScroll
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.isDesktop
import kotlinx.coroutines.delay

private val CARD = RoundedCornerShape(14.dp)

@Composable
internal fun rememberSeen(): Seen {
    val watched by WatchedRepository.uiState.collectAsState()
    val whole by WatchedRepository.fullyWatchedSeriesKeys.collectAsState()
    val progress by WatchProgressRepository.uiState.collectAsState()
    return remember(watched.items, whole, progress.entries) {
        Seen(watched.items, whole.mapTo(HashSet()) { it.lowercase() }, progress.entries.filter { !it.isEpisode && it.isResumable && it.progressFraction > 0.01f }.associate { it.parentMetaId.lowercase() to it.progressFraction })
    }
}

private class RoadCard(val franchise: Franchise, val stops: List<RoadStop>) { val done = stops.count { it.watched } }

/** The road maps on the start page: the ones begun come first, then one's own. */
@Composable
internal fun FranchiseRow(profileId: Int, padding: Dp, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(profileId) { FranchiseRepository.load(profileId) }
    val choices by FranchiseRepository.choices.collectAsState()
    val packs by FranchiseRepository.packs.collectAsState()
    val seen = rememberSeen()
    if (!choices.shown || packs.isEmpty()) return
    val cards = remember(choices, packs, seen) {
        val auto = FranchiseRepository.all(choices, packs).filter { it.id !in choices.hidden }.map { f -> RoadCard(f, f.stops(f.route(choices.routes[f.id])).map(seen::stop)) }.filter { it.stops.isNotEmpty() }
            .sortedByDescending { c -> if (c.done < c.stops.size && c.stops.any { it.state != StopState.NEW }) 2 else if (c.franchise.own) 1 else 0 }
        FranchiseRepository.sorted(auto, choices.order) { it.franchise.id }
    }
    var sorting by remember { mutableStateOf(false) }
    if (sorting) FranchiseOrderDialog { sorting = false }
    var creating by remember { mutableStateOf(false) }
    if (creating) OwnFranchiseDialog(onDismiss = { creating = false })
    val list = rememberLazyListState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = padding), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Franchises in the right order"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { sorting = true }) { Icon(Icons.Rounded.SwapVert, contentDescription = tr("Order and selection"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton(onClick = { creating = true }) { Text(tr("Own franchise")) }
        }
        CompositionLocalProvider(LocalUnit provides (if (isDesktop) 168.dp else 132.dp) / 188f) {
            LazyRow(Modifier.nuvioDesktopDragScroll(list), state = list, contentPadding = PaddingValues(horizontal = padding), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(cards, key = { it.franchise.id }) { Cover(it) { onOpen(it.franchise.id) } }
            }
        }
    }
}

/** A franchise's poster: its emblem in the light of its colour, its name, and its road lit as far as somebody has come. */
@Composable
private fun Cover(c: RoadCard, onClick: () -> Unit) {
    val f = c.franchise
    val accent = Color(f.colour)
    val share = c.done / c.stops.size.toFloat()
    val mouse = remember { MutableInteractionSource() }
    val over by mouse.collectIsHoveredAsState()
    Box(
        Modifier.size(188.u, 282.u).clip(CARD).clickable(mouse, LocalIndication.current, onClick = onClick).then(if (over) Modifier.border(2.dp, accent, CARD) else Modifier).drawWithCache {
            val k = size.width / 188f
            val glow = Brush.radialGradient(listOf(accent.copy(alpha = 0.44f), Color.Transparent), Offset(size.width / 2, size.height * .25f), size.height * .48f)
            val road = Path().apply {
                moveTo(0f, 262f * k)
                cubicTo(30f * k, 254f * k, 48f * k, 270f * k, 78f * k, 266f * k)
                cubicTo(108f * k, 262f * k, 112f * k, 250f * k, 134f * k, 253f * k)
                cubicTo(156f * k, 256f * k, 166f * k, 276f * k, 188f * k, 270f * k)
            }
            val lit = Path()
            if (share > 0f) PathMeasure().apply { setPath(road, false) }.let { it.getSegment(0f, it.length * share, lit, true) }
            onDrawBehind {
                drawRect(lerp(RoadColors.Ink, accent, 0.09f))
                drawRect(glow)
                drawPath(road, Color(0xFF1C2322), style = Stroke(10f * k))
                drawPath(road, Color.White.copy(alpha = .3f), style = Stroke(k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * k, 5f * k))))
                if (share > 0f) drawPath(lit, accent, style = Stroke(4f * k, cap = StrokeCap.Round))
            }
        }
    ) {
        Column(Modifier.fillMaxSize().padding(start = 4.u, end = 4.u, top = 18.u), horizontalAlignment = Alignment.CenterHorizontally) {
            Emblem(f.emblem, 84.u, Brush.linearGradient(listOf(Color(0xFFB9CAC6), Color(0xFF4A5F5B))))
            val logo = logoOf(f)
            var missing by remember(f.id) { mutableStateOf(false) }
            Box(Modifier.padding(top = 6.u).height(94.u), contentAlignment = Alignment.Center) {
                when {
                    logo == null && f.logo != null && !missing -> Unit
                    logo == null || missing -> DisplayText(f.name, if (f.name.length > 18) 24 else 30, Modifier.padding(horizontal = 8.u), line = 1f, align = TextAlign.Center, maxLines = 3)
                    // DC's mark alone could be any of its worlds, so it is written out as well.
                    f.id == "dceu" -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(logo, null, Modifier.size(62.u), contentScale = ContentScale.Fit, onError = { missing = true })
                        DisplayText("Extended Universe", 23, Modifier.padding(top = 5.u))
                    }
                    else -> AsyncImage(logo, f.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onError = { missing = true })
                }
            }
            Spacer(Modifier.height(6.u))
            Box(Modifier.size(38.u, 3.u).background(accent))
            Spacer(Modifier.height(7.u))
            DisplayText(if (c.done > 0) tr("{0} of {1} watched", c.done, c.stops.size) else if (c.stops.size == 1) tr("1 title") else tr("{0} titles", c.stops.size), 17, color = Color(0xFFC4C9C6), spacing = .07f, align = TextAlign.Center)
        }
    }
}

/** Which franchises stand on the start page, and in which order. */
@Composable
internal fun FranchiseOrderDialog(onDismiss: () -> Unit) {
    val choices by FranchiseRepository.choices.collectAsState()
    val packs by FranchiseRepository.packs.collectAsState()
    val list = FranchiseRepository.sorted(FranchiseRepository.all(choices, packs), choices.order) { it.id }
    val state = rememberLazyListState()
    fun move(from: Int, to: Int) {
        if (to in list.indices) FranchiseRepository.sort(list.map { it.id }.toMutableList().apply { add(to, removeAt(from)) })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Order and selection")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (choices.order.isEmpty()) tr("The ones you have begun come first. As soon as you move one, your own order counts.") else tr("Your own order counts, on all your devices."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), state) {
                    itemsIndexed(list, key = { _, f -> f.id }) { at, f ->
                        Row(Modifier.fillMaxWidth().animateItem(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(f.id !in choices.hidden, { on -> FranchiseRepository.setHidden(f.id, !on) })
                            Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { move(at, 0) }, enabled = at > 0) { Icon(Icons.Rounded.VerticalAlignTop, contentDescription = tr("To the front")) }
                            IconButton(onClick = { move(at, at - 1) }, enabled = at > 0) { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = tr("Up")) }
                            IconButton(onClick = { move(at, at + 1) }, enabled = at < list.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = tr("Down")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Done")) } },
        dismissButton = if (choices.order.isEmpty()) null else ({ TextButton(onClick = { FranchiseRepository.sort(emptyList()) }) { Text(tr("Sort on its own")) } })
    )
}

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
