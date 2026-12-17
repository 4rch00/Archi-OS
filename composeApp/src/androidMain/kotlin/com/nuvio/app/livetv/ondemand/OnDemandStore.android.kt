package com.nuvio.app.livetv.ondemand

import android.content.Context
import com.nuvio.app.music.MusicPrefs

/**
 * Android's On Demand store is the SQLite database ([OnDemandDatabase]) kept in the app's
 * database folder. The application context is the one Live TV preferences already use.
 */
actual fun createOnDemandStore(): OnDemandStore {
    val context = MusicPrefs.applicationContext()
        ?: error("Live TV On Demand requested before the Android application started")
    return OnDemandDatabase(context)
}

/** The old Android-only continue-watching store was SharedPreferences; read it once for migration. */
internal actual fun readLegacyVodResumeEntries(): Map<String, String> {
    val context = MusicPrefs.applicationContext() ?: return emptyMap()
    return runCatching {
        val prefs = context.getSharedPreferences("livetv_vod_resume", Context.MODE_PRIVATE)
        prefs.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
    }.getOrDefault(emptyMap())
}

internal actual fun clearLegacyVodResumeEntries() {
    val context = MusicPrefs.applicationContext() ?: return
    runCatching {
        context.getSharedPreferences("livetv_vod_resume", Context.MODE_PRIVATE).edit().clear().apply()
    }
}
