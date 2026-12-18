package com.nuvio.tv.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Text
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Discover: music that is new to the listener. It shares the curator build with
 * Home, so it never repeats the same shelves. Laid out as the mockup's Discover page:
 * a title, big mix cards, then rows of artists and new releases.
 */
@Composable
internal fun MusicDiscoverScreen(
    curation: MusicCuration,
    loading: Boolean,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenRelease: (MusicRelease) -> Unit,
    onOpenArtist: (MusicRelatedArtist) -> Unit,
    modifier: Modifier = Modifier
) {
    when {
        loading && curation.isEmpty -> MusicLoading(modifier.fillMaxSize())
        curation.isEmpty -> MusicEmptyState(
            title = stringResource(R.string.music_discover_learning),
            message = stringResource(R.string.music_discover_empty),
            modifier = modifier
        )
        else -> DiscoverStage(
            curation = curation,
            onPlaySongs = onPlaySongs,
            onOpenRelease = onOpenRelease,
            onOpenArtist = onOpenArtist,
            modifier = modifier
        )
    }
}

@Composable
private fun DiscoverStage(
    curation: MusicCuration,
    onPlaySongs: (List<Song>, Int) -> Unit,
    onOpenRelease: (MusicRelease) -> Unit,
    onOpenArtist: (MusicRelatedArtist) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val weekly = curation.discoverWeekly?.takeIf { it.tracks.isNotEmpty() }
    val radar = curation.releaseRadar
    // Songs you played a lot, a while ago. Needs a few of them before it is worth a card.
    val capsule = remember(dislikedKeys) {
        MusicListeningStore.timeCapsule().map {
            Song(
                videoId = it.videoId,
                title = it.title,
                artist = it.artist,
                thumbnailUrl = "https://i.ytimg.com/vi/${it.videoId}/hqdefault.jpg"
            )
        }.withoutDislikedSongs(dislikedKeys).takeIf { it.size >= 5 }.orEmpty()
    }
    val hasMixes = weekly != null || radar.isNotEmpty() || capsule.isNotEmpty()
    val hasFans = curation.fansAlsoLike.isNotEmpty()
    // Row positions in the list below: header, mix cards, fans, radar. The Release Radar card
    // has no songs of its own, so it takes focus down to the radar row.
    val radarIndex = 1 + (if (hasMixes) 1 else 0) + (if (hasFans) 1 else 0)
    val radarFocus = remember { FocusRequester() }

    var washSeed by remember(weekly, radar) {
        mutableStateOf(weekly?.tracks?.firstOrNull()?.thumbnailUrl ?: radar.firstOrNull()?.thumbnailUrl)
    }
    StageWashEffect(weekly to radar) { washSeed }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .stageFadeMask(top = 14.mpx),
            contentPadding = PaddingValues(top = 26.mpx, bottom = 80.mpx)
        ) {
            item(key = "discover-header") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = StageFrameX + 4.mpx, end = StageFrameX, top = 6.mpx, bottom = 20.mpx),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(20.mpx)
                ) {
                    Text(
                        text = stringResource(R.string.music_discover_title),
                        color = StageInk,
                        fontFamily = MusicDisplay,
                        fontSize = 52.msp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.alignByBaseline()
                    )
                    Text(
                        text = stringResource(R.string.music_discover_subtitle),
                        color = StageInk2,
                        fontSize = 26.msp,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline()
                    )
                }
            }

            if (hasMixes) {
                item(key = "discover-mixes") {
                    Column(Modifier.padding(bottom = 20.mpx)) {
                        StageCardsRow(topPadding = 30.mpx, bottomPadding = 30.mpx, bleed = 48.mpx, centered = true) {
                            weekly?.let { mix ->
                                item(key = "weekly") {
                                    val art = mix.tracks.firstOrNull()?.thumbnailUrl
                                    StageMixCard(
                                        title = stringResource(R.string.music_discover_weekly),
                                        blurb = stringResource(R.string.music_discover_weekly_sub),
                                        artUrl = art,
                                        menuSongs = mix.tracks,
                                        onFocus = { washSeed = art },
                                        onClick = { onPlaySongs(mix.tracks, 0) }
                                    )
                                }
                            }
                            if (capsule.isNotEmpty()) {
                                item(key = "capsule") {
                                    val art = capsule.first().thumbnailUrl
                                    StageMixCard(
                                        title = stringResource(R.string.music_discover_capsule),
                                        blurb = stringResource(R.string.music_discover_capsule_sub),
                                        artUrl = art,
                                        menuSongs = capsule,
                                        onFocus = { washSeed = art },
                                        onClick = { onPlaySongs(capsule, 0) }
                                    )
                                }
                            }
                            if (radar.isNotEmpty()) {
                                item(key = "radar") {
                                    val art = radar.first().thumbnailUrl
                                    StageMixCard(
                                        title = stringResource(R.string.music_discover_radar),
                                        blurb = stringResource(R.string.music_discover_radar_sub),
                                        artUrl = art,
                                        onFocus = { washSeed = art },
                                        onClick = {
                                            scope.launch {
                                                listState.animateScrollToItem(radarIndex)
                                                // Let the row lay out before asking for focus.
                                                delay(60)
                                                runCatching { radarFocus.requestFocus() }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (hasFans) {
                item(key = "fans-also-like") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
                        StageRowLabel(title = stringResource(R.string.music_discover_fans))
                        StageCardsRow {
                            itemsIndexed(
                                items = curation.fansAlsoLike,
                                key = { _, artist -> artist.browseId }
                            ) { _, artist ->
                                StageCard(
                                    title = artist.name,
                                    subtitle = stringResource(R.string.music_p2_artist),
                                    artUrl = artist.thumbnailUrl,
                                    round = true,
                                    menuItem = artist.toShelfItem(),
                                    onFocus = { washSeed = artist.thumbnailUrl },
                                    onClick = { onOpenArtist(artist) }
                                )
                            }
                        }
                    }
                }
            }

            if (radar.isNotEmpty()) {
                item(key = "release-radar") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 20.mpx)) {
                        StageRowLabel(title = stringResource(R.string.music_stage_from_radar))
                        StageCardsRow {
                            itemsIndexed(
                                items = radar,
                                key = { index, release -> "${release.browseId}#$index" }
                            ) { index, release ->
                                StageCard(
                                    title = release.title,
                                    subtitle = listOfNotNull(release.artist, release.year?.toString())
                                        .joinToString(" · "),
                                    artUrl = release.thumbnailUrl,
                                    focusRequester = if (index == 0) radarFocus else null,
                                    menuItem = release.toShelfItem(),
                                    onFocus = { washSeed = release.thumbnailUrl },
                                    onClick = { onOpenRelease(release) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
