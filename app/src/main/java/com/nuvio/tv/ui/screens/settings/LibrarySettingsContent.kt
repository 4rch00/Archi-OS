package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Library settings: what a downloaded title keeps with it.
 *
 * These sit here rather than under Live TV: a download is a saved movie or series, and the
 * poster it keeps belongs to the downloads library, not to recordings.
 *
 * Laid out like the other settings sections: each group is a titled [SettingsGroupCard].
 */
@Composable
internal fun LibrarySettingsContent(
    viewModel: LibrarySettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val firstRow = remember { FocusRequester() }
    val context = LocalContext.current
    var showShareDialog by remember { mutableStateOf(false) }
    // Bumped after the share is saved or removed, so the row's label is read again.
    var shareVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        initialFocusRequester?.let { runCatching { it.requestFocus() } }
    }

    if (showShareDialog) {
        SmbShareDialog(
            onDismiss = { showShareDialog = false },
            onSaved = { shareVersion++ },
            onRemoved = { shareVersion++; viewModel.onShareRemoved() }
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsGroupCard(title = tr("Storage")) {
            // Where downloads can be kept besides this device: one network share, set up once.
            val shareLabel = remember(shareVersion) { com.nuvio.tv.livetv.record.RecordingStorage.smbLabel(context) }
            val shareConfigured = remember(shareVersion) { com.nuvio.tv.livetv.record.RecordingStorage.isSmbConfigured(context) }
            SettingsActionRow(
                title = stringResource(if (shareConfigured) R.string.iptv_rec_smb_change else R.string.iptv_rec_smb_set_up),
                subtitle = stringResource(R.string.iptv_rec_smb_desc),
                value = shareLabel ?: stringResource(R.string.iptv_rec_smb_not_set_up),
                modifier = Modifier.focusRequester(firstRow),
                onClick = { showShareDialog = true }
            )
        }
        SettingsGroupCard(title = tr("Posters")) {
            SettingsActionRow(
                title = stringResource(R.string.iptv_settings_download_posters),
                subtitle = stringResource(
                    if (settings.downloadPostersEnabled) R.string.iptv_settings_download_posters_on
                    else R.string.iptv_settings_download_posters_off
                ),
                value = stringResource(
                    if (settings.downloadPostersEnabled) R.string.iptv_settings_on
                    else R.string.iptv_settings_off
                ),
                onClick = { viewModel.setDownloadPostersEnabled(!settings.downloadPostersEnabled) }
            )
            if (settings.downloadPostersEnabled) {
                SettingsActionRow(
                    title = stringResource(R.string.iptv_settings_download_poster_location),
                    subtitle = stringResource(
                        if (settings.downloadPosterLocation == "ALONGSIDE") R.string.iptv_settings_download_poster_alongside_note
                        else R.string.iptv_settings_download_poster_device_note
                    ),
                    value = stringResource(
                        if (settings.downloadPosterLocation == "ALONGSIDE") R.string.iptv_settings_download_poster_alongside
                        else R.string.iptv_settings_download_poster_device
                    ),
                    onClick = {
                        viewModel.setDownloadPosterLocation(
                            if (settings.downloadPosterLocation == "ALONGSIDE") "DEVICE" else "ALONGSIDE"
                        )
                    }
                )
            }
        }
    }
}
