package com.nuvio.app.music

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Songs that play offline from the stream cache: recently played songs whose whole file is in the cache and that
 * are not downloads. A streamed song is stored under a stable key per video ([cacheKeyFor]), so its bytes are found
 * again even though the stream URL is signed afresh on every lookup.
 */
@UnstableApi
object MusicCachedSongs {
    private const val KEY_PREFIX = "music:"
    private const val OFFLINE_SCHEME = "nuvio-cache"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _songs = MutableStateFlow<List<Song>>(emptyList())

    /** Whole cached songs that are not downloads, most recently played first. */
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    /**
     * The cache key a streamed file is stored under. Null for adaptive manifests (DASH, HLS), whose segments are not
     * one file, and for streams with no known type: those keep the URL as their key and are not listed as cached.
     */
    internal fun cacheKeyFor(videoId: String, sourceName: String?, mimeType: String?): String? {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (mime == "application/dash+xml" || mime.contains("mpegurl")) return null
        val source = sourceName?.takeIf { it.isNotBlank() } ?: "youtube"
        return cachePrefix(videoId) + source
    }

    internal fun cachePrefix(videoId: String): String = "$KEY_PREFIX$videoId:"

    /** True when the cache holds the whole file: the bytes it has reach the length the file reported. */
    internal fun isWhole(cachedBytes: Long, contentLength: Long): Boolean =
        contentLength > 0L && cachedBytes >= contentLength

    /** The recent songs that are whole in the cache and are not downloads, one per video, in recents order. */
    internal fun pick(recents: List<Song>, wholeVideoIds: Set<String>, downloadedIds: Set<String>): List<Song> =
        recents
            .distinctBy { it.videoId }
            .filter { it.videoId in wholeVideoIds && it.videoId !in downloadedIds }

    /** Re-reads the cache for the recently played songs. The Library calls this when it opens. */
    fun refresh() {
        scope.launch {
            val cache = MusicSongCache.store
            val recents = MusicLibrary.recents.value.map { it.toSong() }
            val downloaded = MusicDownloads.state.value.completed.map { it.videoId }.toSet()
            val whole = if (cache == null) {
                emptySet()
            } else {
                recents.map { it.videoId }.filter { wholeKeyFor(cache, it) != null }.toSet()
            }
            _songs.value = pick(recents, whole, downloaded)
        }
    }

    /**
     * A player item that reads a streamed song from the cache, or null when the song is not whole in it. It is used
     * when the stream lookup fails (no connection), so a cached song still plays.
     */
    fun cachedMediaItem(song: Song): MediaItem? {
        val cache = MusicSongCache.store ?: return null
        val key = wholeKeyFor(cache, song.videoId) ?: return null
        return MediaItem.Builder()
            .setMediaId(song.videoId)
            .setUri(Uri.parse("$OFFLINE_SCHEME://music/${song.videoId}"))
            .setCustomCacheKey(key)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.albumName)
                    .setArtworkUri(song.thumbnailUrl?.let(Uri::parse))
                    .build()
            )
            .build()
    }

    /** True when [videoId] can be played from the cache alone. */
    fun isWhole(videoId: String): Boolean = MusicSongCache.store?.let { wholeKeyFor(it, videoId) } != null

    /** The key under which [videoId] is stored whole, or null when no stored copy of it is complete. */
    private fun wholeKeyFor(cache: SimpleCache, videoId: String): String? = runCatching {
        val prefix = cachePrefix(videoId)
        cache.keys.firstOrNull { key -> key.startsWith(prefix) && keyIsWhole(cache, key) }
    }.getOrNull()

    private fun keyIsWhole(cache: SimpleCache, key: String): Boolean = runCatching {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        isWhole(cache.getCachedBytes(key, 0L, C.LENGTH_UNSET.toLong()), length)
    }.getOrDefault(false)
}
