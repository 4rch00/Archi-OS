package com.nuvio.tv.music

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A song the YouTube account can hold: not a file, a server's track or an addon's. */
internal fun Song.isOnYouTube(): Boolean = videoId.isNotBlank() && ':' !in videoId && localUri == null

/**
 * Changes to the playlists of the signed-in YouTube Music account. A change is shown only once YouTube has taken it;
 * a refusal (most often a playlist somebody else made) says so and leaves everything as it was.
 */
internal object MusicAccountPlaylists {
    sealed interface Change {
        data class Renamed(val id: String, val name: String) : Change
        data class Deleted(val id: String) : Change
        data class SongRemoved(val id: String, val videoId: String) : Change
        /** Something was added; the lists are read again. */
        data object Added : Change
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _playlists = MutableStateFlow<List<MusicAccountPlaylist>>(emptyList())

    /** The account's own lists, without the saved albums that come in the same feed. Empty when signed out. */
    val playlists: StateFlow<List<MusicAccountPlaylist>> = _playlists.asStateFlow()

    private val _signedIn = MutableStateFlow(false)
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _changes = MutableSharedFlow<Change>(extraBufferCapacity = 16)
    val changes: SharedFlow<Change> = _changes.asSharedFlow()

    fun show(signedIn: Boolean, playlists: List<MusicAccountPlaylist>) {
        _signedIn.value = signedIn
        _playlists.value = playlists.filterNot { it.id.startsWith(MusicSaved.ALBUM_PREFIX) }
    }

    fun create(context: Context, name: String, song: Song) = send(context, Change.Added, R.string.music_lib_created, name) {
        MusicAccountRepository.createPlaylist(name, song.videoId)
    }

    fun add(context: Context, playlist: MusicAccountPlaylist, song: Song) =
        send(context, Change.Added, R.string.music_lib_added, playlist.title) {
            MusicAccountRepository.addToPlaylist(playlist.id, song.videoId)
        }

    fun removeSong(context: Context, playlistId: String, song: Song) =
        send(context, Change.SongRemoved(playlistId, song.videoId)) {
            MusicAccountRepository.removeFromPlaylist(playlistId, song.videoId)
        }

    fun rename(context: Context, playlistId: String, name: String) = send(context, Change.Renamed(playlistId, name)) {
        MusicAccountRepository.renamePlaylist(playlistId, name)
    }

    fun delete(context: Context, playlistId: String) = send(context, Change.Deleted(playlistId)) {
        MusicAccountRepository.deletePlaylist(playlistId)
    }

    private fun send(
        context: Context,
        change: Change,
        @StringRes done: Int? = null,
        name: String = "",
        call: () -> Result<Unit>
    ) {
        val app = context.applicationContext
        scope.launch {
            // Building the call can fail too (signed out in between), so all of it is guarded.
            val result = runCatching { call().getOrThrow() }
            if (result.isSuccess) {
                _changes.emit(change)
                if (done != null) say(app, app.withAppLocale().getString(done, name))
            } else {
                android.util.Log.w("MusicPlaylists", "change refused: ${result.exceptionOrNull()?.javaClass?.simpleName}")
                say(app, app.withAppLocale().getString(R.string.music_lib_failed))
            }
        }
    }

    suspend fun say(context: Context, text: String) = withContext(Dispatchers.Main) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}

/** Asks for a playlist name. Each of [actions] is a button that takes the name typed. */
@Composable
internal fun MusicNameSheet(
    title: String,
    subtitle: String?,
    initial: String,
    actions: List<Pair<String, (String) -> Unit>>,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    val fieldFocus = remember { FocusRequester() }
    val firstAction = remember { FocusRequester() }
    MusicOverlayDialog(onDismiss = onDismiss) {
        StageSheet(title = title, subtitle = subtitle, onClose = onDismiss, initialFocus = fieldFocus) {
            MusicTextField(
                label = stringResource(R.string.music_lib_name),
                value = name,
                placeholder = stringResource(R.string.music_lib_name_hint),
                onValueChange = { name = it.take(120) },
                modifier = Modifier.focusRequester(fieldFocus),
                downFocus = firstAction
            )
            actions.forEachIndexed { index, (label, act) ->
                StageSheetRow(
                    title = label,
                    detail = null,
                    icon = Icons.Default.Check,
                    modifier = if (index == 0) Modifier.focusRequester(firstAction) else Modifier,
                    onClick = { act(name.trim()) }
                )
            }
            StageSheetRow(
                title = stringResource(R.string.music_p2_cancel),
                detail = null,
                icon = Icons.Default.Close,
                onClick = onDismiss
            )
        }
    }
}

/** Adds [song] to a playlist: a new one, one on this TV, or one on the YouTube Music account. */
@Composable
internal fun MusicAddToPlaylistDialog(song: Song, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val local by MusicLibrary.playlists.collectAsState()
    val account by MusicAccountPlaylists.playlists.collectAsState()
    val signedIn by MusicAccountPlaylists.signedIn.collectAsState()
    val onYouTube = remember(song.videoId) { song.isOnYouTube() }
    var naming by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    fun say(text: String) = Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()

    if (naming) {
        val here = stringResource(R.string.music_lib_create_tv)
        val there = stringResource(R.string.music_lib_create_youtube)
        MusicNameSheet(
            title = stringResource(R.string.music_action_new_playlist),
            subtitle = song.title,
            initial = "",
            actions = buildList {
                add(here to { name: String ->
                    val created = MusicLibrary.createPlaylist(name.ifBlank { null })
                    MusicLibrary.addToPlaylist(created.id, song)
                    say(context.getString(R.string.music_lib_created, created.name))
                    onDismiss()
                })
                if (signedIn && onYouTube) {
                    add(there to { name: String ->
                        MusicAccountPlaylists.create(context, name.ifBlank { song.title }, song)
                        onDismiss()
                    })
                }
            },
            onDismiss = { naming = false }
        )
        return
    }
    MusicOverlayDialog(onDismiss = onDismiss) {
        StageSheet(
            title = stringResource(R.string.music_p2_add_to_playlist),
            subtitle = song.title,
            onClose = onDismiss,
            initialFocus = firstFocus
        ) {
            StageSheetRow(
                title = stringResource(R.string.music_action_new_playlist),
                detail = null,
                icon = Icons.Default.Add,
                modifier = Modifier.focusRequester(firstFocus),
                onClick = { naming = true }
            )
            local.forEach { playlist ->
                StageSheetRow(
                    title = playlist.name,
                    detail = pluralStringResource(R.plurals.music_track_count, playlist.songs.size, playlist.songs.size),
                    icon = Icons.Default.PlaylistPlay,
                    onClick = {
                        val added = MusicLibrary.addToPlaylist(playlist.id, song)
                        say(context.getString(if (added) R.string.music_lib_added else R.string.music_lib_already_in, playlist.name))
                        onDismiss()
                    }
                )
            }
            if (onYouTube) account.forEach { playlist ->
                StageSheetRow(
                    title = playlist.title,
                    detail = stringResource(R.string.music_lib_on_youtube),
                    icon = Icons.Default.PlaylistPlay,
                    onClick = {
                        MusicAccountPlaylists.add(context, playlist, song)
                        onDismiss()
                    }
                )
            }
        }
    }
}

/** Asks before a playlist goes. */
@Composable
internal fun MusicDeletePlaylistDialog(onYouTube: Boolean, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val keep = stringResource(R.string.music_p2_cancel)
    val delete = stringResource(R.string.music_lib_delete_action)
    MusicOverlayDialog(onDismiss = onDismiss) {
        MusicChoiceOverlay(
            title = stringResource(R.string.music_lib_delete_confirm),
            subtitle = stringResource(if (onYouTube) R.string.music_lib_delete_youtube else R.string.music_lib_delete_local),
            choices = listOf(
                MusicChoice(keep, Icons.Default.Close) { onDismiss() },
                MusicChoice(delete, Icons.Default.Delete, danger = true) { onDelete() }
            ),
            onDismiss = onDismiss
        )
    }
}
