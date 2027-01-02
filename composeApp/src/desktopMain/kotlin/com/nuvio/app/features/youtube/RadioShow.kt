package com.nuvio.app.features.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import kotlinx.coroutines.delay

private val Ink = Color(0xFFF2F2F4)
private val Quiet = Color(0xFFA9A9B0)
private val Star = Color(0xFFFFCB45)

/** Radio: the own stations, those of the own country, or all there are, by name and by kind. */
@Composable
internal fun RadioScreen(edge: Dp, bottom: Dp, modifier: Modifier = Modifier, playing: String? = null, onPlay: (RadioStation) -> Unit) {
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<List<RadioStation>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        Radio.open()
        if (place == null) place = if (Radio.mine.isEmpty()) Radio.places.first().first else Radio.MINE
    }
    val where = place
    LaunchedEffect(where, kind, name, again) {
        failed = false
        if (where == null || where == Radio.MINE) return@LaunchedEffect
        found = null
        if (name.isNotEmpty()) delay(450)
        val list = Radio.find(name, where, kind)
        failed = list == null
        found = list.orEmpty()
    }
    // Only asked while somebody is looking.
    var song by remember { mutableStateOf<String?>(null) }
    val address = playing?.let { id -> (Radio.mine + found.orEmpty()).firstOrNull { it.id == id }?.url }
    LaunchedEffect(address) {
        song = null
        while (address != null) {
            song = Radio.song(address)
            delay(25_000)
        }
    }
    val own = where == Radio.MINE
    val shown = if (own) Radio.mine.filter { name.isBlank() || it.name.contains(name.trim(), ignoreCase = true) } else found
    LazyVerticalGrid(
        GridCells.Adaptive(290.dp), modifier.fillMaxSize(), contentPadding = PaddingValues(start = edge, end = edge, top = 18.dp, bottom = bottom),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioText("Radio", 26, Ink, bold = true)
                RadioField(name, tr("Search for a station"), Modifier.widthIn(max = 520.dp).fillMaxWidth()) { name = it }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Chip(tr("My stations"), own) { place = Radio.MINE } }
                    items(Radio.places) { (code, title) -> Chip(title.ifEmpty { tr("Worldwide") }, where == code) { place = code } }
                }
                if (!own) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Radio.kinds) { k -> Chip(Radio.label(k), kind == k) { kind = if (kind == k) null else k } }
                }
            }
        }
        when {
            shown == null -> item(span = { GridItemSpan(maxLineSpan) }) { RadioText(tr("Loading …"), 15, Quiet) }
            failed -> item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RadioText(tr("The list of stations could not be reached."), 15, Quiet)
                    Row { Chip(tr("Try again"), true) { again++ } }
                }
            }
            shown.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) { RadioText(if (own && name.isBlank()) tr("Nothing here yet. Mark a station with the star and it stays here, on every device of your account.") else tr("No station found."), 15, Quiet, lines = 3) }
            else -> items(shown, key = { it.id }) { Station(it, it.id == playing, song, onPlay) }
        }
    }
}

@Composable
private fun Station(station: RadioStation, playing: Boolean, song: String?, onPlay: (RadioStation) -> Unit) {
    val starred = Radio.stars.any { it.id == station.id }
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(Color.White.copy(alpha = if (playing) .12f else .05f)), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).touch(shape) { Radio.heard(station); onPlay(station) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(50.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .08f)), contentAlignment = Alignment.Center) {
                // Many have none, or one that is gone: then the first letter stands there.
                RadioText(station.name.first { true }.uppercase(), 22, Quiet, bold = true)
                if (station.picture.isNotEmpty()) RadioPicture(station.picture, Modifier.size(50.dp))
            }
            Column(Modifier.weight(1f)) {
                RadioText(station.name, 16, Ink, bold = true)
                if (playing && song != null) RadioText("♪ $song", 13, Ink) else RadioText(station.about.ifEmpty { station.country }, 13, Quiet)
            }
        }
        Box(Modifier.touch(CircleShape) { Radio.star(station) }.size(48.dp), contentAlignment = Alignment.Center) { RadioText(if (starred) "★" else "☆", 22, if (starred) Star else Quiet) }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(Modifier.touch(CircleShape, onClick).background(if (on) Ink else Color.White.copy(alpha = .08f), CircleShape).padding(horizontal = 16.dp, vertical = 9.dp)) {
        RadioText(label, 14, if (on) Color(0xFF171718) else Ink, bold = on)
    }
}

/** For finger, mouse and remote alike; the remote sees where it is. */
@Composable
private fun Modifier.touch(shape: Shape, onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.clip(shape).border(2.dp, if (focused) Color.White else Color.Transparent, shape)
        .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
}
