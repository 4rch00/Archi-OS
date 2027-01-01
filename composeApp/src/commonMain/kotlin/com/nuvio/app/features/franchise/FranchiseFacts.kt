package com.nuvio.app.features.franchise

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A film or series that belongs to a franchise. [seasons] is empty for films and for whole series. */
internal data class FranchiseFind(val imdb: String, val movie: Boolean, val title: String, val year: Int, val seasons: List<Int> = emptyList()) {
    val id: String get() = imdb + seasons.joinToString("") { ":$it" }
}

/**
 * What belongs to a franchise, from people who keep track of exactly that, and in the order of the story:
 * AniList knows how every anime is connected, Wikidata knows the series a film belongs to. A similar name is
 * never a reason to be on the list.
 */
internal class FranchiseFacts(
    /** GET without, POST with a body (JSON). Null when nothing came back. */
    private val fetch: suspend (url: String, body: String?) -> String?
) {
    /** Null when nobody knows a franchise of this name. */
    suspend fun find(name: String, language: String): List<FranchiseFind>? = anime(name) ?: series(name, language)

    // ------------------------------------------------------------------ anime

    internal data class Anime(val id: Int, val names: List<String>, val format: String, val date: Int, val year: Int, val popularity: Int, val links: List<Pair<String, Int>>)

    private suspend fun anime(name: String): List<FranchiseFind>? {
        val found = ask("search", JsonPrimitive(name)) ?: return null
        val wanted = plain(name)
        val root = found.filter { a -> a.names.any { plain(it) == wanted } }.maxByOrNull { it.popularity }
            // "Demon Slayer" for "Demon Slayer: Kimetsu no Yaiba"; only for ones many people know, or any short word would find something.
            ?: found.filter { a -> a.popularity >= KNOWN && a.names.any { plain(it).startsWith("$wanted ") } }.maxByOrNull { it.popularity }
            ?: return null
        val all = linkedMapOf(root.id to root)
        var next = root.related()
        var rounds = 0
        while (next.isNotEmpty() && all.size < MOST && rounds++ < 14) {
            val more = ask("ids", buildJsonArray { next.take(50).forEach { add(JsonPrimitive(it)) } }) ?: break
            more.forEach { all[it.id] = it }
            val left = next.drop(50).toSet()
            next = left + more.flatMap { it.related() }.filter { it !in all }
        }
        val line = story(all.values.toList())
        val answer = fetch(IDS, buildJsonArray { line.take(100).forEach { add(buildJsonObject { put("anilist", it.id) }) } }.toString()) ?: return null
        return entries(line, parse(answer) as? JsonArray ?: return null).ifEmpty { null }
    }

    private fun Anime.related(): Set<Int> = links.filter { it.first in PARTS }.map { it.second }.toSet()

    private suspend fun ask(how: String, value: JsonElement): List<Anime>? {
        val head = if (how == "search") "query(\$v:String){Page(perPage:8){media(search:\$v,type:ANIME)" else "query(\$v:[Int]){Page(perPage:50){media(id_in:\$v,type:ANIME)"
        val query = head + "{id format popularity synonyms title{romaji english native} startDate{year month day} relations{edges{relationType(version:2) node{id type}}}}}}"
        val answer = fetch(ANILIST, buildJsonObject { put("query", query); putJsonObject("variables") { put("v", value) } }.toString()) ?: return null
        return animes(answer)
    }

    internal fun animes(answer: String): List<Anime>? = parse(answer)?.at("data")?.at("Page")?.at("media")?.list()?.mapNotNull { m ->
        val title = m.at("title")
        val names = listOfNotNull(title?.text("english"), title?.text("romaji"), title?.text("native")) + m.at("synonyms")?.list().orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val start = m.at("startDate")
        val year = start?.int("year") ?: 0
        Anime(
            m.int("id") ?: return@mapNotNull null, names, m.text("format").orEmpty(),
            // Not out yet: at the end.
            if (year == 0) Int.MAX_VALUE else year * 10_000 + (start?.int("month") ?: 12) * 100 + (start?.int("day") ?: 28), year, m.int("popularity") ?: 0,
            m.at("relations")?.at("edges")?.list().orEmpty().mapNotNull { e ->
                val node = e.at("node")
                if (node?.text("type") == "ANIME") (e.text("relationType").orEmpty() to (node.int("id") ?: return@mapNotNull null)) else null
            }
        )
    }

    /** What comes first in the story comes first, whenever it was made; side stories follow what they belong to. */
    internal fun story(all: List<Anime>): List<Anime> {
        val known = all.associateBy { it.id }
        val before = HashMap<Int, MutableSet<Int>>()
        fun rule(first: Int, then: Int) { if (first != then && first in known && then in known) before.getOrPut(then) { HashSet() }.add(first) }
        all.forEach { a ->
            a.links.forEach { (kind, other) ->
                when (kind) { "SEQUEL" -> rule(a.id, other); "PREQUEL" -> rule(other, a.id) }
            }
        }
        // Only what has no place in the main line hangs on to its parent.
        val main = before.keys + before.values.flatten()
        all.forEach { a -> a.links.forEach { (kind, other) -> if (kind == "PARENT" && a.id !in main) rule(other, a.id) else if (kind == "SIDE_STORY" && other !in main) rule(a.id, other) } }
        return inOrder(all, { it.id }, { it.date }, before)
    }

    internal fun entries(line: List<Anime>, ids: JsonArray): List<FranchiseFind> {
        val mapped = line.zip(ids).mapNotNull { (a, m) -> if (m is JsonObject) a to m else null }
        val shows = mapped.filter { it.first.format in SERIES }.mapNotNull { it.second.text("imdb") }.toSet()
        val out = ArrayList<FranchiseFind>()
        mapped.forEach { (a, m) ->
            val imdb = m.text("imdb")?.takeIf { IMDB.matches(it) } ?: return@forEach
            val name = a.names.firstOrNull().orEmpty()
            val season = m.int("thetvdb-season") ?: m.int("themoviedb-season")
            when {
                // Extras that only exist as specials of a series have no number of their own to open.
                imdb in shows && (a.format !in SERIES || season == 0) -> Unit
                imdb in shows -> {
                    val find = FranchiseFind(imdb, movie = false, title = name, year = a.year, seasons = listOfNotNull(season))
                    // A season shown in two halves is one season. A series without numbers is there once, as a whole.
                    if (out.none { it.imdb == imdb && (it.seasons == find.seasons || it.seasons.isEmpty()) }) out += find
                }
                out.none { it.imdb == imdb } -> out += FranchiseFind(imdb, movie = a.format == "MOVIE", title = name, year = a.year)
            }
        }
        return out.filter { it.year > 0 }
    }

    // ------------------------------------------------------------------ films and series

    private suspend fun series(name: String, language: String): List<FranchiseFind>? {
        val wanted = plain(name)
        val items = LinkedHashSet<String>()
        for (spoken in setOf(language, "en")) {
            val answer = fetch("$WIKIDATA?action=wbsearchentities&format=json&type=item&limit=12&language=$spoken&uselang=$spoken&search=${encode(name)}", null) ?: continue
            parse(answer)?.at("search")?.list().orEmpty().forEach { hit ->
                val names = listOfNotNull(hit.text("label"), hit.at("match")?.text("text"))
                if (names.any { core(it) == wanted || plain(it) == wanted }) hit.text("id")?.takeIf { ITEM.matches(it) }?.let(items::add)
            }
        }
        if (items.isEmpty()) return null
        val answer = fetch("$SPARQL?format=json&query=${encode(members(items.take(12), language))}", null) ?: return null
        return collect(answer)
    }

    /** The series that carry the name, or that a film of this name belongs to, with everything in them; parts of parts too. */
    private fun members(items: List<String>, language: String) = """
        SELECT ?s ?i ?iLabel ?imdb ?movie ?prev ?d WHERE {
          VALUES ?c { ${items.joinToString(" ") { "wd:$it" }} }
          { BIND(?c AS ?s) } UNION { ?c wdt:P179 ?s } UNION { ?c wdt:P8345 ?s }
          { ?i (wdt:P179|wdt:P8345)/((wdt:P179|wdt:P8345)?) ?s } UNION { ?s wdt:P527 ?i }
          ?i wdt:P345 ?imdb . FILTER(STRSTARTS(?imdb, "tt"))
          { ?i wdt:P31/wdt:P279* wd:Q11424 . BIND(1 AS ?movie) } UNION { ?i wdt:P31/wdt:P279* wd:Q5398426 . BIND(0 AS ?movie) }
          OPTIONAL { ?i wdt:P155 ?prev } OPTIONAL { ?i wdt:P577 ?d1 } OPTIONAL { ?i wdt:P580 ?d2 } BIND(COALESCE(?d1, ?d2) AS ?d)
          SERVICE wikibase:label { bd:serviceParam wikibase:language "$language,en" }
        } LIMIT 3000
    """.trimIndent()

    private class Part(val id: String, val imdb: String, val movie: Boolean, val title: String) { var date = Int.MAX_VALUE; val before = HashSet<String>() }

    internal fun collect(answer: String): List<FranchiseFind>? {
        val rows = parse(answer)?.at("results")?.at("bindings")?.list() ?: return null
        val series = LinkedHashMap<String, LinkedHashMap<String, Part>>()
        rows.forEach { row ->
            fun value(key: String) = row.at(key)?.text("value")
            val s = value("s") ?: return@forEach
            val i = value("i") ?: return@forEach
            val imdb = value("imdb")?.takeIf { IMDB.matches(it) } ?: return@forEach
            val title = value("iLabel")?.takeUnless { ITEM.matches(it) } ?: return@forEach
            val part = series.getOrPut(s) { LinkedHashMap() }.getOrPut(i) { Part(i, imdb, value("movie") == "1", title) }
            value("d")?.take(10)?.replace("-", "")?.toIntOrNull()?.let { if (it < part.date) part.date = it }
            value("prev")?.let(part.before::add)
        }
        // The widest one that is still a series of films and shows, not "everything by this studio".
        val best = series.values.filter { it.size in 2..MOST }.maxByOrNull { it.size } ?: return null
        val parts = best.values.distinctBy { it.imdb }
        val ids = parts.associateBy { it.id }
        val before = parts.associate { p -> p.id to p.before.filterTo(HashSet<String>()) { it in ids } as MutableSet<String> }
        return inOrder(parts, { it.id }, { it.date }, before).filter { it.date != Int.MAX_VALUE }
            .map { FranchiseFind(it.imdb, it.movie, it.title, it.date / 10_000) }.ifEmpty { null }
    }

    internal companion object {
        private const val ANILIST = "https://graphql.anilist.co"
        private const val IDS = "https://arm.haglund.dev/api/v2/ids"
        private const val WIKIDATA = "https://www.wikidata.org/w/api.php"
        private const val SPARQL = "https://query.wikidata.org/sparql"
        private const val MOST = 120
        private const val KNOWN = 20_000
        /** Recaps, other versions, spin-offs and guest appearances are not part of the story. */
        private val PARTS = setOf("PREQUEL", "SEQUEL", "PARENT", "SIDE_STORY")
        private val SERIES = setOf("TV", "ONA", "TV_SHORT")
        private val IMDB = Regex("tt\\d{7,10}")
        private val ITEM = Regex("Q\\d+")
        private val EXTRA = Regex("\\b(film|movie|filmreihe|filmserie|series|serie|franchise|saga|trilogy|trilogie|media|universe|universum|reihe)\\b")

        fun plain(text: String): String = text.lowercase().replace("&", " and ").map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
        private fun core(text: String): String = plain(EXTRA.replace(text.lowercase().substringBefore(" ("), " "))

        private fun encode(text: String): String = buildString {
            text.encodeToByteArray().forEach { b ->
                val c = b.toInt() and 0xFF
                if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) append(c.toChar()) else append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
            }
        }

        /** Everything after what has to come [before] it, and by date as far as that leaves a choice. */
        fun <T, K> inOrder(all: List<T>, id: (T) -> K, date: (T) -> Int, before: Map<K, Set<K>>): List<T> {
            val left = all.sortedBy(date).toMutableList()
            val done = HashSet<K>()
            val out = ArrayList<T>(all.size)
            while (left.isNotEmpty()) {
                // Two that each claim to come after the other: the date decides.
                val next = left.firstOrNull { t -> before[id(t)].orEmpty().all { it in done || id(t) in before[it].orEmpty() } } ?: left.first()
                left.remove(next)
                done += id(next)
                out += next
            }
            return out
        }

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private fun parse(text: String): JsonElement? = runCatching { json.parseToJsonElement(text) }.getOrNull()
        private fun JsonElement.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)?.takeUnless { it is JsonNull }
        private fun JsonElement.list(): List<JsonElement> = (this as? JsonArray).orEmpty()
        private fun JsonElement.text(key: String): String? = (at(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        private fun JsonElement.int(key: String): Int? = (at(key) as? JsonPrimitive)?.intOrNull
    }
}
