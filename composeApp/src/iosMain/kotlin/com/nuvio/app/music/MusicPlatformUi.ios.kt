package com.nuvio.app.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIScreen

@Composable
actual fun KeepMusicScreenAwake(enabled: Boolean) {
    DisposableEffect(enabled) {
        UIApplication.sharedApplication.setIdleTimerDisabled(enabled)
        onDispose { UIApplication.sharedApplication.setIdleTimerDisabled(false) }
    }
}

actual fun shareMusicText(text: String, chooserTitle: String) {
    runCatching {
        val root = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return
        val sheet = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
        root.presentViewController(sheet, animated = true, completion = null)
    }
}

actual fun openYouTubeActivatePage(link: String) {
    val url = NSURL.URLWithString(link) ?: return
    UIApplication.sharedApplication.openURL(url)
}

/** No QR renderer on iOS yet; the Party card shows its placeholder icon. */
@Composable
actual fun rememberMusicQrImage(content: String?): ImageBitmap? = null

/** No Spotify web sign-in on iOS; the launcher reports a cancelled login. */
@Composable
actual fun rememberMusicSpotifyLoginLauncher(onResult: (Boolean) -> Unit): () -> Unit =
    remember { { onResult(false) } }

/** The local library stub needs no runtime permission on iOS. */
@Composable
actual fun rememberMusicPermissionLauncher(onResult: (Boolean) -> Unit): (String) -> Unit =
    remember { { _ -> onResult(true) } }

actual fun musicDownloadsFreeBytes(): Long = 0L

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberMusicScreenSizeDp(): IntSize {
    val bounds = UIScreen.mainScreen.bounds
    return bounds.useContents { IntSize(size.width.toInt(), size.height.toInt()) }
}
