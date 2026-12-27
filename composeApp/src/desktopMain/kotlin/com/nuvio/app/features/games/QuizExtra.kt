package com.nuvio.app.features.games

import kotlin.random.Random

// The two parts of the show that are no quiz: the bomb that is thrown around, and the finale in Alucard's castle.

internal enum class HotStage { INTRO, RUN, BOOM }

/** A quick little task; only whoever solves it may throw the bomb on. */
internal data class HotTask(val text: String, val choices: List<String>, val right: Int)

internal data class HotBomb(
    val stage: HotStage = HotStage.INTRO,
    val holder: String,
    /** Who threw it last; it does not go straight back when there are others. */
    val from: String? = null,
    val task: HotTask,
    /** The task is done: now the holder chooses who gets the bomb. */
    val solved: Boolean = false,
    /** Counts every step, so a tap that comes too late does nothing. */
    val turn: Int = 0,
    /** A wrong answer costs a moment. */
    val lockedUntil: Long = 0L,
    val passes: Int = 0,
    val lost: Int = 0,
) {
    fun targets(players: List<QuizPlayer>): List<QuizPlayer> {
        val others = players.filter { it.id != holder && !it.out }
        return others.filter { it.id != from }.ifEmpty { others }
    }
}

internal object HotTasks {
    private val groups = listOf(
        "Tier" to listOf("Hund", "Katze", "Pferd", "Igel", "Ente", "Fuchs", "Kuh", "Maus"),
        "Obst" to listOf("Apfel", "Birne", "Kirsche", "Banane", "Traube", "Pflaume", "Mango"),
        "Farbe" to listOf("Rot", "Blau", "Grün", "Gelb", "Lila", "Braun", "Grau"),
        "Stadt" to listOf("Wien", "Berlin", "Rom", "Paris", "Graz", "Madrid", "London"),
        "Werkzeug" to listOf("Hammer", "Zange", "Säge", "Bohrer", "Feile", "Hobel"),
        "Getränk" to listOf("Kaffee", "Tee", "Milch", "Saft", "Bier", "Wasser"),
        "Möbel" to listOf("Tisch", "Sessel", "Kasten", "Sofa", "Bett", "Regal"),
    )

    fun next(random: Random): HotTask = when (random.nextInt(4)) {
        0 -> {
            val a = 3 + random.nextInt(17)
            val b = 2 + random.nextInt(9)
            number("$a + $b = ?", a + b, random)
        }
        1 -> {
            val b = 2 + random.nextInt(8)
            val sum = b + 3 + random.nextInt(15)
            number("$sum − $b = ?", sum - b, random)
        }
        2 -> {
            val three = (11..99).shuffled(random).take(3)
            HotTask("Welche Zahl ist die größte?", three.map { "$it" }, three.indexOf(three.max()))
        }
        else -> {
            val (one, other) = groups.shuffled(random)
            val odd = other.second.random(random)
            val shown = (one.second.shuffled(random).take(2) + odd).shuffled(random)
            HotTask("Was gehört nicht dazu?", shown, shown.indexOf(odd))
        }
    }

    private fun number(text: String, right: Int, random: Random): HotTask {
        val shown = (listOf(-3, -2, -1, 1, 2, 3, 10).shuffled(random).map { right + it }.filter { it >= 0 }.take(2) + right).shuffled(random)
        return HotTask(text, shown.map { "$it" }, shown.indexOf(right))
    }
}

internal enum class CastleStage { INTRO, SHOW, CHOOSE, DONE }

internal enum class CastleFind(val icon: String) { TREASURE("💰"), MOON("🌙"), MIRROR("🪞"), ALUCARD("🧛"), CHAMBER("👑") }

/**
 * The finale. Everybody walks through the castle together and decides in secret after every room: out with the
 * loot, or deeper in, where there is more, and where Alucard wakes up sooner or later.
 */
internal data class Castle(
    val stage: CastleStage = CastleStage.INTRO,
    /** From 1 on. */
    val room: Int = 0,
    /** What the first room is worth; the others are worth more and more. */
    val unit: Int,
    val inside: Set<String>,
    val loot: Map<String, Int> = emptyMap(),
    /** true: deeper in. Nobody sees it before all have chosen. */
    val choice: Map<String, Boolean> = emptyMap(),
    /** What was behind the doors so far. */
    val found: List<CastleFind> = emptyList(),
    /** What just happened, in one sentence. */
    val text: String = "",
    /** Who got out before this room. */
    val left: Set<String> = emptySet(),
    /** Won or lost in here all in all. */
    val gain: Map<String, Int> = emptyMap(),
    /** Whoever led into the castle gets away with a black eye once. */
    val shield: String? = null,
) {
    fun worth(room: Int): Int = if (room >= ROOMS) unit * 10 else unit * room

    companion object {
        const val ROOMS = 7
        /** How likely Alucard waits behind the door, in percent; the first room is safe. */
        val DANGER = listOf(0, 0, 15, 25, 35, 45, 55, 60)
    }
}
