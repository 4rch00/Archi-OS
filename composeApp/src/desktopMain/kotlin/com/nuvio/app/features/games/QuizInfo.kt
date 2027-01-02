package com.nuvio.app.features.games

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * A sentence or two about the answer, so everybody goes home a little wiser. They come from the German
 * Wikipedia, are fetched while people still think and only ever shown once the answer is out. What does
 * not clearly belong to the question is left away: no info is better than a wrong one.
 */
internal object QuizInfo {
    private const val MOST = 260
    private const val LEAST = 50
    private val found = ConcurrentHashMap<String, String>()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "quiz-info").apply { isDaemon = true } }

    /** Nothing that only makes sense as a number, a joke or a choice. */
    private fun worth(answer: String) = answer.length in 3..40 && answer.count(Char::isDigit) < 2 && answer.any(Char::isUpperCase)

    private fun key(question: String, answer: String) = "$answer\n$question"

    fun source(question: String) = if (QuizPack.about(question) != null) QuizPack.SOURCE else "Wikipedia"

    fun of(question: String, answer: String): String? = QuizPack.about(question) ?: found[key(question, answer)]?.takeIf { it.isNotEmpty() }

    /** Asked for once per question; without internet nothing happens at all. */
    fun prepare(question: String, answer: String) {
        if (QuizPack.about(question) != null || !worth(answer) || found.putIfAbsent(key(question, answer), "") != null) return
        if (found.size > 600) found.clear()
        worker.execute { runCatching { fetch(question, answer) }.getOrNull()?.let { found[key(question, answer)] = it } }
    }

    private fun fetch(question: String, answer: String): String? {
        val words = stems(question, answer)
        val look = URLEncoder.encode((listOf("\"$answer\"") + words.take(3)).joinToString(" "), "UTF-8")
        val address = "https://de.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&redirects=1&prop=extracts&exintro=1&explaintext=1&exsentences=3&generator=search&gsrlimit=1&gsrsearch=$look"
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 7_000
        connection.setRequestProperty("User-Agent", "ArchiOS-Quiz/1.0 (https://github.com/4rch00/Archi-OS)")
        try {
            if (connection.responseCode != 200) return null
            val text = connection.inputStream.use { stream -> ByteArray(60_000).let { b -> var n = 0; while (n < b.size) { val r = stream.read(b, n, b.size - n); if (r < 0) break; n += r }; String(b, 0, n, Charsets.UTF_8) } }
            return checked(field(text, "title") ?: return null, field(text, "extract") ?: return null, answer, words)
        } finally {
            connection.disconnect()
        }
    }

    /** The one text field there is to read; a whole reader for that would be too much. */
    internal fun field(json: String, name: String): String? {
        val start = json.indexOf("\"$name\":\"").takeIf { it >= 0 }?.plus(name.length + 4) ?: return null
        val out = StringBuilder()
        var i = start
        while (i < json.length) {
            val c = json[i++]
            if (c == '"') return out.toString()
            if (c != '\\') { out.append(c); continue }
            when (val e = json.getOrNull(i++) ?: return null) {
                'n', 't', 'r' -> out.append(' ')
                'u' -> { out.append(json.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                else -> out.append(e)
            }
        }
        return null
    }

    private val Common = setOf("welche", "welcher", "welches", "welchem", "welchen", "heißt", "heisst", "wurde", "wurden", "diese", "dieser", "dieses", "einem", "einer", "eines", "nicht", "unter", "durch", "gehört", "liegt", "befindet", "genannt", "nennt", "steht", "kommt", "macht", "haben", "zwischen")

    /** The beginnings of the words that say what the question is about. */
    internal fun stems(question: String, answer: String): List<String> {
        val own = answer.lowercase()
        return question.split(Regex("[^\\p{L}]+")).filter { it.length >= 5 }.map { it.lowercase() }.filter { it !in Common && it !in own }.distinct().sortedByDescending { it.length }
    }

    /** Only when the page is about the answer and has something to do with the question; then short and clean. */
    internal fun checked(title: String, extract: String, answer: String, words: List<String>): String? {
        val low = extract.lowercase()
        val name = answer.lowercase().removePrefix("der ").removePrefix("die ").removePrefix("das ")
        if (name !in title.lowercase() && title.lowercase().substringBefore(" (") !in name) return null
        if (words.isNotEmpty() && words.none { it.take(5) in low }) return null
        if ("bezeichnet:" in low || "steht für:" in low || "folgender personen" in low) return null
        // What is in brackets is pronunciation and dates of birth; nobody reads that from the sofa.
        var clean = extract
        while (true) { val next = clean.replace(Regex("\\s*[(\\[][^()\\[\\]]*[)\\]]"), ""); if (next == clean) break; clean = next }
        clean = clean.replace(Regex("\\s+"), " ").replace(" ,", ",").trim()
        if (clean.length > MOST) {
            val end = Regex("[.!?](?= \\p{Lu})").findAll(clean.take(MOST + 1)).map { it.range.first }.filter { it > LEAST && clean.getOrNull(it - 2) != ' ' && clean.getOrNull(it - 2) != '.' }.lastOrNull()
            clean = if (end != null) clean.take(end + 1) else clean.take(MOST).substringBeforeLast(' ').trimEnd(',', ';') + " …"
        }
        return clean.takeIf { it.length >= LEAST }
    }
}
