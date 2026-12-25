package com.nuvio.tv.music

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.nuvio.tv.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Mood tiles fetch their cover two at a time; the repository caches the shelves. */
private val moodCoverGate = Semaphore(2)

@Composable
internal fun MusicExploreScreen(
    state: MusicExploreState,
    onMoodClick: (MoodGenre) -> Unit,
    onMoodBack: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    onPlayShelfItem: (HomeShelf, Int) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selected = state.selected
    if (selected == null) {
        val hasAnything = state.sections.isNotEmpty() ||
            state.releases.isNotEmpty() || state.charts.isNotEmpty()
        when {
            state.loading && !hasAnything -> MusicLoading(modifier.fillMaxSize())
            state.error != null && !hasAnything ->
                MusicErrorState(state.error, onRetry, modifier)
            !hasAnything -> MusicEmptyState(
                title = stringResource(R.string.music_p2_nothing_to_explore),
                message = stringResource(R.string.music_p2_service_no_moods),
                modifier = modifier
            )
            else -> ExploreStage(
                state = state,
                onMoodClick = onMoodClick,
                onShelfItemClick = onShelfItemClick,
                modifier = modifier
            )
        }
    } else {
        MoodDetail(
            state = state,
            onBack = onMoodBack,
            onRetry = { selected?.let(onMoodClick) },
            onShelfItemClick = onShelfItemClick,
            modifier = modifier
        )
    }
}

/**
 * Explore as the mockup draws it: a title, one row of mood tiles, the charts as numbered
 * covers, then the new releases.
 */
@Composable
private fun ExploreStage(
    state: MusicExploreState,
    onMoodClick: (MoodGenre) -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var washSeed by remember { mutableStateOf<String?>(null) }
    StageWashEffect(state.sections.size) { washSeed }
    val moodsLabel = stringResource(R.string.music_stage_moods_genres)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .stageFadeMask(top = 14.mpx),
        contentPadding = PaddingValues(top = 26.mpx, bottom = 80.mpx)
    ) {
        item(key = "explore-header") {
            StagePageHeader(
                title = stringResource(R.string.music_tab_explore),
                subtitle = stringResource(R.string.music_stage_explore_sub)
            )
        }
        itemsIndexed(
            items = state.sections,
            key = { index, section -> "mood-section#${section.title}#$index" }
        ) { _, section ->
            Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
                StageRowLabel(title = section.title.ifBlank { moodsLabel })
                StageCardsRow(topPadding = 28.mpx, bottomPadding = 26.mpx, bleed = 44.mpx) {
                    itemsIndexed(
                        items = section.items,
                        key = { index, mood -> "${mood.browseId}#${mood.params}#$index" }
                    ) { _, mood ->
                        MoodTile(
                            mood = mood,
                            onFocus = { washSeed = it ?: mood.title },
                            onClick = { onMoodClick(mood) }
                        )
                    }
                }
            }
        }
        itemsIndexed(
            items = state.charts,
            key = { index, shelf -> "chart#${shelf.title}#$index" }
        ) { _, shelf ->
            Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
                StageRowLabel(
                    title = shelf.title,
                    subtitle = shelf.subtitle.withoutMusicServiceBrand().ifBlank { null }
                )
                StageCardsRow(topPadding = 28.mpx, bottomPadding = 26.mpx, bleed = 44.mpx) {
                    itemsIndexed(
                        items = shelf.items.take(20),
                        key = { index, item -> "${item.videoId ?: item.browseId ?: item.title}#$index" }
                    ) { index, item ->
                        StageRankCard(
                            rank = index + 1,
                            title = item.title,
                            subtitle = item.subtitle,
                            artUrl = item.thumbnailUrl,
                            menuItem = item,
                            onFocus = { washSeed = item.thumbnailUrl },
                            onClick = { onShelfItemClick(shelf, index) }
                        )
                    }
                }
            }
        }
        itemsIndexed(
            items = state.releases,
            key = { index, shelf -> "release#${shelf.title}#$index" }
        ) { _, shelf ->
            StageRow(shelf.title, shelf.subtitle.withoutMusicServiceBrand().ifBlank { null }) {
                itemsIndexed(
                    items = shelf.items,
                    key = { index, item -> "${item.videoId ?: item.browseId ?: item.title}#$index" }
                ) { index, item ->
                    StageCard(
                        title = item.title,
                        subtitle = item.subtitle,
                        artUrl = item.thumbnailUrl,
                        wide = item.isVideo,
                        menuItem = item,
                        onFocus = { washSeed = item.thumbnailUrl },
                        onClick = { onShelfItemClick(shelf, index) }
                    )
                }
            }
        }
        if (state.extrasLoading && state.releases.isEmpty() && state.charts.isEmpty()) {
            item(key = "explore-extras-loading") {
                Text(
                    text = stringResource(R.string.music_explore_loading),
                    color = StageInk3,
                    fontSize = 24.msp,
                    modifier = Modifier.padding(horizontal = StageFrameX + 4.mpx)
                )
            }
        }
    }
}

/** A chart entry: a big outlined rank number with the cover laid over its right edge. */
@Composable
internal fun StageRankCard(
    rank: Int,
    title: String,
    subtitle: String,
    artUrl: String?,
    onFocus: () -> Unit,
    menuItem: com.music.bitchord.data.model.ShelfItem? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val self = remember { FocusRequester() }
    val menuHost = LocalStageCardMenu.current
    val onHold: (() -> Unit)? = if (menuHost != null && menuItem != null) {
        {
            menuHost(
                StageCardMenuRequest(
                    title = title,
                    subtitle = subtitle,
                    shelfItem = menuItem,
                    song = null,
                    onOpen = onClick,
                    restoreFocus = { runCatching { self.requestFocus() } }
                )
            )
        }
    } else {
        null
    }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "stageRankScale")
    val outline = with(LocalDensity.current) { 4.mpx.toPx() }
    val corner = 16.mpx
    Column(
        Modifier
            .width(340.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .focusRequester(self)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .musicHoldOk(onHold, onClick = onClick)
    ) {
        Box(Modifier.fillMaxWidth().height(200.mpx)) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .width(140.mpx)
                    .height(170.mpx),
                contentAlignment = Alignment.BottomEnd
            ) {
                Text(
                    text = rank.toString(),
                    softWrap = false,
                    maxLines = 1,
                    modifier = Modifier.wrapContentWidth(Alignment.End, unbounded = true),
                    style = TextStyle(
                        color = StageInk3,
                        fontSize = 190.msp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-11).msp,
                        drawStyle = Stroke(width = outline)
                    )
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 124.mpx)
                    .size(200.mpx)
                    .stageFocusRing(focused, corner)
                    .clip(RoundedCornerShape(corner))
            ) {
                MusicArtwork(
                    url = artUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = corner
                )
            }
        }
        Column(Modifier.padding(start = 124.mpx, top = 12.mpx)) {
            Text(
                text = title,
                color = StageInk,
                fontSize = 26.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = !focused,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.width(210.mpx).stageMarquee(focused)
            )
            val sub = subtitle.withoutMusicServiceBrand()
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = StageInk2,
                    fontSize = 23.msp,
                    maxLines = 1,
                    softWrap = !focused,
                    overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                    modifier = Modifier.width(210.mpx).stageMarquee(focused)
                )
            }
        }
    }
}

/** A mood or genre: a tinted tile with a tilted cover in the corner and the name below it. */
@Composable
private fun MoodTile(
    mood: MoodGenre,
    onFocus: (String?) -> Unit,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var coverUrl by remember(mood.browseId, mood.params) {
        mutableStateOf(
            mood.thumbnailUrl ?: MusicMoodCovers.get(context, mood.browseId, mood.params)
        )
    }
    LaunchedEffect(mood.browseId, mood.params) {
        if (coverUrl != null) return@LaunchedEffect
        val url = withContext(Dispatchers.IO) {
            moodCoverGate.withPermit {
                runCatching {
                    YtMusicRepository.moodGenreArtwork(mood.browseId, mood.params).getOrNull()
                }.getOrNull()
            }
        }
        if (url != null) {
            coverUrl = url
            MusicMoodCovers.put(context, mood.browseId, mood.params, url)
        }
    }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "moodTileScale")
    val base = mood.stripeColor?.let { Color(it) } ?: MusicPalette.accentPurple
    // YouTube's stripe colours range from near-black to pale yellow. Keep each tile its own hue,
    // but pull the whole set toward ink so the title can stay white.
    val light = lerp(base, MusicPalette.background, 0.40f)
    val dark = lerp(base, MusicPalette.background, 0.62f)
    val shape = RoundedCornerShape(20.mpx)
    Box(
        Modifier
            .width(300.mpx)
            .height(170.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus(coverUrl)
            }
            .clickable(onClick = onClick)
            .stageFocusRing(focused, 20.mpx)
            .clip(shape)
            .background(Brush.linearGradient(listOf(light, dark)))
    ) {
        coverUrl?.let { url ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 26.mpx, y = (-26).mpx)
                    .size(130.mpx)
                    .graphicsLayer { rotationZ = 12f }
            ) {
                MusicArtwork(
                    url = url,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 18.mpx,
                    iconSize = 40.mpx
                )
            }
        }
        Text(
            text = mood.title,
            color = Color.White,
            fontFamily = MusicDisplay,
            fontSize = 34.msp,
            lineHeight = 36.msp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 22.mpx, end = 22.mpx, bottom = 18.mpx)
        )
    }
}

@Composable
private fun MoodDetail(
    state: MusicExploreState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onShelfItemClick: (HomeShelf, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val mood = state.selected ?: return
    val backFocus = remember { FocusRequester() }
    var washSeed by remember(mood.browseId) { mutableStateOf<String?>(null) }
    StageWashEffect(mood.browseId) { washSeed }
    LaunchedEffect(mood.browseId) {
        runCatching { backFocus.requestFocus() }
    }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .stageFadeMask(top = 14.mpx),
        contentPadding = PaddingValues(top = 26.mpx, bottom = 80.mpx)
    ) {
        item(key = "mood-header") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = StageFrameX, end = StageFrameX, top = 6.mpx, bottom = 20.mpx),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.mpx)
            ) {
                var focused by remember { mutableStateOf(false) }
                val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(140), label = "moodBackScale")
                Box(
                    Modifier
                        .size(64.mpx)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .stageRaised(focused, CircleShape)
                        .focusRequester(backFocus)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.music_p2_back),
                        tint = if (focused) StageFocusInk else StageInk,
                        modifier = Modifier.size(32.mpx)
                    )
                }
                Text(
                    text = mood.title,
                    color = StageInk,
                    fontFamily = MusicDisplay,
                    fontSize = 52.msp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        when {
            state.selectedLoading -> item(key = "mood-loading") {
                Box(Modifier.fillMaxWidth().height(220.mpx * 2), contentAlignment = Alignment.Center) {
                    MusicLoading(Modifier.fillMaxSize())
                }
            }
            state.selectedError != null -> item(key = "mood-error") {
                MusicErrorState(
                    message = state.selectedError,
                    onRetry = onRetry,
                    modifier = Modifier.height(260.mpx * 2)
                )
            }
            else -> itemsIndexed(
                items = state.selectedShelves,
                key = { index, shelf -> "${shelf.title}#$index" }
            ) { _, shelf ->
                StageRow(shelf.title, shelf.subtitle.withoutMusicServiceBrand().ifBlank { null }) {
                    itemsIndexed(
                        items = shelf.items,
                        key = { index, item -> "${item.videoId ?: item.browseId ?: item.title}#$index" }
                    ) { index, item ->
                        StageCard(
                            title = item.title,
                            subtitle = item.subtitle,
                            artUrl = item.thumbnailUrl,
                            wide = item.isVideo,
                            menuItem = item,
                            onFocus = { washSeed = item.thumbnailUrl },
                            onClick = { onShelfItemClick(shelf, index) }
                        )
                    }
                }
            }
        }
    }
}
