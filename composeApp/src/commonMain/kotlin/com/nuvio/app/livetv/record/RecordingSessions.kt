package com.nuvio.app.livetv.record

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Job-owned state, independent of local/shared folder scans and screen lifecycles. */
internal class RecordingSessions {
    private val lock = SynchronizedObject()
    private val entries = HashMap<String, LiveTvRecording>()

    fun start(rec: LiveTvRecording) { synchronized(lock) { entries[rec.id] = rec } }

    fun get(id: String): LiveTvRecording? = synchronized(lock) { entries[id] }

    fun snapshot(): List<LiveTvRecording> = synchronized(lock) { entries.values.toList() }

    fun finish(id: String) { synchronized(lock) { entries.remove(id) } }

    fun isEmpty(): Boolean = synchronized(lock) { entries.isEmpty() }

    fun update(rec: LiveTvRecording) {
        synchronized(lock) {
            val owned = entries[rec.id] ?: return
            if (owned.dir == rec.dir) entries[rec.id] = rec
        }
    }
}

internal object RecordingCatalog {
    /** Ownership is determined by the local path, never by IDs seen in an earlier SMB scan. */
    fun merge(
        current: List<LiveTvRecording>,
        scanned: List<LiveTvRecording>,
        remoteRoot: String,
        active: List<LiveTvRecording>,
    ): List<LiveTvRecording> {
        val local = active + current.filter { !it.dir.startsWith(remoteRoot) }
        val ids = HashSet<String>()
        val shares = HashSet<String>()
        return (local + scanned).filter { rec ->
            if (rec.id in ids || (rec.smbDir != null && rec.shareDir in shares)) false
            else {
                ids += rec.id
                if (rec.smbDir != null) shares += rec.shareDir
                true
            }
        }.sortedByDescending { it.startedAtMs }
    }
}
