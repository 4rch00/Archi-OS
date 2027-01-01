package com.nuvio.tv.franchise

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One franchise: its titles, and the routes (orders) they can be watched in. The format is Doomsday's. */
@Immutable
data class FranchisePack(
    val id: String,
    val name: String,
    val shortName: String,
    val category: String,
    val popularity: Int,
    /** 0xFFRRGGBB. */
    val accent: Int,
    val emblem: String,
    val nodes: List<FranchiseNode>,
    val routes: List<FranchiseRoute>,
    val finale: FranchiseFinale?
) {
    private val byKey: Map<String, FranchiseNode> = nodes.associateBy { it.key }

    /** The route called [id]; without a choice the order of the story, not of the releases. */
    fun route(id: String?): FranchiseRoute = routes.firstOrNull { it.id == id } ?: routes.firstOrNull { it.id == "chronological" } ?: routes.first()

    /** The route's titles, and the one the franchise was heading for once it is out. */
    fun nodesOf(route: FranchiseRoute, today: String = today()): List<FranchiseNode> {
        val list = route.keys.mapNotNull(byKey::get)
        val last = finale?.takeIf { it.releaseDate <= today }?.node ?: return list
        return if (list.any { it.tmdb == last.tmdb && it.tv == last.tv }) list else list + last
    }

    companion object {
        internal fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
}

@Immutable
data class FranchiseRoute(val id: String, val name: String, val keys: List<String>)

@Immutable
data class FranchiseNode(
    val key: String,
    val tmdb: Int?,
    val imdb: String?,
    val tv: Boolean,
    val title: String,
    val year: Int,
    val group: String,
    /** The seasons this stop covers; empty = the whole show (or a movie). */
    val seasons: List<Int>,
    val episodeFrom: Int?,
    /** Null with [episodeFrom] set = "from this episode on". */
    val episodeTo: Int?,
    val introduces: List<FranchiseCharacter>
) {
    /** Every id the app may have saved this title under. */
    val ids: List<String> = listOfNotNull(imdb, tmdb?.let { "tmdb:$it" })

    /** What the details page and the source search are asked for. */
    val contentId: String get() = ids.first()
    val contentType: String get() = if (tv) "series" else "movie"

    /** A single episode that belongs to a crossover event ("Arrow: Heroes Join Forces"). */
    val isCrossover: Boolean get() = tv && episodeFrom != null && episodeTo == episodeFrom && ':' in title

    /** "S3 E1–7", "S1–6", "Special"; null for a movie or a whole show. */
    val partLabel: String?
        get() {
            if (!tv || seasons.isEmpty()) return null
            if (seasons == listOf(0)) return if (episodeFrom != null && episodeTo == episodeFrom) "Special" else "Specials"
            val from = episodeFrom ?: return seasons.ranges("S")
            return "S${seasons.first()} E$from" + when (episodeTo) {
                null -> "+"
                from -> ""
                else -> "–$episodeTo"
            }
        }
}

@Immutable
data class FranchiseCharacter(val name: String, val actor: String, val image: String?)

/** The title a franchise is heading for. Once it is out it is a stop on the road too. */
@Immutable
data class FranchiseFinale(
    val title: String,
    val releaseDate: String,
    val streaming: Boolean,
    val backdrop: String?,
    val introduces: List<FranchiseCharacter>,
    val tmdb: Int?,
    val imdb: String?,
    val tv: Boolean
) {
    val character: FranchiseCharacter? get() = introduces.firstOrNull()

    val node: FranchiseNode? = if (tmdb == null && imdb == null) null else FranchiseNode(
        key = FINALE_KEY, tmdb = tmdb, imdb = imdb, tv = tv, title = title, year = releaseDate.take(4).toInt(), group = "",
        seasons = emptyList(), episodeFrom = null, episodeTo = null, introduces = introduces
    )

    companion object {
        /** Not a key a pack could use itself. */
        const val FINALE_KEY = "finale:"
    }
}

/** "S1–6" for a run of three or more, "S1, S3" otherwise. */
internal fun List<Int>.ranges(prefix: String = ""): String =
    if (size > 2 && last() - first() == size - 1) "$prefix${first()}–${last()}" else joinToString(", ") { "$prefix$it" }

/** Reads and checks packs. Packs come from the internet, so anything unexpected turns the whole pack away. */
object FranchisePackParser {
    const val DEFAULT_EMBLEM = "mask"
    /** Put together by the viewer. */
    const val OWN = "own"
    private const val DEFAULT_ACCENT = 0xFFE62429.toInt()
    private const val MAX_NODES = 600
    val slug = Regex("[a-z0-9-]{1,80}")
    private val imdbId = Regex("tt\\d{7,10}")
    private val hex = Regex("#[0-9a-fA-F]{6}")
    private val tmdbImage = Regex("[A-Za-z0-9]{10,64}\\.(jpg|png)")
    private val date = Regex("\\d{4}-\\d\\d-\\d\\d")
    /** Finales come with a TMDB id only; posters and add-ons go by IMDb. */
    private val knownImdb = mapOf(1003596 to "tt21357150")
    val categories = listOf(OWN, "superheroes", "sci-fi", "fantasy", "horror", "other")

    fun parse(json: String, expectedId: String? = null): FranchisePack? =
        runCatching { parse(JSONObject(json), expectedId) }.getOrNull()

    /** The pack, or null when it isn't valid. */
    fun parse(o: JSONObject, expectedId: String? = null): FranchisePack? = runCatching {
        val id = o.getString("id")
        require(slug.matches(id) && (expectedId == null || id == expectedId))
        val nodes = o.getJSONArray("nodes").objects().map(::node)
        require(nodes.size in 1..MAX_NODES)
        val keys = nodes.mapTo(HashSet()) { it.key }
        require(keys.size == nodes.size)
        val routesJson = o.getJSONObject("routes")
        val routes = routesJson.keys().asSequence().map { routeId ->
            require(slug.matches(routeId))
            val r = routesJson.getJSONObject(routeId)
            val list = r.getJSONArray("keys").let { a -> (0 until a.length()).map(a::getString) }.distinct()
            require(list.isNotEmpty() && list.all { it in keys })
            FranchiseRoute(routeId, r.text("name"), list)
        }.toList()
        require(routes.isNotEmpty())
        val theme = o.optJSONObject("theme")
        val accent = theme?.optString("accent").orEmpty()
        require(accent.isEmpty() || hex.matches(accent))
        val emblem = theme?.optString("emblem").orEmpty().ifEmpty { DEFAULT_EMBLEM }
        require(slug.matches(emblem))
        val name = o.text("name")
        FranchisePack(
            id = id,
            name = name,
            shortName = o.optString("shortName").ifBlank { name },
            category = o.optString("category").takeIf { it in categories } ?: "other",
            popularity = o.optInt("popularity"),
            accent = if (accent.isEmpty()) DEFAULT_ACCENT else 0xFF000000.toInt() or accent.drop(1).toInt(16),
            emblem = emblem,
            nodes = nodes,
            routes = routes,
            finale = o.optJSONObject("finale")?.let(::finale)
        )
    }.getOrNull()

    private fun node(o: JSONObject): FranchiseNode {
        val key = o.getString("key").also { require(slug.matches(it)) }
        val type = o.getString("type").also { require(it == "movie" || it == "tv") }
        val imdb = o.optString("imdb").ifEmpty { null }?.also { require(imdbId.matches(it)) }
        val tmdb = o.optInt("tmdb").takeIf { it > 0 }
        require(imdb != null || tmdb != null)
        val range = o.optJSONObject("episodeRange")
        val from = range?.getInt("from")
        val to = range?.takeIf { it.has("to") && !it.isNull("to") }?.getInt("to")
        require(from == null || from > 0 && (to == null || to >= from))
        return FranchiseNode(
            key = key,
            tmdb = tmdb,
            imdb = imdb,
            tv = type == "tv",
            title = o.text("title"),
            year = o.getInt("year"),
            group = o.optString("group"),
            seasons = o.optJSONArray("seasons")?.let { a -> (0 until a.length()).map(a::getInt) }.orEmpty()
                .also { s -> require(s.all { it >= 0 }) }.distinct().sorted(),
            episodeFrom = from,
            episodeTo = to,
            introduces = o.optJSONArray("introduces")?.objects().orEmpty().map(::character)
        )
    }

    private fun character(o: JSONObject): FranchiseCharacter =
        FranchiseCharacter(o.text("name"), o.optString("actor"), image(o.optString("image")))

    private fun finale(o: JSONObject): FranchiseFinale {
        val day = o.getString("releaseDate").also { require(date.matches(it)) }
        val tmdb = o.optInt("tmdb").takeIf { it > 0 }
        return FranchiseFinale(
            title = o.text("title"),
            releaseDate = day,
            streaming = o.optBoolean("streaming"),
            backdrop = image(o.optString("backdrop")),
            introduces = o.optJSONArray("introduces")?.objects().orEmpty().map(::character),
            tmdb = tmdb,
            imdb = o.optString("imdb").ifEmpty { null }?.also { require(imdbId.matches(it)) } ?: knownImdb[tmdb],
            tv = o.optString("type") == "tv"
        )
    }

    private fun image(name: String): String? = name.ifEmpty { null }?.also { require(tmdbImage.matches(it)) }
    private fun JSONObject.text(key: String): String = getString(key).also { require(it.isNotBlank() && it.length <= 200) }
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
}
