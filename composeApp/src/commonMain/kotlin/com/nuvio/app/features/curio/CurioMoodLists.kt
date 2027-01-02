package com.nuvio.app.features.curio

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/**
 * One mood's TMDB discover query, run once for films and once for series. A null genre list means that kind has no
 * query for this mood. Ported from the TV app (core/curio/CurioMoodLists.kt), so every mood is a real set of titles.
 */
internal data class CurioMoodQuery(
    val movieGenres: String?,
    val tvGenres: String?,
    val voteAverageGte: Double,
    val sortBy: String = "popularity.desc",
    val voteCountGte: Int = 100,
    val languages: String? = null,
    val movieWithout: String? = null,
    val tvWithout: String? = null,
    val includeTv: Boolean = true,
)

/** Series genres no mood wants: news, reality, soap and talk shows. */
private const val TV_EXCLUDED_GENRES = "10763|10764|10766|10767"

internal val CurioMoodQueries: Map<CurioMood, CurioMoodQuery> = mapOf(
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
@Serializable
internal data class CurioMoodTitle(
    val id: String,
    val tv: Boolean,
    val name: String,
    val poster: String?,
    val background: String?,
    val description: String?,
    val year: String?,
    val rating: Double?,
    val votes: Int?,
    val genres: List<String>,
    val language: String? = null,
)

/** The saved lists, with the Monday that starts the week they were built for. */
@Serializable
internal data class CurioMoodListsFile(
    val week: Long,
    val moods: Map<String, List<CurioMoodTitle>>,
    /** The query version the lists were built with. A change to the queries refetches them at once. */
    val version: Int = 1,
)

/** Bump this when the mood queries change, so lists saved with the old queries are replaced. */
internal const val MOOD_LISTS_VERSION = 4

/** The epoch day of the Monday that starts the week [now] falls in, in the device's time zone. */
internal fun curioMoodWeek(now: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Long {
    val date = kotlinx.datetime.Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
    return date.minus(date.dayOfWeek.ordinal, DateTimeUnit.DAY).toEpochDays().toLong()
}

/**
 * Each mood's own list of titles, fetched from TMDB once a week and kept on the device. Visits read the saved lists,
 * so the page makes no TMDB calls to fill the moods. The lists hold no watch data, so they are the same for every
 * profile; watched and hidden titles are applied when the page ranks them.
 */
internal object CurioMoodLists {
    private val json = Json { ignoreUnknownKeys = true }
    private val refreshLock = Mutex()
    private var saved: CurioMoodListsFile? = null
    private var loaded = false

    private fun read(): CurioMoodListsFile? {
        if (!loaded) {
            loaded = true
            saved = runCatching {
                CurioStorage.loadMoodLists()?.let { json.decodeFromString<CurioMoodListsFile>(it) }
            }.getOrNull()
        }
        return saved
    }

    /** Each mood's titles as previews, ready for the engine. Empty until the first list is saved. */
    fun pools(): Map<CurioMood, List<MetaPreview>> {
        val current = read() ?: return emptyMap()
        return current.moods.mapNotNull { (key, titles) ->
            val mood = CurioMood.entries.firstOrNull { it.storageKey == key } ?: return@mapNotNull null
            mood to titles.map { it.toPreview() }
        }.toMap()
    }

    /**
     * Fetches the lists again when a new week has started (or the query version changed). Returns true when new lists
     * were saved. A failed fetch keeps the old lists and is tried again on the next visit.
     */
    suspend fun refreshIfDue(now: Long = Clock.System.now().toEpochMilliseconds()): Boolean = refreshLock.withLock {
        val week = curioMoodWeek(now)
        val current = read()
        if (current != null && current.week == week && current.version == MOOD_LISTS_VERSION) return@withLock false
        val lists = fetchAll(week) ?: return@withLock false
        runCatching { CurioStorage.saveMoodLists(json.encodeToString(CurioMoodListsFile.serializer(), lists)) }
        saved = lists
        loaded = true
        true
    }

    private suspend fun fetchAll(week: Long): CurioMoodListsFile? {
        val movieNames = CurioTmdb.genreNames(movie = true)
        val tvNames = CurioTmdb.genreNames(movie = false)
        if (movieNames.isEmpty() && tvNames.isEmpty()) return null
        val gate = Semaphore(PARALLEL)
        val moods = coroutineScope {
            CurioMoodQueries.map { (mood, query) ->
                async {
                    val movies = discover(query, movie = true, names = movieNames, gate = gate)
                    val series = if (query.includeTv) discover(query, movie = false, names = tvNames, gate = gate) else emptyList()
                    mood.storageKey to (movies + series).distinctBy { it.id }
                }
            }.awaitAll()
        }
        return CurioMoodListsFile(week = week, moods = moods.toMap(), version = MOOD_LISTS_VERSION)
    }

    /** One discover query, the top titles, each converted to its IMDb id. */
    private suspend fun discover(
        query: CurioMoodQuery,
        movie: Boolean,
        names: Map<Int, String>,
        gate: Semaphore,
    ): List<CurioMoodTitle> {
        val results = try {
            gate.withPermit {
                CurioTmdb.discover(
                    movie = movie,
                    sortBy = query.sortBy,
                    withGenres = if (movie) query.movieGenres else query.tvGenres,
                    withoutGenres = if (movie) query.movieWithout else listOfNotNull(TV_EXCLUDED_GENRES, query.tvWithout).joinToString("|"),
                    voteAverageGte = query.voteAverageGte,
                    voteCountGte = query.voteCountGte,
                    withOriginalLanguage = query.languages,
                )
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
                            CurioTmdb.imdbIdOf(result.id, movie)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        imdb?.takeIf { it.startsWith("tt") }?.let { id -> result.toMoodTitle(id, movie, names) }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private const val PER_QUERY = 12
    private const val PARALLEL = 4
}

private fun TmdbResult.isJapaneseAnimation(): Boolean =
    originalLanguage == "ja" && genreIds.orEmpty().contains(ANIMATION_GENRE_ID)

private const val ANIMATION_GENRE_ID = 16

private fun TmdbResult.toMoodTitle(imdb: String, movie: Boolean, names: Map<Int, String>): CurioMoodTitle =
    CurioMoodTitle(
        id = imdb,
        tv = !movie,
        name = (if (movie) title else name) ?: originalTitle ?: originalName ?: "",
        poster = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" },
        background = backdropPath?.let { "https://image.tmdb.org/t/p/w780$it" },
        description = overview?.takeIf { it.isNotBlank() },
        year = (releaseDate ?: firstAirDate)?.take(4),
        rating = voteAverage,
        votes = voteCount,
        genres = genreIds.orEmpty().mapNotNull { names[it] },
        language = originalLanguage,
    )

private fun CurioMoodTitle.toPreview(): MetaPreview = MetaPreview(
    id = id,
    type = if (tv) "series" else "movie",
    name = name,
    poster = poster,
    posterShape = PosterShape.Poster,
    banner = background,
    description = description,
    releaseInfo = year,
    imdbRating = rating?.let { ((it * 10).toInt() / 10.0).toString() },
    voteCount = votes,
    genres = genres,
    language = language,
)
