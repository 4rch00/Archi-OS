package com.nuvio.app.music

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The song's music video in the player's own picture, above the controls (the portrait view). It never starts by
 * itself: it plays only for the video somebody asked for in the More sheet, and the same button turns into full screen
 * once its picture is up.
 */
internal object MusicHeroVideo {
    private val _requested = MutableStateFlow<String?>(null)

    /** The id of the video that was asked for, or null. */
    val requested: StateFlow<String?> = _requested.asStateFlow()

    private val _showing = MutableStateFlow(false)

    /** True while the picture is up over the cover. */
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    /**
     * True from the moment the picture is asked for until it is put away, so the next songs show their videos too
     * without being asked again.
     */
    @Volatile
    var following = false
        private set

    fun request(videoId: String) {
        following = true
        _requested.value = videoId
    }

    /**
     * A small, recent grab of the video's picture while it is up, so the reflection under the player can move with
     * it. Null when the cover is showing.
     */
    var frame: androidx.compose.ui.graphics.ImageBitmap? by androidx.compose.runtime.mutableStateOf(null)
        private set

    fun putFrame(value: androidx.compose.ui.graphics.ImageBitmap?) {
        frame = value
    }

    fun clear() {
        following = false
        _requested.value = null
        _showing.value = false
        frame = null
    }

    fun setShowing(value: Boolean) {
        _showing.value = value
        if (!value) frame = null
    }
}
