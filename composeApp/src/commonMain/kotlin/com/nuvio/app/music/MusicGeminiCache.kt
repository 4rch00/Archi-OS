package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Last verified Gemini rows for one profile, so opening Music does not spend API quota. */
internal object MusicGeminiCache {
    private const val PREFS = "nuvio_music_gemini_cache"
    private val json = Json { ignoreUnknownKeys = true }

    private fun key(profileId: Int): String = "picks_$profileId"

    fun load(profileId: Int): GeminiMusicPicks? = runCatching {
        val raw = MusicPrefs.getString(PREFS, key(profileId)) ?: return@runCatching null
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching null
        val tracks = (root["tracks"] as? JsonArray).toSongs()
        val albums = buildList {
            val array = root["albums"] as? JsonArray ?: return@buildList
            for (element in array) {
                val item = element as? JsonObject ?: continue
                val songs = (item["tracks"] as? JsonArray).toSongs()
                if (songs.isEmpty()) continue
                add(
                    GeminiAlbum(
                        id = item.str("id"),
                        name = item.str("name"),
                        artist = item.str("artist"),
                        artworkUrl = item.str("artworkUrl").takeIf { it.isNotBlank() },
                        tracks = songs,
                    ),
                )
            }
        }
        GeminiMusicPicks(tracks = tracks, albums = albums)
    }.getOrNull()

    fun save(profileId: Int, picks: GeminiMusicPicks) = runCatching {
        val root = buildJsonObject {
            put("tracks", picks.tracks.toJson())
            put(
                "albums",
                buildJsonArray {
                    picks.albums.forEach { album ->
                        add(
                            buildJsonObject {
                                put("id", album.id)
                                put("name", album.name)
                                put("artist", album.artist)
                                put("artworkUrl", album.artworkUrl ?: "")
                                put("tracks", album.tracks.toJson())
                            },
                        )
                    }
                },
            )
        }
        MusicPrefs.putString(PREFS, key(profileId), root.toString())
    }

    fun clear(profileId: Int) {
        MusicPrefs.remove(PREFS, key(profileId))
    }

    private fun List<Song>.toJson(): JsonArray = buildJsonArray {
        forEach { song ->
            add(
                buildJsonObject {
                    put("videoId", song.videoId)
                    put("title", song.title)
                    put("artist", song.artist)
                    put("thumbnailUrl", song.thumbnailUrl ?: "")
                    put("durationText", song.durationText ?: "")
                    put("albumName", song.albumName ?: "")
                },
            )
        }
    }

    private fun JsonObject.str(key: String): String =
        (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonArray?.toSongs(): List<Song> {
        val array = this ?: return emptyList()
        return buildList {
            for (element in array) {
                val item = element as? JsonObject ?: continue
                val videoId = item.str("videoId").takeIf { it.isNotBlank() } ?: continue
                add(
                    Song(
                        videoId = videoId,
                        title = item.str("title"),
                        artist = item.str("artist"),
                        thumbnailUrl = item.str("thumbnailUrl").takeIf { it.isNotBlank() },
                        durationText = item.str("durationText").takeIf { it.isNotBlank() },
                        albumName = item.str("albumName").takeIf { it.isNotBlank() },
                    ),
                )
            }
        }
    }
}
