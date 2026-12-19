package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.platform.liveTvJson
import kotlin.time.Clock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Stored-value format and account-sync rules for [RecordingResume], the same as the TV app's
 * `RecordingResume`. Each recording's local value is one of:
 *
 * - `"<positionMs>,<durationMs>,<changedAtMs>"`: a saved playback position
 * - `"W,<changedAtMs>"`: watched to the end (or marked watched)
 * - `"X,<changedAtMs>"`: cleared / unwatched tombstone, kept so the clearing syncs
 *
 * Older values (`"<positionMs>,<durationMs>"` and `"W"`) are still read, and are upgraded safely
 * when merged with the synced copy in the `recording_watched` Live TV preference (a JSON object
 * of recording id to value).
 */
internal object RecordingResumeCodec {
    const val SYNC_KEY = "recording_watched"
    const val WATCHED = "W"
    const val CLEARED = "X"
    const val MIRROR_DELAY_MS = 60_000L
    const val FORGET_CLEARED_AFTER_MS = 90L * 24 * 3600 * 1000
    /** Positions and watched marks older than this stop being carried between devices. */
    const val FORGET_POSITION_AFTER_MS = 180L * 24 * 3600 * 1000
    /** Anything before this cannot be a real "last changed" time; never age it out on a guess. */
    const val MIN_VALID_STAMP_MS = 1_577_836_800_000L
    /** A stamp further ahead than this is a wrong device clock, not a newer change. */
    const val CLOCK_AHEAD_TOLERANCE_MS = 5L * 60 * 1000
    /** Migration stamp for entries saved before times were kept. */
    const val LEGACY_STAMP_MS = 1L
    private const val NEAR_END_MS = 60_000L

    fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    /** Near the end counts as watched: start from the beginning next time. */
    fun isDone(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs >= durationMs - NEAR_END_MS

    fun encodeSave(positionMs: Long, durationMs: Long, now: Long): String =
        if (isDone(positionMs, durationMs)) encodeWatched(now) else "$positionMs,$durationMs,$now"

    fun encodeWatched(now: Long): String = "$WATCHED,$now"

    fun encodeCleared(now: Long): String = "$CLEARED,$now"

    /** Watched to the end (or marked as watched); old plain `"W"` still counts. */
    fun isWatched(value: String?): Boolean = value?.substringBefore(',') == WATCHED

    fun isCleared(value: String?): Boolean = value?.substringBefore(',') == CLEARED

    /** Position and length, or null if not started, watched or cleared. */
    fun decodeResume(value: String?): Pair<Long, Long>? {
        if (value.isNullOrBlank()) return null
        val p = value.split(',')
        if (p[0] == WATCHED || p[0] == CLEARED) return null
        val pos = p.getOrNull(0)?.toLongOrNull() ?: return null
        return pos to (p.getOrNull(1)?.toLongOrNull() ?: 0L)
    }

    /** When an entry last changed (0 for entries saved before times were kept). */
    fun stamp(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        val p = value.split(',')
        val needed = if (p[0] == WATCHED || p[0] == CLEARED) 2 else 3
        return if (p.size >= needed) p[needed - 1].toLongOrNull() ?: 0L else 0L
    }

    /** [value] with a wildly future change time replaced by [now]. */
    fun canonical(value: String, now: Long): String {
        val p = value.split(',')
        val needed = if (p[0] == WATCHED || p[0] == CLEARED) 2 else 3
        if (p.size < needed) return value
        val at = p[needed - 1].toLongOrNull() ?: return value
        if (at <= now + CLOCK_AHEAD_TOLERANCE_MS) return value
        return (p.take(needed - 1) + now.toString()).joinToString(",")
    }

    /** The JSON blob (recording id to value) as a map; unreadable or blank entries are skipped. */
    fun decodeBlob(raw: String?): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (raw.isNullOrBlank()) return out
        val obj = runCatching { liveTvJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return out
        obj.forEach { (id, element) ->
            val value = (element as? JsonPrimitive)?.contentOrNull ?: return@forEach
            if (id.isNotBlank() && value.isNotBlank()) out[id] = value
        }
        return out
    }

    fun encodeBlob(entries: Map<String, String>): String = buildJsonObject {
        entries.forEach { (id, value) -> put(id, JsonPrimitive(value)) }
    }.toString()

    /**
     * Merges the synced copies of two devices (the same per-recording rule as the TV app's
     * `LiveTvDriveSync`): for each recording whichever side changed it last wins; a tombstone
     * `"X,time"` is a normal newer value, so it clears an older position/watched mark.
     */
    fun mergeSyncedBlob(localRaw: String?, remoteRaw: String?, now: Long = nowMs()): String {
        val localMap = decodeBlob(localRaw)
        val remoteMap = decodeBlob(remoteRaw)
        val out = LinkedHashMap<String, String>()
        val ids = LinkedHashSet<String>().apply {
            addAll(localMap.keys)
            addAll(remoteMap.keys)
        }
        ids.forEach { id ->
            val lv = localMap[id]?.let { canonical(it, now) }.orEmpty()
            val rv = remoteMap[id]?.let { canonical(it, now) }.orEmpty()
            val pick = if (rv.isBlank() || (lv.isNotBlank() && stamp(lv) > stamp(rv))) lv else rv
            if (pick.isNotBlank()) out[id] = pick
        }
        return encodeBlob(out)
    }

    data class ApplyResult(
        val localUpdates: Map<String, String?>,
        val changed: Boolean,
    )

    /** Takes in the synced copy: whatever changed later than this device's own entry wins. */
    fun applySyncedBlob(localEntries: Map<String, String>, remoteRaw: String, now: Long): ApplyResult {
        if (remoteRaw.isBlank()) return ApplyResult(emptyMap(), false)
        val remote = decodeBlob(remoteRaw)
        val updates = LinkedHashMap<String, String?>()
        remote.forEach { (id, rawRemote) ->
            val r = canonical(rawRemote, now)
            if (r.isBlank()) return@forEach
            val stored = localEntries[id]
            val l = stored?.let { canonical(it, now) }
            if (stored != null && l != null && l != stored) {
                // A stamp from a device with a fast clock is stored back clamped, so it can only
                // win once, not for as long as the wrong timestamp is in the future.
                updates[id] = l
            }
            if (stamp(r) > stamp(l) && r != l) {
                updates[id] = r
            }
        }
        return ApplyResult(updates, updates.isNotEmpty())
    }

    data class MergeResult(
        val blob: String,
        val localUpdates: Map<String, String?>,
    )

    /**
     * The synced copy [currentRaw] with this device's newer entries added, fixing local legacy
     * entries / future stamps / stale tombstones safely (the same rules as the TV app's
     * `RecordingResume.merged`).
     */
    fun mergeLocalIntoAccount(localEntries: Map<String, String>, currentRaw: String, now: Long): MergeResult {
        val out = decodeBlob(currentRaw)
        val updates = LinkedHashMap<String, String?>()
        val forgotten = ArrayList<String>()
        localEntries.forEach { (id, raw) ->
            if (id.isBlank() || raw.isBlank()) return@forEach
            val v = canonical(raw, now)
            val accountRaw = out[id].orEmpty()
            val account = accountRaw.takeIf { it.isNotBlank() }?.let { canonical(it, now) }
            if (account != null && account != accountRaw) out[id] = account

            if (stamp(v) == 0L) {
                // Saved before times were kept: it carries no time at all. It may be pushed once
                // only when the account has nothing for this recording. If the account does have
                // one, its value is the newer state and is adopted here; never stamp the legacy
                // spot with "now", or it would overwrite the account on the next sync.
                if (account != null) {
                    updates[id] = account
                    return@forEach
                }
                val migrated = "$v,$LEGACY_STAMP_MS"
                updates[id] = migrated
                out[id] = migrated
                return@forEach
            }

            val kind = v.substringBefore(',')
            val at = stamp(v)
            if (account == null && kind != CLEARED && at >= MIN_VALID_STAMP_MS &&
                now - at > FORGET_POSITION_AFTER_MS
            ) {
                // Long-abandoned spot: stop carrying it (and every YouTube video ever started)
                // in the synced blob forever.
                forgotten += id
                return@forEach
            }
            if (v != raw) updates[id] = v
            if (at > stamp(account)) out[id] = v
            if (kind == CLEARED && now - at > FORGET_CLEARED_AFTER_MS) forgotten += id
        }
        forgotten.forEach { id -> updates[id] = null }
        // Cleared entries only exist so the clearing syncs; old spots age out too.
        out.keys.toList().forEach { id ->
            val stored = out[id].orEmpty()
            val v = canonical(stored, now)
            if (v != stored) out[id] = v
            val kind = v.substringBefore(',')
            val at = stamp(v)
            when {
                kind == CLEARED && now - at > FORGET_CLEARED_AFTER_MS -> out.remove(id)
                kind != CLEARED && at >= MIN_VALID_STAMP_MS && now - at > FORGET_POSITION_AFTER_MS -> out.remove(id)
            }
        }
        // Nothing to sync yet: leave the key unset rather than writing an empty blob that makes
        // the whole Live TV setup look changed on the first start after the update.
        val blob = if (out.isEmpty() && currentRaw.isBlank()) currentRaw else encodeBlob(out)
        return MergeResult(blob, updates)
    }

    /** Puts [recordingId]'s [value] in the synced copy [currentRaw] when it is newer than what's there. */
    fun mergeMirrorEntry(currentRaw: String, recordingId: String, value: String, now: Long): String {
        val out = decodeBlob(currentRaw)
        val currentValue = out[recordingId].orEmpty()
        val remote = currentValue.takeIf { it.isNotBlank() }?.let { canonical(it, now) }
        if (remote != null && remote != currentValue) out[recordingId] = remote
        if (stamp(value) > stamp(remote)) out[recordingId] = value
        return encodeBlob(out)
    }
}
