package com.nuvio.app.youtube

/** Applies the chosen YouTube content region to the platform's YouTube engine. */
internal expect fun applyYouTubeContentRegion(region: String)

/** Which country's videos YouTube should show. Blank means the device's own region. */
internal object YouTubeContentRegion {
    /** Applies the saved choice before the YouTube feeds load. */
    fun apply() {
        applyYouTubeContentRegion(YouTubeSettings.contentRegion())
    }
}
