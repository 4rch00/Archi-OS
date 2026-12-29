package com.nuvio.app.features.games

/** "Kritzel im Dunkeln": one draws on the phone, the others guess what it is. */
internal class PartySketch(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    private enum class Step { CHOOSE, DRAW, SHOW }

    private val words = PartyWords.drawable.shuffled(t.random).toMutableList()
    private val turns = ArrayDeque<String>()
    private var step = Step.CHOOSE
    private var number = 0
    private var artist = ""
    private var offer: List<String> = emptyList()
    private var word = ""
    private val strokes = ArrayList<String>()
    /** In the order they got it. */
    private val solved = LinkedHashMap<String, Int>()
    private val wrong = ArrayDeque<Pair<String, String>>()
    private val near = HashMap<String, String>()
    private val ready = HashSet<String>()

    override fun begin() {
        repeat(t.option("rounds")) { turns += t.players.shuffled(t.random) }
        next()
    }

    private fun next() {
        while (turns.isNotEmpty() && turns.first() !in t.active) turns.removeFirst()
        if (turns.isEmpty()) return winByPoints { "$it hat das beste Auge. Oder die beste Hand." }
        artist = turns.removeFirst()
        number++
        step = Step.CHOOSE
        if (words.size < 3) words += PartyWords.drawable.shuffled(t.random)
        offer = List(3) { words.removeAt(0) }
        strokes.clear()
        solved.clear()
        wrong.clear()
        near.clear()
        ready.clear()
        t.clock(15_000)
    }

    private fun draw(chosen: String) {
        word = chosen
        step = Step.DRAW
        t.clock(t.option("seconds") * 1000L)
    }

    private fun show() {
        step = Step.SHOW
        if (solved.isEmpty()) t.say(PartyMoment.BAD, t.name(artist)) else t.say(PartyMoment.GOOD, t.name(solved.keys.first()))
        t.clock(12_000)
    }

    private fun guessers() = t.active.filter { it != artist }

    override fun act(id: String, what: String, value: String): Boolean {
        when {
            step == Step.CHOOSE && id == artist && what == "word" -> draw(value.takeIf { it in offer } ?: return false)
            step == Step.DRAW && id == artist && what == "stroke" -> {
                // Colour, width, and at least one point; nothing else gets through.
                if (!Stroke.matches(value) || strokes.size >= MOST_STROKES) return false
                strokes += value
            }
            step == Step.DRAW && id == artist && what == "undo" -> if (strokes.removeLastOrNull() == null) return false
            step == Step.DRAW && id != artist && what == "guess" -> {
                val text = tidy(value, 30)
                if (id in solved || text.isEmpty()) return false
                if (alike(text, word)) {
                    val full = t.option("seconds") * 1000L
                    solved[id] = 100 + (200 * t.left() / full).toInt().coerceIn(0, 200)
                    t.points[id] = (t.points[id] ?: 0) + solved.getValue(id)
                    // The better the drawing, the more people see it.
                    t.points[artist] = (t.points[artist] ?: 0) + 200 / guessers().size.coerceAtLeast(1)
                    near -= id
                    if (guessers().all { it in solved }) show()
                } else {
                    val a = plain(text)
                    val b = plain(word)
                    near[id] = if (a.length > 3 && (a in b || b in a)) "„$text“ ist ganz nah dran!" else "„$text“ ist es nicht."
                    wrong += t.name(id) to text
                    if (wrong.size > 6) wrong.removeFirst()
                }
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
        Step.CHOOSE -> draw(offer.first())
        Step.DRAW -> show()
        Step.SHOW -> next()
    }

    override fun gone(id: String) {
        when {
            step == Step.SHOW -> if (t.active.all { it in ready }) next()
            id == artist -> next()
            step == Step.DRAW && guessers().all { it in solved } -> show()
        }
    }

    /** How long the words are, and after half the time their first letter. */
    private fun gaps(): String = word.split(' ').joinToString("   ") { part ->
        part.mapIndexed { i, c -> if (i == 0 && t.left() * 2 < t.option("seconds") * 1000L) c else if (c.isLetter()) '_' else c }.joinToString(" ")
    }

    private fun head() = Block.Title(when (step) {
        Step.CHOOSE -> "${t.name(artist)} sucht sich ein Wort aus"
        Step.DRAW -> "${t.name(artist)} zeichnet"
        Step.SHOW -> "Es war „$word“"
    })

    private fun hits() = Block.People(guessers().map { Person(t.name(it), solved[it]?.let { p -> "+$p" } ?: "–", it in solved) })

    override fun stage(): List<Block> = when (step) {
        Step.CHOOSE -> listOf(head(), Block.Big("🎨"))
        Step.DRAW -> listOfNotNull(head(), Block.Drawing(number, strokes.toList()), Block.Line(gaps(), Tone.GOLD), if (wrong.isEmpty()) null else Block.Line(wrong.joinToString("  ·  ") { "${it.first}: ${it.second}" }), hits())
        Step.SHOW -> listOf(head(), Block.Drawing(number, strokes.toList()), hits())
    }

    override fun hand(id: String): List<Block> = when (step) {
        Step.CHOOSE -> if (id == artist) listOf(Block.Title("Du bist dran! Was zeichnest du?"), Block.Choices("word", offer.map { Choice(it, it) })) else listOf(head(), Block.Line("Halt dich bereit zum Raten."))
        Step.DRAW -> when (id) {
            artist -> listOf(Block.Line("Zeichne: $word", Tone.GOLD), Block.Drawing(number, null), Block.Line("Keine Buchstaben und keine Zahlen!"))
            in solved -> listOf(Block.Big("🎉"), Block.Title("Richtig! +${solved[id]}"), Block.Line("Nichts verraten, die anderen raten noch."))
            else -> listOfNotNull(Block.Title("Was ist das?"), Block.Line(gaps(), Tone.GOLD), near[id]?.let { Block.Line(it, Tone.RED) }, Block.Ask("guess", "Dein Tipp", "Raten", 30, number))
        }
        Step.SHOW -> listOf(head(), hits(), if (id in ready) Block.Line("Warte auf die anderen …", Tone.PLAIN) else Block.Choices("ready", listOf(Choice("1", "Weiter", on = true))))
    }

    companion object {
        const val MOST_STROKES = 400
        val Stroke = Regex("[0-4];\\d{1,2};\\d{1,4}(,\\d{1,4}){1,1100}")
        val kind = PartyKind(
            "sketch", GameLogo.SKETCH, "🎨", 3, 12, false,
            "Einer kritzelt am Handy, die anderen raten. Je schneller, desto mehr Punkte. Ab 3 Leuten, zu zweit würde nur geschummelt.",
            listOf(
                "Reihum sucht sich jeder eines von drei Wörtern aus und zeichnet es am eigenen Handy.",
                "Alle anderen tippen, was sie sehen. Kleine Tippfehler machen nichts.",
                "Wer es schneller errät, bekommt mehr Punkte. Wer zeichnet, bekommt etwas für jeden, der es erkennt.",
                "Nach der halben Zeit gibt es den ersten Buchstaben.",
                "Buchstaben und Zahlen zu malen ist geschummelt. Alucard sieht alles.",
            ),
            listOf(
                PartyOption("rounds", "Jeder zeichnet", listOf(1 to "1-mal", 2 to "2-mal", 3 to "3-mal"), 2),
                PartyOption("seconds", "Zeit zum Zeichnen", listOf(45 to "45 s", 75 to "75 s", 120 to "2 Minuten"), 75),
            ),
            ::PartySketch,
        )
    }
}
