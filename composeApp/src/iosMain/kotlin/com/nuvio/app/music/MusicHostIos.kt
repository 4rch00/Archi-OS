package com.nuvio.app.music

import androidx.compose.foundation.layout.Box
import com.nuvio.app.features.music.MusicHost

/** Wires the Music section and its now-playing pill into the shared app shell on iOS. */
fun installIosMusicHost() {
    if (MusicHost.screen == null) {
        MusicHost.screen = { modifier ->
            Box(modifier) { MusicScreen() }
        }
    }
    if (MusicHost.nowPlayingPill == null) {
        MusicHost.nowPlayingPill = { modifier, onOpen ->
            MusicNowPlayingPill(modifier = modifier, onOpen = onOpen)
        }
    }
}
