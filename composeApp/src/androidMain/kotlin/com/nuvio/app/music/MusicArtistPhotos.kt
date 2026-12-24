package com.nuvio.app.music

import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The artist's own picture for a song, for the row that opens the artist. A followed artist already has one saved;
 * otherwise it comes from the artist page's header, one request, and what was found (or not found) is kept for the run.
 */
internal object MusicArtistPhotos {
    private val cache = ConcurrentHashMap<String, String>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    /** The picture already known for [artistId], without any lookup. */
    fun cached(artistId: String?): String? = artistId?.let { cache[it] }

    suspend fun find(song: Song): String? = withContext(Dispatchers.IO) {
        val id = song.artistId?.takeIf { it.isNotBlank() } ?: return@withContext null
        cache[id]?.let { return@withContext it }
        MusicSaved.artists.value.firstOrNull { it.browseId == id }
            ?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?.let { saved ->
                cache[id] = saved
                return@withContext saved
            }
        if (id in missing) return@withContext null
        val url = runCatching { YtMusicRepository.artistLanding(id).getOrNull()?.thumbnailUrl }
            .getOrNull()?.takeIf { it.isNotBlank() }
        if (url == null) missing += id else cache[id] = url
        url
    }
}
