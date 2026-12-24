package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The two things that can be sent back to a signed-in streaming account. */
internal enum class PushKind(val key: String) { LIKES("likes"), PLAYLISTS("playlists") }

/**
 * Sends what happens in Music back to the Apple Music or Tidal account that is signed in: a song liked or unliked here
 * is liked or unliked there, and a song added to a playlist that was brought in from the account is added to that
 * playlist there too. Both are off until the listener turns them on for that service, and a change is only sent for
 * a song that can be matched with confidence, because a wrong match would change the real account.
 *
 * It is best effort and quiet: a change that cannot be sent (offline, signed out, a playlist the account does not own)
 * is dropped, and nothing here ever changes what is stored on this device. Changes go out one at a time, in the order
 * they were made, so a like followed by an unlike ends as an unlike.
 */
internal object MusicServicePush {
    private const val PREFS = "nuvio_music_service_push"
    private const val MAX_REMEMBERED = 3_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Change>(Channel.UNLIMITED)
    private var started = false
    private var app: Context? = null
    private var prefs: SharedPreferences? = null

    private val _on = MutableStateFlow<Set<String>>(emptySet())

    /** The switches that are on, as "<service>_<kind>". */
    val on: StateFlow<Set<String>> = _on.asStateFlow()

    private sealed interface Change {
        class Like(val song: Song, val liked: Boolean) : Change
        class Added(val playlistId: String, val song: Song) : Change
    }

    private class Cached(val tokens: String, val writer: ServiceWriter)

    private val writers = HashMap<String, Cached>()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val application = context.applicationContext
        app = application
        val store = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        _on.value = MusicService.entries.flatMap { service ->
            PushKind.entries.filter { store.getBoolean(switchKey(service, it), false) }.map { switchKey(service, it) }
        }.toSet()
        if (!started) {
            started = true
            scope.launch { for (change in queue) runCatching { handle(change) }.onFailure { if (it is CancellationException) throw it } }
        }
    }

    private fun switchKey(service: MusicService, kind: PushKind) = "${service.id}_${kind.key}"

    fun isOn(service: MusicService, kind: PushKind): Boolean = switchKey(service, kind) in _on.value

    fun set(context: Context, service: MusicService, kind: PushKind, on: Boolean) {
        init(context)
        val key = switchKey(service, kind)
        prefs?.edit()?.putBoolean(key, on)?.apply()
        _on.value = if (on) _on.value + key else _on.value - key
    }

    /** A song was liked ([liked] true) or unliked here by the listener. */
    fun likeChanged(song: Song, liked: Boolean) {
        if (_on.value.isEmpty() || song.videoId.isBlank()) return
        queue.trySend(Change.Like(song, liked))
    }

    /** A song was added by the listener to the local playlist [playlistId]. */
    fun songAddedToPlaylist(playlistId: String, song: Song) {
        if (_on.value.none { it.endsWith("_${PushKind.PLAYLISTS.key}") } || song.videoId.isBlank()) return
        queue.trySend(Change.Added(playlistId, song))
    }

    private suspend fun handle(change: Change) {
        val context = app ?: return
        MusicServiceSession.init(context)
        for (service in MusicService.entries) {
            if (MusicServiceSession.state.value[service.id]?.connected != true) continue
            try {
                when (change) {
                    is Change.Like -> if (isOn(service, PushKind.LIKES)) sendLike(context, service, change)
                    is Change.Added -> if (isOn(service, PushKind.PLAYLISTS)) sendAdded(context, service, change)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServiceException) {
                // a session that no longer works is rebuilt on the next change
                writers.remove(service.id)
            } catch (e: Exception) {
                writers.remove(service.id)
            }
        }
    }

    private suspend fun sendLike(context: Context, service: MusicService, change: Change.Like) {
        val writer = writerFor(context, service) ?: return
        val remoteId = remoteIdOf(context, service, writer, change.song) ?: return
        writer.setLiked(remoteId, change.liked)
    }

    private suspend fun sendAdded(context: Context, service: MusicService, change: Change.Added) {
        val remotePlaylist = remotePlaylistOf(context, service, change.playlistId) ?: return
        val writer = writerFor(context, service) ?: return
        val remoteId = remoteIdOf(context, service, writer, change.song) ?: return
        writer.addToPlaylist(remotePlaylist, remoteId)
    }

    /** The writer for the signed-in session, kept until the session's tokens change or a call fails. */
    private suspend fun writerFor(context: Context, service: MusicService): ServiceWriter? {
        val bearer = MusicServiceSession.bearer(context, service)
        val user = MusicServiceSession.userToken(context, service)
        val tokens = "${bearer.hashCode()}:${user.hashCode()}"
        writers[service.id]?.takeIf { it.tokens == tokens }?.let { return it.writer }
        val library = MusicServiceConnector.connect(service, bearer, user).getOrNull() ?: return null
        val writer = library.writer ?: return null
        writers[service.id] = Cached(tokens, writer)
        return writer
    }

    /** The service's own id for [song], matched on title, artist and length, and remembered so it is found once. */
    private suspend fun remoteIdOf(context: Context, service: MusicService, writer: ServiceWriter, song: Song): String? {
        val store = context.getSharedPreferences("${PREFS}_ids_${service.id}", Context.MODE_PRIVATE)
        store.getString(song.videoId, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val wanted = MusicImportMatcher.Wanted(
            title = song.title,
            artist = song.artist,
            album = song.albumName?.takeIf { it.isNotBlank() },
            durationSec = TrackMatcher.secondsOf(song.durationText)?.toDouble(),
            isrc = null,
        )
        val found = MusicImportMatcher.find(wanted, strict = true) { query, filter ->
            if (filter == SearchFilter.SONGS) runCatching { writer.search(query) }.getOrElse {
                if (it is CancellationException) throw it
                if (it is ServiceException && it.signedOut) throw it
                emptyList()
            } else emptyList()
        } ?: return null
        val edit = store.edit()
        if (store.all.size >= MAX_REMEMBERED) edit.clear()
        edit.putString(song.videoId, found.videoId).apply()
        return found.videoId
    }

    /** The id the service gave the playlist that local playlist [localId] was brought in from, if it was. */
    private fun remotePlaylistOf(context: Context, service: MusicService, localId: String): String? {
        val store = context.getSharedPreferences(MusicServiceSync.prefsName(service), Context.MODE_PRIVATE)
        return remotePlaylistId(MusicServiceSync.loadStringMap(store.getString("playlist_map", null)), localId)
    }

    /**
     * Playlists are remembered as "<account>:<service playlist id>" -> local id. The service's id is what follows the
     * last colon.
     */
    internal fun remotePlaylistId(playlistMap: Map<String, String>, localId: String): String? =
        playlistMap.entries.firstOrNull { it.value == localId }?.key?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
}
