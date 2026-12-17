package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

/**
 * Audio on the device and on USB drives.
 *
 * Android asks MediaStore first and walks mounted volumes for files it misses. iOS has no
 * device-music scanner wired yet, so the library stays empty and no permission is requested.
 */
expect object LocalMusicRepository {
    val tracks: StateFlow<List<Song>>

    val scanning: StateFlow<Boolean>

    val error: StateFlow<String?>

    fun requiredPermission(): String

    fun hasPermission(): Boolean

    fun scan()
}
