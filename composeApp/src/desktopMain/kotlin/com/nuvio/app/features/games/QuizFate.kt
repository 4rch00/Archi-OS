package com.nuvio.app.features.games

import kotlin.random.Random

/** What chance does to an ordinary question: it sets people against each other, or simply gets on their nerves. */
internal enum class FateKind(val icon: String, val needs: Int) {
    DUEL("⚔️", 2), REVENGE("👑", 3), ALONE("🦁", 3), SIDES("🛡️", 4), SWAP("🔁", 2), LUCKY("🍀", 2), UNLUCKY("🐈‍⬛", 2), PEST("😈", 2), PLAGUE("🌪️", 2)
}

/** [one] against [other], or the one it hits; [pest]: what happens on the phones. [result]: how it ended, once that is known. */
internal data class Fate(val kind: FateKind, val one: List<String>, val other: List<String> = emptyList(), val pest: QuizJoker? = null, val result: String = "") {
    fun text(view: QuizView): String {
        fun names(of: List<String>) = of.mapNotNull { id -> view.players.firstOrNull { it.id == id }?.name }.let { if (it.size > 2) it.dropLast(1).joinToString(", ") + " und " + it.last() else it.joinToString(" und ") }
        val a = names(one)
        val b = names(other)
        return kind.icon + " " + when (kind) {
            FateKind.DUEL -> "Duell! $a gegen $b: Wer schneller richtig liegt, nimmt dem anderen $DUEL Punkte ab."
            FateKind.REVENGE -> "Der Letzte fordert den Ersten! $a gegen $b um $REVENGE Punkte."
            FateKind.ALONE -> "$a gegen alle! Weiß es $a besser als die Mehrheit, gibt es $ALONE Punkte."
            FateKind.SIDES -> "$a gegen $b! Die Seite mit mehr Richtigen bekommt je $SIDES Punkte."
            FateKind.SWAP -> "Verdreht! $a und $b bekommen die Punkte des anderen."
            FateKind.LUCKY -> "Glückspilz! Für $a zählt diese Frage doppelt. Einfach so."
            FateKind.UNLUCKY -> "Pechvogel! Für $a zählt diese Frage nur halb. Pech gehabt."
            FateKind.PEST -> "Das Schicksal nervt $a: ${pest?.title}!"
            FateKind.PLAGUE -> "Pech für alle: ${pest?.title} auf jedem Handy!"
        }
    }

    /** The points once the answers are out. Nobody falls below nothing, and whoever gains gets only what the other one has. */
    fun settle(view: QuizView): QuizView {
        val at = view.players.associateBy { it.id }
        fun right(id: String) = at[id]?.let { it.choice != null && it.choice == view.rightChoice } == true
        fun name(id: String) = at[id]?.name.orEmpty()
        val more = HashMap<String, Int>()
        fun give(id: String, points: Int) { more.merge(id, points, Int::plus) }
        var said = ""
        when (kind) {
            FateKind.DUEL, FateKind.REVENGE -> {
                val (a, b) = one.first() to other.first()
                val winner = when {
                    right(a) && right(b) -> if (at.getValue(a).took <= at.getValue(b).took) a else b
                    right(a) -> a
                    right(b) -> b
                    else -> null
                }
                if (winner == null) said = "Keiner von beiden wusste es. Peinlich." else {
                    val loser = if (winner == a) b else a
                    val prize = minOf(if (kind == FateKind.DUEL) DUEL else REVENGE, at.getValue(loser).score.coerceAtLeast(0))
                    give(winner, prize)
                    give(loser, -prize)
                    said = "${name(winner)} gewinnt das Duell und nimmt ${name(loser)} $prize Punkte ab!"
                }
            }
            FateKind.ALONE -> {
                val me = one.first()
                val rest = view.players.filter { !it.out && it.id != me }
                if (right(me) && rest.count { right(it.id) } * 2 <= rest.size) { give(me, ALONE); said = "${name(me)} zeigt es allen: +$ALONE!" }
                else said = if (right(me)) "Gut, ${name(me)}, aber die anderen wussten es auch." else "Die Gruppe lacht. ${name(me)} nicht."
            }
            FateKind.SIDES -> {
                fun share(of: List<String>) = of.count(::right).toDouble() / of.size
                val best = when { share(one) > share(other) -> one; share(other) > share(one) -> other; else -> emptyList() }
                best.forEach { give(it, SIDES) }
                said = if (best.isEmpty()) "Unentschieden zwischen den Seiten." else best.joinToString(", ", transform = ::name) + ": je +$SIDES!"
            }
            FateKind.SWAP -> {
                val (a, b) = one.first() to other.first()
                val gap = at.getValue(a).lastPoints - at.getValue(b).lastPoints
                give(a, -gap)
                give(b, gap)
                said = if (gap == 0) "Getauscht, und keiner hat es gemerkt." else "Getauscht! ${name(if (gap > 0) b else a)} freut sich."
            }
            FateKind.LUCKY -> one.first().let { give(it, at.getValue(it).lastPoints.coerceAtLeast(0)); said = if (right(it)) "${name(it)} kassiert doppelt!" else "Doppelt von nichts ist nichts, ${name(it)}." }
            FateKind.UNLUCKY -> one.first().let { give(it, -at.getValue(it).lastPoints.coerceAtLeast(0) / 2); if (right(it)) said = "${name(it)} bekommt nur die Hälfte. Pech!" }
            FateKind.PEST, FateKind.PLAGUE -> Unit
        }
        return view.copy(
            fate = copy(result = said.let { if (it.isEmpty()) "" else kind.icon + " " + it }),
            players = view.players.map { p -> more[p.id]?.takeIf { it != 0 }?.let { p.copy(score = (p.score + it).coerceAtLeast(0), lastPoints = p.lastPoints + it) } ?: p },
        )
    }

    companion object {
        const val DUEL = 300
        const val REVENGE = 400
        const val ALONE = 400
        const val SIDES = 200

        /** Something for these people; [before] does not come twice in a row, and duels come more often than the rest. */
        fun next(view: QuizView, random: Random, before: FateKind?): Fate? {
            val people = view.players.filter { !it.out && !it.away }.shuffled(random)
            val kinds = FateKind.entries.filter { it.needs <= people.size && it != before && !(view.settings.teams && it != FateKind.PEST && it != FateKind.PLAGUE && it != FateKind.LUCKY) }
            val kind = (kinds + kinds.filter { it.ordinal <= FateKind.SIDES.ordinal }).ifEmpty { return null }.random(random)
            val ids = people.map { it.id }
            return when (kind) {
                FateKind.REVENGE -> view.ranking.filter { !it.out }.let { r -> if (r.first().score == r.last().score) null else Fate(kind, listOf(r.last().id), listOf(r.first().id)) }
                FateKind.SIDES -> Fate(kind, ids.take(ids.size / 2), ids.drop(ids.size / 2).take(ids.size / 2))
                FateKind.DUEL, FateKind.SWAP -> Fate(kind, listOf(ids[0]), listOf(ids[1]))
                FateKind.PEST -> people.filter { !it.bot }.firstOrNull()?.let { Fate(kind, listOf(it.id), pest = QuizJoker.pranks.random(random)) }
                FateKind.PLAGUE -> Fate(kind, ids, pest = QuizJoker.pranks.random(random))
                else -> Fate(kind, listOf(ids[0]))
            }
        }
    }
}
