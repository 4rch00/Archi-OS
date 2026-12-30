@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.updater.ui

import com.nuvio.tv.core.i18n.tr
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import android.os.Build
import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.updater.UpdateUiState
import com.nuvio.tv.updater.model.AppUpdate

@Composable
internal fun UpdateBanner(
    state: UpdateUiState,
    update: AppUpdate,
    isInstalledUpdate: Boolean,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onShowReleaseNotes: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val progress = (state.downloadProgress ?: 0f).coerceIn(0f, 1f)
    val percent = (progress * 100).toInt().coerceIn(0, 100)
    val actionFocus = remember { FocusRequester() }

    LaunchedEffect(update.tag, isInstalledUpdate, state.isDownloading, state.downloadedApkPath, state.isInstalling) {
        actionFocus.requestFocusAfterFrames()
    }

    val title = if (isInstalledUpdate) {
        stringResource(R.string.update_installed_title)
    } else {
        stringResource(R.string.update_available)
    }
    val subtitle = listOfNotNull(
        update.tag,
        update.assetSizeBytes
            ?.takeUnless { isInstalledUpdate }
            ?.let { Formatter.formatShortFileSize(context, it) }
    ).joinToString(separator = " • ")
    val status = when {
        isInstalledUpdate -> stringResource(R.string.update_installed_message)
        state.errorMessage != null -> state.errorMessage.orEmpty()
        state.isInstalling -> tr("Checking and installing. The app closes for this, and the TV may need up to two minutes before it opens again.")
        state.isDownloading && state.downloadProgress != null -> update.assetSizeBytes?.let {
            tr("{0} of {1}", Formatter.formatShortFileSize(context, state.downloadedBytes), Formatter.formatShortFileSize(context, it))
        } ?: stringResource(R.string.update_downloading_progress, percent)
        state.isDownloading -> stringResource(R.string.update_preparing_download)
        // An optimized install closes the app with no installer screen left up, which reads as a crash unless said.
        state.downloadedApkPath != null && state.optimizeDuringInstall && state.optimizeDuringInstallSupported ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                stringResource(R.string.update_ready_closes_and_reopens)
            } else {
                stringResource(R.string.update_ready_closes)
            }
        state.downloadedApkPath != null -> stringResource(R.string.update_download_complete)
        else -> stringResource(R.string.update_new_version_message)
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = subtitle,
        width = 640.dp,
        suppressFirstKeyUp = false
    ) {
        Text(
            text = status,
            style = MaterialTheme.typography.bodyLarge,
            color = if (state.errorMessage != null) NuvioTheme.colors.Error else NuvioTheme.colors.TextSecondary
        )

        if (state.isDownloading || state.downloadedApkPath != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                UpdateProgressBar(
                    progress = if (state.isInstalling) null else if (state.isDownloading) state.downloadProgress else 1f,
                    modifier = Modifier.weight(1f)
                )
                if (state.isDownloading && state.downloadProgress != null) {
                    Text("$percent %", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = NuvioTheme.colors.TextPrimary)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!isInstalledUpdate) {
                Button(
                    onClick = {
                        when {
                            state.isDownloading || state.isInstalling -> Unit
                            state.downloadedApkPath != null -> onInstall()
                            else -> onDownload()
                        }
                    },
                    modifier = Modifier.focusRequester(actionFocus),
                    colors = ButtonDefaults.colors(
                        containerColor = NuvioTheme.colors.Secondary,
                        focusedContainerColor = NuvioTheme.colors.SecondaryVariant,
                        contentColor = NuvioTheme.colors.OnSecondary,
                        focusedContentColor = NuvioTheme.colors.OnSecondaryVariant
                    ),
                    shape = ButtonDefaults.shape(RoundedCornerShape(50))
                ) {
                    Text(
                        text = when {
                            state.isInstalling -> tr("Installing…")
                            state.isDownloading -> stringResource(R.string.update_downloading_ellipsis)
                            state.downloadedApkPath != null -> stringResource(R.string.update_install)
                            state.errorMessage != null -> stringResource(R.string.action_retry)
                            else -> stringResource(R.string.update_download_now)
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (!state.isDownloading && !state.isInstalling || isInstalledUpdate) {
                Button(
                    onClick = onDismiss,
                    modifier = if (isInstalledUpdate) Modifier.focusRequester(actionFocus) else Modifier,
                    colors = secondaryButtonColors(),
                    shape = ButtonDefaults.shape(RoundedCornerShape(50))
                ) {
                    Text(
                        text = if (isInstalledUpdate) {
                            stringResource(R.string.update_close)
                        } else {
                            stringResource(R.string.update_later)
                        }
                    )
                }
            }

            if (!isInstalledUpdate && update.notes.isNotBlank()) {
                Button(
                    onClick = onShowReleaseNotes,
                    colors = secondaryButtonColors(),
                    shape = ButtonDefaults.shape(RoundedCornerShape(50))
                ) {
                    Text(stringResource(R.string.update_release_notes))
                }
            }
        }
    }
}

@Composable
private fun UpdateProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val filled by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 260),
        label = "updateCardProgress"
    )
    // Nobody knows how long it takes: a light runs along the bar, so it is clear that something happens.
    val run = if (progress != null) null else rememberInfiniteTransition(label = "updateWaiting")
        .animateFloat(-0.3f, 1f, infiniteRepeatable(tween(1_300, easing = LinearEasing)), label = "run")
    val track = NuvioTheme.colors.TextPrimary.copy(alpha = 0.16f)
    val light = NuvioTheme.colors.TextPrimary
    Canvas(modifier.height(12.dp).clip(RoundedCornerShape(50))) {
        drawRect(track)
        val from = run?.value ?: 0f
        val width = if (run != null) 0.3f else filled
        drawRoundRect(light, Offset(size.width * from, 0f), Size(size.width * width, size.height), CornerRadius(size.height / 2))
    }
}

@Composable
private fun secondaryButtonColors() = ButtonDefaults.colors(
    containerColor = NuvioTheme.colors.BackgroundCard,
    focusedContainerColor = NuvioTheme.colors.FocusBackground,
    contentColor = NuvioTheme.colors.TextPrimary,
    focusedContentColor = NuvioTheme.colors.Primary
)
