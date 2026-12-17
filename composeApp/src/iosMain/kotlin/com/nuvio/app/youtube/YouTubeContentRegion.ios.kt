package com.nuvio.app.youtube

/** The native iOS OneTube client picks its region per request; the override will be wired there later. */
internal actual fun applyYouTubeContentRegion(region: String) = Unit
