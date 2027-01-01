package com.nuvio.tv.cast

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow

/** Opens what was sent and closes it again. */
@Composable
internal fun CastReceiverHost(navController: NavHostController) {
    val sent = CastReceiver.asked
    LaunchedEffect(sent) {
        if (sent == null) return@LaunchedEffect
        CastReceiver.taken()
        runCatching {
            navController.navigate(Screen.Player.createRoute(streamUrl = sent.url, title = sent.title, startFromBeginning = true)) {
                // The film sent before makes room instead of waiting behind this one.
                if (navController.currentDestination?.route == Screen.Player.route) popUpTo(Screen.Player.route) { inclusive = true }
            }
        }
    }
    val ending = CastReceiver.ending
    val first = remember { ending }
    LaunchedEffect(ending) { if (ending != first && navController.currentDestination?.route == Screen.Player.route) navController.popBackStack() }
}

/** In the player: lets the sender see where it is, pause and jump. Does nothing for everything else. */
@Composable
internal fun CastReceiverPlayer(viewModel: PlayerViewModel) {
    DisposableEffect(viewModel) {
        val done = CastReceiver.playing(viewModel.controller.initialStreamUrl, object : CastReceiver.Player {
            override val positionMs get() = viewModel.playbackTimeline.value.currentPosition
            override val durationMs get() = viewModel.playbackTimeline.value.duration
            override val playing get() = viewModel.uiState.value.isPlaying
            override val ended get() = viewModel.uiState.value.playbackEnded
            override fun toggle() = viewModel.onEvent(PlayerEvent.OnPlayPause)
            override fun seek(ms: Long) = viewModel.onEvent(PlayerEvent.OnSeekTo(ms))
        })
        onDispose { done?.invoke() }
    }
}

@Composable
internal fun CastReceiverRow() {
    val activity = LocalActivity.current ?: return
    var on by remember { mutableStateOf(CastReceiver.isOn(activity)) }
    SettingsToggleRow(
        title = tr("Receive from PC and phone"),
        subtitle = tr("Send films and channels here from Archi OS or with a right click in Windows. Only in your home network and while this app is open."),
        checked = on,
        onToggle = { on = !on; CastReceiver.setOn(activity, on) },
    )
}
