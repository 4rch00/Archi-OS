package com.nuvio.app.music

/**
 * The merge behind the two-way playlist mirror, kept free of the network and the screen so it can be tested on its own.
 *
 * A playlist is mirrored by remembering what it held the last time both sides agreed (the snapshot). What each side
 * did since is then read off the difference: a song in the snapshot that one side no longer has was removed there, a
 * song one side has that the snapshot lacks was added there. Both sides' adds are kept and both sides' removals are
 * carried out, so a change made on one side is never undone by the other.
 */
internal data class PlaylistMerge(
    /** The songs the playlist holds on both sides afterwards, in order. */
    val finalIds: List<String>,
    /** Songs the YouTube playlist is missing and must be given. */
    val addToRemote: List<String>,
    /** Songs the YouTube playlist still has but that were taken out here. */
    val removeFromRemote: List<String>,
)

internal fun mergePlaylistSongs(snapshot: List<String>, local: List<String>, remote: List<String>): PlaylistMerge {
    val was = snapshot.toSet()
    val here = local.toSet()
    val there = remote.toSet()
    val removed = (was - here) + (was - there)
    val kept = (was + (here - was) + (there - was)) - removed
    // YouTube cannot be told a new order here, so its order only wins when it was changed there since the snapshot;
    // otherwise the order on this device (which may have been changed here) is kept.
    val remoteReordered = remote.filter { it in was } != snapshot.filter { it in there }
    val (first, second) = if (remoteReordered) remote to local else local to remote
    val ordered = (first.filter { it in kept } + second.filter { it in kept }).distinct()
    return PlaylistMerge(
        finalIds = ordered,
        addToRemote = ordered.filter { it !in there },
        removeFromRemote = remote.filter { it !in kept }.distinct(),
    )
}

/** Which name the mirrored playlist ends up with, and whether YouTube has to be told. */
internal data class NameMerge(val name: String, val pushToRemote: Boolean)

/** A rename on YouTube wins over one here; a rename only here is sent to YouTube. */
internal fun mergePlaylistName(snapshot: String, local: String, remote: String): NameMerge = when {
    remote != snapshot -> NameMerge(remote, pushToRemote = false)
    local != snapshot -> NameMerge(local, pushToRemote = true)
    else -> NameMerge(local, pushToRemote = false)
}

/** Whether a deletion pass may go ahead, or is too big to be believed (a list that failed to load looks like a wipe-out). */
internal fun deletionsLookSafe(linked: Int, remoteNow: Int): Boolean = remoteNow > 0 && remoteNow * 2 >= linked

/** The liked songs that were taken off YouTube since the last sync: in the last snapshot, gone from YouTube now. */
internal fun likesRemovedOnRemote(snapshot: List<String>, snapshotKnown: Boolean, remoteNow: Set<String>): Set<String> {
    if (!snapshotKnown || remoteNow.isEmpty()) return emptySet()
    val gone = snapshot.toSet() - remoteNow
    // a handful, or a quarter of the list at most; more than that is more likely a half-loaded list than real unliking
    return if (gone.size <= maxOf(10, snapshot.size / 4)) gone else emptySet()
}
