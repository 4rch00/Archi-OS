package com.nuvio.app.features.iptv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture
import com.nuvio.app.features.seerr.SeerrStorage

/** What happens to a running channel when its page is left: asked, or as it was decided once. */
internal object LiveLeave {
    private const val KEY = "live_leave"

    /** The channel that plays on the page right now. */
    var playing by mutableStateOf<String?>(null)

    /** "keep", "stop", or empty: ask every time. Only for this computer. */
    var choice by mutableStateOf(SeerrStorage.loadShared(KEY).orEmpty())
        private set

    fun choose(next: String) {
        choice = next
        SeerrStorage.saveShared(KEY, next)
    }

    /** True: somebody has to be asked first. */
    fun mustAsk(): Boolean = playing != null && choice.isEmpty() && !DesktopPlayerPictureInPicture.isEnabled

    /** The picture goes into its small window, which stays while the page goes. */
    fun keep() {
        if (playing != null && !DesktopPlayerPictureInPicture.isEnabled) DesktopPlayerPictureInPicture.toggle()
    }
}

@Composable
internal fun LiveLeaveDialog(onStay: () -> Unit, onLeave: (keep: Boolean) -> Unit) {
    var always by remember { mutableStateOf(false) }
    fun go(keep: Boolean) {
        if (always) LiveLeave.choose(if (keep) "keep" else "stop")
        onLeave(keep)
    }
    com.nuvio.app.core.ui.CoverNativeVideo(covering = true)
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text(tr("Keep the channel running?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("{0} can go on in a small window while you look around.", LiveLeave.playing.orEmpty()))
                Row(Modifier.fillMaxWidth().clickable { always = !always }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(always, { always = it })
                    Text(tr("Always do it this way"))
                }
            }
        },
        confirmButton = { TextButton(onClick = { go(true) }) { Text(tr("Small window")) } },
        dismissButton = { TextButton(onClick = { go(false) }) { Text(tr("Stop the channel")) } },
    )
}
