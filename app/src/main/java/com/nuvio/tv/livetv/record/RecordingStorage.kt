package com.nuvio.tv.livetv.record

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File
import java.util.Locale
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import kotlinx.coroutines.launch

/**
 * The places recordings can be saved: this device, and each USB drive (or SD card) that's
 * plugged in. Each one uses the app's own folder on that drive, which needs no permission and
 * no folder picker. A drive is remembered by its id, so it's found again when plugged back in.
 */
object RecordingStorage {
    /** Saved-to id for the SMB share. */
    const val SMB_ID = "smb"

    data class Choice(
        /** "" for this device, else the drive's id. */
        val id: String,
        val label: String,
        /** The recordings folder on it. */
        val dir: File,
        val freeBytes: Long,
        val totalBytes: Long,
        /** The media lives on an SMB share; [dir] is the local staging folder. */
        val isSmb: Boolean = false
    ) {
        val isDevice: Boolean get() = id.isEmpty()
        /** Where Pause and Rewind Anytime keeps its buffer on this place. */
        val timeshiftDir: File get() = File(dir.parentFile ?: dir, "timeshift")
    }

    /** Local folder that mirrors an SMB recording (metadata and playlists stay here). */
    fun smbStagingDir(context: Context): File = File(context.filesDir, "recordings_smb")

    /** The configured share's label, or null when it hasn't been set up. */
    fun smbLabel(context: Context): String? = SmbSettings.load(context)?.label

    fun isSmbConfigured(context: Context): Boolean = SmbSettings.load(context) != null

    fun smbConfig(context: Context): SmbConfig? = SmbSettings.load(context)

    fun saveSmbConfig(context: Context, config: SmbConfig) {
        SmbSettings.save(context, config)
        SmbSpace.refresh(context, config)
    }

    fun clearSmbConfig(context: Context) {
        SmbSettings.clear(context)
    }

    fun testSmbConfig(config: SmbConfig): Result<String> = SmbClient.test(config)

    /** Every place recordings can go right now (this device first). */
    fun choices(context: Context): List<Choice> {
        val displayContext = context.withAppLocale()
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val dirs = runCatching { context.getExternalFilesDirs(null).toList() }.getOrDefault(emptyList())
        val out = ArrayList<Choice>()
        dirs.forEachIndexed { i, base ->
            if (base == null) return@forEachIndexed
            val mounted = runCatching { Environment.getExternalStorageState(base) == Environment.MEDIA_MOUNTED }.getOrDefault(i == 0)
            if (!mounted) return@forEachIndexed
            val vol = runCatching { sm?.getStorageVolume(base) }.getOrNull()
            val primary = i == 0 || vol?.isPrimary == true
            val id = if (primary) "" else (vol?.uuid ?: base.absolutePath)
            val label = if (primary) displayContext.getString(R.string.iptv_storage_this_device)
                else runCatching { vol?.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: displayContext.getString(R.string.iptv_storage_usb_drive)
            out += Choice(
                id = id,
                label = label,
                dir = File(base, "recordings"),
                freeBytes = runCatching { base.usableSpace }.getOrDefault(0L),
                totalBytes = runCatching { base.totalSpace }.getOrDefault(0L)
            )
        }
        // Drives Android has mounted but didn't hand the app a folder on in the list above. That
        // folder is made on first ask, and on some boxes the first ask after plugging a drive in
        // (or for big, slow-to-wake drives) comes back empty; asking for the drive's folder
        // directly usually works.
        for (vol in volumes(sm)) {
            if (vol.isPrimary || !vol.isRemovable) continue
            if (vol.state != Environment.MEDIA_MOUNTED) continue
            val id = vol.uuid ?: continue
            if (out.any { it.id == id }) continue
            val base = appFolderOn(context, vol) ?: continue
            out += Choice(
                id = id,
                label = runCatching { vol.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: displayContext.getString(R.string.iptv_storage_usb_drive),
                dir = File(base, "recordings"),
                freeBytes = runCatching { base.usableSpace }.getOrDefault(0L),
                totalBytes = runCatching { base.totalSpace }.getOrDefault(0L)
            )
        }
        if (out.none { it.isDevice }) {
            val f = File(context.filesDir, "recordings")
            out.add(0, Choice("", displayContext.getString(R.string.iptv_storage_this_device), f, runCatching { context.filesDir.usableSpace }.getOrDefault(0L), runCatching { context.filesDir.totalSpace }.getOrDefault(0L)))
        }
        // SMB is always listed so the picker can offer setup; when it isn't configured the
        // recorder falls back to this device.
        val smb = SmbSettings.load(context)
        out += Choice(
            id = SMB_ID,
            label = if (smb != null) {
                displayContext.getString(R.string.iptv_storage_network_share) + " · " + smb.label
            } else {
                displayContext.getString(R.string.iptv_storage_network_share)
            },
            dir = smbStagingDir(context),
            freeBytes = if (smb != null) SmbSpace.freeBytes else 0L,
            totalBytes = 0L,
            isSmb = true
        )
        if (smb != null) SmbSpace.refresh(context, smb)
        return out.distinctBy { it.id }
    }

    /** A drive Android can see but recordings can't go to, and why (shown in the drive list). */
    data class Problem(val label: String, val reason: String)

    /**
     * Drives plugged in that can't be used, with the reason, so the drive list can say why one
     * is missing instead of just leaving it out.
     */
    fun problems(context: Context): List<Problem> {
        val displayContext = context.withAppLocale()
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val usable = choices(context).map { it.id }.toSet()
        return volumes(sm).filter { it.isRemovable && !it.isPrimary && (it.uuid == null || it.uuid !in usable) }
            .mapNotNull { vol ->
                val label = runCatching { vol.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: displayContext.getString(R.string.iptv_storage_usb_drive)
                val reason = when (vol.state) {
                    Environment.MEDIA_MOUNTED_READ_ONLY ->
                        displayContext.getString(R.string.iptv_storage_read_only)
                    Environment.MEDIA_UNMOUNTABLE, Environment.MEDIA_NOFS ->
                        displayContext.getString(R.string.iptv_storage_unsupported_format)
                    Environment.MEDIA_CHECKING, Environment.MEDIA_UNMOUNTED, Environment.MEDIA_EJECTING ->
                        displayContext.getString(R.string.iptv_storage_not_ready)
                    Environment.MEDIA_MOUNTED ->
                        displayContext.getString(R.string.iptv_storage_no_app_folder)
                    Environment.MEDIA_REMOVED, Environment.MEDIA_BAD_REMOVAL -> null
                    else -> displayContext.getString(R.string.iptv_storage_unusable_state, vol.state)
                } ?: return@mapNotNull null
                Problem(label, reason)
            }
    }

    private fun volumes(sm: StorageManager?): List<android.os.storage.StorageVolume> =
        runCatching { sm?.storageVolumes.orEmpty() }.getOrDefault(emptyList())

    /** The app's own folder on a drive (no permission needed), made if it isn't there yet. */
    private fun appFolderOn(context: Context, vol: android.os.storage.StorageVolume): File? {
        // Asking again often makes the folder the first ask didn't.
        runCatching { context.getExternalFilesDirs(null).toList() }.getOrNull()?.forEach { base ->
            if (base != null && runCatching { (context.getSystemService(Context.STORAGE_SERVICE) as StorageManager).getStorageVolume(base)?.uuid }.getOrNull() == vol.uuid) {
                return base
            }
        }
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        val root = runCatching { vol.directory }.getOrNull() ?: return null
        val dir = File(root, "Android/data/${context.packageName}/files")
        return dir.takeIf { runCatching { (it.isDirectory || it.mkdirs()) && it.canWrite() }.getOrDefault(false) }
    }

    /** The place for [id], or this device if that drive isn't plugged in. */
    fun resolve(context: Context, id: String): Choice {
        val all = choices(context)
        val chosen = all.firstOrNull { it.id == id }
        if (chosen != null) {
            // An SMB share that was never set up (or cleared) records to this device instead.
            if (chosen.isSmb && SmbSettings.load(context) == null) return all.first { it.isDevice }
            return chosen
        }
        return all.first { it.isDevice }
    }

    fun sizeLabel(bytes: Long): String = sizeLabel(bytes, Locale.US)

    /** UI callers may use the app locale; existing callers retain their US-format output. */
    fun sizeLabel(bytes: Long, locale: Locale): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(locale, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(locale, "%.0f MB", bytes / (1024.0 * 1024))
        else -> String.format(locale, "%d KB", bytes / 1024)
    }
}

/**
 * Where you'd got to in each recording, so it carries on from there next time (saved by Nuvio's
 * player while a recording plays; kept out of Continue Watching and your watch history).
 *
 * Each entry also records when it last changed, and a copy is kept in Live TV's synced settings
 * ("recording_watched"), so the newest spot (or watched tick) follows the recording to every TV and
 * phone on the same account. Stored value: "position,length,time", "W,time" (watched) or
 * "X,time" (cleared, kept so the clearing syncs too).
 */
object RecordingResume {
    private const val PREFS = "livetv_recording_resume"
    const val CONTENT_TYPE = "recording"
    private const val PREFIX = "rec:"
    /** Synced copy of the saved spots (a JSON object: recording id → value). */
    const val SYNC_KEY = "recording_watched"
    private const val WATCHED = "W"
    private const val CLEARED = "X"
    private const val MIRROR_DELAY_MS = 60_000L
    private const val FORGET_CLEARED_AFTER_MS = 90L * 24 * 3600 * 1000
    /** Positions and watched marks older than this stop being carried between devices. */
    private const val FORGET_POSITION_AFTER_MS = 180L * 24 * 3600 * 1000
    /** Anything before this cannot be a real "last changed" time; never age it out on a guess. */
    private const val MIN_VALID_STAMP_MS = 1_577_836_800_000L

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val mirrorLock = Any()
    private val mirrorPending = HashSet<String>()
    @Volatile private var syncStarted = false
    @Volatile private var writeSynced: (suspend ((String) -> String) -> Unit)? = null

    /** When an entry last changed (0 for entries saved before times were kept). */
    private fun stamp(v: String?): Long {
        val p = v?.split(',') ?: return 0L
        // "position,length,time", or "W,time" / "X,time"; the older "position,length" has no time.
        val needed = if (p[0] == WATCHED || p[0] == CLEARED) 2 else 3
        return if (p.size >= needed) p[needed - 1].toLongOrNull() ?: 0L else 0L
    }

    /** A stamp further ahead than this is a wrong device clock, not a newer change. */
    private const val CLOCK_AHEAD_TOLERANCE_MS = 5L * 60 * 1000

    /**
     * [v] with a wildly future change time replaced by [now]: a TV whose clock runs ahead must
     * not pin a "watched"/"cleared" mark for days in the synced copy.
     */
    internal fun canonical(v: String, now: Long = System.currentTimeMillis()): String {
        val p = v.split(',')
        val needed = if (p[0] == WATCHED || p[0] == CLEARED) 2 else 3
        if (p.size < needed) return v
        val at = p[needed - 1].toLongOrNull() ?: return v
        if (at <= now + CLOCK_AHEAD_TOLERANCE_MS) return v
        return (p.take(needed - 1) + now.toString()).joinToString(",")
    }

    fun contentIdFor(recordingId: String) = PREFIX + recordingId
    /** YouTube fork: YouTube videos use the same path: own resume point, never Continue Watching, history or Trakt. */
    const val YOUTUBE_CONTENT_TYPE = "youtube"

    fun isRecording(contentType: String?) =
        contentType.equals(CONTENT_TYPE, ignoreCase = true) ||
            contentType.equals(YOUTUBE_CONTENT_TYPE, ignoreCase = true)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(context: Context, contentId: String?, positionMs: Long, durationMs: Long) {
        val id = contentId?.removePrefix(PREFIX) ?: return
        // Near the end counts as watched: start from the beginning next time.
        val done = durationMs > 0 && positionMs >= durationMs - 60_000L
        val now = System.currentTimeMillis()
        runCatching {
            prefs(context).edit().apply {
                if (done) putString(id, "$WATCHED,$now") else putString(id, "$positionMs,$durationMs,$now")
            }.apply()
        }
        mirror(context, id, now = done)
    }

    /** Watched to the end (or marked as watched). */
    fun isWatched(context: Context, recordingId: String): Boolean =
        runCatching { prefs(context).getString(recordingId, null)?.substringBefore(',') == WATCHED }.getOrDefault(false)

    fun markWatched(context: Context, recordingId: String) {
        runCatching { prefs(context).edit().putString(recordingId, "$WATCHED,${System.currentTimeMillis()}").apply() }
        mirror(context, recordingId, now = true)
    }

    /** Position and length, or null if not started (or finished). */
    fun load(context: Context, contentId: String?): Pair<Long, Long>? {
        val id = contentId?.removePrefix(PREFIX) ?: return null
        val v = runCatching { prefs(context).getString(id, null) }.getOrNull() ?: return null
        val p = v.split(',')
        val pos = p.getOrNull(0)?.toLongOrNull() ?: return null
        return pos to (p.getOrNull(1)?.toLongOrNull() ?: 0L)
    }

    fun clear(context: Context, recordingId: String) {
        runCatching { prefs(context).edit().putString(recordingId, "$CLEARED,${System.currentTimeMillis()}").apply() }
        mirror(context, recordingId, now = true)
    }

    // ---------------------------------------------------------------- sync with other devices

    /**
     * Starts keeping this device's spots and the synced copy the same (once). The synced copy comes
     * from, and goes to, the other TVs and phones on the account through Live TV's account sync.
     */
    fun startSync(context: Context, synced: kotlinx.coroutines.flow.Flow<String>, write: suspend ((String) -> String) -> Unit) {
        if (syncStarted) return
        syncStarted = true
        writeSynced = write
        val app = context.applicationContext
        scope.launch {
            var first = true
            synced.collect { raw ->
                val changedHere = runCatching { applySynced(app, raw) }.getOrDefault(false)
                // Spots this device has that the synced copy lacks (or has older): send them up.
                if (first || changedHere) runCatching { write { current -> merged(app, current) } }
                first = false
            }
        }
    }

    /** Takes in the synced copy: whatever changed later than this device's own entry wins. */
    internal fun applySynced(context: Context, raw: String): Boolean {
        if (raw.isBlank()) return false
        val remote = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return false
        val p = prefs(context)
        var edit: android.content.SharedPreferences.Editor? = null
        val now = System.currentTimeMillis()
        remote.keys().forEach { id ->
            val r = remote.optString(id).takeIf { it.isNotBlank() }?.let { canonical(it, now) } ?: return@forEach
            val stored = p.getString(id, null)
            val l = stored?.let { canonical(it, now) }
            if (stored != null && l != null && l != stored) {
                // A stamp from a device with a fast clock is stored back clamped, so it can only
                // win once, not for as long as the wrong timestamp is in the future.
                if (edit == null) edit = p.edit()
                edit!!.putString(id, l)
            }
            if (stamp(r) > stamp(l) && r != l) {
                if (edit == null) edit = p.edit()
                edit!!.putString(id, r)
            }
        }
        edit?.apply()
        return edit != null
    }

    /** The synced copy [current] with this device's newer entries added. */
    internal fun merged(context: Context, current: String): String {
        val out = runCatching { org.json.JSONObject(current.ifBlank { "{}" }) }.getOrDefault(org.json.JSONObject())
        val p = prefs(context)
        val now = System.currentTimeMillis()
        var upgraded: android.content.SharedPreferences.Editor? = null
        fun writeLocal(id: String, value: String) {
            if (upgraded == null) upgraded = p.edit()
            upgraded!!.putString(id, value)
        }
        val forgotten = ArrayList<String>()
        p.all.forEach { (id, any) ->
            var v = any as? String ?: return@forEach
            v = canonical(v, now)
            val accountRaw = out.optString(id)
            val account = accountRaw.takeIf { it.isNotBlank() }?.let { canonical(it, now) }
            if (account != null && account != accountRaw) out.put(id, account)

            if (stamp(v) == 0L) {
                // Saved before times were kept: it carries no time at all. It may be pushed once
                // only when the account has nothing for this recording. If the account does have
                // one, its value is the newer state and is adopted here; never stamp the legacy
                // spot with "now", or it would overwrite the account on the next sync.
                if (account != null) {
                    writeLocal(id, account)
                    return@forEach
                }
                v = "$v,1"
                writeLocal(id, v)
                out.put(id, v)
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
            if (v != any) writeLocal(id, v)
            if (at > stamp(account)) out.put(id, v)
            if (kind == CLEARED && now - at > FORGET_CLEARED_AFTER_MS) forgotten += id
        }
        upgraded?.apply()
        if (forgotten.isNotEmpty()) p.edit().also { edit -> forgotten.forEach { edit.remove(it) } }.apply()
        // Cleared entries only exist so the clearing syncs; old spots age out too.
        out.keys().asSequence().toList().forEach { id ->
            val stored = out.optString(id)
            val v = canonical(stored, now)
            if (v != stored) out.put(id, v)
            val kind = v.substringBefore(',')
            val at = stamp(v)
            when {
                kind == CLEARED && now - at > FORGET_CLEARED_AFTER_MS -> out.remove(id)
                kind != CLEARED && at >= MIN_VALID_STAMP_MS && now - at > FORGET_POSITION_AFTER_MS -> out.remove(id)
            }
        }
        // Nothing to sync yet: leave the key unset rather than writing an empty blob that makes
        // the whole Live TV setup look changed on the first start after the update.
        return if (out.length() == 0 && current.isBlank()) current else out.toString()
    }

    /** Puts [id]'s entry in the synced copy: at once for watched/cleared, within a minute for a position. */
    private fun mirror(context: Context, id: String, now: Boolean) {
        val app = context.applicationContext
        if (!syncStarted) return
        if (!now) {
            synchronized(mirrorLock) { if (!mirrorPending.add(id)) return }
        }
        scope.launch {
            if (!now) kotlinx.coroutines.delay(MIRROR_DELAY_MS)
            synchronized(mirrorLock) { mirrorPending.remove(id) }
            runCatching {
                val stored = prefs(app).getString(id, null) ?: return@launch
                val value = canonical(stored)
                if (value != stored) prefs(app).edit().putString(id, value).apply()
                writeSynced?.invoke { current ->
                    val o = runCatching { org.json.JSONObject(current.ifBlank { "{}" }) }.getOrDefault(org.json.JSONObject())
                    val remoteRaw = o.optString(id)
                    val remote = remoteRaw.takeIf { it.isNotBlank() }?.let { canonical(it) }
                    if (remote != null && remote != remoteRaw) o.put(id, remote)
                    if (stamp(value) > stamp(remote)) o.put(id, value)
                    o.toString()
                }
            }
        }
    }
}
