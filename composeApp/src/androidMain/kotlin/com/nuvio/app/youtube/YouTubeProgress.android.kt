package com.nuvio.app.youtube

import android.util.Log
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.nuvio.app.music.MusicPrefs

internal actual fun reportYouTubeProgress(videoId: String, positionMs: Long) {
    val app = MusicPrefs.applicationContext() ?: return
    runCatching {
        GlobalPreferences.instance(app)
        val service = YouTubeServiceManager.instance()
        if (!service.signInService.isSigned) return
        service.mediaItemService.updateHistoryPosition(videoId, positionMs / 1000f)
        Log.i("YouTubeProgress", "reported $videoId at ${positionMs / 1000}s")
    }.onFailure { Log.w("YouTubeProgress", "couldn't report $videoId", it) }
}
