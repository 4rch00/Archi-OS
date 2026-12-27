package com.nuvio.app.features.iptv

import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerResizeMode

/**
 * Controls for a live channel's player, with the pop-out (picture-in-picture) button on —
 * the same labels the movie and OneTube players carry, so the floating window works here too.
 */
internal fun livePlayerControlsState(
    title: String,
    isArchive: Boolean,
    controlsFullscreen: Boolean? = null,
    /** Shows the × that closes the picture. */
    closable: Boolean = false,
): PlayerControlsState =
    PlayerControlsState(
        hideBackButton = !closable,
        controlsFullscreen = controlsFullscreen,
        isLiveStream = !isArchive,
        stopLabel = if (closable) "Stop" else "",
        title = title,
        pipLabel = "Picture in picture",
        pipPlaceholderTitle = "Playing in picture in picture",
        pipRestoreLabel = "Back to the player",
        pipWindowTitle = title,
        // Light grey on black, like the pages around the picture.
        themeAccentColor = "#ececee",
        themeAccentStrongColor = "#ffffff",
        themeOnAccentColor = "#101012",
        themeFocusColor = "#ffffff",
        themeSelectedSurfaceColor = "#2e2e33",
        themeSelectedSurfaceHoverColor = "#3a3a40",
        themeSelectedRingColor = "rgba(255, 255, 255, .35)",
        themeSurfaceElevatedColor = "#17171a",
    )

/**
 * The video surface for the Live tab, plus the idle state shown when nothing is playing.
 *
 * Kept out of `IptvDesktopScreen` so the tab body stays readable; the player is recreated
 * whenever the retry counter changes, which is what makes reconnect work.
 */
@Composable
internal fun IptvPlayerSurface(
    modifier: Modifier,
    playing: PlaybackTarget?,
    selected: LiveChannel?,
    onDemand: Boolean,
    currentProgram: EpgProgram?,
    playRetry: Int,
    hideForDialog: Boolean,
    settings: IptvSettings,
    onLivePlayerReady: (PlayerEngineController) -> Unit,
    onReconnect: (String?) -> Unit,
    onPickChannel: () -> Unit,
    onPlayerControlsEvent: (String, Double) -> Boolean = { _, _ -> false },
    onStop: () -> Unit = {},
) {
    val target = playing
    if (target != null) {
        // Another channel goes into the same player; only a reconnect starts a fresh one.
        key(playRetry) {
            androidx.compose.runtime.CompositionLocalProvider(com.nuvio.app.features.player.LocalKeepPlayerWindow provides true) {
            PlatformPlayerSurface(
                sourceUrl = target.url,
                sourceHeaders = target.headers,
                modifier = if (hideForDialog) Modifier.size(1.dp) else modifier,
                useNativeController = true,
                playerControlsState = livePlayerControlsState(
                    title = target.title.ifBlank { selected?.name.orEmpty() },
                    isArchive = target.isArchive,
                    controlsFullscreen = com.nuvio.app.features.player.desktop.DesktopPlayerFullscreen.active,
                    closable = true,
                ),
                onPlayerControlsAction = { action ->
                    val fullscreen = com.nuvio.app.features.player.desktop.DesktopPlayerFullscreen
                    if (action == com.nuvio.app.features.player.PlayerControlsAction.Back) {
                        // × leaves full screen first, then ends the channel.
                        if (fullscreen.active) fullscreen.exit() else onStop()
                        true
                    } else {
                        false
                    }
                },
                resizeMode = when (settings.aspectMode) {
                    "fill" -> PlayerResizeMode.Fill
                    "zoom" -> PlayerResizeMode.Zoom
                    else -> PlayerResizeMode.Fit
                },
                onControllerReady = onLivePlayerReady,
                onPlayerControlsEvent = { type, value ->
                    if (type == "stop") {
                        onStop()
                        true
                    } else {
                        onPlayerControlsEvent(type, value)
                    }
                },
                onSnapshot = {},
                onError = onReconnect,
            )
            }
        }
        return
    }

    Column(
        modifier
            .clickable(enabled = selected != null, onClick = onPickChannel),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(66.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x99101014))
                .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(999.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            selected?.name
                ?: if (onDemand) tr("Choose a title to play") else tr("Choose a channel to play"),
            color = IptvMuted,
            fontSize = 13.sp,
        )
        currentProgram?.let {
            Text(
                it.title,
                color = IptvDim,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
