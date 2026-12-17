package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The Music library inside the Live TV setup sync, so Liked Songs and playlists match on every
 * device. Two settings, each a list of objects with an "id", so sync combines them item by item
 * like playlists and guides (LiveTvDriveSync.SOURCE_LISTS):
 *  - "music_liked": one entry per liked song, id = the video id;
 *  - "music_playlists": one entry per playlist, id = the playlist id, songs inside.
 *
 * A song is kept small: id, title, artist, length and album; no thumbnail (rebuilt from the
 * video id). Songs that are local files stay on their own device, and Recently Played stays
 * per device.
 */
object MusicLibrarySync {
    const val KEY_LIKED = "music_liked"
    const val KEY_PLAYLISTS = "music_playlists"
    val KEYS = setOf(KEY_LIKED, KEY_PLAYLISTS)

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun export(): Map<String, JsonObject> {
        MusicLibrary.init()
        val liked = buildJsonArray {
            MusicLibrary.liked.value.filter { it.syncable() }.forEach { add(encodeSong(it)) }
        }
        val playlists = buildJsonArray {
            MusicLibrary.playlists.value.forEach { p ->
                val songs = buildJsonArray {
                    p.songs.filter { it.syncable() }.forEach { add(encodeSong(it)) }
                }
                add(buildJsonObject {
                    put("id", p.id)
                    put("name", p.name)
                    put("createdAt", p.createdAt)
                    put("songs", songs)
                })
            }
        }
        return mapOf(KEY_LIKED to entry(liked), KEY_PLAYLISTS to entry(playlists))
    }

    /** Whether a synced setup has any music in it. */
    fun hasMusic(data: JsonObject?): Boolean {
        if (data == null) return false
        val root: JsonObject = data
        return KEYS.any { k ->
            runCatching {
                val raw = entryRaw(root, k) ?: return@runCatching false
                val arr = json.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")
                arr.isNotEmpty()
            }.getOrDefault(false)
        }
    }

    /** Writes the synced library here, keeping this device's local-file songs. True if anything changed. */
    fun import(data: JsonObject): Boolean {
        MusicLibrary.init()
        var changed = false
        entryRaw(data, KEY_LIKED)?.let { raw ->
            val synced = runCatching { readArray(raw).mapNotNull(::decodeSong) }.getOrNull() ?: return@let
            val ids = synced.mapTo(HashSet()) { it.videoId }
            val localOnly = MusicLibrary.liked.value.filter { !it.syncable() && it.videoId !in ids }
            if (MusicLibrary.replaceLiked(synced + localOnly)) changed = true
        }
        entryRaw(data, KEY_PLAYLISTS)?.let { raw ->
            val current = MusicLibrary.playlists.value.associateBy { it.id }
            val synced = runCatching {
                readArray(raw).mapNotNull { o ->
                    val id = o.str("id").ifBlank { return@mapNotNull null }
                    val songs = (o["songs"] as? JsonArray)?.mapNotNull { el ->
                        (el as? JsonObject)?.let(::decodeSong)
                    }.orEmpty()
                    val ids = songs.mapTo(HashSet()) { it.videoId }
                    val localOnly = current[id]?.songs.orEmpty().filter { !it.syncable() && it.videoId !in ids }
                    StoredPlaylist(
                        id = id,
                        name = o.str("name").ifBlank { "Playlist" },
                        songs = songs + localOnly,
                        createdAt = o.long("createdAt", 0L)
                    )
                }
            }.getOrNull() ?: return@let
            if (MusicLibrary.replacePlaylists(synced)) changed = true
        }
        return changed
    }

    private fun StoredSong.syncable() = videoId.isNotBlank() && localUri.isNullOrBlank() && localPath.isNullOrBlank()

    private fun entry(list: JsonArray): JsonObject = buildJsonObject {
        put("t", "str")
        put("v", list.toString())
    }

    private fun entryRaw(data: JsonObject, key: String): String? {
        val entry = data[key] as? JsonObject ?: return null
        return (entry["v"] as? JsonPrimitive)?.contentOrNull
    }

    private fun readArray(raw: String): List<JsonObject> {
        val arr = json.parseToJsonElement(raw) as? JsonArray ?: error("Expected a JSON array")
        return arr.mapNotNull { it as? JsonObject }
    }

    private fun encodeSong(s: StoredSong): JsonObject = buildJsonObject {
        put("id", s.videoId)
        put("t", s.title)
        put("a", s.artist)
        durationSeconds(s.durationText)?.let { put("d", it) }
        s.albumName?.takeIf { it.isNotBlank() }?.let { put("al", it) }
        s.albumId?.takeIf { it.isNotBlank() }?.let { put("alid", it) }
        s.artistId?.takeIf { it.isNotBlank() }?.let { put("arid", it) }
        if (s.isVideo) put("v", true)
    }

    private fun decodeSong(o: JsonObject): StoredSong? {
        val id = o.str("id").ifBlank { return null }
        val seconds = o.int("d", 0)
        return StoredSong(
            videoId = id,
            title = o.str("t").ifBlank { id },
            artist = o.str("a"),
            thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            durationText = seconds.takeIf { it > 0 }?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
            artistId = o.str("arid").ifBlank { null },
            albumId = o.str("alid").ifBlank { null },
            albumName = o.str("al").ifBlank { null },
            isVideo = o.bool("v", false)
        )
    }

    /** "3:45" or "1:02:03" to seconds. */
    private fun durationSeconds(text: String?): Int? {
        val parts = text?.trim()?.split(':')?.map { it.toIntOrNull() ?: return null } ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0) { acc, n -> acc * 60 + n }.takeIf { it > 0 }
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.int(key: String, default: Int): Int =
        (this[key] as? JsonPrimitive)?.intOrNull ?: default

    private fun JsonObject.long(key: String, default: Long): Long =
        (this[key] as? JsonPrimitive)?.longOrNull ?: default

    private fun JsonObject.bool(key: String, default: Boolean): Boolean {
        val content = (this[key] as? JsonPrimitive)?.contentOrNull ?: return default
        return when {
            content.equals("true", ignoreCase = true) -> true
            content.equals("false", ignoreCase = true) -> false
            else -> default
        }
    }
}
