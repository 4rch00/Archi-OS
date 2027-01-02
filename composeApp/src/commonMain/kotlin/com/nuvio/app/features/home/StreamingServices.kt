package com.nuvio.app.features.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One streaming service as TMDB knows it in this country. [word]: its name as it writes it, in white; null: only the [icon]. */
@Serializable
internal data class StreamingService(val id: Int, val name: String, val icon: String, val word: String? = null)

/**
 * The streaming services on the start page: which there are in this country, which somebody wants to see and in
 * which order. Nothing of them is part of the app; names and signs come from TMDB, who has what from JustWatch.
 */
internal object StreamingServices {
    /** What a folder of titles is asked for under. */
    const val COLLECTION = "archi_streaming"
    /** More would be too small to read. */
    const val MOST = 9

    @Serializable
    private data class Saved(val region: String = "", val day: Long = 0, val all: List<StreamingService> = emptyList())

    @Serializable
    private data class Choice(val on: Boolean = true, val ids: List<Int>? = null)

    private val json = Json { ignoreUnknownKeys = true }
    private val one = Mutex()
    private var store: (String) -> Unit = {}
    private var keep: (String) -> Unit = {}
    private var saved = Saved()
    private var choice by mutableStateOf(Choice())
    var region = "DE"
        private set

    /** All there are here, the best known first. */
    var all by mutableStateOf<List<StreamingService>>(emptyList())
        private set

    val on: Boolean get() = choice.on
    /** In the order they are shown in. */
    val chosen: List<StreamingService> get() = choice.ids?.let { ids -> ids.mapNotNull { id -> all.firstOrNull { it.id == id } } } ?: all.filter { it.id in Known }.take(8).ifEmpty { all.take(6) }

    /** [list] and [picked] as they were given to [store] and [keep] before. */
    fun start(region: String, list: String?, picked: String?, store: (String) -> Unit, keep: (String) -> Unit) {
        if (region.length == 2) this.region = region.uppercase()
        saved = runCatching { json.decodeFromString(Saved.serializer(), list.orEmpty()) }.getOrDefault(Saved())
        if (saved.region == this.region) all = saved.all
        take(picked)
        this.store = store
        this.keep = keep
    }

    /** What was chosen on another device of the account. */
    fun take(picked: String?) {
        if (!picked.isNullOrBlank()) runCatching { json.decodeFromString(Choice.serializer(), picked) }.onSuccess { choice = it }
    }

    private fun choose(next: Choice) {
        choice = next
        keep(json.encodeToString(Choice.serializer(), next))
    }

    fun show(on: Boolean) = choose(choice.copy(on = on))

    fun toggle(id: Int) {
        val now = chosen.map { it.id }
        choose(choice.copy(ids = if (id in now) now - id else (now + id).takeLast(MOST)))
    }

    /** These, in this order. */
    fun pick(ids: List<Int>) = choose(choice.copy(ids = ids.take(MOST)))

    /** One place to the left or right. */
    fun move(id: Int, by: Int) {
        val now = chosen.map { it.id }.toMutableList()
        val at = now.indexOf(id)
        if (at < 0 || at + by !in now.indices) return
        now.add(at + by, now.removeAt(at))
        choose(choice.copy(ids = now))
    }

    /** Looked up once a week. [ask]: TMDB's answer to a path with its parameters. */
    suspend fun load(today: Long, ask: suspend (path: String, query: Map<String, String>) -> String?) = one.withLock {
        if (saved.region == region && saved.all.isNotEmpty() && today - saved.day in 0..7) return@withLock
        val found = LinkedHashMap<Int, Pair<StreamingService, Int>>()
        for (kind in listOf("movie", "tv")) {
            val text = ask("watch/providers/$kind", mapOf("watch_region" to region)) ?: return@withLock
            read(text, region).forEach { (service, place) -> if (service.id !in found) found[service.id] = service to place }
        }
        if (found.isEmpty()) return@withLock
        val known = Known.keys.toList()
        val sorted = found.values.sortedBy { (s, place) -> known.indexOf(s.id).let { if (it >= 0) it else 1_000 + place } }.map { it.first }
            // The same service under another number.
            .distinctBy { it.name.lowercase().filter(Char::isLetterOrDigit) }.take(60)
        val named = sorted.map { s -> Known[s.id]?.takeIf { it > 0 }?.let { network -> ask("network/$network", emptyMap())?.let(::wordOf) }?.let { s.copy(word = it) } ?: s }
        all = named
        saved = Saved(region, today, named)
        store(json.encodeToString(Saved.serializer(), saved))
    }

    /** The services of one answer with their place in this country; channels sold inside of others are left out. */
    internal fun read(text: String, region: String): List<Pair<StreamingService, Int>> = runCatching {
        json.parseToJsonElement(text).jsonObject["results"]?.jsonArray.orEmpty().mapNotNull { entry ->
            val o = entry.jsonObject
            val id = o["provider_id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val name = o["provider_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val icon = o["logo_path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (name.isEmpty() || Inside.containsMatchIn(name)) return@mapNotNull null
            val place = (o["display_priorities"] as? JsonObject)?.get(region)?.jsonPrimitive?.intOrNull ?: o["display_priority"]?.jsonPrimitive?.intOrNull ?: 999
            StreamingService(id, name, icon) to place
        }
    }.getOrDefault(emptyList())

    private fun wordOf(text: String): String? = runCatching { json.parseToJsonElement(text).jsonObject["logo_path"]?.jsonPrimitive?.contentOrNull }.getOrNull()

    fun iconOf(service: StreamingService) = "https://image.tmdb.org/t/p/w154${service.icon}"
    fun wordOf(service: StreamingService) = service.word?.let { "https://image.tmdb.org/t/p/w500_filter(duotone,ffffff,e0e0e0)${it.replace(".svg", ".png")}" }

    /** How large a name is written that has no lettering: short ones as large as the others' letters. */
    fun letters(name: String): Int = when { name.length <= 4 -> 26; name.length <= 8 -> 20; name.length <= 13 -> 16; else -> 13 }

    private val Inside = Regex("(amazon|apple tv|roku) ?(premium )?channel|with ads|mit werbung|amazon video|basic|kids", RegexOption.IGNORE_CASE)

    /** The well known ones first, and under which number TMDB has their name as they write it; 0: only the sign. */
    private val Known = linkedMapOf(
        8 to 213, 9 to 1024, 119 to 1024, 337 to 2739, 350 to 2552, 1899 to 3186, 531 to 4330, 30 to 0, 29 to 0, 298 to 0, 421 to 0, 304 to 0, 283 to 1112, 178 to 0, 15 to 453, 386 to 3353, 192 to 0,
    )
}
