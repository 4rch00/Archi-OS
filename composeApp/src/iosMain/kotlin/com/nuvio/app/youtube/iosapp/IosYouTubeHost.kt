package com.nuvio.app.youtube.iosapp

import com.nuvio.app.features.youtube.YouTubeHost

/** Wires the native OneTube (YouTube) screen into the shared app shell on iOS. */
fun installIosYouTubeHost() {
    if (YouTubeHost.screen == null) {
        YouTubeHost.screen = { modifier, onPlay ->
            IosYouTubeScreen(modifier = modifier, onPlay = onPlay)
        }
    }
}
