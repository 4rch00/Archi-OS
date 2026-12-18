package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song

/** A playlist that lives on the signed-in YouTube Music account. */
data class MusicAccountPlaylist(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val count: Int? = null
)

/** The account's Liked Music and playlists. */
data class MusicAccountLibrary(
    val liked: List<Song>,
    val playlists: List<MusicAccountPlaylist>
)

/**
 * The signed-in half of the Music section: the personalised Music home, Liked Music and the
 * account's playlists. Android bridges the YouTube engine's signed-in OAuth account; iOS uses
 * authenticated TV InnerTube requests with the shared device-code account engine.
 */
expect object MusicAccountRepository {
    fun init()

    fun isSignedIn(): Boolean

    /** The account's personalised Music home, without the Liked Music row (Library shows it). */
    fun home(): Result<List<HomeShelf>>

    /** The account's Liked Music and playlists. */
    fun library(): Result<MusicAccountLibrary>

    fun playlistSongs(playlistId: String): Result<List<Song>>

    /** Opens a shelf card that was stored while the account home was loaded. */
    fun groupSongs(key: String): Result<List<Song>>

    /** Best-effort sync of the heart to the account's Liked Music. The local like is immediate. */
    fun syncLike(song: Song, liked: Boolean)

    fun invalidate()
}
