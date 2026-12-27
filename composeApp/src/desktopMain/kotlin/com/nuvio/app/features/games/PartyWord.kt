package com.nuvio.app.features.games

/** "Ein Wort zu viel": everyone knows the secret word but one, who has to talk along. */
internal class PartyWord(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    private enum class Step { LOOK, HINT, TALK, VOTE, LAST, SHOW }

    private val topics = PartyWords.topics.entries.shuffled(t.random)
    private var step = Step.LOOK
    private var round = 0
    private var topic = ""
    private var word = ""
    private var choices: List<String> = emptyList()
    private var fake = ""
    private var order: List<String> = emptyList()
    private var lap = 0
    private var speaker = 0
    private val hints = LinkedHashMap<String, MutableList<String>>()
    private val votes = LinkedHashMap<String, String>()
    private val ready = HashSet<String>()
    private var news = ""

    override fun begin() = round()

    private fun round() {
        round++
        step = Step.LOOK
        val (name, words) = topics[(round - 1) % topics.size]
        topic = name
        choices = words.shuffled(t.random).take(8)
        word = choices.random(t.random)
        choices = choices.sorted()
        fake = t.active.random(t.random)
        order = t.active.shuffled(t.random)
        lap = 1
        speaker = 0
        hints.clear()
        votes.clear()
        ready.clear()
        news = ""
        t.clock(20_000)
    }

    private fun speak() {
        while (speaker < order.size && order[speaker] !in t.active) speaker++
        when {
            speaker < order.size -> {
                step = Step.HINT
                t.clock(t.option("seconds") * 1000L)
            }
            lap < t.option("laps") -> {
                lap++
                speaker = 0
                speak()
            }
            else -> {
                step = Step.TALK
                ready.clear()
                t.clock(60_000)
            }
        }
    }

    private fun vote() {
        step = Step.VOTE
        votes.clear()
        t.clock(30_000)
    }

    private fun count() {
        val counts = votes.filterKeys { it in t.active }.values.groupingBy { it }.eachCount()
        val most = counts.values.maxOrNull() ?: 0
        val named = counts.filterValues { it == most }.keys
        // Only a clear majority catches somebody.
        if (named.singleOrNull() == fake) {
            step = Step.LAST
            news = "${t.name(fake)} ist aufgeflogen, darf aber noch raten."
            t.clock(20_000)
        } else {
            give(fake, 3)
            news = if (named.size == 1) "Falsch! ${t.name(named.single())} war unschuldig. Ahnungslos war ${t.name(fake)}." else "Ihr seid euch nicht einig. Ahnungslos war ${t.name(fake)}."
            t.say(PartyMoment.GOOD, t.name(fake))
            show()
        }
    }

    private fun give(id: String, points: Int) {
        t.points[id] = (t.points[id] ?: 0) + points
    }

    private fun solve(guess: String?) {
        if (guess == word) {
            give(fake, 2)
            news = "${t.name(fake)} fliegt auf, errät aber „$word“!"
            t.say(PartyMoment.LUCK, t.name(fake))
        } else {
            news = "${t.name(fake)} fliegt auf und rät daneben."
            t.say(PartyMoment.BAD, t.name(fake))
        }
        votes.filterValues { it == fake }.keys.forEach { give(it, if (guess == word) 1 else 2) }
        show()
    }

    private fun show() {
        step = Step.SHOW
        ready.clear()
        t.clock(20_000)
    }

    private fun next() = if (round >= t.option("rounds")) winByPoints { "$it hat alle durchschaut." } else round()

    override fun act(id: String, what: String, value: String): Boolean {
        when {
            what == "ready" && step in listOf(Step.LOOK, Step.TALK, Step.SHOW) -> {
                ready += id
                if (t.active.all { it in ready }) timeUp()
            }
            step == Step.HINT && what == "hint" && id == order[speaker] -> {
                val text = tidy(value, 24)
                if (text.isEmpty()) return false
                if (id != fake && plain(word) in plain(text)) return false
                hints.getOrPut(id) { mutableListOf() } += text
                speaker++
                speak()
            }
            step == Step.VOTE && what == "vote" && value != id && value in t.active -> {
                votes[id] = value
                if (t.active.all { it in votes }) count()
            }
            step == Step.LAST && what == "guess" && id == fake && value in choices -> solve(value)
            else -> return false
        }
        return true
    }

    override fun timeUp() {
        when (step) {
            Step.LOOK -> speak()
            Step.HINT -> {
                hints.getOrPut(order[speaker]) { mutableListOf() } += "…"
                speaker++
                speak()
            }
            Step.TALK -> vote()
            Step.VOTE -> count()
            Step.LAST -> solve(null)
            Step.SHOW -> next()
        }
    }

    override fun gone(id: String) {
        when {
            step == Step.SHOW -> if (t.active.all { it in ready }) next()
            id == fake -> {
                news = "Der Ahnungslose ist weg: Es war ${t.name(id)}. Diese Runde zählt nicht."
                show()
            }
            step == Step.HINT -> if (order[speaker] == id) speak()
            step == Step.VOTE -> if (t.active.all { it in votes }) count()
            step == Step.LAST -> Unit
            else -> if (t.active.all { it in ready }) timeUp()
        }
    }

    private fun head() = Block.Line("Runde $round von ${t.option("rounds")} · Thema: $topic", Tone.GOLD)
    private fun said() = Block.People(order.filter { it in t.active || it in hints }.map { id -> Person(t.name(id), hints[id].orEmpty().joinToString(" · ").ifEmpty { "–" }, step == Step.HINT && order[speaker] == id) })
    private fun board() = Block.Tiles("", choices.map { Tile("", it, "", -1, on = step == Step.SHOW && it == word) })

    override fun stage(): List<Block> = when (step) {
        Step.LOOK -> listOf(head(), Block.Title("Schaut heimlich auf euer Handy"), board(), Block.Line("Alle kennen das Wort. Nur einer nicht.", Tone.PLAIN))
        Step.HINT -> listOf(head(), Block.Title("${t.name(order[speaker])} gibt einen Hinweis"), board(), said())
        Step.TALK -> listOf(head(), Block.Title("Wer hat keine Ahnung?"), board(), said(), Block.Line("Redet darüber. Danach wird abgestimmt.", Tone.PLAIN))
        Step.VOTE -> listOf(head(), Block.Title("Stimmt am Handy ab"), said(), Block.Line("${votes.size} von ${t.active.size} haben gewählt.", Tone.PLAIN))
        Step.LAST -> listOf(head(), Block.Title(news), board())
        Step.SHOW -> listOf(head(), Block.Title("Das Wort war „$word“"), Block.Line(news, Tone.PLAIN), Block.People(votes.map { (who, whom) -> Person(t.name(who), "→ ${t.name(whom)}", whom == fake) }))
    }

    private fun secret(id: String) = Block.Secret("Dein Geheimnis", if (id == fake) "Du hast keine Ahnung!\nTu so, als wüsstest du das Wort." else "Das Wort ist:\n$word")
    private fun wait(id: String, label: String) = if (id in ready) Block.Line("Warte auf die anderen …", Tone.PLAIN) else Block.Choices("ready", listOf(Choice("1", label, on = true)))

    override fun hand(id: String): List<Block> = when (step) {
        Step.LOOK -> listOf(head(), secret(id), board(), wait(id, "Gemerkt"))
        Step.HINT -> if (order[speaker] == id) listOf(Block.Title("Du bist dran! Gib einen Hinweis"), secret(id), Block.Ask("hint", "Ein Wort dazu", "Sagen", 24, round * 10 + lap), Block.Line("Nicht zu genau, sonst errät es der Ahnungslose. Das Wort selbst geht nicht."), said())
            else listOf(Block.Title("${t.name(order[speaker])} ist dran"), secret(id), said())
        Step.TALK -> listOf(Block.Title("Wer hat keine Ahnung?"), secret(id), said(), wait(id, "Bereit zum Abstimmen"))
        Step.VOTE -> listOf(Block.Title("Wer war es?"), Block.Choices("vote", t.active.filter { it != id }.map { Choice(it, t.name(it), on = votes[id] == it) }))
        Step.LAST -> if (id == fake) listOf(Block.Title("Erwischt! Welches Wort war es?"), Block.Choices("guess", choices.map { Choice(it, it) }, 2)) else listOf(Block.Title(news))
        Step.SHOW -> listOf(Block.Title("Das Wort war „$word“"), Block.Line(news, Tone.PLAIN), wait(id, "Weiter"))
    }

    companion object {
        val kind = PartyKind(
            "word", GameLogo.WORD, "🤐", 3, 12, false,
            "Alle kennen das geheime Wort, nur einer nicht. Wer redet sich heraus? Ab 3 Leuten.",
            listOf(
                "Am Handy steht das geheime Wort. Einer sieht nur, dass er keine Ahnung hat.",
                "Reihum gibt jeder einen kurzen Hinweis. Zu genau hilft dem Ahnungslosen, zu ungenau macht verdächtig.",
                "Danach redet ihr und stimmt ab, wer es war.",
                "Bleibt er unentdeckt, bekommt er 3 Punkte. Fliegt er auf, darf er das Wort noch erraten und bekommt dafür 2.",
                "Wer richtig getippt hat, bekommt 2 Punkte, oder 1, wenn das Wort noch erraten wird.",
            ),
            listOf(
                PartyOption("rounds", "Runden", listOf(3 to "3", 5 to "5", 8 to "8"), 5),
                PartyOption("laps", "Hinweise pro Person", listOf(1 to "1", 2 to "2"), 1),
                PartyOption("seconds", "Zeit pro Hinweis", listOf(20 to "20 s", 40 to "40 s", 60 to "60 s"), 40),
            ),
            ::PartyWord,
        )
    }
}
