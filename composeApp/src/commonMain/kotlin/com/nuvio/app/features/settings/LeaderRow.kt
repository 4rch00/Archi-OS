package com.nuvio.app.features.settings

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.sync.SetupLeader
import com.nuvio.app.features.collection.CollectionSyncService
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService

/** One switch: what is set here counts everywhere, and nobody else writes over it. */
@Composable
internal fun LeaderRow() {
    val leader = SetupLeader.decides
    val mine = SetupLeader.isMe
    val auth by com.nuvio.app.core.auth.AuthRepository.state.collectAsStateWithLifecycle()
    val signedIn = (auth as? com.nuvio.app.core.auth.AuthState.Authenticated)?.isAnonymous == false
    fun change() {
        if (!signedIn) return
        SetupLeader.choose(!mine)
        if (!mine) {
            // What stands here now is what everybody gets, also where it was not sent before.
            HomeCatalogSettingsSyncService.triggerPush()
            CollectionSyncService.triggerPush()
        }
    }
    Row(Modifier.fillMaxWidth().clickable { change() }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(tr("Only this device decides"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                when {
                    !signedIn -> tr("This device is not signed in. Sign in under Settings, Account, then it works.")
                    mine -> tr("On. Add-ons, plugins, the order of sources and Live TV go from here to all your devices. Every profile sorts its start page itself.")
                    leader != null -> tr("\"{0}\" decides at the moment. What you change here is replaced again. Switch this on to decide here instead.", leader.name)
                    else -> tr("Off: every device can change everything, the last change counts. On: only what is set here counts, everywhere.")
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = mine, enabled = signedIn, onCheckedChange = { change() })
    }
}
