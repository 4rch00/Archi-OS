package com.nuvio.app.features.youtube

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.core.i18n.tr
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One radio station. [about]: what it plays, in a few words. */
@Serializable
internal data class RadioStation(val id: String, val name: String, val url: String, val picture: String = "", val about: String = "", val country: String = "")

/**
 * Radio stations from the open list of radio-browser.info, which everybody may use without signing in.
 * What somebody marked or heard last is kept for the whole account.
 */
internal object Radio {
    const val MINE = "mine"
    const val WORLD = ""
    private const val KEY = "archi_radio"
    private const val RECENT = 12

    @Serializable
    private data class Kept(val stars: List<RadioStation> = emptyList(), val recent: List<RadioStation> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var kept by mutableStateOf(Kept())
    private var job: Job? = null
    private var opened = false

    /** Which server of the list answered last; they all know the same. */
    private var servers = listOf("de1", "de2", "fi1", "nl1")

    val stars: List<RadioStation> get() = kept.stars
    val mine: List<RadioStation> get() = (kept.stars + kept.recent).distinctBy { it.id }

    /** The own country first, then the neighbours that speak the same, then everything. */
    val places: List<Pair<String, String>> = run {
        val own = Locale.getDefault().country.takeIf { it.length == 2 } ?: "DE"
        val near = if (own in German) German else emptyList()
        (listOf(own) + near).distinct().map { it to Locale("", it).getDisplayCountry(Locale.getDefault()) } + (WORLD to "")
    }

    val kinds = listOf("pop", "rock", "dance", "hip hop", "80s", "90s", "schlager", "jazz", "classical", "chillout", "news", "talk")

    private val German get() = listOf("AT", "DE", "CH")

    suspend fun open() {
        if (!opened) {
            opened = true
            read(RadioPlatform.load(KEY))
        }
        if (job?.isActive == true) return
        runCatching { RadioPlatform.fromAccount(KEY) }.getOrNull()?.takeIf { it.isNotBlank() && it != json.encodeToString(Kept.serializer(), kept) }?.let {
            read(it)
            RadioPlatform.save(KEY, it)
        }
    }

    private fun read(text: String?) {
        if (!text.isNullOrBlank()) runCatching { json.decodeFromString(Kept.serializer(), text) }.onSuccess { kept = it }
    }

    private fun keep(next: Kept) {
        kept = next
        val text = json.encodeToString(Kept.serializer(), next)
        RadioPlatform.save(KEY, text)
        job?.cancel()
        job = scope.launch {
            delay(1_500)
            runCatching { RadioPlatform.toAccount(KEY, text) }
        }
    }

    fun star(station: RadioStation) = keep(kept.copy(stars = if (kept.stars.any { it.id == station.id }) kept.stars.filter { it.id != station.id } else kept.stars + station))

    fun heard(station: RadioStation) {
        keep(kept.copy(recent = (listOf(station) + kept.recent.filter { it.id != station.id }).take(RECENT)))
        // The list asks to be told, so its order says what is really listened to.
        scope.launch { ask("json/url/${station.id}") }
    }

    /** The most heard ones first. Null: the list could not be reached. */
    suspend fun find(name: String, country: String, kind: String?): List<RadioStation>? = withContext(Dispatchers.IO) {
        val query = buildList {
            add("limit=150&hidebroken=true&order=clickcount&reverse=true")
            if (name.isNotBlank()) add("name=" + URLEncoder.encode(name.trim(), "UTF-8"))
            if (country.isNotEmpty()) add("countrycode=$country")
            if (kind != null) add("tag=" + URLEncoder.encode(kind, "UTF-8"))
        }.joinToString("&")
        ask("json/stations/search?$query")?.let(::stations)
    }

    internal fun stations(text: String): List<RadioStation>? = runCatching {
        json.parseToJsonElement(text).jsonArray.mapNotNull { entry ->
            val o = entry.jsonObject
            fun word(key: String) = o[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val url = word("url_resolved").ifEmpty { word("url") }
            // Streams in pieces need another player than the one for music.
            if (word("stationuuid").isEmpty() || word("name").isEmpty() || !url.startsWith("http") || o["hls"]?.jsonPrimitive?.intOrNull == 1) return@mapNotNull null
            val bits = o["bitrate"]?.jsonPrimitive?.intOrNull ?: 0
            val about = word("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() && it.length <= 18 }.take(3).joinToString(" · ")
            RadioStation(word("stationuuid"), word("name").replace(Regex("\\s+"), " "), url, word("favicon").takeIf { it.startsWith("http") }.orEmpty(), listOf(about, if (bits > 0) "$bits kbit/s" else "").filter { it.isNotEmpty() }.joinToString(" · "), word("countrycode"))
        }.distinctBy { it.name.lowercase().filter(Char::isLetterOrDigit).ifEmpty { it.id } }.distinctBy { it.url }
    }.getOrNull()

    /** What the station says is on right now. It tucks that in between the sound; one look is enough, then the line is closed. */
    suspend fun song(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            (URL(url).openConnection() as HttpURLConnection).run {
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("Icy-MetaData", "1")
                try {
                    val sound = getHeaderField("icy-metaint")?.trim()?.toIntOrNull()?.takeIf { it in 1..200_000 } ?: return@run null
                    java.io.DataInputStream(inputStream).let { stream ->
                        stream.readFully(ByteArray(sound))
                        val words = ByteArray(stream.readUnsignedByte() * 16).also(stream::readFully)
                        title(words)
                    }
                } finally { disconnect() }
            }
        }.getOrNull()
    }

    /** From "StreamTitle='Somebody - Something';StreamUrl='';". */
    internal fun title(words: ByteArray): String? {
        val text = String(words, Charsets.UTF_8).let { if ('\uFFFD' in it) String(words, Charsets.ISO_8859_1) else it }
        return text.substringAfter("StreamTitle='", "").substringBefore("';").trim(' ', '-', '\u0000').takeIf { it.length in 3..160 && it.any(Char::isLetter) }
    }

    private fun ask(path: String): String? {
        for (server in servers) {
            val text = runCatching {
                (URL("https://$server.api.radio-browser.info/$path").openConnection() as HttpURLConnection).run {
                    connectTimeout = 5_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", "4R0S/1.0 (github.com/4rch00/Archi-OS)")
                    try { if (responseCode == 200) inputStream.bufferedReader().use { it.readText() } else null } finally { disconnect() }
                }
            }.getOrNull() ?: continue
            servers = listOf(server) + (servers - server)
            return text
        }
        return null
    }

    fun label(kind: String): String = when (kind) {
        "pop" -> "Pop"; "rock" -> "Rock"; "dance" -> "Dance"; "hip hop" -> "Hip-Hop"; "80s" -> tr("80s"); "90s" -> tr("90s"); "schlager" -> "Schlager"
        "jazz" -> "Jazz"; "classical" -> tr("Classical"); "chillout" -> "Chill"; "news" -> tr("News"); else -> "Talk"
    }
}
