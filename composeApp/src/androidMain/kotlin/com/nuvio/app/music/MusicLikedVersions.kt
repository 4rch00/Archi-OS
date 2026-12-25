package com.nuvio.app.music

import android.content.Context
import android.util.Log
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The song behind each liked music video. Likes made on another device can be music videos, lyric videos and the like;
 * here they are shown and played as the song itself.
 *
 * The saved likes are never rewritten: they are synced to the other devices and to the YouTube account, where a changed
 * id would read as one song unliked and another one liked. Only what is shown changes, and the heart knows that the
 * song and the video are the same like (see [MusicLibrary.isLiked]).
 *
 * What was found is kept in one file for every account, since it only says which upload belongs to which song.
 */
internal object MusicLikedVersions {
    private const val TAG = "MusicLikedVersions"
    private const val FILE = "music_liked_versions.json"
    private const val AT_ONCE = 3
    private const val PAUSE_MS = 350L
    private const val SAVE_EVERY = 30
    /** So many lookups in a row without an answer means YouTube can't be reached; the rest waits for the next time. */
    private const val GIVE_UP_AFTER = 6
    /** A video without a song is looked up again after this long. */
    private const val LOOK_AGAIN_MS = 30L * 24 * 60 * 60 * 1000

    /** [song] is null when the like has no better version: it is the song already, or nothing surely matched. */
    @Serializable
    internal data class Entry(val song: StoredSong? = null, val at: Long = 0L)

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loading = Mutex()
    private val running = Mutex()
    private var entries: Map<String, Entry>? = null

    private val _songs = MutableStateFlow<Map<String, Song>>(emptyMap())

    /** The song for each liked video that has one, by the video's id. */
    val songs: StateFlow<Map<String, Song>> = _songs.asStateFlow()

    @Volatile
    private var videosOf: Map<String, Set<String>> = emptyMap()

    fun init(context: Context) {
        val app = context.applicationContext
        scope.launch { load(app) }
    }

    /** The liked videos that [songId] is the song of. */
    fun videosOf(songId: String): Set<String> = videosOf[songId].orEmpty()

    /** Looks up every one of [liked] not looked up yet, the ones that read as a video first. */
    suspend fun run(context: Context, liked: List<Song>) = running.withLock {
        withContext(Dispatchers.IO) {
            if (!MusicSettings.preferSongVersions.value) return@withContext
            val known = load(context.applicationContext).toMutableMap()
            val now = System.currentTimeMillis()
            val waiting = toLookUp(liked, known, now)
            if (waiting.isEmpty()) return@withContext
            var failures = 0
            var unsaved = 0
            var found = 0
            try {
                for (group in waiting.chunked(AT_ONCE)) {
                    val answers = coroutineScope {
                        group.map { song -> async { song to YtMusicRepository.songOfUpload(song) } }.awaitAll()
                    }
                    for ((song, answer) in answers) {
                        answer.onSuccess {
                            failures = 0
                            unsaved++
                            if (it != null) found++
                            known[song.videoId] = Entry(it?.let(MusicLibrary::toStoredSong), now)
                        }.onFailure { failures++ }
                    }
                    if (unsaved >= SAVE_EVERY) {
                        keep(context, known.toMap())
                        unsaved = 0
                    }
                    if (failures >= GIVE_UP_AFTER) break
                    delay(PAUSE_MS)
                }
            } finally {
                // also when the likes changed part way and this run is stopped for a new one
                if (unsaved > 0) keep(context, known.toMap())
                Log.i(TAG, "looked up ${waiting.size} liked uploads, $found have a song version")
            }
        }
    }

    internal fun toLookUp(liked: List<Song>, known: Map<String, Entry>, now: Long): List<Song> = liked
        .distinctBy { it.videoId }
        .filter { mayBeVideo(it) }
        .filter { song -> known[song.videoId]?.let { it.song == null && now - it.at > LOOK_AGAIN_MS } ?: true }
        .sortedByDescending { TrackMatcher.readsAsVideo(it) }

    private fun mayBeVideo(song: Song): Boolean =
        song.videoId.isNotBlank() && ':' !in song.videoId && song.localUri == null && song.localPath == null &&
            (song.isVideo || TrackMatcher.readsAsVideo(song))

    /**
     * [liked] with each video as its song. A song liked both ways is listed once. The ids in [keep] stay as they are:
     * a download is stored under the video's id.
     */
    fun shown(liked: List<Song>, versions: Map<String, Song>, keep: Set<String> = emptySet()): List<Song> =
        liked.map { if (it.videoId in keep) it else versions[it.videoId] ?: it }.distinctBy { it.videoId }

    private suspend fun load(app: Context): Map<String, Entry> = loading.withLock {
        entries ?: withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<Map<String, Entry>>(File(app.filesDir, FILE).readText()) }
                .getOrDefault(emptyMap())
        }.also(::publish)
    }

    private fun keep(context: Context, next: Map<String, Entry>) {
        publish(next)
        runCatching {
            val file = File(context.applicationContext.filesDir, FILE)
            val temporary = File(file.parentFile, "$FILE.tmp")
            temporary.writeText(json.encodeToString(next))
            if (!temporary.renameTo(file)) {
                file.writeText(temporary.readText())
                temporary.delete()
            }
        }.onFailure { Log.w(TAG, "Could not save the song versions", it) }
    }

    private fun publish(next: Map<String, Entry>) {
        entries = next
        val found = next.mapNotNull { (id, entry) -> entry.song?.let { id to it.toSong() } }.toMap()
        videosOf = found.entries.groupBy({ it.value.videoId }, { it.key }).mapValues { it.value.toSet() }
        _songs.value = found
    }
}
