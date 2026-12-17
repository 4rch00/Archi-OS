package com.nuvio.app.music

/**
 * Public Spotify playlist import is not available on iOS yet. Attempts fail cleanly so the
 * shared integrations screen can show the error.
 */
actual object MusicSpotifyImport {
    actual suspend fun import(
        playlistUrl: String,
        onProgress: suspend (done: Int, total: Int) -> Unit
    ): Result<SpotifyImportResult> = Result.failure(
        IllegalStateException("Spotify playlist import isn't available on this device yet.")
    )
}
