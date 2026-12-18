package com.nuvio.app.youtube.account

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.youtube.LinkedYouTubeAccount
import com.nuvio.app.youtube.YouTubePrefs
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One account or brand channel returned by YouTube's TV `accounts_list`.
 *
 * The refresh token is kept per account (like Android's `YouTubeAccount`): signing in with a
 * second Google login adds another group of accounts, each group needing its own token, and
 * switching between them swaps which refresh token mints the access token.
 */
@Serializable
internal data class StoredYouTubeAccount(
    val id: Int,
    val name: String,
    val email: String? = null,
    val avatar: String? = null,
    val channelName: String? = null,
    /** `X-Goog-Pageid` for brand channels; null for the account's own channel. */
    val pageId: String? = null,
    val selected: Boolean = false,
    val refreshToken: String = "",
    /** True for the placeholder made when the account list could not be fetched yet. */
    val placeholder: Boolean = false,
)

@Serializable
internal data class StoredYouTubeSession(
    val accessToken: String? = null,
    val accessExpiresAtMs: Long = 0L,
    val tokenType: String = "Bearer",
    /** Which stored account the cached [accessToken] was minted for. */
    val accessTokenAccountId: Int? = null,
    val deviceId: String? = null,
    val visitorData: String? = null,
    val clientId: String? = null,
    val clientSecret: String? = null,
    val clientUrl: String? = null,
    val clientDataFetchedAtMs: Long = 0L,
    val nextAccountId: Int = 0,
    val accounts: List<StoredYouTubeAccount> = emptyList(),
)

/**
 * Persistence for the iOS YouTube account engine.
 *
 * Backed by [YouTubePrefs] (a private `NSUserDefaults` namespace on iOS, app sandbox only;
 * not synced or shared with other apps). Tokens are never written to logs. The linked-account
 * record lives in its own namespace under [ProfileScopedKey], matching Android's
 * `YouTubeAccountLink` so the Nuvio One profile-sync host can export/apply it.
 */
internal object YouTubeAuthStore {
    private const val SESSION_PREFS = "youtube_account_session"
    private const val SESSION_KEY = "session"
    private const val LINK_PREFS = "youtube_account_link"
    private const val LINK_KEY = "linked_youtube_account"

    private val lock = SynchronizedObject()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    private fun ensurePrefs() {
        // No-op on iOS; on Android this would mark the namespace as sensitive storage.
        runCatching { YouTubePrefs.openSecure(SESSION_PREFS, "youtube_account") }
    }

    fun loadSession(): StoredYouTubeSession {
        ensurePrefs()
        val raw = YouTubePrefs.getString(SESSION_PREFS, SESSION_KEY) ?: return StoredYouTubeSession()
        return runCatching { json.decodeFromString<StoredYouTubeSession>(raw) }
            .getOrElse { StoredYouTubeSession() }
    }

    fun updateSession(block: (StoredYouTubeSession) -> StoredYouTubeSession): StoredYouTubeSession =
        synchronized(lock) {
            ensurePrefs()
            val current = loadSession()
            val updated = block(current)
            if (updated != current) {
                runCatching {
                    YouTubePrefs.putString(SESSION_PREFS, SESSION_KEY, json.encodeToString(updated))
                }
            }
            updated
        }

    fun accountLabel(account: StoredYouTubeAccount): String =
        account.name.takeIf { it.isNotBlank() }
            ?: account.email?.takeIf { it.isNotBlank() }
            ?: "Account"

    fun loadLinkedAccount(): LinkedYouTubeAccount? {
        val raw = readRawLinked() ?: return null
        return runCatching { json.decodeFromString<LinkedYouTubeAccount>(raw) }.getOrNull()
    }

    fun saveLinkedAccount(account: StoredYouTubeAccount): LinkedYouTubeAccount {
        val linked = LinkedYouTubeAccount(
            id = account.id.toString(),
            name = accountLabel(account).takeIf { it != "Account" } ?: "YouTube account",
            email = account.email?.takeIf { it.isNotBlank() },
            avatar = account.avatar?.takeIf { it.isNotBlank() },
        )
        writeRawLinked(json.encodeToString(linked))
        return linked
    }

    fun clearLinkedAccount() {
        runCatching {
            YouTubePrefs.remove(LINK_PREFS, ProfileScopedKey.of(LINK_KEY))
        }
    }

    fun exportLinkedRaw(): String? = readRawLinked()

    fun applyLinkedRaw(raw: String): Boolean {
        val parsed = runCatching { json.decodeFromString<LinkedYouTubeAccount>(raw) }.getOrNull()
            ?: return false
        writeRawLinked(raw)
        return true
    }

    /** Drops the link for every Nuvio One profile, for when the Nuvio One account signs out. */
    fun clearAllLinked() {
        runCatching { YouTubePrefs.clear(LINK_PREFS) }
    }

    fun loadClientCredentials(): YouTubeClientCredentials {
        val s = loadSession()
        return YouTubeClientCredentials(
            clientId = s.clientId,
            clientSecret = s.clientSecret,
            visitorData = s.visitorData,
            clientUrl = s.clientUrl,
            fetchedAtMs = s.clientDataFetchedAtMs,
        )
    }

    fun saveClientCredentials(credentials: YouTubeClientCredentials) {
        updateSession { current ->
            current.copy(
                clientId = credentials.clientId,
                clientSecret = credentials.clientSecret,
                visitorData = credentials.visitorData ?: current.visitorData,
                clientUrl = credentials.clientUrl,
                clientDataFetchedAtMs = credentials.fetchedAtMs,
            )
        }
    }

    fun saveVisitorData(visitorData: String?) {
        val value = visitorData?.takeIf { it.isNotBlank() } ?: return
        updateSession { current ->
            if (current.visitorData == value) current else current.copy(visitorData = value)
        }
    }

    fun loadDeviceId(): String {
        val existing = loadSession().deviceId?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val generated = randomUuid()
        updateSession { current ->
            if (current.deviceId.isNullOrBlank()) current.copy(deviceId = generated) else current
        }
        return loadSession().deviceId?.takeIf { it.isNotBlank() } ?: generated
    }

    private fun readRawLinked(): String? = runCatching {
        YouTubePrefs.getString(LINK_PREFS, ProfileScopedKey.of(LINK_KEY))
    }.getOrNull()

    private fun writeRawLinked(raw: String) {
        runCatching {
            YouTubePrefs.putString(LINK_PREFS, ProfileScopedKey.of(LINK_KEY), raw)
        }
    }

    private fun randomUuid(): String {
        val bytes = kotlin.random.Random.nextBytes(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = "0123456789abcdef"
        val out = StringBuilder(36)
        for (i in bytes.indices) {
            if (i == 4 || i == 6 || i == 8 || i == 10) out.append('-')
            val v = bytes[i].toInt() and 0xFF
            out.append(hex[v ushr 4]).append(hex[v and 0x0F])
        }
        return out.toString()
    }
}
