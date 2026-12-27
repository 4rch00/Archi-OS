package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.i18n.tr
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.components.NuvioDialog
import kotlinx.coroutines.delay

/** Holding OK on a page in the side menu opens its settings right there: order, on and off. */
object SideMenuEditor {
    var open by mutableStateOf(false)
}

@Composable
fun SideMenuEditorDialog() {
    if (!SideMenuEditor.open) return
    val first = remember { FocusRequester() }
    NuvioDialog(onDismiss = { SideMenuEditor.open = false }, title = tr("Edit the menu"), width = 820.dp, usePlatformDefaultWidth = false) {
        Box(Modifier.fillMaxWidth().height(380.dp)) { SideMenuSettingsContent(first) }
    }
    LaunchedEffect(Unit) {
        delay(200)
        runCatching { first.requestFocus() }
    }
}
