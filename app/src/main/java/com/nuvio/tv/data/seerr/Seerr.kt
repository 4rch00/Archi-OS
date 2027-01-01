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

enum class SeerrProblem { NO_SERVER, WRONG_LOGIN, SIGNED_OUT, NOT_ALLOWED, SERIES_LIMIT, FAILED }

class SeerrException(val problem: SeerrProblem) : Exception(problem.name)

/** How a title stands on the server behind Seerr. */
sealed interface SeerrStanding {
    data object Available : SeerrStanding
    data class Requested(val progress: SeerrProgress) : SeerrStanding
    /** [seasons]: what can still be requested of a series; empty for a film. [partly]: some of it is there or on its way. */
    data class Missing(val seasons: List<Int>, val partly: Boolean) : SeerrStanding
}

class SeerrTitle(val tmdbId: Int, val series: Boolean, val standing: SeerrStanding, /** Somebody asked for it here, so it is worth saying that it has come. */ val asked: Boolean = false)

/** Where a request is on its way. [percent] and [minutes] only where the server says so; nothing is guessed. */
data class SeerrProgress(val stage: SeerrStage, val percent: Int? = null, val minutes: Int? = null)

enum class SeerrStage { WAITING, LOOKING, LOADING, SORTING, READY, DECLINED, /** It was there and has been deleted since. */ GONE }

/** One of the own requests. */
data class SeerrWish(val tmdbId: Int, val series: Boolean, val name: String, val progress: SeerrProgress)

/** Signs in to the user's own Seerr and sends requests there. Nothing is set up by itself, and nothing is downloaded here. */
@Singleton
class Seerr @Inject constructor(
    @ApplicationContext context: Context,
    @Named("customServerAuth") private val http: OkHttpClient,
    private val profiles: ProfileManager,
    private val tmdb: TmdbService,
    private val servers: dagger.Lazy<com.nuvio.tv.data.mediaserver.ServerRepository>
) {
    private class Answer(val status: Int, val body: String, val cookies: String)

    private val storage by lazy { ProtectedProfilePreferences(context, "seerr", "com.nuvio.tv.seerr.v1") }
    private val openOnes by lazy { ProtectedProfilePreferences(context, "seerr-open", "com.nuvio.tv.seerr.v1") }
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private var profile: Int? = null
    private var seen = 0
    private val state = MutableStateFlow<SeerrAccount?>(null)

    val account: StateFlow<SeerrAccount?>
        get() {
            load()
            return state.asStateFlow()
        }

    private fun load(): SeerrAccount? {
        val active = profiles.activeProfileId.value
        val news = com.nuvio.tv.livetv.sync.SharedAccounts.arrived.value
        if (profile != active || seen != news) {
            seen = news
            state.value = runCatching { (storage.read(active) ?: storage.read(1))?.takeIf(String::isNotBlank)?.let { json.decodeFromString(SeerrAccount.serializer(), it) } }.getOrNull()
            profile = active
        }
        return state.value
    }

    private fun save(account: SeerrAccount?) {
        state.value = account
        // Without a sign-in of its own a profile has the main one's; an empty entry means it wants none.
        // The first sign-in, whoever makes it, is the whole account's: every profile and device gets it.
        val active = profile ?: return
        val owner = if (account != null && storage.read(1).isNullOrBlank()) 1 else active
        if (owner != active) storage.write(active, null)
        storage.write(owner, account?.let { json.encodeToString(SeerrAccount.serializer(), it) }.orEmpty())
        if (owner == 1) com.nuvio.tv.livetv.sync.SharedAccounts.changes.value++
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
        val details = json.decodeFromString(SeerrDetails.serializer(), answer.body)
        // Seerr looks only once a day whether everything is still there; the server itself knows it at once.
        val now = if (details.mediaInfo.isThere() && stillThere(details.mediaInfo) == false) details.copy(mediaInfo = details.mediaInfo?.copy(status = 6, seasons = emptyList())) else details
        return SeerrTitle(tmdbId, series, standingOf(now, series), details.mediaInfo?.requests.orEmpty().any { it.status != 3 })
    }

    /** How many more series may be requested this month; null: no limit here. Asked at the server, so another device or signing in anew changes nothing. */
    suspend fun seriesLeft(title: SeerrTitle): Int? {
        if (!title.series) return null
        val account = load() ?: throw SeerrException(SeerrProblem.SIGNED_OUT)
        suspend fun get(path: String): String {
            val answer = send("GET", "${account.address}/api/v1/$path", "", account.session)
            if (answer.status !in 200..299) throw problem(answer.status)
            return answer.body
        }
        val me = json.decodeFromString(SeerrMe.serializer(), get("auth/me"))
        if (me.boss) return null
        val before = seriesIn(java.time.Instant.now().toString().take(7), json.decodeFromString(SeerrRequests.serializer(), get("user/${me.id}/requests?take=100&skip=0")).results)
        return if (title.tmdbId in before) null else (SERIES_A_MONTH - before.size).coerceAtLeast(0)
    }

    suspend fun request(title: SeerrTitle, seasons: List<Int>) {
        val account = load() ?: throw SeerrException(SeerrProblem.SIGNED_OUT)
        if (seriesLeft(title) == 0) throw SeerrException(SeerrProblem.SERIES_LIMIT)
        val body = buildJsonObject {
            put("mediaType", if (title.series) "tv" else "movie")
            put("mediaId", title.tmdbId)
            if (title.series) put("seasons", buildJsonArray { seasons.forEach { add(JsonPrimitive(it)) } })
        }
        val answer = send("POST", "${account.address}/api/v1/request", body.toString(), account.session)
        // 409: somebody was faster, which is just as good.
        if (answer.status !in 200..299 && answer.status != 409) throw problem(answer.status)
        // From now on it is worth looking whether it is ready.
        val mark = (if (title.series) "tv" else "movie") + title.tmdbId
        val open = openOnes.read(profile ?: 1).orEmpty().split(' ').filterTo(HashSet(), String::isNotEmpty)
        if (open.add(mark)) openOnes.write(profile ?: 1, open.joinToString(" "))
    }

    /** The names of titles, asked for once. */
    private val names = HashMap<String, String>()
    private val wished = MutableStateFlow<List<SeerrWish>?>(null)

    /** The own requests, newest first; null until they were looked up. */
    val wishes: StateFlow<List<SeerrWish>?> = wished.asStateFlow()

    /** Looks up the own requests and gives back what became ready since the last time. */
    suspend fun refreshWishes(): List<SeerrWish> {
        val account = load() ?: return emptyList<SeerrWish>().also { wished.value = null }
        suspend fun get(path: String): String {
            val answer = send("GET", "${account.address}/api/v1/$path", "", account.session)
            if (answer.status !in 200..299) throw problem(answer.status)
            return answer.body
        }
        val me = json.decodeFromString(SeerrMe.serializer(), get("auth/me")).id
        val asked = json.decodeFromString(SeerrRequests.serializer(), get("user/$me/requests?take=20&skip=0")).results
        val list = asked.filter { (it.media?.tmdbId ?: 0) > 0 }.distinctBy { it.type to it.media?.tmdbId }.map { one ->
            val id = one.media!!.tmdbId!!
            val series = one.type == "tv"
            val path = "${if (series) "tv" else "movie"}/$id"
            val name = names[path] ?: json.decodeFromString(SeerrName.serializer(), get(path)).let { it.title ?: it.name }.orEmpty().also { if (it.isNotEmpty()) names[path] = it }
            SeerrWish(id, series, name, progressOf(if (one.media.isThere() && stillThere(one.media) == false) one.media.copy(status = 6) else one.media, one.status))
        }
        val before = openOnes.read(profile ?: 1).orEmpty().split(' ').filterTo(HashSet(), String::isNotEmpty)
        wished.value = list
        val open = list.filter { it.progress.stage !in Settled }.map { (if (it.series) "tv" else "movie") + it.tmdbId }.toSet()
        if (open != before) openOnes.write(profile ?: 1, open.joinToString(" "))
        return list.filter { it.progress.stage == SeerrStage.READY && (if (it.series) "tv" else "movie") + it.tmdbId in before }
    }

    /** Asks the server behind Seerr, where this device is signed in to it. Null: it cannot say. */
    private suspend fun stillThere(media: SeerrMedia?): Boolean? {
        val item = media?.jellyfinMediaId?.takeIf { it.isNotBlank() } ?: return null
        val address = media.mediaUrl.orEmpty().replace("-", "")
        val all = servers.get()
        all.ensureLoaded()
        val connection = all.enabledConnections().firstOrNull { it.remoteServerId.isNotBlank() && address.contains(it.remoteServerId.replace("-", ""), ignoreCase = true) } ?: return null
        val provider = all.provider(connection) as? com.nuvio.tv.data.mediaserver.mediabrowser.MediaBrowserProvider ?: return null
        val session = all.session(connection.id) ?: return null
        return try {
            kotlinx.coroutines.withTimeoutOrNull(6_000) { provider.quizItems(session, mapOf("ids" to item, "recursive" to "true", "limit" to "1")).isNotEmpty() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /** Whether a request was still on its way at the last look; only then it is worth looking again by itself. */
    fun waitsForSomething(): Boolean = load() != null && openOnes.read(profile ?: 1).orEmpty().split(' ').filterTo(HashSet(), String::isNotEmpty).isNotEmpty()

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
internal data class SeerrMedia(val jellyfinMediaId: String? = null, val mediaUrl: String? = null, val tmdbId: Int? = null, val downloadStatus: List<SeerrLoad> = emptyList(), val status: Int? = null, val seasons: List<SeerrSeason> = emptyList(), val requests: List<SeerrRequest> = emptyList())

@Serializable
internal data class SeerrSeason(val seasonNumber: Int = 0, val status: Int? = null)

@Serializable
internal data class SeerrRequest(val status: Int? = null, val seasons: List<SeerrSeason> = emptyList())

@Serializable
internal data class SeerrLoad(val size: Double? = null, val sizeLeft: Double? = null, val timeLeft: String? = null)

/** "01:12:30" or "1.02:03:04" (with days), in minutes. */
internal fun minutesIn(left: String?): Int? {
    val match = Regex("(?:(\\d+)\\.)?(\\d+):(\\d+):(\\d+)").find(left.orEmpty()) ?: return null
    val (days, hours, minutes) = match.destructured
    return (days.toIntOrNull() ?: 0) * 1440 + hours.toInt() * 60 + minutes.toInt() + 1
}

/** [asked]: Seerr's number for the request itself: 1 waits for a yes, 2 has it, 3 was declined. */
internal fun progressOf(media: SeerrMedia?, asked: Int?): SeerrProgress {
    val loads = media?.downloadStatus.orEmpty().filter { (it.size ?: 0.0) > 0 }
    val size = loads.sumOf { it.size ?: 0.0 }
    return when {
        media?.status == 5 || media?.status == 4 && asked == 5 -> SeerrProgress(SeerrStage.READY)
        // Deleted, or the request is done and there is nothing any more.
        media?.status == 6 || asked == 5 && loads.isEmpty() -> SeerrProgress(SeerrStage.GONE)
        loads.isNotEmpty() -> {
            val percent = ((1 - loads.sumOf { it.sizeLeft ?: 0.0 } / size) * 100).toInt().coerceIn(0, 100)
            if (percent == 100) SeerrProgress(SeerrStage.SORTING) else SeerrProgress(SeerrStage.LOADING, percent, loads.mapNotNull { minutesIn(it.timeLeft) }.maxOrNull())
        }
        asked == 3 -> SeerrProgress(SeerrStage.DECLINED)
        asked == 1 -> SeerrProgress(SeerrStage.WAITING)
        else -> SeerrProgress(SeerrStage.LOOKING)
    }
}

@Serializable
internal data class SeerrMe(val id: Int = 0, val permissions: Long = 0) {
    /** Whoever runs this Seerr; Seerr itself says who that is. */
    val boss: Boolean get() = permissions and 2L != 0L
}

/** So many different series everybody but the one who runs it may request in a month. */
internal const val SERIES_A_MONTH = 2

/** The series of [month] ("2026-12"); declined ones do not count, more seasons of the same one count once. */
internal fun seriesIn(month: String, asked: List<SeerrAsked>): Set<Int> =
    asked.filter { it.type == "tv" && it.status != 3 && it.createdAt.startsWith(month) }.mapNotNullTo(HashSet()) { it.media?.tmdbId }

@Serializable
internal data class SeerrRequests(val results: List<SeerrAsked> = emptyList())

@Serializable
internal data class SeerrAsked(val createdAt: String = "", val status: Int? = null, val type: String = "", val media: SeerrMedia? = null)

@Serializable
internal data class SeerrName(val title: String? = null, val name: String? = null)

/** Seerr's numbers: 1 unknown, 2 pending, 3 processing, 4 partly there, 5 there, 6 deleted; for a request 3 is declined. */
internal fun standingOf(details: SeerrDetails, series: Boolean): SeerrStanding {
    val media = details.mediaInfo
    val open = media?.requests.orEmpty().filter { it.status != 3 }
    fun missing(status: Int?) = status == null || status == 1 || status == 6
    if (!series) return when {
        media?.status == 4 || media?.status == 5 -> SeerrStanding.Available
        !missing(media?.status) || open.any { it.status == 1 || it.status == 2 } && media?.status != 6 -> SeerrStanding.Requested(progressOf(media, open.firstOrNull()?.status))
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
        else -> SeerrStanding.Requested(progressOf(media, open.minOfOrNull { it.status ?: 2 }))
    }
}

private fun hostOf(address: String) = address.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()

/** The server that Seerr belongs to: the one at the same address, or else Seerr's own address. Null while there is only one. */
internal fun serverBehind(seerr: String, servers: List<Pair<String, String>>): String? {
    if (servers.size < 2) return null
    val host = hostOf(seerr)
    fun home(name: String) = if (name.all { it.isDigit() || it == '.' }) name else name.split('.').takeLast(2).joinToString(".")
    val same = servers.filter { hostOf(it.second) == host }.ifEmpty { servers.filter { home(hostOf(it.second)) == home(host) } }
    return same.singleOrNull()?.first ?: host
}

private val Settled = setOf(SeerrStage.READY, SeerrStage.DECLINED, SeerrStage.GONE)

private fun SeerrMedia?.isThere(): Boolean = this?.status == 4 || this?.status == 5
