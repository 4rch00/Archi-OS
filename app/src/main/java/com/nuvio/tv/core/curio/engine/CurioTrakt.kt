package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.CurioReaction
import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktIdsDto
import com.nuvio.tv.data.remote.dto.trakt.TraktRatingMediaDto
import com.nuvio.tv.data.remote.dto.trakt.TraktRatingsRequestDto
import com.nuvio.tv.data.repository.TraktAuthService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** How Curio's three ratings map to Trakt's 1 to 10 stars, and back. Pure, so it is tested on its own. */
object TraktRatingMap {
    /** Loved is 9, Liked is 7 and Not for me is 3. Cleared removes the rating, so it has no stars. */
    fun toTrakt(rating: CurioRating): Int? = when (rating) {
        CurioRating.Loved -> 9
        CurioRating.Liked -> 7
        CurioRating.NotForMe -> 3
        CurioRating.Cleared -> null
    }

    /** 8 to 10 is Loved, 6 to 7 Liked and 1 to 4 Not for me. A 5 says nothing either way. */
    fun fromTrakt(stars: Int): CurioRating? = when (stars) {
        in 8..10 -> CurioRating.Loved
        in 6..7 -> CurioRating.Liked
        in 1..4 -> CurioRating.NotForMe
        else -> null
    }

    /** Whether a rating from Trakt should replace the local one: only when it is newer, or there is no local one. */
    fun remoteWins(localAt: Long?, remoteAt: Long): Boolean = localAt == null || remoteAt > localAt

    /** A permanent refusal is not retried: the title is unknown to Trakt, or the request itself is wrong. */
    fun isPermanentRefusal(httpCode: Int): Boolean = httpCode in 400..499 && httpCode != 408 && httpCode != 429
}

/** Trakt's recommendations for the signed-in account, empty when nobody is signed in. */
@Singleton
class CurioTraktRecommendations @Inject constructor(
    private val api: TraktApi,
    private val auth: TraktAuthService,
    private val authStore: TraktAuthDataStore,
) : TraktRecommendations {
    override suspend fun recommended(): List<TraktPick> {
        if (!runCatching { authStore.isAuthenticated.first() }.getOrDefault(false)) return emptyList()
        val movies = runCatching { auth.executeAuthorizedRequest { h -> api.getRecommendedMovies(h) }?.body() }.getOrNull().orEmpty()
        val shows = runCatching { auth.executeAuthorizedRequest { h -> api.getRecommendedShows(h) }?.body() }.getOrNull().orEmpty()
        return movies.mapNotNull { m ->
            val ids = m.ids ?: return@mapNotNull null
            TraktPick(TitleKind.Movie, ids.imdb, ids.tmdb, m.title ?: return@mapNotNull null, m.year)
        } + shows.mapNotNull { s ->
            val ids = s.ids ?: return@mapNotNull null
            TraktPick(TitleKind.Series, ids.imdb, ids.tmdb, s.title ?: return@mapNotNull null, s.year)
        }
    }
}

/**
 * Ratings both ways, each direction off until the user turns it on.
 *
 * Import reads the account's film and show ratings and keeps the newer of each pair. Export sends Curio's
 * ratings through a queue: a rating that cannot be sent now (offline, signed out, a server error) stays
 * queued and is tried again, and one Trakt permanently refuses is dropped.
 */
@Singleton
class CurioTraktSync @Inject constructor(
    private val store: CurioStore,
    private val api: TraktApi,
    private val auth: TraktAuthService,
    private val authStore: TraktAuthDataStore,
) {
    /** Ratings that just came from Trakt, with the time Trakt gave them, so they are not sent straight back. */
    private val imported = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val flushMutex = Mutex()

    /** Queues [key]'s rating to be sent, when sending is on and Trakt is connected. */
    suspend fun enqueue(key: String, rating: CurioRating, ratedAt: Long? = null) {
        // A rating that has just come from Trakt is not sent straight back. It is recognised by its exact time, so a
        // later change made here to the same title is still sent.
        if (ratedAt != null && imported[key] == ratedAt) { imported.remove(key); return }
        if (!store.traktExport.value) return
        if (!connected()) return
        store.enqueueTrakt(key, if (rating == CurioRating.Cleared) null else rating.name)
        flushQueue()
    }

    /** Sends what is queued. Safe to call often; does nothing when sending is off or Trakt is not connected. */
    suspend fun flushQueue() = flushMutex.withLock {
        if (!store.traktExport.value || !connected()) return@withLock
        val queue = store.state.value.traktQueue.orEmpty().filter { it.attempts < MAX_ATTEMPTS }
        for (item in queue) {
            val body = bodyFor(item) ?: run { store.dropTrakt(listOf(item.key)); null } ?: continue
            val stars = item.rating?.let { name -> runCatching { CurioRating.valueOf(name) }.getOrNull()?.let(TraktRatingMap::toTrakt) }
            val response = runCatching {
                if (stars == null) auth.executeAuthorizedRequest { h -> api.removeRatings(h, body) }
                else auth.executeAuthorizedRequest { h -> api.addRatings(h, body) }
            }.getOrNull()
            when {
                response == null -> store.bumpTraktAttempts(listOf(item.key))
                response.isSuccessful -> store.dropTrakt(listOf(item.key))
                TraktRatingMap.isPermanentRefusal(response.code()) -> store.dropTrakt(listOf(item.key))
                else -> store.bumpTraktAttempts(listOf(item.key))
            }
        }
        // Anything that kept failing is given up on, so the queue cannot grow forever.
        val stale = store.state.value.traktQueue.orEmpty().filter { it.attempts >= MAX_ATTEMPTS }.map { it.key }
        if (stale.isNotEmpty()) store.dropTrakt(stale)
    }

    /** Pulls ratings from Trakt. Returns how many changed here. A newer local rating is kept. */
    suspend fun importRatings(): Int {
        if (!store.traktImport.value || !connected()) return 0
        var changed = 0
        val times = store.state.value.ratedAt.orEmpty()
        val current = store.state.value
        // Ratings still waiting to be sent are newer than anything Trakt holds for them.
        val queued = current.traktQueue.orEmpty().mapTo(HashSet()) { it.key }
        for ((type, kind) in listOf("movies" to TitleKind.Movie, "shows" to TitleKind.Series)) {
            val rows = runCatching { auth.executeAuthorizedRequest { h -> api.getRatings(h, type, 1, 1000) }?.body() }
                .getOrNull().orEmpty()
            for (row in rows) {
                val stars = row.rating ?: continue
                val rating = TraktRatingMap.fromTrakt(stars) ?: continue
                val ids = (row.movie?.ids ?: row.show?.ids) ?: continue
                val key = keyOf(kind, ids) ?: continue
                if (key in queued) continue
                val remoteAt = row.ratedAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: continue
                val localHas = key in current.loved || key in current.liked || key in current.dismissed
                val localAt = if (localHas) times[key] ?: 0L else null
                if (!TraktRatingMap.remoteWins(localAt, remoteAt)) continue
                val already = when (rating) {
                    CurioRating.Loved -> key in current.loved
                    CurioRating.Liked -> key in current.liked
                    else -> key in current.dismissed
                }
                if (already) continue
                val reaction = when (rating) {
                    CurioRating.Loved -> CurioReaction.Loved
                    CurioRating.Liked -> CurioReaction.Liked
                    else -> CurioReaction.Hidden
                }
                imported[key] = remoteAt
                store.react(key, reaction, at = remoteAt)
                changed++
            }
        }
        return changed
    }

    private suspend fun connected(): Boolean = runCatching { authStore.isAuthenticated.first() }.getOrDefault(false)

    private fun keyOf(kind: TitleKind, ids: TraktIdsDto): String? = when {
        !ids.imdb.isNullOrBlank() -> TitleKeys.imdbKey(kind, ids.imdb!!)
        ids.tmdb != null -> TitleKeys.tmdbKey(kind, ids.tmdb!!)
        else -> null
    }

    private fun bodyFor(item: CurioStore.TraktQueueItem): TraktRatingsRequestDto? {
        val kind = TitleKeys.kindOf(item.key) ?: return null
        val id = TitleKeys.idOf(item.key)
        val ids = when {
            TitleKeys.isImdb(id) -> TraktIdsDto(imdb = id)
            id.startsWith("tmdb:") -> TraktIdsDto(tmdb = id.removePrefix("tmdb:").toIntOrNull() ?: return null)
            else -> return null
        }
        val stars = item.rating?.let { name -> runCatching { CurioRating.valueOf(name) }.getOrNull()?.let(TraktRatingMap::toTrakt) }
        val media = TraktRatingMediaDto(ids = ids, rating = stars)
        return if (kind == TitleKind.Movie) TraktRatingsRequestDto(movies = listOf(media)) else TraktRatingsRequestDto(shows = listOf(media))
    }

    private companion object {
        const val MAX_ATTEMPTS = 6
    }
}
