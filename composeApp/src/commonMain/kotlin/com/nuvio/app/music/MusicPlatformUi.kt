package com.nuvio.app.music

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize

/** Keeps the screen on while music playback is active. */
@Composable
expect fun KeepMusicScreenAwake(enabled: Boolean)

/** Shares plain text (a track link) with the platform share sheet. */
expect fun shareMusicText(text: String, chooserTitle: String)

/** Opens YouTube's device-code activation page for the Music account panel. */
expect fun openYouTubeActivatePage(link: String)

/** Generates a QR code image for the Party join URL, or null when unavailable. */
@Composable
expect fun rememberMusicQrImage(content: String?): ImageBitmap?

/** Returns a launcher for the Spotify web sign-in page; the callback gets true when login completed. */
@Composable
expect fun rememberMusicSpotifyLoginLauncher(onResult: (Boolean) -> Unit): () -> Unit

/** Returns a launcher that requests a runtime permission and reports the answer. */
@Composable
expect fun rememberMusicPermissionLauncher(onResult: (Boolean) -> Unit): (String) -> Unit

/** Free bytes on the Music downloads volume, or 0 when unknown. */
expect fun musicDownloadsFreeBytes(): Long

/** Screen width/height in dp (points on iOS), used for compact-layout decisions. */
@Composable
expect fun rememberMusicScreenSizeDp(): IntSize
