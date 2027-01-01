package com.nuvio.app.features.games

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * German titles for the films of the own collection, and where they take place: many servers only know the
 * English names. Asked at Wikidata by the films' IMDb numbers; without internet the server's names stay.
 */
internal object QuizTitles {
    class Found(val title: String, val places: List<String>)

    private val Number = Regex("tt\\d{7,10}")

    fun german(films: List<QuizFilm>): List<QuizFilm> {
        val known = films.map { it.imdb }.filter(Number::matches).distinct().chunked(120).fold(emptyMap<String, Found>()) { all, some -> all + runCatching { read(ask(some)) }.getOrDefault(emptyMap()) }
        return films.map { film -> known[film.imdb]?.let { film.copy(title = it.title, english = film.title, places = it.places) } ?: film }
    }

    private fun ask(numbers: List<String>): String {
        val query = "SELECT ?i (SAMPLE(STR(?t)) AS ?title) (GROUP_CONCAT(DISTINCT STR(?p); separator=\"|\") AS ?places) WHERE { VALUES ?i { ${numbers.joinToString(" ") { "\"$it\"" }} } " +
            "?f wdt:P345 ?i . ?f rdfs:label ?t . FILTER(LANG(?t) = \"de\") OPTIONAL { ?f wdt:P840 ?o . ?o rdfs:label ?p . FILTER(LANG(?p) = \"de\") } } GROUP BY ?i"
        val connection = URL("https://query.wikidata.org/sparql").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 6_000
        connection.readTimeout = 12_000
        connection.setRequestProperty("User-Agent", "ArchiOS-Quiz/1.0 (https://github.com/4rch00/Archi-OS)")
        connection.setRequestProperty("Accept", "text/tab-separated-values")
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        try {
            connection.outputStream.use { it.write(("query=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.US_ASCII)) }
            return if (connection.responseCode == 200) connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8) else ""
        } finally {
            connection.disconnect()
        }
    }

    internal fun read(table: String): Map<String, Found> = table.lineSequence().drop(1).mapNotNull { line ->
        val parts = line.split('\t').map { it.trim().substringBeforeLast('"', "").removePrefix("\"").replace("\\\"", "\"") }
        if (parts.size < 3 || !Number.matches(parts[0]) || parts[1].isBlank()) null
        else parts[0] to Found(parts[1].substringBefore(" ("), parts[2].split('|').filter { it.isNotBlank() && it.length <= 30 })
    }.toMap()
}
