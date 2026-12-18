package com.nuvio.tv.livetv.sync

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.annotation.StringRes
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import com.nuvio.tv.core.util.withAppLocale
import com.nuvio.tv.livetv.data.ForkHttp
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * A secondary profile's own Google Drive backup of its Live TV setup.
 *
 * Everything here belongs to one profile: its own Google sign-in (token kept per profile), its own
 * file in that account's app data folder, its own record of what was last synced, and its own
 * merge. It never reads or writes the main profile's Drive sync or another profile's. It only
 * touches this profile's keys of the Live TV store and works while the profile is the active one.
 * The merge rules are the main sync's ([LiveTvDriveSync.merge]), applied to this profile's keys.
 */
class ProfileDriveSync internal constructor(
    val profileId: Int,
    private val context: Context,
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository,
    private val merger: LiveTvDriveSync,
    private val tokens: ProtectedProfilePreferences,
    private val onConnectionChanged: () -> Unit
) : DriveSyncController {
    private fun text(@StringRes id: Int, vararg args: Any): String = context.withAppLocale().getString(id, *args)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = context.applicationContext.getSharedPreferences("livetv_drive_sync_p$profileId", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val http = ForkHttp.builder()
        .dns(com.nuvio.tv.core.network.IPv4FirstDns(com.nuvio.tv.livetv.data.ForkDns.app))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val clientId = BuildConfig.GOOGLE_DRIVE_CLIENT_ID
    private val clientSecret = BuildConfig.GOOGLE_DRIVE_CLIENT_SECRET

    private val _state = MutableStateFlow(loadState())
    override val state: StateFlow<DriveSyncState> = _state.asStateFlow()

    private var observing = false
    private var signInJob: Job? = null
    private var accessToken: String? = null
    private var accessTokenExpiresAt = 0L
    @Volatile private var applying = false
    @Volatile private var appliedAtMs = 0L
    @Volatile private var emptyRefused = false

    val isConnected: Boolean get() = refreshToken() != null

    private fun isActive(): Boolean = prefs.activeProfileId == profileId

    private fun refreshToken(): String? = tokens.read(profileId)

    private fun loadState(): DriveSyncState {
        val connected = refreshToken() != null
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

    private val deviceId: String
        get() = store.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            store.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    override fun localChangedAt(): Long = store.getLong(KEY_LOCAL_CHANGED_AT, 0L)

    /** Starts watching this profile's Live TV data so its own changes are backed up shortly after they happen. */
    @Synchronized
    fun ensureObserving() {
        if (!observing) {
            observing = true
            scope.launch {
                prefs.changes.drop(1).collect {
                    val now = System.currentTimeMillis()
                    if (isActive() && !applying && now - appliedAtMs > 20_000) {
                        store.edit().putLong(KEY_LOCAL_CHANGED_AT, now).apply()
                    }
                }
            }
            scope.launch {
                prefs.changes.drop(1).debounce(8_000).collect {
                    val s = _state.value
                    if (isActive() && s.connected && s.autoSync && !applying) push(force = false)
                }
            }
        }
    }

    /** Called when this profile becomes the active one: takes a newer copy from its Drive, if there is one. */
    fun activate() {
        ensureObserving()
        scope.launch {
            if (_state.value.connected && _state.value.autoSync) pull(force = false)
        }
    }

    // ------------------------------------------------------------------ sign-in

    override fun beginSignIn(forImport: Boolean) {
        if (!_state.value.available) return
        val epoch = prefs.accountEpoch
        signInJob?.cancel()
        signInJob = scope.launch {
            _state.value = _state.value.copy(busy = true, message = null, signIn = null)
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
        // A different Google account than before has its own file: forget the old one's bookkeeping.
        store.edit().remove(KEY_FILE_ID).remove(KEY_LAST_HASH).putString(KEY_EMAIL, email).apply()
        runCatching { baseFile().delete() }
        tokens.write(profileId, refresh)
        ensureObserving()
        // Connecting only connects: no automatic first backup or restore (issue #106).
        val autoSync = store.getBoolean(KEY_AUTO, false)
        store.edit().putBoolean(KEY_AUTO, autoSync).apply()
        _state.value = _state.value.copy(
            connected = true, email = email, signIn = null, autoSync = autoSync,
            message = text(R.string.iptv_status_drive_connected_choose)
        )
        onConnectionChanged()
    }

    override fun disconnect() {
        signInJob?.cancel()
        signInJob = null
        val refresh = refreshToken()
        val autoSync = _state.value.autoSync
        tokens.write(profileId, null)
        store.edit().putBoolean(KEY_AUTO, autoSync).remove(KEY_EMAIL).remove(KEY_FILE_ID).remove(KEY_LAST_HASH).remove(KEY_MODE).apply()
        runCatching { baseFile().delete() }
        accessToken = null
        _state.value = _state.value.copy(connected = false, email = null, autoSync = autoSync, signIn = null, busy = false, message = text(R.string.iptv_status_drive_disconnected))
        onConnectionChanged()
        if (refresh != null) scope.launch {
            runCatching { postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to refresh)) }
        }
    }

    /** The profile was deleted: drop its sign-in and bookkeeping without any message. */
    internal fun forget() {
        signInJob?.cancel()
        val refresh = refreshToken()
        tokens.write(profileId, null)
        store.edit().clear().apply()
        runCatching { baseFile().delete() }
        accessToken = null
        _state.value = loadState()
        if (refresh != null) scope.launch {
            runCatching { postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to refresh)) }
        }
    }

    override fun setAutoSync(enabled: Boolean) {
        store.edit().putBoolean(KEY_AUTO, enabled).apply()
        _state.value = _state.value.copy(autoSync = enabled)
    }

    override fun backUpNow() {
        scope.launch { push(force = true) }
    }

    override fun restoreNow() {
        scope.launch { pull(force = true) }
    }

    // ------------------------------------------------------------------ backup / restore

    private suspend fun push(force: Boolean) = mutex.withLock {
        val epoch = prefs.accountEpoch
        val token = token() ?: return@withLock
        emptyRefused = false
        _state.value = _state.value.copy(busy = true, message = if (force) text(R.string.iptv_status_backing_up) else null)
        val result = runCatching {
            if (prefs.accountEpoch != epoch) return@runCatching false
            var data = prefs.exportForSync(profileId)
            val removedHere = prefs.removedSourceIds(profileId)
            val hash0 = sha(data.toString())
            if (!force && hash0 == store.getString(KEY_LAST_HASH, null)) return@runCatching false
            remoteCopyStrict(token)?.let { remote ->
                val remoteData = remote.optJSONObject("data")
                val base = readBase()
                if (remoteData != null && remoteData.toString() != base?.toString()) {
                    val report = com.nuvio.tv.livetv.data.AddonMergeReport()
                    val merged = merger.merge(base, local = data, remote = remoteData, localWinsWithoutBase = true, removedHere = removedHere, report = report, syncProfileId = profileId)
                    if (prefs.accountEpoch != epoch) return@runCatching false
                    merger.noteDuplicatesRemoved(report)
                    if (merged.toString() != data.toString()) applyLocallyAtEpoch(merged, epoch)
                    if (prefs.accountEpoch != epoch) return@runCatching false
                    data = merged
                }
            }
            if (prefs.accountEpoch != epoch) return@runCatching false
            if (!prefs.syncHasSources(data)) {
                if (force) emptyRefused = true
                return@runCatching false
            }
            val hash = sha(data.toString())
            val now = System.currentTimeMillis()
            val body = JSONObject()
                .put("format", 1)
                .put("profile", profileId)
                .put("savedAt", now)
                .put("deviceId", deviceId)
                .put("device", Build.MODEL ?: "TV")
                .put("data", data)
                .toString()
            val fileId = fileId(token)
            if (fileId == null) {
                val meta = JSONObject().put("name", fileName())
                if (isAppDataMode) meta.put("parents", JSONArray().put("appDataFolder"))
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
            store.edit().putString(KEY_LAST_HASH, hash).putLong(KEY_LAST_SYNC, now).apply()
            writeBase(data)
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

    private suspend fun pull(force: Boolean, onlyIfExists: Boolean = false): Boolean = mutex.withLock {
        val epoch = prefs.accountEpoch
        val token = token() ?: return@withLock false
        _state.value = _state.value.copy(busy = true, message = if (force && !onlyIfExists) text(R.string.iptv_status_restoring) else null)
        val result = runCatching {
            val fileId = fileId(token) ?: return@runCatching null
            val json = JSONObject(
                execute(
                    Request.Builder()
                        .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                        .header("Authorization", "Bearer $token")
                        .get()
                        .build()
                )
            )
            val fromThisTv = json.optString("deviceId") == deviceId
            val remoteData = json.optJSONObject("data") ?: return@runCatching false
            val base = readBase()
            if (!force && (fromThisTv || remoteData.toString() == base?.toString())) return@runCatching false
            if (!prefs.syncHasSources(remoteData)) return@runCatching null
            val report = com.nuvio.tv.livetv.data.AddonMergeReport()
            val data = if (force) remoteData
            else merger.merge(
                base,
                local = prefs.exportForSync(profileId),
                remote = remoteData,
                localWinsWithoutBase = false,
                removedHere = prefs.removedSourceIds(profileId),
                report = report,
                syncProfileId = profileId
            )
            if (prefs.accountEpoch != epoch) return@runCatching false
            merger.noteDuplicatesRemoved(report)
            applyLocallyAtEpoch(data, epoch)
            if (prefs.accountEpoch != epoch) return@runCatching false
            store.edit()
                .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
                .putString(KEY_LAST_HASH, sha(remoteData.toString()))
                .apply()
            writeBase(remoteData)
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

    override suspend fun applyLocally(data: JSONObject) = applyLocallyAtEpoch(data, prefs.accountEpoch)

    /** Applies [data] only if sign-out hasn't cleared the setup since [epoch] was captured. */
    internal suspend fun applyLocallyAtEpoch(data: JSONObject, epoch: Long) {
        applying = true
        appliedAtMs = System.currentTimeMillis()
        try {
            if (prefs.accountEpoch != epoch) return
            val before = prefs.exportForSync(profileId)
            val changed = prefs.importFromSync(data, profileId, expectedEpoch = epoch)
            if (prefs.accountEpoch != epoch) return
            val after = prefs.exportForSync(profileId)
            val keys = (before.keys().asSequence() + after.keys().asSequence()).toSet()
                .filter { k -> before.opt(k)?.toString() != after.opt(k)?.toString() }
            if (keys.isEmpty() && changed.isEmpty()) return
            if (isActive()) {
                repository.reloadAfterSync(changed)
                delay(500)
            }
        } finally {
            applying = false
            appliedAtMs = System.currentTimeMillis()
        }
    }

    override suspend fun backupInfo(): LiveTvDriveSync.BackupInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val token = token() ?: return@runCatching null
            remoteCopy(token)?.let { json ->
                LiveTvDriveSync.BackupInfo(
                    json.optLong("savedAt"),
                    json.optString("device").ifBlank { "another TV" },
                    json.optString("deviceId") == deviceId
                )
            }
        }.getOrNull()
    }

    /**
     * The Drive copy, or null when this profile has no backup yet. A failed read throws so an
     * upload never overwrites the saved copy with a merge it could not make.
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

    private suspend fun remoteCopy(token: String): JSONObject? =
        runCatching { remoteCopyStrict(token) }.getOrNull()

    private fun baseFile() = java.io.File(context.filesDir, "livetv_drive_base_p$profileId.json")

    private fun readBase(): JSONObject? =
        runCatching { JSONObject(com.nuvio.vpn.android.VpnBackup.openCache(baseFile().readText())) }.getOrNull()

    private fun writeBase(data: JSONObject) {
        runCatching { baseFile().writeText(com.nuvio.vpn.android.VpnBackup.sealCache(data.toString())) }
    }

    // ------------------------------------------------------------------ Google plumbing

    private suspend fun token(): String? {
        val refresh = refreshToken() ?: return null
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
            val autoSync = _state.value.autoSync
            tokens.write(profileId, null)
            store.edit().putBoolean(KEY_AUTO, autoSync).apply()
            _state.value = _state.value.copy(connected = false, autoSync = autoSync, message = text(R.string.iptv_status_drive_access_removed))
            onConnectionChanged()
            return null
        }
        val access = res.optString("access_token").ifBlank { return null }
        accessToken = access
        accessTokenExpiresAt = System.currentTimeMillis() + res.optLong("expires_in", 3600) * 1000
        return access
    }

    private fun fileName() = "Nuvio Live TV backup (profile $profileId).json"

    private suspend fun fileId(token: String): String? {
        store.getString(KEY_FILE_ID, null)?.let { return it }
        val text = execute(
            Request.Builder()
                .url(
                    "https://www.googleapis.com/drive/v3/files?spaces=${if (isAppDataMode) "appDataFolder" else "drive"}" +
                        "&q=" + java.net.URLEncoder.encode("name='${fileName()}' and trashed=false", "UTF-8").replace("+", "%20") +
                        "&fields=files(id)"
                )
                .header("Authorization", "Bearer $token")
                .get()
                .build()
        )
        val id = JSONObject(text).optJSONArray("files")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() } ?: return null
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
        const val TAG = "ProfileDriveSync"
        const val MODE_APPDATA = "appdata"
        const val MODE_FILE = "file"
        val SCOPE_ATTEMPTS = listOf(
            "openid email https://www.googleapis.com/auth/drive.appdata" to MODE_APPDATA,
            "https://www.googleapis.com/auth/drive.appdata" to MODE_APPDATA,
            "https://www.googleapis.com/auth/drive.file" to MODE_FILE
        )
        val JSON = "application/json; charset=UTF-8".toMediaType()
        const val KEY_EMAIL = "email"
        const val KEY_AUTO = "auto_sync"
        const val KEY_FILE_ID = "file_id"
        const val KEY_LAST_HASH = "last_hash"
        const val KEY_LAST_SYNC = "last_sync"
        const val KEY_LOCAL_CHANGED_AT = "local_changed_at"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_MODE = "mode"
    }
}
