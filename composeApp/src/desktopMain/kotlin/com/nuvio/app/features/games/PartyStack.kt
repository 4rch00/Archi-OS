package com.nuvio.app.features.games

/**
 * "Archi stapelt hoch": everyone has a tower face down and wants to get rid of it. In the middle four
 * piles grow from 1 to 10; Alucard cards stand for any number.
 */
internal class PartyStack(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    /** 0 is Alucard, who can be any number. */
    private val deck = ArrayList<Int>()
    private val used = ArrayList<Int>()
    private val towers = HashMap<String, ArrayList<Int>>()
    private val hands = HashMap<String, ArrayList<Int>>()
    private val sides = HashMap<String, List<ArrayList<Int>>>()
    /** What lies in the middle, by the number it stands for. */
    private val piles = List(PILES) { ArrayList<Int>() }
    private var turn = ""
    /** The next card tapped is to be put away, not played. */
    private var putting = false
    /** The card in the fingers: "t", "s1" or "h3". */
    private var chosen: String? = null
    private val manual get() = t.option("auto") == 0
    /** Off: nobody is told what can be played; everybody has to see it. */
    private val tips get() = t.option("tips") == 1
    private var news = ""

    override fun begin() {
        for (n in 1..TOP) repeat(12) { deck += n }
        repeat(16) { deck += 0 }
        deck.shuffle(t.random)
        t.players.forEach { id ->
            towers[id] = ArrayList<Int>().apply { repeat(t.option("tower")) { add(take()) } }
            hands[id] = ArrayList<Int>().apply { repeat(HAND) { add(take()) } }
            sides[id] = List(SIDES) { ArrayList() }
        }
        next(t.active.random(t.random))
    }

    private fun take(): Int {
        if (deck.isEmpty()) {
            deck += used.shuffled(t.random)
            used.clear()
        }
        // With all cards out there is still always one: the game never gets stuck.
        return if (deck.isEmpty()) t.random.nextInt(TOP) + 1 else deck.removeAt(deck.lastIndex)
    }

    private fun next(id: String) {
        turn = id
        putting = false
        chosen = null
        fill()
        if (t.isBot(id)) {
            t.clock(0)
            t.botIn(THINK)
        } else {
            t.clock(t.option("seconds") * 1000L)
        }
    }

    private fun fill() {
        val hand = hands.getValue(turn)
        while (hand.size < HAND) hand += take()
    }

    private fun wanted(pile: Int): Int = piles[pile].size + 1

    private fun goes(value: Int, pile: Int): Boolean = value == 0 || wanted(pile) == value

    private fun pileFor(value: Int): Int? = if (value == 0) piles.indices.maxByOrNull { p -> if (piles[p].size == TOP - 1) -1 else piles[p].size } else piles.indices.firstOrNull { wanted(it) == value }

    private fun top(from: String?): Int? = when {
        from == null -> null
        from == "t" -> towers.getValue(turn).lastOrNull()
        from.startsWith("s") -> sides.getValue(turn).getOrNull(from.drop(1).toIntOrNull() ?: -1)?.lastOrNull()
        else -> hands.getValue(turn).getOrNull(from.drop(1).toIntOrNull() ?: -1)
    }

    /** Alucard cards last: they are worth most when nothing else goes. */
    private fun play(from: String, wish: Int? = null): Boolean {
        val source: ArrayList<Int> = when {
            from == "t" -> towers.getValue(turn)
            from.startsWith("s") -> sides.getValue(turn).getOrNull(from.drop(1).toIntOrNull() ?: -1) ?: return false
            from.startsWith("h") -> hands.getValue(turn)
            else -> return false
        }
        val at = if (from.startsWith("h")) from.drop(1).toIntOrNull() ?: return false else source.lastIndex
        val value = source.getOrNull(at) ?: return false
        val pile = (if (wish == null) pileFor(value) else wish.takeIf { it in piles.indices && goes(value, it) }) ?: return false
        chosen = null
        putting = false
        source.removeAt(at)
        piles[pile] += value
        val who = t.name(turn)
        news = "$who legt ${if (value == 0) "Alucard als ${piles[pile].size}" else "die $value"}${if (from == "t") " vom Turm" else ""}."
        if (piles[pile].size == TOP) {
            used += piles[pile]
            piles[pile].clear()
            // Whoever finishes a pile annoys the one who is closest to the end.
            val victim = t.active.filter { it != turn }.minByOrNull { towers.getValue(it).size }
            if (victim != null && t.option("mean") == 1 && towers.getValue(victim).size < t.option("tower")) {
                towers.getValue(victim).add(0, take())
                news = "$who macht einen Stapel voll. ${t.name(victim)} bekommt eine Karte unter den Turm."
                t.say(PartyMoment.BAD, t.name(victim))
            }
        }
        if (towers.getValue(turn).isEmpty()) {
            t.points[turn] = 1
            win(listOf(turn), "$who hat den Turm abgebaut.")
            return true
        }
        if (hands.getValue(turn).isEmpty()) fill()
        return true
    }

    private fun put(card: Int, side: Int): Boolean {
        val hand = hands.getValue(turn)
        val value = hand.getOrNull(card) ?: return false
        val pile = sides.getValue(turn).getOrNull(side) ?: return false
        hand.removeAt(card)
        pile += value
        news = "${t.name(turn)} legt ab."
        next(t.after(turn))
        return true
    }

    override fun act(id: String, what: String, value: String): Boolean {
        if (id != turn) return false
        when (what) {
            "play" -> {
                val held = chosen
                // A card from the hand goes onto one of the own piles, and that ends the turn.
                if (held != null && held.startsWith("h") && value.startsWith("s")) return put(held.drop(1).toInt(), value.drop(1).toIntOrNull() ?: return false)
                val number = top(value) ?: return false
                val hand = value.startsWith("h")
                if (!manual && !(hand && putting) && pileFor(number) != null) return play(value)
                if (!hand && !manual) return false
                chosen = value.takeIf { it != held }
                return true
            }
            "pile" -> return play(chosen ?: return false, value.toIntOrNull() ?: return false)
            "put" -> {
                putting = value == "1"
                chosen = null
                return true
            }
        }
        return false
    }

    override fun timeUp() {
        val hand = hands.getValue(turn)
        t.say(PartyMoment.BAD, t.name(turn))
        put(hand.indices.maxBy { hand[it] }, sides.getValue(turn).indices.minBy { sides.getValue(turn)[it].size })
    }

    override fun gone(id: String) {
        if (id == turn) next(t.after(id))
    }

    override fun botMove() {
        val hand = hands.getValue(turn)
        val tower = towers.getValue(turn)
        val side = sides.getValue(turn)
        val moves = listOf("t").filter { pileFor(tower.last()) != null } +
            side.indices.filter { side[it].isNotEmpty() && side[it].last() != 0 && pileFor(side[it].last()) != null }.map { "s$it" } +
            hand.indices.filter { hand[it] != 0 && pileFor(hand[it]) != null }.map { "h$it" }
        // An Alucard card only when it brings the tower one step closer.
        val joker = hand.indexOf(0).takeIf { it >= 0 && tower.last() != 0 && piles.any { p -> p.size + 2 == tower.last() } }
        when {
            moves.isNotEmpty() -> play(moves.first())
            joker != null -> play("h$joker", piles.indexOfFirst { it.size + 2 == tower.last() })
            else -> {
                val out = hand.indices.maxBy { if (hand[it] == 0) -1 else hand[it] }
                put(out, side.indices.firstOrNull { side[it].lastOrNull() == hand[out] } ?: side.indices.minBy { side[it].size })
                return
            }
        }
        if (over == null) t.botIn(THINK)
    }

    private fun tile(value: Int?, where: String, enabled: Boolean = false, on: Boolean = false, small: String = ""): Tile = when (value) {
        null -> Tile(where, "", small)
        0 -> Tile(where, "🧛", small, 4, enabled, on)
        else -> Tile(where, "$value", small, (value - 1) / 3, enabled, on)
    }.let { if (value == null) it.copy(color = -1, enabled = enabled) else it }

    /** [held]: the card that is looking for a place; where it fits can be tapped. */
    private fun middle(held: Int? = null) = Block.Tiles(if (held == null) "" else "pile", piles.mapIndexed { i, pile ->
        val fits = held != null && goes(held, i)
        val open = if (tips) fits else held != null
        if (pile.isEmpty()) Tile("$i", "", if (tips) "hier die 1" else "", -1, open, tips && fits) else tile(pile.size, "$i", open, tips && fits, small = if (tips) "jetzt die ${pile.size + 1}" else "")
    }, "In der Mitte")

    override fun stage(): List<Block> = listOf(
        Block.Title(if (over == null) "${t.name(turn)} ist dran" else "Fertig gestapelt"),
        middle(),
        Block.Line(news, Tone.PLAIN),
        Block.Tiles("", t.players.map { id -> tile(towers.getValue(id).lastOrNull(), "", on = id == turn, small = "${t.name(id)} · ${towers.getValue(id).size}") }, "Die Türme"),
    )

    override fun hand(id: String): List<Block> {
        val mine = id == turn
        val hand = hands.getValue(id)
        val side = sides.getValue(id)
        val tower = towers.getValue(id)
        val held = if (mine) top(chosen) else null
        val away = mine && chosen?.startsWith("h") == true
        fun fits(value: Int?) = mine && value != null && pileFor(value) != null
        fun usable(value: Int?) = if (manual || !tips) mine && value != null else fits(value)
        fun tick(value: Int?) = if (tips && fits(value)) " ✓" else ""
        return listOfNotNull(
            Block.Title(if (!mine) "${t.name(turn)} ist dran" else "Du bist dran!"),
            if (!mine) null else Block.Line(
                when {
                    away && (!tips || held != null && pileFor(held) != null) -> "Tipp in die Mitte zum Ausspielen oder auf einen deiner Stapel zum Weglegen."
                    away -> "Tipp auf einen deiner drei Stapel. Damit endet dein Zug."
                    held != null -> "Und wohin damit? Tipp in die Mitte."
                    putting -> "Welche Handkarte willst du weglegen?"
                    manual -> "Tipp eine Karte an, dann den Platz."
                    !tips -> "Was passt? Tipp eine Karte an. Eine Handkarte, die nicht passt, kommt auf einen deiner Stapel."
                    fits(tower.lastOrNull()) || side.any { fits(it.lastOrNull()) } || hand.any(::fits) -> "Tipp eine Karte mit ✓ an. Sie legt sich von selbst hin."
                    else -> "Nichts passt. Tipp eine Handkarte an und leg sie auf einen deiner Stapel."
                }, Tone.GOLD,
            ),
            middle(held),
            Block.Tiles("play", listOf(tile(tower.lastOrNull(), "t", usable(tower.lastOrNull()), chosen == "t" && mine, "Turm: ${tower.size}" + tick(tower.lastOrNull()))) +
                side.mapIndexed { i, s -> tile(s.lastOrNull(), "s$i", away || usable(s.lastOrNull()), away || mine && chosen == "s$i", if (s.isEmpty()) "Stapel ${i + 1}" else "${s.size} Karten" + tick(s.lastOrNull())) }, "Dein Turm und deine drei Stapel"),
            Block.Tiles("play", hand.mapIndexed { i, v -> tile(v, "h$i", mine, mine && chosen == "h$i", tick(v).trim()) }, "Deine Hand"),
            if (mine && !manual && (!tips || hand.any(::fits))) Block.Choices("put", listOf(if (putting) Choice("0", "Doch nicht weglegen") else Choice("1", "Karte weglegen und Zug beenden"))) else null,
            Block.People(t.players.filter { it != id }.map { Person(t.name(it), "Turm: noch ${towers.getValue(it).size}", it == turn) }),
        )
    }

    companion object {
        const val TOP = 10
        const val PILES = 4
        const val SIDES = 3
        const val HAND = 5
        const val THINK = 1_500L
        val kind = PartyKind(
            "stack", GameLogo.STACK, "🗼", 2, 6, true,
            "Bau deinen Turm als Erster ab. In der Mitte wird von 1 bis 10 gestapelt, und wer einen Stapel voll macht, ärgert den Führenden. Bis 6 Leute, oder allein gegen Alucard.",
            listOf(
                "Ziel: Werde als Erster alle Karten deines Turms los.",
                "In die Mitte wird der Reihe nach von 1 bis 10 gelegt, vom Turm, von der Hand oder von deinen eigenen Stapeln.",
                "Alucard 🧛 steht für jede Zahl.",
                "Geht nichts mehr, legst du eine Handkarte auf einen deiner drei Stapel. Dann ist der Nächste dran.",
                "Wer einen Stapel voll macht, schiebt dem mit dem kleinsten Turm eine Karte unter.",
            ),
            listOf(
                PartyOption("auto", "Karten legen", listOf(1 to "Automatisch", 0 to "Selbst hinlegen"), 1),
                PartyOption("tips", "Tipps, was passt", listOf(1 to "Ein", 0 to "Aus"), 1),
                PartyOption("tower", "Karten im Turm", listOf(6 to "6 · schnell", 10 to "10", 15 to "15", 20 to "20 · lang"), 10),
                PartyOption("seconds", "Sekunden pro Zug", listOf(45 to "45", 60 to "60", 90 to "90"), 60),
                PartyOption("mean", "Karte unterschieben", listOf(1 to "Ja", 0 to "Nein"), 1),
            ),
            ::PartyStack,
        )
    }
}
