package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.sync.CloudChoice
import com.nuvio.app.livetv.sync.CloudPrompt
import com.nuvio.app.livetv.sync.CloudSyncState
import com.nuvio.app.livetv.sync.LiveTvCloudSync

/**
 * Settings → Nuvio cloud sync (Setup Sync): status from the signed-in Nuvio account, the
 * Setup Sync switch, Sync now, Restore the previous copy and Delete the saved copy. Mirrors the
 * Android settings section; the delete confirmation is rendered by the Settings tab.
 */
@Composable
internal fun IosLiveTvCloudSyncSettingsSection(
    sync: LiveTvCloudSync,
    state: CloudSyncState,
    onDeleteRequest: () -> Unit,
) {
    LtvSettingsSection(title = "Nuvio cloud sync") {
        if (!state.available) {
            LtvInfoRow(
                title = "Setup Sync",
                value = "Not available",
                description = "Setup Sync works with the official Nuvio server. It isn't available on a custom server.",
            )
        } else if (!state.signedIn) {
            LtvInfoRow(
                title = "Setup Sync",
                value = "Not signed in",
                description = "Sign in to your Nuvio account (Profile → Account) to keep your Live TV setup on all your devices.",
            )
        } else {
            LtvInfoRow(
                title = "Nuvio account",
                value = state.email ?: "Signed in",
                description = "Setup Sync keeps your Live TV setup in step through this account on every device you sign in to.",
            )
            LtvDivider()
            LtvSwitchRow(
                title = "Setup Sync",
                description = "Keep playlists, guides, favorites, Sports and Calendar choices and Live TV settings the same on all your devices. The same saved copy the TV app uses. Use either this or Google Drive sync, not both.",
                checked = state.enabled,
                enabled = !state.busy,
                onCheckedChange = { on -> if (on) sync.turnOn() else sync.turnOff() },
            )
            if (state.enabled) {
                LtvDivider()
                LtvInfoRow(
                    title = "Last sync",
                    value = if (state.lastSyncMs > 0L) formatDriveSyncTime(state.lastSyncMs) else "Not synced yet",
                )
                LtvDivider()
                LtvActionRow(
                    title = "Sync now",
                    description = "Check for changes from your other devices.",
                    actionText = "Sync",
                    enabled = !state.busy,
                    onAction = { sync.syncNow() },
                )
                LtvDivider()
                LtvActionRow(
                    title = "Restore the previous copy",
                    description = "Bring back the saved setup from before the last sync.",
                    actionText = "Restore",
                    enabled = !state.busy,
                    onAction = { sync.restorePrevious() },
                )
                LtvDivider()
                LtvActionRow(
                    title = "Delete the saved copy",
                    description = "This device keeps its setup. Other devices stop receiving it.",
                    actionText = "Delete",
                    enabled = !state.busy,
                    onAction = onDeleteRequest,
                )
            }
            if (state.busy || state.message != null) {
                LtvDivider()
                IosLiveTvCloudStatusLine(busy = state.busy, message = state.message)
            }
        }
    }
}

@Composable
private fun IosLiveTvCloudStatusLine(
    busy: Boolean,
    message: String?,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (busy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    color = LiveTvIosColors.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
                Text("Working…", color = LiveTvIosColors.textSecondary, fontSize = 12.sp)
            }
        }
        message?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = LiveTvIosColors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

/**
 * Setup Sync's one-time question, the iOS counterpart of Android's `LiveTvCloudPrompt`:
 * save this device's setup to the account, or pick which of two different setups to keep.
 */
@Composable
internal fun IosLiveTvCloudPromptDialog(
    prompt: CloudPrompt,
    sync: LiveTvCloudSync,
) {
    val dismiss: () -> Unit = when (prompt) {
        CloudPrompt.BACK_UP -> ({ sync.answerBackUp(false) })
        CloudPrompt.CHOOSE -> ({ sync.answerChoose(CloudChoice.LATER) })
    }
    PlatformBackHandler(enabled = true) { dismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = dismiss)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, shape)
                // Swallow taps on the card so they don't reach the dimmed backdrop.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
        ) {
            val title = when (prompt) {
                CloudPrompt.BACK_UP -> "Save your Live TV setup?"
                CloudPrompt.CHOOSE -> "You have a saved Live TV setup"
            }
            val message = when (prompt) {
                CloudPrompt.BACK_UP ->
                    "Keep your playlists, guides, favorites, Sports and Calendar choices and settings on every device signed in to your Nuvio account."
                CloudPrompt.CHOOSE ->
                    "This device has its own setup too. Combine keeps the playlists and guides from both; using the saved setup replaces this device's."
            }
            Text(
                text = title,
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = message,
                color = LiveTvIosColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
            Column(
                Modifier.fillMaxWidth().padding(top = 18.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (prompt) {
                    CloudPrompt.BACK_UP -> {
                        LtvPillButton(
                            text = "Save my setup",
                            onClick = { sync.answerBackUp(true) },
                            accent = true,
                        )
                        LtvPillButton(
                            text = "Not now",
                            onClick = { sync.answerBackUp(false) },
                        )
                    }
                    CloudPrompt.CHOOSE -> {
                        LtvPillButton(
                            text = "Combine both",
                            onClick = { sync.answerChoose(CloudChoice.COMBINE) },
                            accent = true,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LtvPillButton(
                                text = "Use saved",
                                onClick = { sync.answerChoose(CloudChoice.USE_SAVED) },
                            )
                            LtvPillButton(
                                text = "Not now",
                                onClick = { sync.answerChoose(CloudChoice.LATER) },
                            )
                        }
                    }
                }
            }
        }
    }
}
