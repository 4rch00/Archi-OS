package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.features.cast.CastHost
import com.nuvio.app.features.cast.CastUi
import com.nuvio.app.youtube.OneTubeCastManifest

/**
 * What the OneTube watch player sends to a connected Cast device (DLNA TV or Chromecast).
 *
 * - [Manifest]: a phone-generated DASH manifest shared over the local Wi-Fi relay
 *   ([CastHost.shareLocalManifest]) because YouTube's picture and sound are separate streams.
 * - [Direct]: a single URL the device can fetch itself (YouTube HLS live streams, VOD HLS, a
 *   muxed MP4); plain public links go straight to the device and header-protected ones through
 *   the normal Cast relay.
 * - [Unsupported]: nothing in the resolved URLs can be cast.
 */
internal sealed interface IosCastPlan {
    data class Manifest(val mpd: ByteArray) : IosCastPlan
    data class Direct(val url: String, val live: Boolean) : IosCastPlan
    data object Unsupported : IosCastPlan
}

/**
 * Chooses how to cast a video from its resolved [urls].
 *
 * Finished videos with adaptive formats prefer a cast-friendly DASH manifest (H.264 picture + AAC
 * sound, built by [OneTubeCastManifest]). Live streams (and HLS-only responses with no separate
 * audio URL) hand YouTube's HLS playlist to the device directly as a live stream. When no manifest
 * can be built, HLS is tried first (it carries both tracks) and then a single muxed file URL.
 * [isLiveHint] comes from the watch metadata; when it isn't known yet the URL shape decides.
 */
internal fun buildIosCastPlan(
    urls: YtPlaybackUrls,
    audioTrackId: String?,
    maxHeight: Int,
    isLiveHint: Boolean = false,
): IosCastPlan {
    val hls = urls.hlsUrl?.takeIf { it.isNotBlank() }
    val hasAdaptiveVideo = urls.formats.any { it.isVideoOnly && !it.url.isNullOrBlank() && !it.hasCipher }
    val hlsOnly = hls != null && !hasAdaptiveVideo
    if (isLiveHint || (hlsOnly && urls.audioUrl.isNullOrBlank())) {
        return if (hls != null) IosCastPlan.Direct(url = hls, live = true) else IosCastPlan.Unsupported
    }
    val manifest = OneTubeCastManifest.build(
        urls = urls,
        audioTrackId = audioTrackId,
        maxHeight = maxHeight,
    )
    if (manifest != null) return IosCastPlan.Manifest(manifest.mpd)
    if (hls != null) return IosCastPlan.Direct(url = hls, live = false)
    if (urls.audioUrl.isNullOrBlank() && urls.videoUrl.isNotBlank()) {
        return IosCastPlan.Direct(url = urls.videoUrl, live = false)
    }
    return IosCastPlan.Unsupported
}

/** Player overlay chip for Cast: Cast (or connected Cast) icon with a short label; accent while casting. */
@Composable
internal fun IosCastChip(
    connected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (connected) YtIosColors.accent else Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = if (connected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = if (connected) "Casting" else "Cast",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * Compact cast status shown inside the 16:9 player frame while a TV / Chromecast is connected:
 * where it's playing, the video title, any message from the cast layer (or [errorMessage]), where
 * the TV has got to, play/pause on the TV and "Stop casting". When [errorMessage] and [onRetry]
 * are given, a "Try again" pill replaces the play/pause control so a failed send can be retried.
 */
@Composable
internal fun IosCastingPanel(
    ui: CastUi,
    title: String,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Box(
        modifier
            .background(Color.Black.copy(alpha = 0.9f))
            // Swallow taps so they never reach whatever is underneath the panel.
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CastConnected,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "Casting to ${ui.deviceName}",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            val message = errorMessage?.takeIf { it.isNotBlank() }
                ?: ui.message?.takeIf { it.isNotBlank() }
                ?: ui.note?.takeIf { it.isNotBlank() }
            if (message != null) {
                Text(
                    text = message,
                    color = Color(0xFFFFB74D),
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!live && ui.durationMs > 0L) {
                Text(
                    text = "${ytFormatTime(ui.positionMs)} / ${ytFormatTime(ui.durationMs)}",
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 1.dp),
            ) {
                if (errorMessage != null && onRetry != null) {
                    IosPillButton(
                        text = "Try again",
                        onClick = onRetry,
                        icon = Icons.Default.Refresh,
                        accent = true,
                    )
                } else {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0x33FFFFFF))
                            .clickable { CastHost.togglePlayback?.invoke() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (ui.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (ui.playing) "Pause on TV" else "Play on TV",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IosPillButton(
                    text = "Stop casting",
                    onClick = { CastHost.stop?.invoke() },
                    icon = Icons.Default.Stop,
                )
            }
        }
    }
}
