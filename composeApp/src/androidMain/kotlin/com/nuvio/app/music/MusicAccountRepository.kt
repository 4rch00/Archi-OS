package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount
import com.liskovsoft.mediaserviceinterfaces.SignInService
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import com.nuvio.app.music.LegacyAccountScope
import com.nuvio.app.music.LegacyAccountScopes
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.ShelfLayout
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.youtube.YouTubeAccountLink
import com.nuvio.app.youtube.YouTubeProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A playlist that lives on the signed-in YouTube Music account. */
data class MusicAccountPlaylist(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val count: Int? = null
)

/** The accounts the Music section knows, as the switcher and the Account page show them. */
internal data class MusicAccountsState(
    val accounts: List<MusicAccountInfo> = emptyList(),
    val activeId: String? = null,
    /** False until the sign-in engine has been read once. */
    val ready: Boolean = false
) {
    val active: MusicAccountInfo? get() = accounts.firstOrNull { it.active }
}

/**
 * The signed-in half of the Music section.
 *
 * The catalogue browsing still comes from BitChord's InnerTube client. This repository only
 * bridges the account data the app's YouTube engine already fetches with the signed-in OAuth
 * token: the personalised Music home, Liked Music and the account's playlists. Sign-in itself
 * is the same TV device-code flow as the YouTube section.
 *
 * Several accounts can be signed in at once. The engine keeps their sign-ins (tokens stay in the
 * engine's own storage, nothing is copied here) and which one is selected. This object gives each
 * account an id of its own ([MusicAccountsLogic]), remembers a label per account in encrypted
 * preferences, and keys everything that belongs to one account by that id: the home and library
 * caches, the shelf lookup, the on-device liked songs and, through [MusicAccountData], playlists,
 * recents, listening history, recommendations and the queue. Only downloads are shared.
 */
object MusicAccountRepository {
    private const val TAG = "MusicAccount"
    private const val CACHE_MS = 60_000L
    private const val MAX_PAGES = 300
    private const val SECURE_PREFS = "nuvio_music_accounts_secure"
    private const val PLAIN_PREFS = "nuvio_music_accounts"
    private const val KEY_REGISTRY = "registry"
    private const val LIKES_DIR = "music_accounts"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val likesJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private class CachedGroups(val groups: List<MediaGroup>, val at: Long)

    /** Account home and library rows, one entry per account ([MusicAccountsLogic.cacheKey]). */
    private val groupCaches = ConcurrentHashMap<String, CachedGroups>()

    /** The shelf cards of each account's home, so a card opens the account that showed it. */
    private val shelfItems = ConcurrentHashMap<String, ConcurrentHashMap<String, MediaItem>>()

    data class Library(
        val liked: List<Song>,
        val playlists: List<MusicAccountPlaylist>
    )

    @Volatile
    private var appContext: Context? = null

    private var store: SharedPreferences? = null
    private var registry = MusicAccountRegistry()

    @Volatile
    private var registryLoaded = false

    private var engineListenerAttached = false
    private var lastActive: String? = null
    private var hasSeenActive = false
    private var synced = false

    private val _accounts = MutableStateFlow(MusicAccountsState())

    /** Every signed-in account and which one is active. Updated by [reconcile] and the actions below. */
    internal val accounts: StateFlow<MusicAccountsState> = _accounts.asStateFlow()

    private val _activeChanges = MutableSharedFlow<String?>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /**
     * Emits the new active account's id (null once nobody is signed in) each time the active
     * account changes after the first look, whoever changed it: this app's switcher, the
     * YouTube section, a finished sign-in. Everything that depends on the account reloads on it.
     */
    internal val activeAccountChanges: SharedFlow<String?> = _activeChanges.asSharedFlow()

    /** Held strongly: the engine keeps its listeners weakly. */
    private val engineListener = SignInService.OnAccountChange { _ ->
        scope.launch { runCatching { reconcile() } }
    }

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        GlobalPreferences.instance(context.applicationContext)
        YouTubeServiceManager.instance()
        MusicLibrary.init(context.applicationContext)
        ensureStore(context.applicationContext)
        if (!engineListenerAttached) {
            engineListenerAttached = runCatching {
                service().signInService.addOnAccountChange(engineListener)
            }.isSuccess
        }
    }

    fun isSignedIn(): Boolean =
        runCatching { service().signInService.isSigned }
            .getOrDefault(false)

    // ---------- accounts ----------

    /** Reads the accounts and the registry from storage once; no engine access. */
    @Synchronized
    internal fun ensureStore(context: Context) {
        if (registryLoaded) return
        val app = context.applicationContext
        val prefs = MusicSecurePreferences.open(app, SECURE_PREFS, PLAIN_PREFS)
        store = prefs
        registry = MusicAccountsLogic.decode(prefs.getString(KEY_REGISTRY, null))
        registryLoaded = true
    }

    /**
     * Looks at the accounts the engine holds and brings everything in line: new accounts get an
     * id (the one account a user already had becomes #1 here, no new sign-in), the active
     * account is found, the on-device liked songs follow it, and subscribers hear of a change.
     * Blocking and cheap when nothing changed; call it off the main thread.
     */
    @Synchronized
    internal fun reconcile(): MusicAccountsState = syncLocked(selectId = null)

    /** The id of the active account, null when signed out. Reads the engine, so call it off the main thread. */
    internal fun activeAccountId(): String? = reconcile().activeId

    /**
     * Makes [accountId] the active account. Everything that depends on the account reloads
     * through [activeAccountChanges]. Returns false if that account is no longer signed in.
     */
    @Synchronized
    internal fun switchTo(accountId: String): Boolean = syncLocked(selectId = accountId).activeId == accountId

    /** Sets or clears (blank) the user's own name for an account. */
    @Synchronized
    internal fun rename(accountId: String, label: String): Boolean {
        val context = appContext ?: return false
        ensureStore(context)
        val updated = MusicAccountsLogic.withLabel(registry, accountId, label) ?: return false
        if (updated !== registry) {
            registry = updated
            persistRegistry()
        }
        syncLocked(selectId = null)
        return true
    }

    /**
     * Signs [accountId] out of this device: the engine drops its saved sign-in, its caches and
     * the liked songs kept for it go. Its playlists and history stay saved for when it signs in
     * again, but no other account shows them. Other accounts and downloads are not touched. If it
     * was the active one, the most recently used remaining account becomes active. Returns false if it could not be removed.
     */
    @Synchronized
    internal fun remove(accountId: String): Boolean {
        val context = appContext ?: return false
        ensureStore(context)
        val now = System.currentTimeMillis()
        val pairs = readEngineAccounts()
        val result = MusicAccountsLogic.reconcile(registry, pairs.map { it.second }, now)
        val target = result.matches.firstOrNull { it.record.id == accountId } ?: return false
        val wasActive = target.engine.selected
        val successor = MusicAccountsLogic.pickSuccessor(result.matches, excludeId = accountId)

        val removed = runCatching { service().signInService.removeAccount(pairs[target.engineIndex].first) }
        if (removed.isFailure) {
            Log.w(TAG, "Could not remove account $accountId", removed.exceptionOrNull())
            return false
        }

        // Only this account's data goes.
        groupCaches.remove(MusicAccountsLogic.cacheKey("groups", accountId))
        shelfItems.remove(MusicAccountsLogic.cacheKey("shelves", accountId))
        val ownedLiveList = result.registry.likesOwner == accountId
        registry = MusicAccountsLogic.afterRemoval(result.registry, accountId, successor?.record?.id)
        if (ownedLiveList && successor != null) {
            // Its list leaves with it; the account taking over gets its own.
            MusicLibrary.init(context)
            MusicLibrary.replaceLiked(readLikes(context, successor.record.id).orEmpty())
        }
        deleteLikes(context, accountId)
        persistRegistry()

        if (wasActive) {
            if (successor != null) {
                val account = pairs[successor.engineIndex].first
                selectInEngine(account)
                registry = stamped(registry, successor.record.id, now)
                persistRegistry()
                relink(context, account)
            } else {
                relink(context, null)
            }
        }
        syncLocked(selectId = null)
        return true
    }

    /** Whose music the stores hold, for the setup sync; null when that is not known yet. Storage only. */
    @Synchronized
    internal fun syncWho(context: Context): MusicLibrarySync.Who? {
        ensureStore(context)
        MusicAccountData.init(context)
        return whoIn(MusicAccountData.slot.value, registry)
    }

    private fun whoIn(slot: String, reg: MusicAccountRegistry): MusicLibrarySync.Who? {
        val id = slot.ifEmpty { MusicAccountData.primaryId() }
        if (id == null) {
            // Never signed in here, or not looked at yet.
            val signedOut = _accounts.value.ready && _accounts.value.accounts.isEmpty() && reg.records.isEmpty()
            return if (signedOut) MusicLibrarySync.Who(slot, MusicSyncDoc.SIGNED_OUT) else null
        }
        // The liked list is swapped by its own owner; while that is somebody else it is not this account's.
        if (reg.likesOwner != null && reg.likesOwner != id) return null
        if (id == MusicSyncDoc.SIGNED_OUT) return MusicLibrarySync.Who(slot, id)
        val record = reg.records.firstOrNull { it.id == id } ?: return null
        val key = MusicAccountsLogic.shareKey(record) ?: return null
        val page = !record.pageId.isNullOrBlank()
        val byName = MusicAccountsLogic.shareKey(record.copy(pageId = null, email = null))
        return MusicLibrarySync.Who(
            slot = slot,
            key = key,
            // a brand page and its owner can share a name, so a page only goes by its own id
            alt = if (page) emptySet() else setOfNotNull(byName) - key,
            weak = !page && record.email.isNullOrBlank()
        )
    }

    /**
     * Moves every on-device Music store to [slot], the account now in use. What the last one had
     * stays saved under its own names. Work still running for it is stopped or turned away.
     */
    private fun switchStores(slot: String) {
        MusicListeningStore.useSlot(slot)
        MusicTasteSignals.useSlot(slot)
        MusicSaved.useSlot(slot)
        MusicRecentSearchesStore.useSlot(slot)
        MusicSpotifyWebSync.accountChanged()
        MusicServiceSync.accountChanged()
        MusicPlayer.followAccount()
        YouTubeProgress.accountChanged()
    }

    private fun syncLocked(selectId: String?): MusicAccountsState {
        val context = appContext ?: return _accounts.value
        ensureStore(context)
        MusicLibrary.init(context)
        MusicAccountData.init(context)
        val now = System.currentTimeMillis()
        var pairs = readEngineAccounts()
        var result = MusicAccountsLogic.reconcile(registry, pairs.map { it.second }, now)

        val target = when {
            selectId != null ->
                result.matches.firstOrNull { it.record.id == selectId }?.takeIf { !it.engine.selected }
            // Accounts exist but none is selected (the engine's own sign-out removed the active
            // one): fall back to the most recently used instead of showing "signed out".
            result.activeId == null && result.matches.isNotEmpty() ->
                MusicAccountsLogic.pickSuccessor(result.matches)
            else -> null
        }
        if (target != null) {
            selectInEngine(pairs[target.engineIndex].first)
            pairs = readEngineAccounts()
            result = MusicAccountsLogic.reconcile(result.registry, pairs.map { it.second }, now)
            result = result.copy(registry = stamped(result.registry, result.activeId, now))
            result.activeId?.let { id ->
                result.matches.firstOrNull { it.record.id == id }?.let { relink(context, pairs[it.engineIndex].first) }
            }
        }

        val active = result.activeId
        val slot = active?.let { id -> MusicAccountData.slotOf(id, result.registry.records.map { it.id }) }
        val moving = slot != null && slot != MusicAccountData.slot.value
        if (moving) {
            MusicImportTracker.cancelAll()
            MusicLibrarySync.leaving(context, whoIn(MusicAccountData.slot.value, registry))
        }
        var moved = false
        // Likes, playlists and recents change hands together, so nothing can be added in between.
        val next = MusicLibrary.exclusively {
            val swapped = swapLikes(context, result.registry, active)
            if (moving && slot != null && swapped.likesOwner == active) {
                MusicAccountData.use(slot)
                MusicLibrary.useSlot(slot)
                moved = true
            }
            swapped
        }
        if (moved && slot != null) switchStores(slot)
        if (next != registry) {
            registry = next
            persistRegistry()
        }

        val infos = result.matches.mapIndexed { index, match ->
            MusicAccountsLogic.info(
                record = match.record,
                engine = match.engine,
                position = index + 1,
                active = match.record.id == active,
                fallback = "Account ${index + 1}"
            )
        }
        val state = MusicAccountsState(accounts = infos, activeId = active, ready = true)
        _accounts.value = state
        if (hasSeenActive && lastActive != active) {
            _activeChanges.tryEmit(active)
        }
        hasSeenActive = true
        lastActive = active
        if (moving || !synced) {
            synced = true
            MusicLibrarySync.arrived(context, whoIn(MusicAccountData.slot.value, registry))
        }
        return state
    }

    private fun stamped(reg: MusicAccountRegistry, id: String?, now: Long): MusicAccountRegistry =
        if (id == null) reg else reg.copy(
            records = reg.records.map { if (it.id == id) it.copy(lastActiveAt = now) else it },
            activeId = id
        )

    private fun persistRegistry() {
        store?.edit()?.putString(KEY_REGISTRY, MusicAccountsLogic.encode(registry))?.commit()
    }

    private fun readEngineAccounts(): List<Pair<Account, MusicEngineAccount>> =
        runCatching { service().signInService.accounts.orEmpty() }
            .getOrDefault(emptyList())
            .filterNotNull()
            .map { account ->
                val youtube = account as? YouTubeAccount
                account to MusicEngineAccount(
                    name = account.name,
                    email = account.email,
                    pageId = youtube?.pageIdToken,
                    channel = youtube?.channelName,
                    avatarUrl = account.avatarImageUrl,
                    selected = account.isSelected
                )
            }

    private fun selectInEngine(account: Account) {
        runCatching { service().signInService.selectAccount(account) }
            .onFailure { Log.w(TAG, "Could not select the account", it) }
        // The feeds and stream lookups belong to the account that was in use.
        runCatching { service().invalidateCache() }
    }

    /** Keeps the Nuvio One profile's linked YouTube account in step, as the YouTube section does. */
    private fun relink(context: Context, account: Account?) {
        runCatching {
            if (account != null) YouTubeAccountLink.save(context, account) else YouTubeAccountLink.clear(context)
        }
        scope.launch {
            runCatching { ProfileSettingsSync.pushCurrentProfileToRemote() }
                .onFailure { Log.w(TAG, "Could not sync the linked account", it) }
        }
    }

    // ---------- liked songs per account ----------

    /**
     * The on-device liked list belongs to one account. When another account becomes active, the
     * list is saved under its owner and the new account's own list is loaded, so hearts never
     * cross between accounts. The other stores move in [switchStores].
     */
    private fun swapLikes(context: Context, reg: MusicAccountRegistry, active: String?): MusicAccountRegistry {
        // Songs liked without an account stay apart; the music sync offers to copy them.
        val owner = reg.likesOwner ?: MusicAccountData.primaryId().takeIf { it == MusicSyncDoc.SIGNED_OUT }
        val plan = MusicAccountsLogic.planLikesSwap(owner, active) ?: return reg
        val live = MusicLibrary.liked.value
        // Save first: if anything below fails, the old owner's list is still safe on disk.
        if (plan.saveLiveTo != null && !writeLikes(context, plan.saveLiveTo, live)) return reg
        val next = MusicAccountsLogic.likesAfterSwap(plan, live, readLikes(context, plan.loadFrom))
        MusicLibrary.replaceLiked(next)
        return reg.copy(likesOwner = plan.loadFrom)
    }

    private fun likesFile(context: Context, accountId: String): File =
        File(File(context.filesDir, LIKES_DIR), "liked_$accountId.json")

    private fun readLikes(context: Context, accountId: String): List<StoredSong>? {
        val file = likesFile(context, accountId)
        if (!file.exists()) return null
        return runCatching { likesJson.decodeFromString<List<StoredSong>>(file.readText(Charsets.UTF_8)) }
            .getOrNull()
    }

    private fun writeLikes(context: Context, accountId: String, songs: List<StoredSong>): Boolean =
        runCatching {
            val file = likesFile(context, accountId)
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(likesJson.encodeToString(songs), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.delete()
                check(temp.renameTo(file)) { "rename failed" }
            }
        }.onFailure { Log.w(TAG, "Could not save the liked songs for $accountId", it) }.isSuccess

    private fun deleteLikes(context: Context, accountId: String) {
        runCatching { likesFile(context, accountId).delete() }
    }

    // ---------- account data ----------

    /** The account's personalised Music home, without the Liked Music row (Library shows it). */
    fun home(): Result<List<HomeShelf>> = runCatching {
        val owner = activeAccountId()
        loadGroups(owner)
            .filterNot { it.isLikedGroup() }
            .mapNotNull { it.toHomeShelf(owner) }
            .filter { it.items.isNotEmpty() }
    }

    /** The account's Liked Music and playlists. */
    fun library(): Result<Library> = runCatching {
        val owner = activeAccountId()
        val groups = loadGroups(owner)
        val likedGroup = groups.firstOrNull { it.isLikedGroup() }
        // The first Music row only carries the first page of liked songs. Read the rest too,
        // otherwise likes added on another device never appear after the first connection.
        val liked = loadAllGroupItems(likedGroup)
            .mapNotNull { it.toSong() }
        // A playlist-list failure shouldn't hide the liked songs that did load.
        val playlists = runCatching { loadPlaylists() }.getOrDefault(emptyList())
        check(activeAccountId() == owner) { "The account changed while loading. Try again." }
        Library(liked = liked, playlists = playlists)
    }

    fun playlistSongs(playlistId: String): Result<List<Song>> = runCatching {
        val group = service().contentService.getPlaylist(normalizePlaylistId(playlistId))
            ?: error("This playlist couldn't be opened.")
        loadAllGroupItems(group).mapNotNull { it.toSong() }
    }

    /** Opens a shelf card that was stored while the active account's home was loaded. */
    fun groupSongs(key: String): Result<List<Song>> = runCatching {
        val source = shelfItemsFor(activeAccountId())[key]
            ?: error("This shelf has expired. Reload Home and try again.")
        val group = service().contentService.getGroup(source)
            ?: error("This shelf couldn't be opened.")
        loadAllGroupItems(group).mapNotNull { it.toSong() }
    }

    private fun shelfItemsFor(accountId: String?): ConcurrentHashMap<String, MediaItem> =
        shelfItems.getOrPut(MusicAccountsLogic.cacheKey("shelves", accountId)) { ConcurrentHashMap() }

    /** Every item in [first], following the service's continuation pages. */
    private fun loadAllGroupItems(first: MediaGroup?): List<MediaItem> {
        if (first == null) return emptyList()
        val items = mutableListOf<MediaItem>()
        var group: MediaGroup? = first
        var pages = 0
        while (true) {
            val current = group ?: break
            items += current.mediaItems.orEmpty()
            if (current.nextPageKey.isNullOrBlank() || pages++ >= MAX_PAGES) break
            group = runCatching { service().contentService.continueGroup(current) }.getOrNull()
        }
        return items
    }

    /** Best-effort sync of the heart to the account's Liked Music. The local like is immediate. */
    fun syncLike(song: Song, liked: Boolean) {
        if (song.videoId.isBlank() || song.localUri != null || !isSignedIn()) return
        // "Liked songs" in the YouTube sync page: turned off, a heart stays on this device
        if (!MusicYtSyncSettings.likes.value) return
        // The like goes to the account that is active now, even if another is chosen a moment later.
        val owner = _accounts.value.activeId
        scope.launch {
            runCatching {
                check(_accounts.value.activeId == owner) { "The account changed before the like was sent" }
                val item = YouTubeMediaItem.fromIds(song.videoId, song.artistId)
                if (liked) {
                    service().mediaItemService.setLikeObserve(item).ignoreElements().blockingAwait()
                } else {
                    // the account may hold the like on the video this song is shown in place of
                    MusicLikedVersions.videosOf(song.videoId).forEach { id ->
                        service().mediaItemService.removeLikeObserve(YouTubeMediaItem.fromIds(id, null))
                            .ignoreElements().blockingAwait()
                    }
                    service().mediaItemService.removeLikeObserve(item).ignoreElements().blockingAwait()
                }
            }.onSuccess {
                groupCaches.remove(MusicAccountsLogic.cacheKey("groups", owner))
                runCatching { service().invalidateCache() }
            }.onFailure {
                Log.w(TAG, "Could not sync like for ${song.videoId}", it)
            }
        }
    }

    // ---------- what the YouTube sync page reads and writes ----------

    /** The account's playlists, read fresh (not from the short-lived cache the library rows use). */
    fun playlists(): Result<List<MusicAccountPlaylist>> = runCatching {
        check(isSignedIn()) { "Not signed in to Music" }
        loadPlaylists()
    }

    private fun write(call: io.reactivex.Observable<Void>?): Result<Unit> = runCatching {
        check(isSignedIn()) { "Not signed in to Music" }
        checkNotNull(call).timeout(25, TimeUnit.SECONDS).ignoreElements().blockingAwait()
    }

    /** Makes a playlist named [name] on the account holding [firstVideoId]. The new playlist's id is not returned. */
    fun createPlaylist(name: String, firstVideoId: String): Result<Unit> =
        write(service().mediaItemService.createPlaylistObserve(name, firstVideoId))

    fun addToPlaylist(playlistId: String, videoId: String): Result<Unit> =
        write(service().mediaItemService.addToPlaylistObserve(playlistId, videoId))

    fun removeFromPlaylist(playlistId: String, videoId: String): Result<Unit> =
        write(service().mediaItemService.removeFromPlaylistObserve(playlistId, videoId))

    fun renamePlaylist(playlistId: String, name: String): Result<Unit> =
        write(service().mediaItemService.renamePlaylistObserve(playlistId, name))

    fun deletePlaylist(playlistId: String): Result<Unit> =
        write(service().mediaItemService.removePlaylistObserve(playlistId))

    /** The channels the account is subscribed to, as (channel id, name). A few pages at most. */
    fun subscribedChannels(): Result<List<Pair<String, String>>> = runCatching {
        check(isSignedIn()) { "Not signed in to Music" }
        var group: MediaGroup? = service().contentService.getSubscribedChannelsObserve()
            .timeout(25, TimeUnit.SECONDS)
            .blockingFirst()
        val items = mutableListOf<MediaItem>()
        var pages = 0
        while (group != null) {
            items += group.mediaItems.orEmpty()
            if (group.nextPageKey.isNullOrBlank() || ++pages >= 10) break
            group = runCatching { service().contentService.continueGroup(group) }.getOrNull()
        }
        items.mapNotNull { item ->
            val id = item.channelId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            id to item.title.orEmpty()
        }.distinctBy { it.first }
    }

    fun subscribe(channelId: String): Result<Unit> =
        write(service().mediaItemService.subscribeObserve(channelId))

    fun unsubscribe(channelId: String): Result<Unit> =
        write(service().mediaItemService.unsubscribeObserve(channelId))

    /** Saves an album, by its `OLAK5uy_…` playlist, to the account's library. */
    fun saveAlbum(playlistId: String): Result<Unit> =
        write(service().mediaItemService.savePlaylistObserve(playlistId))

    /** Takes a saved album out of the account's library (the call that removes a saved playlist). */
    fun unsaveAlbum(playlistId: String): Result<Unit> = deletePlaylist(playlistId)

    /** Adds a play of [videoId] to the account's history. */
    fun reportPlay(videoId: String): Result<Unit> =
        write(service().mediaItemService.updateHistoryPositionObserve(videoId, 1f))

    /**
     * The newest of the account's play history, music-length items only (the history is shared with every YouTube
     * video watched, and a song is not an hour-long video). A few pages at most.
     */
    fun history(): Result<List<Song>> = runCatching {
        check(isSignedIn()) { "Not signed in to Music" }
        var group: MediaGroup? = service().contentService.getHistoryObserve()
            .timeout(25, TimeUnit.SECONDS)
            .blockingFirst()
        val items = mutableListOf<MediaItem>()
        var pages = 0
        while (group != null) {
            items += group.mediaItems.orEmpty()
            if (group.nextPageKey.isNullOrBlank() || ++pages >= 3) break
            group = runCatching { service().contentService.continueGroup(group) }.getOrNull()
        }
        items
            .filter { it.durationMs in 45_000L..15 * 60_000L }
            .mapNotNull { it.toSong() }
            .distinctBy { it.videoId }
    }

    /** Forgets the active account's cached rows. Other accounts' caches are left alone. */
    fun invalidate() {
        groupCaches.remove(MusicAccountsLogic.cacheKey("groups", _accounts.value.activeId))
        // The shelf map stays: its keys are still valid for this screen session, and clearing
        // them here would break an account detail page opened after the next like.
        runCatching { service().invalidateCache() }
    }

    /** The YouTube engine acting as the profile Music has chosen (OneTube keeps its own). */
    private fun service(): com.liskovsoft.mediaserviceinterfaces.ServiceManager {
        val context = checkNotNull(appContext) { "MusicAccountRepository.init() has not been called" }
        return LegacyAccountScopes.engine(context, LegacyAccountScope.MUSIC)
    }

    private fun loadGroups(owner: String?): List<MediaGroup> {
        val cacheKey = MusicAccountsLogic.cacheKey("groups", owner)
        val now = System.currentTimeMillis()
        groupCaches[cacheKey]
            ?.takeIf { it.groups.isNotEmpty() && now - it.at < CACHE_MS }
            ?.let { return it.groups }
        check(isSignedIn()) { "Not signed in to Music" }
        val batches = service().contentService.getMusicObserve()
            .timeout(25, TimeUnit.SECONDS)
            .toList()
            .blockingGet()
        val groups = batches.flatten()
        // Another account may have been chosen while this was loading; its rows are not ours to
        // keep or show.
        check(activeAccountId() == owner) { "The account changed while loading. Try again." }
        groupCaches[cacheKey] = CachedGroups(groups, now)
        return groups
    }

    private fun loadPlaylists(): List<MusicAccountPlaylist> {
        var group = service().contentService.getPlaylistsObserve()
            .timeout(20, TimeUnit.SECONDS)
            .blockingFirst()
        val items = mutableListOf<MediaItem>()
        var pages = 0
        while (group != null) {
            items += group.mediaItems.orEmpty()
            if (group.nextPageKey.isNullOrBlank() || pages++ >= MAX_PAGES) break
            group = runCatching { service().contentService.continueGroup(group) }.getOrNull()
        }
        return items
            .mapNotNull { item ->
                val id = item.accountPlaylistId() ?: return@mapNotNull null
                if (item.title.orEmpty().contains("liked", ignoreCase = true)) {
                    return@mapNotNull null
                }
                // YouTube's Watch later holds videos, not music, so it has no place among the music playlists
                if (id == "WL" || item.title.orEmpty().trim().equals("Watch later", ignoreCase = true)) {
                    return@mapNotNull null
                }
                MusicAccountPlaylist(
                    id = id,
                    title = item.title.orEmpty().ifBlank { "Playlist" },
                    thumbnailUrl = item.cardImageUrl ?: item.backgroundImageUrl
                )
            }
            .distinctBy { it.id }
    }

    /**
     * A playlist's plain id (`PL…`, `OLAK5uy_…`), however the card carries it: some Music
     * playlist tiles only expose the `VL…` browse id, which must not be fed back in.
     */
    private fun MediaItem.accountPlaylistId(): String? {
        val direct = playlistId?.takeIf { it.isNotBlank() }
        if (direct != null) return normalizePlaylistId(direct)
        val browse = reloadPageKey?.takeIf { it.isNotBlank() } ?: channelId?.takeIf { it.isNotBlank() }
        return browse?.takeIf { it.startsWith("VL") }?.removePrefix("VL")?.takeIf { it.isNotBlank() }
    }

    private fun normalizePlaylistId(id: String): String =
        if (id.startsWith("VL") && id.length > 2) id.removePrefix("VL") else id

    private fun MediaGroup.isLikedGroup(): Boolean =
        title.orEmpty().contains("liked", ignoreCase = true)

    private fun MediaGroup.toHomeShelf(owner: String?): HomeShelf? {
        val items = mediaItems.orEmpty().mapNotNull { it.toShelfItem(owner) }
        if (items.isEmpty()) return null
        val tracks = items.count { it.videoId != null }
        val videos = items.count { it.isVideo }
        val layout = when {
            tracks * 2 > items.size -> ShelfLayout.LIST
            videos * 2 > items.size -> ShelfLayout.VIDEO
            else -> ShelfLayout.CARDS
        }
        return HomeShelf(
            title = title.orEmpty().ifBlank { "Music" },
            items = items,
            layout = layout
        )
    }

    private fun MediaItem.toShelfItem(owner: String?): ShelfItem? {
        val label = title?.takeIf { it.isNotBlank() } ?: return null
        val id = videoId?.takeIf { it.isNotBlank() }
        val browseKey = if (id != null) {
            null
        } else {
            val playlist = accountPlaylistId()
            val key = if (playlist != null) {
                "account:playlist:$playlist"
            } else {
                "account:group:${reloadPageKey ?: channelId ?: label}"
            }
            shelfItemsFor(owner)[key] = this
            key
        }
        return ShelfItem(
            title = label,
            subtitle = author.orEmpty().ifBlank { secondTitle?.toString().orEmpty() },
            thumbnailUrl = cardImageUrl ?: backgroundImageUrl,
            videoId = id,
            browseId = browseKey,
            isVideo = type == MediaItem.TYPE_VIDEO
        )
    }

    private fun MediaItem.toSong(): Song? {
        val id = videoId?.takeIf { it.isNotBlank() } ?: return null
        val label = title?.takeIf { it.isNotBlank() } ?: return null
        val byline = author?.takeIf { it.isNotBlank() }
            ?: secondTitle?.toString()?.substringBefore(" • ")?.trim().orEmpty()
        return Song(
            videoId = id,
            title = label,
            artist = byline,
            thumbnailUrl = cardImageUrl ?: backgroundImageUrl,
            durationText = formatDuration(durationMs),
            artistId = channelId,
            isVideo = type == MediaItem.TYPE_VIDEO
        )
    }

    private fun formatDuration(milliseconds: Long): String? {
        if (milliseconds <= 0L) return null
        val totalSeconds = milliseconds / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }
}
