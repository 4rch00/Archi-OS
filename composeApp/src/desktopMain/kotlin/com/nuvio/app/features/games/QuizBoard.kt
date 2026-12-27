package com.nuvio.app.features.games

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One place on a board. */
internal data class QuizBest(val points: Int, val right: Int, val asked: Int, val date: String, val face: String, val name: String) {
    /** Right answers in percent. */
    val rate: Int get() = if (asked == 0) 0 else right * 100 / asked
}

/**
 * The best ten for each playing time. Only rounds everyone plays under the same conditions count:
 * by time, all categories, mixed level, without extra bombs, played to the end. What happens in the finale does not count.
 */
internal class QuizBoard(private val memory: QuizMemory) {
    fun top(minutes: Int): List<QuizBest> = memory.get("board$minutes").orEmpty().lines().mapNotNull(::read)

    /** The new entries that made it onto the board. */
    fun add(view: QuizView, today: String = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date())): List<QuizBest> {
        if (!counts(view.settings) || !view.complete) return emptyList()
        val fresh = view.players.filter { it.score > 0 && !it.out && !it.bot }
            .map { QuizBest(it.before ?: it.score, it.right, view.round + 1, today, it.avatar, it.name) }
        val best = (top(view.settings.minutes) + fresh).sortedByDescending { it.points }.take(PLACES)
        memory.put("board${view.settings.minutes}", best.joinToString("\n", transform = ::write))
        return fresh.filter { it in best }
    }

    private fun write(b: QuizBest) = listOf(b.points, b.right, b.asked, b.date, b.face, b.name).joinToString("|")

    private fun read(line: String): QuizBest? = line.split('|', limit = 6).takeIf { it.size == 6 }?.let { p ->
        QuizBest(p[0].toIntOrNull() ?: return null, p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: 0, p[3], p[4], p[5])
    }

    companion object {
        const val PLACES = 10
        val MINUTES = listOf(10, 20, 45)
        fun counts(s: QuizSettings): Boolean = s.minutes > 0 && s.categories.isEmpty() && s.level == 0 && !s.bomb
    }
}
