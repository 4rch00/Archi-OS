package com.nuvio.app.features.games

import androidx.compose.runtime.Composable

/** Party games need a small server in the home network, so each platform installs its own [screen]; without one there is no Games section. */
object GamesHost {
    var screen: (@Composable () -> Unit)? = null

    /** Opens the Games screen; set by the app shell. */
    var open: () -> Unit = {}

    val available: Boolean get() = screen != null
}
