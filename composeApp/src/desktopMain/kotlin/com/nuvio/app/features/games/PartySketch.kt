package com.nuvio.app.features.games

/** "Kritzel im Dunkeln": one draws on the phone, the others guess what it is. For two, Alucard draws; four can play two against two. */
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
    /** What people think of the picture, the latest last. */
    private val cheers = ArrayDeque<Pair<String, String>>()
    private val stars = HashMap<String, Int>()
    private var swapped = false
    private val pictures = PartyPictures.all.shuffled(t.random).toMutableList()
    private var picture: PartyPicture? = null
    /** Two against two: who belongs to whom. Empty: everybody for himself. */
    private var partners: Map<String, String> = emptyMap()

    override fun begin() {
        val all = t.players.shuffled(t.random)
        when {
            // Two would only know each other's drawing: Alucard holds the pen, and both guess against each other.
            all.size == 2 -> repeat(t.option("rounds") * 4) { turns += ALUCARD }
            all.size == 4 && t.option("teams") == 1 -> {
                partners = mapOf(all[0] to all[2], all[2] to all[0], all[1] to all[3], all[3] to all[1])
                repeat(t.option("rounds")) { turns += all }
            }
            else -> repeat(t.option("rounds")) { turns += t.players.shuffled(t.random) }
        }
        next()
    }

    private fun next() {
        while (turns.isNotEmpty() && turns.first() != ALUCARD && turns.first() !in t.active) turns.removeFirst()
        // Whoever has lost the partner plays on with everybody.
        if (partners.values.any { it !in t.active }) partners = emptyMap()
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
        cheers.clear()
        stars.clear()
        swapped = false
        if (artist == ALUCARD) {
            if (pictures.isEmpty()) pictures += PartyPictures.all.shuffled(t.random)
            val next = pictures.removeAt(0)
            picture = next
            draw(next.words.first())
            t.botIn(700)
            return
        }
        picture = null
        t.clock(15_000)
    }

    private fun draw(chosen: String) {
        word = chosen
        step = Step.DRAW
        t.clock(t.option("seconds") * 1000L)
    }

    private fun show() {
        step = Step.SHOW
        if (solved.isEmpty()) t.say(PartyMoment.BAD, painter()) else t.say(PartyMoment.GOOD, t.name(solved.keys.first()))
        t.clock(12_000)
    }

    /** Alucard draws one stroke after the other and is done well before the time is up. */
    override fun botMove() {
        val all = picture?.strokes ?: return
        if (step != Step.DRAW || strokes.size >= all.size) return
        strokes += all[strokes.size]
        t.botIn((t.option("seconds") * 1000L * 6 / 10 / all.size).coerceAtLeast(500))
    }

    private fun partner(): String? = partners[artist]?.takeIf { it in t.active }

    private fun guessers() = partner()?.let(::listOf) ?: t.active.filter { it != artist }

    private fun painter() = if (artist == ALUCARD) "Alucard" else t.name(artist)

    override fun act(id: String, what: String, value: String): Boolean {
        when {
            step == Step.CHOOSE && id == artist && what == "word" -> draw(value.takeIf { it in offer } ?: return false)
            step == Step.DRAW && id == artist && what == "stroke" -> {
                // Colour, width, and at least one point; nothing else gets through.
                if (!Stroke.matches(value) || strokes.size >= MOST_STROKES) return false
                strokes += value
            }
            step == Step.CHOOSE && id == artist && what == "more" -> {
                if (swapped) return false
                swapped = true
                if (words.size < 3) words += PartyWords.drawable.shuffled(t.random)
                offer = List(3) { words.removeAt(0) }
            }
            step == Step.DRAW && id == artist && what == "clear" -> if (strokes.isEmpty()) return false else strokes.clear()
            step == Step.DRAW && id != artist && what == "cheer" -> {
                if (value !in Cheers || cheers.lastOrNull()?.first == t.name(id) && cheers.count { it.first == t.name(id) } > 2) return false
                cheers += t.name(id) to value
                if (cheers.size > 5) cheers.removeFirst()
            }
            step == Step.SHOW && id != artist && artist != ALUCARD && what == "star" -> {
                if (id in stars) return false
                stars[id] = value.toIntOrNull()?.takeIf { it in 1..3 } ?: return false
                t.points[artist] = (t.points[artist] ?: 0) + stars.getValue(id) * STAR
                ready += id
                if (t.active.all { it in ready }) next()
            }
            step == Step.DRAW && id == artist && what == "undo" -> if (strokes.removeLastOrNull() == null) return false
            step == Step.DRAW && id in guessers() && what == "guess" -> {
                val text = tidy(value, 30)
                if (id in solved || text.isEmpty()) return false
                if (alike(text, word) || picture?.words.orEmpty().any { alike(text, it) }) {
                    val full = t.option("seconds") * 1000L
                    solved[id] = 100 + (200 * t.left() / full).toInt().coerceIn(0, 200)
                    t.points[id] = (t.points[id] ?: 0) + solved.getValue(id)
                    // The better the drawing, the more people see it.
                    when {
                        artist == ALUCARD -> Unit
                        // A pair earns together.
                        partner() != null -> t.points[artist] = (t.points[artist] ?: 0) + solved.getValue(id)
                        else -> t.points[artist] = (t.points[artist] ?: 0) + 200 / guessers().size.coerceAtLeast(1)
                    }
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

    /** How long the words are; after half the time the first letter, and later a second one somewhere. */
    private fun gaps(): String {
        val part = 1 - t.left().toDouble() / (t.option("seconds") * 1000L)
        val letters = word.indices.filter { word[it].isLetter() }
        val open = buildSet {
            if (part > 0.5) add(letters.first())
            if (part > 0.75 && letters.size > 4) add(letters[letters.size * 2 / 3])
        }
        return word.mapIndexed { i, c -> if (c == ' ') "  " else if (i in open || !c.isLetter()) "$c" else "_" }.joinToString(" ")
    }

    private fun head() = Block.Title(when (step) {
        Step.CHOOSE -> "${painter()} sucht sich ein Wort aus"
        Step.DRAW -> partner()?.let { "${painter()} zeichnet für ${t.name(it)}" } ?: "${painter()} zeichnet"
        Step.SHOW -> "Es war „$word“"
    })

    private fun hits() = Block.People(guessers().map { Person(t.name(it), solved[it]?.let { p -> "+$p" } ?: "–", it in solved) })

    override fun stage(): List<Block> = when (step) {
        Step.CHOOSE -> listOf(head(), Block.Big("🎨"))
        Step.DRAW -> listOfNotNull(head(), Block.Drawing(number, strokes.toList()), Block.Line(gaps(), Tone.GOLD), if (wrong.isEmpty()) null else Block.Line(wrong.joinToString("  ·  ") { "${it.first}: ${it.second}" }), if (cheers.isEmpty()) null else Block.Line(cheers.joinToString("   ") { "${it.second} ${it.first}" }, Tone.GOLD), hits())
        Step.SHOW -> listOfNotNull(head(), Block.Drawing(number, strokes.toList()), if (stars.isEmpty()) null else Block.Line("Für das Bild: " + "⭐".repeat(stars.values.sum()) + "  +${stars.values.sum() * STAR} für ${painter()}", Tone.GOLD), hits())
    }

    override fun hand(id: String): List<Block> = when (step) {
        Step.CHOOSE -> if (id == artist) listOf(Block.Title("Du bist dran! Was zeichnest du?"), Block.Choices("word", offer.map { Choice(it, it) }), if (swapped) Block.Line("Mehr gibt es nicht. Mutig sein!") else Block.Choices("more", listOf(Choice("1", "🔄 Andere Wörter")))) else listOf(head(), Block.Line("Halt dich bereit zum Raten."))
        Step.DRAW -> when (id) {
            artist -> listOf(Block.Line("Zeichne: $word", Tone.GOLD), Block.Drawing(number, null), Block.Line("Keine Buchstaben und keine Zahlen!"))
            !in guessers() -> listOf(head(), Block.Line("Die anderen beiden sind dran. Schau zu und verrate nichts!"))
            in solved -> listOf(Block.Big("🎉"), Block.Title("Richtig! +${solved[id]}"), Block.Line("Nichts verraten, die anderen raten noch."), cheer())
            else -> listOfNotNull(Block.Title("Was ist das?"), Block.Line(gaps(), Tone.GOLD), near[id]?.let { Block.Line(it, Tone.RED) }, Block.Ask("guess", "Dein Tipp", "Raten", 30, number), cheer())
        }
        Step.SHOW -> if (id != artist && artist != ALUCARD && id !in stars) listOf(head(), Block.Line("Wie gut war das Bild von ${painter()}?", Tone.GOLD), Block.Choices("star", listOf(Choice("1", "⭐"), Choice("2", "⭐⭐"), Choice("3", "⭐⭐⭐")), 3), hits())
        else listOf(head(), hits(), if (id in ready) Block.Line("Warte auf die anderen …", Tone.PLAIN) else Block.Choices("ready", listOf(Choice("1", "Weiter", on = true))))
    }

    companion object {
        const val MOST_STROKES = 400
        /** What a star for the picture is worth. */
        const val STAR = 15
        private val Cheers = listOf("😂", "👏", "🤨", "🔥")
        private fun cheer() = Block.Choices("cheer", Cheers.map { Choice(it, it) }, 4)
        private const val ALUCARD = "@alucard"
        val Stroke = Regex("[0-7];\\d{1,2};\\d{1,4}(,\\d{1,4}){1,1100}")
        val kind = PartyKind(
            "sketch", GameLogo.SKETCH, "🎨", 2, 12, false,
            "Einer kritzelt am Handy, die anderen raten. Je schneller, desto mehr Punkte. Zu zweit zeichnet Alucard, zu viert geht auch 2 gegen 2.",
            listOf(
                "Reihum sucht sich jeder eines von drei Wörtern aus und zeichnet es am eigenen Handy.",
                "Alle anderen tippen, was sie sehen. Kleine Tippfehler machen nichts.",
                "Wer es schneller errät, bekommt mehr Punkte. Wer zeichnet, bekommt etwas für jeden, der es erkennt.",
                "Zu zweit zeichnet Alucard, und ihr ratet gegeneinander.",
                "Bei 2 gegen 2 rät nur dein Partner. Die Punkte bekommt ihr beide.",
                "Nach der halben Zeit gibt es den ersten Buchstaben, später noch einen. Wer nichts weiß, darf wenigstens lachen: Die Gesichter sieht jeder.",
                "Am Schluss gibt jeder dem Bild Sterne. Jeder Stern bringt dem Künstler 15 Punkte.",
                "Buchstaben und Zahlen zu malen ist geschummelt. Alucard sieht alles.",
            ),
            listOf(
                PartyOption("rounds", "Jeder zeichnet", listOf(1 to "1-mal", 2 to "2-mal", 3 to "3-mal"), 2),
                PartyOption("teams", "Zu viert", listOf(0 to "Alle raten", 1 to "2 gegen 2"), 1),
                PartyOption("seconds", "Zeit zum Zeichnen", listOf(45 to "45 s", 75 to "75 s", 120 to "2 Minuten"), 75),
            ),
            ::PartySketch,
        )
    }
}
