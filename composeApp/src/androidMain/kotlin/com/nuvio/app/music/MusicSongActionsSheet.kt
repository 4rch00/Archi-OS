package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.music_quick_other_menu
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ThumbDownOffAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.sharePlainText
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_detail_add_playlist
import nuvio.composeapp.generated.resources.music_detail_queue
import nuvio.composeapp.generated.resources.music_detail_radio
import nuvio.composeapp.generated.resources.music_homex_menu_like
import nuvio.composeapp.generated.resources.music_homex_menu_unlike
import nuvio.composeapp.generated.resources.music_song_menu_block_artist
import nuvio.composeapp.generated.resources.music_song_menu_download
import nuvio.composeapp.generated.resources.music_song_menu_downloaded
import nuvio.composeapp.generated.resources.music_song_menu_play_next
import nuvio.composeapp.generated.resources.music_song_menu_remove_from
import nuvio.composeapp.generated.resources.music_song_menu_view_album
import nuvio.composeapp.generated.resources.music_song_menu_view_artist
import nuvio.composeapp.generated.resources.music_taste_dont_recommend
import nuvio.composeapp.generated.resources.music_ui_share
import org.jetbrains.compose.resources.stringResource

/**
 * How the song menu reaches the album and artist pages. The Music screen sets these when it is on screen, so the
 * menu works from any shelf or list without each one carrying navigation callbacks.
 */
internal object SongMenuNav {
    var openAlbum: ((title: String, artist: String, thumbnailUrl: String?) -> Unit)? = null
    var openArtist: ((browseId: String?, name: String, thumbnailUrl: String?) -> Unit)? = null
}

/**
 * The menu of one song, from a shelf card or a list row. It opens as a short quick menu of the things you reach for
 * most; "Other menu" at the bottom opens the full list.
 */
@Composable
internal fun SongActionsSheet(song: Song, onDismiss: () -> Unit, startFull: Boolean = false) {
    var full by remember(song.videoId) { mutableStateOf(startFull) }
    if (full) SongFullMenu(song, onDismiss) else SongQuickMenu(song, onDismiss, onOther = { full = true })
}

/** One round button of the quick menu with its label to the left, like the dial on the player. */
@Composable
private fun QuickMenuEntry(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(32.dp))
            .semantics { role = Role.Button }
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color(0xF5202024)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
    }
}

/**
 * The quick menu: Play next, Add to queue, Add to playlist, Like and "Other menu", stacked at the lower right over a
 * dimmed page. Each one acts and closes it, so the common things take a single tap and no big menu.
 */
@Composable
private fun SongQuickMenu(song: Song, onDismiss: () -> Unit, onOther: () -> Unit) {
    val playlists by MusicLibrary.playlists.collectAsState()
    var liked by remember(song.videoId) { mutableStateOf(MusicLibrary.isLiked(song.videoId)) }
    var picking by remember { mutableStateOf(false) }
    val shown by animateFloatAsState(1f, animationSpec = motionTween(160), label = "quickMenuIn")
    BackHandler(enabled = !picking, onBack = onDismiss)
    DetailDialog {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f * shown))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = 96.dp)
                    .graphicsLayer { alpha = shown; translationY = (1f - shown) * 24.dp.toPx() },
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                QuickMenuEntry(Icons.Default.SkipNext, stringResource(Res.string.music_song_menu_play_next)) {
                    MusicPlayer.playNext(song)
                    onDismiss()
                }
                QuickMenuEntry(Icons.Default.QueueMusic, stringResource(Res.string.music_detail_queue)) {
                    MusicPlayer.enqueue(song)
                    onDismiss()
                }
                QuickMenuEntry(Icons.Default.PlaylistAdd, stringResource(Res.string.music_detail_add_playlist)) {
                    picking = true
                }
                QuickMenuEntry(
                    if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    stringResource(
                        if (liked) Res.string.music_homex_menu_unlike else Res.string.music_homex_menu_like
                    )
                ) {
                    MusicLibrary.toggleLike(song)
                    liked = !liked
                    onDismiss()
                }
                QuickMenuEntry(Icons.Default.MoreHoriz, stringResource(Res.string.music_quick_other_menu), onOther)
            }
        }
    }
    if (picking) {
        DetailDialog {
            DetailPlaylistSheet(
                subtitle = song.title,
                playlists = playlists,
                onPick = { playlist -> MusicLibrary.addToPlaylist(playlist.id, song) },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    MusicLibrary.addToPlaylist(created.id, song)
                },
                onDismiss = {
                    picking = false
                    onDismiss()
                }
            )
        }
    }
}

/**
 * The full menu of one song: the cover, title and a heart on top, Download and Play next as large tiles, then rows
 * for adding it to a playlist or the queue, sharing it, opening its album or artist, starting a radio and keeping
 * it out of recommendations.
 */
@Composable
private fun SongFullMenu(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val playlists by MusicLibrary.playlists.collectAsState()
    val downloads by MusicDownloads.state.collectAsState()
    var liked by remember(song.videoId) { mutableStateOf(MusicLibrary.isLiked(song.videoId)) }
    var picking by remember { mutableStateOf(false) }

    val downloaded = downloads.completed.any { it.videoId == song.videoId }
    val local = !song.localUri.isNullOrBlank()
    val shareLabel = stringResource(Res.string.music_ui_share)
    val artistId = song.artistId ?: song.artists.firstOrNull()?.browseId
    val items = buildList {
        if (!local) {
            add(
                MoreSheetItem(
                    if (downloaded) Icons.Default.DownloadDone else Icons.Default.Download,
                    stringResource(
                        if (downloaded) Res.string.music_song_menu_downloaded else Res.string.music_song_menu_download
                    ),
                    "",
                ) { if (!downloaded) MusicDownloads.download(song) }.asTile()
            )
        }
        add(
            MoreSheetItem(
                Icons.Default.SkipNext,
                stringResource(Res.string.music_song_menu_play_next),
                "",
            ) { MusicPlayer.playNext(song) }.asTile()
        )
        add(
            MoreSheetItem(
                Icons.Default.PlaylistAdd,
                stringResource(Res.string.music_detail_add_playlist),
                "",
            ) { picking = true }
        )
        // one row for each of your playlists the song is in
        playlists.filter { p -> p.songs.any { it.videoId == song.videoId } }.forEach { p ->
            add(
                MoreSheetItem(
                    Icons.Default.PlaylistRemove,
                    stringResource(Res.string.music_song_menu_remove_from, p.name),
                    "",
                ) { MusicLibrary.removeFromPlaylist(p.id, song.videoId) }
            )
        }
        add(
            MoreSheetItem(
                Icons.Default.QueueMusic,
                stringResource(Res.string.music_detail_queue),
                "",
            ) { MusicPlayer.enqueue(song) }
        )
        add(
            MoreSheetItem(
                com.nuvio.app.music.NpIcons.Share,
                shareLabel,
                "",
            ) {
                val publicId = song.videoId.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
                val text = buildString {
                    append(song.title)
                    if (song.artist.isNotBlank()) append(" — ${song.artist}")
                    publicId?.let { append("\nhttps://music.youtube.com/watch?v=$it") }
                }
                sharePlainText(context = context, chooserTitle = shareLabel, text = text)
            }
        )
        val openAlbum = SongMenuNav.openAlbum
        if (openAlbum != null && !song.albumName.isNullOrBlank()) {
            add(
                MoreSheetItem(
                    Icons.Default.Album,
                    stringResource(Res.string.music_song_menu_view_album),
                    "",
                ) { openAlbum(song.albumName.orEmpty(), song.artist, song.thumbnailUrl) }
            )
        }
        val openArtist = SongMenuNav.openArtist
        if (openArtist != null && song.artist.isNotBlank()) {
            add(
                MoreSheetItem(
                    Icons.Default.Person,
                    stringResource(Res.string.music_song_menu_view_artist),
                    "",
                ) { openArtist(artistId, song.artist, song.thumbnailUrl) }
            )
        }
        add(
            MoreSheetItem(
                Icons.Default.Radio,
                stringResource(Res.string.music_detail_radio),
                "",
            ) { MusicPlayer.startRadio(song) }
        )
        if (!local) {
            add(
                MoreSheetItem(
                    Icons.Default.ThumbDownOffAlt,
                    stringResource(Res.string.music_taste_dont_recommend),
                    "",
                ) { MusicTasteSignals.addDontRecommendSong(song) }
            )
        }
        if (song.artist.isNotBlank() && !local) {
            add(
                MoreSheetItem(
                    Icons.Default.Block,
                    stringResource(Res.string.music_song_menu_block_artist, song.artist),
                    "",
                ) { MusicTasteSignals.addDontRecommendArtist(song.artist) }
            )
        }
    }

    val likeLabel = stringResource(
        if (liked) Res.string.music_homex_menu_unlike else Res.string.music_homex_menu_like
    )
    DetailDialog {
        Box(Modifier.fillMaxSize()) {
            MusicMoreSheet(
                title = song.title,
                subtitle = song.artist.withoutChannelHandles(),
                items = items,
                onDismiss = onDismiss,
                coverUrl = song.thumbnailUrl,
                headerAction = {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .semantics {
                                role = Role.Button
                                contentDescription = likeLabel
                            }
                            .clickable {
                                MusicLibrary.toggleLike(song)
                                liked = !liked
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            )
        }
    }
    if (picking) {
        DetailDialog {
            DetailPlaylistSheet(
                subtitle = song.title,
                playlists = playlists,
                onPick = { playlist -> MusicLibrary.addToPlaylist(playlist.id, song) },
                onCreate = {
                    val created = MusicLibrary.createPlaylist()
                    MusicLibrary.addToPlaylist(created.id, song)
                },
                onDismiss = { picking = false }
            )
        }
    }
}
