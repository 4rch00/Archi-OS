package com.nuvio.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.phone.PhoneSetup
import com.nuvio.tv.core.phone.PhoneSetupServer
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface PhoneSetupEntryPoint {
    fun phoneSetup(): PhoneSetup
}

/**
 * Add-ons, plugins, channel lists and TV guides from the phone: one code for all of them. The page
 * answers only while this is open.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PhoneSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var server by remember { mutableStateOf<PhoneSetupServer?>(null) }
    var started by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val setup = EntryPointAccessors.fromApplication(context.applicationContext, PhoneSetupEntryPoint::class.java).phoneSetup()
        val running = PhoneSetupServer.start(context, setup)
        server = running
        started = true
        onDispose { running?.stop() }
    }
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { closeFocus.requestFocus() }
    }
    val url = server?.url
    val code = remember(url) { url?.let { QrCodeGenerator.generate(it, size = 440, margin = 1).asImageBitmap() } }

    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.phone_setup_title), width = 660.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl)
        ) {
            if (code != null && url != null) {
                val connected = server?.connected?.collectAsState()?.value == true
                val added = server?.added?.collectAsState()?.value.orEmpty()
                Image(bitmap = code, contentDescription = url, modifier = Modifier.size(210.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                    Text(
                        text = when {
                            added.isNotEmpty() -> stringResource(R.string.phone_setup_tv_added, added.joinToString(", "))
                            connected -> stringResource(R.string.phone_setup_tv_connected)
                            else -> stringResource(R.string.phone_setup_tv_steps)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = NuvioTheme.colors.TextPrimary
                    )
                    Text(
                        text = stringResource(R.string.phone_setup_tv_same_wifi, url.removePrefix("http://")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
            } else if (started) {
                Image(painterResource(R.drawable.alucard_sleeping), contentDescription = null, modifier = Modifier.size(110.dp))
                Text(
                    text = stringResource(R.string.phone_setup_tv_no_network),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary
                )
            }
        }
        Button(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.End).focusRequester(closeFocus),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary,
                focusedContainerColor = NuvioTheme.colors.FocusBackground,
                focusedContentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(stringResource(R.string.phone_setup_tv_done))
        }
    }
}
