package com.nuvio.app.livetv.iosapp

import com.nuvio.app.features.livetv.LiveTvHost

/** Wires the iOS Live TV screen into the shared app shell. */
fun installIosLiveTvHost() {
    if (LiveTvHost.screen == null) {
        LiveTvHost.screen = { modifier, onPlay ->
            IosLiveTvScreen(modifier = modifier, onPlay = onPlay)
        }
    }
}
