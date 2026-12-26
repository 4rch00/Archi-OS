package com.nuvio.app.features.games

import androidx.compose.runtime.Composable
import com.nuvio.app.features.player.EnterImmersivePlayerMode

/** Party games: this screen shows the game, everyone's phone is the controller. */
@Composable
internal fun GamesDesktopScreen() {
    // Nobody touches the computer for minutes; its screen saver must not start meanwhile.
    EnterImmersivePlayerMode(keepScreenAwake = true)
    GamesStage(topPadding = com.nuvio.app.LocalDesktopTopChromePadding.current)
}
