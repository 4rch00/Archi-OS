package com.nuvio.app.music

import com.nuvio.app.core.drive.DriveHttpResponse
import com.nuvio.app.core.drive.GoogleDriveClient
import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.core.drive.driveLong
import com.nuvio.app.core.drive.driveString
import com.nuvio.app.core.drive.parseDriveJsonObject
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.musicIoDispatcher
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

/**
 * Copies local music into the user's Google Drive, the iOS counterpart of Android's
 * `MusicDriveUploader`.
 *
 * Uses the same "TVs and limited input devices" OAuth client as the Live TV settings backup
 * (`MusicBuildConfig.GOOGLE_DRIVE_CLIENT_ID`/`GOOGLE_DRIVE_CLIENT_SECRET`): the TV shows a code,
 * the user approves on their phone, and the app creates a "Nuvio Music" folder in their own
 * Drive. The `drive.file` scope means the app can only see files it created. Tokens and the
 * folder id live in NSUserDefaults (namespace `nuvio_music_drive`, the same keys Android keeps in
 * its SharedPreferences file); local tracks uploaded are the audio files in the app's Documents
 * folder ([LocalMusicRepository.tracks]).
 */
actual object MusicDriveUploader {
    private const val TAG = "MusicDrive"
    private const val PREFS = "nuvio_music_drive"
    private const val KEY_REFRESH = "refresh_token"
    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_EMAIL = "email"
    private const val KEY_FOLDER = "folder_id"
    private const val KEY_UPLOADED = "uploaded"
    private const val SCOPE = "openid email https://www.googleapis.com/auth/drive.file"
    private const val FOLDER_NAME = "Nuvio Music"

    private val lock = SynchronizedObject()
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val store = createDriveKeyValueStore(PREFS)
    private val oauth = GoogleDriveClient(
        MusicBuildConfig.GOOGLE_DRIVE_CLIENT_ID,
        MusicBuildConfig.GOOGLE_DRIVE_CLIENT_SECRET,
    )

    private val _state = MutableStateFlow(MusicDriveState())
    actual val state: StateFlow<MusicDriveState> = _state.asStateFlow()

    private var initialized = false
    private var accessToken: String? = null
    private var accessTokenExpiresAt = 0L
    private var signInJob: Job? = null
    private var uploadJob: Job? = null

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    actual fun init() {
        synchronized(lock) {
            if (initialized) return@synchronized
            initialized = true
            // A new OAuth client invalidates old tokens and can't see old folders/files: reconnect once.
            val clientId = MusicBuildConfig.GOOGLE_DRIVE_CLIENT_ID
            if (store.getString(KEY_CLIENT_ID) != clientId) {
                store.remove(KEY_REFRESH)
                store.remove(KEY_EMAIL)
                store.remove(KEY_FOLDER)
                store.remove(KEY_UPLOADED)
                store.putString(KEY_CLIENT_ID, clientId)
            }
            val refresh = store.getString(KEY_REFRESH)
            val folderId = store.getString(KEY_FOLDER)
            _state.value = MusicDriveState(
                connected = !refresh.isNullOrBlank(),
                email = store.getString(KEY_EMAIL),
                folderUrl = folderId?.let { "https://drive.google.com/drive/folders/$it" },
            )
        }
    }

    actual fun connect() {
        init()
        if (_state.value.busy) return
        synchronized(lock) {
            signInJob?.cancel()
            signInJob = scope.launch { runConnect() }
        }
    }

    private suspend fun runConnect() {
        _state.value = _state.value.copy(busy = true, message = null, signIn = null)
        val codesAttempt = runCatching { oauth.requestDeviceCode(SCOPE) }
        val codesFailure = codesAttempt.exceptionOrNull()
        if (codesFailure is CancellationException) throw codesFailure
        val codes = codesAttempt.getOrNull()
        if (codes == null) {
            _state.value = _state.value.copy(
                busy = false,
                message = getString(Res.string.music_drive_couldnt_reach_google),
            )
            return
        }
        val deviceCode = codes.driveString("device_code")
        val userCode = codes.driveString("user_code")
        if (deviceCode.isBlank() || userCode.isBlank()) {
            _state.value = _state.value.copy(
                busy = false,
                message = codes.driveString("error_description")
                    .ifBlank { getString(Res.string.music_drive_sign_in_not_started) },
            )
            return
        }
        val verification = codes.driveString("verification_url").ifBlank { "https://www.google.com/device" }
        val prompt = MusicDriveSignIn(
            userCode = userCode,
            url = verification,
            qrUrl = "$verification?user_code=$userCode",
        )
        var interval = codes.driveLong("interval", 5L).coerceAtLeast(2L)
        val expiresAt = nowMs() + codes.driveLong("expires_in", 1800L) * 1000L
        _state.value = _state.value.copy(busy = false, signIn = prompt)

        while (nowMs() < expiresAt) {
            delay(interval * 1000L)
            val attempt = runCatching { oauth.pollDeviceToken(deviceCode) }
            val failure = attempt.exceptionOrNull()
            if (failure is CancellationException) throw failure
            val token = attempt.getOrNull() ?: continue
            when (val error = token.driveString("error")) {
                "" -> {
                    onSignedIn(token)
                    return
                }
                "authorization_pending" -> Unit
                "slow_down" -> interval += 2L
                "access_denied" -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        signIn = null,
                        message = getString(Res.string.music_drive_access_declined),
                    )
                    return
                }
                "expired_token" -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        signIn = null,
                        message = getString(Res.string.music_drive_code_expired),
                    )
                    return
                }
                else -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        signIn = null,
                        message = token.driveString("error_description")
                            .ifBlank { getString(Res.string.music_drive_sign_in_failed, error) },
                    )
                    return
                }
            }
        }
        _state.value = _state.value.copy(
            busy = false,
            signIn = null,
            message = getString(Res.string.music_drive_code_expired),
        )
    }

    actual fun cancelSignIn() {
        synchronized(lock) {
            signInJob?.cancel()
            signInJob = null
        }
        _state.value = _state.value.copy(busy = false, signIn = null)
    }

    actual fun disconnect() {
        val refresh = synchronized(lock) {
            signInJob?.cancel()
            signInJob = null
            uploadJob?.cancel()
            uploadJob = null
            val token = store.getString(KEY_REFRESH)
            store.clear()
            accessToken = null
            accessTokenExpiresAt = 0L
            _state.value = MusicDriveState()
            token
        }
        if (refresh != null) {
            scope.launch { oauth.revokeToken(refresh) }
        }
    }

    actual fun uploadAll() {
        init()
        if (_state.value.busy) return
        if (!_state.value.connected) {
            scope.launch {
                val message = getString(Res.string.music_drive_connect_first)
                if (!_state.value.connected && !_state.value.busy) {
                    _state.value = _state.value.copy(message = message)
                }
            }
            return
        }
        val tracks = LocalMusicRepository.tracks.value
        if (tracks.isEmpty()) {
            scope.launch {
                val message = getString(Res.string.music_drive_no_local_music)
                if (_state.value.connected && !_state.value.busy) {
                    _state.value = _state.value.copy(message = message)
                }
            }
            return
        }
        synchronized(lock) {
            if (uploadJob?.isActive == true) return@synchronized
            uploadJob = scope.launch { runUploadAll(tracks) }
        }
    }

    private suspend fun runUploadAll(tracks: List<Song>) {
        _state.value = _state.value.copy(
            busy = true,
            message = null,
            uploaded = 0,
            total = tracks.size,
        )
        val token = token()
        if (token == null) {
            _state.value = _state.value.copy(
                busy = false,
                message = getString(Res.string.music_drive_access_expired),
            )
            return
        }
        val folderAttempt = runCatching { ensureFolder(token) }
        val folderFailure = folderAttempt.exceptionOrNull()
        if (folderFailure is CancellationException) throw folderFailure
        val folderId = folderAttempt.getOrElse {
            _state.value = _state.value.copy(
                busy = false,
                message = getString(Res.string.music_drive_folder_failed),
            )
            return
        }
        val uploadedMap = loadUploaded()
        var done = 0
        var skipped = 0
        var failed = 0
        for (track in tracks) {
            val key = track.localUri ?: track.localPath ?: continue
            if (uploadedMap.containsKey(key)) {
                skipped++
                done++
                _state.value = _state.value.copy(uploaded = done)
                continue
            }
            val attempt = runCatching {
                val fileId = uploadTrack(token, folderId, track)
                uploadedMap[key] = JsonPrimitive(fileId)
                saveUploaded(uploadedMap)
                true
            }
            val failure = attempt.exceptionOrNull()
            if (failure is CancellationException) throw failure
            val ok = attempt.getOrNull() == true
            if (!ok) InAppLogger.warn(TAG, "Upload failed for ${track.title}: ${failure?.message}")
            if (ok) done++ else failed++
            _state.value = _state.value.copy(uploaded = done)
        }
        _state.value = _state.value.copy(
            busy = false,
            uploaded = done,
            total = tracks.size,
            message = when {
                failed > 0 -> "Uploaded ${done - skipped} tracks; $failed failed."
                skipped > 0 -> "Everything is already in Drive ($skipped already there)."
                else -> "Uploaded $done tracks to Google Drive."
            },
        )
    }

    private suspend fun onSignedIn(token: JsonObject) {
        val refresh = token.driveString("refresh_token").takeIf { it.isNotBlank() }
        if (refresh == null) {
            _state.value = _state.value.copy(
                busy = false,
                signIn = null,
                message = getString(Res.string.music_drive_no_refresh_token),
            )
            return
        }
        accessToken = token.driveString("access_token").takeIf { it.isNotBlank() }
        accessTokenExpiresAt = nowMs() + token.driveLong("expires_in", 3600L) * 1000L
        val email = oauth.emailFromIdToken(token.driveString("id_token"))
        store.putString(KEY_CLIENT_ID, MusicBuildConfig.GOOGLE_DRIVE_CLIENT_ID)
        store.putString(KEY_REFRESH, refresh)
        if (email != null) store.putString(KEY_EMAIL, email) else store.remove(KEY_EMAIL)
        _state.value = _state.value.copy(
            connected = true,
            email = email,
            busy = false,
            signIn = null,
            message = getString(Res.string.music_drive_connected),
        )
    }

    private suspend fun token(): String? {
        val refresh = store.getString(KEY_REFRESH) ?: return null
        accessToken?.let {
            if (nowMs() < accessTokenExpiresAt - 60_000L) return it
        }
        val attempt = runCatching { oauth.refreshToken(refresh) }
        val failure = attempt.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) {
            _state.value = _state.value.copy(message = getString(Res.string.music_drive_couldnt_reach))
            return null
        }
        val result = attempt.getOrThrow()
        if (result.driveString("error") == "invalid_grant") {
            store.remove(KEY_REFRESH)
            _state.value = _state.value.copy(
                connected = false,
                email = null,
                message = getString(Res.string.music_drive_access_removed),
            )
            return null
        }
        val access = result.driveString("access_token").takeIf { it.isNotBlank() } ?: return null
        accessToken = access
        accessTokenExpiresAt = nowMs() + result.driveLong("expires_in", 3600L) * 1000L
        return access
    }

    private suspend fun ensureFolder(token: String): String {
        store.getString(KEY_FOLDER)?.takeIf { it.isNotBlank() }?.let { return it }
        val metadata = buildJsonObject {
            put("name", FOLDER_NAME)
            put("mimeType", "application/vnd.google-apps.folder")
        }.toString()
        val response = oauth.postJson("https://www.googleapis.com/drive/v3/files?fields=id", token, metadata)
        val body = checkSuccess(response)
        val id = parseDriveJsonObject(body)?.driveString("id").orEmpty()
        if (id.isBlank()) error("no folder id")
        store.putString(KEY_FOLDER, id)
        _state.value = _state.value.copy(folderUrl = "https://drive.google.com/drive/folders/$id")
        return id
    }

    private suspend fun uploadTrack(token: String, folderId: String, track: Song): String {
        val mime = mimeTypeFor(track)
        val name = downloadName(track)
        val bytes = withContext(musicIoDispatcher) { readTrackBytes(track) }
        val metadata = buildJsonObject {
            put("name", name)
            put("mimeType", mime)
            put("parents", buildJsonArray { add(JsonPrimitive(folderId)) })
        }.toString()
        val init = oauth.postJsonWithHeaders(
            url = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id",
            accessToken = token,
            json = metadata,
            headers = mapOf(
                "X-Upload-Content-Type" to mime,
                "X-Upload-Content-Length" to bytes.size.toString(),
            ),
        )
        checkSuccess(init)
        val location = init.location?.takeIf { it.isNotBlank() } ?: error("no upload URL")
        val uploaded = oauth.putBytes(location, bytes, mime)
        val text = checkSuccess(uploaded)
        val id = parseDriveJsonObject(text)?.driveString("id").orEmpty()
        if (id.isBlank()) error("no file id")
        return id
    }

    private fun checkSuccess(response: DriveHttpResponse): String {
        if (!response.isSuccessful) error("HTTP ${response.status} ${response.body.take(160)}")
        return response.body
    }

    private fun readTrackBytes(track: Song): ByteArray {
        val path = track.localPath?.takeIf { it.isNotBlank() }
            ?: track.localUri?.removePrefix("file://")?.takeIf { it.isNotBlank() }
            ?: error("can't open file")
        return LiveTvPlatform.readBytesFile(path) ?: error("can't open file")
    }

    private fun mimeTypeFor(track: Song): String {
        val extension = track.localPath
            ?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: track.localUri
                ?.substringBefore('?')
                ?.substringAfterLast('.', "")
                ?.lowercase()
                .orEmpty()
        return when (extension) {
            "mp3" -> "audio/mpeg"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "aif", "aiff" -> "audio/aiff"
            "ogg", "oga", "opus" -> "audio/ogg"
            else -> "audio/mpeg"
        }
    }

    private fun downloadName(track: Song): String {
        val safe = track.title
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { "track" }
        val extension = track.localPath
            ?.substringAfterLast('.', "")
            ?.takeIf { it.length in 1..5 }
            ?: "mp3"
        return "$safe.$extension"
    }

    private fun loadUploaded(): LinkedHashMap<String, JsonElement> {
        val out = LinkedHashMap<String, JsonElement>()
        val raw = store.getString(KEY_UPLOADED) ?: return out
        val obj = parseDriveJsonObject(raw) ?: return out
        obj.forEach { (key, value) ->
            if (value is JsonPrimitive) out[key] = value
        }
        return out
    }

    private fun saveUploaded(uploaded: Map<String, JsonElement>) {
        store.putString(KEY_UPLOADED, JsonObject(uploaded).toString())
    }
}
