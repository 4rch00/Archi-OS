package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import org.json.JSONArray
import org.json.JSONObject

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
 * The queue lives outside ExoPlayer so a process restart would otherwise lose it. This is
 * deliberately a SharedPreferences string rather than another database: it is one row,
 * written rarely, and read once when the player is first built.
 */
internal object MusicQueueStore {
    private const val PREFS = "nuvio_music_queue"
    private const val KEY_SNAPSHOT = "snapshot"

    /** Only the place in the song, apart from the queue: it changes every few seconds and a queue can hold thousands of songs. */
    private const val PLACE_PREFS = "nuvio_music_queue_place"
    private const val KEY_PLACE = "place"

    /** What the last written queue was made of; as long as that is the same, only the place is written. */
    private class Written(val slot: String, val queue: List<Song>, val index: Int, val repeat: RepeatMode, val shuffle: Boolean)

    private var written: Written? = null

    /** Keeps the queue for [slot], the account it was playing for. */
    fun save(context: Context, state: MusicPlayer.State, slot: String) {
        if (state.queue.isEmpty() || state.index !in state.queue.indices) {
            clear(context, slot)
            return
        }
        val last = written
        if (last != null && last.slot == slot && last.queue === state.queue && last.index == state.index &&
            last.repeat == state.repeatMode && last.shuffle == state.shuffle
        ) {
            context.getSharedPreferences(PLACE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    MusicAccountData.name(KEY_PLACE, slot),
                    "${state.positionMs.coerceAtLeast(0L)}|${state.durationMs.coerceAtLeast(0L)}|${state.index}|${state.queue[state.index].videoId}"
                )
                .apply()
            return
        }
        val json = JSONObject().apply {
            put("index", state.index)
            put("positionMs", state.positionMs.coerceAtLeast(0L))
            put("durationMs", state.durationMs.coerceAtLeast(0L))
            put("repeat", state.repeatMode.name)
            put("shuffle", state.shuffle)
            put(
                "songs",
                JSONArray().apply {
                    state.queue.forEach { song -> put(songJson(song)) }
                }
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(MusicAccountData.name(KEY_SNAPSHOT, slot), json.toString())
            .apply()
        context.getSharedPreferences(PLACE_PREFS, Context.MODE_PRIVATE)
            .edit().remove(MusicAccountData.name(KEY_PLACE, slot)).apply()
        written = Written(slot, state.queue, state.index, state.repeatMode, state.shuffle)
    }

    fun restore(context: Context): RestoredMusicQueue? = runCatching {
        MusicAccountData.init(context)
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(MusicAccountData.name(KEY_SNAPSHOT), null)
            ?: return null
        val json = JSONObject(raw)
        val songsJson = json.optJSONArray("songs") ?: return null
        val songs = buildList {
            for (index in 0 until songsJson.length()) {
                songFromJson(songsJson.optJSONObject(index))?.let(::add)
            }
        }
        if (songs.isEmpty()) return null
        val savedIndex = json.optInt("index", 0)
        val index = savedIndex.coerceIn(0, songs.lastIndex)
        // written after the queue, for the same song, so it is the newer of the two
        val place = context.getSharedPreferences(PLACE_PREFS, Context.MODE_PRIVATE)
            .getString(MusicAccountData.name(KEY_PLACE, MusicAccountData.slot.value), null)
            ?.split('|', limit = 4)
            ?.takeIf { it.size == 4 && it[2].toIntOrNull() == savedIndex && it[3] == songs[index].videoId }
        val repeat = runCatching {
            RepeatMode.valueOf(json.optString("repeat", RepeatMode.OFF.name))
        }.getOrDefault(RepeatMode.OFF)
        RestoredMusicQueue(
            songs = songs,
            index = index,
            positionMs = (place?.get(0)?.toLongOrNull() ?: json.optLong("positionMs", 0L)).coerceAtLeast(0L),
            durationMs = (place?.get(1)?.toLongOrNull() ?: json.optLong("durationMs", 0L)).coerceAtLeast(0L),
            repeatMode = repeat,
            shuffle = json.optBoolean("shuffle", false)
        )
    }.getOrNull()

    fun clear(context: Context, slot: String) {
        written = null
        context.getSharedPreferences(PLACE_PREFS, Context.MODE_PRIVATE)
            .edit().remove(MusicAccountData.name(KEY_PLACE, slot)).apply()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(MusicAccountData.name(KEY_SNAPSHOT, slot))
            .apply()
    }

    private fun songJson(song: Song): JSONObject = JSONObject().apply {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        put("thumbnailUrl", song.thumbnailUrl ?: JSONObject.NULL)
        put("durationText", song.durationText ?: JSONObject.NULL)
        put("artistId", song.artistId ?: JSONObject.NULL)
        put("albumId", song.albumId ?: JSONObject.NULL)
        put("albumName", song.albumName ?: JSONObject.NULL)
        put("isVideo", song.isVideo)
        put("isVideoOrigin", song.isVideoOrigin)
        put("localUri", song.localUri ?: JSONObject.NULL)
        put("localPath", song.localPath ?: JSONObject.NULL)
        put("downloadFormat", song.downloadFormat ?: JSONObject.NULL)
        put("trackNumber", song.trackNumber ?: JSONObject.NULL)
        put("radioName", song.radioName ?: JSONObject.NULL)
    }

    private fun songFromJson(json: JSONObject?): Song? {
        if (json == null) return null
        val videoId = json.optString("videoId").takeIf { it.isNotBlank() } ?: return null
        return Song(
            videoId = videoId,
            title = json.optString("title", videoId),
            artist = json.optString("artist"),
            thumbnailUrl = json.stringOrNull("thumbnailUrl"),
            durationText = json.stringOrNull("durationText"),
            artistId = json.stringOrNull("artistId"),
            albumId = json.stringOrNull("albumId"),
            albumName = json.stringOrNull("albumName"),
            isVideo = json.optBoolean("isVideo", false),
            isVideoOrigin = json.optBoolean("isVideoOrigin", false),
            localUri = json.stringOrNull("localUri"),
            localPath = json.stringOrNull("localPath"),
            downloadFormat = json.stringOrNull("downloadFormat"),
            trackNumber = if (json.isNull("trackNumber")) null else json.optInt("trackNumber"),
            radioName = json.stringOrNull("radioName")
        )
    }

    private fun JSONObject.stringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }
}
