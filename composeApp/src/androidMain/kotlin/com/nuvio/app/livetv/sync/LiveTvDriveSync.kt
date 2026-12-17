package com.nuvio.app.livetv.sync

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.data.exportForSync
import com.nuvio.app.livetv.data.importFromSync
import com.nuvio.app.livetv.data.syncHasSources
import com.nuvio.app.music.MusicLibrarySync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

/** What the settings screen shows. */
data class DriveSyncState(
    val available: Boolean = false,
    val connected: Boolean = false,
    val email: String? = null,
    val autoSync: Boolean = true,
    val busy: Boolean = false,
    val message: String? = null,
    val lastSyncMs: Long = 0L,
    /** Set while signing in: show this code and address to the user. */
    val signIn: SignInPrompt? = null
)

/** [qrUrl] is what the QR code opens: a link with the code filled in if Google gives one. */
data class SignInPrompt(val userCode: String, val url: String, val qrUrl: String, val expiresAtMs: Long)

/**
 * Syncs the Live TV setup through the user's own Google Drive.
 *
 * The data goes in Drive's hidden app data folder (scope drive.appdata): it lives in the user's
 * Drive, only this app can read it, and nothing is stored anywhere else. Sign-in uses Google's
 * "TVs and limited input devices" flow: the TV shows a code, the user approves on their phone.
 * Sync is "newest wins": changes are backed up shortly after they happen, and a newer copy from
 * another TV is applied when the app starts or when you tap Restore.
 */
class LiveTvDriveSync(
    private val context: Context,
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = context.applicationContext.getSharedPreferences("livetv_drive_sync", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val http = OkHttpClient.Builder()
        // IPv4 first, like Nuvio's own connections: many VPNs (and some routers) leave IPv6
        // half working, and each Google address then hung until it timed out.
        .dns(com.nuvio.app.core.network.IPv4FirstDns())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val clientId = DriveConfig.CLIENT_ID
    private val clientSecret = DriveConfig.CLIENT_SECRET

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<DriveSyncState> = _state.asStateFlow()

    init {
        // A new OAuth client invalidates old tokens: reconnect once instead of failing every sync.
        if (store.getString(KEY_CLIENT_ID, null) != clientId) {
            store.edit()
                .remove(KEY_REFRESH).remove(KEY_EMAIL).remove(KEY_FILE_ID)
                .remove(KEY_LAST_HASH).remove(KEY_MODE)
                .putString(KEY_CLIENT_ID, clientId)
                .apply()
            _state.value = loadState()
        }
    }

    private var started = false
    private var signInJob: Job? = null
    private var accessToken: String? = null
    private var accessTokenExpiresAt = 0L
    /** True while a restored setup is being written, so it isn't backed up straight back. */
    @Volatile private var applying = false
    /** When a restore or sync last wrote this TV's setup (its own changes come after that). */
    @Volatile private var appliedAtMs = 0L

    /** The copy in Google Drive: when it was saved, on which TV, and whether that was this one. */
    data class BackupInfo(val savedAtMs: Long, val device: String, val fromThisTv: Boolean)

    /** About the saved copy, for the restore prompt (null: none, or Drive couldn't be reached). */
    suspend fun backupInfo(): BackupInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val token = token() ?: return@runCatching null
            val fileId = fileId(token) ?: return@runCatching null
            val json = JSONObject(execute(
                Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            ))
            BackupInfo(json.optLong("savedAt"), json.optString("device").ifBlank { "your other device" }, json.optString("deviceId") == deviceId)
        }.getOrNull()
    }

    /** When this TV's setup was last changed on this TV (0: not since this version). */
    fun localChangedAt(): Long = store.getLong(KEY_LOCAL_CHANGED_AT, 0L)

    private val deviceId: String
        get() = store.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            store.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    private fun loadState() = DriveSyncState(
        available = clientId.isNotBlank() && clientSecret.isNotBlank(),
        connected = store.getString(KEY_REFRESH, null) != null,
        email = store.getString(KEY_EMAIL, null),
        autoSync = store.getBoolean(KEY_AUTO, true),
        lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L)
    )

    /** Starts automatic sync: check Drive for a newer setup, then back up local changes. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            if (_state.value.connected && _state.value.autoSync) pull(force = false)
        }
        // When this TV's own setup last changed (not by a restore or sync): the restore prompt
        // warns when the saved copy is older than that.
        scope.launch {
            prefs.changes.drop(1).collect {
                val now = System.currentTimeMillis()
                if (!applying && now - appliedAtMs > 20_000) store.edit().putLong(KEY_LOCAL_CHANGED_AT, now).apply()
            }
        }
        scope.launch {
            prefs.changes.drop(1).debounce(8_000).collect {
                val s = _state.value
                if (s.connected && s.autoSync && !applying) push(force = false)
            }
        }
    }

    // ------------------------------------------------------------------ sign-in

    fun beginSignIn() {
        if (!_state.value.available) return
        signInJob?.cancel()
        signInJob = scope.launch {
            _state.value = _state.value.copy(busy = true, message = null, signIn = null)
            // Ask for the private app folder (plus the email, to show which account is connected).
            // If Google won't allow that set for this project, fall back step by step, ending with
            // a normal Drive file the app creates ("Nuvio Live TV backup").
            var codes = JSONObject()
            var mode = MODE_APPDATA
            for ((scopes, m) in SCOPE_ATTEMPTS) {
                codes = runCatching {
                    postForm("https://oauth2.googleapis.com/device/code", mapOf("client_id" to clientId, "scope" to scopes))
                }.getOrElse {
                    _state.value = _state.value.copy(busy = false, message = getString(Res.string.live_tv_drive_couldnt_reach_google))
                    return@launch
                }
                mode = m
                if (codes.optString("error") != "invalid_scope") break
                Log.w(TAG, "Scopes refused ($scopes): ${codes.optString("error_description")}")
            }
            val deviceCode = codes.optString("device_code")
            val userCode = codes.optString("user_code")
            if (deviceCode.isBlank() || userCode.isBlank()) {
                _state.value = _state.value.copy(busy = false, message = googleError(codes))
                return@launch
            }
            val url = codes.optString("verification_url").ifBlank { "https://www.google.com/device" }
            // Google's page fills the code in when it's in the link (?user_code=), so there is nothing to type.
            val qrUrl = codes.optString("verification_uri_complete").ifBlank {
                url + (if ('?' in url) "&" else "?") + "user_code=" + java.net.URLEncoder.encode(userCode, "UTF-8")
            }
            val expiresAt = System.currentTimeMillis() + codes.optLong("expires_in", 1800) * 1000
            var interval = codes.optLong("interval", 5).coerceAtLeast(5)
            _state.value = _state.value.copy(busy = false, signIn = SignInPrompt(userCode, url, qrUrl, expiresAt))

            while (System.currentTimeMillis() < expiresAt) {
                delay(interval * 1000)
                val token = runCatching {
                    postForm(
                        "https://oauth2.googleapis.com/token",
                        mapOf(
                            "client_id" to clientId,
                            "client_secret" to clientSecret,
                            "device_code" to deviceCode,
                            "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
                        )
                    )
                }.getOrNull() ?: continue
                when (token.optString("error")) {
                    "" -> {
                        store.edit().putString(KEY_MODE, mode).apply()
                        onSignedIn(token)
                        return@launch
                    }
                    "authorization_pending" -> Unit
                    "slow_down" -> interval += 5
                    "access_denied" -> {
                        _state.value = _state.value.copy(signIn = null, message = getString(Res.string.live_tv_drive_sign_in_declined))
                        return@launch
                    }
                    else -> {
                        _state.value = _state.value.copy(signIn = null, message = googleError(token))
                        return@launch
                    }
                }
            }
            _state.value = _state.value.copy(signIn = null, message = getString(Res.string.live_tv_drive_code_expired))
        }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        _state.value = _state.value.copy(signIn = null, busy = false)
    }

    private suspend fun onSignedIn(token: JSONObject) {
        val refresh = token.optString("refresh_token")
        if (refresh.isBlank()) {
            _state.value = _state.value.copy(signIn = null, message = getString(Res.string.live_tv_drive_no_sign_in))
            return
        }
        accessToken = token.optString("access_token")
        accessTokenExpiresAt = System.currentTimeMillis() + token.optLong("expires_in", 3600) * 1000
        val email = emailFromIdToken(token.optString("id_token"))
        store.edit().putString(KEY_REFRESH, refresh).putString(KEY_EMAIL, email).apply()
        _state.value = _state.value.copy(connected = true, email = email, signIn = null, message = null)
        // First connection: use the Drive copy if there is one, otherwise back this TV up.
        if (!pull(force = true, onlyIfExists = true)) push(force = true)
    }

    fun disconnect() {
        val refresh = store.getString(KEY_REFRESH, null)
        store.edit().remove(KEY_REFRESH).remove(KEY_EMAIL).remove(KEY_FILE_ID).remove(KEY_LAST_HASH).remove(KEY_MODE).apply()
        runCatching { baseFile().delete() }
        accessToken = null
        _state.value = _state.value.copy(connected = false, email = null, message = kotlinx.coroutines.runBlocking { getString(Res.string.live_tv_drive_disconnected) })
        if (refresh != null) scope.launch {
            runCatching { postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to refresh)) }
        }
    }

    fun setAutoSync(enabled: Boolean) {
        store.edit().putBoolean(KEY_AUTO, enabled).apply()
        _state.value = _state.value.copy(autoSync = enabled)
    }

    fun backUpNow() { scope.launch { push(force = true) } }
    @Volatile private var emptyRefused = false
    fun restoreNow() { scope.launch { pull(force = true) } }

    // ------------------------------------------------------------------ backup / restore

    /** Uploads this TV's setup. Skips the upload when nothing changed since the last one. */
    private suspend fun push(force: Boolean) = mutex.withLock {
        val token = token() ?: return@withLock
        emptyRefused = false
        _state.value = _state.value.copy(busy = true, message = if (force) "Backing up…" else null)
        val result = runCatching {
            var data = prefs.exportForSync()
            val removedHere = prefs.removedSourceIds()
            val hash0 = sha(data.toString())
            if (!force && hash0 == store.getString(KEY_LAST_HASH, null)) return@runCatching false
            // Another TV saved since we last synced: combine its changes with ours first, so
            // neither TV overwrites the other (that made favorites and names flip back and forth).
            // Decided by what's in the copy, not by the TVs' clocks: a TV whose clock ran ahead
            // took the other TVs' newer copy for an older one, skipped it, and then saved over it
            // without the playlists they had added (which then vanished from every TV).
            remoteCopy(token)?.let { remote ->
                val remoteData = remote.optJSONObject("data")
                val base = readBase()
                if (remoteData != null && remoteData.toString() != base?.toString()) {
                    val merged = merge(base, local = data, remote = remoteData, localWinsWithoutBase = true, removedHere = removedHere)
                    if (merged.toString() != data.toString()) applyLocally(merged)
                    data = merged
                }
            }
            // No playlists and no guides here (signed out, a fresh install, everything removed):
            // never write that over the backup. Automatic sync just skips it; Back up now says why.
            if (!prefs.syncHasSources(data)) {
                if (force) emptyRefused = true
                return@runCatching false
            }
            val hash = sha(data.toString())
            val now = System.currentTimeMillis()
            val body = JSONObject()
                .put("format", 1)
                .put("savedAt", now)
                .put("deviceId", deviceId)
                .put("device", Build.MODEL ?: "phone")
                .put("data", data)
                .toString()
            val fileId = fileId(token)
            if (fileId == null) {
                val meta = JSONObject().put("name", FILE_NAME)
                if (isAppDataMode) meta.put("parents", org.json.JSONArray().put("appDataFolder"))
                val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType())
                    .addPart(meta.toString().toRequestBody(JSON))
                    .addPart(body.toRequestBody(JSON))
                    .build()
                val created = execute(
                    Request.Builder()
                        .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
                        .header("Authorization", "Bearer $token")
                        .post(multipart)
                        .build()
                )
                store.edit().putString(KEY_FILE_ID, JSONObject(created).optString("id")).apply()
            } else {
                execute(
                    Request.Builder()
                        .url("https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media")
                        .header("Authorization", "Bearer $token")
                        .patch(body.toRequestBody(JSON))
                        .build()
                )
            }
            store.edit().putString(KEY_LAST_HASH, hash).putLong(KEY_LAST_SYNC, now).putLong(KEY_APPLIED_AT, now).apply()
            writeBase(data)
            // Those removals are in the saved copy now.
            prefs.forgetRemovedSources(removedHere)
            true
        }
        _state.value = _state.value.copy(
            busy = false,
            lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L),
            message = when {
                result.isFailure -> getString(Res.string.live_tv_drive_backup_failed, result.exceptionOrNull()?.message ?: "network error")
                emptyRefused -> getString(Res.string.live_tv_drive_nothing_to_back_up)
                force -> getString(Res.string.live_tv_drive_backed_up)
                else -> _state.value.message
            }
        )
    }

    /**
     * Applies the Drive copy if it's newer than what this TV has (or always, when [force]).
     * Returns true if a copy was found and applied.
     */
    private suspend fun pull(force: Boolean, onlyIfExists: Boolean = false): Boolean = mutex.withLock {
        val token = token() ?: return@withLock false
        _state.value = _state.value.copy(busy = true, message = if (force && !onlyIfExists) getString(Res.string.live_tv_drive_restoring) else null)
        val result = runCatching {
            val fileId = fileId(token) ?: return@runCatching null
            val text = execute(
                Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            )
            val json = JSONObject(text)
            val savedAt = json.optLong("savedAt")
            val fromThisTv = json.optString("deviceId") == deviceId
            val remoteData = json.optJSONObject("data") ?: return@runCatching false
            // Nothing new: saved by this TV, or the same as what this TV last synced. (Not judged
            // by the time it was saved: TVs' clocks differ, and a newer copy was skipped.)
            val base = readBase()
            if (!force && (fromThisTv || remoteData.toString() == base?.toString())) return@runCatching false
            // A saved copy with no playlists or guides (made by an older version after signing
            // out): never let it empty this TV. Treated as no backup at all.
            if (!prefs.syncHasSources(remoteData)) return@runCatching null
            // "Restore" replaces this TV's setup; automatic sync keeps changes made on this TV
            // since the last sync and takes everything else from the other TV.
            val data = if (force) remoteData
            else merge(base, local = prefs.exportForSync(), remote = remoteData, localWinsWithoutBase = false, removedHere = prefs.removedSourceIds())
            applyLocally(data)
            store.edit()
                .putLong(KEY_APPLIED_AT, savedAt)
                .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                .putString(KEY_LAST_HASH, sha(remoteData.toString()))
                .apply()
            writeBase(remoteData)
            // Our own changes were kept on top: send the combined setup back up.
            if (data.toString() != remoteData.toString()) scope.launch { delay(2_000); push(force = false) }
            true
        }
        val applied = result.getOrNull() == true
        _state.value = _state.value.copy(
            busy = false,
            lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L),
            message = when {
                result.isFailure -> getString(Res.string.live_tv_drive_restore_failed, result.exceptionOrNull()?.message ?: "network error")
                result.getOrNull() == null && force && !onlyIfExists -> getString(Res.string.live_tv_drive_no_backup)
                applied && force -> getString(Res.string.live_tv_drive_restored)
                applied -> getString(Res.string.live_tv_drive_updated)
                else -> _state.value.message
            }
        )
        applied
    }

    // ------------------------------------------------------------------ merging

    internal suspend fun applyLocally(data: JSONObject) {
        applying = true
        appliedAtMs = System.currentTimeMillis()
        try {
            val before = prefs.exportForSync()
            val changed = prefs.importFromSync(data)
            val after = prefs.exportForSync()
            // What really changed here. Nothing: no reload at all (it used to reload Live TV,
            // reading the guide again, on every sync, often twice at start-up).
            val keys = (before.keys().asSequence() + after.keys().asSequence()).toSet()
                .filter { k ->
                    k !in MusicLibrarySync.KEYS &&
                        before.opt(k)?.toString() != after.opt(k)?.toString()
                }
            if (keys.isEmpty() && changed.isEmpty()) {
                com.nuvio.app.livetv.model.LiveTvLoadReport.add("Sync: other TV's setup is the same as this one; nothing to reload")
                return
            }
            com.nuvio.app.livetv.model.LiveTvLoadReport.add("Sync: applied changes from your other TV (${keys.take(6).joinToString()}${if (keys.size > 6) "…" else ""})")
            // Download any playlists or guides this TV doesn't have yet, playlists whose address
            // or login changed on the other TV, and rebuild the guide.
            repository.reloadAfterSync(changed)
            delay(500)
        } finally {
            applying = false
            appliedAtMs = System.currentTimeMillis()
        }
    }

    /** The Drive copy, or null if there isn't one or it can't be read. */
    private suspend fun remoteCopy(token: String): JSONObject? = runCatching {
        val fileId = fileId(token) ?: return null
        JSONObject(
            execute(
                Request.Builder()
                    .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            )
        )
    }.getOrNull()

    /**
     * Combines two setups setting by setting: whatever this TV changed since the last sync
     * ([base]) is kept, everything else comes from the other TV. Without a base, [localWinsWithoutBase]
     * decides. Afterwards the add-on list on/off rule is applied (see [applyTvAddonMap]);
     * duplicate add-on lists taken out are noted in [report].
     */
    internal fun merge(
        base: JSONObject?,
        local: JSONObject,
        remote: JSONObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: com.nuvio.app.livetv.data.AddonMergeReport? = null
    ): JSONObject {
        val localManifest = com.nuvio.app.livetv.data.AndroidSyncManifest.parse(local)
        val remoteManifest = com.nuvio.app.livetv.data.AndroidSyncManifest.parse(remote)
        val manifestFields = localManifest?.playlistFields.orEmpty() + remoteManifest?.playlistFields.orEmpty()
        fun baseNameOf(key: String) = key.replace(PROFILE_SUFFIX_RE, "")
        if (base == null) {
            // Nothing synced on this TV yet (or since an older version): one side's settings win,
            // but playlists and guides from both are kept. Taking one TV's whole list lost the
            // playlists only the other TVs had.
            val (first, second) = if (localWinsWithoutBase) local to remote else remote to local
            val out = JSONObject(first.toString())
            for (k in SOURCE_LISTS) {
                val a = first.optJSONObject(k)
                val b = second.optJSONObject(k)
                if (b == null) continue
                if (a == null) { out.put(k, JSONObject(b.toString())); continue }
                runCatching {
                    unionSources(
                        a.optString("v"), b.optString("v"), removedHere,
                        (if (localWinsWithoutBase) localManifest else remoteManifest)?.playlistFields ?: emptySet()
                    )
                }.getOrNull()
                    ?.let { out.put(k, JSONObject(a.toString()).put("v", it)) }
            }
            // Personal choices made on either device are kept; taking one side's whole list
            // lost the other device's favourites and hidden channels.
            for (k in PERSONAL_UNION_KEYS) {
                val a = first.optJSONObject(k) ?: continue
                val b = second.optJSONObject(k) ?: continue
                runCatching { unionEntry(a, b) }.getOrNull()?.let { out.put(k, it) }
            }
            first.optJSONObject(CUSTOM_GROUPS_KEY)?.let { a ->
                second.optJSONObject(CUSTOM_GROUPS_KEY)?.let { b ->
                    runCatching { unionCustomGroups(a, b) }.getOrNull()?.let { out.put(CUSTOM_GROUPS_KEY, it) }
                }
            }
            applyTvAddonMap(out, local, remote, report)
            out.remove(com.nuvio.app.livetv.data.SyncManifest.KEY)
            // This copy is the winning side's settings plus both sides' source lists: a key only
            // the losing side had is not a deletion. Claim only the keys it actually carries, or
            // a device that pushes before its first pull would have every other device delete them.
            if (localManifest != null || remoteManifest != null) {
                val present = out.keys().asSequence().map(::baseNameOf).toSet()
                com.nuvio.app.livetv.data.AndroidSyncManifest.entry(present, manifestFields)?.let {
                    out.put(com.nuvio.app.livetv.data.SyncManifest.KEY, it)
                }
            }
            return out
        }
        val out = JSONObject(remote.toString())
        val keys = HashSet<String>().apply {
            local.keys().forEach { add(it) }
            base.keys().forEach { add(it) }
        }
        keys.remove(com.nuvio.app.livetv.data.SyncManifest.KEY)
        keys.forEach { k ->
            val l = local.opt(k)?.toString()
            val b = base.opt(k)?.toString()
            // A value only this device has, on a build that cannot claim the key (an older app,
            // a phone) is not a deletion: without this the merged copy dropped it and the
            // manifest then made every device delete it.
            val remoteClaimsKey = remoteManifest?.keys?.contains(baseNameOf(k)) == true
            val keyBlind = local.has(k) && !remote.has(k) && !remoteClaimsKey
            if (keyBlind) {
                out.put(k, local.get(k))
                return@forEach
            }
            // Unchanged here since the last sync, but the other device's encoder can't write the
            // series fields: its copy looks like they were cleared. Merge anyway so they survive.
            val needsSeriesGuard = l == b && baseNameOf(k) in SOURCE_LISTS && local.has(k) && remote.has(k) &&
                com.nuvio.app.livetv.data.SyncManifest.SERIES_FIELDS.any { it !in (remoteManifest?.playlistFields ?: emptySet()) }
            if (l != b || needsSeriesGuard) {
                // Playlists and guides are lists: combine them source by source, setting by
                // setting. Taking this TV's whole list whenever anything in it had changed (a
                // playlist switched off, the server's time zone learned) threw away the other
                // TV's edits, like a provider's new server address, and then sent the old one back.
                // A list missing on one side counts as empty (never "remove everything").
                val listMerged = if (k in SOURCE_LISTS && (local.has(k) || remote.has(k))) {
                    runCatching {
                        mergeSources(
                            base.optJSONObject(k)?.optString("v"),
                            local.optJSONObject(k)?.optString("v") ?: "[]",
                            remote.optJSONObject(k)?.optString("v") ?: "[]",
                            removedHere,
                            remoteManifest?.playlistFields ?: emptySet()
                        )
                    }.getOrNull()
                } else null
                // TV's rule: favourites, hidden channels and groups, channel copies and your own groups are merged
                // item by item against the last synced copy, so a removal on one device goes everywhere.
                val personalMerged = mergeItemsLikeTv(k, base.optJSONObject(k), local.optJSONObject(k), remote.optJSONObject(k)) ?: when {
                    k in PERSONAL_UNION_KEYS -> local.optJSONObject(k)?.let { l ->
                        remote.optJSONObject(k)?.let { r -> runCatching { unionEntry(l, r) }.getOrNull() }
                    }
                    k == CUSTOM_GROUPS_KEY -> local.optJSONObject(k)?.let { l ->
                        remote.optJSONObject(k)?.let { r -> runCatching { unionCustomGroups(l, r) }.getOrNull() }
                    }
                    else -> null
                }
                val shell = (local.optJSONObject(k) ?: remote.optJSONObject(k))
                when {
                    personalMerged != null -> out.put(k, personalMerged)
                    listMerged != null && shell != null -> out.put(k, JSONObject(shell.toString()).put("v", listMerged))
                    local.has(k) -> out.put(k, local.get(k))
                    else -> out.remove(k)
                }
            }
        }
        out.remove(com.nuvio.app.livetv.data.SyncManifest.KEY)
        applyTvAddonMap(out, local, remote, report)
        // The merged copy may claim a key only when it carries it (harmless), when this device
        // deleted it since the last sync, or when the sender's own build claimed it and its copy
        // lacks it (a real deletion). Anything else would turn "never had it here" into "delete
        // it everywhere".
        if (localManifest != null || remoteManifest != null) {
            val claims = HashSet<String>()
            out.keys().forEach { claims += baseNameOf(it) }
            val localNames = local.keys().asSequence().map(::baseNameOf).toSet()
            base.keys().forEach { if (baseNameOf(it) !in localNames) claims += baseNameOf(it) }
            val remoteNames = remote.keys().asSequence().map(::baseNameOf).toSet()
            remoteManifest?.keys.orEmpty().forEach { if (it !in remoteNames) claims += it }
            com.nuvio.app.livetv.data.AndroidSyncManifest.entry(claims, manifestFields)?.let {
                out.put(com.nuvio.app.livetv.data.SyncManifest.KEY, it)
            }
        }
        return out
    }

    /**
     * Add-on lists' on/off: the most recent change wins, whichever device made it. Duplicate add-on
     * lists are taken out (see AddonListDuplicates), each add-on list still in the playlists in [out]
     * takes the newest entry of the on/off maps ("addon_enabled_by_tv", from [local], [remote] and
     * [out]) unless its own "enabledAt" is strictly newer (see TvAddonEnabled.mapWins), and the map is written back from the result.
     * Like every device, this phone writes the map after its merge whenever there are add-on lists
     * (or a map came in). Lists already gone from [out] (removed on a device) are never added back.
     */
    private fun applyTvAddonMap(
        out: JSONObject,
        local: JSONObject,
        remote: JSONObject,
        report: com.nuvio.app.livetv.data.AddonMergeReport?
    ) {
        val rules = com.nuvio.app.livetv.data.TvAddonEnabled
        val mapKey = com.nuvio.app.livetv.data.TvAddonEnabled.KEY
        val hadMap = remote.has(mapKey) || local.has(mapKey) || out.has(mapKey)
        val k = "playlists"
        val entry = out.optJSONObject(k) ?: return
        val raw = entry.optString("v")
        val localRaw = local.optJSONObject(k)?.optString("v")
        // This phone's own lists, the other device's own lists (its saved copy can hold a newer change than its
        // map), and every map seen in this merge: the newest entry per list.
        val remoteRaw = remote.optJSONObject(k)?.optString("v")
        fun readMap(o: JSONObject): Map<String, com.nuvio.app.livetv.data.TvAddonEnabled.Mark> =
            if (!o.has(mapKey)) emptyMap()
            else rules.read(runCatching { Json.parseToJsonElement(o.toString()) as? JsonObject }.getOrNull())
        val marks = rules.newest(
            rules.fromPlaylists(localRaw),
            rules.fromPlaylists(remoteRaw),
            readMap(local),
            readMap(remote),
            readMap(out)
        )
        val fixed = runCatching {
            val collapsed = com.nuvio.app.livetv.data.AddonListDuplicates.collapseMerged(raw, localRaw, marks, report)
            rules.reconcile(collapsed, marks)
        }.getOrNull() ?: return
        if (fixed.first != raw) out.put(k, JSONObject(entry.toString()).put("v", fixed.first))
        val hasAddonLists = rules.fromPlaylists(fixed.first).isNotEmpty()
        if (hadMap || hasAddonLists) out.put(mapKey, JSONObject(rules.entry(fixed.second).toString()))
    }

    /**
     * Combines personal choices made on either device. Sets are exported as arrays
     * (`t = "s"`) and favourites as a JSON array string (`t = "str"`).
     */
    /** The item keys TV merges three ways (the same names TV uses in its sync file). */
    private val TV_ITEM_KEYS = setOf("hidden_channels", "hidden_groups", "vod_hidden_categories", "favorites", "custom_groups", "channel_copies")
    private val TV_SET_ITEM_KEYS = setOf("hidden_channels", "hidden_groups", "vod_hidden_categories")
    private val PROFILE_SUFFIX_RE = Regex("""_p\d+$""")

    /**
     * Three-way merge of one of TV's item lists, as TV's LiveTvDriveSync.mergeItems does: items added or removed on
     * this device since the last sync are added or removed, everything else comes from the other device. Null (the
     * other rules apply) for any other key, or when the other device has no value for it.
     */
    private fun mergeItemsLikeTv(k: String, b: JSONObject?, l: JSONObject?, r: JSONObject?): JSONObject? {
        val name = k.replace(PROFILE_SUFFIX_RE, "")
        if (name !in TV_ITEM_KEYS || r == null) return null
        val shell = JSONObject((l ?: r).toString())
        return when (name) {
            in TV_SET_ITEM_KEYS -> {
                fun set(e: JSONObject?) = readStringValues(e?.opt("v"))
                shell.put("t", "s").put("v", JSONArray(mergeItemList(set(b), set(l), set(r))))
            }
            "favorites" -> {
                fun list(e: JSONObject?) = readStringValues(e?.opt("v"))
                shell.put("v", JSONArray(mergeItemList(list(b), list(l), list(r))).toString())
            }
            "channel_copies" -> {
                fun map(e: JSONObject?): Map<String, List<String>> {
                    val raw = e?.optString("v"); if (raw.isNullOrBlank()) return emptyMap()
                    val o = JSONObject(raw)
                    return o.keys().asSequence().associateWith { g -> readStringValues(o.opt(g)) }
                }
                val bm = map(b); val lm = map(l); val rm = map(r)
                val out = JSONObject()
                mergeItemList(bm.keys.toList(), lm.keys.toList(), rm.keys.toList()).forEach { g ->
                    val v = mergeItemList(bm[g].orEmpty(), lm[g].orEmpty(), rm[g].orEmpty())
                    if (v.isNotEmpty()) out.put(g, JSONArray(v))
                }
                shell.put("v", out.toString())
            }
            "custom_groups" -> {
                fun groups(e: JSONObject?): LinkedHashMap<String, JSONObject> {
                    val out = LinkedHashMap<String, JSONObject>()
                    val raw = e?.optString("v"); if (raw.isNullOrBlank()) return out
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id")
                        if (id.isNotBlank()) out[id] = o
                    }
                    return out
                }
                fun keys(o: JSONObject?) = readStringValues(o?.opt("keys"))
                val bg = groups(b); val lg = groups(l); val rg = groups(r)
                val out = JSONArray()
                mergeItemList(bg.keys.toList(), lg.keys.toList(), rg.keys.toList()).forEach { id ->
                    val lo = lg[id]; val bo = bg[id]; val ro = rg[id]
                    val g = JSONObject((ro ?: lo)!!.toString())
                    if (lo != null && bo != null && ro != null) {
                        if (lo.optString("name") != bo.optString("name")) g.put("name", lo.optString("name"))
                        g.put("keys", JSONArray(mergeItemList(keys(bo), keys(lo), keys(ro))))
                    }
                    out.put(g)
                }
                shell.put("v", out.toString())
            }
            else -> null
        }
    }

    /** TV's list merge: the other device's list without what this device removed since the last sync, plus what it added. */
    private fun mergeItemList(base: List<String>, local: List<String>, remote: List<String>): List<String> {
        val baseSet = base.toHashSet(); val localSet = local.toHashSet()
        val removedHere = base.filterTo(HashSet()) { it !in localSet }
        val kept = LinkedHashSet<String>()
        remote.forEach { if (it !in removedHere) kept += it }
        local.forEach { if (it !in baseSet) kept += it }
        val movedHere = base.filter { it in localSet } != local.filter { it in baseSet }
        if (!movedHere) return kept.toList()
        val out = LinkedHashSet<String>()
        local.forEach { if (it in kept) out += it }
        out += kept
        return out.toList()
    }

    private fun unionEntry(first: JSONObject, second: JSONObject): JSONObject {
        val out = JSONObject(first.toString())
        val type = out.optString("t").ifBlank { second.optString("t") }
        val values = LinkedHashSet<String>()
        values.addAll(readStringValues(first.opt("v")))
        values.addAll(readStringValues(second.opt("v")))
        if (type == "s") out.put("v", JSONArray(values.toList()))
        else out.put("v", JSONArray(values.toList()).toString())
        return out
    }

    private fun readStringValues(value: Any?): List<String> = when (value) {
        is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
        is String -> runCatching {
            val arr = JSONArray(value)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList())
        else -> emptyList()
    }

    /** Custom groups from both devices: same id keeps one group, with both channel lists combined. */
    private fun unionCustomGroups(first: JSONObject, second: JSONObject): JSONObject {
        val out = JSONObject(first.toString())
        val merged = LinkedHashMap<String, JSONObject>()
        fun add(entry: JSONObject?) {
            val raw = entry?.optString("v") ?: return
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val group = arr.optJSONObject(i) ?: continue
                    val id = group.optString("id").ifBlank { "group-$i" }
                    val existing = merged[id]
                    if (existing == null) {
                        merged[id] = JSONObject(group.toString())
                    } else {
                        val keys = LinkedHashSet<String>()
                        existing.optJSONArray("keys")?.let { a -> for (j in 0 until a.length()) keys += a.getString(j) }
                        group.optJSONArray("keys")?.let { a -> for (j in 0 until a.length()) keys += a.getString(j) }
                        existing.put("keys", JSONArray(keys.toList()))
                        if (existing.optString("name").isBlank()) existing.put("name", group.optString("name"))
                    }
                }
            }
        }
        add(first)
        add(second)
        out.put("v", JSONArray(merged.values.toList()).toString())
        return out
    }

    /**
     * Three-way merge of two source lists (JSON arrays of objects with an "id"): sources added
     * or removed on either TV are added or removed, and within a source each setting changed on
     * this TV since the last sync is kept, everything else comes from the other TV.
     */
    private fun mergeSources(
        baseRaw: String?,
        localRaw: String,
        remoteRaw: String,
        removedHere: Set<String>,
        remotePlaylistFields: Set<String> = emptySet()
    ): String {
        fun read(raw: String?) = readSources(raw)
        val base = read(baseRaw)
        val local = read(localRaw)
        val remote = read(remoteRaw)
        val result = org.json.JSONArray()
        // The other TV's order, with its additions and edits.
        for ((id, r) in remote) {
            val l = local[id]
            val b = base[id]
            when {
                // Removed on this TV (by you) since the last sync: stays removed.
                l == null && id in removedHere -> continue
                // Missing here but never removed here (this TV didn't get it yet, or lost it):
                // kept. Only a removal someone actually made takes a source off the other TVs.
                l == null -> result.put(r)
                b == null -> { // On both TVs but new to the last sync: the other TV's.
                    val m = JSONObject(r.toString())
                    for (f in com.nuvio.app.livetv.data.SyncManifest.SERIES_FIELDS) {
                        if (!m.has(f) && f !in remotePlaylistFields && l.has(f)) m.put(f, l.get(f))
                    }
                    result.put(m)
                }
                else -> {
                    val merged = JSONObject(r.toString())
                    l.keys().forEach { f ->
                        if (l.opt(f)?.toString() != b.opt(f)?.toString()) merged.put(f, l.get(f))
                    }
                    result.put(merged)
                }
            }
        }
        // Added on this TV since the last sync.
        for ((id, l) in local) {
            if (id !in remote && id !in base) result.put(l)
        }
        return result.toString()
    }

    private fun readSources(raw: String?): LinkedHashMap<String, JSONObject> {
        val out = LinkedHashMap<String, JSONObject>()
        if (raw.isNullOrBlank()) return out
        val arr = org.json.JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isNotBlank()) out[id] = o
        }
        return out
    }

    /**
     * Two source lists combined with nothing synced to compare against: every source in [firstRaw]
     * (its versions win), then those only in [secondRaw], except ones removed on this TV.
     */
    private fun unionSources(
        firstRaw: String, secondRaw: String, removedHere: Set<String>,
        winnerPlaylistFields: Set<String> = emptySet()
    ): String {
        val first = readSources(firstRaw)
        val second = readSources(secondRaw)
        val result = org.json.JSONArray()
        first.values.forEach { result.put(it) }
        for ((id, o) in second) {
            if (id !in first && id !in removedHere) result.put(o)
        }
        // Series fields the winning side can't write aren't lost: take them from the other row.
        for (i in 0 until result.length()) {
            val row = result.optJSONObject(i) ?: continue
            val id = row.optString("id")
            val loser = if (first.containsKey(id)) second[id] else first[id]
            for (f in com.nuvio.app.livetv.data.SyncManifest.SERIES_FIELDS) {
                if (!row.has(f) && f !in winnerPlaylistFields) loser?.opt(f)?.let { row.put(f, it) }
            }
        }
        return result.toString()
    }

    private fun baseFile() = java.io.File(context.filesDir, "livetv_drive_base.json")

    private fun readBase(): JSONObject? = runCatching { JSONObject(baseFile().readText()) }.getOrNull()

    private fun writeBase(data: JSONObject) {
        runCatching { baseFile().writeText(data.toString()) }
    }

    // ------------------------------------------------------------------ Google plumbing

    /** A valid access token, refreshed when needed. Null (and disconnected) if sign-in was revoked. */
    private suspend fun token(): String? {
        val refresh = store.getString(KEY_REFRESH, null) ?: return null
        accessToken?.let { if (System.currentTimeMillis() < accessTokenExpiresAt - 60_000) return it }
        val res = runCatching {
            postForm(
                "https://oauth2.googleapis.com/token",
                mapOf(
                    "client_id" to clientId,
                    "client_secret" to clientSecret,
                    "refresh_token" to refresh,
                    "grant_type" to "refresh_token"
                )
            )
        }.getOrElse { e ->
            // The reason too (timeout, blocked, no route…), so a VPN or network problem shows.
            val why = when (e) {
                is java.net.SocketTimeoutException -> getString(Res.string.live_tv_drive_why_timeout)
                is java.net.UnknownHostException -> getString(Res.string.live_tv_drive_why_host)
                is javax.net.ssl.SSLException -> getString(Res.string.live_tv_drive_why_ssl)
                is java.net.ConnectException -> getString(Res.string.live_tv_drive_why_connect)
                else -> e.javaClass.simpleName
            }
            _state.value = _state.value.copy(message = getString(Res.string.live_tv_drive_couldnt_reach_drive, why))
            return null
        }
        if (res.optString("error") == "invalid_grant") {
            store.edit().remove(KEY_REFRESH).apply()
            _state.value = _state.value.copy(connected = false, message = getString(Res.string.live_tv_drive_access_removed))
            return null
        }
        val access = res.optString("access_token").ifBlank { return null }
        accessToken = access
        accessTokenExpiresAt = System.currentTimeMillis() + res.optLong("expires_in", 3600) * 1000
        return access
    }

    /** The backup file's id in the app data folder, or null if there isn't one yet. */
    private suspend fun fileId(token: String): String? {
        store.getString(KEY_FILE_ID, null)?.let { return it }
        val text = execute(
            Request.Builder()
                .url(
                    "https://www.googleapis.com/drive/v3/files?spaces=${if (isAppDataMode) "appDataFolder" else "drive"}" +
                        "&q=" + java.net.URLEncoder.encode("name='$FILE_NAME' and trashed=false", "UTF-8").replace("+", "%20") +
                        "&fields=files(id)"
                )
                .header("Authorization", "Bearer $token")
                .get()
                .build()
        )
        val files = JSONObject(text).optJSONArray("files")
        val id = files?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() } ?: return null
        store.edit().putString(KEY_FILE_ID, id).apply()
        return id
    }

    private suspend fun postForm(url: String, fields: Map<String, String>): JSONObject = withContext(Dispatchers.IO) {
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        http.newCall(Request.Builder().url(url).post(form).build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", "http_${r.code}") }
        }
    }

    private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 404) store.edit().remove(KEY_FILE_ID).apply()
            if (!r.isSuccessful) error("HTTP ${r.code}")
            text
        }
    }

    private val isAppDataMode: Boolean
        get() = store.getString(KEY_MODE, MODE_APPDATA) == MODE_APPDATA

    /** Plain-English reason, plus Google's own wording so problems can be tracked down. */
    private fun googleError(json: JSONObject): String {
        val e = json.optString("error").ifBlank { json.optString("error_code") }
        val detail = json.optString("error_description").takeIf { it.isNotBlank() }?.let { " Google says: $it" }.orEmpty()
        return when (e) {
            "invalid_client" -> "Google doesn't recognize this build's sign-in client. Check that the client ID and secret are right, and that its type is \"TVs and Limited Input devices\".$detail"
            "unauthorized_client" -> "This sign-in client isn't allowed to use TV sign-in. Create one of type \"TVs and Limited Input devices\".$detail"
            "invalid_scope" -> "Google refused the Drive permission for this app.$detail"
            "org_internal" -> "This app is limited to one organization. Set the audience to External in Google Cloud.$detail"
            "rate_limit_exceeded" -> "Too many attempts. Wait a minute and try again."
            else -> "Google sign-in failed ($e).$detail"
        }
    }

    private fun emailFromIdToken(idToken: String): String? = runCatching {
        val payload = idToken.split('.')[1]
        val json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        JSONObject(json).optString("email").ifBlank { null }
    }.onFailure { Log.w(TAG, "No email in sign-in") }.getOrNull()

    private fun sha(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "LiveTvDriveSync"
        /** Settings that are lists of sources, merged source by source. */
        val SOURCE_LISTS = setOf("playlists", "epg_sources", "music_liked", "music_playlists")
        /** Personal choices that combine between devices instead of one side overwriting the other. */
        val PERSONAL_UNION_KEYS = setOf("favorites", "hidden_channels", "hidden_groups", "hidden_playlists")
        const val CUSTOM_GROUPS_KEY = "custom_groups"
        const val MODE_APPDATA = "appdata"
        const val MODE_FILE = "file"
        /** Tried in order until Google accepts one. */
        val SCOPE_ATTEMPTS = listOf(
            "openid email https://www.googleapis.com/auth/drive.appdata" to MODE_APPDATA,
            "https://www.googleapis.com/auth/drive.appdata" to MODE_APPDATA,
            "https://www.googleapis.com/auth/drive.file" to MODE_FILE
        )
        const val FILE_NAME = "Nuvio Live TV backup.json"
        val JSON = "application/json; charset=UTF-8".toMediaType()
        const val KEY_REFRESH = "refresh_token"
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_EMAIL = "email"
        const val KEY_AUTO = "auto_sync"
        const val KEY_FILE_ID = "file_id"
        const val KEY_LAST_HASH = "last_hash"
        const val KEY_LAST_SYNC = "last_sync"
        const val KEY_APPLIED_AT = "applied_at"
        const val KEY_LOCAL_CHANGED_AT = "local_changed_at"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_MODE = "mode"
    }
}

/**
 * Forgets the Google account connected for sync on this device: the sign-in is revoked at Google and what was
 * saved here is cleared. The backup itself stays in the person's Google Drive. Used when the Nuvio account is
 * signed out, so the next person (or no account at all) doesn't inherit it.
 */
fun forgetDriveSyncConnection(context: android.content.Context) {
    val store = context.applicationContext.getSharedPreferences("livetv_drive_sync", android.content.Context.MODE_PRIVATE)
    val refresh = store.getString("refresh_token", null)
    store.edit().clear().commit()
    runCatching { java.io.File(context.applicationContext.filesDir, "livetv_drive_base.json").delete() }
    if (refresh != null) Thread {
        runCatching {
            val c = java.net.URL("https://oauth2.googleapis.com/revoke").openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 8_000
            c.outputStream.use { it.write(("token=" + java.net.URLEncoder.encode(refresh, "UTF-8")).toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }.start()
}
