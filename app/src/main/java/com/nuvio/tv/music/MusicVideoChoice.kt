package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.TrackMatcher
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** The music videos the listener picked by hand, each kept for its song. */
internal object MusicVideoChoice {
    private const val PREFS = "music_video_choice"
    private const val MAX_ROWS = 20
    private val json = Json { ignoreUnknownKeys = true }
    private val VideoId = Regex("[A-Za-z0-9_-]{11}")
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        YtMusicRepository.chosenVideo = ::chosen
    }

    fun chosen(songId: String): Song? = prefs?.getString(songId, null)?.let { saved ->
        runCatching { json.decodeFromString<StoredSong>(saved).toSong().copy(isVideo = true) }.getOrNull()
    }

    /** Keeps [video] for the song; null goes back to the automatic match. */
    fun choose(songId: String, video: Song?) {
        prefs?.edit()?.apply {
            if (video == null) remove(songId) else putString(songId, json.encodeToString(MusicLibrary.toStoredSong(video)))
        }?.apply()
    }

    /** The videos a search by the song's title and artist turns up. */
    suspend fun candidates(song: Song): Result<List<Song>> {
        val query = TrackMatcher.queries(TrackMatcher.targetOf(song)).firstOrNull() ?: "${song.title} ${song.artist}".trim()
        return YtMusicRepository.search(query, SearchFilter.VIDEOS).map(::rows)
    }

    /** Only tracks with a real video id, each once, in the order the search gave them. */
    fun rows(results: List<SearchResult>): List<Song> = results
        .mapNotNull { row ->
            when (row) {
                is SearchResult.Track -> row.song
                is SearchResult.TopTrack -> row.song
                else -> null
            }
        }
        .filter { VideoId.matches(it.videoId) }
        .distinctBy { it.videoId }
        .take(MAX_ROWS)
}
