package com.nuvio.app.features.home

import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.app.features.iptv.IptvFavoritesStore
import com.nuvio.app.features.iptv.IptvSession
import com.nuvio.app.features.iptv.IptvSettingsStore
import com.nuvio.app.features.iptv.IptvSourceStore
import com.nuvio.app.features.iptv.IptvTvFavorites
import com.nuvio.app.features.youtube.OneTubeDebugLog
import com.nuvio.app.features.youtube.YouTubeEngine
import com.nuvio.app.features.youtube.YouTubeSettingsStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal actual object HomeYouTubeContinueWatchingSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enabledState = MutableStateFlow(YouTubeSettingsStore.showHomeContinueWatching)
    private val itemState = MutableStateFlow(emptyList<HomeYouTubeContinueWatchingItem>())
    private val loadMutex = Mutex()
    private var loadedAtMs = 0L
    private var hasAttemptedLoad = false
    /** Empty answers seen before the first success; bounds the startup retries. */
    private var emptyAttempts = 0

    actual val enabled: StateFlow<Boolean> = enabledState
    actual val items: StateFlow<List<HomeYouTubeContinueWatchingItem>> = itemState

    actual fun setEnabled(enabled: Boolean) {
        YouTubeSettingsStore.showHomeContinueWatching = enabled
        enabledState.value = enabled
        if (!enabled) itemState.value = emptyList()
    }

    actual suspend fun refresh() {
        enabledState.value = YouTubeSettingsStore.showHomeContinueWatching
        if (!enabledState.value) {
            itemState.value = emptyList()
            return
        }
        // The retry is armed outside the lock; arming it from inside deadlocks, because the retry
        // would wait for the mutex this call is still holding.
        var retry = false
        // `withLock` is inline, so a bare `return` inside it returns from `refresh()` and would
        // skip the retry below. The body is a local function for that reason.
        suspend fun load() {
            loadMutex.withLock {
                if (hasAttemptedLoad && System.currentTimeMillis() - loadedAtMs < CACHE_TTL_MS) return
            // A failure must not be cached as "no videos": that hid the row for the whole TTL and
            // looked like it "eventually popped up". Only a real answer is remembered.
            val startedAt = System.currentTimeMillis()
            val loaded = runCatching { YouTubeEngine.history().flatMap { it.items } }
                .onFailure {
                    OneTubeDebugLog.line(
                        "home history failed after ${System.currentTimeMillis() - startedAt}ms: " +
                            "${it.javaClass.simpleName}: ${it.message}",
                    )
                }
            val videos = loaded.getOrElse {
                if (!hasAttemptedLoad) itemState.value = emptyList()
                retry = true
                return
            }
            // `history()` handles its own errors and returns an empty list instead of throwing, so
            // an empty answer right after launch usually means the engine was not ready — it said
            // "history failed: fromNullable result is null" a moment earlier. Treating that as a
            // real, cacheable "no videos" is what left the row blank until the History tab was
            // opened and warmed the engine. Retries are bounded so a genuinely empty history
            // settles instead of polling forever.
            if (videos.isEmpty() && !hasAttemptedLoad && emptyAttempts < MAX_EMPTY_ATTEMPTS) {
                emptyAttempts++
                OneTubeDebugLog.line("home history empty before first success; retry $emptyAttempts")
                retry = true
                return
            }
            OneTubeDebugLog.line(
                "home history ok in ${System.currentTimeMillis() - startedAt}ms, ${videos.size} videos " +
                    "(video=${videos.count { it.kind.name == "VIDEO" }}, " +
                    "live=${videos.count { it.isLive }}, shorts=${videos.count { it.isShorts }})",
            )
            val hidden = YouTubeSettingsStore.hiddenHomeContinueWatching
            itemState.value = videos.asSequence()
                .filter { it.kind.name == "VIDEO" && !it.isLive && !it.isShorts }
                // Videos taken off this row by hand; everything else still comes from history.
                .filterNot { it.videoId in hidden }
                .mapNotNull { video ->
                    val duration = video.durationMs.coerceAtLeast(0L)
                    val percent = video.percentWatched.coerceIn(0, 100)
                    val reportedPosition = video.startTimeSeconds.coerceAtLeast(0).toLong() * 1_000L
                    val percentPosition = if (duration > 0L) duration * percent / 100L else 0L
                    val position = maxOf(reportedPosition, percentPosition)
                        .let { if (duration > 0L) it.coerceAtMost(duration) else it }
                    if (percent >= 95 || (duration > 0L && position >= duration * 95 / 100)) return@mapNotNull null
                    val usableDuration = duration.takeIf { it > 0L }
                        ?: position.takeIf { it > 0L }?.plus(60_000L)
                        ?: 0L
                    val progress = if (usableDuration > 0L) {
                        (position.toFloat() / usableDuration).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    HomeYouTubeContinueWatchingItem(
                        videoId = video.videoId,
                        title = video.title,
                        author = video.author,
                        thumbnailUrl = video.thumbnailUrl,
                        positionMs = position,
                        durationMs = usableDuration,
                        progressFraction = progress,
                    )
                }
                .distinctBy(HomeYouTubeContinueWatchingItem::videoId)
                .take(20)
                .toList()
            loadedAtMs = System.currentTimeMillis()
            hasAttemptedLoad = true
            }
        }
        load()
        if (retry) {
            // Armed after the lock is released, so the retry can actually take it.
            scope.launch {
                delay(RETRY_AFTER_FAILURE_MS)
                refresh()
            }
        }
    }

    /**
     * Takes one video off the Home row only. Its OneTube History entry and the YouTube account's
     * own watch history are left untouched; the card can come back by clearing the hidden list in
     * OneTube settings.
     */
    actual fun hide(videoId: String) {
        if (videoId.isBlank()) return
        YouTubeSettingsStore.hiddenHomeContinueWatching =
            YouTubeSettingsStore.hiddenHomeContinueWatching + videoId
        itemState.value = itemState.value.filterNot { it.videoId == videoId }
    }

    private const val CACHE_TTL_MS = 60_000L

    /** How soon to try again after the engine failed to answer, well inside the cache window. */
    private const val RETRY_AFTER_FAILURE_MS = 1_500L

    /** Startup retries while the engine still answers "nothing" before its first real result. */
    private const val MAX_EMPTY_ATTEMPTS = 4
}

internal actual object HomeLiveTvFavoritesSource {
    private val itemState = MutableStateFlow(emptyList<HomeLiveTvFavoriteChannel>())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val collecting = AtomicBoolean(false)

    actual val items: StateFlow<List<HomeLiveTvFavoriteChannel>> = itemState

    private val store = DesktopStorage.store("home_live_row")
    private fun wanted() = store.getBoolean("shown_${ProfileRepository.activeProfileId}") ?: true
    private val shownState = MutableStateFlow(wanted())
    actual val shown: StateFlow<Boolean> = shownState

    actual fun setShown(shown: Boolean) {
        store.putBoolean("shown_${ProfileRepository.activeProfileId}", shown)
        shownState.value = shown
        if (shown) refresh() else itemState.value = emptyList()
    }

    init {
        ChannelSearch.find = ::find
        observeGuide()
        scope.launch {
            while (true) {
                delay(60_000L)
                publish()
            }
        }
    }

    actual fun refresh() {
        shownState.value = wanted()
        // A hidden row needs no channels.
        if (!shownState.value) { itemState.value = emptyList(); return }
        // Playlists are read only once the account gate has let the user in. Signed out, the home
        // screen behind the sign-in page must not start reading them.
        if (AuthRepository.state.value is AuthState.Authenticated) {
            IptvSession.ensureLoaded(IptvSourceStore.load())
        }
        publish()
        observeGuide()
    }

    private fun observeGuide() {
        if (!collecting.compareAndSet(false, true)) return
        scope.launch {
            snapshotFlow { IptvSession.loadCount to IptvSession.guide }
                .collect { publish() }
        }
        // Every profile has its own favourites.
        scope.launch {
            ProfileRepository.state
                .collect { publish() }
        }
    }

    private fun publish() {
        shownState.value = wanted()
        if (!shownState.value) { itemState.value = emptyList(); return }
        val guide = IptvSession.guide
        val ownFavorites = IptvFavoritesStore.load()
        val tvFavorites = IptvTvFavorites.load()
        val keys = (IptvTvFavorites.orderedMatches(guide.channels, tvFavorites) + ownFavorites).distinct()
        val byKey = guide.channels.associateBy { it.key }
        val settings = IptvSettingsStore.load()
        val hiddenGroups = settings.hiddenGroups.toSet()
        itemState.value = keys.mapNotNull { byKey[it] }.filter { it.group !in hiddenGroups }.take(30).map { it.card(guide) }
    }

    /** Every channel whose name holds all the words, the closest name first. */
    private suspend fun find(words: String): List<HomeLiveTvFavoriteChannel> = kotlinx.coroutines.withContext(Dispatchers.Default) {
        if (AuthRepository.state.value is AuthState.Authenticated) IptvSession.ensureLoaded(IptvSourceStore.load())
        val guide = IptvSession.guide
        val hidden = IptvSettingsStore.load().hiddenGroups.toSet()
        val parts = words.trim().split(' ').filter(String::isNotBlank)
        guide.channels
            .filter { channel -> channel.group !in hidden && parts.all { channel.name.contains(it, ignoreCase = true) } }
            .sortedBy { com.nuvio.app.features.search.titleDistance(it.name, words) }
            .take(40)
            .map { it.card(guide) }
    }

    private fun com.nuvio.app.features.iptv.LiveChannel.card(guide: com.nuvio.app.features.iptv.IptvGuide): HomeLiveTvFavoriteChannel {
        val channel = this
        val clock = java.text.SimpleDateFormat(if (IptvSettingsStore.load().use24HourClock) "HH:mm" else "h:mm a", java.util.Locale.getDefault())
        val now = System.currentTimeMillis()
        val channelPrograms = guide.programs[channel.key].orEmpty().sortedBy { it.startMs }
        val currentProgram = channelPrograms.firstOrNull { it.isLive(now) }
        val nextProgram = channelPrograms.firstOrNull { it.startMs > now }
        val progress = currentProgram?.let { program ->
            ((now - program.startMs).toFloat() / (program.stopMs - program.startMs).coerceAtLeast(1L))
                .coerceIn(0f, 1f)
        }
        val remaining = currentProgram?.let { program ->
            val minutes = ((program.stopMs - now) / 60_000L).coerceAtLeast(0L)
            when {
                minutes >= 60 -> tr("{0} h {1} min left", minutes / 60, minutes % 60)
                else -> tr("{0} min left", minutes)
            }
        }
        return HomeLiveTvFavoriteChannel(
            key = channel.key,
            name = channel.name,
            logo = channel.logo,
            channelNumber = channel.number,
            nowPlaying = currentProgram?.title,
            remainingLabel = remaining,
            progressFraction = progress,
            nextProgramLabel = nextProgram?.let { tr("Next: {0} {1}", clock.format(java.util.Date(it.startMs)), it.title) },
        )
    }
}
