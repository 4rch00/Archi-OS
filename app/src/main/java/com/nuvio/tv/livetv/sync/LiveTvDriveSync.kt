package com.nuvio.tv.livetv.sync

import android.content.Context
import androidx.annotation.StringRes
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import android.os.Build
import android.util.Base64
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import dagger.hilt.android.qualifiers.ApplicationContext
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
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import com.nuvio.tv.livetv.data.ForkHttp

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

/** Music keys can be carried in the shared sync payload but do not affect Live TV's sources or guide. */
internal fun shouldReloadLiveTvAfterSync(changedKeys: Collection<String>, changedPlaylists: Collection<String>): Boolean =
    changedPlaylists.isNotEmpty() || changedKeys.any { !it.startsWith("music_") }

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
@Singleton
class LiveTvDriveSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository
) : DriveSyncController {
    private fun text(@StringRes id: Int, vararg args: Any): String = context.withAppLocale().getString(id, *args)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = context.applicationContext.getSharedPreferences("livetv_drive_sync", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val http = ForkHttp.builder()
        // IPv4 first, like Nuvio's own connections: many VPNs (and some routers) leave IPv6
        // half working, and each Google address then hung until it timed out.
        .dns(com.nuvio.tv.core.network.IPv4FirstDns(com.nuvio.tv.livetv.data.ForkDns.app))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val clientId = BuildConfig.GOOGLE_DRIVE_CLIENT_ID
    private val clientSecret = BuildConfig.GOOGLE_DRIVE_CLIENT_SECRET

    private val _state = MutableStateFlow(loadState())
    override val state: StateFlow<DriveSyncState> = _state.asStateFlow()

    init {
        prefs.addAccountDataClearedListener { disconnectForAccountClear() }
    }

    private var started = false
    private var signInJob: Job? = null
    private var accessToken: String? = null
    private var accessTokenExpiresAt = 0L
    /** True while a restored setup is being written, so it isn't backed up straight back. */
    @Volatile private var applying = false
    /** When a restore or sync last wrote this TV's setup (its own changes come after that). */
    @Volatile private var appliedAtMs = 0L
    /** True while Google sign-in is only to bring the backup over to the Nuvio account (not to keep Drive synced). */
    @Volatile private var importOnly = false
    /** Called when an import-only sign-in finishes: the Nuvio account sync takes the backup from here. */
    @Volatile var importListener: (() -> Unit)? = null

    /** The copy in Google Drive: when it was saved, on which TV, and whether that was this one. */
    data class BackupInfo(val savedAtMs: Long, val device: String, val fromThisTv: Boolean)

    /** About the saved copy, for the restore prompt (null: none, or Drive couldn't be reached). */
    override suspend fun backupInfo(): BackupInfo? = withContext(Dispatchers.IO) {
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
            BackupInfo(json.optLong("savedAt"), json.optString("device").ifBlank { "another TV" }, json.optString("deviceId") == deviceId)
        }.getOrNull()
    }

    /** When this TV's setup was last changed on this TV (0: not since this version). */
    override fun localChangedAt(): Long = store.getLong(KEY_LOCAL_CHANGED_AT, 0L)

    private val deviceId: String
        get() = store.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            store.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    private fun loadState(): DriveSyncState {
        val connected = store.getString(KEY_REFRESH, null) != null
        return DriveSyncState(
            available = clientId.isNotBlank() && clientSecret.isNotBlank(),
            connected = connected,
            email = store.getString(KEY_EMAIL, null),
            // Old connected installs had automatic sync on until it was turned off; a new
            // connection starts with it off (issue #106).
            autoSync = store.getBoolean(KEY_AUTO, connected),
            lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L)
        )
    }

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

    override fun beginSignIn(forImport: Boolean) {
        if (!_state.value.available) return
        importOnly = forImport
        val epoch = prefs.accountEpoch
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
                    _state.value = _state.value.copy(busy = false, message = text(R.string.iptv_status_google_unreachable))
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
            val qrUrl = codes.optString("verification_uri_complete").ifBlank { url }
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
                        if (prefs.accountEpoch != epoch) return@launch
                        store.edit().putString(KEY_MODE, mode).apply()
                        onSignedIn(token)
                        return@launch
                    }
                    "authorization_pending" -> Unit
                    "slow_down" -> interval += 5
                    "access_denied" -> {
                        _state.value = _state.value.copy(signIn = null, message = text(R.string.iptv_status_sign_in_declined))
                        return@launch
                    }
                    else -> {
                        _state.value = _state.value.copy(signIn = null, message = googleError(token))
                        return@launch
                    }
                }
            }
            _state.value = _state.value.copy(signIn = null, message = text(R.string.iptv_status_sign_in_code_expired))
        }
    }

    override fun cancelSignIn() {
        importOnly = false
        signInJob?.cancel()
        _state.value = _state.value.copy(signIn = null, busy = false)
    }

    private suspend fun onSignedIn(token: JSONObject) {
        val refresh = token.optString("refresh_token")
        if (refresh.isBlank()) {
            _state.value = _state.value.copy(signIn = null, message = text(R.string.iptv_status_google_no_sign_in))
            return
        }
        accessToken = token.optString("access_token")
        accessTokenExpiresAt = System.currentTimeMillis() + token.optLong("expires_in", 3600) * 1000
        val email = emailFromIdToken(token.optString("id_token"))
        store.edit().putString(KEY_REFRESH, refresh).putString(KEY_EMAIL, email).apply()
        _state.value = _state.value.copy(connected = true, email = email, signIn = null, message = null)
        if (importOnly) {
            // Only here to hand the backup over: don't restore it onto this TV or back anything up.
            importOnly = false
            importListener?.invoke()
            return
        }
        // Connecting only connects: no automatic first backup or restore. The person chooses
        // Back up now / Restore in settings, and automatic sync stays off until they turn it on
        // (issue #106), unless they had already chosen it before disconnecting.
        val autoSync = store.getBoolean(KEY_AUTO, false)
        store.edit().putBoolean(KEY_AUTO, autoSync).apply()
        _state.value = _state.value.copy(
            connected = true, email = email, signIn = null, autoSync = autoSync,
            message = text(R.string.iptv_status_drive_connected_choose)
        )
    }

    override fun disconnect() = disconnectInternal(persistAutoSync = true)

    /** Signing out drops the connection without writing the auto-sync choice back into the cleared prefs. */
    internal fun disconnectForAccountClear() = disconnectInternal(persistAutoSync = false)

    private fun disconnectInternal(persistAutoSync: Boolean) {
        signInJob?.cancel()
        signInJob = null
        importOnly = false
        val refresh = store.getString(KEY_REFRESH, null)
        val autoSync = _state.value.autoSync
        store.edit().apply {
            if (persistAutoSync) putBoolean(KEY_AUTO, autoSync) else remove(KEY_AUTO)
            remove(KEY_REFRESH).remove(KEY_EMAIL).remove(KEY_FILE_ID).remove(KEY_LAST_HASH).remove(KEY_MODE)
        }.apply()
        runCatching { baseFile().delete() }
        accessToken = null
        _state.value = _state.value.copy(connected = false, email = null, autoSync = autoSync, signIn = null, busy = false, message = text(R.string.iptv_status_drive_disconnected))
        if (refresh != null) scope.launch {
            runCatching { postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to refresh)) }
        }
    }

    override fun setAutoSync(enabled: Boolean) {
        store.edit().putBoolean(KEY_AUTO, enabled).apply()
        _state.value = _state.value.copy(autoSync = enabled)
    }

    override fun backUpNow() { scope.launch { push(force = true) } }
    @Volatile private var emptyRefused = false
    override fun restoreNow() { scope.launch { pull(force = true) } }

    // ------------------------------------------------------------------ backup / restore

    /** Uploads this TV's setup. Skips the upload when nothing changed since the last one. */
    private suspend fun push(force: Boolean) = mutex.withLock {
        val epoch = prefs.accountEpoch
        val token = token() ?: return@withLock
        emptyRefused = false
        _state.value = _state.value.copy(busy = true, message = if (force) text(R.string.iptv_status_backing_up) else null)
        val result = runCatching {
            if (prefs.accountEpoch != epoch) return@runCatching false
            var data = prefs.exportForSync()
            val removedHere = prefs.removedSourceIds()
            val hash0 = sha(data.toString())
            if (!force && hash0 == store.getString(KEY_LAST_HASH, null)) return@runCatching false
            // Another TV saved since we last synced: combine its changes with ours first, so
            // neither TV overwrites the other (that made favorites and names flip back and forth).
            // Decided by what's in the copy, not by the TVs' clocks: a TV whose clock ran ahead
            // took the other TVs' newer copy for an older one, skipped it, and then saved over it
            // without the playlists they had added (which then vanished from every TV).
            remoteCopyStrict(token)?.let { remote ->
                val remoteData = remote.optJSONObject("data")
                val base = readBase()
                if (remoteData != null && (remoteData.toString() != base?.toString() || com.nuvio.tv.music.MusicLibrarySync.needsFirstRead(context, remoteData))) {
                    val report = com.nuvio.tv.livetv.data.AddonMergeReport()
                    val merged = merge(base, local = data, remote = remoteData, localWinsWithoutBase = true, removedHere = removedHere, report = report)
                    if (prefs.accountEpoch != epoch) return@runCatching false
                    noteDuplicatesRemoved(report)
                    if (merged.toString() != data.toString()) applyLocallyAtEpoch(merged, epoch)
                    if (prefs.accountEpoch != epoch) return@runCatching false
                    data = merged
                }
            }
            if (prefs.accountEpoch != epoch) return@runCatching false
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
                .put("device", Build.MODEL ?: "TV")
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
            if (prefs.accountEpoch != epoch) return@runCatching false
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
                result.isFailure -> text(R.string.iptv_status_backup_failed, result.exceptionOrNull()?.message ?: text(R.string.iptv_status_network_error))
                emptyRefused -> text(R.string.iptv_status_backup_empty)
                force -> text(R.string.iptv_status_drive_backed_up)
                else -> _state.value.message
            }
        )
    }

    /**
     * Applies the Drive copy if it's newer than what this TV has (or always, when [force]).
     * Returns true if a copy was found and applied.
     */
    private suspend fun pull(force: Boolean, onlyIfExists: Boolean = false): Boolean = mutex.withLock {
        val epoch = prefs.accountEpoch
        val token = token() ?: return@withLock false
        _state.value = _state.value.copy(busy = true, message = if (force && !onlyIfExists) text(R.string.iptv_status_restoring) else null)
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
            if (!force && (fromThisTv || remoteData.toString() == base?.toString()) &&
                !com.nuvio.tv.music.MusicLibrarySync.needsFirstRead(context, remoteData)
            ) return@runCatching false
            // A saved copy with no playlists or guides (made by an older version after signing
            // out): never let it empty this TV. Treated as no backup at all.
            if (!prefs.syncHasSources(remoteData)) return@runCatching null
            // "Restore" replaces this TV's setup; automatic sync keeps changes made on this TV
            // since the last sync and takes everything else from the other TV.
            val report = com.nuvio.tv.livetv.data.AddonMergeReport()
            val data = if (force) remoteData
            else merge(
                base, local = prefs.exportForSync(), remote = remoteData,
                // An unreadable/missing base in an automatic pull must not let an old remote
                // snapshot replace this TV's favorites and other personal state.
                localWinsWithoutBase = base == null,
                removedHere = prefs.removedSourceIds(), report = report
            )
            if (prefs.accountEpoch != epoch) return@runCatching false
            noteDuplicatesRemoved(report)
            applyLocallyAtEpoch(data, epoch)
            if (prefs.accountEpoch != epoch) return@runCatching false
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
                result.isFailure -> text(R.string.iptv_status_restore_failed, result.exceptionOrNull()?.message ?: text(R.string.iptv_status_network_error))
                result.getOrNull() == null && force && !onlyIfExists -> text(R.string.iptv_status_drive_no_backup)
                applied && force -> text(R.string.iptv_status_drive_restored)
                applied -> text(R.string.iptv_status_updated_other_tv)
                else -> _state.value.message
            }
        )
        applied
    }

    // ------------------------------------------------------------------ merging

    override suspend fun applyLocally(data: JSONObject) = applyLocallyAtEpoch(data, prefs.accountEpoch)

    /** Applies [data] only if sign-out hasn't cleared the setup since [epoch] was captured. */
    internal suspend fun applyLocallyAtEpoch(data: JSONObject, epoch: Long) {
        applying = true
        appliedAtMs = System.currentTimeMillis()
        try {
            // Applying a setup can restore VPN profiles, which must never interrupt a playing
            // video: wait for playback to stop, then apply (syncs are not urgent mid-watch).
            while (com.nuvio.vpn.android.VpnPlaybackProtection.isPlaybackActive()) {
                if (prefs.accountEpoch != epoch) return
                delay(2_000)
            }
            if (prefs.accountEpoch != epoch) return
            val before = prefs.exportForSync()
            val playlistsBefore = prefs.currentPlaylists()
            val changed = prefs.importFromSync(data, expectedEpoch = epoch)
            if (prefs.accountEpoch != epoch) return
            val after = prefs.exportForSync()
            com.nuvio.tv.livetv.model.PlaylistServerChanges.lines(playlistsBefore, prefs.currentPlaylists())
                .forEach { com.nuvio.tv.livetv.model.LiveTvLoadReport.add(it) }
            // What really changed here. Nothing: no reload at all (it used to reload Live TV,
            // reading the guide again, on every sync, often twice at start-up).
            val keys = (before.keys().asSequence() + after.keys().asSequence()).toSet()
                .filter { k -> before.opt(k)?.toString() != after.opt(k)?.toString() }
            if (keys.isEmpty() && changed.isEmpty()) {
                com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Sync: other TV's setup is the same as this one; nothing to reload")
                return
            }
            com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Sync: applied changes from your other TV (${keys.take(6).joinToString()}${if (keys.size > 6) "…" else ""})")
            if (!shouldReloadLiveTvAfterSync(keys, changed)) {
                // Music keys can arrive in the shared sync payload from a newer/mobile build. They
                // do not change Live TV's sources or guide, so do not reread all 40,999 channels.
                com.nuvio.tv.livetv.model.LiveTvLoadReport.add("Sync: Music-only update; Live TV reload skipped")
                return
            }
            // Download any playlists or guides this TV doesn't have yet, playlists whose address
            // or login changed on the other TV, and rebuild the guide.
            repository.reloadAfterSync(changed)
            delay(500)
        } finally {
            applying = false
            appliedAtMs = System.currentTimeMillis()
        }
    }

    /** The Live TV setup saved in Google Drive, or null if there isn't one or it can't be read. Changes nothing. */
    suspend fun backupData(): JSONObject? = withContext(Dispatchers.IO) {
        val token = token() ?: return@withContext null
        remoteCopy(token)?.optJSONObject("data")
    }

    /**
     * The Drive copy, or null when there is no backup yet. A failed read throws so an upload
     * never overwrites the saved copy with a merge it could not make.
     */
    private suspend fun remoteCopyStrict(token: String): JSONObject? {
        val fileId = fileId(token) ?: return null
        return try {
            JSONObject(
                execute(
                    Request.Builder()
                        .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                        .header("Authorization", "Bearer $token")
                        .get()
                        .build()
                )
            )
        } catch (failure: Exception) {
            // A deleted remote file (404 clears the stored id) means there is no copy to merge.
            if (store.getString(KEY_FILE_ID, null) == null) null else throw failure
        }
    }

    /** The Drive copy, or null if there isn't one or it can't be read. */
    private suspend fun remoteCopy(token: String): JSONObject? =
        runCatching { remoteCopyStrict(token) }.getOrNull()

    /**
     * Combines two setups setting by setting: whatever this TV changed since the last sync
     * ([base]) is kept, everything else comes from the other TV. Without a base, [localWinsWithoutBase]
     * decides. Afterwards the add-on list on/off rule applies (see [applyTvAddonRules]); duplicate add-on
     * lists taken out are noted in [report].
     */
    internal fun merge(
        base: JSONObject?,
        local: JSONObject,
        remote: JSONObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: com.nuvio.tv.livetv.data.AddonMergeReport? = null,
        /** The profile whose own Drive backup this is, or null for the main sync. */
        syncProfileId: Int? = null
    ): JSONObject {
        if (syncProfileId != null) return mergeParts(base, local, remote, localWinsWithoutBase, removedHere, report, syncProfileId)
        val out = mergeParts(base?.let(SharedSources::of), SharedSources.of(local), SharedSources.of(remote), localWinsWithoutBase, removedHere, report, null)
        SharedAccounts.combine(out, local, remote)
        SetupLeader.settle(out, SharedSources.of(local), SharedSources.of(remote), known = base != null)
        return out
    }

    private fun mergeParts(
        base: JSONObject?,
        local: JSONObject,
        remote: JSONObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: com.nuvio.tv.livetv.data.AddonMergeReport?,
        syncProfileId: Int?
    ): JSONObject {
        val localManifest = com.nuvio.tv.livetv.data.SyncManifest.parse(local)
        val remoteManifest = com.nuvio.tv.livetv.data.SyncManifest.parse(remote)
        val manifestFields = localManifest?.playlistFields.orEmpty() + remoteManifest?.playlistFields.orEmpty()
        // A profile with its own Drive backup is not part of the main sync: its keys are absent
        // from this device's export without meaning they were deleted.
        fun ownerOutOfScope(key: String): Boolean {
            if (syncProfileId != null) return false
            val owner = PROFILE_SUFFIX.find(key)?.value?.removePrefix("_p")?.toIntOrNull() ?: return false
            return owner != 1 && owner in prefs.profilesWithOwnDriveSync
        }
        if (base == null) {
            // Nothing synced on this TV yet (or since an older version): one side's settings win,
            // but playlists and guides from both are kept. Taking one TV's whole list lost the
            // playlists only the other TVs had.
            val (first, second) = if (localWinsWithoutBase) local to remote else remote to local
            val out = JSONObject(first.toString())
            for (k in (first.keys().asSequence() + second.keys().asSequence()).filter(::isSourceListKey).distinct()) {
                val a = first.optJSONObject(k)
                val b = second.optJSONObject(k)
                if (b == null) continue
                if (a == null) {
                    val merged = runCatching {
                        unionSources(
                            "[]", b.optString("v"), removedForKey(k, removedHere),
                            (if (localWinsWithoutBase) remoteManifest else localManifest)?.playlistFields ?: emptySet()
                        )
                    }.getOrNull()
                    out.put(k, JSONObject(b.toString()).put("v", merged ?: b.optString("v")))
                    continue
                }
                runCatching {
                    unionSources(
                        a.optString("v"), b.optString("v"), removedForKey(k, removedHere),
                        (if (localWinsWithoutBase) localManifest else remoteManifest)?.playlistFields ?: emptySet()
                    )
                }.getOrNull()
                    ?.let { out.put(k, JSONObject(a.toString()).put("v", it)) }
            }
            com.nuvio.tv.music.MusicLibrarySync.combine(out, local, remote)
            applyTvAddonRules(out, local, remote, report)
            // Your group order: keep whichever side has one; the winning side simply not having
            // set one yet must not reset the other side's order.
            second.keys().forEach { k ->
                if (!out.has(k) && k.replace(PROFILE_SUFFIX, "") == "group_order") out.put(k, second.get(k))
            }
            // Favorites are never deleted by absence: keep whichever side has them and combine
            // both sides' lists/stubs.
            for (k in (first.keys().asSequence() + second.keys().asSequence()).filter(::isFavoriteKey).distinct()) {
                val a = first.optJSONObject(k)
                val b = second.optJSONObject(k)
                when {
                    a == null && b != null -> out.put(k, JSONObject(b.toString()))
                    a != null && b != null -> out.put(k, mergeFavoriteEntry(k, a, b))
                    // a alone is already in out.
                }
            }
            out.remove(com.nuvio.tv.livetv.data.SyncManifest.KEY)
            // This copy is the winning side's settings plus both sides' source lists: a key only
            // the losing side had is not a deletion. Claim only the keys it actually carries, or
            // a device that pushes before its first pull would have every other device delete them.
            if (localManifest != null || remoteManifest != null) {
                // Exact key names: a shared "playlists" claim must not cover "playlists_p2".
                val present = out.keys().asSequence().toSet()
                com.nuvio.tv.livetv.data.SyncManifest.entry(present, manifestFields)?.let {
                    out.put(com.nuvio.tv.livetv.data.SyncManifest.KEY, it)
                }
            }
            return out
        }
        val out = JSONObject(remote.toString())
        val keys = HashSet<String>().apply {
            local.keys().forEach { add(it) }
            base.keys().forEach { add(it) }
        }
        keys.remove(com.nuvio.tv.livetv.data.SyncManifest.KEY)
        keys.forEach { k ->
            val l = local.opt(k)?.toString()
            val b = base.opt(k)?.toString()
            if (l == null && ownerOutOfScope(k)) {
                // Another profile's own-Drive key that this sync doesn't carry: keep the copy we
                // already have instead of treating the export's silence as a deletion.
                return@forEach
            }
            // A TV that never favorited anything has no favorites key. Its absence is not a
            // deletion, even when its build claims the key in its manifest.
            if (isFavoriteKey(k) && local.has(k) && !remote.has(k)) {
                out.put(k, local.get(k))
                return@forEach
            }
            // A source list missing on the other side (empty copy, older build, cleared TV) is
            // not a deletion of everything this TV has: keep ours; removals travel as tombstones.
            if (isSourceListKey(k) && local.has(k) && !remote.has(k)) {
                out.put(k, local.get(k))
                return@forEach
            }
            // A value only this device has, on a build that cannot claim the key (an older app,
            // a phone) is not a deletion: without this the merged copy dropped it and the
            // manifest then made every device delete it.
            val remoteClaimsKey = remoteManifest?.keys?.contains(k) == true
            val keyBlind = local.has(k) && !remote.has(k) && !remoteClaimsKey
            if (keyBlind) {
                out.put(k, local.get(k))
                return@forEach
            }
            // Your group order: the other side simply not having one yet is not a deletion (an
            // intentional clear writes an explicit empty list, which does propagate).
            if (k.replace(PROFILE_SUFFIX, "") == "group_order" && !remote.has(k) && local.has(k)) {
                out.put(k, local.get(k))
                return@forEach
            }
            // Unchanged here since the last sync, but the other TV's encoder can't write the
            // series fields: its copy looks like they were cleared. Merge anyway so they survive.
            val needsSeriesGuard = l == b && isSourceListKey(k) && local.has(k) && remote.has(k) &&
                com.nuvio.tv.livetv.data.SyncManifest.SERIES_FIELDS.any { it !in (remoteManifest?.playlistFields ?: emptySet()) }
            if (l != b || needsSeriesGuard) {
                // Playlists and guides are lists: combine them source by source, setting by
                // setting. Taking this TV's whole list whenever anything in it had changed (a
                // playlist switched off, the server's time zone learned) threw away the other
                // TV's edits, like a provider's new server address, and then sent the old one back.
                // A list missing on one side counts as empty (never "remove everything").
                val listMerged = if (isSourceListKey(k) && (local.has(k) || remote.has(k))) {
                    runCatching {
                        mergeSources(
                            base.optJSONObject(k)?.optString("v"),
                            local.optJSONObject(k)?.optString("v") ?: "[]",
                            remote.optJSONObject(k)?.optString("v") ?: "[]",
                            removedForKey(k, removedHere),
                            remoteManifest?.playlistFields ?: emptySet()
                        )
                    }.getOrNull()
                } else null
                val shell = (local.optJSONObject(k) ?: remote.optJSONObject(k))
                // Favorites, hidden channels and groups, your own groups: combined item by item, so
                // a favorite added on the phone and another added on a TV are both kept.
                val itemsMerged = if (listMerged == null) runCatching {
                    mergeItems(k, base.optJSONObject(k), local.optJSONObject(k), remote.optJSONObject(k))
                }.getOrNull() else null
                when {
                    itemsMerged != null -> out.put(k, itemsMerged)
                    listMerged != null && shell != null -> out.put(k, JSONObject(shell.toString()).put("v", listMerged))
                    local.has(k) -> out.put(k, local.get(k))
                    else -> out.remove(k)
                }
            }
        }
        out.remove(com.nuvio.tv.livetv.data.SyncManifest.KEY)
        com.nuvio.tv.music.MusicLibrarySync.combine(out, local, remote)
        applyTvAddonRules(out, local, remote, report)
        // The merged copy may claim a key only when it carries it (harmless), when this device
        // deleted it since the last sync, or when the sender's own build claimed it and its copy
        // lacks it (a real deletion). Anything else would turn "never had it here" into "delete
        // it everywhere".
        if (localManifest != null || remoteManifest != null) {
            // Claims use exact key names. A shared key only ever claims itself, and a key that
            // belongs to another profile's own Drive sync is not claimed at all.
            val claims = HashSet<String>()
            out.keys().forEach { claims += it }
            val localNames = local.keys().asSequence().toSet()
            base.keys().forEach { if (it !in localNames && !ownerOutOfScope(it)) claims += it }
            val remoteNames = remote.keys().asSequence().toSet()
            remoteManifest?.keys.orEmpty().forEach {
                if (it !in remoteNames && !ownerOutOfScope(it)) claims += it
            }
            // Absence of favorites never means deletion (see the merge branch above).
            claims.removeAll { isFavoriteKey(it) && !out.has(it) }
            com.nuvio.tv.livetv.data.SyncManifest.entry(claims, manifestFields)?.let {
                out.put(com.nuvio.tv.livetv.data.SyncManifest.KEY, it)
            }
        }
        return out
    }

    /**
     * Add-on lists' on/off, in every profile's playlists in [out]: the most recent change wins,
     * whichever device made it. Duplicate add-on lists are taken out (see AddonListDuplicates), each
     * add-on list takes the newest entry of the on/off maps ("addon_enabled_by_tv", from [local],
     * [remote] and [out]) unless its own "enabledAt" is strictly newer (see TvAddonEnabled.mapWins),
     * and the map is written back from the result, as every device does after its merge. A list only
     * carries a time once a user toggled it on some device; entries with no time never win.
     * Lists already gone from [out] (removed on a device) are never added back.
     */
    private fun applyTvAddonRules(
        out: JSONObject,
        local: JSONObject,
        remote: JSONObject,
        report: com.nuvio.tv.livetv.data.AddonMergeReport?
    ) {
        val rules = com.nuvio.tv.livetv.data.TvAddonEnabled
        out.keys().asSequence().toList().filter { it.replace(PROFILE_SUFFIX, "") == "playlists" }.forEach { k ->
            val entry = out.optJSONObject(k) ?: return@forEach
            val raw = entry.optString("v")
            val localRaw = local.optJSONObject(k)?.optString("v")
            val mapKey = rules.keyFor(k)
            // This TV's own lists, the other device's own lists (its saved copy can hold a newer change than its
            // map), and every map seen in this merge: the newest entry per list.
            val remoteRaw = remote.optJSONObject(k)?.optString("v")
            val marks = rules.newest(rules.fromPlaylists(localRaw), rules.fromPlaylists(remoteRaw), rules.read(local, mapKey), rules.read(remote, mapKey), rules.read(out, mapKey))
            val fixed = runCatching {
                val collapsed = com.nuvio.tv.livetv.data.AddonListDuplicates.collapseMerged(raw, localRaw, marks, profileOfKey(k), report)
                rules.reconcile(collapsed, marks)
            }.getOrNull() ?: return@forEach
            if (fixed.first != raw) out.put(k, JSONObject(entry.toString()).put("v", fixed.first))
            out.put(mapKey, rules.entry(fixed.second))
        }
    }

    /** Notes the duplicate add-on lists a merge took out as removed, so the removal reaches the other devices. */
    internal suspend fun noteDuplicatesRemoved(report: com.nuvio.tv.livetv.data.AddonMergeReport) {
        runCatching {
            report.removed.forEach { (profileId, ids) -> prefs.noteRemovedPlaylists(profileId, ids) }
        }
    }

    /** The profile a stored key belongs to ("playlists_p2" is profile 2; no suffix is profile 1). */
    private fun profileOfKey(key: String): Int = PROFILE_SUFFIX.find(key)?.value?.removePrefix("_p")?.toIntOrNull() ?: 1

    private fun isSourceListKey(key: String): Boolean = key.replace(PROFILE_SUFFIX, "") in SOURCE_LISTS

    private fun isFavoriteKey(key: String): Boolean =
        key.replace(PROFILE_SUFFIX, "") in setOf("favorites", "favorite_stubs")

    private fun mergeFavoriteEntry(key: String, first: JSONObject, second: JSONObject): JSONObject {
        val shell = JSONObject(first.toString())
        val merged = runCatching {
            when (key.replace(PROFILE_SUFFIX, "")) {
                "favorites" -> {
                    val a = strings(first.optString("v"))
                    val b = strings(second.optString("v"))
                    org.json.JSONArray(a + b.filterNot { it in a }).toString()
                }
                "favorite_stubs" -> {
                    val left = JSONObject(first.optString("v").ifBlank { "{}" })
                    val right = JSONObject(second.optString("v").ifBlank { "{}" })
                    right.keys().forEach { stubKey -> if (!left.has(stubKey)) left.put(stubKey, right.get(stubKey)) }
                    left.toString()
                }
                else -> null
            }
        }.getOrNull() ?: return JSONObject(first.toString())
        return shell.put("t", "str").put("v", merged)
    }

    /** New tombstones are profile-scoped; old unscoped ids only apply to profile 1. */
    private fun removedForKey(key: String, removed: Set<String>): Set<String> {
        val profileId = key.substringAfterLast("_p", "1").toIntOrNull() ?: 1
        return removed.mapNotNullTo(HashSet()) { value ->
            val delimiter = value.indexOf('|')
            if (delimiter < 0) {
                value.takeIf { profileId == 1 }
            } else {
                value.substring(delimiter + 1).takeIf { value.substring(0, delimiter).toIntOrNull() == profileId }
            }
        }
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
        val merged = LinkedHashMap<String, JSONObject>()
        // The other TV's order, with its additions and edits.
        for ((id, r) in remote) {
            val l = local[id]
            val b = base[id]
            when {
                // Removed on this TV (by you) since the last sync: stays removed.
                l == null && id in removedHere -> continue
                // Missing here but never removed here (this TV didn't get it yet, or lost it):
                // kept. Only a removal someone actually made takes a source off the other TVs.
                l == null -> merged[id] = r
                b == null -> { // On both TVs but new to the last sync: the other TV's.
                    val m = JSONObject(r.toString())
                    for (f in com.nuvio.tv.livetv.data.SyncManifest.SERIES_FIELDS) {
                        if (!m.has(f) && f !in remotePlaylistFields && l.has(f)) m.put(f, l.get(f))
                    }
                    merged[id] = m
                }
                else -> {
                    val m = JSONObject(r.toString())
                    l.keys().forEach { f ->
                        if (l.opt(f)?.toString() != b.opt(f)?.toString()) m.put(f, l.get(f))
                    }
                    // A setting cleared on this TV since the last sync. Some are only saved while
                    // they're set (a playlist's switched-off guides: turning the last one back on
                    // leaves nothing saved), so the other TV's old value kept coming back.
                    b.keys().forEach { f -> if (!l.has(f)) m.remove(f) }
                    // Series fields the other TV can't write aren't cleared by its silence.
                    for (f in com.nuvio.tv.livetv.data.SyncManifest.SERIES_FIELDS) {
                        if (!m.has(f) && f !in remotePlaylistFields && l.has(f)) m.put(f, l.get(f))
                    }
                    merged[id] = m
                }
            }
        }
        // Added on this TV since the last sync.
        for ((id, l) in local) {
            if (id !in remote && id !in base) merged[id] = l
        }
        // Moved on this TV since the last sync: that order is kept (it used to be dropped, so a
        // reorder came back undone and was never saved). Sources only the other TV has follow after.
        val baseOrder = base.keys.filter { it in local }
        val localOrder = local.keys.filter { it in base }
        val out = org.json.JSONArray()
        if (baseOrder != localOrder) {
            local.keys.forEach { id -> merged.remove(id)?.let { out.put(it) } }
            merged.values.forEach { out.put(it) }
        } else {
            merged.values.forEach { out.put(it) }
        }
        return out.toString()
    }

    /**
     * Three-way merge of one of the item lists in [ITEM_KEYS] (per profile too, "favorites_p2"):
     * items added or removed on this device since the last sync are added or removed, everything
     * else comes from the other device. Null (whole-value rules apply) for any other key, or when
     * the other device has no value for it.
     */
    private fun mergeItems(k: String, b: JSONObject?, l: JSONObject?, r: JSONObject?): JSONObject? {
        val name = k.replace(PROFILE_SUFFIX, "")
        if (name !in ITEM_KEYS || r == null) return null
        val shell = JSONObject((l ?: r).toString())
        return when (name) {
            in SET_ITEM_KEYS -> {
                fun set(e: JSONObject?) = e?.optJSONArray("v")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                shell.put("t", "s").put("v", org.json.JSONArray(mergeList(set(b), set(l), set(r))))
            }
            "favorites", "group_order" -> {
                fun list(e: JSONObject?) = strings(e?.optString("v"))
                shell.put("v", org.json.JSONArray(mergeList(list(b), list(l), list(r))).toString())
            }
            "channel_copies" -> {
                fun map(e: JSONObject?): Map<String, List<String>> {
                    val raw = e?.optString("v"); if (raw.isNullOrBlank()) return emptyMap()
                    val o = JSONObject(raw)
                    return o.keys().asSequence().associateWith { g -> o.optJSONArray(g)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty() }
                }
                val bm = map(b); val lm = map(l); val rm = map(r)
                val out = JSONObject()
                mergeList(bm.keys.toList(), lm.keys.toList(), rm.keys.toList()).forEach { g ->
                    val v = mergeList(bm[g].orEmpty(), lm[g].orEmpty(), rm[g].orEmpty())
                    if (v.isNotEmpty()) out.put(g, org.json.JSONArray(v))
                }
                shell.put("v", out.toString())
            }
            "recording_watched" -> {
                // Where you'd got to in each recording: per recording, whichever side changed it last
                // wins (each entry ends with the time it changed; see RecordingResume).
                fun map(e: JSONObject?) = runCatching { JSONObject(e?.optString("v").orEmpty().ifBlank { "{}" }) }.getOrDefault(JSONObject())
                fun stamp(v: String): Long {
                    val p = v.split(',')
                    val needed = if (p[0] == "W" || p[0] == "X") 2 else 3
                    return if (p.size >= needed) p[needed - 1].toLongOrNull() ?: 0L else 0L
                }
                val lm = map(l); val rm = map(r)
                val now = System.currentTimeMillis()
                val out = JSONObject()
                (lm.keys().asSequence() + rm.keys().asSequence()).toSet().forEach { id ->
                    // A wildly future stamp is a wrong device clock: compare it as if it were now.
                    val lv = lm.optString(id).takeIf { it.isNotBlank() }?.let { com.nuvio.tv.livetv.record.RecordingResume.canonical(it, now) }.orEmpty()
                    val rv = rm.optString(id).takeIf { it.isNotBlank() }?.let { com.nuvio.tv.livetv.record.RecordingResume.canonical(it, now) }.orEmpty()
                    out.put(id, if (rv.isBlank() || (lv.isNotBlank() && stamp(lv) > stamp(rv))) lv else rv)
                }
                shell.put("v", out.toString())
            }
            "custom_groups" -> {
                fun groups(e: JSONObject?) = readSources(e?.optString("v"))
                fun keys(o: JSONObject?) = o?.optJSONArray("keys")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                val bg = groups(b); val lg = groups(l); val rg = groups(r)
                val out = org.json.JSONArray()
                mergeList(bg.keys.toList(), lg.keys.toList(), rg.keys.toList()).forEach { id ->
                    val lo = lg[id]; val bo = bg[id]; val ro = rg[id]
                    val g = JSONObject((ro ?: lo)!!.toString())
                    if (lo != null && bo != null && ro != null) {
                        if (lo.optString("name") != bo.optString("name")) g.put("name", lo.optString("name"))
                        g.put("keys", org.json.JSONArray(mergeList(keys(bo), keys(lo), keys(ro))))
                    }
                    out.put(g)
                }
                shell.put("v", out.toString())
            }
            // What you follow in Sports: teams, leagues, names and reminders combined one by one (SportsFollowsSync).
            SportsFollowsSync.KEY -> SportsFollowsSync.merge(b?.optString("v"), l?.optString("v"), r.optString("v"))
                ?.let { shell.put("v", it) }
            else -> null
        }
    }

    private fun strings(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val a = org.json.JSONArray(raw)
        return (0 until a.length()).map { a.getString(it) }
    }

    /**
     * [remote] without what this device removed since [base], plus what it added. If this device
     * also reordered the items, its order is kept (the other device's additions go after).
     */
    internal fun mergeList(base: List<String>, local: List<String>, remote: List<String>): List<String> {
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
            for (f in com.nuvio.tv.livetv.data.SyncManifest.SERIES_FIELDS) {
                if (!row.has(f) && f !in winnerPlaylistFields) loser?.opt(f)?.let { row.put(f, it) }
            }
        }
        return result.toString()
    }

    private fun baseFile() = java.io.File(context.filesDir, "livetv_drive_base.json")

    private fun readBase(): JSONObject? = runCatching { JSONObject(com.nuvio.vpn.android.VpnBackup.openCache(baseFile().readText())) }.getOrNull()

    private fun writeBase(data: JSONObject) {
        runCatching { baseFile().writeText(com.nuvio.vpn.android.VpnBackup.sealCache(data.toString())) }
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
                is java.net.SocketTimeoutException -> text(R.string.iptv_status_timed_out)
                is java.net.UnknownHostException -> text(R.string.iptv_status_google_lookup_failed)
                is javax.net.ssl.SSLException -> text(R.string.iptv_status_secure_connection_refused)
                is java.net.ConnectException -> text(R.string.iptv_status_connection_refused)
                else -> e.javaClass.simpleName
            }
            _state.value = _state.value.copy(message = text(R.string.iptv_status_drive_unreachable, why))
            return null
        }
        if (res.optString("error") == "invalid_grant") {
            store.edit().putBoolean(KEY_AUTO, _state.value.autoSync).remove(KEY_REFRESH).apply()
            _state.value = _state.value.copy(connected = false, message = text(R.string.iptv_status_drive_access_removed))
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

    /** Localized reason, plus Google's own wording so problems can be tracked down. */
    private fun googleError(json: JSONObject): String {
        val e = json.optString("error").ifBlank { json.optString("error_code") }
        val detail = json.optString("error_description").takeIf { it.isNotBlank() }?.let { text(R.string.iptv_status_google_detail, it) }.orEmpty()
        return when (e) {
            "invalid_client" -> text(R.string.iptv_status_google_invalid_client, detail)
            "unauthorized_client" -> text(R.string.iptv_status_google_unauthorized_client, detail)
            "invalid_scope" -> text(R.string.iptv_status_google_invalid_scope, detail)
            "org_internal" -> text(R.string.iptv_status_google_org_internal, detail)
            "rate_limit_exceeded" -> text(R.string.iptv_status_google_rate_limited)
            else -> text(R.string.iptv_status_google_sign_in_failed, e, detail)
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
        val SOURCE_LISTS = setOf("playlists", "epg_sources", "custom_channels", "music_addons", "music_liked", "music_playlists")
        val SET_ITEM_KEYS = setOf("hidden_channels", "hidden_groups", "vod_hidden_categories", "own_order_lists")
        val ITEM_KEYS = SET_ITEM_KEYS + setOf("favorites", "group_order", "custom_groups", "channel_copies", "recording_watched", SportsFollowsSync.KEY)
        val PROFILE_SUFFIX = Regex("""_p\d+$""")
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
