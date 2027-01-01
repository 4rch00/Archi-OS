package com.nuvio.app.features.tmdb

import com.nuvio.app.features.addons.httpGetTextWithHeaders

/** A title's TMDB number from Wikidata, free and without a key. Plugins need it, and most people have no TMDB key. */
internal object WikidataNumbers {
    private val asked = HashMap<String, String?>()

    suspend fun tmdb(imdbId: String, type: String): String? {
        if (!Regex("tt\\d{5,10}").matches(imdbId)) return null
        val series = type == "tv"
        val key = "$imdbId:$series"
        if (key in asked) return asked[key]
        val query = "SELECT%20%3Fn%20WHERE%20%7B%3Ff%20wdt%3AP345%20%22$imdbId%22%3B%20wdt%3A${if (series) "P4983" else "P4947"}%20%3Fn%7D%20LIMIT%201"
        val answer = runCatching {
            httpGetTextWithHeaders("https://query.wikidata.org/sparql?format=json&query=$query", mapOf("User-Agent" to "ArchiOS/1.0 (https://github.com/4rch00/Archi-OS)", "Accept" to "application/sparql-results+json"))
        }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; return null }
        return read(answer).also { asked[key] = it }
    }

    internal fun read(answer: String): String? = Regex("\"value\"\\s*:\\s*\"(\\d{1,9})\"").find(answer)?.groupValues?.get(1)
}
