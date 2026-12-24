package com.nuvio.app.music

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private val HomeListRowHeight = 72.dp

/** The id of the song that is playing now, or null. Only changes when the song does, not every second. */
@Composable
internal fun rememberCurrentVideoId(): String? {
    val flow = remember { MusicPlayer.state.map { it.song?.videoId }.distinctUntilChanged() }
    val id by flow.collectAsState(initial = MusicPlayer.state.value.song?.videoId)
    return id
}

/**
 * The paged three-row list: three rows to a page (cover, title, artist, a three-dots button) with the
 * next page peeking in from the right. With [ranked] each row carries its rank, 1 to 3 on the first
 * page and 4 to 6 on the next.
 */
@Composable
internal fun HomePagedList(
    items: List<MusicHomeCardItem>,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    ranked: Boolean = false,
) {
    val pages = remember(items) { musicHomePages(items) }
    if (pages.isEmpty()) return
    val currentId = rememberCurrentVideoId()
    val screenWidth = LocalConfiguration.current.screenWidthDp
    // a sideways phone shows the next page beside this one instead of one very wide column
    val pageWidth = (screenWidth - 18 - 44).dp.coerceAtMost(420.dp)
    val pagerState = rememberPagerState(pageCount = { pages.size })
    HorizontalPager(
        state = pagerState,
        modifier = modifier
            .fillMaxWidth()
            .height(HomeListRowHeight * MusicHomePageRows),
        contentPadding = PaddingValues(horizontal = HomeSideInset),
        pageSize = PageSize.Fixed(pageWidth),
        pageSpacing = 12.dp,
        verticalAlignment = Alignment.Top,
        key = { pages[it].firstRank },
    ) { pageIndex ->
        val page = pages[pageIndex]
        Column(Modifier.width(pageWidth)) {
            page.items.forEachIndexed { indexInPage, item ->
                val index = (page.firstRank - 1) + indexInPage
                HomeListRow(
                    item = item,
                    rank = if (ranked) page.rankOf(indexInPage) else null,
                    playing = item.song != null && item.song.videoId == currentId,
                    onClick = { onClick(index) },
                )
            }
        }
    }
}

/** One row: [rank] (ranking lists), a 64 dp cover, title and artist, and the three-dots menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeListRow(
    item: MusicHomeCardItem,
    rank: Int?,
    playing: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberMusicHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    // the three dots open the short menu; holding the row opens the full one
    var menuFull by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(22.dp))
    val song = item.song
    Row(
        Modifier
            .fillMaxWidth()
            .height(HomeListRowHeight)
            .musicPressScale(interaction, 0.97f)
            .clip(shape)
            .semantics { role = Role.Button }
            .homeFocusRing(shape)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = if (song != null) ({
                    haptics.play(MusicHapticCue.SHEET_OPEN)
                    menuFull = true
                    menuOpen = true
                }) else null,
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (rank != null) {
            Text(
                text = rank.toString(),
                color = MusicPalette.text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width(38.dp)
            )
        }
        MusicArtwork(
            url = item.coverUrl,
            modifier = Modifier.size(64.dp),
            cornerRadius = 18.dp,
            iconSize = 24.dp,
            artworkPx = 240,
        )
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
        ) {
            Text(
                text = item.title,
                color = if (playing) MusicPalette.accent else MusicPalette.text,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (song != null) {
            val moreLabel = stringResource(Res.string.music_row_more, item.title)
            Box {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .semantics {
                            role = Role.Button
                            contentDescription = moreLabel
                        }
                        .clickable {
                            menuFull = false
                            menuOpen = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.MoreHoriz,
                        contentDescription = null,
                        tint = MusicPalette.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
                HomeSongMenu(menuOpen, song, full = menuFull) { menuOpen = false }
            }
            Spacer(Modifier.width(4.dp))
        }
    }
}
