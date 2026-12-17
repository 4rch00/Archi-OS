package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS has no offline Music download store yet. The downloads screens see an empty, idle
 * state and every action is a safe no-op so the shared Music UI compiles and behaves.
 */
actual object MusicDownloads {
    private val _state = MutableStateFlow(MusicDownloadsState())
    actual val state: StateFlow<MusicDownloadsState> = _state.asStateFlow()

    actual fun init() {}

    actual fun download(song: Song) {}

    actual fun downloadAll(songs: List<Song>) {}

    actual fun cancel(videoId: String) {}

    actual fun remove(videoId: String) {}

    actual fun retry(item: MusicDownloadItem) {}

    actual fun pauseAll() {}

    actual fun resumeAll() {}

    actual fun clearCompleted() {}

    actual fun downloadedSong(videoId: String): Song? = null

    actual fun isDownloaded(videoId: String): Boolean = false
}
