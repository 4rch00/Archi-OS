package com.nuvio.tv.data.seerr

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import com.nuvio.tv.core.tmdb.TmdbService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The Seerr a profile is signed in to. The password is never kept, only the session Seerr gave for it. */
@Serializable
data class SeerrAccount(val address: String, val session: String, val user: String) {
    override fun toString(): String = "SeerrAccount($user)"
}

enum class SeerrProblem { NO_SERVER, WRONG_LOGIN, SIGNED_OUT, NOT_ALLOWED, FAILED }

class SeerrException(val problem: SeerrProblem) : Exception(problem.name)

/** How a title stands on the server behind Seerr. */
sealed interface SeerrStanding {
    data object Available : SeerrStanding
    data object Requested : SeerrStanding
    /** [seasons]: what can still be requested of a series; empty for a film. [partly]: some of it is there or on its way. */
    data class Missing(val seasons: List<Int>, val partly: Boolean) : SeerrStanding
}

class SeerrTitle(val tmdbId: Int, val series: Boolean, val standing: SeerrStanding)

/** Signs in to the user's own Seerr and sends requests there. Nothing is set up by itself, and nothing is downloaded here. */
@Singleton
class Seerr @Inject constructor(
    @ApplicationContext context: Context,
    @Named("customServerAuth") private val http: OkHttpClient,
    private val profiles: ProfileManager,
    private val tmdb: TmdbService
) {
    private class Answer(val status: Int, val body: String, val cookies: String)

    private val storage by lazy { ProtectedProfilePreferences(context, "seerr", "com.nuvio.tv.seerr.v1") }
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private var profile: Int? = null
    private val state = MutableStateFlow<SeerrAccount?>(null)

    val account: StateFlow<SeerrAccount?>
        get() {
            load()
            return state.asStateFlow()
        }

    private fun load(): SeerrAccount? {
        val active = profiles.activeProfileId.value
        if (profile != active) {
            state.value = runCatching { (storage.read(active) ?: storage.read(1))?.takeIf(String::isNotBlank)?.let { json.decodeFromString(SeerrAccount.serializer(), it) } }.getOrNull()
            profile = active
        }
        return state.value
    }

    private fun save(account: SeerrAccount?) {
        state.value = account
        // Without a sign-in of its own a profile has the main one's; an empty entry means it wants none.
        profile?.let { storage.write(it, account?.let { json.encodeToString(SeerrAccount.serializer(), it) } ?: "".takeIf { _ -> it != 1 }) }
    }

    fun signOut() = save(null)

    suspend fun signIn(address: String, user: String, password: String) {
        load()
        val signedInFor = profile
        val base = seerrAddresses(address).firstOrNull { isSeerr(it) } ?: throw SeerrException(SeerrProblem.NO_SERVER)
        val answer = send("POST", "$base/api/v1/auth/jellyfin", buildJsonObject { put("username", user); put("password", password) }.toString(), session = null)
        val session = sessionIn(answer.cookies)
        if (answer.status !in 200..299 || session == null) throw SeerrException(if (answer.status in listOf(400, 401, 403)) SeerrProblem.WRONG_LOGIN else SeerrProblem.FAILED)
        if (profile == signedInFor) save(SeerrAccount(base, session, user))
    }

    /**
     * The TMDB number of a title. TMDB itself wants a key of its own for that, which most people do not have;
     * Seerr knows it as well and is asked where TMDB gave nothing.
     */
    private suspend fun numberOf(account: SeerrAccount, id: String, imdbId: String?, series: Boolean): Int? {
        tmdb.ensureTmdbId(id, if (series) "series" else "movie", imdbId)?.toIntOrNull()?.let { return it }
        val imdb = listOfNotNull(id, imdbId).firstNotNullOfOrNull { Regex("tt\\d+").find(it)?.value } ?: return null
        val answer = send("GET", "${account.address}/api/v1/search?query=imdb%3A$imdb&page=1", "", account.session)
        if (answer.status !in 200..299) throw problem(answer.status)
        return numberIn(json.decodeFromString(SeerrSearch.serializer(), answer.body), series)
    }

    /** Null when the title is not known by a TMDB number; then nothing can be asked for. */
    suspend fun look(type: String, id: String, imdbId: String? = null): SeerrTitle? {
        val account = load() ?: return null
        val series = when (type.lowercase()) { "movie" -> false; "series", "tv", "show", "anime" -> true; else -> return null }
        val tmdbId = numberOf(account, id, imdbId, series) ?: return null
        val answer = send("GET", "${account.address}/api/v1/${if (series) "tv" else "movie"}/$tmdbId", "", account.session)
        if (answer.status !in 200..299) throw problem(answer.status)
        return SeerrTitle(tmdbId, series, standingOf(json.decodeFromString(SeerrDetails.serializer(), answer.body), series))
    }

    suspend fun request(title: SeerrTitle, seasons: List<Int>) {
        val account = load() ?: throw SeerrException(SeerrProblem.SIGNED_OUT)
        val body = buildJsonObject {
            put("mediaType", if (title.series) "tv" else "movie")
            put("mediaId", title.tmdbId)
            if (title.series) put("seasons", buildJsonArray { seasons.forEach { add(JsonPrimitive(it)) } })
        }
        val answer = send("POST", "${account.address}/api/v1/request", body.toString(), account.session)
        // 409: somebody was faster, which is just as good.
        if (answer.status !in 200..299 && answer.status != 409) throw problem(answer.status)
    }

    private fun problem(status: Int) = SeerrException(when (status) { 401 -> SeerrProblem.SIGNED_OUT; 403 -> SeerrProblem.NOT_ALLOWED; else -> SeerrProblem.FAILED })

    private suspend fun isSeerr(base: String): Boolean = try {
        val answer = send("GET", "$base/api/v1/status?checkUpdateAvailable=false", "", session = null)
        answer.status in 200..299 && (json.parseToJsonElement(answer.body) as? JsonObject)?.get("version") != null
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    private suspend fun send(method: String, url: String, body: String, session: String?): Answer = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(url).header("Accept", "application/json")
            if (session != null) request.header("Cookie", "connect.sid=$session")
            request.method(method, body.takeIf(String::isNotEmpty)?.toRequestBody("application/json".toMediaType()))
            http.newCall(request.build()).execute().use { Answer(it.code, it.body?.string().orEmpty(), it.headers("Set-Cookie").joinToString(",")) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            throw SeerrException(SeerrProblem.FAILED)
        }
    }
}

/** Without "http" in front the safe way is tried first. */
internal fun seerrAddresses(typed: String): List<String> {
    val address = typed.trim().trimEnd('/').substringBefore("/api/v1").removeSuffix("/login")
    return when {
        address.isEmpty() -> emptyList()
        "://" in address -> listOf(address)
        else -> listOf("https://$address", "http://$address")
    }
}

internal fun sessionIn(cookies: String): String? = Regex("connect\\.sid=([^;,\\s]+)").find(cookies)?.groupValues?.get(1)

@Serializable
internal data class SeerrSearch(val results: List<SeerrFound> = emptyList())

@Serializable
internal data class SeerrFound(val id: Int = 0, val mediaType: String = "")

internal fun numberIn(answer: SeerrSearch, series: Boolean): Int? =
    answer.results.firstOrNull { it.mediaType == (if (series) "tv" else "movie") && it.id > 0 }?.id

@Serializable
internal data class SeerrDetails(val mediaInfo: SeerrMedia? = null, val seasons: List<SeerrSeason> = emptyList())

@Serializable
internal data class SeerrMedia(val status: Int? = null, val seasons: List<SeerrSeason> = emptyList(), val requests: List<SeerrRequest> = emptyList())

@Serializable
internal data class SeerrSeason(val seasonNumber: Int = 0, val status: Int? = null)

@Serializable
internal data class SeerrRequest(val status: Int? = null, val seasons: List<SeerrSeason> = emptyList())

/** Seerr's numbers: 1 unknown, 2 pending, 3 processing, 4 partly there, 5 there, 6 deleted; for a request 3 is declined. */
internal fun standingOf(details: SeerrDetails, series: Boolean): SeerrStanding {
    val media = details.mediaInfo
    val open = media?.requests.orEmpty().filter { it.status != 3 }
    fun missing(status: Int?) = status == null || status == 1 || status == 6
    if (!series) return when {
        media?.status == 4 || media?.status == 5 -> SeerrStanding.Available
        !missing(media?.status) || open.any { it.status == 1 || it.status == 2 } && media?.status != 6 -> SeerrStanding.Requested
        else -> SeerrStanding.Missing(emptyList(), partly = false)
    }
    if (media?.status == 5) return SeerrStanding.Available
    val known = media?.seasons.orEmpty().associate { it.seasonNumber to it.status }
    val asked = if (media?.status == 6) emptySet() else open.flatMapTo(HashSet()) { request -> request.seasons.map { it.seasonNumber } }
    val all = details.seasons.map { it.seasonNumber }.filter { it > 0 }.distinct().sorted()
    val left = all.filter { missing(known[it]) && it !in asked }
    return when {
        left.isNotEmpty() -> SeerrStanding.Missing(left, partly = left.size < all.size)
        all.isNotEmpty() && all.all { known[it] == 5 } -> SeerrStanding.Available
        else -> SeerrStanding.Requested
    }
}
