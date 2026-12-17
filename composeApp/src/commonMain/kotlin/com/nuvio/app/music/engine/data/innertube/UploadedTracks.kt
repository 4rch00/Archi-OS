package com.nuvio.app.music.engine.data.innertube

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Video ids known to be the signed-in user's own uploads, which need an upload-hinted request. */
object UploadedTracks {

    private const val MAX_REMEMBERED = 20_000

    private val lock = SynchronizedObject()
    private val ids = mutableSetOf<String>()

    fun mark(videoId: String) {
        if (videoId.isBlank()) return
        synchronized(lock) {
            if (ids.size >= MAX_REMEMBERED) ids.clear()
            ids.add(videoId)
        }
    }

    fun contains(videoId: String): Boolean = synchronized(lock) { videoId in ids }

    /** Forgets everything — an account switch is a different private library. */
    fun clear() {
        synchronized(lock) { ids.clear() }
    }
}
