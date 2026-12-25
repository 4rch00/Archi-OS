package com.nuvio.app.livetv.sync

import com.nuvio.app.core.drive.DriveHttpResponse
import com.nuvio.app.core.drive.GoogleDriveClient
import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.core.drive.driveDeviceName
import com.nuvio.app.core.drive.driveJson
import com.nuvio.app.core.drive.driveLong
import com.nuvio.app.core.drive.driveString
import com.nuvio.app.core.drive.parseDriveJsonObject
import com.nuvio.app.core.drive.randomDriveUuid
import com.nuvio.app.core.drive.urlEncodeComponent
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.data.AddonMergeReport
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.music.MusicSyncBridge
import com.nuvio.app.music.engine.data.musicIoDispatcher
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

/** What the settings screen shows. */
data class DriveSyncState(
    val available: Boolean = false,
    val connected: Boolean = false,
    val email: String? = null,
    val autoSync: Boolean = false,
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
 *
 * Shared by Android and iOS. Tokens/settings live in platform storage ([createDriveKeyValueStore])
 * under the same Android SharedPreferences file and keys earlier builds used; the base copy is
 * `livetv_drive_base.json` in the app's files directory.
 */
class LiveTvDriveSync(
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository,
    /**
     * Optional platform import hook: writes [JsonObject] into this device's preferences and returns
     * the playlist ids whose address or login changed. Defaults to [LiveTvPreferences.importFromSyncJson].
     * iOS uses it for the extra restore cleanup (scheduler, PIN unlocks, On Demand refresh).
     */
    private val applyImport: (suspend (JsonObject) -> Set<String>)? = null,
    /** Optional work to run right after the repository starts reloading from an applied copy. */
    private val afterReload: (suspend (Set<String>) -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val store = createDriveKeyValueStore(PREFS_NAME)
    private val mutex = Mutex()
    private val clientId = DriveConfig.CLIENT_ID
    private val clientSecret = DriveConfig.CLIENT_SECRET
    private val oauth = GoogleDriveClient(clientId, clientSecret)

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<DriveSyncState> = _state.asStateFlow()

    init {
        // A new OAuth client invalidates old tokens: reconnect once instead of failing every sync.
        if (store.getString(KEY_CLIENT_ID) != clientId) {
            store.remove(KEY_REFRESH)
            store.remove(KEY_EMAIL)
            store.remove(KEY_FILE_ID)
            store.remove(KEY_LAST_HASH)
            store.remove(KEY_MODE)
            store.putString(KEY_CLIENT_ID, clientId)
            _state.value = loadState()
        }
    }

    private val startLock = SynchronizedObject()
    private val signInLock = SynchronizedObject()
    @Volatile private var started = false
    @Volatile private var signInJob: Job? = null
    @Volatile private var accessToken: String? = null
    @Volatile private var accessTokenExpiresAt = 0L
    /** True while a restored setup is being written, so it isn't backed up straight back. */
    @Volatile private var applying = false
    /** When a restore or sync last wrote this TV's setup (its own changes come after that). */
    @Volatile private var appliedAtMs = 0L
    @Volatile private var emptyRefused = false

    /** The copy in Google Drive: when it was saved, on which TV, and whether that was this one. */
    data class BackupInfo(val savedAtMs: Long, val device: String, val fromThisTv: Boolean)

    /** About the saved copy, for the restore prompt (null: none, or Drive couldn't be reached). */
    suspend fun backupInfo(): BackupInfo? = withContext(musicIoDispatcher) {
        runCatching {
            val token = token() ?: return@runCatching null
            val fileId = fileId(token) ?: return@runCatching null
            val json = parseDriveJsonObject(
                execute(oauth.get("https://www.googleapis.com/drive/v3/files/$fileId?alt=media", token))
            ) ?: return@runCatching null
            BackupInfo(
                savedAtMs = json.driveLong("savedAt"),
                device = json.driveString("device").ifBlank { "your other device" },
                fromThisTv = json.driveString("deviceId") == deviceId,
            )
        }.getOrNull()
    }

    /** When this TV's setup was last changed on this TV (0: not since this version). */
    fun localChangedAt(): Long = store.getLong(KEY_LOCAL_CHANGED_AT, 0L)

    private val deviceId: String
        get() = store.getString(KEY_DEVICE_ID) ?: randomDriveUuid().also {
            store.putString(KEY_DEVICE_ID, it)
        }

    private fun loadState() = DriveSyncState(
        available = clientId.isNotBlank() && clientSecret.isNotBlank(),
        connected = store.getString(KEY_REFRESH) != null,
        email = store.getString(KEY_EMAIL),
        autoSync = store.getBoolean(KEY_AUTO, false),
        lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L),
    )

    /** Starts automatic sync: check Drive for a newer setup, then back up local changes. */
    fun start() {
        val shouldStart = synchronized(startLock) {
            if (started) return@synchronized false
            started = true
            true
        }
        if (!shouldStart) return
        scope.launch {
            if (_state.value.connected && _state.value.autoSync) pull(force = false)
        }
        // When this TV's own setup last changed (not by a restore or sync): the restore prompt
        // warns when the saved copy is older than that.
        scope.launch {
            prefs.changes.drop(1).collect {
                val now = nowMs()
                if (!applying && now - appliedAtMs > 20_000L) store.putLong(KEY_LOCAL_CHANGED_AT, now)
            }
        }
        scope.launch {
            prefs.changes.drop(1).debounce(8_000L).collect {
                val s = _state.value
                if (s.connected && s.autoSync && !applying) push(force = false)
            }
        }
    }

    // ------------------------------------------------------------------ sign-in

    fun beginSignIn() {
        if (!_state.value.available) return
        synchronized(signInLock) { signInJob?.cancel() }
        signInJob = scope.launch {
            _state.value = _state.value.copy(busy = true, message = null, signIn = null)
            // Ask for the private app folder (plus the email, to show which account is connected).
            // If Google won't allow that set for this project, fall back step by step, ending with
            // a normal Drive file the app creates ("Nuvio Live TV backup").
            var codes: JsonObject = JsonObject(emptyMap())
            var mode = MODE_APPDATA
            for ((scopes, m) in SCOPE_ATTEMPTS) {
                val attempt = runCatching { oauth.requestDeviceCode(scopes) }
                val failure = attempt.exceptionOrNull()
                if (failure is CancellationException) throw failure
                if (failure != null) {
                    _state.value = _state.value.copy(busy = false, message = getString(Res.string.live_tv_drive_couldnt_reach_google))
                    return@launch
                }
                codes = attempt.getOrThrow()
                mode = m
                if (codes.driveString("error") != "invalid_scope") break
                InAppLogger.warn(TAG, "Scopes refused ($scopes): ${codes.driveString("error_description")}")
            }
            val deviceCode = codes.driveString("device_code")
            val userCode = codes.driveString("user_code")
            if (deviceCode.isBlank() || userCode.isBlank()) {
                _state.value = _state.value.copy(busy = false, message = oauth.googleError(codes))
                return@launch
            }
            val url = codes.driveString("verification_url").ifBlank { "https://www.google.com/device" }
            // Google's page fills the code in when it's in the link (?user_code=), so there is nothing to type.
            val qrUrl = codes.driveString("verification_uri_complete").ifBlank {
                url + (if ('?' in url) "&" else "?") + "user_code=" + urlEncodeComponent(userCode)
            }
            val expiresAt = nowMs() + codes.driveLong("expires_in", 1800L) * 1000L
            var interval = codes.driveLong("interval", 5L).coerceAtLeast(5L)
            _state.value = _state.value.copy(busy = false, signIn = SignInPrompt(userCode, url, qrUrl, expiresAt))

            while (nowMs() < expiresAt) {
                delay(interval * 1000L)
                val attempt = runCatching { oauth.pollDeviceToken(deviceCode) }
                val failure = attempt.exceptionOrNull()
                if (failure is CancellationException) throw failure
                val token = attempt.getOrNull() ?: continue
                when (token.driveString("error")) {
                    "" -> {
                        store.putString(KEY_MODE, mode)
                        onSignedIn(token)
                        return@launch
                    }
                    "authorization_pending" -> Unit
                    "slow_down" -> interval += 5L
                    "access_denied" -> {
                        _state.value = _state.value.copy(signIn = null, message = getString(Res.string.live_tv_drive_sign_in_declined))
                        return@launch
                    }
                    else -> {
                        _state.value = _state.value.copy(signIn = null, message = oauth.googleError(token))
                        return@launch
                    }
                }
            }
            _state.value = _state.value.copy(signIn = null, message = getString(Res.string.live_tv_drive_code_expired))
        }
    }

    fun cancelSignIn() {
        synchronized(signInLock) {
            signInJob?.cancel()
            signInJob = null
        }
        _state.value = _state.value.copy(signIn = null, busy = false)
    }

    private suspend fun onSignedIn(token: JsonObject) {
        val refresh = token.driveString("refresh_token")
        if (refresh.isBlank()) {
            _state.value = _state.value.copy(signIn = null, message = getString(Res.string.live_tv_drive_no_sign_in))
            return
        }
        accessToken = token.driveString("access_token")
        accessTokenExpiresAt = nowMs() + token.driveLong("expires_in", 3600L) * 1000L
        val email = oauth.emailFromIdToken(token.driveString("id_token"))
        store.putString(KEY_REFRESH, refresh)
        if (email != null) store.putString(KEY_EMAIL, email) else store.remove(KEY_EMAIL)
        // Connecting only connects: no automatic first backup or restore. The person chooses
        // Back up now / Restore in settings, and automatic sync stays off until they turn it on
        // unless they had already chosen it before disconnecting.
        val autoSync = store.getBoolean(KEY_AUTO, false)
        store.putBoolean(KEY_AUTO, autoSync)
        _state.value = _state.value.copy(
            connected = true,
            email = email,
            signIn = null,
            autoSync = autoSync,
            message = getString(Res.string.live_tv_drive_connected_choose),
        )
    }

    fun disconnect() {
        val refresh = store.getString(KEY_REFRESH)
        store.remove(KEY_REFRESH)
        store.remove(KEY_EMAIL)
        store.remove(KEY_FILE_ID)
        store.remove(KEY_LAST_HASH)
        store.remove(KEY_MODE)
        baseFilePath()?.let { path -> runCatching { LiveTvPlatform.deleteFile(path) } }
        accessToken = null
        _state.value = _state.value.copy(connected = false, email = null)
        scope.launch {
            val message = getString(Res.string.live_tv_drive_disconnected)
            _state.value = _state.value.copy(message = message)
            if (refresh != null) oauth.revokeToken(refresh)
        }
    }

    fun setAutoSync(enabled: Boolean) {
        store.putBoolean(KEY_AUTO, enabled)
        _state.value = _state.value.copy(autoSync = enabled)
    }

    fun backUpNow() {
        scope.launch { push(force = true) }
    }

    fun restoreNow() {
        scope.launch { pull(force = true) }
    }

    // ------------------------------------------------------------------ backup / restore

    /** Uploads this TV's setup. Skips the upload when nothing changed since the last one. */
    private suspend fun push(force: Boolean) = mutex.withLock {
        val token = token() ?: return@withLock
        emptyRefused = false
        _state.value = _state.value.copy(busy = true, message = if (force) "Backing up…" else null)
        val result = runCatching {
            var data = prefs.exportForSyncJson()
            val removedHere = prefs.removedSourceIds()
            val hash0 = sha(data.toString())
            if (!force && hash0 == store.getString(KEY_LAST_HASH)) return@runCatching false
            // Another TV saved since we last synced: combine its changes with ours first, so
            // neither TV overwrites the other (that made favorites and names flip back and forth).
            // Decided by what's in the copy, not by the TVs' clocks: a TV whose clock ran ahead
            // took the other TVs' newer copy for an older one, skipped it, and then saved over it
            // without the playlists they had added (which then vanished from every TV).
            remoteCopy(token)?.let { remote ->
                val remoteData = remote["data"] as? JsonObject
                val base = readBase()
                if (remoteData != null && (remoteData.toString() != base?.toString() || MusicSyncBridge.needsFirstRead(remoteData))) {
                    val merged = merge(base, local = data, remote = remoteData, localWinsWithoutBase = true, removedHere = removedHere)
                    if (merged.toString() != data.toString()) applyLocally(merged)
                    data = merged
                }
            }
            // No playlists and no guides here (signed out, a fresh install, everything removed):
            // never write that over the backup. Automatic sync just skips it; Back up now says why.
            if (!prefs.syncHasSourcesJson(data)) {
                if (force) emptyRefused = true
                return@runCatching false
            }
            val hash = sha(data.toString())
            val now = nowMs()
            val body = buildJsonObject {
                put("format", 1)
                put("savedAt", now)
                put("deviceId", deviceId)
                put("device", driveDeviceName())
                put("data", data)
            }.toString()
            val fileId = fileId(token)
            if (fileId == null) {
                val meta = buildJsonObject {
                    put("name", FILE_NAME)
                    if (isAppDataMode) put("parents", buildJsonArray { add(JsonPrimitive("appDataFolder")) })
                }
                val created = execute(
                    oauth.uploadMultipartRelated(
                        url = "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id",
                        accessToken = token,
                        metadataJson = meta.toString(),
                        bodyJson = body,
                    )
                )
                store.putString(KEY_FILE_ID, parseDriveJsonObject(created)?.driveString("id").orEmpty())
            } else {
                execute(
                    oauth.patchJson(
                        "https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media",
                        token,
                        body,
                    )
                )
            }
            store.putString(KEY_LAST_HASH, hash)
            store.putLong(KEY_LAST_SYNC, now)
            store.putLong(KEY_APPLIED_AT, now)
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
            },
        )
    }

    /**
     * Applies the Drive copy if it's newer than what this TV has (or always, when [force]).
     * Returns true if a copy was found and applied.
     */
    private suspend fun pull(force: Boolean, onlyIfExists: Boolean = false): Boolean = mutex.withLock {
        val token = token() ?: return@withLock false
        _state.value = _state.value.copy(
            busy = true,
            message = if (force && !onlyIfExists) getString(Res.string.live_tv_drive_restoring) else null,
        )
        val result: Result<Boolean?> = runCatching {
            val fileId = fileId(token) ?: return@runCatching null
            val text = execute(oauth.get("https://www.googleapis.com/drive/v3/files/$fileId?alt=media", token))
            val json = parseDriveJsonObject(text) ?: error("Expected a JSON object")
            val savedAt = json.driveLong("savedAt")
            val fromThisTv = json.driveString("deviceId") == deviceId
            val remoteData = json["data"] as? JsonObject ?: return@runCatching false
            // Nothing new: saved by this TV, or the same as what this TV last synced. (Not judged
            // by the time it was saved: TVs' clocks differ, and a newer copy was skipped.)
            val base = readBase()
            if (!force && (fromThisTv || remoteData.toString() == base?.toString()) &&
                !MusicSyncBridge.needsFirstRead(remoteData)
            ) return@runCatching false
            // A saved copy with no playlists or guides (made by an older version after signing
            // out): never let it empty this TV. Treated as no backup at all.
            if (!prefs.syncHasSourcesJson(remoteData)) return@runCatching null
            // "Restore" replaces this TV's setup; automatic sync keeps changes made on this TV
            // since the last sync and takes everything else from the other TV.
            val data = if (force) remoteData
            else merge(base, local = prefs.exportForSyncJson(), remote = remoteData, localWinsWithoutBase = false, removedHere = prefs.removedSourceIds())
            applyLocally(data)
            store.putLong(KEY_APPLIED_AT, savedAt)
            store.putLong(KEY_LAST_SYNC, nowMs())
            store.putString(KEY_LAST_HASH, sha(remoteData.toString()))
            writeBase(remoteData)
            // Our own changes were kept on top: send the combined setup back up.
            if (data.toString() != remoteData.toString()) {
                scope.launch {
                    delay(2_000L)
                    push(force = false)
                }
            }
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
            },
        )
        applied
    }

    // ------------------------------------------------------------------ applying

    internal suspend fun applyLocally(data: JsonObject) {
        applying = true
        appliedAtMs = nowMs()
        try {
            val before = prefs.exportForSyncJson()
            val changed = applyImport?.invoke(data) ?: prefs.importFromSyncJson(data)
            val after = prefs.exportForSyncJson()
            // What really changed here. Nothing: no reload at all (it used to reload Live TV,
            // reading the guide again, on every sync, often twice at start-up).
            val keys = (before.keys.asSequence() + after.keys.asSequence()).toSet()
                .filter { k ->
                    k !in MusicSyncBridge.keys &&
                        before[k]?.toString() != after[k]?.toString()
                }
            if (keys.isEmpty() && changed.isEmpty()) {
                LiveTvLoadReport.add("Sync: other TV's setup is the same as this one; nothing to reload")
                return
            }
            LiveTvLoadReport.add("Sync: applied changes from your other TV (${keys.take(6).joinToString()}${if (keys.size > 6) "…" else ""})")
            // Download any playlists or guides this TV doesn't have yet, playlists whose address
            // or login changed on the other TV, and rebuild the guide.
            repository.reloadAfterSync(changed)
            afterReload?.invoke(changed)
            delay(500L)
        } finally {
            applying = false
            appliedAtMs = nowMs()
        }
    }

    /** The Drive copy, or null if there isn't one or it can't be read. */
    private suspend fun remoteCopy(token: String): JsonObject? = runCatching {
        val fileId = fileId(token) ?: return@runCatching null
        val text = execute(oauth.get("https://www.googleapis.com/drive/v3/files/$fileId?alt=media", token))
        parseDriveJsonObject(text) ?: error("Expected a JSON object")
    }.getOrNull()

    /**
     * Combines two setups setting by setting: whatever this TV changed since the last sync
     * ([base]) is kept, everything else comes from the other TV. Without a base, [localWinsWithoutBase]
     * decides. Afterwards the add-on list on/off rule is applied (see [mergeLiveTvSetups]);
     * duplicate add-on lists taken out are noted in [report].
     */
    internal fun merge(
        base: JsonObject?,
        local: JsonObject,
        remote: JsonObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: AddonMergeReport? = null,
    ): JsonObject = mergeLiveTvSetups(base, local, remote, localWinsWithoutBase, removedHere, report)

    private fun baseFilePath(): String? =
        LiveTvPlatform.filesDirPath()?.let { "$it/$BASE_FILE_NAME" }

    private fun readBase(): JsonObject? {
        val path = baseFilePath() ?: return null
        return runCatching {
            val text = LiveTvPlatform.readTextFile(path) ?: return@runCatching null
            driveJson.parseToJsonElement(text) as? JsonObject
        }.getOrNull()
    }

    private fun writeBase(data: JsonObject) {
        val path = baseFilePath() ?: return
        runCatching { LiveTvPlatform.writeTextFile(path, data.toString()) }
    }

    // ------------------------------------------------------------------ Google plumbing

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    /** A valid access token, refreshed when needed. Null (and disconnected) if sign-in was revoked. */
    private suspend fun token(): String? {
        val refresh = store.getString(KEY_REFRESH) ?: return null
        accessToken?.let { if (nowMs() < accessTokenExpiresAt - 60_000L) return it }
        val attempt = runCatching { oauth.refreshToken(refresh) }
        val failure = attempt.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) {
            val why = networkReason(failure)
            _state.value = _state.value.copy(message = getString(Res.string.live_tv_drive_couldnt_reach_drive, why))
            return null
        }
        val res = attempt.getOrThrow()
        if (res.driveString("error") == "invalid_grant") {
            store.remove(KEY_REFRESH)
            _state.value = _state.value.copy(connected = false, message = getString(Res.string.live_tv_drive_access_removed))
            return null
        }
        val access = res.driveString("access_token").ifBlank { return null }
        accessToken = access
        accessTokenExpiresAt = nowMs() + res.driveLong("expires_in", 3600L) * 1000L
        return access
    }

    private suspend fun networkReason(e: Throwable): String {
        val text = "${e::class.simpleName.orEmpty()} ${e.message.orEmpty()}"
        return when {
            e is HttpRequestTimeoutException ||
                text.contains("timeout", ignoreCase = true) ||
                text.contains("timed out", ignoreCase = true) -> getString(Res.string.live_tv_drive_why_timeout)
            text.contains("UnknownHost", ignoreCase = true) ||
                text.contains("resolve", ignoreCase = true) ||
                text.contains("nodename nor servname", ignoreCase = true) ||
                text.contains("hostname could not be found", ignoreCase = true) -> getString(Res.string.live_tv_drive_why_host)
            text.contains("SSL", ignoreCase = true) ||
                text.contains("TLS", ignoreCase = true) ||
                text.contains("certificate", ignoreCase = true) ||
                text.contains("secure connection", ignoreCase = true) -> getString(Res.string.live_tv_drive_why_ssl)
            text.contains("ConnectException", ignoreCase = true) ||
                text.contains("Connection refused", ignoreCase = true) ||
                text.contains("Could not connect", ignoreCase = true) ||
                text.contains("connect to host", ignoreCase = true) -> getString(Res.string.live_tv_drive_why_connect)
            else -> e::class.simpleName ?: "network error"
        }
    }

    /** The backup file's id in the app data folder, or null if there isn't one yet. */
    private suspend fun fileId(token: String): String? {
        store.getString(KEY_FILE_ID)?.let { return it }
        val spaces = if (isAppDataMode) "appDataFolder" else "drive"
        val query = urlEncodeComponent("name='$FILE_NAME' and trashed=false")
        val text = execute(
            oauth.get(
                "https://www.googleapis.com/drive/v3/files?spaces=$spaces&q=$query&fields=files(id)",
                token,
            )
        )
        val files = parseDriveJsonObject(text)?.get("files") as? JsonArray
        val id = (files?.firstOrNull() as? JsonObject)?.driveString("id")?.takeIf { it.isNotBlank() } ?: return null
        store.putString(KEY_FILE_ID, id)
        return id
    }

    private val isAppDataMode: Boolean
        get() = (store.getString(KEY_MODE) ?: MODE_APPDATA) == MODE_APPDATA

    private suspend fun execute(response: DriveHttpResponse): String {
        if (response.status == 404) store.remove(KEY_FILE_ID)
        if (!response.isSuccessful) error("HTTP ${response.status}")
        return response.body
    }

    private fun sha(s: String): String = LiveTvPlatform.sha256Hex(s.encodeToByteArray())

    private companion object {
        const val TAG = "LiveTvDriveSync"
        const val PREFS_NAME = "livetv_drive_sync"
        const val BASE_FILE_NAME = "livetv_drive_base.json"
        const val MODE_APPDATA = "appdata"
        const val MODE_FILE = "file"
        /** Tried in order until Google accepts one. */
        val SCOPE_ATTEMPTS = listOf(
            "openid email https://www.googleapis.com/auth/drive.appdata" to MODE_APPDATA,
            "https://www.googleapis.com/auth/drive.appdata" to MODE_APPDATA,
            "https://www.googleapis.com/auth/drive.file" to MODE_FILE
        )
        const val FILE_NAME = "Nuvio Live TV backup.json"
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
