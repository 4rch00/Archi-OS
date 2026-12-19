package com.nuvio.app.livetv.record

import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Keeps [RecordingResume]'s local saved spots and the synced `recording_watched` Live TV
 * preference the same, the same way the TV app does: remote changes from another device are
 * applied to local storage after a sync/merge, and local changes are mirrored into the synced
 * preference (at once for watched/cleared, within a minute for a playback position). The
 * preference itself travels through the existing Drive/Cloud Live TV sync.
 */
internal object RecordingWatchedSync {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val startLock = SynchronizedObject()
    private val mirrorLock = SynchronizedObject()
    private val mirrorPending = HashSet<String>()
    @Volatile private var syncStarted = false
    @Volatile private var writeSynced: (suspend ((String) -> String) -> Unit)? = null

    /**
     * Starts keeping this device's spots and the synced copy [synced] the same (once). [write]
     * edits the synced `recording_watched` preference with the transform it is given.
     */
    fun start(synced: Flow<String>, write: suspend ((String) -> String) -> Unit) {
        val shouldStart = synchronized(startLock) {
            if (syncStarted) {
                false
            } else {
                syncStarted = true
                true
            }
        }
        if (!shouldStart) return
        writeSynced = write
        scope.launch {
            var first = true
            synced.collect { raw ->
                val changedHere = runCatching { applySynced(raw) }.getOrDefault(false)
                // Spots this device has that the synced copy lacks (or has older): send them up.
                if (first || changedHere) {
                    runCatching {
                        write { current -> mergeLocalIntoAccount(current) }
                    }
                }
                first = false
            }
        }
    }

    /** Takes in the synced copy: whatever changed later than this device's own entry wins. */
    internal fun applySynced(raw: String, now: Long = RecordingResumeCodec.nowMs()): Boolean {
        if (raw.isBlank()) return false
        val result = RecordingResumeCodec.applySyncedBlob(RecordingResumeStore.readAll(), raw, now)
        if (result.changed && result.localUpdates.isNotEmpty()) {
            RecordingResumeStore.write(result.localUpdates)
        }
        return result.changed
    }

    /** The synced copy [current] with this device's newer entries added (old entries upgraded safely). */
    internal fun mergeLocalIntoAccount(current: String, now: Long = RecordingResumeCodec.nowMs()): String {
        val result = RecordingResumeCodec.mergeLocalIntoAccount(RecordingResumeStore.readAll(), current, now)
        if (result.localUpdates.isNotEmpty()) RecordingResumeStore.write(result.localUpdates)
        return result.blob
    }

    /**
     * Puts [recordingId]'s current entry in the synced copy: at once for watched/cleared
     * ([immediate]), within a minute for a playback position. Called after local writes.
     */
    internal fun onLocalChanged(recordingId: String, immediate: Boolean) {
        if (!syncStarted) return
        if (!immediate) {
            val added = synchronized(mirrorLock) { mirrorPending.add(recordingId) }
            if (!added) return
        }
        scope.launch {
            if (!immediate) delay(RecordingResumeCodec.MIRROR_DELAY_MS)
            synchronized(mirrorLock) { mirrorPending.remove(recordingId) }
            runCatching {
                val stored = RecordingResumeStore.read(recordingId) ?: return@launch
                val now = RecordingResumeCodec.nowMs()
                val value = RecordingResumeCodec.canonical(stored, now)
                if (value != stored) {
                    RecordingResumeStore.write(mapOf(recordingId to value))
                }
                val writer = writeSynced ?: return@launch
                writer { current ->
                    RecordingResumeCodec.mergeMirrorEntry(
                        currentRaw = current,
                        recordingId = recordingId,
                        value = value,
                        now = RecordingResumeCodec.nowMs(),
                    )
                }
            }
        }
    }
}
