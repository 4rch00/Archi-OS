// what the server's copy of each shared playlist held at the last sync, kept in a small file per playlist so a song deleted on this device
// can be told apart from one it never had
// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class MusicSharedSnapshot(
    /** every entry the server had at the last sync */
    val entries: Set<String> = emptySet(),
    /** entries this device couldn't add (no source for the song), so they're never mistaken for deletions */
    val missing: Set<String> = emptySet(),
)

/**
 * Stores one snapshot file per shared playlist under [folder].
 * The caller picks the folder, for example a `shared_playlists` directory inside the app's files dir.
 */
class MusicSharedPlaylistStore(private val folder: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(playlistId: String): MusicSharedSnapshot =
        runCatching { json.decodeFromString<MusicSharedSnapshot>(file(playlistId).readText()) }
            .getOrDefault(MusicSharedSnapshot())

    fun write(playlistId: String, snapshot: MusicSharedSnapshot) {
        folder.mkdirs()
        // written beside the old one and moved over it, so a crash halfway never leaves half a file
        val temp = File(folder, "${safeName(playlistId)}.tmp")
        temp.writeText(json.encodeToString(MusicSharedSnapshot.serializer(), snapshot))
        temp.renameTo(file(playlistId))
    }

    fun forget(playlistId: String) {
        file(playlistId).delete()
    }

    private fun file(playlistId: String) = File(folder, "${safeName(playlistId)}.json")

    private fun safeName(playlistId: String) = playlistId.replace(Regex("[^A-Za-z0-9_-]"), "_")
}
