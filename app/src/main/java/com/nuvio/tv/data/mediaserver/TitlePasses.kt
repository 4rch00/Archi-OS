package com.nuvio.tv.data.mediaserver

import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val Titles = TitlePasses(
    get = { url ->
        withContext(Dispatchers.IO) {
            val http = java.net.URL(url).openConnection().apply {
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("User-Agent", "Archi-OS (https://github.com/4rch00/Archi-OS)")
            }
            http.getInputStream().bufferedReader().use { it.readText() }
        }
    },
    read = { ServerMemory.passes?.getString("all", null) },
    write = { ServerMemory.passes?.edit()?.putString("all", it)?.apply() },
    now = System::currentTimeMillis,
)

/** Everything a title is called: its numbers in the big lists, its names in German, English and the original, its year. */
@Serializable
internal data class TitlePass(
    val series: Boolean,
    val imdb: String,
    val tmdb: Long? = null,
    val tvdb: Long? = null,
    val names: List<String> = emptyList(),
    val year: Int? = null,
)

/**
 * Whatever catalogue a poster comes from, in whatever language and with whatever number: this finds out which
 * title it is. It asks Wikidata, which is open, needs no key and knows the names in every language. What was found
 * is kept on the device.
 */
internal class TitlePasses(
    private val get: suspend (url: String) -> String,
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val now: () -> Long,
) {
    private val format = ListSerializer(TitlePass.serializer())
    private val json = Json { ignoreUnknownKeys = true }
    private val lanes = List(8) { Mutex() }
    private val keeping = Mutex()
    private val kept = MutableStateFlow<List<TitlePass>?>(null)
    private val missed = MutableStateFlow<Map<String, Long>>(emptyMap())

    private suspend fun all(): List<TitlePass> = kept.value ?: keeping.withLock {
        kept.value ?: runCatching { read()?.let { json.decodeFromString(format, it) } }.getOrNull().orEmpty().also { kept.value = it }
    }

    suspend fun find(series: Boolean, imdb: String? = null, tmdb: Long? = null, name: String? = null, year: Int? = null): TitlePass? {
        val called = name?.replace(YEAR_BEHIND, "")?.trim()?.takeIf { it.bare().isNotEmpty() }
        val key = "$series|$imdb|$tmdb|${called?.bare()}|$year"
        return lanes[(key.hashCode() and Int.MAX_VALUE) % lanes.size].withLock {
            known(series, imdb, tmdb, called, year)?.let { return it }
            missed.value[key]?.let { if (now() - it < MISSED_MS) return null }
            var answered = false
            val pass = withTimeoutOrNull(WAIT_MS) {
                try {
                    val byNumber = when {
                        imdb != null -> titles("haswbstatement:P345=$imdb").firstOrNull { it.imdb == imdb }
                        tmdb != null -> titles("haswbstatement:${if (series) TMDB_SERIES else TMDB_FILM}=$tmdb").firstOrNull { it.series == series && it.tmdb == tmdb }
                        else -> null
                    }
                    (byNumber ?: called?.takeIf { imdb == null }?.let { byName(series, it, year) }).also { answered = true }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    null
                }
            }
            if (pass != null) keep(pass) else if (answered) missed.update { (if (it.size > 300) emptyMap() else it) + (key to now()) }
            pass
        }
    }

    private suspend fun known(series: Boolean, imdb: String?, tmdb: Long?, name: String?, year: Int?): TitlePass? {
        val all = all()
        return when {
            imdb != null -> all.firstOrNull { it.imdb == imdb }
            tmdb != null -> all.firstOrNull { it.series == series && it.tmdb == tmdb }
            name != null && year != null -> all.singleOrNull { it.series == series && it.year == year && it.isCalled(name) }
            else -> null
        }
    }

    private suspend fun keep(pass: TitlePass) = keeping.withLock {
        val next = (listOf(pass) + kept.value.orEmpty().filter { it.imdb != pass.imdb }).take(MOST)
        kept.value = next
        runCatching { write(json.encodeToString(format, next)) }
        Unit
    }

    private suspend fun byName(series: Boolean, name: String, year: Int?): TitlePass? {
        val quoted = name.replace("\"", " ").trim()
        val same = titles("\"$quoted\" haswbstatement:${if (series) TMDB_SERIES else TMDB_FILM}").filter { it.series == series && it.isCalled(name) }
        if (year == null) return same.singleOrNull()
        return same.singleOrNull { it.year == year } ?: same.singleOrNull { it.year != null && abs(it.year - year) <= 1 }
    }

    private fun TitlePass.isCalled(name: String): Boolean = name.bare().let { asked -> names.any { it.bare() == asked } }

    private suspend fun titles(search: String): List<TitlePass> {
        val found = json.parseToJsonElement(get("$API?action=query&list=search&srlimit=12&srprop=&format=json&srsearch=${search.percent()}"))
        val ids = found.at("query").at("search").list().mapNotNull { it.at("title").text() }.filter { it.startsWith("Q") }
        if (ids.isEmpty()) return emptyList()
        val whole = json.parseToJsonElement(
            get("$API?action=wbgetentities&props=labels%7Caliases%7Cclaims&languages=de%7Cen%7Cmul&format=json&ids=${ids.joinToString("%7C")}"),
        )
        return ids.mapNotNull { whole.at("entities").at(it)?.toPass() }
    }

    private fun JsonElement.toPass(): TitlePass? {
        fun values(property: String) = at("claims").at(property).list().mapNotNull { it.at("mainsnak").at("datavalue").at("value") }
        val imdb = values("P345").firstNotNullOfOrNull { v -> v.text()?.takeIf { it.startsWith("tt") } } ?: return null
        val tmdbSeries = values(TMDB_SERIES).firstNotNullOfOrNull { it.text()?.toLongOrNull() }
        val tmdbFilm = values(TMDB_FILM).firstNotNullOfOrNull { it.text()?.toLongOrNull() }
        val series = tmdbSeries != null || tmdbFilm == null && values("P580").isNotEmpty()
        val names = listOf("de", "en", "mul").flatMap { language ->
            listOfNotNull(at("labels").at(language).at("value").text()) + at("aliases").at(language).list().mapNotNull { it.at("value").text() }
        } + values("P1476").mapNotNull { it.at("text").text() }
        val years = (values("P577") + values("P580")).mapNotNull { it.at("time").text()?.drop(1)?.take(4)?.toIntOrNull() }
        return TitlePass(series, imdb, if (series) tmdbSeries else tmdbFilm, values("P4835").firstNotNullOfOrNull { it.text()?.toLongOrNull() },
            names.filter { it.isNotBlank() }.distinctBy { it.bare() }.take(20), years.minOrNull())
    }

    private fun JsonElement?.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)
    private fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray).orEmpty()
    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun String.percent(): String = encodeToByteArray().joinToString("") { "%" + (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }

    private companion object {
        const val API = "https://www.wikidata.org/w/api.php"
        const val TMDB_FILM = "P4947"
        const val TMDB_SERIES = "P4983"
        const val WAIT_MS = 7_000L
        const val MISSED_MS = 30 * 60_000L
        const val MOST = 500
        val YEAR_BEHIND = Regex("\\s*\\((19|20)\\d\\d\\)\\s*$")
    }
}

/** Only what is spoken: no case, no accents of punctuation, no spaces. */
internal fun String.bare(): String = lowercase().replace("&", "und").replace(" and ", " und ").filter { it.isLetterOrDigit() }
