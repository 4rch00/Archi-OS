package com.nuvio.tv.core.curio

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.ContentType
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One mood's TMDB discover query, run once for films and once for series. A null genre list means that kind
 * has no query for this mood. [languages] is a TMDB list of original languages, joined with "|".
 */
internal data class CurioMoodQuery(
    val movieGenres: String?,
    val tvGenres: String?,
    val voteAverageGte: Double,
    val sortBy: String = "popularity.desc",
    val voteCountGte: Int = 100,
    val languages: String? = null,
    /** Genres a film must not carry for this mood, joined with "|". */
    val movieWithout: String? = null,
    /** Genres a series must not carry for this mood, added to the shared TV exclusions. */
    val tvWithout: String? = null,
    /** Off for a mood whose genres TMDB does not use for series, so no series are fetched for it. */
    val includeTv: Boolean = true,
)

/** Series genres no mood wants: news, reality, soap and talk shows. */
private const val TV_EXCLUDED_GENRES = "10763|10764|10766|10767"

/**
 * The query behind each mood, so every mood is a real set of titles rather than a re-weighting of one pool.
 * Genre ids are TMDB's: films and series have separate lists. Quick has no runtime filter in the discover
 * query, so its list is popular comedies and action; the runtime rule in the ranking then keeps short ones.
 */
internal val CurioMoodQueries: Map<CurioMood, CurioMoodQuery> = mapOf(
    // Films and series both, each restricted to the mood's own genres and kept clear of the ones that
    // would pull it off-mood. Without-lists are TMDB's genre ids.
    CurioMood.FeelGood to CurioMoodQuery(
        movieGenres = "35|10751",
        tvGenres = "35|10751",
        voteAverageGte = 6.5,
        movieWithout = "27|53|80|10752|18|9648|10768",
        tvWithout = "27|80|9648|10759|10765|18|10768|53|16",
    ),
    CurioMood.Cozy to CurioMoodQuery(
        movieGenres = "10751|16|10749",
        tvGenres = "35|10751",
        voteAverageGte = 6.5,
        movieWithout = "27|53|80|10752|10768|9648|28|878",
        tvWithout = "16|10762|27|80|9648|10759|10765|10768|18|53",
    ),
    CurioMood.Funny to CurioMoodQuery(
        movieGenres = "35",
        tvGenres = "35",
        voteAverageGte = 6.0,
        movieWithout = "27|53|80|10752|10768|18|9648",
        tvWithout = "16|10762|27|80|9648|10759|10765|10768|18|53",
    ),
    // TMDB has no romance genre for series, so Romantic is films only. A series would never match its genres.
    CurioMood.Romantic to CurioMoodQuery(
        movieGenres = "10749",
        tvGenres = null,
        voteAverageGte = 6.3,
        movieWithout = "27|53|80|10752|10768|28|878|14|10402|9648",
        includeTv = false,
    ),
    CurioMood.Moving to CurioMoodQuery(
        movieGenres = "18",
        tvGenres = "18",
        voteAverageGte = 7.2,
        sortBy = "vote_average.desc",
        movieWithout = "27|53|80|10752|10768|9648|878|14|28|35|10751",
        tvWithout = "27|80|9648|10759|10765|10768|53|10752|35|10751|16|10762",
    ),
    // TMDB has no horror genre for series, so Scary is films only.
    CurioMood.Scary to CurioMoodQuery(
        movieGenres = "27",
        tvGenres = null,
        voteAverageGte = 5.5,
        movieWithout = "35|10751|16|10749|10402|10770",
        includeTv = false,
    ),
    CurioMood.Thriller to CurioMoodQuery(
        movieGenres = "53|80",
        tvGenres = "80|9648",
        voteAverageGte = 6.0,
        movieWithout = "35|10751|16|10749|10402|10770|10752",
        tvWithout = "35|10751|16|10762|10764|10765|10759",
    ),
    CurioMood.Gritty to CurioMoodQuery(
        movieGenres = "80|18",
        tvGenres = "80|18",
        voteAverageGte = 6.5,
        movieWithout = "35|10751|16|10749|10402|10770|14|878",
        tvWithout = "35|10751|16|10762|10764|10765|10759",
    ),
    CurioMood.MindBending to CurioMoodQuery(
        movieGenres = "878|9648",
        tvGenres = "10765|9648",
        voteAverageGte = 6.5,
        movieWithout = "35|10751|16|10749|10402|10770|10752|28|37",
        tvWithout = "35|10751|16|10762|10764|10759|80|10768",
    ),
    CurioMood.Strange to CurioMoodQuery(
        movieGenres = "14|878|9648",
        tvGenres = "10765|9648",
        voteAverageGte = 6.3,
        movieWithout = "35|10751|16|10749|10402|10752|10770|28",
        tvWithout = "35|10751|16|10762|10764|10759|80|10768",
    ),
    CurioMood.HiddenGems to CurioMoodQuery(
        movieGenres = null,
        tvGenres = null,
        voteAverageGte = 7.0,
        sortBy = "vote_average.desc",
        voteCountGte = 200,
    ),
    // Family: only titles TMDB tags as family or kids, so adult animation and sitcoms do not reach it.
    CurioMood.Family to CurioMoodQuery(
        movieGenres = "10751",
        tvGenres = "10751|10762",
        voteAverageGte = 6.3,
        movieWithout = "27|53|80|10752|18|10768|9648",
        tvWithout = "27|80|9648|10768|53|10752|18",
    ),
    CurioMood.International to CurioMoodQuery(
        movieGenres = null,
        tvGenres = null,
        voteAverageGte = 6.3,
        languages = "ja|ko|fr|es|it|de|hi|zh|sv|da",
    ),
    CurioMood.Quick to CurioMoodQuery("35|28|12", "35|10759", voteAverageGte = 6.3),
)

/** One title in a mood's list, saved on the device. [id] is the IMDb id, so it matches watch history. */
@JsonClass(generateAdapter = true)
internal data class CurioMoodTitle(
    val id: String,
    val tv: Boolean,
    val name: String,
    val poster: String?,
    val background: String?,
    val description: String?,
    val year: String?,
    val rating: Float?,
    val votes: Int?,
    val genres: List<String>,
    /** The original language, so a title can be recognised as anime and kept out of the moods. */
    val language: String? = null,
)

/** The saved lists, with the Monday that starts the week they were built for. */
@JsonClass(generateAdapter = true)
internal data class CurioMoodListsFile(
    val week: Long,
    val moods: Map<String, List<CurioMoodTitle>>,
    /** The query version the lists were built with. A change to the queries refetches them at once. */
    val version: Int = 1,
)

/** Bump this when the mood queries change, so lists saved with the old queries are replaced. */
internal const val MOOD_LISTS_VERSION = 4

private const val MOOD_DAY_MS = 24L * 60 * 60 * 1000

/** The Monday-based week a moment falls in, counted in whole days from the epoch in the device's time zone. */
internal fun curioMoodWeek(now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
    val localDay = (now + zone.getOffset(now)) / MOOD_DAY_MS
    val calendar = Calendar.getInstance(zone).apply { timeInMillis = now }
    // Sunday is 1 and Saturday is 7; (day + 5) % 7 makes Monday 0 and Sunday 6.
    val sinceMonday = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7
    return localDay - sinceMonday
}

/**
 * Each mood's own list of titles, fetched from TMDB once a week and kept on the device.
 *
 * Visits read the saved lists, so the page makes no TMDB calls to fill the moods. The lists are the same for
 * every profile, because they hold no watch data: a profile's history and ratings are applied when the page
 * ranks them. Titles are saved with IMDb ids, so watched and hidden titles match the rest of Curio.
 */
@Singleton
class CurioMoodLists @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdbApi: TmdbApi,
    private val tmdbService: TmdbService,
) {
    private val adapter = Moshi.Builder().build().adapter(CurioMoodListsFile::class.java)
    private val refreshLock = Mutex()

    private class Snapshot(val file: CurioMoodListsFile, val pools: Map<CurioMood, List<MetaPreview>>)

    @Volatile
    private var snapshot: Snapshot? = null

    private fun file(): File = File(context.filesDir, "curio/mood_lists.json")

    /** The saved lists, read from the device the first time and kept in memory after that. */
    private fun read(): CurioMoodListsFile? {
        snapshot?.let { return it.file }
        val loaded = runCatching { adapter.fromJson(file().readText()) }.getOrNull() ?: return null
        snapshot = Snapshot(loaded, loaded.toPools())
        return loaded
    }

    private fun CurioMoodListsFile.toPools(): Map<CurioMood, List<MetaPreview>> =
        moods.mapNotNull { (key, titles) ->
            val mood = CurioMood.entries.firstOrNull { it.storageKey == key } ?: return@mapNotNull null
            mood to titles.map { it.toPreview() }
        }.toMap()

    /**
     * Each mood's titles as previews, ready for the deck builder. Empty until the first list is saved, in
     * which case the moods fall back to the shared pool. Kept with the saved lists, so repeated reads
     * reuse the same previews and the page can tell when the lists have not changed.
     */
    fun pools(): Map<CurioMood, List<MetaPreview>> {
        read() ?: return emptyMap()
        return snapshot?.pools ?: emptyMap()
    }

    /**
     * Fetches the lists again when a new week has started. Returns true when new lists were saved, so the
     * page knows to rank them. A failed fetch keeps the old lists and is tried again on the next visit.
     */
    suspend fun refreshIfDue(now: Long = System.currentTimeMillis()): Boolean = refreshLock.withLock {
        val week = curioMoodWeek(now)
        val current = read()
        if (current != null && current.week == week && current.version == MOOD_LISTS_VERSION) return@withLock false
        val key = BuildConfig.TMDB_API_KEY
        if (key.isBlank()) return@withLock false
        val lists = fetchAll(key, week) ?: return@withLock false
        withContext(Dispatchers.IO) {
            runCatching {
                file().parentFile?.mkdirs()
                file().writeText(adapter.toJson(lists))
            }
        }
        snapshot = Snapshot(lists, lists.toPools())
        true
    }

    private suspend fun fetchAll(key: String, week: Long): CurioMoodListsFile? = withContext(Dispatchers.IO) {
        val movieNames = runCatching { tmdbApi.getMovieGenres(key).body()?.genres }.getOrNull()
            .orEmpty().associate { it.id to it.name }
        val tvNames = runCatching { tmdbApi.getTvGenres(key).body()?.genres }.getOrNull()
            .orEmpty().associate { it.id to it.name }
        if (movieNames.isEmpty() && tvNames.isEmpty()) return@withContext null
        val gate = Semaphore(PARALLEL)
        val moods = CurioMoodQueries.map { (mood, query) ->
            async {
                // A mood with no genre list (Hidden gems, International) queries every genre, so the rating,
                // vote and language filters alone pick its titles.
                val movies = discover(query, tv = false, key = key, names = movieNames, gate = gate)
                val series = if (query.includeTv) {
                    discover(query, tv = true, key = key, names = tvNames, gate = gate)
                } else {
                    emptyList()
                }
                mood.storageKey to (movies + series).distinctBy { it.id }
            }
        }.awaitAll()
        CurioMoodListsFile(week = week, moods = moods.toMap(), version = MOOD_LISTS_VERSION)
    }

    /** One discover query, the top [PER_QUERY] results, each converted to its IMDb id. */
    private suspend fun discover(
        query: CurioMoodQuery,
        tv: Boolean,
        key: String,
        names: Map<Int, String>,
        gate: Semaphore,
    ): List<CurioMoodTitle> {
        val results: List<TmdbDiscoverResult> = try {
            gate.withPermit {
                val body = if (tv) {
                    tmdbApi.discoverTv(
                        apiKey = key,
                        sortBy = query.sortBy,
                        withGenres = query.tvGenres,
                        withoutGenres = listOfNotNull(TV_EXCLUDED_GENRES, query.tvWithout).joinToString("|"),
                        voteAverageGte = query.voteAverageGte,
                        voteCountGte = query.voteCountGte,
                        withOriginalLanguage = query.languages,
                    ).body()
                } else {
                    tmdbApi.discoverMovies(
                        apiKey = key,
                        sortBy = query.sortBy,
                        withGenres = query.movieGenres,
                        withoutGenres = query.movieWithout,
                        voteAverageGte = query.voteAverageGte,
                        voteCountGte = query.voteCountGte,
                        withOriginalLanguage = query.languages,
                    ).body()
                }
                body?.results.orEmpty()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        return coroutineScope {
            // Anime is its own chip, so Japanese animation never goes into a mood.
            results.filterNot { it.isJapaneseAnimation() }.take(PER_QUERY).map { result ->
                async {
                    gate.withPermit {
                        val imdb = try {
                            tmdbService.tmdbToImdb(result.id, if (tv) "tv" else "movie")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        imdb?.takeIf { it.startsWith("tt") }?.let { id ->
                            result.toMoodTitle(id, tv, names)
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private companion object {
        const val PER_QUERY = 12
        const val PARALLEL = 4
    }
}

private fun TmdbDiscoverResult.toMoodTitle(imdb: String, tv: Boolean, names: Map<Int, String>): CurioMoodTitle =
    CurioMoodTitle(
        id = imdb,
        tv = tv,
        name = (if (tv) name else title) ?: originalTitle ?: originalName ?: "",
        poster = posterPath?.let { "https://image.tmdb.org/t/p/w342$it" },
        background = backdropPath?.let { "https://image.tmdb.org/t/p/w780$it" },
        description = overview?.takeIf { it.isNotBlank() },
        year = (releaseDate ?: firstAirDate)?.take(4),
        rating = voteAverage?.toFloat(),
        votes = voteCount,
        genres = genreIds.orEmpty().mapNotNull { names[it] },
        language = originalLanguage,
    )

/** Japanese animation, which is what the Anime chip shows. */
private fun TmdbDiscoverResult.isJapaneseAnimation(): Boolean =
    originalLanguage == "ja" && genreIds.orEmpty().contains(ANIMATION_GENRE_ID)

private const val ANIMATION_GENRE_ID = 16

private fun CurioMoodTitle.toPreview(): MetaPreview = MetaPreview(
    id = id,
    type = if (tv) ContentType.SERIES else ContentType.MOVIE,
    name = name,
    poster = poster,
    posterShape = PosterShape.POSTER,
    background = background,
    logo = null,
    description = description,
    releaseInfo = year,
    imdbRating = rating,
    voteCount = votes,
    genres = genres,
    language = language,
)
