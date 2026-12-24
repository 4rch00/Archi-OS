package com.nuvio.app.music

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** A liked song to look at. [asked] is the track an import wanted when it put this one in by mistake. */
internal class LikeToReview(val song: StoredSong, val asked: Pair<String, String>? = null)

/** Songs that came into Liked the same way. [playlist] is the playlist they came from, or null for wrong matches. */
internal class LikesToReview(val key: String, val playlist: String?, val songs: List<LikeToReview>)

/**
 * Finds the liked songs the listener may never have chosen: the ones an import matched to another artist's song, and
 * the ones that are in Liked because a playlist of the account is copied there. Nothing here changes a like.
 */
internal object MusicLikedReview {
    /** A playlist of the account that feeds Liked Songs. */
    class FedPlaylist(val id: String, val title: String, val songIds: List<String>)

    class Sources(val imported: List<MusicImportMatches.Imported>, val playlists: List<FedPlaylist>)

    suspend fun sources(context: Context): Sources = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val accountId = MusicAccountRepository.activeAccountId()
        val fed = MusicPlaylistLikedSync.fedPlaylists(app, accountId)
        val playlists = MusicAccountLibraryCache.load(app, accountId)?.playlists.orEmpty()
            .filter { it.id in fed }
            .mapNotNull { playlist ->
                MusicPlaylistSongsCache.load(app, accountId, playlist.id)
                    ?.let { songs -> FedPlaylist(playlist.id, playlist.title, songs.map { it.videoId }) }
            }
        Sources(MusicImportMatches.get(app).imported(), playlists)
    }

    /**
     * The groups to show, wrong matches first and then each playlist, the shortest first. A song is listed once, a song
     * an import asked for by name is left out, and so is one in [kept].
     */
    fun groups(liked: List<StoredSong>, sources: Sources, kept: Set<String>): List<LikesToReview> {
        val open = LinkedHashMap<String, StoredSong>()
        liked.forEach { if (it.videoId !in kept) open.putIfAbsent(it.videoId, it) }
        // one song can answer two tracks; it is fine when it is right for either
        val right = sources.imported.filterNot { it.suspect }.mapTo(HashSet()) { it.videoId }
        val wrong = sources.imported.filter { it.suspect && it.videoId !in right }.distinctBy { it.videoId }
            .mapNotNull { match -> open.remove(match.videoId)?.let { LikeToReview(it, match.title to match.artist) } }
        right.forEach(open::remove)
        val fromPlaylists = sources.playlists.sortedBy { it.songIds.size }.map { playlist ->
            LikesToReview(playlist.id, playlist.title, playlist.songIds.mapNotNull { id -> open.remove(id)?.let { LikeToReview(it) } })
        }
        return (listOf(LikesToReview("wrong", null, wrong)) + fromPlaylists).filter { it.songs.isNotEmpty() }
    }
}

/** How many liked songs the review page would list; 0 until that is known. */
@Composable
internal fun rememberLikesToReview(): Int {
    val context = LocalContext.current
    val liked by MusicLibrary.liked.collectAsState()
    val sources by produceState<MusicLikedReview.Sources?>(null) { value = MusicLikedReview.sources(context) }
    return remember(liked, sources) {
        sources?.let { found -> MusicLikedReview.groups(liked, found, MusicLibrary.keptLikes()).sumOf { it.songs.size } } ?: 0
    }
}

/** Groups longer than this start closed, so the short ones are not pushed out of reach. */
private const val OPEN_AT_FIRST = 80

/**
 * Looks through likes that came from an import or a playlist. Songs are picked and then removed or kept; a removal can
 * be undone while the page is open. [accountLiked] are the likes of the signed-in account, which is told about those.
 */
@Composable
internal fun MusicLikedReviewPage(accountLiked: List<Song>, onClose: () -> Unit) {
    val context = LocalContext.current
    val liked by MusicLibrary.liked.collectAsState()
    val sources by produceState<MusicLikedReview.Sources?>(null) { value = MusicLikedReview.sources(context) }
    var kept by remember { mutableStateOf(MusicLibrary.keptLikes()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var toggled by remember { mutableStateOf<Set<String>>(emptySet()) }
    var removed by remember { mutableStateOf<List<IndexedValue<StoredSong>>>(emptyList()) }
    val groups = remember(liked, sources, kept) { sources?.let { MusicLikedReview.groups(liked, it, kept) } }
    val accountIds = remember(accountLiked) { accountLiked.mapTo(HashSet()) { it.videoId } }

    fun tellAccount(songs: List<IndexedValue<StoredSong>>, like: Boolean) =
        songs.filter { it.value.videoId in accountIds }.forEach { MusicAccountRepository.syncLike(it.value.toSong(), like) }

    SrcPage(
        title = stringResource(Res.string.music_likes_review_title),
        subtitle = null,
        onBack = onClose,
        scrollable = false
    ) {
        when {
            groups == null -> SrcLoadingCard(stringResource(Res.string.music_likes_review_loading))
            groups.isEmpty() -> SrcStateCard(tone = SrcTone.Good, title = stringResource(Res.string.music_likes_review_empty))
            else -> LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item(key = "intro") {
                    Text(
                        text = stringResource(Res.string.music_likes_review_intro),
                        color = MusicPalette.textSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 10.dp)
                    )
                }
                groups.forEach { group ->
                    val ids = group.songs.map { it.song.videoId }
                    val open = (group.songs.size <= OPEN_AT_FIRST) != (group.key in toggled)
                    val all = ids.all { it in selected }
                    item(key = "head:${group.key}") {
                        ReviewGroupHeader(
                            title = group.playlist ?: stringResource(Res.string.music_likes_review_mismatch),
                            detail = if (group.playlist == null) {
                                stringResource(Res.string.music_likes_review_mismatch_detail)
                            } else {
                                stringResource(Res.string.music_likes_review_from)
                            },
                            count = ids.size,
                            open = open,
                            allSelected = all,
                            onToggleOpen = { toggled = if (group.key in toggled) toggled - group.key else toggled + group.key },
                            onSelectAll = { selected = if (all) selected - ids.toSet() else selected + ids }
                        )
                    }
                    if (open) {
                        items(group.songs, key = { "${group.key}:${it.song.videoId}" }) { item ->
                            val id = item.song.videoId
                            ReviewSongRow(
                                item = item,
                                selected = id in selected,
                                onToggle = { selected = if (id in selected) selected - id else selected + id }
                            )
                        }
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp + LocalMusicListBottomInset.current)) {
            if (selected.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SrcPill(
                        label = stringResource(Res.string.music_likes_review_keep, selected.size),
                        onClick = {
                            MusicLibrary.keepLikes(selected)
                            kept = MusicLibrary.keptLikes()
                            selected = emptySet()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SrcPill(
                        label = stringResource(Res.string.music_likes_review_remove, selected.size),
                        onClick = {
                            removed = MusicLibrary.removeLikes(selected)
                            tellAccount(removed, like = false)
                            selected = emptySet()
                        },
                        style = SrcPillStyle.Main,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (removed.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(Res.string.music_likes_review_removed, removed.size),
                        color = MusicPalette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(start = 4.dp)
                    )
                    SrcPill(
                        label = stringResource(Res.string.music_likes_review_undo),
                        onClick = {
                            MusicLibrary.restoreLikes(removed)
                            tellAccount(removed, like = true)
                            removed = emptyList()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewGroupHeader(
    title: String,
    detail: String,
    count: Int,
    open: Boolean,
    allSelected: Boolean,
    onToggleOpen: () -> Unit,
    onSelectAll: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(musicCorner(18.dp)))
            .background(MusicPalette.surface)
            .clickable(onClick = onToggleOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(24.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(text = title, color = MusicPalette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(text = "$count · $detail", color = MusicPalette.textSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        SrcPill(
            label = stringResource(if (allSelected) Res.string.music_likes_review_clear else Res.string.music_likes_review_select),
            onClick = onSelectAll,
            style = SrcPillStyle.Ghost
        )
    }
}

@Composable
private fun ReviewSongRow(item: LikeToReview, selected: Boolean, onToggle: () -> Unit) {
    val song = remember(item) { item.song.toSong() }
    Column {
        SrcListRow(
            title = song.title,
            subtitle = song.artist.withoutChannelHandles(),
            onClick = onToggle,
            leading = {
                MusicArtwork(url = song.thumbnailUrl, modifier = Modifier.size(48.dp), cornerRadius = 12.dp, iconSize = 20.dp, artworkPx = 160)
            },
            trailing = {
                SrcIconButton(
                    icon = Icons.Default.PlayArrow,
                    label = stringResource(Res.string.music_likes_review_play),
                    onClick = { MusicPlayer.playQueue(listOf(song)) }
                )
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color.White else Color.Transparent)
                        .border(2.dp, if (selected) Color.White else MusicPalette.textMuted, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                }
            }
        )
        item.asked?.let { (title, artist) ->
            Text(
                text = stringResource(Res.string.music_likes_review_asked, title, artist),
                color = MusicPalette.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 68.dp, bottom = 6.dp)
            )
        }
    }
}
