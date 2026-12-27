package com.nuvio.tv.music

import com.nuvio.tv.core.i18n.tr
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.LibraryAddCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R

/**
 * What a held OK on a card or song row asks for. [onOpen] is what a plain OK does there.
 * [songs] is the list a collection card stands for (a mix, a playlist), [opensPage] says that
 * a plain OK opens a page rather than playing it.
 */
internal data class StageCardMenuRequest(
    val title: String,
    val subtitle: String,
    val shelfItem: ShelfItem?,
    val song: Song?,
    val onOpen: () -> Unit,
    val restoreFocus: () -> Unit,
    val songs: List<Song> = emptyList(),
    val opensPage: Boolean = false,
    /** Actions of the list the row is in. */
    val extras: List<MusicChoice> = emptyList()
)

/** Provided by the Music screen; cards call it on hold. Null where there is no menu host. */
internal val LocalStageCardMenu = staticCompositionLocalOf<((StageCardMenuRequest) -> Unit)?> { null }

/** Search, release and artist entries as the card model Pin to Home stores. */
internal fun BrowseItem.toShelfItem() = ShelfItem(
    title = title, subtitle = subtitle, thumbnailUrl = thumbnailUrl, videoId = null, browseId = browseId
)

internal fun SavedAlbum.toShelfItem() = ShelfItem(
    title = title, subtitle = artist, thumbnailUrl = thumbnailUrl, videoId = null, browseId = browseId
)

internal fun MusicRelease.toShelfItem() = ShelfItem(
    title = title, subtitle = artist, thumbnailUrl = thumbnailUrl, videoId = null, browseId = browseId
)

internal fun MusicRelatedArtist.toShelfItem() = ShelfItem(
    title = name, subtitle = tr("Artist"), thumbnailUrl = thumbnailUrl, videoId = null, browseId = browseId
)

internal fun MusicAccountArtist.toShelfItem() = ShelfItem(
    title = name, subtitle = tr("Artist"), thumbnailUrl = thumbnailUrl, videoId = null, browseId = browseId
)

internal fun MusicAccountPlaylist.toShelfItem() = ShelfItem(
    title = title, subtitle = "Playlist", thumbnailUrl = thumbnailUrl, videoId = null,
    browseId = "account:playlist:$id"
)

/** The song a card stands for, when it is one track rather than an album, playlist or artist. */
private fun StageCardMenuRequest.trackOrNull(): Song? = song ?: shelfItem
    ?.takeIf { it.browseId == null && !it.videoId.isNullOrBlank() }
    ?.let {
        Song(
            videoId = it.videoId.orEmpty(),
            title = it.title,
            artist = it.subtitle,
            thumbnailUrl = it.thumbnailUrl,
            isVideo = it.isVideo
        )
    }

/**
 * The hold-OK menu on cards: open or play, the queue, a radio, and Pin to Home. A song from a
 * server or a USB drive (its id carries a colon) cannot be pinned, because Home could not reopen it.
 */
@Composable
internal fun StageCardMenuOverlay(request: StageCardMenuRequest, onDismiss: () -> Unit) {
    val pins by MusicPins.items.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    val dislikedKeys by MusicSettings.disliked.collectAsState()
    val scope = rememberCoroutineScope()
    val track = request.trackOrNull()
    var addingToPlaylist by remember { mutableStateOf(false) }
    if (addingToPlaylist && track != null) {
        MusicAddToPlaylistDialog(track, onDismiss = onDismiss)
        return
    }
    val savedAlbums by MusicSaved.albums.collectAsState()
    val album = request.shelfItem?.takeIf { it.browseId?.startsWith("MPRE") == true }
    val albumSaved = album != null && savedAlbums.any { it.browseId == album.browseId }
    val saveAlbum = stringResource(if (albumSaved) R.string.music_lib_unsave else R.string.music_lib_save)
    val addToPlaylist = stringResource(R.string.music_p2_add_to_playlist)
    val trackLiked = track?.let { song -> MusicLibrary.isLiked(song.videoId, liked) } == true
    val trackDisliked = track?.let { song -> MusicSettings.songKey(song) in dislikedKeys } == true
    val pinTarget = request.shelfItem ?: track?.takeIf { ':' !in it.videoId }?.let {
        ShelfItem(
            title = it.title,
            subtitle = it.artist,
            thumbnailUrl = it.thumbnailUrl,
            videoId = it.videoId,
            browseId = null,
            isVideo = it.isVideo
        )
    }
    val pinned = pinTarget?.let { target -> pins.any { MusicPins.keyOf(it) == MusicPins.keyOf(target) } } == true
    val playsOnOpen = track != null || (request.shelfItem == null && !request.opensPage)
    val open = stringResource(if (playsOnOpen) R.string.music_action_play else R.string.music_menu_open)
    val playNext = stringResource(R.string.music_np_play_next)
    val addQueue = stringResource(R.string.music_menu_add_queue)
    val addAll = stringResource(R.string.music_menu_add_all_queue)
    val playAll = stringResource(R.string.music_menu_play_all)
    val radio = stringResource(R.string.music_p2_radio)
    val like = stringResource(if (trackLiked) R.string.music_p2_liked else R.string.music_p2_like)
    val dislike = stringResource(if (trackDisliked) R.string.music_np_disliked else R.string.music_np_dislike)
    val pin = stringResource(if (pinned) R.string.music_menu_unpin else R.string.music_menu_pin)
    MusicChoiceOverlay(
        title = request.title,
        subtitle = request.subtitle.ifBlank { null },
        choices = buildList {
            add(MusicChoice(open, if (playsOnOpen) Icons.Default.PlayArrow else Icons.Default.Folder) {
                onDismiss()
                request.onOpen()
            })
            if (track != null) {
                add(MusicChoice(playNext, Icons.Default.SkipNext) {
                    val added = MusicPlayer.enqueue(track)
                    if (added == QueueAddResult.ADDED || MusicPlayer.state.value.upNext.any { it.videoId == track.videoId }) {
                        MusicPlayer.playUpcomingNext(track.videoId)
                    }
                    onDismiss()
                })
                add(MusicChoice(addQueue, Icons.Default.Add) {
                    MusicPlayer.enqueue(track)
                    onDismiss()
                })
                add(MusicChoice(addToPlaylist, Icons.Default.PlaylistAdd) { addingToPlaylist = true })
                request.extras.forEach { extra ->
                    add(MusicChoice(extra.label, extra.icon, extra.selected, extra.danger) {
                        extra.onPick()
                        onDismiss()
                    })
                }
                add(MusicChoice(radio, Icons.Default.Radio) {
                    MusicPlayer.startRadio(track)
                    onDismiss()
                })
                add(MusicChoice(
                    like,
                    if (trackLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    selected = trackLiked
                ) {
                    syncSongLike(scope, track, MusicLibrary.toggleLike(track))
                    onDismiss()
                })
                add(MusicChoice(dislike, Icons.Default.ThumbDown, selected = trackDisliked) {
                    val now = MusicPlayer.toggleDislike(track)
                    if (now && trackLiked) {
                        // A song you dislike is not one you like.
                        MusicLibrary.toggleLike(track)
                        syncSongLike(scope, track, false)
                    }
                    onDismiss()
                })
            } else if (request.songs.isNotEmpty()) {
                if (request.opensPage) {
                    add(MusicChoice(playAll, Icons.Default.PlayArrow) {
                        MusicPlayer.playQueue(request.songs, 0)
                        onDismiss()
                    })
                }
                add(MusicChoice(addAll, Icons.Default.PlaylistAdd) {
                    request.songs.forEach { MusicPlayer.enqueue(it) }
                    onDismiss()
                })
            }
            if (album != null) {
                add(MusicChoice(
                    saveAlbum,
                    if (albumSaved) Icons.Default.LibraryAddCheck else Icons.Default.LibraryAdd,
                    selected = albumSaved
                ) {
                    MusicSaved.toggle(album.browseId.orEmpty(), album.title, album.subtitle, album.thumbnailUrl)
                    onDismiss()
                })
            }
            if (pinTarget != null) {
                add(MusicChoice(pin, Icons.Default.PushPin, selected = pinned) {
                    MusicPins.toggle(pinTarget)
                    onDismiss()
                })
            }
        },
        onDismiss = onDismiss
    )
}

/** Keeps the connected service's like in step with the local library. */
private fun syncSongLike(scope: CoroutineScope, song: Song, liked: Boolean) {
    when {
        song.videoId.startsWith("navidrome:") ->
            scope.launch(Dispatchers.IO) { MusicNavidrome.setStarred(song, liked) }
        song.localUri.isNullOrBlank() -> MusicAccountRepository.syncLike(song, liked)
    }
}
