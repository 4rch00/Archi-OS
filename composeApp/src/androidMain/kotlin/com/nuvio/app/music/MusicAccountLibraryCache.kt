package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class CachedAccountPlaylist(
    val id: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val count: Int? = null,
)

@Serializable
private data class CachedAccountLibrary(
    val liked: List<StoredSong> = emptyList(),
    val playlists: List<CachedAccountPlaylist> = emptyList(),
    val savedAt: Long = 0L,
)

/**
 * The last account library that loaded (liked songs and playlists), kept on the phone for each account, so Library and
 * the Liked count are there at once on a cold start while the fresh copy is fetched in the background.
 */
internal object MusicAccountLibraryCache {
    private const val PREFS_NAME = "nuvio_music_account_library"
    private const val MAX_LIKED = 5000

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun key(accountId: String?) = "lib_${accountId ?: "default"}"

    /** What was saved for [accountId], or null when nothing was. */
    fun load(context: Context, accountId: String?): MusicAccountLibraryState? {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key(accountId), null)
            ?: return null
        val saved = runCatching { json.decodeFromString<CachedAccountLibrary>(raw) }.getOrNull() ?: return null
        if (saved.liked.isEmpty() && saved.playlists.isEmpty()) return null
        return MusicAccountLibraryState(
            signedIn = true,
            loading = false,
            liked = saved.liked.map { it.toSong() },
            playlists = saved.playlists.map {
                MusicAccountPlaylist(id = it.id, title = it.title, thumbnailUrl = it.thumbnailUrl, count = it.count)
            },
        )
    }

    /** Keeps [liked] and [playlists] for [accountId]; a failed load never calls this, so a good copy is never lost. */
    fun save(context: Context, accountId: String?, liked: List<Song>, playlists: List<MusicAccountPlaylist>) {
        val payload = CachedAccountLibrary(
            liked = liked.take(MAX_LIKED).map(MusicLibrary::toStoredSong),
            playlists = playlists.map {
                CachedAccountPlaylist(id = it.id, title = it.title, thumbnailUrl = it.thumbnailUrl, count = it.count)
            },
            savedAt = System.currentTimeMillis(),
        )
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(key(accountId), json.encodeToString(payload))
                .apply()
        }
    }
}
