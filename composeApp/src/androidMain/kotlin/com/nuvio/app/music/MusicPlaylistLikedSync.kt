package com.nuvio.app.music

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Serializable
private data class PlaylistFeedState(
    /** Playlist id to the song count it had when it was last brought in. */
    val done: Map<String, Int> = emptyMap(),
    /** Every song already brought in once, so one you later unlike is never added back. */
    val seen: Set<String> = emptySet(),
)

/**
 * Brings the songs of the signed-in account's playlists into Liked Songs, in the background and in batches: a few
 * playlists at a time with a short rest between, so it never floods the network or the screen. A playlist is done once;
 * it is read again only when its song count changes. Songs already liked (by id, or by the same title and artist) are
 * skipped, a song you unlike is not added back, and Watch later, Liked music and the like are left alone.
 */
internal object MusicPlaylistLikedSync {
    private const val PREFS_NAME = "nuvio_music_playlist_feed"
    private const val BATCH_SIZE = 3
    private const val BATCH_REST_MS = 1_200L
    private val running = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val skippedIds = setOf("WL", "VLWL", "LM", "VLLM", "SE", "VLSE")

    private fun skip(playlist: MusicAccountPlaylist): Boolean =
        playlist.id in skippedIds ||
            playlist.title.trim().equals("Watch later", ignoreCase = true) ||
            playlist.title.trim().equals("Liked music", ignoreCase = true) ||
            playlist.title.trim().equals("Episodes for later", ignoreCase = true)

    private fun key(accountId: String?) = "feed_${accountId ?: "default"}"

    /** The account's playlists whose songs were put in Liked Songs. */
    fun fedPlaylists(context: Context, accountId: String?): Set<String> = runCatching {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        json.decodeFromString<PlaylistFeedState>(prefs.getString(key(accountId), null) ?: "").done.keys
    }.getOrDefault(emptySet())

    suspend fun run(context: Context, accountId: String?, playlists: List<MusicAccountPlaylist>) {
        if (!MusicSettings.playlistsFeedLiked.value) return
        // a run for the account that was in use before ends at its next batch, and this one waits for it
        running.withLock {
            // the songs go to the account these playlists are from, or nowhere
            if (MusicAccountRepository.activeAccountId() != accountId) return
            val slot = MusicAccountData.slot.value
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var state = runCatching {
                json.decodeFromString<PlaylistFeedState>(prefs.getString(key(accountId), null) ?: "")
            }.getOrDefault(PlaylistFeedState())
            val todo = playlists.filter { playlist ->
                if (skip(playlist)) return@filter false
                val seenCount = state.done[playlist.id] ?: return@filter true
                // already brought in; only again when it grew or shrank
                playlist.count != null && playlist.count != seenCount
            }
            for (batch in todo.chunked(BATCH_SIZE)) {
                if (!MusicSettings.playlistsFeedLiked.value) return
                val loaded = coroutineScope {
                    batch.map { playlist ->
                        async(Dispatchers.IO) {
                            playlist to runCatching { MusicAccountRepository.playlistSongs(playlist.id).getOrNull() }.getOrNull()
                        }
                    }.awaitAll()
                }
                if (MusicAccountRepository.activeAccountId() != accountId) return
                for ((playlist, songs) in loaded) {
                    // a playlist that did not load is simply tried again next time
                    if (songs == null) continue
                    val fresh = songs.filter { it.videoId.isNotBlank() && it.videoId !in state.seen }
                    if (fresh.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            MusicLibrary.inSlot(slot) { MusicLibrary.addImportedLikes(fresh) }
                        } ?: return
                    }
                    state = state.copy(
                        done = state.done + (playlist.id to (playlist.count ?: songs.size)),
                        seen = state.seen + songs.map { it.videoId },
                    )
                }
                runCatching { prefs.edit().putString(key(accountId), json.encodeToString(state)).apply() }
                delay(BATCH_REST_MS)
            }
        }
    }
}
