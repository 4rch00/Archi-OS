package com.nuvio.app.features.games

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * More questions, new every week: facts from Wikidata (free for everyone, CC0), put together and
 * checked in this project's own repository. The app keeps the last list, so a game never waits for
 * the internet; without a list there are the built-in questions.
 */
internal object QuizOnline {
    private const val SOURCE = "https://raw.githubusercontent.com/4rch00/Archi-OS/quiz-data/fragen.txt"
    private const val FRESH_MS = 3 * 24 * 60 * 60_000L
    private const val MOST_BYTES = 3_000_000
    private const val FEWEST_TABLES = 5

    @Volatile
    var tables: List<QuizFacts.Table> = emptyList()
        private set
    private var started = false

    /** Reads the kept list and looks for a newer one, both beside the app's own work. */
    @Synchronized
    fun start(folder: File?) {
        if (folder == null || started) return
        started = true
        thread(isDaemon = true, name = "quiz-questions") {
            val kept = File(folder, "quiz-facts.txt")
            runCatching { if (kept.isFile) use(read(kept.readText())) }
            if (kept.isFile && System.currentTimeMillis() - kept.lastModified() < FRESH_MS) return@thread
            runCatching {
                val text = download()
                val fresh = read(text)
                if (fresh.size < FEWEST_TABLES) return@runCatching
                folder.mkdirs()
                val part = File(folder, "quiz-facts.part")
                part.writeText(text)
                if (!part.renameTo(kept)) part.copyTo(kept, overwrite = true).also { part.delete() }
                use(fresh)
            }
        }
    }

    private fun use(found: List<QuizFacts.Table>) {
        if (found.isEmpty()) return
        tables = found
        // Worked out here, so nobody waits for it when a round starts.
        QuizQuestions.all
    }

    private fun download(): String {
        val connection = URL(SOURCE).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        try {
            check(connection.responseCode == 200)
            val bytes = connection.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    check(out.size() <= MOST_BYTES)
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    /** One table a line: category, level, family, question, question the other way round, facts; with tabs between them. */
    fun read(text: String): List<QuizFacts.Table> = text.lineSequence().mapNotNull { line ->
        val p = line.split('\t')
        if (p.size != 6 || p[0] !in QuizQuestions.categories || '%' !in p[3]) return@mapNotNull null
        val level = p[1].toIntOrNull()?.takeIf { it in 1..3 } ?: return@mapNotNull null
        runCatching { QuizFacts.Table(p[0], level, p[2], p[3], p[4].takeIf { '%' in it }, p[5]) }.getOrNull()
            ?.takeIf { t -> t.pairs.all { it.first.isNotEmpty() && it.second.isNotEmpty() } && t.pairs.map { it.second }.distinct().size >= 4 }
    }.toList()
}
