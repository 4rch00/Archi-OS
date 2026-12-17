package com.nuvio.app.livetv.data

import com.nuvio.app.music.MusicPrefs

/**
 * Android's guide store is the SQLite database ([EpgDatabase]), kept in the app's database
 * folder. The application context is the one Live TV preferences already use.
 */
actual fun createEpgStore(): EpgStore {
    val context = MusicPrefs.applicationContext()
        ?: error("Live TV guide requested before the Android application started")
    return EpgDatabase(context)
}
