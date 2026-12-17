package com.nuvio.app.music

import com.nuvio.app.music.MusicFilters.isYouTubeTrack
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

@Serializable
internal data class MusicTrackListen(
    val videoId: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val isVideo: Boolean = false,
    val plays: Int = 1,
    val lastPlayedMs: Long = 0L
)

@Serializable
internal data class MusicArtistListen(
    val normalized: String,
    val name: String,
    val artistId: String? = null,
    val plays: Int = 1,
    val lastPlayedMs: Long = 0L
)

@Serializable
private data class MusicListeningPayload(
    val tracks: List<MusicTrackListen> = emptyList(),
    val artists: List<MusicArtistListen> = emptyList()
)

/**
 * Local play history for the Music curator.
 *
 * A play is counted only after the listener has actually heard the track: 30 seconds,
 * or half of a shorter track. Skipping through a queue therefore does not skew the
 * taste profile. The history stays on the device and is not uploaded as a list. When building
 * recommendations, the curator requests YouTube Music radios for selected track IDs and artist
 * pages/searches for selected artist names.
 */
internal object MusicListeningStore {
    private const val PREFS_NAME = "nuvio_music_listening"
    private const val KEY_PAYLOAD = "payload"
    private const val MAX_TRACKS = 1_000
    private const val MAX_ARTISTS = 400

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = SynchronizedObject()
    private var initialized = false
    private var tracks: List<MusicTrackListen> = emptyList()
    private var artists: List<MusicArtistListen> = emptyList()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    var totalPlays: Int = 0
        private set
    var trackCount: Int = 0
        private set
    var artistCount: Int = 0
        private set

    fun init() {
        synchronized(lock) {
            if (initialized) return
            initialized = true
            runCatching {
                val raw = MusicPrefs.getString(PREFS_NAME, KEY_PAYLOAD) ?: return@runCatching
                val payload = json.decodeFromString<MusicListeningPayload>(raw)
                tracks = payload.tracks
                artists = payload.artists
                recalculateStats()
            }
        }
    }

    /** Records one real listen of [song]. Safe to call from the player's main thread. */
    fun record(song: Song) {
        synchronized(lock) { recordLocked(song) }
    }

    private fun recordLocked(song: Song) {
        val title = song.title.trim()
        if (song.videoId.isBlank() || title.isBlank()) return
        // Local files cannot seed a YouTube radio or be replayed from a personal row.
        if (!song.isYouTubeTrack()) return
        val now = Clock.System.now().toEpochMilliseconds()
        val leadArtist = MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist
        val artist = MusicFilters.cleanArtistName(leadArtist).ifBlank { "Unknown Artist" }
        val artistKey = MusicFilters.normalizeArtistName(leadArtist)
        val artistId = song.artistId
            ?: song.artists.firstOrNull()?.browseId?.takeIf { it.isNotBlank() }

        val existingTrack = tracks.firstOrNull { it.videoId == song.videoId }
        val updatedTrack = MusicTrackListen(
            videoId = song.videoId,
            title = title,
            artist = artist,
            artistId = artistId ?: existingTrack?.artistId,
            isVideo = song.isVideo,
            plays = (existingTrack?.plays ?: 0) + 1,
            lastPlayedMs = now
        )
        tracks = (listOf(updatedTrack) + tracks.filterNot { it.videoId == song.videoId })
            .sortedWith(compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs })
            .take(MAX_TRACKS)

        if (artistKey.isNotBlank()) {
            val existingArtist = artists.firstOrNull { it.normalized == artistKey }
            val updatedArtist = MusicArtistListen(
                normalized = artistKey,
                name = artist.ifBlank { existingArtist?.name ?: artistKey },
                artistId = artistId ?: existingArtist?.artistId,
                plays = (existingArtist?.plays ?: 0) + 1,
                lastPlayedMs = now
            )
            artists = (listOf(updatedArtist) + artists.filterNot { it.normalized == artistKey })
                .sortedWith(compareByDescending<MusicArtistListen> { it.plays }.thenByDescending { it.lastPlayedMs })
                .take(MAX_ARTISTS)
        }

        recalculateStats()
        persist()
        _revision.value++
    }

    fun heardIds(): Set<String> = synchronized(lock) {
        tracks.mapTo(HashSet()) { it.videoId }
    }

    fun topTracks(limit: Int = 8): List<MusicTrackListen> = synchronized(lock) {
        tracks.take(limit)
    }

    fun topArtists(limit: Int = 6): List<MusicArtistListen> = synchronized(lock) {
        artists.take(limit)
    }

    fun clear() {
        synchronized(lock) {
            tracks = emptyList()
            artists = emptyList()
            recalculateStats()
            MusicPrefs.remove(PREFS_NAME, KEY_PAYLOAD)
            _revision.value++
        }
    }

    private fun recalculateStats() {
        totalPlays = tracks.sumOf { it.plays }
        trackCount = tracks.size
        artistCount = artists.size
    }

    private fun persist() {
        runCatching {
            MusicPrefs.putString(PREFS_NAME, KEY_PAYLOAD, json.encodeToString(MusicListeningPayload(tracks, artists)))
        }
    }
}
