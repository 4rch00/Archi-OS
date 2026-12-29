package com.nuvio.app.features.games

/** "Wer lügt, gewinnt": a strange but true sentence with a gap; everyone makes up an answer. */
internal class PartyLies(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    private enum class Step { WRITE, GUESS, SHOW }
    private class Offer(val text: String, val by: List<String>, val true_: Boolean)

    private val stories = LiesFacts.all.shuffled(t.random).take(t.option("rounds"))
    private var at = -1
    private var step = Step.WRITE
    private val lies = LinkedHashMap<String, String>()
    private var offers: List<Offer> = emptyList()
    private val guesses = LinkedHashMap<String, Int>()
    private val ready = HashSet<String>()
    private var gained: Map<String, Int> = emptyMap()
    private val hint = HashMap<String, String>()
    private val story get() = stories[at]

    override fun begin() = next()

    private fun next() {
        if (at == stories.lastIndex) return winByPoints { "$it lügt am besten. Vorsicht!" }
        at++
        step = Step.WRITE
        lies.clear()
        guesses.clear()
        ready.clear()
        hint.clear()
        gained = emptyMap()
        t.clock(t.option("seconds") * 1000L)
    }

    private fun guess() {
        step = Step.GUESS
        // The same lie told twice is one offer of both.
        // Capitals, articles and full stops would give away who wrote it, so everything is written the same way.
        val made = lies.entries.groupBy { plain(it.value) }.values.map { same -> Offer(even(same.first().value), same.map { it.key }, false) }
        val fillers = story.lies.filter { lie -> made.none { alike(it.text, lie) } }.shuffled(t.random).take((LEAST - made.size - 1).coerceAtLeast(if (t.option("alucard") == 1) 1 else 0))
        offers = (made + fillers.map { Offer(even(it), emptyList(), false) } + Offer(even(story.answer), emptyList(), true)).shuffled(t.random)
        t.clock(40_000)
    }

    private fun even(text: String): String = text.trim { !it.isLetterOrDigit() }.let { it.replace(Articles, "").ifBlank { it } }.uppercase()

    private fun show() {
        step = Step.SHOW
        ready.clear()
        val sums = LinkedHashMap<String, Int>()
        val factor = if (at == stories.lastIndex) 2 else 1
        guesses.forEach { (id, pick) ->
            val offer = offers[pick]
            if (offer.true_) sums[id] = (sums[id] ?: 0) + 1_000 * factor
            else offer.by.filter { it != id }.forEach { sums[it] = (sums[it] ?: 0) + 500 * factor }
        }
        sums.forEach { (id, sum) -> t.points[id] = (t.points[id] ?: 0) + sum }
        gained = sums
        val fooled = guesses.filterValues { offers[it].by.isEmpty() && !offers[it].true_ }.keys.firstOrNull()
        val best = sums.maxByOrNull { it.value }?.key
        when {
            fooled != null -> t.say(PartyMoment.BAD, t.name(fooled))
            best != null -> t.say(PartyMoment.GOOD, t.name(best))
            else -> t.say(PartyMoment.NOBODY)
        }
        t.clock(25_000)
    }

    override fun act(id: String, what: String, value: String): Boolean {
        when {
            step == Step.WRITE && what == "lie" -> {
                val text = tidy(value, 45)
                if (text.isEmpty()) return false
                if (alike(text, story.answer)) {
                    hint[id] = "Das ist zu nah an der Wahrheit. Erfinde etwas anderes!"
                    return true
                }
                hint -= id
                lies[id] = text
                if (t.active.all { it in lies }) guess()
            }
            step == Step.GUESS && what == "pick" -> {
                val pick = value.toIntOrNull()?.takeIf { it in offers.indices } ?: return false
                if (id in offers[pick].by) return false
                guesses[id] = pick
                if (t.active.all { it in guesses }) show()
            }
            step == Step.SHOW && what == "ready" -> {
                ready += id
                if (t.active.all { it in ready }) next()
            }
            else -> return false
        }
        return true
    }

    override fun timeUp() = when (step) {
        Step.WRITE -> guess()
        Step.GUESS -> show()
        Step.SHOW -> next()
    }

    override fun gone(id: String) {
        val done = when (step) { Step.WRITE -> lies.keys; Step.GUESS -> guesses.keys; Step.SHOW -> ready }
        if (t.active.all { it in done }) timeUp()
    }

    private fun head() = Block.Line("Runde ${at + 1} von ${stories.size}${if (at == stories.lastIndex) " · doppelte Punkte!" else ""}", Tone.GOLD)

    private fun waiting(done: Set<String>, word: String) = Block.People(t.active.map { Person(t.name(it), if (it in done) "fertig" else word, it in done) })

    private fun solution() = Block.People(offers.sortedBy { it.true_ }.map { offer ->
        val fell = guesses.filterValues { offers[it] === offer }.keys.joinToString(", ") { t.name(it) }
        Person(offer.text, (if (offer.true_) "✓ stimmt" else "gelogen von ${offer.by.joinToString(" und ") { t.name(it) }.ifEmpty { "Alucard" }}") + if (fell.isEmpty()) "" else " · $fell", on = offer.true_)
    })

    override fun stage(): List<Block> = when (step) {
        Step.WRITE -> listOf(head(), Block.Title(story.text), Block.Line("Erfindet am Handy eine glaubwürdige Lüge.", Tone.PLAIN), waiting(lies.keys, "lügt noch …"))
        Step.GUESS -> listOf(head(), Block.Title(story.text), Block.Tiles("", offers.map { Tile("", it.text, "", -1) }), Block.Line("Was stimmt? Wählt am Handy.", Tone.PLAIN), waiting(guesses.keys, "überlegt …"))
        Step.SHOW -> listOf(head(), Block.Title(story.text.replace("___", "„${story.answer}“")), solution())
    }

    override fun hand(id: String): List<Block> = when (step) {
        Step.WRITE -> listOfNotNull(head(), Block.Title(story.text), hint[id]?.let { Block.Line(it, Tone.RED) },
            lies[id]?.let { Block.Line("Deine Lüge: „$it“. Du kannst sie noch ändern.", Tone.GOLD) }, Block.Ask("lie", "Deine Lüge", if (id in lies) "Ändern" else "Fertig gelogen", 45, at))
        Step.GUESS -> listOf(head(), Block.Title(story.text), Block.Choices("pick", offers.mapIndexed { i, o -> Choice("$i", o.text + if (id in o.by) " · deine Lüge" else "", on = guesses[id] == i, enabled = id !in o.by) }))
        Step.SHOW -> listOf(Block.Title(if ((gained[id] ?: 0) > 0) "+${gained[id]} Punkte" else "Leider nichts"), solution(),
            if (id in ready) Block.Line("Warte auf die anderen …", Tone.PLAIN) else Block.Choices("ready", listOf(Choice("1", "Weiter", on = true))))
    }

    companion object {
        /** So many answers are always there. */
        const val LEAST = 4
        private val Articles = Regex("^(der|die|das|den|dem|des|ein|eine|einen|einem|einer) ", RegexOption.IGNORE_CASE)
        val kind = PartyKind(
            "lies", GameLogo.LIES, "🤥", 2, 12, false,
            "Ein schräger, aber wahrer Satz mit einer Lücke. Erfinde eine Antwort, auf die die anderen hereinfallen. Ab 2 Leuten, mit mehr wird es lustiger.",
            listOf(
                "Der Satz stimmt wirklich, nur ein Teil fehlt. Schreib eine Lüge, die echt klingt.",
                "Danach stehen alle Lügen und die Wahrheit durcheinander da. Was stimmt?",
                "Wahrheit gefunden: 1000 Punkte. Für jeden, der auf deine Lüge hereinfällt: 500.",
                "In der letzten Runde zählt alles doppelt.",
            ),
            listOf(
                PartyOption("rounds", "Runden", listOf(4 to "4", 6 to "6", 10 to "10"), 6),
                PartyOption("seconds", "Zeit zum Lügen", listOf(45 to "45 s", 75 to "75 s", 120 to "2 Minuten"), 75),
                PartyOption("alucard", "Alucard lügt immer mit", listOf(1 to "Ja", 0 to "Nein"), 1),
            ),
            ::PartyLies,
        )
    }
}
