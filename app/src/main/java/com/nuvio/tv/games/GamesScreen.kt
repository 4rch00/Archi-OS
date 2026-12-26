package com.nuvio.tv.games

import androidx.compose.runtime.Composable
import com.nuvio.tv.livetv.ui.KeepScreenAwake

/** Party games: the TV shows the game, everyone's phone is the controller. The same show as on the PC. */
@Composable
fun GamesScreen() {
    // People look at their phones for minutes; the screen saver must not start meanwhile.
    KeepScreenAwake(on = true)
    GamesStage()
}
