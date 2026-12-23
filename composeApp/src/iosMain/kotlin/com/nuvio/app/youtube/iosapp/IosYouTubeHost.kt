package com.nuvio.app.youtube.iosapp

import com.nuvio.app.features.youtube.YouTubeHost
import com.nuvio.app.youtube.YouTubeProgress
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.YouTubeSponsorBlock

/** Wires the native OneTube (YouTube) screen into the shared app shell on iOS. */
fun installIosYouTubeHost() {
    if (YouTubeHost.screen == null) {
        YouTubeHost.screen = { modifier, onPlay ->
            IosYouTubeScreen(modifier = modifier, onPlay = onPlay)
        }
    }
    // OneTube videos opened in the app's full-screen player (tapping fullscreen or rotating to
    // landscape) use the shared player screen. Keep YouTube's watch progress and SponsorBlock
    // behaviour working while they play there, like the Android app does.
    YouTubeHost.recordProgress = { contentId, positionMs, durationMs ->
        if (!contentId.startsWith("livetv:")) {
            YouTubeProgress.record(contentId, positionMs, durationMs)
        }
    }
    YouTubeHost.sponsorSegments = { videoId -> YouTubeSponsorBlock.segments(videoId) }
    YouTubeHost.sponsorAutoSkip = { !YouTubeSettings.sponsorAsk() }
}
