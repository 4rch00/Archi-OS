package com.nuvio.app.youtube.account

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.features.youtube.YouTubeAccountLinkHost
import com.nuvio.app.music.engine.data.musicIoDispatcher
import com.nuvio.app.youtube.LinkedYouTubeAccount
import com.nuvio.app.youtube.YtAccount
import com.nuvio.app.youtube.YouTubeAccountState
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.coroutineContext

/**
 * Multiplatform YouTube TV account engine (used by the iOS actuals; Android keeps its own
 * MediaServiceCore-backed implementation).
 *
 * - TV device-code sign-in, polling and token refresh via [YouTubeAuthClient].
 * - Accounts / brand channels from `account/accounts_list`, persisted in [YouTubeAuthStore].
 * - The linked-account record shared with Nuvio One profile sync via `YouTubeAccountLinkHost`.
 * - Authorised TV InnerTube requests for the Music account repository.
 *
 * No tokens or device codes are ever logged.
 */
object YouTubeAccountManager {
    private const val TAG = "YouTubeAccount"
    private const val AUTO_LINK_RETRIES = 2
    private const val RECHECK_DELAY_MS = 700L
    private const val TOKEN_EXPIRY_MARGIN_MS = 60_000L
    private const val MAX_POLLS = 240
    private const val SLOW_DOWN_STEP_MS = 5_000L

    private val scope = CoroutineScope(SupervisorJob() + musicIoDispatcher)
    private val initLock = SynchronizedObject()
    private val tokenRefreshLock = Mutex()

    private val _state = MutableStateFlow(YouTubeAccountState())
    val state: StateFlow<YouTubeAccountState> = _state.asStateFlow()

    private var initialized = false
    private var refreshJob: Job? = null
    private var signInJob: Job? = null
    private var autoOpenedCode: String? = null

    private data class SessionToken(val accessToken: String, val tokenType: String)

    /**
     * Loads the persisted session once and registers the Nuvio One linked-account sync hooks.
     * Safe to call from any thread and any number of times.
     */
    fun ensureInitialized() {
        val first = synchronized(initLock) {
            if (initialized) false else {
                initialized = true
                true
            }
        }
        if (!first) return
        registerLinkHost()
        val session = normalizeAccounts(YouTubeAuthStore.loadSession())
        val linked = YouTubeAuthStore.loadLinkedAccount()
        _state.value = buildState(
            session = session,
            linked = linked,
            checked = _state.value.checked,
            code = _state.value.code,
            error = _state.value.error,
        )
    }

    /** Synchronous check used by the Music account repository before any network call. */
    fun isSignedIn(): Boolean {
        ensureInitialized()
        val session = normalizeAccounts(YouTubeAuthStore.loadSession())
        return session.accounts.any { it.selected && it.refreshToken.isNotBlank() }
    }

    /**
     * Restores the account state from storage, then refreshes the access token if needed and
     * updates names/avatars/accounts from YouTube. Offline or server errors keep the stored
     * session signed in; only a revoked refresh token signs the account out.
     */
    fun refresh() {
        ensureInitialized()
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch { doRefresh() }
    }

    private suspend fun doRefresh() {
        val stored = normalizeAccounts(YouTubeAuthStore.loadSession())
        val linked = YouTubeAuthStore.loadLinkedAccount()
        val selected = stored.accounts.firstOrNull { it.selected && it.refreshToken.isNotBlank() }
        if (selected == null) {
            _state.value = buildState(stored, linked, checked = true, code = null, error = null)
            return
        }
        // Publish the stored session immediately so the UI has account names while we validate.
        _state.value = buildState(stored, linked, checked = true, code = null, error = null)

        val credentials = try {
            YouTubeAuthClient.ensureClientCredentials()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            InAppLogger.warn(TAG, "refresh: sign-in client unavailable: ${e.message}")
            return
        }
        val token = try {
            obtainAccessToken(selected, force = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            InAppLogger.warn(TAG, "refresh: token refresh failed: ${e.message}")
            return
        }
        if (token == null) {
            val updated = YouTubeAuthStore.loadSession()
            _state.value = buildState(
                updated,
                YouTubeAuthStore.loadLinkedAccount(),
                checked = true,
                code = null,
                error = null,
            )
            return
        }
        var remote: List<RemoteYouTubeAccount>? = try {
            YouTubeAuthClient.fetchAccounts(credentials, token.accessToken, token.tokenType, selected.pageId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: YouTubeHttpException) {
            if (e.status == 401) {
                YouTubeAuthStore.updateSession {
                    it.copy(accessToken = null, accessExpiresAtMs = 0L, accessTokenAccountId = null)
                }
                val retried = runCatching { obtainAccessToken(selected, force = true) }.getOrNull()
                if (retried != null) {
                    runCatching {
                        YouTubeAuthClient.fetchAccounts(
                            credentials,
                            retried.accessToken,
                            retried.tokenType,
                            selected.pageId,
                        )
                    }.getOrNull()
                } else null
            } else null
        } catch (e: Throwable) {
            null
        }
        if (remote.isNullOrEmpty()) return
        val current = YouTubeAuthStore.loadSession()
        val active = current.accounts.firstOrNull { it.id == selected.id } ?: return
        val merged = mergeRemoteAccountsOnRefresh(current, active, remote)
        val saved = YouTubeAuthStore.updateSession { merged }
        _state.value = buildState(
            saved,
            YouTubeAuthStore.loadLinkedAccount(),
            checked = true,
            code = null,
            error = null,
        )
    }

    // ---- Sign-in -----------------------------------------------------------------------

    /**
     * Starts the TV device-code flow. [openLink] is called once per code with the
     * `activateLink` to open in the browser.
     */
    fun startSignIn(openLink: ((String) -> Unit)? = null) {
        ensureInitialized()
        signInJob?.cancel()
        signInJob = null
        autoOpenedCode = null
        _state.update { it.copy(error = null, code = null) }

        signInJob = scope.launch {
            try {
                val credentials = YouTubeAuthClient.ensureClientCredentials(force = false)
                val code = YouTubeAuthClient.requestDeviceCode(credentials)
                _state.update { it.copy(code = code.userCode, error = null, checked = true) }
                if (autoOpenedCode != code.userCode) {
                    autoOpenedCode = code.userCode
                    val link = _state.value.activateLink
                    if (link != null) {
                        runCatching { openLink?.invoke(link) }
                    }
                }
                val token = pollForToken(credentials, code)
                completeSignIn(token, credentials)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                autoOpenedCode = null
                InAppLogger.warn(TAG, "sign-in failed: ${e.message}")
                _state.update {
                    it.copy(
                        code = null,
                        error = friendlyMessage(e, "Couldn't start sign-in"),
                    )
                }
            }
        }
    }

    private suspend fun pollForToken(
        credentials: YouTubeClientCredentials,
        code: YouTubeDeviceCode,
    ): YouTubeTokenResponse {
        var waitMs = code.intervalSeconds.coerceAtLeast(1) * 1000L
        val deadlineMs = nowMs() + code.expiresInSeconds.coerceIn(30, 3600) * 1000L
        var polls = 0
        while (true) {
            coroutineContext.ensureActive()
            val remaining = deadlineMs - nowMs()
            if (remaining <= 0L) throw YouTubeAuthException("The sign-in code expired. Try again.")
            delay(minOf(waitMs, remaining))
            coroutineContext.ensureActive()
            when (val result = YouTubeAuthClient.pollDeviceToken(credentials, code.deviceCode)) {
                is DeviceTokenPoll.Success -> return result.token
                is DeviceTokenPoll.Pending -> {
                    polls++
                    if (polls >= MAX_POLLS) throw YouTubeAuthException("The sign-in code expired. Try again.")
                }
                is DeviceTokenPoll.SlowDown -> {
                    waitMs += SLOW_DOWN_STEP_MS
                    polls++
                    if (polls >= MAX_POLLS) throw YouTubeAuthException("The sign-in code expired. Try again.")
                }
                is DeviceTokenPoll.Failure -> throw YouTubeAuthException(result.message)
            }
        }
    }

    private suspend fun completeSignIn(
        token: YouTubeTokenResponse,
        credentials: YouTubeClientCredentials,
    ) {
        val refreshToken = token.refreshToken
            ?: throw YouTubeAuthException("YouTube didn't return a refresh token. Try again.")

        suspend fun fetchRemoteAccounts(): List<RemoteYouTubeAccount> = try {
            YouTubeAuthClient.fetchAccounts(credentials, token.accessToken, token.tokenType, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            emptyList()
        }
        var remote = fetchRemoteAccounts()
        var attempts = 0
        while (remote.isEmpty() && attempts < AUTO_LINK_RETRIES) {
            delay(RECHECK_DELAY_MS)
            remote = fetchRemoteAccounts()
            attempts++
        }

        val current = YouTubeAuthStore.loadSession()
        val oldPool = current.accounts.filter { !it.placeholder }.toMutableList()
        var nextId = current.nextAccountId
        val selectedRemoteIndex = remote.indexOfFirst { it.selected }.takeIf { it >= 0 } ?: 0
        val newAccounts: List<StoredYouTubeAccount> = if (remote.isEmpty()) {
            listOf(
                StoredYouTubeAccount(
                    id = nextId++,
                    name = "YouTube account",
                    selected = true,
                    refreshToken = refreshToken,
                    placeholder = true,
                )
            )
        } else {
            remote.mapIndexed { index, item ->
                val matchIndex = oldPool.indexOfFirst { it.identityKey() == item.identityKey() }
                val matched = if (matchIndex >= 0) oldPool.removeAt(matchIndex) else null
                val id = matched?.id ?: nextId++
                StoredYouTubeAccount(
                    id = id,
                    name = item.name,
                    email = item.email,
                    avatar = item.avatar,
                    channelName = item.channelName,
                    pageId = item.pageId,
                    selected = index == selectedRemoteIndex,
                    refreshToken = refreshToken,
                    placeholder = false,
                )
            }
        }
        val leftovers = oldPool.map { it.copy(selected = false) }
        val merged = leftovers + newAccounts
        val selected = newAccounts.firstOrNull { it.selected } ?: newAccounts.first()
        val expiresAt = nowMs() + token.expiresInSeconds * 1000L
        autoOpenedCode = null
        val saved = YouTubeAuthStore.updateSession { session ->
            session.copy(
                accessToken = token.accessToken,
                accessExpiresAtMs = expiresAt,
                tokenType = token.tokenType,
                accessTokenAccountId = selected.id,
                nextAccountId = nextId,
                accounts = merged,
            )
        }
        val linked = runCatching { YouTubeAuthStore.saveLinkedAccount(selected) }
            .getOrElse { YouTubeAuthStore.loadLinkedAccount() }
        _state.value = buildState(saved, linked, checked = true, code = null, error = null)
        pushProfileSync()
    }

    fun cancelSignIn() {
        ensureInitialized()
        signInJob?.cancel()
        signInJob = null
        autoOpenedCode = null
        _state.update { it.copy(code = null) }
    }

    // ---- Linking / switching / signing out --------------------------------------------

    /** Links the account already signed in to the active Nuvio One profile. */
    fun linkToNuvioOne() {
        ensureInitialized()
        if (!_state.value.signedIn) {
            _state.update { it.copy(error = "Sign in to YouTube first.") }
            return
        }
        scope.launch {
            val session = normalizeAccounts(YouTubeAuthStore.loadSession())
            val selected = session.accounts.firstOrNull { it.selected } ?: run {
                _state.update { it.copy(error = "Sign in to YouTube first.") }
                return@launch
            }
            val linked = runCatching { YouTubeAuthStore.saveLinkedAccount(selected) }.getOrNull()
                ?: return@launch
            _state.update { it.copy(linkedAccount = linked, error = null) }
            pushProfileSync()
        }
    }

    /** Switches to another account or brand channel. [onDone] runs once it has taken effect. */
    fun selectAccount(id: Int, onDone: () -> Unit = {}) {
        ensureInitialized()
        scope.launch {
            runCatching {
                val session = YouTubeAuthStore.loadSession()
                val target = session.accounts.firstOrNull { it.id == id && it.refreshToken.isNotBlank() }
                if (target != null) {
                    val updated = YouTubeAuthStore.updateSession { s ->
                        val accounts = s.accounts.map { it.copy(selected = it.id == id) }
                        val keepToken = s.accessTokenAccountId == id
                        s.copy(
                            accounts = accounts,
                            accessToken = if (keepToken) s.accessToken else null,
                            accessExpiresAtMs = if (keepToken) s.accessExpiresAtMs else 0L,
                            accessTokenAccountId = if (keepToken) s.accessTokenAccountId else null,
                        )
                    }
                    val linked = runCatching { YouTubeAuthStore.saveLinkedAccount(target) }.getOrNull()
                    _state.value = buildState(
                        session = updated,
                        linked = linked ?: YouTubeAuthStore.loadLinkedAccount(),
                        checked = true,
                        code = null,
                        error = null,
                    )
                    if (linked != null) pushProfileSync()
                }
            }
            onDone()
        }
    }

    fun signOut(onDone: () -> Unit = {}) {
        ensureInitialized()
        scope.launch {
            signInJob?.cancel()
            signInJob = null
            autoOpenedCode = null
            val cleared = YouTubeAuthStore.updateSession { s ->
                s.copy(
                    accessToken = null,
                    accessExpiresAtMs = 0L,
                    tokenType = "Bearer",
                    accessTokenAccountId = null,
                    accounts = emptyList(),
                    nextAccountId = 0,
                )
            }
            runCatching { YouTubeAuthStore.clearLinkedAccount() }
            _state.value = buildState(cleared, null, checked = true, code = null, error = null)
            pushProfileSync()
            onDone()
        }
    }

    // ---- Authorised TV InnerTube requests (Music account repository) -----------------

    /**
     * Runs an authorised `TVHTML5` InnerTube request for the selected account, refreshing the
     * access token when it is near expiry and retrying once after a 401.
     */
    suspend fun tvPostAuthorized(
        endpoint: String,
        data: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        ensureInitialized()
        val credentials = YouTubeAuthClient.ensureClientCredentials()
        var session = YouTubeAuthStore.loadSession()
        var account = session.accounts.firstOrNull { it.selected && it.refreshToken.isNotBlank() }
            ?: throw YouTubeAuthException("Not signed in to Music")
        var token = obtainAccessToken(account, force = false)
            ?: throw YouTubeAuthException("Your YouTube session expired. Sign in again.")
        return try {
            YouTubeAuthClient.tvPost(
                endpoint = endpoint,
                credentials = credentials,
                accessToken = token.accessToken,
                tokenType = token.tokenType,
                pageId = account.pageId,
                data = data,
            )
        } catch (e: YouTubeHttpException) {
            if (e.status != 401) throw e
            session = YouTubeAuthStore.loadSession()
            account = session.accounts.firstOrNull { it.selected && it.refreshToken.isNotBlank() }
                ?: throw YouTubeAuthException("Not signed in to Music")
            token = obtainAccessToken(account, force = true)
                ?: throw YouTubeAuthException("Your YouTube session expired. Sign in again.")
            YouTubeAuthClient.tvPost(
                endpoint = endpoint,
                credentials = credentials,
                accessToken = token.accessToken,
                tokenType = token.tokenType,
                pageId = account.pageId,
                data = data,
            )
        }
    }

    suspend fun tvBrowse(
        browseId: String? = null,
        params: String? = null,
        continuation: String? = null,
    ): JsonObject = tvPostAuthorized("browse") {
        val token = continuation?.takeIf { it.isNotBlank() }
        if (token != null) {
            put("continuation", token)
        } else {
            browseId?.takeIf { it.isNotBlank() }?.let { put("browseId", it) }
            params?.takeIf { it.isNotBlank() }?.let { put("params", it) }
        }
    }

    /**
     * Authorised TV `search` request (`youtubei/v1/search`), matching MediaServiceCore's
     * `SearchApiHelper`: `query` (+ optional `params`, e.g. the Shorts filter) for the first
     * page, or `continuation` for later pages.
     */
    suspend fun tvSearch(
        query: String? = null,
        params: String? = null,
        continuation: String? = null,
    ): JsonObject = tvPostAuthorized("search") {
        val token = continuation?.takeIf { it.isNotBlank() }
        if (token != null) {
            put("continuation", token)
        } else {
            query?.takeIf { it.isNotBlank() }?.let { put("query", it) }
            params?.takeIf { it.isNotBlank() }?.let { put("params", it) }
        }
    }

    suspend fun tvLike(videoId: String, liked: Boolean): JsonObject =
        tvPostAuthorized(if (liked) "like/like" else "like/removelike") {
            putJsonObject("target") { put("videoId", videoId) }
        }

    // ---- Token handling ---------------------------------------------------------------

    private suspend fun obtainAccessToken(
        account: StoredYouTubeAccount,
        force: Boolean,
    ): SessionToken? = tokenRefreshLock.withLock {
        val session = YouTubeAuthStore.loadSession()
        val current = session.accounts.firstOrNull { it.id == account.id } ?: return@withLock null
        if (current.refreshToken.isBlank()) return@withLock null
        val now = nowMs()
        val cached = session.accessToken
        if (!force && !cached.isNullOrBlank() &&
            session.accessTokenAccountId == current.id &&
            now < session.accessExpiresAtMs - TOKEN_EXPIRY_MARGIN_MS
        ) {
            return@withLock SessionToken(cached, session.tokenType.ifBlank { "Bearer" })
        }
        val credentials = YouTubeAuthClient.ensureClientCredentials()
        val token = try {
            YouTubeAuthClient.refreshAccessToken(credentials, current.refreshToken)
        } catch (e: YouTubeAuthException) {
            if (e.invalidGrant) {
                handleInvalidGrant(current.refreshToken)
                return@withLock null
            }
            throw e
        }
        val expiresAt = nowMs() + token.expiresInSeconds * 1000L
        YouTubeAuthStore.updateSession { s ->
            if (s.accounts.none { it.id == current.id }) s
            else s.copy(
                accessToken = token.accessToken,
                accessExpiresAtMs = expiresAt,
                tokenType = token.tokenType,
                accessTokenAccountId = current.id,
            )
        }
        SessionToken(token.accessToken, token.tokenType)
    }

    private fun handleInvalidGrant(refreshToken: String) {
        val updated = YouTubeAuthStore.updateSession { s ->
            val remaining = s.accounts
                .filterNot { it.refreshToken == refreshToken }
                .toMutableList()
            if (remaining.isNotEmpty() && remaining.none { it.selected }) {
                remaining[0] = remaining[0].copy(selected = true)
            }
            val selected = remaining.firstOrNull { it.selected }
            val tokenBelongs = selected != null && selected.refreshToken == s.accounts
                .firstOrNull { it.id == s.accessTokenAccountId }?.refreshToken
            s.copy(
                accounts = remaining,
                accessToken = if (tokenBelongs) s.accessToken else null,
                accessExpiresAtMs = if (tokenBelongs) s.accessExpiresAtMs else 0L,
                accessTokenAccountId = if (tokenBelongs) s.accessTokenAccountId else null,
            )
        }
        _state.value = buildState(
            updated,
            YouTubeAuthStore.loadLinkedAccount(),
            checked = true,
            code = _state.value.code,
            error = _state.value.error,
        )
    }

    // ---- State helpers ----------------------------------------------------------------

    private fun normalizeAccounts(session: StoredYouTubeSession): StoredYouTubeSession {
        val accounts = session.accounts
        if (accounts.isEmpty()) return session
        val selectedIndex = accounts.indexOfFirst { it.selected }
        if (selectedIndex < 0) {
            return session.copy(accounts = accounts.mapIndexed { i, a -> a.copy(selected = i == 0) })
        }
        if (accounts.count { it.selected } == 1) return session
        return session.copy(
            accounts = accounts.mapIndexed { i, a -> a.copy(selected = i == selectedIndex) }
        )
    }

    private fun buildState(
        session: StoredYouTubeSession,
        linked: LinkedYouTubeAccount?,
        checked: Boolean,
        code: String?,
        error: String?,
    ): YouTubeAccountState {
        val accounts = normalizeAccounts(session).accounts
        val selected = accounts.firstOrNull { it.selected && it.refreshToken.isNotBlank() }
        val items = accounts.map { a ->
            val label = YouTubeAuthStore.accountLabel(a)
            YtAccount(
                id = a.id,
                name = label,
                detail = a.email?.takeIf { e -> e.isNotBlank() && e != label },
                avatar = a.avatar?.takeIf { it.isNotBlank() },
                selected = a.selected,
            )
        }
        return YouTubeAccountState(
            signedIn = selected != null,
            checked = checked,
            accountName = selected?.let { YouTubeAuthStore.accountLabel(it) },
            accounts = items,
            linkedAccount = linked,
            code = code,
            error = error,
        )
    }

    private fun mergeRemoteAccountsOnRefresh(
        session: StoredYouTubeSession,
        activeAccount: StoredYouTubeAccount,
        remote: List<RemoteYouTubeAccount>,
    ): StoredYouTubeSession {
        val otherLogins = session.accounts
            .filter { it.refreshToken != activeAccount.refreshToken }
            .map { it.copy(selected = false) }
        val pool = session.accounts
            .filter { it.refreshToken == activeAccount.refreshToken && !it.placeholder }
            .toMutableList()
        var nextId = session.nextAccountId
        val selectedRemoteIndex = remote.indexOfFirst { it.selected }
            .takeIf { it >= 0 }
            ?: remote.indexOfFirst { it.identityKey() == activeAccount.identityKey() }.takeIf { it >= 0 }
            ?: 0
        val mapped = remote.mapIndexed { index, item ->
            val matchIndex = pool.indexOfFirst { it.identityKey() == item.identityKey() }
            val matched = if (matchIndex >= 0) pool.removeAt(matchIndex) else null
            val id = matched?.id ?: nextId++
            StoredYouTubeAccount(
                id = id,
                name = item.name,
                email = item.email,
                avatar = item.avatar,
                channelName = item.channelName,
                pageId = item.pageId,
                selected = index == selectedRemoteIndex,
                refreshToken = activeAccount.refreshToken,
                placeholder = false,
            )
        }
        val merged = otherLogins + mapped
        val selectedNew = mapped.firstOrNull { it.selected }
        return session.copy(
            accounts = merged,
            nextAccountId = nextId,
            accessTokenAccountId = if (selectedNew != null) selectedNew.id else session.accessTokenAccountId,
        )
    }

    private fun registerLinkHost() {
        if (YouTubeAccountLinkHost.export == null) {
            YouTubeAccountLinkHost.export = { YouTubeAuthStore.exportLinkedRaw() }
        }
        if (YouTubeAccountLinkHost.apply == null) {
            YouTubeAccountLinkHost.apply = { raw ->
                if (YouTubeAuthStore.applyLinkedRaw(raw)) {
                    _state.update { it.copy(linkedAccount = YouTubeAuthStore.loadLinkedAccount()) }
                }
            }
        }
        if (YouTubeAccountLinkHost.clear == null) {
            YouTubeAccountLinkHost.clear = {
                YouTubeAuthStore.clearAllLinked()
                _state.update { it.copy(linkedAccount = null) }
            }
        }
    }

    private fun pushProfileSync() {
        scope.launch {
            runCatching { ProfileSettingsSync.pushCurrentProfileToRemote() }
                .onFailure { InAppLogger.warn(TAG, "couldn't sync linked YouTube account: ${it.message}") }
        }
    }

    private fun StoredYouTubeAccount.identityKey(): String =
        identityKey(pageId, name, email, channelName)

    private fun RemoteYouTubeAccount.identityKey(): String =
        identityKey(pageId, name, email, channelName)

    private fun identityKey(
        pageId: String?,
        name: String,
        email: String?,
        channelName: String?,
    ): String = listOf(
        pageId.orEmpty().trim(),
        name.trim(),
        email.orEmpty().trim(),
        channelName.orEmpty().trim(),
    ).joinToString("\u0001")

    private fun friendlyMessage(error: Throwable, fallback: String): String {
        val message = error.message?.trim()
        return when {
            error is YouTubeAuthException && !message.isNullOrBlank() -> message
            error is YouTubeHttpException && !message.isNullOrBlank() -> message
            !message.isNullOrBlank() && message.contains("timeout", ignoreCase = true) ->
                "YouTube took too long to answer. Check your connection and try again."
            else -> fallback
        }
    }

    private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
}
