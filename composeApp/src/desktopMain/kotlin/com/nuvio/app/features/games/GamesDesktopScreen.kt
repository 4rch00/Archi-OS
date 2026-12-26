package com.nuvio.app.features.games

import androidx.compose.runtime.Composable

/** Party games: this screen shows the game, everyone's phone is the controller. */
@Composable
internal fun GamesDesktopScreen() = GamesStage(topPadding = com.nuvio.app.LocalDesktopTopChromePadding.current)
