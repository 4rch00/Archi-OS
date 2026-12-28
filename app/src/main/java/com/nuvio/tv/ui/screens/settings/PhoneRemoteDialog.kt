package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.remote.PhoneRemote
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme

/** Opens the code for the phone; from then on the phone is the remote and the keyboard. */
@Composable
internal fun PhoneRemoteRow() {
    var open by remember { mutableStateOf(false) }
    val on = PhoneRemote.address != null
    SettingsActionRow(
        title = tr("Phone as remote"),
        subtitle = tr("Scan once and control 4RCHI0S with the phone. Text can be typed there too."),
        value = tr(if (on) "On" else "Off"),
        onClick = { open = true }
    )
    if (open) PhoneRemoteDialog { open = false }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PhoneRemoteDialog(onDismiss: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val address = PhoneRemote.address
    LaunchedEffect(Unit) { if (!PhoneRemote.isOn(activity)) PhoneRemote.setOn(activity, true) }
    NuvioDialog(onDismiss = onDismiss, title = tr("Phone as remote"), subtitle = tr("Scan the code with the phone's camera. Both have to be in the same Wi-Fi."), width = 720.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            val code = remember(address) { address?.let { runCatching { QrCodeGenerator.generate(it, 520, margin = 1) }.getOrNull() } }
            if (code != null) Image(code.asImageBitmap(), contentDescription = address, modifier = Modifier.size(230.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(
                    tr("Arrows, OK, back, volume and playback, all on the phone."),
                    tr("When a text field is open here, just write on the phone."),
                    tr("It stays connected until you switch it off, also tomorrow. Only while 4RCHI0S is open."),
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary) }
            }
        }
        SettingsActionRow(title = tr("Done"), subtitle = null, onClick = onDismiss)
        SettingsActionRow(title = tr("Switch off and disconnect all phones"), subtitle = null, onClick = { PhoneRemote.setOn(activity, false); onDismiss() })
    }
}
