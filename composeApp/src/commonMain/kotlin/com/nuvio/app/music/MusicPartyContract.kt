package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

/** A song waiting for the host to approve it. */
data class PartyPendingRequest(
    val id: String,
    val song: Song,
    val guestId: String,
    val guestName: String
)

/** The state the TV and the guest page need to know about the party. */
data class MusicPartyState(
    val running: Boolean = false,
    val url: String? = null,
    val locked: Boolean = false,
    val additions: Int = 0,
    val requireApproval: Boolean = false,
    val pending: List<PartyPendingRequest> = emptyList(),
    val error: String? = null
)

/**
 * Hosts a small LAN web page for Party Mode.
 *
 * The TV owns the YouTube Music session and the queue. Phones only send a video id;
 * everything else is looked up on this device, so guests never need an account or an app.
 *
 * Android and iOS run a small LAN HTTP server for the party page; guests only send a song id and
 * the host device looks everything else up.
 */
expect object MusicPartyManager {
    val state: StateFlow<MusicPartyState>

    val isLocked: Boolean
    val needsApproval: Boolean

    fun start()
    fun stop()
    fun setLocked(locked: Boolean)
    fun setRequireApproval(required: Boolean)
    fun approvePending(id: String)
    fun rejectPending(id: String)
    fun clearAdditions()
    fun addedBy(videoId: String): String?

    internal fun forgetAddition(videoId: String)
}
