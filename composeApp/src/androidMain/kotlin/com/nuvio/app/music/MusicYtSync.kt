package com.nuvio.app.music

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal enum class YtSyncStage { LIKES, PLAYLISTS, ALBUMS, ARTISTS, HISTORY, UPLOAD }

/** What one run changed, for the line under the Sync now button. */
internal data class YtSyncResult(
    val likesAdded: Int = 0,
    val likesRemoved: Int = 0,
    val playlistsCopiedHere: Int = 0,
    val playlistsSent: Int = 0,
    val playlistsDeleted: Int = 0,
    val songsSent: Int = 0,
    val historyAdded: Int = 0,
    val albumsAdded: Int = 0,
    val albumsRemoved: Int = 0,
    val albumsSent: Int = 0,
    val artistsRemoved: Int = 0,
    val artistsSent: Int = 0,
    val skippedDeletes: Int = 0,
    val failed: Int = 0,
) {
    val nothingChanged: Boolean
        get() = likesAdded + likesRemoved + playlistsCopiedHere + playlistsSent + playlistsDeleted + songsSent +
            historyAdded + albumsAdded + albumsRemoved + albumsSent + artistsRemoved + artistsSent == 0
}

internal data class YtSyncStatus(
    val running: Boolean = false,
    val stage: YtSyncStage? = null,
    val done: Int = 0,
    val total: Int = 0,
    val result: YtSyncResult? = null,
    /** The last run could not finish (offline, signed out, the account changed). */
    val failed: Boolean = false,
)

/**
 * Keeps this device's Music library in step with the signed-in YouTube Music account, as far as the YouTube sync page's
 * switches allow. Every run reads the account first, changes what is safe to change, and writes nothing it cannot
 * undo in bulk: deletions are capped per run and refused when the account's list looks half-loaded, and a playlist the
 * account will not let this app change turns into a copy that only follows the account.
 */
internal object MusicYtSync {
    private const val TAG = "MusicYtSync"
    private const val MAX_DELETES = 3
    /** A saved album is a playlist on the account, with an id that starts this way; it is not a playlist to mirror. */
    private const val ALBUM_PREFIX = "OLAK5uy"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    /** The accounts already synced since the app started. */
    private val launched: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val reported = ConcurrentHashMap<String, Long>()

    private val _status = MutableStateFlow(YtSyncStatus())
    val status: StateFlow<YtSyncStatus> = _status.asStateFlow()

    private enum class Mode { ALL, HISTORY, UPLOAD }

    private class Run(val context: Context, val accountId: String?, var state: YtSyncState) {
        var result = YtSyncResult()

        /** Where this account's songs are kept, see [MusicAccountData]. */
        val slot = MusicAccountData.slot.value

        /** Changes the library, unless another account is in use by now. */
        fun <T> write(block: () -> T): T = MusicLibrary.inSlot(slot, block) ?: error("The account changed during the sync")
    }

    fun init(context: Context) {
        MusicYtSyncSettings.init(context)
    }

    /** A full run, as the Sync now button does it. */
    fun syncNow(context: Context) {
        scope.launch { run(context, Mode.ALL) }
    }

    /** Once a launch, when "Sync library on launch" is on. */
    fun syncOnLaunch(context: Context) {
        MusicYtSyncSettings.init(context)
        if (!MusicYtSyncSettings.onLaunch.value) return
        scope.launch {
            val accountId = MusicAccountRepository.activeAccountId() ?: return@launch
            if (launched.add(accountId)) run(context, Mode.ALL, wait = true)
        }
    }

    fun pullHistory(context: Context) {
        scope.launch { run(context, Mode.HISTORY) }
    }

    /** Puts every playlist that exists only here on the account. */
    fun uploadLocal(context: Context) {
        scope.launch { run(context, Mode.UPLOAD) }
    }

    /** A play, sent to the account's history when "Send plays to YouTube history" is on. */
    fun reportPlay(song: Song) {
        if (!MusicYtSyncSettings.historyOut.value) return
        if (song.localUri != null || song.videoId.isBlank() || MusicAddonRegistry.isAddonTrack(song.videoId)) return
        val now = SystemClock.elapsedRealtime()
        val before = reported[song.videoId]
        if (before != null && now - before < 120_000L) return
        reported[song.videoId] = now
        scope.launch {
            if (MusicAccountRepository.isSignedIn()) runCatching { MusicAccountRepository.reportPlay(song.videoId) }
        }
    }

    private suspend fun run(context: Context, mode: Mode, wait: Boolean = false) {
        // after an account change the last account's run may still be stopping
        if (wait) mutex.lock() else if (!mutex.tryLock()) return
        try {
            val app = context.applicationContext
            MusicYtSyncSettings.init(app)
            MusicLibrary.init(app)
            MusicAccountRepository.init(app)
            if (!MusicAccountRepository.isSignedIn()) {
                _status.value = YtSyncStatus(failed = true)
                return
            }
            val accountId = MusicAccountRepository.activeAccountId()
            val run = Run(app, accountId, MusicYtSyncStore.load(app, accountId))
            _status.value = YtSyncStatus(running = true)
            try {
                MusicAccountRepository.invalidate()
                when (mode) {
                    Mode.ALL -> {
                        if (MusicYtSyncSettings.likes.value) syncLikes(run)
                        val mirror = MusicYtSyncSettings.playlists.value
                        val pushNew = mirror || MusicYtSyncSettings.newPlaylists.value
                        if (mirror || pushNew) syncPlaylists(run, mirror = mirror, pushNew = pushNew, includeImported = false)
                        if (MusicYtSyncSettings.savedAlbums.value) syncAlbums(run)
                        if (MusicYtSyncSettings.followedArtists.value) syncArtists(run)
                        if (MusicYtSyncSettings.historyIn.value) pullHistoryNow(run)
                    }
                    Mode.HISTORY -> pullHistoryNow(run)
                    Mode.UPLOAD -> syncPlaylists(run, mirror = false, pushNew = true, includeImported = true)
                }
                MusicYtSyncSettings.markSynced(System.currentTimeMillis())
                _status.value = YtSyncStatus(result = run.result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "The YouTube sync stopped", e)
                _status.value = YtSyncStatus(failed = true, result = run.result)
            } finally {
                // what was done is remembered even when the run stopped part way, so it is not done twice
                if (MusicAccountRepository.activeAccountId() == accountId) MusicYtSyncStore.save(app, accountId, run.state)
            }
        } finally {
            mutex.unlock()
        }
    }

    private fun progress(stage: YtSyncStage, done: Int = 0, total: Int = 0) {
        _status.update { it.copy(running = true, stage = stage, done = done, total = total) }
    }

    private fun checkAccount(run: Run) {
        check(MusicAccountRepository.activeAccountId() == run.accountId) { "The account changed during the sync" }
    }

    // ---------- liked songs ----------

    private suspend fun syncLikes(run: Run) {
        progress(YtSyncStage.LIKES)
        val remote = MusicAccountRepository.library().getOrThrow().liked.filter { it.videoId.isNotBlank() }
        val remoteIds = remote.map { it.videoId }
        val removedOnRemote = likesRemovedOnRemote(run.state.likedRemote, run.state.likedKnown, remoteIds.toSet())
        val localIds = MusicLibrary.liked.value.mapTo(HashSet()) { it.videoId }
        // taken off on another device: the account still has it from before, so it is not a new like
        val takenOffHere = MusicLibrary.syncRemovedIds() + (MusicLibrarySync.removedLikes(run.context) intersect run.state.likedRemote.toSet())
        val toAdd = remote.filter {
            it.videoId !in localIds && it.videoId !in takenOffHere && it.videoId !in removedOnRemote
        }
        checkAccount(run)
        var added = 0
        var dropped = 0
        withContext(Dispatchers.Main) {
            run.write {
                if (toAdd.isNotEmpty()) added = MusicLibrary.addLikedSongs(toAdd)
                if (removedOnRemote.isNotEmpty()) {
                    val current = MusicLibrary.liked.value
                    val next = current.filterNot { it.videoId in removedOnRemote }
                    if (next.size != current.size && MusicLibrary.replaceLiked(next)) dropped = current.size - next.size
                }
            }
        }
        run.result = run.result.copy(likesAdded = run.result.likesAdded + added, likesRemoved = run.result.likesRemoved + dropped)
        // an empty answer is more likely a failed load than an account with no likes: it never replaces the snapshot
        if (remoteIds.isNotEmpty()) run.state = run.state.copy(likedRemote = remoteIds, likedKnown = true)
    }

    // ---------- play history ----------

    private suspend fun pullHistoryNow(run: Run) {
        progress(YtSyncStage.HISTORY)
        val songs = MusicAccountRepository.history().getOrThrow()
        checkAccount(run)
        val added = withContext(Dispatchers.Main) { run.write { MusicLibrary.mergeHistory(songs) } }
        run.result = run.result.copy(historyAdded = run.result.historyAdded + added)
    }

    // ---------- saved albums and followed artists ----------

    /** An album was saved or taken out here: the account is told when "Saved albums" is on. */
    fun albumChanged(album: SavedAlbum, saved: Boolean) {
        if (!MusicYtSyncSettings.savedAlbums.value) return
        val slot = MusicAccountData.slot.value
        scope.launch {
            if (!MusicAccountRepository.isSignedIn()) return@launch
            val id = album.playlistId ?: YtMusicRepository.albumPlaylistId(album.browseId).getOrNull() ?: return@launch
            runCatching { if (saved) MusicAccountRepository.saveAlbum(id) else MusicAccountRepository.unsaveAlbum(id) }
            if (saved && album.playlistId == null) {
                // remembered, so a later sync does not look it up again
                MusicSaved.replaceAlbums(
                    MusicSaved.albums.value.map { if (it.browseId == album.browseId && it.playlistId == null) it.copy(playlistId = id) else it },
                    slot
                )
            }
        }
    }

    /** An artist was followed or dropped here: the account is told when "Subscribed artists" is on. */
    fun artistChanged(artist: SavedArtist, followed: Boolean) {
        if (!MusicYtSyncSettings.followedArtists.value || !artist.browseId.startsWith("UC")) return
        scope.launch {
            if (!MusicAccountRepository.isSignedIn()) return@launch
            runCatching {
                if (followed) MusicAccountRepository.subscribe(artist.browseId) else MusicAccountRepository.unsubscribe(artist.browseId)
            }
        }
    }

    /**
     * Saved albums both ways. An album saved on the account and not here is added here; one taken off the account since
     * the last sync is taken off here; one saved here and not on the account is saved there.
     */
    private suspend fun syncAlbums(run: Run) {
        progress(YtSyncStage.ALBUMS)
        val remote = MusicAccountRepository.playlists().getOrThrow().filter { it.id.startsWith(ALBUM_PREFIX) }
        val remoteIds = remote.map { it.id }
        val remoteSet = remoteIds.toSet()
        val state = run.state
        val gone = if (state.albumsKnown && remoteIds.isNotEmpty()) state.albumsRemote.toSet() - remoteSet else emptySet()
        val takenOff = if (gone.size <= maxOf(10, state.albumsRemote.size / 4)) gone else emptySet()
        var result = run.result
        checkAccount(run)
        var local = MusicSaved.albums.value
        if (takenOff.isNotEmpty()) {
            val next = local.filterNot { it.playlistId in takenOff }
            result = result.copy(albumsRemoved = result.albumsRemoved + (local.size - next.size))
            local = next
        }
        // saved on the account and not here: the same album under its title is the same album, otherwise it is new
        val linked = local.toMutableList()
        val added = mutableListOf<SavedAlbum>()
        val now = System.currentTimeMillis()
        for (rp in remote) {
            if (linked.any { it.playlistId == rp.id }) continue
            val sameTitle = linked.indexOfFirst { it.playlistId == null && it.title.trim().equals(rp.title.trim(), ignoreCase = true) }
            if (sameTitle >= 0) {
                linked[sameTitle] = linked[sameTitle].copy(playlistId = rp.id)
            } else {
                added += SavedAlbum("VL${rp.id}", rp.title, "", rp.thumbnailUrl, rp.id, now)
            }
        }
        result = result.copy(albumsAdded = result.albumsAdded + added.size)
        // saved here and not on the account: saved there
        val out = mutableListOf<SavedAlbum>()
        val sent = mutableListOf<String>()
        for (album in added + linked) {
            checkAccount(run)
            val known = album.playlistId
            if (known != null && known in remoteSet) { out += album; continue }
            val id = known ?: YtMusicRepository.albumPlaylistId(album.browseId).getOrNull()
            if (id == null) { out += album; continue }
            val withId = album.copy(playlistId = id)
            out += withId
            if (id in remoteSet) continue
            if (MusicAccountRepository.saveAlbum(id).isSuccess) {
                sent += id
                result = result.copy(albumsSent = result.albumsSent + 1)
            } else {
                result = result.copy(failed = result.failed + 1)
            }
            delay(300)
        }
        MusicSaved.replaceAlbums(out, run.slot)
        run.result = result
        // an empty answer is more likely a failed load than an account with no albums: it never replaces the snapshot
        if (remoteIds.isNotEmpty() || sent.isNotEmpty()) {
            run.state = run.state.copy(albumsRemote = (remoteIds + sent).distinct(), albumsKnown = true)
        }
    }

    /**
     * Followed artists, sent to the account: an artist followed here is subscribed to there. An artist the account was
     * unsubscribed from since the last sync is unfollowed here. The account's other subscriptions are not brought in,
     * since they include every YouTube channel, not only artists.
     */
    private suspend fun syncArtists(run: Run) {
        progress(YtSyncStage.ARTISTS)
        val subscribed = MusicAccountRepository.subscribedChannels().getOrThrow().mapTo(HashSet()) { it.first }
        checkAccount(run)
        val local = MusicSaved.artists.value
        val before = run.state.artistsSubscribed.toSet()
        var unfollow = if (subscribed.isEmpty()) {
            emptySet()
        } else {
            local.filter { it.browseId in before && it.browseId !in subscribed }.mapTo(HashSet()) { it.browseId }
        }
        if (unfollow.size > maxOf(5, before.size / 4)) unfollow = emptySet()
        val kept = local.filterNot { it.browseId in unfollow }
        var sent = 0
        var failed = 0
        for (artist in kept) {
            if (!artist.browseId.startsWith("UC") || artist.browseId in subscribed) continue
            checkAccount(run)
            if (MusicAccountRepository.subscribe(artist.browseId).isSuccess) {
                sent++
                subscribed += artist.browseId
            } else {
                failed++
            }
            delay(300)
        }
        MusicSaved.replaceArtists(kept, run.slot)
        run.result = run.result.copy(
            artistsRemoved = run.result.artistsRemoved + unfollow.size,
            artistsSent = run.result.artistsSent + sent,
            failed = run.result.failed + failed
        )
        run.state = run.state.copy(artistsSubscribed = kept.map { it.browseId }.filter { it in subscribed })
    }

    // ---------- playlists ----------

    private fun StoredSong.syncable() = videoId.isNotBlank() && localUri.isNullOrBlank() && localPath.isNullOrBlank()

    private suspend fun syncPlaylists(run: Run, mirror: Boolean, pushNew: Boolean, includeImported: Boolean) {
        progress(if (includeImported) YtSyncStage.UPLOAD else YtSyncStage.PLAYLISTS)
        // saved albums are playlists on the account too, but they are the Library's albums, not playlists to mirror
        val remoteList = MusicAccountRepository.playlists().getOrThrow().filter { !it.id.startsWith(ALBUM_PREFIX) }
        val remoteById = remoteList.associateBy { it.id }
        val knownRemote = remoteList.mapTo(HashSet()) { it.id }
        checkAccount(run)
        val localNow = MusicLibrary.playlists.value
        val localById = localNow.associateBy { it.id }
        var result = run.result

        // 1. playlists that are gone from one side
        val kept = mutableListOf<YtPlaylistLink>()
        var deletedRemote = 0
        var deletedLocal = 0
        val safe = deletionsLookSafe(run.state.playlists.size, remoteList.size)
        for (link in run.state.playlists) {
            val localGone = link.localId !in localById
            val remoteGone = link.remoteId !in remoteById
            when {
                localGone && remoteGone -> Unit
                !mirror -> if (!localGone) kept += link
                localGone -> {
                    if (safe && deletedRemote < MAX_DELETES) {
                        if (MusicAccountRepository.deletePlaylist(link.remoteId).isSuccess) {
                            deletedRemote++
                            result = result.copy(playlistsDeleted = result.playlistsDeleted + 1)
                        } else {
                            kept += link
                            result = result.copy(failed = result.failed + 1)
                        }
                    } else {
                        kept += link
                        result = result.copy(skippedDeletes = result.skippedDeletes + 1)
                    }
                }
                else -> {
                    // gone from the list: make sure by opening it, since a list that loaded short looks the same
                    val reallyGone = MusicAccountRepository.playlistSongs(link.remoteId).isFailure
                    if (reallyGone && safe && deletedLocal < MAX_DELETES) {
                        withContext(Dispatchers.Main) { run.write { MusicLibrary.deletePlaylist(link.localId) } }
                        deletedLocal++
                        result = result.copy(playlistsDeleted = result.playlistsDeleted + 1)
                    } else {
                        kept += link
                        if (reallyGone) result = result.copy(skippedDeletes = result.skippedDeletes + 1)
                    }
                }
            }
        }
        run.state = run.state.copy(playlists = kept.toList())
        run.result = result
        checkAccount(run)

        if (mirror) mergeLinked(run, remoteList, remoteById)

        // a playlist with the same name on both sides is one playlist: link them, and the next merge joins their songs
        if (mirror) {
            val linkedLocal = run.state.playlists.mapTo(HashSet()) { it.localId }
            val linkedRemote = run.state.playlists.mapTo(HashSet()) { it.remoteId }
            val named = mutableListOf<YtPlaylistLink>()
            for (rp in remoteList) {
                if (rp.id in linkedRemote) continue
                val match = MusicLibrary.playlists.value.firstOrNull {
                    it.id !in linkedLocal && it.name.trim().equals(rp.title.trim(), ignoreCase = true)
                } ?: continue
                linkedLocal += match.id
                linkedRemote += rp.id
                named += YtPlaylistLink(match.id, rp.id, name = "", songs = emptyList())
            }
            if (named.isNotEmpty()) {
                run.state = run.state.copy(playlists = run.state.playlists + named)
                mergeLinked(run, remoteList, remoteById, only = named.map { it.localId }.toSet())
            }
            copyNewFromAccount(run, remoteList)
        }

        if (pushNew) sendNewToAccount(run, knownRemote, includeImported)
    }

    /** Joins each linked pair: both sides' additions and removals, the newer name, and the order. */
    private suspend fun mergeLinked(
        run: Run,
        remoteList: List<MusicAccountPlaylist>,
        remoteById: Map<String, MusicAccountPlaylist>,
        only: Set<String>? = null,
    ) {
        val links = run.state.playlists.filter { only == null || it.localId in only }
        val updatedLocal = HashMap<String, StoredPlaylist>()
        val newLinks = HashMap<String, YtPlaylistLink>()
        var result = run.result
        links.forEachIndexed { index, link ->
            progress(YtSyncStage.PLAYLISTS, index + 1, links.size)
            checkAccount(run)
            val local = MusicLibrary.playlists.value.firstOrNull { it.id == link.localId } ?: return@forEachIndexed
            val remote = remoteById[link.remoteId] ?: return@forEachIndexed
            val remoteSongs = MusicAccountRepository.playlistSongs(link.remoteId).getOrNull() ?: return@forEachIndexed
            val remoteIds = remoteSongs.map { it.videoId }.filter { it.isNotBlank() }
            val syncableHere = local.songs.filter { it.syncable() }
            val merge = mergePlaylistSongs(link.songs, syncableHere.map { it.videoId }, remoteIds)
            val name = mergePlaylistName(link.name, local.name, remote.title)

            var readOnly = link.readOnly
            if (!readOnly) {
                var wrote = false
                for (id in merge.addToRemote) {
                    if (MusicAccountRepository.addToPlaylist(link.remoteId, id).isFailure) { readOnly = true; break }
                    wrote = true
                    result = result.copy(songsSent = result.songsSent + 1)
                    delay(250)
                }
                if (!readOnly) {
                    for (id in merge.removeFromRemote) {
                        if (MusicAccountRepository.removeFromPlaylist(link.remoteId, id).isFailure) { readOnly = true; break }
                        wrote = true
                        delay(250)
                    }
                }
                if (!readOnly && name.pushToRemote) {
                    if (MusicAccountRepository.renamePlaylist(link.remoteId, name.name).isFailure) readOnly = true else wrote = true
                }
                if (wrote) delay(300)
            }

            val byId = (syncableHere + local.songs).associateBy { it.videoId }
            val fromRemote = remoteSongs.associateBy { it.videoId }
            val now = System.currentTimeMillis()
            val ordered = merge.finalIds.mapNotNull { id ->
                byId[id] ?: fromRemote[id]?.let { MusicLibrary.toStoredSong(it).copy(addedAt = now) }
            }
            val next = local.copy(name = name.name, songs = ordered + local.songs.filter { !it.syncable() })
            if (next != local) updatedLocal[local.id] = next
            // a playlist the account would not let this app change follows the account from here on
            newLinks[link.localId] = link.copy(
                name = name.name,
                songs = if (readOnly) remoteIds else merge.finalIds,
                readOnly = readOnly,
            )
        }
        if (updatedLocal.isNotEmpty()) {
            withContext(Dispatchers.Main) {
                run.write { MusicLibrary.replacePlaylists(MusicLibrary.playlists.value.map { updatedLocal[it.id] ?: it }) }
            }
        }
        run.state = run.state.copy(playlists = run.state.playlists.map { newLinks[it.localId] ?: it })
        run.result = result
    }

    /** The account's playlists that have no twin here get one. */
    private suspend fun copyNewFromAccount(run: Run, remoteList: List<MusicAccountPlaylist>) {
        val linkedRemote = run.state.playlists.mapTo(HashSet()) { it.remoteId }
        val fresh = remoteList.filter { it.id !in linkedRemote }
        if (fresh.isEmpty()) return
        val made = mutableListOf<StoredPlaylist>()
        val links = mutableListOf<YtPlaylistLink>()
        fresh.forEachIndexed { index, rp ->
            progress(YtSyncStage.PLAYLISTS, index + 1, fresh.size)
            checkAccount(run)
            val songs = MusicAccountRepository.playlistSongs(rp.id).getOrNull() ?: return@forEachIndexed
            val now = System.currentTimeMillis()
            val stored = songs.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }
                .map { MusicLibrary.toStoredSong(it).copy(addedAt = now) }
            val playlist = StoredPlaylist(
                id = UUID.randomUUID().toString(),
                name = rp.title,
                songs = stored,
                createdAt = now,
            )
            made += playlist
            links += YtPlaylistLink(playlist.id, rp.id, rp.title, stored.map { it.videoId })
            delay(150)
        }
        if (made.isNotEmpty()) {
            withContext(Dispatchers.Main) {
                run.write { MusicLibrary.replacePlaylists(made.reversed() + MusicLibrary.playlists.value) }
            }
            run.state = run.state.copy(playlists = run.state.playlists + links)
            run.result = run.result.copy(playlistsCopiedHere = run.result.playlistsCopiedHere + made.size)
        }
    }

    /** Playlists that exist only here are made on the account, then given their songs. */
    private suspend fun sendNewToAccount(run: Run, knownRemote: MutableSet<String>, includeImported: Boolean) {
        val linkedLocal = run.state.playlists.mapTo(HashSet()) { it.localId }
        val todo = MusicLibrary.playlists.value.filter { p ->
            p.id !in linkedLocal && (includeImported || !p.imported) && p.songs.any { it.syncable() }
        }
        todo.forEachIndexed { index, playlist ->
            progress(if (includeImported) YtSyncStage.UPLOAD else YtSyncStage.PLAYLISTS, index + 1, todo.size)
            checkAccount(run)
            val songs = playlist.songs.filter { it.syncable() }.distinctBy { it.videoId }
            if (MusicAccountRepository.createPlaylist(playlist.name, songs.first().videoId).isFailure) {
                run.result = run.result.copy(failed = run.result.failed + 1)
                return@forEachIndexed
            }
            delay(700)
            val after = MusicAccountRepository.playlists().getOrNull()
                ?.filter { !it.id.startsWith(ALBUM_PREFIX) } ?: return@forEachIndexed
            // the new one is the playlist with this name that was not on the account a moment ago
            val created = after.firstOrNull {
                it.id !in knownRemote && it.title.trim().equals(playlist.name.trim(), ignoreCase = true)
            } ?: return@forEachIndexed
            knownRemote += created.id
            var sent = 1
            var readOnly = false
            for (song in songs.drop(1)) {
                if (MusicAccountRepository.addToPlaylist(created.id, song.videoId).isFailure) { readOnly = true; break }
                sent++
                delay(250)
            }
            run.state = run.state.copy(
                playlists = run.state.playlists + YtPlaylistLink(
                    localId = playlist.id,
                    remoteId = created.id,
                    name = playlist.name,
                    songs = songs.take(sent).map { it.videoId },
                    readOnly = readOnly,
                )
            )
            run.result = run.result.copy(
                playlistsSent = run.result.playlistsSent + 1,
                songsSent = run.result.songsSent + sent
            )
        }
    }
}
