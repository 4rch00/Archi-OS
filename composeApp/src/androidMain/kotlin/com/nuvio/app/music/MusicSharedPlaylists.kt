// the network side of shared playlists, as an interface only: nothing here talks to a server yet
// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

/** Outcome of one transport call. Keeps network failures out of the sync logic. */
sealed interface MusicSharedReply<out T> {
    data class Ok<T>(val value: T) : MusicSharedReply<T>

    /** the server refused; [code] is its reason, such as "not_member" or "signed_out" */
    data class Refused(val status: Int, val code: String) : MusicSharedReply<Nothing>

    /** no connection could be made */
    data object Offline : MusicSharedReply<Nothing>
}

/** One outgoing edit: the diff op plus the song to add, when the op adds one. */
data class MusicSharedPushOp(
    val kind: MusicSharedOp.Kind,
    val entryId: String,
    /** where the song goes; null for a remove */
    val placement: MusicSharedPlacement?,
    val track: MusicSharedTrack? = null,
)

/**
 * What a shared playlist sync needs from a server.
 *
 * Implementations own authentication and transport. They must not expose their
 * credentials or signing secrets to the callers of this interface.
 */
interface MusicSharedPlaylistTransport {
    suspend fun createPlaylist(name: String, visibility: String, tracks: List<MusicSharedEntry>): MusicSharedReply<MusicSharedPlaylist>

    suspend fun playlist(remoteId: String): MusicSharedReply<MusicSharedPlaylist>

    suspend fun myPlaylists(): MusicSharedReply<List<MusicSharedPlaylistSummary>>

    /**
     * Changes since [since]. Pass the [etag] from the last reply so an unchanged
     * playlist can answer with [MusicSharedChangesCheck.NotModified].
     */
    suspend fun changes(remoteId: String, since: Int, etag: String?): MusicSharedReply<MusicSharedChangesCheck>

    suspend fun pushChanges(remoteId: String, ops: List<MusicSharedPushOp>): MusicSharedReply<MusicSharedChangesReply>

    suspend fun invite(remoteId: String): MusicSharedReply<MusicSharedInviteReply>

    suspend fun join(remoteId: String, invite: String): MusicSharedReply<MusicSharedPlaylist>

    suspend fun leave(remoteId: String): MusicSharedReply<Unit>

    suspend fun deletePlaylist(remoteId: String): MusicSharedReply<Unit>
}
