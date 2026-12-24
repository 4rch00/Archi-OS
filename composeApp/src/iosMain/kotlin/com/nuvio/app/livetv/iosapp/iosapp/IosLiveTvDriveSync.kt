package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.drive.openDriveUrlExternally
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.sync.DriveSyncState
import com.nuvio.app.livetv.sync.LiveTvDriveSync
import com.nuvio.app.livetv.sync.SignInPrompt
import com.nuvio.app.music.rememberMusicQrImage
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** "2026-12-17 14:05" in the device's time zone for the Drive sync's last-sync line. */
internal fun formatDriveSyncTime(epochMs: Long): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    val month = (dt.month.ordinal + 1).toString().padStart(2, '0')
    val day = dt.day.toString().padStart(2, '0')
    val hour = dt.hour.toString().padStart(2, '0')
    val minute = dt.minute.toString().padStart(2, '0')
    return "${dt.year}-$month-$day $hour:$minute"
}

/**
 * Settings → Google Drive sync: status, Connect, Backup/Restore, auto-sync switch and Disconnect.
 * Sign-in and restore confirmation dialogs are rendered by the Settings tab after its column.
 */
@Composable
internal fun IosLiveTvDriveSyncSettingsSection(
    sync: LiveTvDriveSync,
    state: DriveSyncState,
    checkingBackup: Boolean,
    onCheckBackup: () -> Unit,
    onDisconnectRequest: () -> Unit,
) {
    LtvSettingsSection(title = "Google Drive sync") {
        if (!state.available) {
            LtvInfoRow(
                title = "Google Drive sync",
                value = "Not set up",
                description = "Google Drive sync isn't set up in this build (no Google client in the build settings).",
            )
        } else if (!state.connected) {
            LtvActionRow(
                title = "Connect Google Drive",
                description = "Keeps your groups, favorites, names and playlists in step with your other devices through your own Google Drive.",
                actionText = if (state.busy) "Working…" else "Connect",
                enabled = !state.busy,
                onAction = { sync.beginSignIn() },
            )
            if (state.busy || state.message != null) {
                LtvDivider()
                IosLiveTvDriveStatusLine(
                    busy = state.busy,
                    message = state.message,
                    busyText = "Working…",
                )
            }
        } else {
            val connected = state.email?.let { "Connected as $it" } ?: "Connected"
            val lastSync = if (state.lastSyncMs > 0L) {
                "Last synced ${formatDriveSyncTime(state.lastSyncMs)}"
            } else {
                "Not synced yet"
            }
            LtvInfoRow(
                title = "Google Drive",
                value = connected,
                description = lastSync,
            )
            LtvDivider()
            LtvSwitchRow(
                title = "Sync automatically",
                description = "Back up changes soon after you make them, and pick up newer ones from your other devices.",
                checked = state.autoSync,
                onCheckedChange = { sync.setAutoSync(it) },
            )
            LtvDivider()
            LtvActionRow(
                title = "Back up now",
                description = "Save this device's setup to Google Drive.",
                actionText = "Back up",
                enabled = !state.busy,
                onAction = { sync.backUpNow() },
            )
            LtvDivider()
            LtvActionRow(
                title = "Restore from Google Drive",
                description = "Replace this device's setup with the saved copy.",
                actionText = if (checkingBackup) "Checking…" else "Restore",
                enabled = !state.busy && !checkingBackup,
                onAction = onCheckBackup,
            )
            LtvDivider()
            LtvActionRow(
                title = "Disconnect",
                description = "Stops syncing. Your backup stays in your Google Drive.",
                actionText = "Disconnect",
                enabled = !state.busy,
                onAction = onDisconnectRequest,
            )
            if (state.busy || checkingBackup || state.message != null) {
                LtvDivider()
                IosLiveTvDriveStatusLine(
                    busy = state.busy || checkingBackup,
                    message = state.message,
                    busyText = if (checkingBackup) "Checking Google Drive…" else "Working…",
                )
            }
        }
    }
}

@Composable
private fun IosLiveTvDriveStatusLine(
    busy: Boolean,
    message: String?,
    busyText: String,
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
                Text(busyText, color = LiveTvIosColors.textSecondary, fontSize = 12.sp)
            }
        }
        message?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = LiveTvIosColors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

/**
 * Device-code sign-in dialog: the code to type on Google's page, the verification address, a QR
 * image when the platform can draw one (Android does; iOS currently shows code and link), Copy and
 * Open buttons, and Cancel. Closes itself when [SignInPrompt] clears on success.
 */
@Composable
internal fun IosLiveTvDriveSignInDialog(
    prompt: SignInPrompt,
    onCancel: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onCancel() }
    val clipboard = LocalClipboardManager.current
    val qr = rememberMusicQrImage(prompt.qrUrl)
    var copied by remember(prompt.userCode) { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onCancel)
            .padding(horizontal = 24.dp, vertical = 20.dp),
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
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Connect Google Drive",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Open Google's page and approve access for this device. If Google asks for a code, type or paste this one:",
                color = LiveTvIosColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = prompt.userCode,
                color = LiveTvIosColors.text,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
            )
            if (qr != null) {
                Image(
                    bitmap = qr,
                    contentDescription = "Google Drive sign-in QR code",
                    modifier = Modifier
                        .size(180.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(6.dp),
                )
            }
            Text(
                text = prompt.url,
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(
                    text = if (copied) "Copied" else "Copy code",
                    onClick = {
                        clipboard.setText(AnnotatedString(prompt.userCode))
                        copied = true
                    },
                )
                LtvPillButton(
                    text = "Open Google",
                    onClick = { openDriveUrlExternally(prompt.qrUrl) },
                    accent = true,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LtvPillButton(text = "Cancel", onClick = onCancel)
            }
            Text(
                text = "This closes by itself once you approve access on Google's page.",
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
