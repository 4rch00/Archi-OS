package com.nuvio.tv.core.tmdb

import java.net.HttpURLConnection
import java.net.URL

/** A title's TMDB number from Wikidata, free and without a key. Plugins need it, and most people have no TMDB key. */
internal object WikidataNumbers {
    private val asked = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Blocking; call off the main thread. */
    fun tmdb(imdbId: String, series: Boolean): Int? {
        if (!Regex("tt\\d{5,10}").matches(imdbId)) return null
        val key = "$imdbId:$series"
        asked[key]?.let { return it.takeIf { number -> number > 0 } }
        val query = "SELECT%20%3Fn%20WHERE%20%7B%3Ff%20wdt%3AP345%20%22$imdbId%22%3B%20wdt%3A${if (series) "P4983" else "P4947"}%20%3Fn%7D%20LIMIT%201"
        val answer = runCatching {
            (URL("https://query.wikidata.org/sparql?format=json&query=$query").openConnection() as HttpURLConnection).run {
                connectTimeout = 8_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "ArchiOS/1.0 (https://github.com/4rch00/Archi-OS)")
                setRequestProperty("Accept", "application/sparql-results+json")
                try { if (responseCode == 200) inputStream.bufferedReader().use { it.readText() } else null } finally { disconnect() }
            }
        }.getOrNull() ?: return null
        return read(answer).also { asked[key] = it ?: 0 }
    }

    internal fun read(answer: String): Int? = Regex("\"value\"\\s*:\\s*\"(\\d{1,9})\"").find(answer)?.groupValues?.get(1)?.toIntOrNull()
}
