package com.nuvio.app.games

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView

/** Party games on the phone or tablet: the same show as on the PC and the TV. Back leaves it. */
@Composable
fun GamesScreen() {
    val view = LocalView.current
    // The room closes when this phone goes to sleep.
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0A08)).safeDrawingPadding().imePadding()) { GamesStage() }
}
