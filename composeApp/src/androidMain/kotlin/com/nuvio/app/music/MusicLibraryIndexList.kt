package com.nuvio.app.music

import androidx.compose.foundation.clickable
import kotlin.math.roundToInt
import kotlin.math.exp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.background
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** One row of the Artists or Albums list: a cover, a name, a line under it and, when it has songs, a menu. */
internal data class LibIndexRow(
    val key: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    /** Artists have round pictures, albums rounded squares. */
    val round: Boolean,
    val onClick: () -> Unit,
    /** The songs the row's menu plays; empty hides the menu. */
    val songs: List<Song> = emptyList(),
)

/** The letter a title is filed under on the rail: A to Z, ignoring accents, or '#' for anything else. */
internal fun libIndexLetter(title: String): Char {
    val first = java.text.Normalizer.normalize(title.trim(), java.text.Normalizer.Form.NFD)
        .firstOrNull { it.isLetterOrDigit() } ?: return '#'
    val upper = first.uppercaseChar()
    return if (upper in 'A'..'Z') upper else '#'
}

/** Where each letter first appears in [titles], which are expected in the order they are listed. */
internal fun libIndexFirstPositions(titles: List<String>): Map<Char, Int> {
    val out = LinkedHashMap<Char, Int>()
    titles.forEachIndexed { index, title -> out.putIfAbsent(libIndexLetter(title), index) }
    return out
}

/**
 * The position a letter on the rail jumps to: its own first row, or the first row of the next letter that has one, or
 * the last row when no later letter does.
 */
internal fun libIndexTarget(letter: Char, rail: List<Char>, first: Map<Char, Int>, lastIndex: Int): Int {
    first[letter]?.let { return it }
    val from = rail.indexOf(letter).takeIf { it >= 0 } ?: return 0
    for (i in from + 1 until rail.size) first[rail[i]]?.let { return it }
    return lastIndex.coerceAtLeast(0)
}

private val IndexRail: List<Char> = ('A'..'Z').toList() + '#'

/**
 * Artists and Albums, the way a long library is easiest to scan: one row each in alphabetical order with the cover on
 * the left, a menu on the right and a letter rail down the edge to jump along it. The page takes the colour of the row
 * at the top, and it glides as the list moves.
 */
@Composable
internal fun LibIndexList(
    rows: List<LibIndexRow>,
    onPlay: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val first = remember(rows) { libIndexFirstPositions(rows.map { it.title }) }
    val washUrl by remember(rows) {
        derivedStateOf { rows.getOrNull(listState.firstVisibleItemIndex)?.artworkUrl }
    }
    // the page's colour and the rows ease in at the top edge instead of starting on a hard line under the filters
    Box(modifier.fillMaxSize().musicEdgeFade(top = 40.dp).songWash(washUrl)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = 8.dp,
                bottom = 12.dp + LocalMusicListBottomInset.current
            )
        ) {
            itemsIndexed(rows, key = { _, row -> row.key }) { _, row ->
                LibIndexRowItem(row = row, onPlay = onPlay)
            }
        }
        if (rows.size > 12) {
            LibLetterRail(
                letters = IndexRail,
                present = first.keys,
                onPick = { letter ->
                    val target = libIndexTarget(letter, IndexRail, first, rows.lastIndex)
                    scope.launch { listState.scrollToItem(target) }
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 4.dp, top = 24.dp, bottom = 24.dp + LocalMusicListBottomInset.current)
            )
        }
    }
}

@Composable
private fun LibIndexRowItem(row: LibIndexRow, onPlay: (List<Song>, Int) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .semantics { role = Role.Button }
            .clickable(onClick = row.onClick)
            .padding(start = 18.dp, end = 22.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MusicArtwork(
            url = row.artworkUrl,
            modifier = Modifier.size(64.dp),
            cornerRadius = if (row.round) 32.dp else 14.dp,
            iconSize = 24.dp,
            artworkPx = 240
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = row.title,
                color = MusicPalette.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = row.subtitle,
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (row.songs.isNotEmpty()) {
            Box {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .semantics { role = Role.Button }
                        .clickable { menuOpen = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.MoreHoriz,
                        contentDescription = stringResource(Res.string.music_shell_more),
                        tint = MusicPalette.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.action_play)) },
                        onClick = {
                            menuOpen = false
                            onPlay(row.songs, 0)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.music_detail_shuffle)) },
                        onClick = {
                            menuOpen = false
                            onPlay(row.songs.shuffled(), 0)
                        }
                    )
                }
            }
        }
    }
}

/**
 * The letters down the right edge of a long list. Touch or drag along them to jump through it: the letters under your
 * finger swell and slide out to meet it, like a lens, the others ease back, and a bubble with the letter follows your
 * finger and pops away when you let go. A letter with no rows is dim, and a tick marks each letter you pass.
 */
@Composable
internal fun LibLetterRail(
    letters: List<Char>,
    present: Set<Char>,
    onPick: (Char) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val haptics = rememberMusicHaptics()
    var touchY by remember { mutableFloatStateOf(-1f) }
    var heightPx by remember { mutableIntStateOf(1) }
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    val touching = touchY >= 0f
    val engage by animateFloatAsState(
        targetValue = if (touching) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 420f),
        label = "letterRailEngage"
    )
    val bubbleLetter = activeLetter
    Box(
        modifier
            .width(28.dp)
            .onSizeChanged { heightPx = it.height.coerceAtLeast(1) }
            .semantics {
                if (description != null) contentDescription = description
                // TalkBack can't drag along the strip, so each letter that has rows is an action
                customActions = letters.filter { it in present }.map { letter ->
                    CustomAccessibilityAction(letter.toString()) { onPick(letter); true }
                }
            }
            .pointerInput(letters) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun pick(y: Float) {
                        touchY = y
                        val slot = (y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex)
                        val letter = letters[slot]
                        if (letter != activeLetter) {
                            activeLetter = letter
                            haptics.play(MusicHapticCue.TAP)
                            onPick(letter)
                        }
                    }
                    down.consume()
                    pick(down.position.y)
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (change.pressed) pick(change.position.y)
                    } while (change.pressed)
                    touchY = -1f
                    activeLetter = null
                }
            }
    ) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            letters.forEachIndexed { index, letter ->
                val here = letter in present
                Text(
                    text = letter.toString().lowercase(),
                    color = if (here) MusicPalette.textSecondary else MusicPalette.textMuted.copy(alpha = 0.4f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.graphicsLayer {
                        // how near this letter is to the finger, in letters; the lens falls off over about two of them
                        val slot = if (touchY >= 0f) touchY / heightPx * letters.size - 0.5f else -100f
                        val d = slot - index
                        val lens = engage * exp(-(d * d) / (2f * 1.7f * 1.7f))
                        val s = 1f + 1.15f * lens
                        scaleX = s
                        scaleY = s
                        translationX = -22.dp.toPx() * lens
                    }
                )
            }
        }
        AnimatedVisibility(
            visible = touching && bubbleLetter != null,
            enter = scaleIn(spring(dampingRatio = 0.6f, stiffness = 500f), initialScale = 0.4f) + fadeIn(),
            exit = scaleOut(tween(140), targetScale = 0.5f) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset {
                    val bubble = 64.dp.roundToPx()
                    val y = (touchY.coerceAtLeast(0f) - bubble / 2f)
                        .coerceIn(0f, (heightPx - bubble).toFloat().coerceAtLeast(0f))
                    IntOffset(-(56.dp.roundToPx()), y.roundToInt())
                }
        ) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(musicCorner(20.dp)))
                    .background(MusicPalette.accent),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = (bubbleLetter ?: ' ').toString(),
                    color = MusicPalette.background,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}
