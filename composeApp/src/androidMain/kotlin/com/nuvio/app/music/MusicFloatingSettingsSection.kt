// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The floating lyrics switch and the permission it needs, as flat cards for the Lyrics page. The switch
 * only reads as on while the app may display over other apps; when it may not, a card says so and has
 * the one button that fixes it.
 */
@Composable
internal fun MusicFloatingSettingsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val wanted by MusicFloatingLyrics.enabled(context).collectAsState()
    var allowed by remember { mutableStateOf(MusicFloatingLyrics.canDrawOverlay(context)) }

    // the permission is granted on a system screen, so it is read again each time this screen comes back
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = MusicFloatingLyrics.canDrawOverlay(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsCard {
            ToggleRow(
                icon = Icons.Default.PictureInPictureAlt,
                title = stringResource(Res.string.music_floating_title),
                detail = stringResource(Res.string.music_floating_detail),
                checked = wanted && allowed,
                onChange = { turnOn ->
                    when {
                        !turnOn -> MusicFloatingLyrics.setEnabled(context, false)
                        allowed -> MusicFloatingLyrics.setEnabled(context, true)
                        else -> openOverlayPermission(context)
                    }
                },
                flat = true
            )
        }
        if (!allowed) {
            MusicStateCard(
                icon = Icons.Default.Warning,
                title = stringResource(Res.string.music_setp_floating_permission_title),
                body = stringResource(Res.string.music_floating_permission_needed),
            ) {
                MusicStatePill(
                    label = stringResource(Res.string.music_floating_allow),
                    onClick = { openOverlayPermission(context) },
                    primary = true,
                )
            }
        }
    }
}

/**
 * Opens the system screen where display over other apps is granted for this app. Phones that hide
 * that screen get the app's own settings page instead, which has the same permission.
 */
internal fun openOverlayPermission(context: Context) {
    val app = context.applicationContext
    val packageUri = Uri.parse("package:${app.packageName}")
    val manage = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { app.startActivity(manage) }.isSuccess) return
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { app.startActivity(details) }
}
