package com.nuvio.app.livetv.sync

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.livetv.data.AddonMergeReport
import com.nuvio.app.livetv.data.LiveTvPreferences
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.model.LiveTvLoadReport
import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.music.MusicSyncBridge
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.music.musicRandomId
import io.github.jan.supabase.auth.auth
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

/** What the settings screen shows for Setup Sync. */
data class CloudSyncState(
    /** Only on the official Nuvio server: that is the sign-in the sync service checks. */
    val available: Boolean = false,
    val signedIn: Boolean = false,
    val email: String? = null,
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val lastSyncMs: Long = 0L,
    /** A first-time question waiting for the person. */
    val prompt: CloudPrompt? = null
)

enum class CloudPrompt {
    /** This device has a setup and the account has none yet. */
    BACK_UP,
    /** The account has a saved setup and this device has a different one. */
    CHOOSE
}

enum class CloudChoice { USE_SAVED, COMBINE, LATER }

private val cloudJson = Json { isLenient = true; ignoreUnknownKeys = true }

/**
 * Keeps the Live TV setup the same on every device signed in to the same Nuvio account.
 *
 * It uses the Nuvio sign-in the app already has: the access token is sent to our own small
 * service (the livetv-cloud Worker), which asks Nuvio whose token it is and keeps one saved copy
 * per account. Nothing is written to Nuvio's servers, and the token is never stored here.
 *
 * What is synced is exactly what the Google Drive backup syncs (LiveTvPreferences.exportForSyncJson),
 * combined the same way ([mergeLiveTvSetups]). A device never overwrites a copy it hasn't seen:
 * the service refuses a save made from an out-of-date copy, and the next round combines.
 *
 * Shared by Android and iOS. Settings live in platform storage ([createCloudSyncKeyValueStore])
 * under the same Android SharedPreferences file and keys earlier builds used; the base copy is
 * `livetv_cloud_base.json` in the app's files directory (Android `filesDir`, iOS Documents).
 */
class LiveTvCloudSync(
    private val prefs: LiveTvPreferences,
    private val repository: LiveTvRepository,
    /**
     * Optional platform import hook: writes [JsonObject] into this device's preferences and returns
     * the playlist ids whose address or login changed. Defaults to [LiveTvPreferences.importFromSyncJson].
     * iOS uses it for the extra cleanup (scheduler, PIN unlocks, On Demand refresh), like Google Drive sync.
     */
    private val applyImport: (suspend (JsonObject) -> Set<String>)? = null,
    /** Optional work to run right after the repository starts reloading from an applied copy. */
    private val afterReload: (suspend (Set<String>) -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val store = createCloudSyncKeyValueStore(PREFS_NAME)
    private val mutex = Mutex()
    private val http = HttpClient(createMusicHttpClientEngine()) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 30_000L
        }
    }

    private val _state = MutableStateFlow(
        CloudSyncState(available = serverAvailable(), lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L))
    )
    val state: StateFlow<CloudSyncState> = _state.asStateFlow()

    private val startLock = SynchronizedObject()
    private val deviceLock = SynchronizedObject()
    @Volatile private var started = false
    @Volatile private var userId: String? = null
    /** True while a saved setup is being written here, so it isn't saved straight back. */
    @Volatile private var applying = false
    @Volatile private var lastLookMs = 0L

    private val deviceId: String
        get() = store.getString(KEY_DEVICE_ID) ?: synchronized(deviceLock) {
            store.getString(KEY_DEVICE_ID) ?: musicRandomId().also { store.putString(KEY_DEVICE_ID, it) }
        }

    // ------------------------------------------------------------------ start

    /** Starts watching the Nuvio sign-in. Called once when the app opens. */
    fun start() {
        val shouldStart = synchronized(startLock) {
            if (started) return@synchronized false
            started = true
            true
        }
        if (!shouldStart) return
        scope.launch { AuthRepository.state.collect { onAuthState(it) } }
        // This device's Live TV settings changed: sync shortly after (not for per-device things
        // like the last channel watched, which aren't part of the setup).
        scope.launch {
            prefs.changes.drop(1).debounce(8_000L).collect {
                if (!applying && isOn()) syncIfChanged()
            }
        }
        scope.launch {
            while (isActive) {
                delay(60 * 60_000L)
                com.nuvio.app.core.sync.AppOnScreen.wait()
                if (isOn()) syncNow()
            }
        }
    }

    private suspend fun onAuthState(authState: AuthState) {
        val available = serverAvailable()
        when (authState) {
            is AuthState.Authenticated -> {
                if (authState.isAnonymous) {
                    userId = null
                    _state.value = _state.value.copy(
                        available = available, signedIn = false, email = null, enabled = false
                    )
                    return
                }
                userId = authState.userId
                val on = isEnabled(authState.userId)
                _state.value = _state.value.copy(
                    available = available, signedIn = true, email = authState.email, enabled = on
                )
                MusicSyncBridge.useNuvioAccount(authState.userId)
                if (!available) return
                mutex.withLock {
                    if (on) reconcileAndReport(authState.userId) else decideFirstTime(authState.userId)
                }
            }
            AuthState.Unauthenticated -> {
                userId = null
                // This device keeps its setup; it just stops syncing until someone signs in again.
                _state.value = _state.value.copy(
                    available = available, signedIn = false, email = null, enabled = false, message = null
                )
            }
            AuthState.Loading -> Unit
        }
    }

    // ------------------------------------------------------------------ what the settings screen does

    /**
     * The app is on screen: picks up what another device changed. Asks at most once a minute and
     * says nothing unless something new arrived.
     */
    fun syncSoon() {
        val now = nowMs()
        if (!isOn() || now - lastLookMs < 60_000L) return
        lastLookMs = now
        scope.launch {
            mutex.withLock {
                val uid = userId ?: return@withLock
                if (isEnabled(uid)) reconcileAndReport(uid)
            }
        }
    }

    fun syncNow() {
        scope.launch {
            mutex.withLock {
                val uid = userId ?: return@withLock
                if (isEnabled(uid)) reconcileAndReport(uid, doneMessage = "Up to date.")
            }
        }
    }

    /** "Turn on" in settings. */
    fun turnOn() {
        scope.launch {
            mutex.withLock {
                val uid = userId ?: return@withLock
                if (!serverAvailable()) return@withLock
                store.putBoolean(KEY_DECLINED + uid, false)
                _state.value = _state.value.copy(busy = true, message = null, prompt = null)
                val message = trySync {
                    val local = prefs.exportForSyncJson()
                    val hasLocal = prefs.syncHasSourcesJson(local)
                    val remote = fetch()
                    when {
                        remote is Remote.Found && usable(remote.data) -> {
                            val merged = merge(
                                readBase(uid), local, remote.data, localWinsWithoutBase = true,
                                removedHere = prefs.removedSourceIds()
                            )
                            if (merged.toString() != local.toString()) apply(merged)
                            if (merged.toString() != remote.data.toString()) {
                                when (val result = put(remote.revision, merged)) {
                                    is Put.Saved -> Unit
                                    else -> return@trySync putText(result)
                                }
                            }
                            saved(uid, merged)
                            setEnabled(uid, true)
                            "Setup Sync is on. Combined with your saved setup."
                        }
                        hasLocal -> when (val result = put(0, local)) {
                            is Put.Saved -> {
                                saved(uid, local)
                                setEnabled(uid, true)
                                "Your Live TV setup is saved to your Nuvio account."
                            }
                            else -> putText(result)
                        }
                        else -> {
                            setEnabled(uid, true)
                            "Setup Sync is on. It will save your setup once you add a playlist."
                        }
                    }
                }.getOrElse { NETWORK_TEXT }
                _state.value = _state.value.copy(
                    busy = false, enabled = isEnabled(uid),
                    lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L), message = message, prompt = null
                )
            }
        }
    }

    /** The first-time prompt: save this device's setup, or not now. */
    fun answerBackUp(yes: Boolean) {
        val uid = userId ?: return
        _state.value = _state.value.copy(prompt = null)
        if (yes) {
            turnOn()
        } else {
            store.putBoolean(KEY_DECLINED + uid, true)
            _state.value = _state.value.copy(message = null)
        }
    }

    /** The first-time prompt when the account already has a saved setup. */
    fun answerChoose(choice: CloudChoice) {
        val uid = userId ?: return
        _state.value = _state.value.copy(prompt = null)
        when (choice) {
            CloudChoice.COMBINE -> turnOn()
            CloudChoice.LATER -> {
                store.putBoolean(KEY_DECLINED + uid, true)
                _state.value = _state.value.copy(message = null)
            }
            CloudChoice.USE_SAVED -> scope.launch {
                mutex.withLock {
                    _state.value = _state.value.copy(busy = true, message = null)
                    val message = trySync {
                        val remote = fetch()
                        if (remote !is Remote.Found || !usable(remote.data)) {
                            "Couldn't reach your saved setup. Try again."
                        } else {
                            apply(remote.data)
                            saved(uid, remote.data)
                            setEnabled(uid, true)
                            "Using your saved Live TV setup."
                        }
                    }.getOrElse { NETWORK_TEXT }
                    _state.value = _state.value.copy(
                        busy = false, enabled = isEnabled(uid),
                        lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L), message = message
                    )
                }
            }
        }
    }

    /** Stops syncing on this device. The saved copy stays in the account. */
    fun turnOff() {
        val uid = userId ?: return
        setEnabled(uid, false)
        store.putBoolean(KEY_DECLINED + uid, true)
        _state.value = _state.value.copy(enabled = false, prompt = null)
        scope.launch {
            val text = runCatching { getString(Res.string.live_tv_cloud_off_saved) }
                .getOrElse { "Off. Your saved copy stays saved." }
            _state.value = _state.value.copy(message = text)
        }
    }

    /** Removes the saved copy from the cloud and stops syncing here. This device keeps its setup. */
    fun deleteCloudCopy() {
        scope.launch {
            mutex.withLock {
                val uid = userId ?: return@withLock
                _state.value = _state.value.copy(busy = true, message = null)
                val message = trySync {
                    val reply = call("DELETE", "/v1/setup")
                    if (reply.code == 200) {
                        setEnabled(uid, false)
                        store.putBoolean(KEY_DECLINED + uid, true)
                        deleteBase()
                        "Deleted your saved Live TV setup from the cloud. This device keeps its own setup."
                    } else failText(reply.code)
                }.getOrElse { NETWORK_TEXT }
                _state.value = _state.value.copy(
                    busy = false, enabled = isEnabled(uid),
                    lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L), message = message
                )
            }
        }
    }

    /** Brings back the copy from before the last save (a safety net if a sync went wrong). */
    fun restorePrevious() {
        scope.launch {
            mutex.withLock {
                val uid = userId ?: return@withLock
                _state.value = _state.value.copy(busy = true, message = null)
                val message = trySync {
                    val reply = call("GET", "/v1/setup/previous")
                    val data = reply.json?.get("data") as? JsonObject
                    // Goes with the saved copy: without it the PUT would use 0 and get a 409.
                    val currentRevision = reply.json.intOr("currentRevision", 0)
                    when {
                        reply.code == 404 -> "There is no earlier copy yet."
                        reply.code != 200 || data == null -> failText(reply.code)
                        else -> {
                            apply(data)
                            when (val result = put(currentRevision, data)) {
                                is Put.Saved -> { saved(uid, data); "Restored the earlier copy." }
                                else -> putText(result)
                            }
                        }
                    }
                }.getOrElse { NETWORK_TEXT }
                _state.value = _state.value.copy(
                    busy = false, enabled = isEnabled(uid),
                    lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L), message = message
                )
            }
        }
    }

    // ------------------------------------------------------------------ deciding and syncing

    private fun isEnabled(uid: String) = store.getBoolean(KEY_ENABLED + uid, false)

    private fun isOn(): Boolean = userId?.let { isEnabled(it) } == true

    private fun setEnabled(uid: String, on: Boolean) {
        store.putBoolean(KEY_ENABLED + uid, on)
        if (userId == uid) _state.value = _state.value.copy(enabled = on)
    }

    /**
     * An account this device hasn't synced with yet. If it has no Live TV setup and the account
     * does, the saved setup is restored. A device with its own setup is asked once whether to
     * save it, or which of the two setups to keep.
     */
    private suspend fun decideFirstTime(uid: String) {
        // "Later" once is no "never": only somebody who switched it off here keeps it off.
        if (store.getBoolean(KEY_DECLINED + uid, false) && store.getBoolean(KEY_ENABLED + uid, true) == store.getBoolean(KEY_ENABLED + uid, false)) return
        // What belongs to another account is never mixed in by itself.
        val owner = store.getString(KEY_BASE_USER)
        val foreign = !owner.isNullOrBlank() && owner != uid
        if (foreign) com.nuvio.app.core.sync.SharedAccounts.clear()
        trySync {
            val local = prefs.exportForSyncJson()
            val hasLocal = prefs.syncHasSourcesJson(local)
            val remote = fetch()
            when {
                remote is Remote.Found && usable(remote.data) -> {
                    if (!hasLocal) {
                        apply(remote.data)
                        saved(uid, remote.data)
                        setEnabled(uid, true)
                        val restored = runCatching { getString(Res.string.live_tv_cloud_restored) }
                            .getOrElse { "Restored your Live TV setup." }
                        _state.value = _state.value.copy(
                            lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L),
                            message = restored
                        )
                    } else if (foreign) {
                        _state.value = _state.value.copy(prompt = CloudPrompt.CHOOSE)
                    } else {
                        // One account, one setup: what only this phone has is added, the account decides the rest.
                        val note = reconcile(uid)
                        setEnabled(uid, true)
                        _state.value = _state.value.copy(lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L), message = note)
                    }
                }
                remote is Remote.Failed -> Unit
                hasLocal && foreign -> _state.value = _state.value.copy(prompt = CloudPrompt.BACK_UP)
                hasLocal -> {
                    val note = reconcile(uid)
                    if (note == null) setEnabled(uid, true)
                    _state.value = _state.value.copy(lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L), message = note)
                }
                else -> setEnabled(uid, true)
            }
        }
    }

    private suspend fun syncIfChanged() {
        val hash = sha(prefs.exportForSyncJson().toString())
        if (hash == store.getString(KEY_LOCAL_HASH)) return
        mutex.withLock {
            val uid = userId ?: return@withLock
            if (isEnabled(uid)) reconcileAndReport(uid)
        }
    }

    private suspend fun reconcileAndReport(uid: String, doneMessage: String? = null) {
        _state.value = _state.value.copy(busy = true)
        val result = trySync { reconcile(uid) }
        _state.value = _state.value.copy(
            busy = false,
            lastSyncMs = store.getLong(KEY_LAST_SYNC, 0L),
            message = result.fold(onSuccess = { it ?: doneMessage }, onFailure = { NETWORK_TEXT })
        )
    }

    /**
     * One round: take the saved copy, combine it with this device's changes, apply what's new here
     * and save what's new there. Tries again if another device saved in between. Returns a message
     * to show, or null when there is nothing to say.
     */
    private suspend fun reconcile(uid: String): String? {
        repeat(3) {
            val remote = fetch()
            val local = prefs.exportForSyncJson()
            val removedHere = prefs.removedSourceIds()
            when {
                remote is Remote.Failed -> return failText(remote.code)
                remote is Remote.Found && usable(remote.data) -> {
                    // Add-on lists' on/off: the most recent change wins ("addon_enabled_by_tv" map
                    // plus each list's enabledAt). Duplicate add-on lists are taken out and noted as removed.
                    val report = AddonMergeReport()
                    val merged = merge(readBase(uid), local, remote.data, false, removedHere, report)
                    val changedHere = merged.toString() != local.toString()
                    if (changedHere) apply(merged)
                    keepReport(report)
                    val news = if (changedHere) UPDATED_TEXT else null
                    if (merged.toString() == remote.data.toString()) {
                        saved(uid, remote.data)
                        return news
                    }
                    val seen = sha(prefs.exportForSyncJson().toString())
                    when (val result = put(remote.revision, merged)) {
                        is Put.Saved -> { saved(uid, merged, removedHere, seen); return news }
                        Put.Conflict -> Unit // another device saved first: look again
                        else -> return putText(result)
                    }
                }
                else -> {
                    // Nothing usable saved: never let that empty this device; save this setup if it has one.
                    if (!prefs.syncHasSourcesJson(local)) return null
                    val savedRevision = (remote as? Remote.Found)?.revision ?: 0
                    when (val result = put(savedRevision, local)) {
                        is Put.Saved -> { saved(uid, local, removedHere, sha(local.toString())); return null }
                        Put.Conflict -> Unit
                        else -> return putText(result)
                    }
                }
            }
        }
        return "Couldn't finish syncing. Will try again."
    }

    /** Keeps what a merge found: duplicate add-on lists noted as removed. */
    private suspend fun keepReport(report: AddonMergeReport) {
        trySync { prefs.noteRemovedPlaylists(report.removed) }
    }

    private fun usable(data: JsonObject): Boolean = prefs.syncHasSourcesJson(data)

    private fun merge(
        base: JsonObject?,
        local: JsonObject,
        remote: JsonObject,
        localWinsWithoutBase: Boolean,
        removedHere: Set<String>,
        report: AddonMergeReport? = null,
    ): JsonObject = mergeLiveTvSetups(base, local, remote, localWinsWithoutBase, removedHere, report)

    /** Writes a saved setup into this device, without it being saved straight back. */
    private suspend fun apply(data: JsonObject) {
        applying = true
        try {
            val before = prefs.exportForSyncJson()
            val changed = applyImport?.invoke(data) ?: prefs.importFromSyncJson(data)
            val after = prefs.exportForSyncJson()
            // What really changed here. Nothing: no reload at all (reading the guide again on every
            // sync at start-up is wasted work when the other device's setup matches this one).
            val keys = (before.keys.asSequence() + after.keys.asSequence()).toSet()
                .filter { k ->
                    k !in MusicSyncBridge.keys &&
                        before[k]?.toString() != after[k]?.toString()
                }
            if (keys.isEmpty() && changed.isEmpty()) {
                LiveTvLoadReport.add("Sync: saved setup is the same as this one; nothing to reload")
                return
            }
            LiveTvLoadReport.add("Sync: applied changes from your Nuvio account (${keys.take(6).joinToString()}${if (keys.size > 6) "…" else ""})")
            // Download any playlists or guides this device doesn't have yet, playlists whose address
            // or login changed on the other device, and rebuild the guide.
            repository.reloadAfterSync(changed)
            afterReload?.invoke(changed)
            delay(500L)
        } finally {
            applying = false
        }
    }

    /** Remembers what both sides now agree on: the starting point for the next combine. */
    /**
     * [removed] and [seen]: what was removed and how this setup looked when it was sent. What changed
     * while sending still has to go, and a source removed meanwhile must not come back.
     */
    private suspend fun saved(uid: String, data: JsonObject, removed: Set<String>? = null, seen: String? = null) {
        val removedHere = removed ?: prefs.removedSourceIds()
        writeBase(data)
        store.putString(KEY_BASE_USER, uid)
        store.putLong(KEY_LAST_SYNC, nowMs())
        store.putString(KEY_LOCAL_HASH, seen ?: sha(prefs.exportForSyncJson().toString()))
        if (removedHere.isNotEmpty()) prefs.forgetRemovedSources(removedHere)
    }

    private fun baseFilePath(): String? =
        LiveTvPlatform.filesDirPath()?.let { "$it/$BASE_FILE_NAME" }

    private fun writeBase(data: JsonObject) {
        val path = baseFilePath() ?: return
        runCatching { LiveTvPlatform.writeTextFile(path, data.toString()) }
    }

    private fun deleteBase() {
        val path = baseFilePath() ?: return
        runCatching { LiveTvPlatform.deleteFile(path) }
    }

    /** What both sides last agreed on, but only if it was for this account. */
    private fun readBase(uid: String): JsonObject? {
        if (store.getString(KEY_BASE_USER) != uid) return null
        val path = baseFilePath() ?: return null
        return runCatching {
            val text = LiveTvPlatform.readTextFile(path) ?: return@runCatching null
            cloudJson.parseToJsonElement(text) as? JsonObject
        }.getOrNull()
    }

    // ------------------------------------------------------------------ the service

    private sealed interface Remote {
        data object None : Remote
        data class Found(val revision: Int, val data: JsonObject) : Remote
        data class Failed(val code: Int) : Remote
    }

    private sealed interface Put {
        data class Saved(val revision: Int) : Put
        data object Conflict : Put
        data object TooBig : Put
        data object Limit : Put
        data class Failed(val code: Int) : Put
    }

    private class Reply(val code: Int, val json: JsonObject?)

    private fun serverAvailable(): Boolean {
        val server = ServerConfigurationRepository.active.value
        val host = runCatching { Url(server.backendUrl).host }.getOrNull()
        return !server.isCustom &&
            host.equals("api.nuvio.tv", ignoreCase = true) &&
            CLOUD_URL.isNotBlank()
    }

    private suspend fun fetch(): Remote {
        val reply = call("GET", "/v1/setup")
        val data = reply.json?.get("data") as? JsonObject
        return when {
            reply.code == 200 && data != null ->
                Remote.Found(reply.json.intOr("revision", 0), data)
            reply.code == 404 -> Remote.None
            else -> Remote.Failed(reply.code)
        }
    }

    /** This device's name, sent with each save. */
    private val deviceName: String
        get() = cloudSyncDeviceName()

    private suspend fun put(baseRevision: Int, data: JsonObject): Put {
        val body = buildJsonObject {
            put("baseRevision", baseRevision)
            put("device", deviceName)
            put("deviceId", deviceId)
            put("data", data)
        }
        val reply = call("PUT", "/v1/setup", body)
        return when (reply.code) {
            200 -> Put.Saved(reply.json.intOr("revision", baseRevision + 1))
            409 -> Put.Conflict
            413 -> Put.TooBig
            429 -> Put.Limit
            else -> Put.Failed(reply.code)
        }
    }

    /** Calls the service with the Nuvio sign-in; if the sign-in has just expired, refreshes it once and retries. */
    private suspend fun call(httpMethod: String, path: String, body: JsonObject? = null): Reply {
        var reply = callOnce(httpMethod, path, body)
        if (reply.code == 401) {
            runCatching { SupabaseProvider.client.auth.refreshCurrentSession() }
            reply = callOnce(httpMethod, path, body)
        }
        return reply
    }

    private suspend fun callOnce(httpMethod: String, path: String, body: JsonObject?): Reply =
        withContext(musicIoDispatcher) {
            val token = SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
                ?.takeIf { it.isNotBlank() }
                ?: return@withContext Reply(401, null)
            val server = ServerConfigurationRepository.active.value
            val response = http.request(CLOUD_URL + path) {
                this.method = HttpMethod.parse(httpMethod)
                header("Authorization", "Bearer $token")
                header("apikey", server.publishableKey)
                if (body != null) {
                    setBody(TextContent(body.toString(), ContentType.Application.Json))
                }
            }
            val text = response.bodyAsText()
            Reply(
                response.status.value,
                runCatching { cloudJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            )
        }

    private fun failText(code: Int) = when (code) {
        401 -> "Sign in to Nuvio again to sync."
        else -> NETWORK_TEXT
    }

    private fun putText(result: Put) = when (result) {
        Put.Conflict -> "Your saved setup changed on another device. Try again."
        Put.TooBig -> "Your Live TV setup is too big to save to the cloud."
        Put.Limit -> "Too many saves today. Syncing continues tomorrow."
        is Put.Failed -> failText(result.code)
        is Put.Saved -> ""
    }

    private fun sha(text: String): String = LiveTvPlatform.sha256Hex(text.encodeToByteArray())

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    /** Like runCatching, but lets coroutine cancellation pass through. */
    private suspend fun <T> trySync(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    private fun JsonObject?.intOr(key: String, default: Int): Int =
        (this?.get(key) as? JsonPrimitive)?.intOrNull ?: default

    companion object {
        /** The new Cloudflare Worker + D1 service, shared with the TV app. */
        val CLOUD_URL: String = SyncBuildConfig.LIVETV_SYNC_URL
        private const val UPDATED_TEXT = "Updated from your other device."
        private const val NETWORK_TEXT = "Couldn't reach sync. Will try again."
        private const val PREFS_NAME = "livetv_cloud_sync"
        private const val BASE_FILE_NAME = "livetv_cloud_base.json"
        private const val KEY_ENABLED = "enabled_"
        private const val KEY_DECLINED = "declined_"
        private const val KEY_BASE_USER = "base_user"
        private const val KEY_LAST_SYNC = "last_sync"
        private const val KEY_LOCAL_HASH = "local_hash"
        private const val KEY_DEVICE_ID = "device_id"
    }
}
