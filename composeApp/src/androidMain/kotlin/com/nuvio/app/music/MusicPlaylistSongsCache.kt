package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Serializable
private data class SavedPlaylistSongs(
    val songs: List<StoredSong> = emptyList(),
    val savedAt: Long = 0L,
)

/**
 * The songs of each account playlist, kept on the phone, so a playlist opens with its songs at once (from a cold start
 * as well as a warm one) while the fresh list is read in the background. The playlists of the account are also read
 * ahead, a few at a time, whenever the library loads, so one that was never opened is there the first time too.
 */
internal object MusicPlaylistSongsCache {
    private const val DIR = "music_playlist_songs"
    private const val MAX_SONGS = 3000
    private const val STALE_AFTER_MS = 6L * 60L * 60L * 1000L
    private const val BATCH = 3
    private const val BATCH_REST_MS = 600L
    private val running = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun safe(text: String?) = (text ?: "default").replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun file(context: Context, accountId: String?, playlistId: String): File =
        File(File(context.applicationContext.filesDir, DIR), "${safe(accountId)}__${safe(playlistId)}.json")

    private fun read(context: Context, accountId: String?, playlistId: String): SavedPlaylistSongs? =
        runCatching {
            val f = file(context, accountId, playlistId)
            if (!f.isFile) null else json.decodeFromString<SavedPlaylistSongs>(f.readText())
        }.getOrNull()

    /** The songs last saved for the playlist, or null when it was never saved. */
    fun load(context: Context, accountId: String?, playlistId: String): List<Song>? =
        read(context, accountId, playlistId)?.songs?.takeIf { it.isNotEmpty() }?.map { it.toSong() }

    /** Keeps [songs]; a failed load never calls this, so a good copy is never lost. */
    fun save(context: Context, accountId: String?, playlistId: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        runCatching {
            val f = file(context, accountId, playlistId)
            f.parentFile?.mkdirs()
            val payload = SavedPlaylistSongs(
                songs = songs.take(MAX_SONGS).map(MusicLibrary::toStoredSong),
                savedAt = System.currentTimeMillis()
            )
            val temp = File(f.parentFile, f.name + ".tmp")
            temp.writeText(json.encodeToString(payload))
            if (!temp.renameTo(f)) {
                f.delete()
                temp.renameTo(f)
            }
        }
    }

    /**
     * Reads the songs of every playlist that has none saved, or whose copy is old, a few at a time with a rest between
     * so the network and the screen are never flooded. Never-saved playlists go first.
     */
    suspend fun prefetch(context: Context, accountId: String?, playlists: List<MusicAccountPlaylist>) {
        // a run for the account that was in use before ends at its next batch, and this one waits for it
        running.withLock {
            val now = System.currentTimeMillis()
            val todo = playlists
                .filter { it.id.isNotBlank() }
                .map { it to read(context, accountId, it.id) }
                .filter { (_, saved) -> saved == null || now - saved.savedAt > STALE_AFTER_MS }
                .sortedBy { (_, saved) -> if (saved == null) 0 else 1 }
                .map { it.first }
            for (batch in todo.chunked(BATCH)) {
                if (MusicAccountRepository.activeAccountId() != accountId) return
                coroutineScope {
                    batch.map { playlist ->
                        async(Dispatchers.IO) {
                            MusicAccountRepository.playlistSongs(playlist.id).getOrNull()
                                ?.let { save(context, accountId, playlist.id, it) }
                        }
                    }.awaitAll()
                }
                delay(BATCH_REST_MS)
            }
        }
    }
}
