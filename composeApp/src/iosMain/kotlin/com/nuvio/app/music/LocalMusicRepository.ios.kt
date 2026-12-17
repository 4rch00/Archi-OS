package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Device music scanning is Android-only for now: the library stays empty, no storage permission
 * is needed, and scan is a no-op so the shared local screen shows an empty library.
 */
actual object LocalMusicRepository {
    private val _tracks = MutableStateFlow<List<Song>>(emptyList())
    actual val tracks: StateFlow<List<Song>> = _tracks.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    actual val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    actual val error: StateFlow<String?> = _error.asStateFlow()

    actual fun requiredPermission(): String = ""

    actual fun hasPermission(): Boolean = true

    actual fun scan() {
        // Local device music scanning is Android-only for now.
    }
}
