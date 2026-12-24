package com.nuvio.app.music

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
 *
 * Liked Songs belong to one YouTube Music account (see [MusicAccountRepository]). The liked
 * entry carries an "acct" tag, a hash that is the same for that Google account on every device,
 * so a list sent by one account is never written into another's. The setting keys themselves
 * stay as they are, so older builds and the other apps keep syncing.
 *
 * The backup holds one library, the first account's, whichever account is in use here. Other
 * accounts' playlists and likes stay on this device.
 */
object MusicLibrarySync {
    const val KEY_LIKED = "music_liked"
    const val KEY_PLAYLISTS = "music_playlists"
    private const val TAG_ACCOUNT = "acct"
    val KEYS = setOf(KEY_LIKED, KEY_PLAYLISTS)

    fun export(context: Context): Map<String, JSONObject> {
        MusicLibrary.init(context)
        val ownerKey = MusicAccountRepository.syncScope(context).ownerKey
        val liked = JSONArray()
        MusicAccountRepository.backupLikes(context).filter { it.syncable() }.forEach { liked.put(encodeSong(it)) }
        val playlists = JSONArray()
        MusicLibrary.backupPlaylists().forEach { p ->
            val songs = JSONArray()
            p.songs.filter { it.syncable() }.forEach { songs.put(encodeSong(it)) }
            playlists.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("createdAt", p.createdAt)
                    .put("songs", songs)
                    .also { o -> putImportInfo(o, p) }
            )
        }
        val likedEntry = entry(liked).also { e -> ownerKey?.let { e.put(TAG_ACCOUNT, it) } }
        return mapOf(KEY_LIKED to likedEntry, KEY_PLAYLISTS to entry(playlists))
    }

    /** Whether a synced setup has any music in it. */
    fun hasMusic(data: JSONObject?): Boolean =
        data != null && KEYS.any { k ->
            runCatching {
                JSONArray(data.optJSONObject(k)?.optString("v").orEmpty()).length() > 0
            }.getOrDefault(false)
        }

    /** Writes the synced library here, keeping this device's local-file songs. True if anything changed. */
    fun import(context: Context, data: JSONObject): Boolean {
        MusicLibrary.init(context)
        var changed = false
        val scope = MusicAccountRepository.syncScope(context)
        val likedEntry = data.optJSONObject(KEY_LIKED)
        // Another account's list is skipped, never merged into this one.
        val acceptLiked = MusicAccountsLogic.acceptSyncedLikes(
            tag = likedEntry?.optString(TAG_ACCOUNT),
            activeKey = scope.ownerKey,
            accountCount = scope.accountCount
        )
        likedEntry?.takeIf { acceptLiked }?.optString("v")?.let { raw ->
            val synced = runCatching { readArray(raw).mapNotNull(::decodeSong) }.getOrNull() ?: return@let
            val ids = synced.mapTo(HashSet()) { it.videoId }
            val localOnly = MusicAccountRepository.backupLikes(context).filter { !it.syncable() && it.videoId !in ids }
            if (MusicAccountRepository.replaceBackupLikes(context, synced + localOnly)) changed = true
        }
        data.optJSONObject(KEY_PLAYLISTS)?.optString("v")?.let { raw ->
            val current = MusicLibrary.backupPlaylists().associateBy { it.id }
            val synced = runCatching {
                readArray(raw).mapNotNull { o ->
                    val id = o.optString("id").ifBlank { return@mapNotNull null }
                    val songs = o.optJSONArray("songs")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::decodeSong) }
                    }.orEmpty()
                    val ids = songs.mapTo(HashSet()) { it.videoId }
                    val localOnly = current[id]?.songs.orEmpty().filter { !it.syncable() && it.videoId !in ids }
                    val here = current[id]
                    StoredPlaylist(
                        id = id,
                        name = o.optString("name").ifBlank { "Playlist" },
                        songs = songs + localOnly,
                        createdAt = o.optLong("createdAt"),
                        // Import details are optional in the synced data, so an older device's
                        // setup keeps what this device already knows.
                        imported = if (o.has("imp")) o.optBoolean("imp") else here?.imported ?: false,
                        sourceLabel = o.optString("src").ifBlank { null } ?: here?.sourceLabel,
                        matchedCount = if (o.has("mc")) o.optInt("mc") else here?.matchedCount,
                        notFoundCount = if (o.has("nf")) o.optInt("nf") else here?.notFoundCount,
                        importStopped = if (o.has("stp")) o.optBoolean("stp") else here?.importStopped ?: false
                    )
                }
            }.getOrNull() ?: return@let
            if (MusicLibrary.replaceBackupPlaylists(synced)) changed = true
        }
        return changed
    }

    /** Writes the optional import details; a playlist made here writes nothing extra. */
    private fun putImportInfo(o: JSONObject, p: StoredPlaylist) {
        if (!p.imported) return
        o.put("imp", true)
        p.sourceLabel?.takeIf { it.isNotBlank() }?.let { o.put("src", it) }
        p.matchedCount?.let { o.put("mc", it) }
        p.notFoundCount?.let { o.put("nf", it) }
        if (p.importStopped) o.put("stp", true)
    }

    private fun StoredSong.syncable() = videoId.isNotBlank() && localUri.isNullOrBlank() && localPath.isNullOrBlank()

    private fun entry(list: JSONArray) = JSONObject().put("t", "str").put("v", list.toString())

    private fun readArray(raw: String): List<JSONObject> {
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun encodeSong(s: StoredSong): JSONObject = JSONObject().apply {
        put("id", s.videoId)
        put("t", s.title)
        put("a", s.artist)
        durationSeconds(s.durationText)?.let { put("d", it) }
        s.albumName?.takeIf { it.isNotBlank() }?.let { put("al", it) }
        s.albumId?.takeIf { it.isNotBlank() }?.let { put("alid", it) }
        s.artistId?.takeIf { it.isNotBlank() }?.let { put("arid", it) }
        if (s.isVideo) put("v", true)
    }

    private fun decodeSong(o: JSONObject): StoredSong? {
        val id = o.optString("id").ifBlank { return null }
        return StoredSong(
            videoId = id,
            title = o.optString("t").ifBlank { id },
            artist = o.optString("a"),
            thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            durationText = o.optInt("d", 0).takeIf { it > 0 }?.let { "%d:%02d".format(it / 60, it % 60) },
            artistId = o.optString("arid").ifBlank { null },
            albumId = o.optString("alid").ifBlank { null },
            albumName = o.optString("al").ifBlank { null },
            isVideo = o.optBoolean("v", false)
        )
    }

    /** "3:45" or "1:02:03" to seconds. */
    private fun durationSeconds(text: String?): Int? {
        val parts = text?.trim()?.split(':')?.map { it.toIntOrNull() ?: return null } ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0) { acc, n -> acc * 60 + n }.takeIf { it > 0 }
    }
}
