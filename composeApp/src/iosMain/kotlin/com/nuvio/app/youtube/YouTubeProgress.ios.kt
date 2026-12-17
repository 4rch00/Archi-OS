package com.nuvio.app.youtube

/** YouTube sign-in is not wired on iOS yet, so there is no account history to update. */
internal actual fun reportYouTubeProgress(videoId: String, positionMs: Long) = Unit
