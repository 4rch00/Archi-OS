package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R

/**
 * The network-share (SMB) setup form: server, share, folder and sign-in, with Find on network,
 * a phone page for typing the details, and a connection test.
 *
 * Shared by Live TV settings (recording storage) and Library settings (downloads), which keep
 * to one share. [onSaved] and [onRemoved] let each caller react without this form knowing
 * about either one's other settings.
 */
@Composable
internal fun SmbShareDialog(
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
    onRemoved: () -> Unit = {}
) {
    val context = LocalContext.current
    val existing = remember { com.nuvio.tv.livetv.record.RecordingStorage.smbConfig(context) }
    // The server box, so "Find on network" can put an address straight into it.
    val hostValue = remember { mutableStateOf(existing?.host.orEmpty()) }
    // Everything the phone page sends lands here, so the form shows it.
    val phoneFields = remember {
        mutableStateOf(
            listOf(
                existing?.host.orEmpty(), existing?.share.orEmpty(), existing?.folder.orEmpty(),
                existing?.username.orEmpty(), existing?.password.orEmpty(),
                existing?.port?.toString() ?: "445", existing?.domain.orEmpty()
            )
        )
    }
    var finding by remember { mutableStateOf(false) }
    var phoning by remember { mutableStateOf(false) }
    if (phoning) {
        SmbPhoneDialog(
            onDismiss = { phoning = false },
            onDetails = { d ->
                phoneFields.value = listOf(
                    d.host, d.share, d.folder, d.username, d.password,
                    d.port.ifBlank { "445" }, d.domain
                )
                hostValue.value = d.host
                phoning = false
            }
        )
    }
    if (finding) {
        // Shown instead of the form, so it has the dialog to itself; picking fills the
        // server box and comes back here.
        com.nuvio.tv.ui.screens.settings.SmbFindDialog(
            onDismiss = { finding = false },
            onPick = { host -> hostValue.value = host; finding = false }
        )
    } else SourceFormDialog(
        title = context.getString(R.string.iptv_storage_network_share),
        // The phone's details win when it has sent them, then the server box (Find can
        // fill only that), then what was saved before.
        fields = listOf(
            FormField(context.getString(R.string.iptv_settings_server), "192.168.1.10", hostValue.value),
            FormField(context.getString(R.string.iptv_rec_smb_share), "Recordings", phoneFields.value[1]),
            FormField(context.getString(R.string.iptv_rec_smb_folder), "Nuvio", phoneFields.value[2]),
            FormField(context.getString(R.string.iptv_settings_username), "", phoneFields.value[3]),
            FormField(context.getString(R.string.iptv_settings_password), "", phoneFields.value[4]),
            FormField(context.getString(R.string.iptv_rec_smb_port), "445", phoneFields.value[5]),
            FormField(context.getString(R.string.iptv_rec_smb_domain), "", phoneFields.value[6])
        ),
        onDismiss = onDismiss,
        preserveWhitespaceAt = setOf(4),
        // A computer on the home network, so the address doesn't have to be typed.
        onFind = { finding = true },
        // Or the details typed on a phone, for a server that can't be found.
        onPhone = { phoning = true },
        // Test against the values as typed, before anything is saved.
        onTest = { v ->
            com.nuvio.tv.livetv.record.RecordingStorage.testSmbConfig(
                com.nuvio.tv.livetv.record.SmbConfig(
                    host = v[0].trim(),
                    share = v[1].trim(),
                    folder = v[2].trim(),
                    username = v[3].trim(),
                    password = v[4],
                    port = v[5].toIntOrNull() ?: 445,
                    domain = v[6].trim()
                )
            )
        },
        validate = { v ->
            when {
                v[0].isBlank() -> tr("Enter the server name or IP address.")
                v[1].isBlank() -> tr("Enter the share name.")
                (v[5].toIntOrNull() ?: 0) !in 1..65535 -> tr("The port must be a number from 1 to 65535.")
                else -> null
            }
        },
        toggle = if (existing != null) context.getString(R.string.iptv_rec_smb_remove) to false else null,
        onSave = { v, remove ->
            if (remove) {
                com.nuvio.tv.livetv.record.RecordingStorage.clearSmbConfig(context)
                onRemoved()
                android.widget.Toast.makeText(
                    context,
                    context.getString(R.string.iptv_rec_smb_removed),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                onDismiss()
            } else {
                val config = com.nuvio.tv.livetv.record.SmbConfig(
                    host = v[0].trim(),
                    share = v[1].trim(),
                    folder = v[2].trim(),
                    username = v[3].trim(),
                    password = v[4],
                    port = v[5].toIntOrNull() ?: 445,
                    domain = v[6].trim()
                )
                com.nuvio.tv.livetv.record.RecordingStorage.saveSmbConfig(context, config)
                onSaved()
                onDismiss()
            }
        }
    )
    
}
