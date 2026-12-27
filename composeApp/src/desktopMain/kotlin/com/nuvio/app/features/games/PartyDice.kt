package com.nuvio.app.features.games

/** "Alucards Würfelbecher": roll, keep what counts, and stop in time. */
internal class PartyDice(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    private var turn = ""
    private var dice: List<Int> = emptyList()
    private val held = sortedSetOf<Int>()
    /** Kept in this turn, not yet safe. */
    private var pot = 0
    private var free = DICE
    private var bust = false
    private var last = false
    private var lastTurns: List<String> = emptyList()
    private var news = ""

    override fun begin() = next(t.active.random(t.random))

    private fun next(id: String) {
        turn = id
        pot = 0
        free = DICE
        dice = emptyList()
        held.clear()
        bust = false
        if (t.isBot(id)) {
            t.clock(0)
            t.botIn(1_300)
        } else {
            t.clock(t.option("seconds") * 1000L)
        }
    }

    private fun roll() {
        dice = List(free) { t.random.nextInt(6) + 1 }
        held.clear()
        if (best(dice) == 0) {
            bust = true
            news = "${t.name(turn)} würfelt nichts, was zählt. $pot Punkte sind weg!"
            t.say(PartyMoment.BAD, t.name(turn))
            t.clock(SHOW)
        }
    }

    private fun kept(): Int = score(held.map { dice[it] })

    private fun again(): Boolean {
        if (bust) return false
        if (dice.isNotEmpty()) {
            val more = kept()
            if (more == 0) return false
            pot += more
            free -= held.size
            // All of them count: the whole cup once more.
            if (free == 0) {
                free = DICE
                t.say(PartyMoment.LUCK, t.name(turn))
            }
        }
        roll()
        return true
    }

    private fun bank(): Boolean {
        val more = if (dice.isEmpty() || bust) 0 else kept()
        val sum = pot + more
        if (bust || more == 0 || sum < t.option("least")) return false
        t.points[turn] = (t.points[turn] ?: 0) + sum
        news = "${t.name(turn)} sichert $sum Punkte."
        if (sum >= 1_500) t.say(PartyMoment.GOOD, t.name(turn))
        done()
        return true
    }

    private fun done() {
        if (!last && (t.points[turn] ?: 0) >= t.option("goal")) {
            // Everyone else gets one more chance.
            last = true
            lastTurns = generateSequence(t.after(turn)) { t.after(it) }.take(t.active.size).toList().distinct().filter { it != turn }
            news += " Alle anderen dürfen noch einmal!"
        } else if (last) {
            lastTurns = lastTurns - turn
        }
        if (last && lastTurns.none { it in t.active }) return winByPoints { "$it hat ${t.points.values.max()} Punkte." }
        next(if (last) lastTurns.first { it in t.active } else t.after(turn))
    }

    override fun act(id: String, what: String, value: String): Boolean {
        if (id != turn || bust) return false
        return when (what) {
            "die" -> {
                val at = value.toIntOrNull()?.takeIf { it in dice.indices } ?: return false
                if (!held.remove(at)) held += at
                true
            }
            "roll" -> again()
            "bank" -> bank()
            else -> false
        }
    }

    override fun timeUp() {
        if (bust) return done()
        // Too slow: what counts is taken, if it is enough.
        if (dice.isNotEmpty()) {
            held.clear()
            held += keep(dice)
        }
        if (!bank()) {
            news = "${t.name(turn)} war zu langsam."
            done()
        }
    }

    override fun gone(id: String) {
        if (id == turn) done()
    }

    override fun botMove() {
        if (bust) return
        if (dice.isEmpty()) {
            roll()
            if (!bust) t.botIn(1_600)
            return
        }
        if (held.isEmpty()) {
            held += keep(dice)
            t.botIn(1_300)
            return
        }
        val sum = pot + kept()
        val left = (free - held.size).let { if (it == 0) DICE else it }
        val behind = last && (t.points[turn] ?: 0) + sum <= t.points.filterKeys { it != turn }.values.max()
        if (sum >= t.option("least") && !behind && (left <= 2 || sum >= 600 && left <= 4 || sum >= 1_200)) bank()
        else {
            again()
            if (!bust) t.botIn(1_600)
        }
    }

    override fun stage(): List<Block> = listOfNotNull(
        Block.Title(if (over == null) "${t.name(turn)} ${if (last) "hat die letzte Chance" else "ist dran"}" else "Der Becher ist leer"),
        if (dice.isEmpty()) Block.Big("🥤") else Block.Dice("", dice.mapIndexed { i, v -> Die(v, i in held) }),
        Block.Line(if (bust) "Daneben! Alles weg." else "Im Topf: ${pot + if (dice.isEmpty()) 0 else kept()}", if (bust) Tone.RED else Tone.GOLD),
        news.takeIf { it.isNotEmpty() }?.let { Block.Line(it, Tone.PLAIN) },
        Block.Line("Ziel: ${t.option("goal")} Punkte"),
    )

    override fun hand(id: String): List<Block> {
        if (id != turn) return listOf(Block.Title("${t.name(turn)} würfelt"), Block.Line(news), Block.Line("Du hast ${t.points[id] ?: 0} Punkte.", Tone.GOLD))
        if (bust) return listOf(Block.Big("💥"), Block.Title("Nichts dabei"), Block.Line("Die Punkte dieser Runde sind weg."))
        if (dice.isEmpty()) return listOf(Block.Big("🥤"), Block.Title("Du bist dran!"), Block.Choices("roll", listOf(Choice("1", "Würfeln", on = true))), table)
        val more = kept()
        val sum = pot + more
        val all = held.size == free
        return listOf(
            Block.Title("Was behältst du?"),
            Block.Dice("die", dice.mapIndexed { i, v -> Die(v, i in held, true) }),
            Block.Line(if (held.isEmpty()) "Tipp auf die Würfel, die zählen." else if (more == 0) "Da ist einer dabei, der nichts zählt." else "$more dazu, macht $sum Punkte.", if (more == 0 && held.isNotEmpty()) Tone.RED else Tone.GOLD),
            Block.Choices("roll", listOf(Choice("1", if (all) "Alle zählen: noch einmal mit $DICE" else "Weiterwürfeln mit ${free - held.size}", on = more > 0, enabled = more > 0))),
            Block.Choices("bank", listOf(Choice("1", if (sum < t.option("least")) "Sichern geht ab ${t.option("least")}" else "$sum Punkte sichern", enabled = more > 0 && sum >= t.option("least")))),
            table,
        )
    }

    companion object {
        const val DICE = 6
        const val SHOW = 3_200L
        private val table = Block.Line("Eins 100 · Fünf 50 · drei Gleiche Zahl × 100 (Einser 1000) · jeder weitere verdoppelt · Straße 1500 · drei Paare 1000")

        /** What exactly these dice are worth together; 0 when one of them does not count. */
        fun score(dice: List<Int>): Int {
            if (dice.isEmpty()) return 0
            val count = IntArray(7)
            dice.forEach { count[it]++ }
            if (dice.size == 6 && (1..6).all { count[it] == 1 }) return 1_500
            if (dice.size == 6 && count.count { it == 2 } == 3) return 1_000
            var sum = 0
            for (n in 1..6) {
                when {
                    count[n] >= 3 -> sum += (if (n == 1) 1_000 else n * 100) * (1 shl (count[n] - 3))
                    n == 1 -> sum += count[n] * 100
                    n == 5 -> sum += count[n] * 50
                    count[n] > 0 -> return 0
                }
            }
            return sum
        }

        /** The dice worth most together, by their places. */
        fun keep(dice: List<Int>): Set<Int> {
            var most = 0
            var chosen = emptySet<Int>()
            for (mask in 1 until (1 shl dice.size)) {
                val places = dice.indices.filter { mask shr it and 1 == 1 }
                val worth = score(places.map { dice[it] })
                if (worth > most) {
                    most = worth
                    chosen = places.toSet()
                }
            }
            return chosen
        }

        fun best(dice: List<Int>): Int = score(keep(dice).map { dice[it] })

        val kind = PartyKind(
            "dice", GameLogo.DICE, "🎲", 2, 8, true,
            "Würfeln, behalten, weiterzocken oder aufhören? Wer zu gierig wird, verliert alles. Bis 8 Leute, oder allein gegen Alucard.",
            listOf(
                "Würfle mit sechs Würfeln und behalte mindestens einen, der zählt. Mit dem Rest darfst du weiterwürfeln.",
                "Einser zählen 100, Fünfer 50. Drei Gleiche zählen das Hundertfache der Zahl, drei Einser 1000. Jeder weitere gleiche verdoppelt.",
                "Eine Straße von 1 bis 6 bringt 1500, drei Paare bringen 1000.",
                "Zählt in einem Wurf gar nichts, ist alles aus dieser Runde weg. Sichere also rechtzeitig.",
                "Hat jemand das Ziel erreicht, dürfen alle anderen noch genau einmal.",
            ),
            listOf(
                PartyOption("goal", "Ziel", listOf(3_000 to "3000 · schnell", 5_000 to "5000", 10_000 to "10 000 · lang"), 5_000),
                PartyOption("least", "Sichern ab", listOf(200 to "200", 350 to "350", 500 to "500"), 200),
                PartyOption("seconds", "Sekunden pro Zug", listOf(45 to "45", 60 to "60", 90 to "90"), 60),
            ),
            ::PartyDice,
        )
    }
}
