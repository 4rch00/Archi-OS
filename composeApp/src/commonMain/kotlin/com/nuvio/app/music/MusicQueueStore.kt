package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The queue as it was when the app last went away. */
data class RestoredMusicQueue(
    val songs: List<Song>,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long,
    val repeatMode: RepeatMode,
    val shuffle: Boolean
)

/**
 * Small persistent snapshot of the Music queue and playhead.
 *
 * The queue lives outside the audio engine so a process restart would otherwise lose it. This is
 * deliberately one stored JSON string rather than another database: it is one row, written
 * rarely, and read once when the player is first built.
 */
internal object MusicQueueStore {
    private const val PREFS = "nuvio_music_queue"
    private const val KEY_SNAPSHOT = "snapshot"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun save(state: MusicPlaybackState) {
        if (state.queue.isEmpty() || state.index !in state.queue.indices) {
            clear()
            return
        }
        val root = buildJsonObject {
            put("index", state.index)
            put("positionMs", state.positionMs.coerceAtLeast(0L))
            put("durationMs", state.durationMs.coerceAtLeast(0L))
            put("repeat", state.repeatMode.name)
            put("shuffle", state.shuffle)
            put("songs", buildJsonArray { state.queue.forEach { add(songJson(it)) } })
        }
        MusicPrefs.putString(PREFS, KEY_SNAPSHOT, root.toString())
    }

    fun restore(): RestoredMusicQueue? = runCatching {
        val raw = MusicPrefs.getString(PREFS, KEY_SNAPSHOT) ?: return null
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val songsJson = root["songs"] as? JsonArray ?: return null
        val songs = buildList {
            for (element in songsJson) {
                songFromJson(element as? JsonObject)?.let(::add)
            }
        }
        if (songs.isEmpty()) return null
        val savedIndex = root.int("index") ?: 0
        val index = savedIndex.coerceIn(0, songs.lastIndex)
        val repeat = runCatching {
            RepeatMode.valueOf(root.str("repeat").ifBlank { RepeatMode.OFF.name })
        }.getOrDefault(RepeatMode.OFF)
        RestoredMusicQueue(
            songs = songs,
            index = index,
            positionMs = (root.long("positionMs") ?: 0L).coerceAtLeast(0L),
            durationMs = (root.long("durationMs") ?: 0L).coerceAtLeast(0L),
            repeatMode = repeat,
            shuffle = root.bool("shuffle") ?: false
        )
    }.getOrNull()

    fun clear() {
        MusicPrefs.remove(PREFS, KEY_SNAPSHOT)
    }

    private fun songJson(song: Song): JsonObject = buildJsonObject {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        put("thumbnailUrl", song.thumbnailUrl ?: "")
        put("durationText", song.durationText ?: "")
        put("artistId", song.artistId ?: "")
        put("albumId", song.albumId ?: "")
        put("albumName", song.albumName ?: "")
        put("isVideo", song.isVideo)
        put("isVideoOrigin", song.isVideoOrigin)
        put("localUri", song.localUri ?: "")
        put("localPath", song.localPath ?: "")
        put("downloadFormat", song.downloadFormat ?: "")
        song.trackNumber?.let { put("trackNumber", it) }
        put("radioName", song.radioName ?: "")
    }

    private fun songFromJson(json: JsonObject?): Song? {
        if (json == null) return null
        val videoId = json.str("videoId").takeIf { it.isNotBlank() } ?: return null
        return Song(
            videoId = videoId,
            title = json.str("title").ifBlank { videoId },
            artist = json.str("artist"),
            thumbnailUrl = json.nullableString("thumbnailUrl"),
            durationText = json.nullableString("durationText"),
            artistId = json.nullableString("artistId"),
            albumId = json.nullableString("albumId"),
            albumName = json.nullableString("albumName"),
            isVideo = json.bool("isVideo") ?: false,
            isVideoOrigin = json.bool("isVideoOrigin") ?: false,
            localUri = json.nullableString("localUri"),
            localPath = json.nullableString("localPath"),
            downloadFormat = json.nullableString("downloadFormat"),
            trackNumber = json.int("trackNumber"),
            radioName = json.nullableString("radioName")
        )
    }

    private fun JsonObject.primitive(name: String): JsonPrimitive? =
        get(name) as? JsonPrimitive

    private fun JsonObject.str(name: String): String =
        primitive(name)?.takeIf { it !== JsonNull }?.contentOrNull.orEmpty()

    private fun JsonObject.nullableString(name: String): String? =
        primitive(name)?.takeIf { it !== JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(name: String): Int? = primitive(name)?.intOrNull

    private fun JsonObject.long(name: String): Long? = primitive(name)?.longOrNull

    private fun JsonObject.bool(name: String): Boolean? = primitive(name)?.booleanOrNull
}
