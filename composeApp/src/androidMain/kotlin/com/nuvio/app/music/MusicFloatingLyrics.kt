// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.provider.Settings
import com.nuvio.app.MainActivity
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The pure rules behind the floating lyrics pill; no Android views, so they can be unit tested. */
internal object MusicFloatingLyricsLogic {
    /** The extrapolation between two player position reports never runs further than this. */
    const val MaxExtrapolationMs = 600L

    data class PillText(val primary: String, val secondary: String?)

    /** Index of the last line that has started at [positionMs], or -1 before the first one. [timesMs] must be sorted. */
    fun currentLineIndex(timesMs: List<Long>, positionMs: Long): Int {
        var low = 0
        var high = timesMs.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (timesMs[mid] <= positionMs) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found
    }

    /**
     * The player reports its position about twice a second, so between reports the position is
     * carried on from the last one while playing. A stalled player is not carried on.
     */
    fun estimatePositionMs(anchorMs: Long, anchoredAtMs: Long, nowMs: Long, playing: Boolean): Long {
        if (!playing) return anchorMs
        val elapsed = (nowMs - anchoredAtMs).coerceIn(0L, MaxExtrapolationMs)
        return anchorMs + elapsed
    }

    /** Left edge of the pill when it rests on the chosen screen edge. */
    fun anchoredX(dockEnd: Boolean, width: Int, screenWidth: Int, gap: Int): Int =
        if (dockEnd) (screenWidth - gap - width).coerceAtLeast(0) else gap

    /** True when a pill whose left edge is [x] sits nearer the right side of the screen. */
    fun dockEndFor(x: Int, width: Int, screenWidth: Int): Boolean = x + width / 2 > screenWidth / 2

    /** Keeps the pill between the status bar and the navigation bar. */
    fun clampY(y: Int, height: Int, screenHeight: Int, topInset: Int, bottomInset: Int): Int {
        val bottom = screenHeight - bottomInset - height
        return if (bottom < topInset) topInset else y.coerceIn(topInset, bottom)
    }

    /** The lyric line when there is one, otherwise the song's title and artist. */
    fun pillText(line: String?, title: String, artist: String): PillText {
        val lyric = line?.trim().orEmpty()
        if (lyric.isNotEmpty()) return PillText(lyric, null)
        return PillText(title.trim(), artist.trim().takeIf { it.isNotEmpty() })
    }

    /** The pill is only up while the switch is on, the permission is held, a song is loaded, the app is away and it wasn't closed. */
    fun shouldShow(
        enabled: Boolean,
        overlayAllowed: Boolean,
        hasSong: Boolean,
        appInForeground: Boolean,
        dismissed: Boolean,
    ): Boolean = enabled && overlayAllowed && hasSong && !appInForeground && !dismissed

    /** Lyrics the explicit filter is keeping back. An unknown explicit flag counts as explicit, as it does in the lyrics view model. */
    fun hiddenForExplicit(filterOn: Boolean, isExplicit: Boolean?): Boolean = filterOn && isExplicit != false
}

/**
 * Floating lyrics: the lyric line being sung, in a small pill drawn over other apps while music
 * plays and the app is in the background. It is attached to the playback service, so the pill
 * lives exactly as long as playback does, and it is removed when the service is destroyed.
 */
internal object MusicFloatingLyrics {
    private const val PrefsName = "nuvio_music_floating_lyrics"
    private const val KeyEnabled = "enabled"
    private const val KeyDockEnd = "dock_end"
    private const val KeyY = "y"
    private const val TickVisibleMs = 150L
    private const val TickHiddenMs = 600L

    data class Snapshot(
        val primary: String = "",
        val secondary: String? = null,
        val playing: Boolean = false,
    )

    private val enabledState = MutableStateFlow(false)
    private val foreground = MutableStateFlow(true)
    private val dismissed = MutableStateFlow(false)
    private val snapshotState = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = snapshotState.asStateFlow()

    private var prefsLoaded = false
    private var dockEnd = true
    private var savedY: Int? = null

    private var appContext: Context? = null
    private var scope: CoroutineScope? = null
    private var window: MusicFloatingPillWindow? = null

    // timed lyric lines of the loaded song, empty when there are none to show
    private var lines: List<LyricLine> = emptyList()
    private var lineTimes: List<Long> = emptyList()

    // the last position the player reported, and when it did, so the pill can carry the playhead on between reports
    private var anchorSeenMs = -1L
    private var anchorMs = 0L
    private var anchorAtMs = 0L

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            window?.reposition()
        }

        override fun onLowMemory() = Unit
    }

    private val actions = object : MusicFloatingPillActions {
        override fun onOpenApp() {
            val context = appContext ?: return
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            runCatching { context.startActivity(open) }
        }

        override fun onTogglePlay() {
            if (MusicVideoHost.state.value.active) MusicVideoHost.togglePlay() else MusicPlayer.toggle()
        }

        override fun onNext() {
            if (MusicVideoHost.state.value.active) MusicVideoHost.next() else MusicPlayer.next()
        }

        override fun onPrevious() {
            if (MusicVideoHost.state.value.active) MusicVideoHost.previous() else MusicPlayer.previous()
        }

        // hidden until the app is opened again, the same as the other pill controls
        override fun onClose() {
            dismissed.value = true
            hide()
        }

        override fun onMoved(dockEnd: Boolean, y: Int) {
            this@MusicFloatingLyrics.dockEnd = dockEnd
            savedY = y
            val context = appContext ?: return
            runCatching {
                prefs(context).edit()
                    .putBoolean(KeyDockEnd, dockEnd)
                    .putInt(KeyY, y)
                    .apply()
            }
        }
    }

    /** The switch's state. Reads the saved value the first time it is asked for. */
    fun enabled(context: Context): StateFlow<Boolean> {
        ensureLoaded(context)
        return enabledState.asStateFlow()
    }

    fun setEnabled(context: Context, on: Boolean) {
        ensureLoaded(context)
        enabledState.value = on
        runCatching { prefs(context).edit().putBoolean(KeyEnabled, on).apply() }
    }

    /** False until the user grants display over other apps in system settings. */
    fun canDrawOverlay(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    /** Called from the playback service's onCreate. Calling it again while attached does nothing. */
    fun attach(service: Context) {
        if (scope != null) return
        val app = service.applicationContext
        ensureLoaded(app)
        appContext = app
        app.registerComponentCallbacks(componentCallbacks)
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = owner

        owner.launch {
            AppForegroundMonitor.events().collect { visibility ->
                val inForeground = visibility == AppVisibility.Foreground
                foreground.value = inForeground
                if (inForeground) dismissed.value = false
            }
        }
        owner.launch {
            MusicPlayer.state.map { it.song }
                .distinctUntilChangedBy { it?.videoId }
                .collectLatest { song -> loadLyrics(song) }
        }
        owner.launch {
            while (isActive) {
                val visible = render()
                delay(if (visible) TickVisibleMs else TickHiddenMs)
            }
        }
    }

    /** Called from the playback service's onDestroy. Removes the window; nothing is left behind. */
    fun detach() {
        hide()
        scope?.cancel()
        scope = null
        appContext?.let { runCatching { it.unregisterComponentCallbacks(componentCallbacks) } }
        appContext = null
        lines = emptyList()
        lineTimes = emptyList()
        anchorSeenMs = -1L
    }

    private fun ensureLoaded(context: Context) {
        if (prefsLoaded) return
        prefsLoaded = true
        runCatching {
            val saved = prefs(context)
            enabledState.value = saved.getBoolean(KeyEnabled, false)
            dockEnd = saved.getBoolean(KeyDockEnd, true)
            savedY = if (saved.contains(KeyY)) saved.getInt(KeyY, 0) else null
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)

    private suspend fun loadLyrics(song: Song?) {
        lines = emptyList()
        lineTimes = emptyList()
        anchorSeenMs = -1L
        if (song == null) return
        if (MusicFloatingLyricsLogic.hiddenForExplicit(MusicSettings.filterExplicitLyrics.value, song.isExplicit)) return
        val found = runCatching { MusicLyricsRepository.lyrics(song) }.getOrNull() ?: return
        // untimed lyrics have no line to follow, so the pill shows the title and artist instead
        if (!found.hasTiming) return
        lines = found.lines.sortedBy { it.timeMs }
        lineTimes = lines.map { it.timeMs }
        render()
    }

    /** Shows, updates or hides the pill for the current state. Returns whether it is on screen. */
    private fun render(): Boolean {
        val app = appContext ?: return false
        val player = MusicPlayer.state.value
        val song = player.song
        val visible = MusicFloatingLyricsLogic.shouldShow(
            enabled = enabledState.value,
            overlayAllowed = canDrawOverlay(app),
            hasSong = song != null,
            appInForeground = foreground.value,
            dismissed = dismissed.value,
        )
        if (!visible || song == null) {
            hide()
            return false
        }
        val now = SystemClock.elapsedRealtime()
        if (player.positionMs != anchorSeenMs) {
            anchorSeenMs = player.positionMs
            anchorMs = player.positionMs
            anchorAtMs = now
        }
        val position = MusicFloatingLyricsLogic.estimatePositionMs(anchorMs, anchorAtMs, now, player.isPlaying)
        val index = MusicFloatingLyricsLogic.currentLineIndex(lineTimes, position)
        val text = MusicFloatingLyricsLogic.pillText(lines.getOrNull(index)?.text, song.title, song.artist)
        snapshotState.value = Snapshot(text.primary, text.secondary, player.isPlaying)
        show(app)
        return true
    }

    private fun show(app: Context) {
        if (window != null) return
        val pill = MusicFloatingPillWindow(app, dockEnd, savedY, snapshot, actions)
        if (pill.show()) window = pill
    }

    private fun hide() {
        window?.remove()
        window = null
    }
}
