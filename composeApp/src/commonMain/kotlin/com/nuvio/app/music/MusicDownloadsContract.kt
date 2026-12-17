package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

/** Where one downloaded track is in the media3 download state machine. */
enum class MusicDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETE,
    FAILED
}

data class MusicDownloadItem(
    val song: Song,
    val status: MusicDownloadStatus,
    val progress: Float,
    val bytes: Long,
    val totalBytes: Long,
    val failureReason: Int = 0
) {
    val videoId: String get() = song.videoId
}

data class MusicDownloadsState(
    val items: List<MusicDownloadItem> = emptyList(),
    val starting: Map<String, Song> = emptyMap(),
    val paused: Boolean = false,
    val waitingForWifi: Boolean = false,
    val error: String? = null
) {
    val completed: List<MusicDownloadItem>
        get() = items.filter { it.status == MusicDownloadStatus.COMPLETE }
    val active: List<MusicDownloadItem>
        get() = items.filter {
            it.status == MusicDownloadStatus.DOWNLOADING ||
                it.status == MusicDownloadStatus.QUEUED ||
                it.status == MusicDownloadStatus.PAUSED
        }
    val failed: List<MusicDownloadItem>
        get() = items.filter { it.status == MusicDownloadStatus.FAILED }
    val busy: Boolean get() = active.isNotEmpty() || starting.isNotEmpty()
    val totalBytes: Long get() = completed.sumOf { it.totalBytes }

    fun entry(videoId: String): MusicDownloadItem? =
        items.firstOrNull { it.videoId == videoId }
}

/**
 * Offline downloads for the Music section.
 *
 * Media3 owns the download protocol and the cache on Android; iOS stores downloaded audio files
 * under Documents/MusicDownloads with a JSON index. This object owns the bit the UI needs:
 * resolving a Music track to a downloadable stream, keeping the download metadata keyed by
 * video id, and handing playback the downloaded copy when one exists.
 */
expect object MusicDownloads {
    val state: StateFlow<MusicDownloadsState>

    /** Safe to call from the service and from the screens; only builds the manager once. */
    fun init()

    fun download(song: Song)

    fun downloadAll(songs: List<Song>)

    fun cancel(videoId: String)

    fun remove(videoId: String)

    fun retry(item: MusicDownloadItem)

    fun pauseAll()

    fun resumeAll()

    fun clearCompleted()

    fun downloadedSong(videoId: String): Song?

    fun isDownloaded(videoId: String): Boolean
}
