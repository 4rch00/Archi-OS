package com.nuvio.app.features.games

import kotlin.random.Random

/**
 * Whose turn it is among the themes. Every theme comes once before one comes again, however many
 * questions it has: otherwise capitals and rivers alone would fill half of every evening.
 */
internal class QuizWheel(private val random: Random) {
    private var bag: List<String> = emptyList()
    private var last = ""

    /** One of [open], which must not be empty. */
    fun next(open: Set<String>): String {
        val hit = bag.firstOrNull { it in open && it != last } ?: open.shuffled(random).let { all ->
            bag = all
            all.firstOrNull { it != last } ?: all.first()
        }
        bag = bag - hit
        last = hit
        return hit
    }

    /** [count] of [all]: the themes in turn, the order within one theme stays. */
    fun <T> deal(all: List<T>, count: Int, theme: (T) -> String): List<T> {
        val open = all.groupBy(theme).mapValuesTo(LinkedHashMap()) { ArrayDeque(it.value) }
        val dealt = ArrayList<T>(count)
        while (dealt.size < count && open.isNotEmpty()) {
            val name = next(open.keys)
            val left = open.getValue(name)
            dealt += left.removeFirst()
            if (left.isEmpty()) open -= name
        }
        return dealt
    }

    companion object {
        private val Places = setOf(
            "Ort", "See", "Landeshauptstadt", "Hauptstadt", "Fluss", "Berg", "Insel", "Kontinent", "Museum", "Skiort", "Olympiastadt", "Firmenland", "Heimatland", "Stadion", "Heimstadion", "Stadt", "Währung",
        )

        /** Everything about where something lies is one theme, whatever it is filed under. */
        fun theme(category: String, family: String): String = if (category == "Geografie" || category == "Städte & Bauwerke" || family in Places) "Geografie" else category

        fun of(q: QuizQuestion): String = theme(q.category, q.family)
        fun of(t: QuizFacts.Table): String = theme(t.category, t.family)

        /** One of [all] by chance, every theme as likely as the others. */
        fun <T> any(all: List<T>, random: Random, theme: (T) -> String): T = all.groupBy(theme).values.random(random).random(random)
    }
}
