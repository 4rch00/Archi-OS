package com.nuvio.app.features.player.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Desktop video fullscreen, kept separate from OS window fullscreen ("F11 mode").
 *
 * - [active] is true while a video player fills the window (the app navigation and the section's
 *   own chrome make way for it).
 * - F11 with a video playing toggles the video fullscreen. Entering it from a windowed window also
 *   turns on window fullscreen, so one press gives true fullscreen; leaving it returns to the
 *   window state it came from — windowed, or F11 browsing if the window was already fullscreen.
 * - F11 with no video playing toggles window fullscreen as usual.
 * - A video that starts playing while the window is in F11 mode stays in the normal layout until
 *   the user asks for fullscreen (player button, double-click, or F11).
 */
internal object DesktopPlayerFullscreen {
    /** True while a video player owns the window as a fullscreen video. */
    var active by mutableStateOf(false)
        private set

    /** Entering player fullscreen also turned on window fullscreen; leaving it turns it off. */
    private var ownsWindowFullscreen = false

    // Video players currently showing a video that fullscreen applies to (owner-based).
    private val videoOwners = mutableStateListOf<Any>()

    /** True while the active screen has a video that fullscreen applies to. */
    val hasVideo: Boolean get() = videoOwners.isNotEmpty()

    fun setVideo(owner: Any, showing: Boolean) {
        if (showing) {
            if (owner !in videoOwners) videoOwners.add(owner)
        } else if (videoOwners.remove(owner)) {
            // The video stopped or its screen closed while fullscreen: give the window back.
            if (videoOwners.isEmpty() && active) exit()
        }
    }

    fun enter() {
        if (active) return
        active = true
        if (!isDesktopAppFullscreen()) {
            ownsWindowFullscreen = true
            change(true)
        } else {
            // Already in F11/window fullscreen: leaving player fullscreen must keep it.
            ownsWindowFullscreen = false
        }
    }

    fun exit() {
        if (!active) return
        active = false
        if (ownsWindowFullscreen) {
            ownsWindowFullscreen = false
            change(false)
        }
    }

    /** The window changes after whatever is being done right now: changing it in the middle of that has brought the app down. */
    private fun change(full: Boolean) = javax.swing.SwingUtilities.invokeLater { if (isDesktopAppFullscreen() != full) toggleDesktopAppFullscreen() }

    fun toggle() {
        if (active) exit() else enter()
    }

    /**
     * F11 / Cmd+Ctrl+F. Returns true when it toggled the playing video instead of the window
     * (the caller should not toggle the window in that case).
     */
    fun handleFullscreenShortcut(): Boolean {
        if (!hasVideo) return false
        toggle()
        return true
    }

    /** Escape while player fullscreen leaves the video fullscreen (keeping F11 browsing). */
    fun handleEscapeShortcut(): Boolean {
        if (!active) return false
        exit()
        return true
    }

    /**
     * Fullscreen events from the native player controls:
     * - "toggleFullscreen": the fullscreen button, double-click, or Escape with value 1.
     * - "toggleWindowFullscreen": F11 pressed inside the native player window.
     * - "escape": Escape in the controls when the player was not fullscreen.
     *
     * Returns true when handled; false lets the event fall through (for example Escape acting as
     * Back in a windowed player).
     */
    fun handlePlayerControlsEvent(type: String, value: Double): Boolean {
        when (type) {
            "toggleFullscreen", "toggleWindowFullscreen" -> {
                if (type == "toggleFullscreen" && value >= 0.5) {
                    // Escape from the controls: leave fullscreen one layer at a time.
                    if (active) exit() else if (isDesktopAppFullscreen()) toggleDesktopAppFullscreen()
                } else {
                    toggle()
                }
                return true
            }
            "escape" -> {
                if (active) {
                    exit()
                    return true
                }
                if (isDesktopAppFullscreen()) {
                    toggleDesktopAppFullscreen()
                    return true
                }
                return false
            }
        }
        return false
    }
}

/** Registers this composable as showing a video while [showing] is true (and while composed). */
@Composable
internal fun PlayerVideoActiveEffect(showing: Boolean) {
    val owner = remember { Any() }
    DisposableEffect(owner, showing) {
        DesktopPlayerFullscreen.setVideo(owner, showing)
        onDispose { DesktopPlayerFullscreen.setVideo(owner, false) }
    }
}
