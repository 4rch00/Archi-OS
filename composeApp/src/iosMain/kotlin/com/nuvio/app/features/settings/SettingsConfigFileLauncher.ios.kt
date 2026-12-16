package com.nuvio.app.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
internal actual fun rememberSettingsConfigFileLauncher(
    onSaved: () -> Unit,
    onSaveFailed: () -> Unit,
    onLoaded: (content: String) -> Unit,
    onLoadFailed: () -> Unit,
): SettingsConfigFileLauncher = remember(onSaveFailed, onLoadFailed) {
    SettingsConfigFileLauncher(
        launchSaver = { _, _ -> onSaveFailed() },
        launchPicker = { onLoadFailed() },
    )
}
