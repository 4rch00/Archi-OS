package com.nuvio.app.features.games

/**
 * Questions from Quizify by Markus Holzhäuser (MIT licence, its text stands at the top of the file):
 * category, level, question, right answer, two wrong ones and something worth knowing, with tabs between them.
 */
internal object QuizPack {
    const val SOURCE = "Quizify"

    private val read: Pair<List<QuizQuestion>, Map<String, String>> by lazy {
        val facts = HashMap<String, String>()
        val questions = runCatching {
            QuizPack::class.java.getResourceAsStream("/assets/games/fragen.txt")?.bufferedReader()?.useLines { lines ->
                lines.filter { !it.startsWith("#") }.map { it.split('\t') }.filter { it.size == 7 }.map { p ->
                    if (p[6].isNotEmpty()) facts[p[2]] = p[6]
                    QuizQuestion(p[0], p[2], p[3], listOf(p[4], p[5]), p[1].toInt())
                }.toList()
            }
        }.getOrNull().orEmpty()
        questions to facts
    }

    val questions: List<QuizQuestion> get() = read.first

    fun about(question: String): String? = read.second[question]
}
