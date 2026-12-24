package com.nuvio.app.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/*
 * The wide Library's pages: the cover grids, the two-column Songs list with its letter strip, and the
 * Liked, Downloads and Imported pages. They are the phone Library's components arranged for a wider
 * window, with a focus ring on every control so a remote can drive them.
 */

internal enum class WideTileKind { NORMAL, LIKED, NEW, ROUND, LOADING }

internal data class WideGridItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String? = null,
    val kind: WideTileKind = WideTileKind.NORMAL,
    val onClick: () -> Unit,
    /** Press and hold; a playlist you made uses it to offer deleting. */
    val onLongClick: (() -> Unit)? = null,
)

private val WideSongLetters: List<Char> = ('A'..'Z').toList() + '#'

private fun wideLetterOf(song: Song): Char =
    song.title.trim().firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'

/** Mockup tokens for the Imported page that the shared palette has no name for. */
private val WideImportChipFill = Color(0xFF26262A)
private val WideImportWarn = Color(0xFFFFCF9A)

/**
 * A grid of covers: tiles at least 150 dp wide, as many columns as fit, centred, with the focused
 * tile lifted and ringed.
 */
@Composable
internal fun MusicWideGrid(tiles: List<WideGridItem>) {
    MusicWideCentered(MusicWideGridMaxWidth) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(MusicWideTileMinWidth),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(tiles, key = { it.key }) { tile -> WideTile(tile) }
        }
    }
}

@Composable
private fun WideTile(item: WideGridItem, modifier: Modifier = Modifier) {
    if (item.kind == WideTileKind.LOADING) {
        // a quiet placeholder while the YouTube Music playlists are still coming
        MusicTileSkeleton(modifier)
        return
    }
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.03f else 1f,
        animationSpec = motionTween<Float>(140),
        label = "wideTileScale"
    )
    val shape = RoundedCornerShape(MusicWideCoverCorner)
    Column(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(if (focused) MusicPalette.surfaceFocused else Color.Transparent)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(onClick = item.onClick, onLongClick = item.onLongClick)
            .padding(4.dp)
    ) {
        val coverModifier = Modifier.fillMaxWidth().aspectRatio(1f)
        when (item.kind) {
            WideTileKind.LIKED -> Box(
                coverModifier
                    .clip(shape)
                    .background(
                        Brush.linearGradient(listOf(Color(0xFF4C90F1), Color(0xFF9E6CE5)))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Favorite,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
            WideTileKind.NEW -> Box(
                coverModifier
                    .clip(shape)
                    .background(MusicPalette.surfaceRaised),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(36.dp)
                )
            }
            WideTileKind.LOADING -> Unit
            WideTileKind.ROUND -> MusicArtwork(
                url = item.artworkUrl,
                modifier = coverModifier,
                cornerRadius = 500.dp,
                iconSize = 36.dp,
                artworkPx = 480
            )
            WideTileKind.NORMAL -> MusicArtwork(
                url = item.artworkUrl,
                modifier = coverModifier,
                cornerRadius = MusicWideCoverCorner,
                iconSize = 36.dp,
                artworkPx = 480
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = item.title,
            color = MusicPalette.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.375).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (item.kind == WideTileKind.ROUND) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
        Text(
            text = item.subtitle,
            color = MusicPalette.textMuted,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (item.kind == WideTileKind.ROUND) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)
        )
    }
}

/** One song in a list: a rounded cover, bold title, muted artist and a wave while it plays. */
@Composable
private fun WideSongRow(
    song: Song,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(14.dp))
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(if (focused) MusicPalette.surfaceFocused else Color.Transparent)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        MusicArtwork(
            url = song.thumbnailUrl,
            modifier = Modifier.size(50.dp),
            cornerRadius = 12.dp,
            iconSize = 22.dp
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = if (isCurrent) MusicPalette.accent else MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist.withoutChannelHandles(),
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isCurrent) {
            Icon(
                Icons.Default.GraphicEq,
                contentDescription = null,
                tint = if (isPlaying) MusicPalette.accent else MusicPalette.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Liked songs: a header with Play and Shuffle, then one column of songs. */
@Composable
internal fun MusicWideLikedPage(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    backFocus: FocusRequester,
    onBack: () -> Unit,
    onPlayAt: (Int) -> Unit,
    onShuffle: () -> Unit,
) {
    MusicWideCentered(MusicWideListMaxWidth) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "liked-head") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                    MusicWideSubPageHeader(
                        title = stringResource(Res.string.music_lib_liked),
                        subtitle = musicWideSongCount(songs.size),
                        onBack = onBack,
                        backFocus = backFocus
                    )
                    Spacer(Modifier.height(14.dp))
                    if (songs.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            MusicWideActionPill(
                                label = stringResource(Res.string.action_play),
                                icon = Icons.Default.PlayArrow,
                                primary = true,
                                onClick = { onPlayAt(0) }
                            )
                            MusicWideActionPill(
                                label = stringResource(Res.string.music_lib_shuffle),
                                icon = Icons.Default.Shuffle,
                                primary = false,
                                onClick = onShuffle
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
            if (songs.isEmpty()) {
                item(key = "liked-empty") {
                    Text(
                        text = stringResource(Res.string.music_lib_empty_liked),
                        color = MusicPalette.textSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)
                    )
                }
            } else {
                items(songs.size, key = { "liked:${songs[it].videoId}#$it" }) { index ->
                    val song = songs[index]
                    WideSongRow(
                        song = song,
                        isCurrent = currentId == song.videoId,
                        isPlaying = isPlaying && currentId == song.videoId,
                        onClick = { onPlayAt(index) },
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * Every song A to Z in two columns (one on a narrow window), with a strip of letters down the edge
 * to jump by touch. The strip is for pointers; a remote scrolls the list itself.
 */
@Composable
internal fun MusicWideSongsPage(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
) {
    if (songs.isEmpty()) {
        MusicWideCentered(MusicWideListMaxWidth) {
            MusicWideEmpty(stringResource(Res.string.music_lib_empty_songs))
        }
        return
    }
    val sortKey by MusicSettings.librarySongSort.collectAsState()
    val descending by MusicSettings.librarySongSortDesc.collectAsState()
    val sort = LibrarySongSort.fromKey(sortKey)
    var sortOpen by remember { mutableStateOf(false) }
    val sorted = remember(songs, sort, descending) { sortLibrarySongs(songs, sort, descending) }
    val letterSort = sort.groupsByLetter
    val flat: List<Any> = remember(sorted, sort, descending) {
        if (!letterSort) {
            sorted
        } else {
            val grouped = sorted.groupBy { librarySongLetter(it, sort) }
            buildList {
                (if (descending) WideSongLetters.reversed() else WideSongLetters).forEach { letter ->
                    val group = grouped[letter] ?: return@forEach
                    add(letter)
                    addAll(group)
                }
            }
        }
    }
    // Item 0 of the grid is the Shuffle row, so every header sits one place later.
    val headerIndex = remember(flat) {
        buildMap { flat.forEachIndexed { i, item -> if (item is Char) put(item, i + 1) } }
    }
    val sortedIndex = remember(sorted) { sorted.withIndex().associate { it.value.videoId to it.index } }

    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var stripHeight by remember { mutableStateOf(1f) }
    // The big letter bubble shown while the strip is touched or dragged.
    var bubble by remember { mutableStateOf<Char?>(null) }
    val jumpLabel = stringResource(Res.string.music_lib_jump_to_letter)

    fun jumpTo(y: Float) {
        val slot = (y / stripHeight * WideSongLetters.size).toInt().coerceIn(0, WideSongLetters.lastIndex)
        val letter = WideSongLetters.drop(slot).firstOrNull { headerIndex.containsKey(it) }
            ?: WideSongLetters.take(slot + 1).lastOrNull { headerIndex.containsKey(it) }
            ?: return
        bubble = letter
        scope.launch { gridState.scrollToItem(headerIndex.getValue(letter)) }
    }

    if (sortOpen) {
        SongSortSheet(
            sort = sort,
            descending = descending,
            onPick = { picked, desc -> MusicSettings.setLibrarySongSort(picked.key, desc) },
            onDismiss = { sortOpen = false },
        )
    }
    MusicWideCentered(MusicWideSongsMaxWidth) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = if (maxWidth >= 640.dp) 2 else 1
            Box(Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = if (letterSort) 40.dp else 14.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "songs-actions", span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            MusicWideActionPill(
                                label = stringResource(Res.string.music_lib_shuffle_all),
                                icon = Icons.Default.Shuffle,
                                primary = true,
                                onClick = { onPlay(sorted.shuffled(), 0) }
                            )
                            MusicWideActionPill(
                                label = stringResource(Res.string.music_lib_sort_label, stringResource(sort.labelRes)),
                                icon = Icons.Default.SwapVert,
                                primary = false,
                                onClick = { sortOpen = true }
                            )
                        }
                    }
                    items(
                        flat,
                        key = { item -> if (item is Char) "h$item" else "s${(item as Song).videoId}" },
                        span = { item ->
                            if (item is Char) GridItemSpan(maxLineSpan) else GridItemSpan(1)
                        }
                    ) { item ->
                        if (item is Char) {
                            Text(
                                text = item.toString(),
                                color = MusicPalette.textMuted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.9.sp,
                                modifier = Modifier.padding(start = 18.dp, top = 16.dp, bottom = 6.dp)
                            )
                        } else {
                            val song = item as Song
                            WideSongRow(
                                song = song,
                                isCurrent = currentId == song.videoId,
                                isPlaying = isPlaying && currentId == song.videoId,
                                onClick = { onPlay(sorted, sortedIndex[song.videoId] ?: 0) }
                            )
                        }
                    }
                }
                if (letterSort) {
                    Column(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight(0.82f)
                            .width(28.dp)
                            .onSizeChanged { stripHeight = it.height.toFloat().coerceAtLeast(1f) }
                            .semantics {
                                contentDescription = jumpLabel
                                // TalkBack can't drag along the strip, so each letter that has songs is an action.
                                customActions = WideSongLetters.filter { headerIndex.containsKey(it) }.map { letter ->
                                    CustomAccessibilityAction(letter.toString()) {
                                        scope.launch { gridState.scrollToItem(headerIndex.getValue(letter)) }
                                        true
                                    }
                                }
                            }
                            .pointerInput(headerIndex) {
                                detectTapGestures(
                                    onPress = { offset ->
                                        jumpTo(offset.y)
                                        tryAwaitRelease()
                                        bubble = null
                                    }
                                )
                            }
                            .pointerInput(headerIndex) {
                                detectVerticalDragGestures(
                                    onDragStart = { offset -> jumpTo(offset.y) },
                                    onDragEnd = { bubble = null },
                                    onDragCancel = { bubble = null }
                                ) { change, _ -> jumpTo(change.position.y) }
                            },
                        verticalArrangement = Arrangement.SpaceEvenly,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        WideSongLetters.forEach { letter ->
                            Text(
                                text = letter.toString(),
                                color = if (headerIndex.containsKey(letter)) {
                                    MusicPalette.textSecondary
                                } else {
                                    MusicPalette.textMuted.copy(alpha = 0.45f)
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                bubble?.let { letter ->
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 44.dp)
                            .size(64.dp)
                            .clip(RoundedCornerShape(musicCorner(20.dp)))
                            .background(MusicPalette.accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = letter.toString(),
                            color = MusicPalette.background,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Cached songs: the recent songs that are whole in the cache and are not downloads. Two columns when
 * the window allows, one on a narrow one; no sort, as on the phone.
 */
@Composable
internal fun MusicWideCachedPage(
    songs: List<Song>,
    currentId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
) {
    if (songs.isEmpty()) {
        MusicWideCentered(MusicWideListMaxWidth) {
            MusicWideEmpty(stringResource(Res.string.music_lib_empty_cached))
        }
        return
    }
    MusicWideCentered(MusicWideSongsMaxWidth) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(300.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(songs.indices.toList(), key = { "cached:${songs[it].videoId}#$it" }) { index ->
                val song = songs[index]
                WideSongRow(
                    song = song,
                    isCurrent = currentId == song.videoId,
                    isPlaying = isPlaying && currentId == song.videoId,
                    onClick = { onPlay(songs, index) }
                )
            }
        }
    }
}

/** The Downloads page: the whole downloads manager, in the Library, with no page of its own to open. */
@Composable
internal fun MusicWideDownloadsPage(onPlay: (List<Song>, Int) -> Unit) {
    MusicWideCentered(MusicWideListMaxWidth) {
        MusicDownloadsScreen(onClose = {}, onPlay = onPlay, embedded = true)
    }
}

/**
 * The Imported page: a card for each import that is matching songs now (with progress and a Cancel
 * pill), then one flat card per imported playlist, and an Add another pill at the end.
 */
@Composable
internal fun MusicWideImportedPage(
    playlists: List<StoredPlaylist>,
    running: List<RunningImport>,
    backFocus: FocusRequester,
    onCancelImport: (String) -> Unit,
    onBack: () -> Unit,
    onOpen: (StoredPlaylist) -> Unit,
    onDelete: (StoredPlaylist) -> Unit,
    onAddMusic: () -> Unit,
) {
    // Cards slide and fade as imports start and finish, at the chosen Music animation speed.
    val fadeSpec = motionTween<Float>(220)
    val placeSpec = motionSpring<IntOffset>(dampingRatio = 1f, stiffness = 400f)
    MusicWideCentered(MusicWideListMaxWidth) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
        ) {
            item(key = "imported-head") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                    MusicWideSubPageHeader(
                        title = stringResource(Res.string.music_lib_imported),
                        subtitle = stringResource(Res.string.music_lib_imported_count, playlists.size),
                        onBack = onBack,
                        backFocus = backFocus
                    )
                }
            }
            items(running, key = { r -> "imported-running:${r.id}" }) { item ->
                WideRunningImportCard(
                    item = item,
                    onCancel = { onCancelImport(item.id) },
                    modifier = Modifier
                        .animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec)
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp)
                )
            }
            items(playlists, key = { p -> "imported-row:${p.id}" }) { playlist ->
                WideImportedPlaylistCard(
                    playlist = playlist,
                    onClick = { onOpen(playlist) },
                    onLongClick = { onDelete(playlist) },
                    modifier = Modifier
                        .animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec)
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp)
                )
            }
            item(key = "imported-add") {
                Box(Modifier.padding(start = 18.dp, top = 18.dp)) {
                    MusicWideActionPill(
                        label = stringResource(Res.string.music_lib_add_another),
                        icon = Icons.Default.Add,
                        primary = true,
                        onClick = onAddMusic
                    )
                }
            }
        }
    }
}

/** An import that is matching songs now: how far it has got, and a Cancel pill. */
@Composable
private fun WideRunningImportCard(
    item: RunningImport,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = item.name.ifBlank { stringResource(Res.string.music_imported_unnamed) }
    val fraction by animateFloatAsState(
        targetValue = item.fraction,
        animationSpec = motionTween<Float>(240),
        label = "wideImportProgress"
    )
    val status = if (item.total > 0) {
        stringResource(Res.string.music_imported_matching_progress, item.done, item.total)
    } else {
        stringResource(Res.string.music_imported_reading)
    }
    val percentText = stringResource(
        Res.string.music_imported_progress_desc,
        (item.fraction * 100f).roundToInt()
    )
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(24.dp)))
            .background(MusicPalette.surface)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_imported_running_label).uppercase(),
            color = MusicPalette.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.84.sp
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.music_imported_running_title, name, item.source),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = status,
            color = MusicPalette.textSecondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Box(
            Modifier
                .padding(top = 14.dp, bottom = 12.dp)
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.18f))
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(item.fraction, 0f..1f)
                    stateDescription = percentText
                }
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .background(MusicPalette.accent)
            )
        }
        var focused by remember { mutableStateOf(false) }
        val cancelDescription = stringResource(Res.string.music_imported_cancel_desc, name)
        Box(
            Modifier
                .heightIn(min = 44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (item.cancelling) 0.07f else 0.14f))
                .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
                .semantics {
                    role = Role.Button
                    contentDescription = cancelDescription
                }
                .onFocusChanged { focused = it.isFocused }
                .clickable(enabled = !item.cancelling, onClick = onCancel)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (item.cancelling) {
                    stringResource(Res.string.music_imported_stopping)
                } else {
                    stringResource(Res.string.music_imported_cancel)
                },
                color = if (item.cancelling) MusicPalette.textMuted else MusicPalette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** A source chip, the playlist name, and how many songs matched and how many were not found. */
@Composable
private fun WideImportedPlaylistCard(
    playlist: StoredPlaylist,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(26.dp))
    val chip = playlist.sourceChipLabel(stringResource(Res.string.music_imported_source_fallback))
    val summary = playlist.importSummary()?.takeIf { it.total > 0 }
    val meta: String
    val needsLook: Boolean
    if (summary != null) {
        val parts = buildList {
            add(stringResource(Res.string.music_imported_matched, summary.matched, summary.total))
            if (summary.hasMisses) add(stringResource(Res.string.music_imported_not_found, summary.notFound))
            if (summary.stopped) add(stringResource(Res.string.music_imported_stopped_early))
        }
        meta = parts.joinToString(" · ")
        needsLook = summary.hasMisses || summary.stopped
    } else {
        // Saved before counts were recorded: all that is known is how many songs it holds.
        meta = musicWideSongCount(playlist.songs.size)
        needsLook = false
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (focused) MusicPalette.surfaceFocused else MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MusicArtwork(
            url = playlist.songs.firstOrNull()?.thumbnailUrl,
            modifier = Modifier.size(64.dp),
            cornerRadius = 16.dp,
            iconSize = 26.dp
        )
        Column(Modifier.weight(1f)) {
            Box(
                Modifier
                    .padding(bottom = 4.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(WideImportChipFill)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = chip,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = playlist.name,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = meta,
                color = if (needsLook) WideImportWarn else MusicPalette.textSecondary,
                fontSize = 13.sp,
                fontWeight = if (needsLook) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}
