package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song

/**
 * iOS has no signed-in Music account wired yet. Browsing still works anonymously through the
 * shared YouTube Music engine; the personal rows simply stay empty.
 */
actual object MusicAccountRepository {
    actual fun init() = Unit

    actual fun isSignedIn(): Boolean = false

    actual fun home(): Result<List<HomeShelf>> =
        Result.failure(IllegalStateException("Not signed in to Music"))

    actual fun library(): Result<MusicAccountLibrary> =
        Result.success(MusicAccountLibrary(liked = emptyList(), playlists = emptyList()))

    actual fun playlistSongs(playlistId: String): Result<List<Song>> =
        Result.failure(IllegalStateException("Not signed in to Music"))

    actual fun groupSongs(key: String): Result<List<Song>> =
        Result.failure(IllegalStateException("Not signed in to Music"))

    actual fun syncLike(song: Song, liked: Boolean) = Unit

    actual fun invalidate() = Unit
}
