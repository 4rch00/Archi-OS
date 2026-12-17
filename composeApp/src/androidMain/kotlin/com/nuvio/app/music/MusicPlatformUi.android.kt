package com.nuvio.app.music

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.nuvio.app.sharePlainText
import com.nuvio.app.youtube.YouTubeSignInReturn

@Composable
actual fun KeepMusicScreenAwake(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

actual fun shareMusicText(text: String, chooserTitle: String) {
    val context = MusicPrefs.applicationContext() ?: return
    sharePlainText(context = context, chooserTitle = chooserTitle, text = text)
}

actual fun openYouTubeActivatePage(link: String) {
    val context = MusicPrefs.applicationContext() ?: return
    YouTubeSignInReturn.openActivatePage(context, link)
}

@Composable
actual fun rememberMusicQrImage(content: String?): ImageBitmap? = remember(content) {
    content?.let { value ->
        runCatching {
            val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 640, 640)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height) { index ->
                if (matrix.get(index % width, index / width)) {
                    0xFF000000.toInt()
                } else {
                    0xFFFFFFFF.toInt()
                }
            }
            Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull()?.asImageBitmap()
    }
}

@Composable
actual fun rememberMusicSpotifyLoginLauncher(onResult: (Boolean) -> Unit): () -> Unit {
    val currentOnResult by rememberUpdatedState(onResult)
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        currentOnResult(result.resultCode == Activity.RESULT_OK)
    }
    return remember(launcher, context) {
        {
            runCatching {
                context.startActivity(Intent(context, SpotifyLoginActivity::class.java))
            }.onFailure {
                currentOnResult(false)
            }
        }
    }
}

@Composable
actual fun rememberMusicPermissionLauncher(onResult: (Boolean) -> Unit): (String) -> Unit {
    val currentOnResult by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        currentOnResult(granted)
    }
    return remember(launcher) {
        { permission ->
            runCatching { launcher.launch(permission) }
        }
    }
}

actual fun musicDownloadsFreeBytes(): Long {
    val context = MusicPrefs.applicationContext() ?: return 0L
    return runCatching {
        val root = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)
            ?: context.filesDir
        android.os.StatFs(root.path).availableBytes
    }.getOrDefault(0L)
}

@Composable
actual fun rememberMusicScreenSizeDp(): IntSize {
    val configuration = LocalConfiguration.current
    return IntSize(configuration.screenWidthDp, configuration.screenHeightDp)
}
