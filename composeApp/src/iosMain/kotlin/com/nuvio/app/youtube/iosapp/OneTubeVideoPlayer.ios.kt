package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.interop.UIKitViewController
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.app.features.player.NuvioPlayerBridgeFactory
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile

private const val POLL_INTERVAL_MS = 250L
private const val LOAD_SEEK_TIMEOUT_MS = 10_000L
private const val LOAD_SEEK_POLL_MS = 50L
private const val SUBTITLE_LOAD_TIMEOUT_MS = 10_000L

private val oneTubeHeadersJson = Json { encodeDefaults = true }

/** A subtitle track after any inline [OneTubeSubtitleTrack.content] has been written to a local file. */
private data class OneTubeResolvedSubtitle(
    val url: String,
    val language: String,
    val name: String?,
    val headers: Map<String, String>,
)

/**
 * iOS actual backed by the shared Nuvio MPV player bridge. Loads the resolved video URL (plus
 * a separate audio-only URL when adaptive formats were picked), seeks to [startPositionMs]
 * once the file has loaded, and polls the bridge for UI state every 250 ms.
 *
 * [subtitles] are handed to MPV as a JSON array (see `loadFileWithAudio(..., subtitlesJson)`);
 * tracks carrying inline [OneTubeSubtitleTrack.content] are first written to a `.vtt` file in
 * the app's caches directory. Changing the selection later switches the external subtitle
 * through the bridge without reloading the video, so captions never fight playback.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun OneTubeVideoSurface(
    videoUrl: String?,
    audioUrl: String?,
    headers: Map<String, String>,
    startPositionMs: Long,
    playWhenReady: Boolean,
    controller: OneTubePlayerController,
    onState: (OneTubePlayerState) -> Unit,
    onEnded: () -> Unit,
    subtitles: List<OneTubeSubtitleTrack>,
    preferredAudioLanguages: List<String>,
    captionsPreference: String?,
    clientName: String?,
    modifier: Modifier,
) {
    val latestOnState = rememberUpdatedState(onState)
    val latestOnEnded = rememberUpdatedState(onEnded)
    val latestPlayWhenReady = rememberUpdatedState(playWhenReady)
    val feedPreview = remember(controller) { controller.feedPreview }
    val bridge = remember { NuvioPlayerBridgeFactory.create() }
    val headersJson = remember(headers) { encodeOneTubeBridgeHeaders(headers) }
    val sourceKey = remember(videoUrl, audioUrl, headersJson, clientName) {
        listOf(videoUrl.orEmpty(), audioUrl.orEmpty(), headersJson.orEmpty(), clientName.orEmpty()).joinToString("\u0000")
    }
    val density = LocalDensity.current

    if (bridge == null) {
        LaunchedEffect(Unit) {
            latestOnState.value(OneTubePlayerState(error = "Video player is unavailable"))
        }
        Box(modifier.background(Color.Black)) { }
        return
    }

    // Feed previews: mute before the player view controller is created. The iOS bridge treats a
    // pre-creation mute as preview mode, so it routes audio to the null output and leaves the
    // shared audio session, Now Playing and system UI untouched.
    if (feedPreview) {
        remember(bridge) { runCatching { bridge.setMuted(true) } }
    }

    var loadedSourceKey by remember(bridge) { mutableStateOf<String?>(null) }
    var appliedSubtitlesKey by remember(bridge) { mutableStateOf<String?>(null) }
    var startupSubtitlesKey by remember(bridge) { mutableStateOf("") }
    val resolvedSubtitles = remember(subtitles) { resolveOneTubeSubtitles(subtitles) }
    val subtitlesJson = remember(resolvedSubtitles) { encodeOneTubeSubtitlesJson(resolvedSubtitles) }
    val subtitlesKey = subtitlesJson.orEmpty()
    val selectedSubtitleUrl = resolvedSubtitles.firstOrNull()?.url.orEmpty()
    val latestSubtitlesJson = rememberUpdatedState(subtitlesJson)
    val latestSubtitlesKey = rememberUpdatedState(subtitlesKey)
    val latestSelectedSubtitleUrl = rememberUpdatedState(selectedSubtitleUrl)

    DisposableEffect(bridge) {
        controller.playPause = {
            if (bridge.getIsPlaying()) bridge.pause() else bridge.play()
        }
        controller.seekTo = { positionMs ->
            bridge.seekTo(positionMs.coerceAtLeast(0L))
        }
        controller.restart = {
            bridge.retry()
        }
        onDispose {
            controller.playPause = null
            controller.seekTo = null
            controller.restart = null
            bridge.destroy()
        }
    }

    // Load the video (and separate audio track, when present) once per source.
    LaunchedEffect(bridge, sourceKey) {
        loadedSourceKey = null
        appliedSubtitlesKey = null
        startupSubtitlesKey = ""
        if (videoUrl == null) {
            loadedSourceKey = sourceKey
            appliedSubtitlesKey = latestSubtitlesKey.value
            latestOnState.value(OneTubePlayerState())
            return@LaunchedEffect
        }
        val startupSubtitles = latestSubtitlesJson.value
        // Apply the preferred audio language before mpv opens the file: HLS master playlists
        // contain several audio groups and mpv picks the first/default one at load time.
        val initialAudioLanguages = preferredAudioLanguages.map { it.trim() }.filter { it.isNotEmpty() }
        if (initialAudioLanguages.isNotEmpty()) {
            runCatching { bridge.applyAudioLanguagePreferences(initialAudioLanguages) }
        }
        bridge.loadFileWithAudio(
            videoUrl = videoUrl,
            audioUrl = audioUrl?.takeIf { it.isNotBlank() },
            headersJson = headersJson,
            subtitlesJson = startupSubtitles,
            boundedHttpRequests = shouldUseBoundedHttpRequests(videoUrl, audioUrl, clientName),
        )
        if (feedPreview) {
            // The view controller exists now that the load request is queued; make sure the
            // preview stays muted even if the optional preview-mode hook above was unavailable.
            runCatching { bridge.setMuted(true) }
        }
        startupSubtitlesKey = startupSubtitles.orEmpty()
        // Wait until mpv has the file loaded before seeking; a seek sent earlier is dropped.
        if (startPositionMs > 0L) {
            var waitedMs = 0L
            while (isActive && waitedMs < LOAD_SEEK_TIMEOUT_MS && bridge.getIsOpening()) {
                delay(LOAD_SEEK_POLL_MS)
                waitedMs += LOAD_SEEK_POLL_MS
            }
            if (isActive) {
                // Play so mpv applies the jump; the desired play/pause state is applied below.
                bridge.play()
                bridge.seekTo(startPositionMs)
            }
        }
        loadedSourceKey = sourceKey
        if (latestPlayWhenReady.value) bridge.play() else bridge.pause()
    }

    // Apply the selected external subtitle without reloading the video. Startup subtitles are
    // handed to mpv with "auto" while the file loads, so once the file is open the chosen track
    // is explicitly (re)selected through the bridge; an empty selection clears external
    // subtitles instead. Loading a new source never restarts because of a caption change.
    LaunchedEffect(bridge, subtitlesKey, loadedSourceKey) {
        if (videoUrl == null || loadedSourceKey != sourceKey) return@LaunchedEffect
        val desiredKey = latestSubtitlesKey.value
        val appliedKey = appliedSubtitlesKey
        if (appliedKey == desiredKey) return@LaunchedEffect
        val startupKey = startupSubtitlesKey
        if (desiredKey.isEmpty() && appliedKey.isNullOrEmpty() && startupKey.isEmpty()) {
            // Nothing was loaded with subtitles and nothing is selected: no bridge call needed.
            appliedSubtitlesKey = desiredKey
            return@LaunchedEffect
        }
        // Wait for mpv to finish opening the file so startup subtitles are already in place and
        // this switch is the last word on which external track is selected.
        var waitedMs = 0L
        while (isActive && bridge.getIsOpening() && waitedMs < SUBTITLE_LOAD_TIMEOUT_MS) {
            delay(LOAD_SEEK_POLL_MS)
            waitedMs += LOAD_SEEK_POLL_MS
        }
        if (!isActive) return@LaunchedEffect
        bridge.clearExternalSubtitle()
        if (desiredKey.isNotEmpty()) {
            val url = latestSelectedSubtitleUrl.value
            if (url.isNotEmpty()) bridge.setSubtitleUrl(url)
        }
        appliedSubtitlesKey = desiredKey
    }

    // Apply channel-level audio/caption preferences (Live TV) once the stream is open and its
    // tracks are enumerated. Empty/blank preferences leave the player defaults untouched.
    LaunchedEffect(bridge, loadedSourceKey, sourceKey, preferredAudioLanguages, captionsPreference) {
        if (videoUrl == null || loadedSourceKey != sourceKey) return@LaunchedEffect
        var waitedMs = 0L
        while (isActive && bridge.getIsOpening() && waitedMs < LOAD_SEEK_TIMEOUT_MS) {
            delay(LOAD_SEEK_POLL_MS)
            waitedMs += LOAD_SEEK_POLL_MS
        }
        if (!isActive) return@LaunchedEffect
        val languages = preferredAudioLanguages.map { it.trim() }.filter { it.isNotEmpty() }
        if (languages.isNotEmpty()) {
            runCatching { bridge.applyAudioLanguagePreferences(languages) }
        }
        val captionPref = captionsPreference?.trim().orEmpty()
        if (captionPref.isNotEmpty()) {
            if (captionPref.equals("off", ignoreCase = true)) {
                runCatching { bridge.selectSubtitleTrack(-1) }
            } else {
                val wanted = if (captionPref.startsWith("on", ignoreCase = true)) "" else captionPref
                var tries = 0
                while (isActive && bridge.getSubtitleTrackCount() == 0 && tries < 10) {
                    delay(150L)
                    tries++
                }
                if (!isActive) return@LaunchedEffect
                val count = bridge.getSubtitleTrackCount()
                if (count > 0) {
                    var chosen: Int? = null
                    if (wanted.isNotEmpty()) {
                        for (index in 0 until count) {
                            val lang = bridge.getSubtitleTrackLang(index)
                            val label = bridge.getSubtitleTrackLabel(index)
                            val matches = lang.startsWith(wanted, ignoreCase = true) ||
                                lang.substringBefore('-').equals(wanted, ignoreCase = true) ||
                                label.contains(wanted, ignoreCase = true)
                            if (matches) {
                                chosen = bridge.getSubtitleTrackId(index).toIntOrNull()
                                if (chosen != null) break
                            }
                        }
                    } else {
                        chosen = bridge.getSubtitleTrackId(0).toIntOrNull()
                    }
                    if (chosen != null) runCatching { bridge.selectSubtitleTrack(chosen) }
                }
            }
        }
    }

    // Apply later play/pause changes, but only once the current source has loaded.
    LaunchedEffect(bridge, playWhenReady) {
        if (loadedSourceKey != sourceKey) return@LaunchedEffect
        if (playWhenReady) bridge.play() else bridge.pause()
    }

    // Poll bridge state for the UI and report the end of playback once per load.
    LaunchedEffect(bridge, sourceKey) {
        if (videoUrl == null) return@LaunchedEffect
        var endedReported = false
        while (isActive) {
            // getIsLoading() refreshes the native player's cached state; read it first.
            val isLoading = bridge.getIsLoading()
            val isEnded = bridge.getIsEnded()
            latestOnState.value(
                OneTubePlayerState(
                    isPlaying = bridge.getIsPlaying(),
                    isLoading = isLoading,
                    isEnded = isEnded,
                    positionMs = bridge.getPositionMs().coerceAtLeast(0L),
                    durationMs = bridge.getDurationMs().coerceAtLeast(0L),
                    error = bridge.getErrorMessage().ifBlank { null },
                ),
            )
            if (isEnded) {
                if (!endedReported) {
                    endedReported = true
                    latestOnEnded.value()
                }
            } else {
                endedReported = false
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    Box(modifier = modifier.background(Color.Black)) {
        if (videoUrl != null) {
            UIKitViewController(
                factory = { bridge.createPlayerViewController() },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { size ->
                        if (size.width > 1 && size.height > 1) {
                            bridge.syncVideoSurfaceLayout(
                                width = with(density) { size.width.toDp().value.toDouble() },
                                height = with(density) { size.height.toDp().value.toDouble() },
                            )
                        }
                    },
                onResize = { viewController, rect ->
                    viewController.view.setFrame(rect)
                    rect.useContents {
                        bridge.syncVideoSurfaceLayout(
                            width = size.width,
                            height = size.height,
                        )
                    }
                },
                interactive = false,
            )
        }
    }
}

private fun encodeOneTubeBridgeHeaders(headers: Map<String, String>): String? {
    if (headers.isEmpty()) return null
    return runCatching { oneTubeHeadersJson.encodeToString(headers) }.getOrNull()
}

/**
 * Turns the tracks handed to [OneTubeVideoSurface] into loadable entries. Inline WebVTT content
 * is written to a `.vtt` file under `Caches/OneTubeSubtitles` so MPV reads a local file instead
 * of fetching the timedtext URL itself; tracks without content keep their URL as-is.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun resolveOneTubeSubtitles(subtitles: List<OneTubeSubtitleTrack>): List<OneTubeResolvedSubtitle> {
    if (subtitles.isEmpty()) return emptyList()
    val out = ArrayList<OneTubeResolvedSubtitle>(subtitles.size)
    for ((index, track) in subtitles.withIndex()) {
        val content = track.content
        val resolvedUrl = if (!content.isNullOrBlank()) {
            writeOneTubeSubtitleFile(track, index, content) ?: track.url
        } else {
            track.url
        }
        val url = resolvedUrl.trim()
        if (url.isEmpty()) continue
        out += OneTubeResolvedSubtitle(
            url = url,
            language = track.language.trim().ifEmpty { "Unknown" },
            name = track.name?.trim()?.takeIf { it.isNotEmpty() },
            headers = track.headers,
        )
    }
    return out
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun writeOneTubeSubtitleFile(track: OneTubeSubtitleTrack, index: Int, content: String): String? {
    val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String ?: return null
    return runCatching {
        val directory = "$caches/OneTubeSubtitles"
        val fileManager = NSFileManager.defaultManager
        if (!fileManager.fileExistsAtPath(directory)) {
            fileManager.createDirectoryAtPath(directory, true, null, null)
        }
        val fileName = "sub_${track.url.hashCode()}_${track.language.hashCode()}_${index}_${content.length}.vtt"
        val path = "$directory/$fileName"
        val written = NSString.create(string = content).writeToFile(path, true, NSUTF8StringEncoding, null)
        if (written) path else null
    }.getOrNull()
}

/** JSON array in the shape `MPVPlayerBridgeImpl.parseSubtitles` expects. */
private fun encodeOneTubeSubtitlesJson(subtitles: List<OneTubeResolvedSubtitle>): String? {
    if (subtitles.isEmpty()) return null
    return runCatching {
        buildJsonArray {
            for (subtitle in subtitles) {
                add(
                    buildJsonObject {
                        put("url", subtitle.url)
                        put("language", subtitle.language)
                        subtitle.name?.let { put("name", it) }
                        if (subtitle.headers.isNotEmpty()) {
                            put(
                                "headers",
                                buildJsonObject {
                                    for ((key, value) in subtitle.headers) put(key, value)
                                },
                            )
                        }
                    },
                )
            }
        }.toString()
    }.getOrNull()
}
