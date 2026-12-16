package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

interface PlayerEngineController {
    val playbackEngine: AndroidPlaybackEngine? get() = null
    val supportsNightMode: Boolean get() = true
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun seekBy(offsetMs: Long)
    fun retry()
    fun isPictureInPictureSupported(): Boolean = false
    fun startPictureInPicture() {}
    fun setVideoZoom(scale: Float) {}
    fun showCastDialog() {}
    fun setPlaybackSpeed(speed: Float)
    fun currentPlayerVolume(): PlayerAudioLevel = PlayerAudioLevel(
        fraction = 1f,
        isMuted = false,
    )
    fun setPlayerVolume(level: Float): PlayerAudioLevel = PlayerAudioLevel(
        fraction = 1f,
        isMuted = false,
    )
    fun setMuted(muted: Boolean) {}
    fun getAudioTracks(): List<AudioTrack>
    fun getSubtitleTracks(): List<SubtitleTrack>
    fun applyAudioLanguagePreferences(languages: List<String>)
    fun selectAudioTrack(index: Int)
    fun selectSubtitleTrack(index: Int)
    fun setSubtitleUri(url: String)
    fun clearExternalSubtitle()
    fun clearExternalSubtitleAndSelect(trackIndex: Int)
    fun applySubtitleStyle(style: SubtitleStyleState) {}
    fun applySubtitlePreferences(
        preferredLanguage: String,
        secondaryPreferredLanguage: String? = null,
        useForcedSubtitles: Boolean,
        autoSelectionApplied: Boolean,
        hasActiveSubtitle: Boolean,
        useCustomSubtitles: Boolean = false,
    ) {}
    /**
     * Enables or disables hardware-keyboard shortcuts that a platform handles outside Compose
     * (currently only iOS/mpv). Disabled while an overlay owns the keyboard or the controls
     * are locked.
     */
    fun setKeyboardShortcutsEnabled(enabled: Boolean) {}

    /**
     * Routes a shortcut the platform recognised back into the player runtime, so a key press
     * takes exactly the same path as the equivalent tap or gesture.
     */
    fun setKeyboardShortcutHandler(handler: ((PlayerKeyboardShortcut) -> Unit)?) {}
    fun setSubtitleDelayMs(delayMs: Int) {}
    /** Whether [setAudioDelayMs] has an effect; the player hides the audio delay control otherwise. */
    val supportsAudioDelay: Boolean get() = false
    /** Plays the audio [delayMs] later than the video; negative values play it earlier. */
    fun setAudioDelayMs(delayMs: Int) {}
    /** Whether [setAudioAmplificationDb] has an effect; the player hides the amplification control otherwise. */
    val supportsAudioAmplification: Boolean get() = false
    /** Boosts the audio by [db] decibels, from 0 (off) to [AUDIO_AMPLIFICATION_MAX_DB]. */
    fun setAudioAmplificationDb(db: Int) {}
    /** Whether the audio playing now goes through a downmix whose center level [setCenterMixLevelDb] changes. */
    fun isCenterMixActive(): Boolean = false
    /** Center channel level in the downmix, from [CENTER_MIX_LEVEL_MIN_DB] to [CENTER_MIX_LEVEL_MAX_DB]. */
    fun setCenterMixLevelDb(db: Int) {}
    fun configureIosVideoOutput(settings: PlayerSettingsUiState) {}
    fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {}
    fun clearNowPlayingInfo() {}
    suspend fun getMediaInfo(): PlayerMediaInfo = PlayerMediaInfo()
    /** The loaded file's chapters, unsorted; empty when the engine cannot read them. */
    suspend fun getChapters(): List<PlayerChapter> = emptyList()
}

internal fun sanitizePlaybackHeaders(headers: Map<String, String>?): Map<String, String> {
    val rawHeaders = headers ?: return emptyMap()
    if (rawHeaders.isEmpty()) return emptyMap()

    val sanitized = LinkedHashMap<String, String>(rawHeaders.size)
    rawHeaders.forEach { (rawKey, rawValue) ->
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return@forEach
        if (key.equals("Range", ignoreCase = true)) return@forEach
        // OkHttp rejects non-ASCII header names/values outright (a stream's Referer/Origin with
        // stray characters crashes request building). Drop invalid entries; Referer/Origin values
        // are normalized first, as on TV (PlayerMediaSourceFactory).
        if (!isValidHttpHeaderName(key)) return@forEach
        val normalizedValue = if (!isValidHttpHeaderValue(value) &&
            (key.equals("Referer", ignoreCase = true) || key.equals("Origin", ignoreCase = true))
        ) {
            normalizeHttpUrlHeaderValue(value) ?: return@forEach
        } else {
            value
        }
        if (!isValidHttpHeaderValue(normalizedValue)) return@forEach
        sanitized[key] = normalizedValue
    }
    return sanitized
}

internal fun sanitizePlaybackResponseHeaders(headers: Map<String, String>?): Map<String, String> {
    val rawHeaders = headers ?: return emptyMap()
    if (rawHeaders.isEmpty()) return emptyMap()

    val sanitized = LinkedHashMap<String, String>(rawHeaders.size)
    rawHeaders.forEach { (rawKey, rawValue) ->
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return@forEach
        if (!isValidHttpHeaderName(key) || !isValidHttpHeaderValue(value)) return@forEach
        sanitized[key] = value
    }
    return sanitized
}

private fun isValidHttpHeaderName(name: String): Boolean {
    if (name.isEmpty()) return false
    for (i in name.indices) {
        if (name[i] !in '\u0021'..'\u007e') return false
    }
    return true
}

private fun isValidHttpHeaderValue(value: String): Boolean {
    for (i in value.indices) {
        val c = value[i]
        if (c != '\t' && c !in '\u0020'..'\u007e') return false
    }
    return true
}

/** Common-code stand-in for TV's URL-parse normalization of Referer/Origin values. */
private fun normalizeHttpUrlHeaderValue(value: String): String? {
    val cleaned = value.trim().removeSurrounding("\"")
        .filter { it in '\u0021'..'\u007e' }
    if (cleaned.isEmpty()) return null
    if (!(cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true))) {
        return null
    }
    return cleaned.takeIf { isValidHttpHeaderValue(it) }
}

@Composable
expect fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String? = null,
    sourceHeaders: Map<String, String> = emptyMap(),
    sourceResponseHeaders: Map<String, String> = emptyMap(),
    // ClearKey DRM pairs (`kid:key,kid:key`, hex) of the stream, or null.
    clearKeys: String? = null,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle> = emptyList(),
    streamType: String? = null,
    useYoutubeChunkedPlayback: Boolean = false,
    modifier: Modifier = Modifier,
    playWhenReady: Boolean = true,
    initialPositionMs: Long? = null,
    initialPositionRequestKey: String? = null,
    resizeMode: PlayerResizeMode = PlayerResizeMode.Fit,
    playbackEngine: AndroidPlaybackEngine? = null,
    useNativeController: Boolean = false,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit = { _, _ -> },
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
)
