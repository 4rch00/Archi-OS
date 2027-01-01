package com.nuvio.app.features.games

/** [fits]: by these words in Wikipedia's description or categories a word is certain to belong; empty: only people can tell. */
internal class TownTopic(val name: String, val fits: String = "", /** First or last name, both count. */ val person: Boolean = false)

/** "Stadt, Land, Alucard": one letter, several categories, everyone writes at once. */
internal class PartyTown(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    private enum class Step { SPIN, WRITE, DEFEND, CHECK, SCORE, CROWN, TOTAL }

    enum class Kind(val title: String, val text: String) {
        NORMAL("", ""),
        BLITZ("⚡ Blitzrunde", "Nur halb so viel Zeit!"),
        BACK("🔚 Verkehrte Welt", "Heute zählt der letzte Buchstabe des Wortes."),
        TWO("✌️ Zwei Buchstaben", "Du darfst dir bei jedem Wort einen aussuchen."),
        LONG("📏 Je länger, desto besser", "Das längste gültige Wort jeder Kategorie bringt 10 Punkte extra."),
        LAST("🔥 Letzte Runde", "Alle Punkte zählen doppelt."),
    }

    enum class Joker(val label: String) {
        DOUBLE("⭐ Doppelt"),
        TIME("⏳ +20 s"),
        FREE("🚪 Freilos"),
    }

    private val letters = LETTERS.toList().shuffled(t.random).toMutableList()
    private val unused = ArrayList<TownTopic>()
    private var kinds: List<Kind> = emptyList()
    private var step = Step.WRITE
    private var round = 0
    private var kind = Kind.NORMAL
    private var chars = ""
    private var fields: List<TownTopic> = emptyList()
    private val answers = LinkedHashMap<String, List<String>>()
    /** Who finds which answer wrong: "player:category". Nobody ever learns who it was. */
    private val doubts = HashMap<String, MutableSet<String>>()
    private val ready = HashSet<String>()
    private val left = HashMap<String, MutableSet<Joker>>()
    private val used = HashMap<String, MutableSet<Joker>>()
    private var gained: Map<String, Int> = emptyMap()
    private var stopped = false
    private var known: Map<WordAsk, WordFound> = emptyMap()
    private var asking = false
    /** Words nobody knows, each with ten seconds for whoever wrote it to talk their way out. */
    private val trials = ArrayDeque<Pair<String, Int>>()
    private val judged = HashSet<Pair<String, Int>>()
    private var talked = false
    /** How the case just ended, shown for a moment. */
    private var verdict: Boolean? = null
    private var cases = 0
    /** What every answer brought. */
    private val worth = HashMap<Pair<String, Int>, Int>()
    private val voted = HashSet<String>()
    /** How many fields everybody has filled, while they write. */
    private val typed = HashMap<String, Int>()
    /** Who had everything first and called it. */
    private var stopper: String? = null
    private var bonus = 0
    /** Which category is being opened. */
    private var page = 0
    /** The best answer of the round, chosen by everybody: who wrote it, and where. */
    private var candidates: List<Pair<String, Int>> = emptyList()
    private val crowns = HashMap<String, Int>()
    private var crowned: List<Pair<String, Int>> = emptyList()

    override fun begin() {
        t.players.forEach { left[it] = if (t.option("jokers") == 1) Joker.entries.toMutableSet() else mutableSetOf() }
        val rounds = t.option("rounds")
        val special = generateSequence { listOf(Kind.BLITZ, Kind.BACK, Kind.TWO, Kind.LONG, Kind.NORMAL).shuffled(t.random) }.flatten()
        // The first one is easy, the last one counts twice, between them it changes.
        kinds = if (t.option("special") == 0) List(rounds) { Kind.NORMAL } else listOf(Kind.NORMAL) + special.take(rounds - 2).toList() + Kind.LAST
        round()
    }

    private fun topics(count: Int): List<TownTopic> {
        val mode = t.option("mode")
        if (mode == CLASSIC) return real.take(count)
        fun chosen(from: List<TownTopic>, key: String) = t.option(key).let { mask -> from.filterIndexed { i, _ -> mask shr i and 1 == 1 } }
        val pool = if (mode == OWN) chosen(real, "own") + chosen(funny, "odd") else real + funny
        // Too few chosen: the classic ones fill up.
        if (pool.size <= count) return (pool + real).distinct().take(count)
        val chosen = ArrayList<TownTopic>()
        while (chosen.size < count) {
            if (unused.isEmpty()) unused += pool.shuffled(t.random).filter { it !in chosen }
            chosen += unused.removeAt(0)
        }
        return chosen
    }

    private fun round() {
        round++
        step = Step.SPIN
        kind = kinds[round - 1]
        if (letters.size < 2) letters += LETTERS.toList().shuffled(t.random)
        chars = if (kind == Kind.BACK) ENDINGS.random(t.random).toString() else letters.removeAt(0).toString()
        if (kind == Kind.TWO) chars += letters.removeAt(0)
        fields = topics(t.option("fields"))
        answers.clear()
        doubts.clear()
        ready.clear()
        used.clear()
        gained = emptyMap()
        stopped = false
        known = emptyMap()
        asking = false
        trials.clear()
        judged.clear()
        worth.clear()
        verdict = null
        typed.clear()
        stopper = null
        bonus = 0
        page = 0
        candidates = emptyList()
        crowns.clear()
        crowned = emptyList()
        t.clock(SPIN)
    }

    private fun write() {
        step = Step.WRITE
        t.clock(t.option("seconds") * if (kind == Kind.BLITZ) 500L else 1000L)
    }

    private fun fits(text: String, field: Int): Boolean = fits(text, chars, kind == Kind.BACK, fields[field].person)

    private fun ask(id: String, field: Int) = WordAsk(answers[id]?.getOrNull(field).orEmpty(), fields[field].fits)
    private fun found(id: String, field: Int): WordFound? = known[ask(id, field)]

    private fun check() {
        step = Step.CHECK
        ready.clear()
        t.clock(LOOK_UP)
        val words = answers.keys.flatMap { id -> fields.indices.filter { fields[it].fits.isNotEmpty() && fits(answers.getValue(id)[it], it) }.map { ask(id, it) } }.distinct()
        if (t.option("online") == 1 && words.isNotEmpty()) {
            asking = true
            val now = round
            t.lookUp(words) { result ->
                if (round == now && step == Step.CHECK && asking) {
                    known = result
                    looked()
                }
            }
        } else {
            looked()
        }
    }

    /** The internet has spoken: first everybody sees what it says, then only what is in doubt goes to the others. */
    private fun looked() {
        asking = false
        if (t.active.size > 1) fields.indices.filter { fields[it].fits.isNotEmpty() }.forEach { f -> answers.keys.filter { it in t.active && open(it, f) }.distinctBy { really(it, f) }.forEach { trials += it to f } }
        // What nobody has ever heard of comes first; at some point it is enough.
        val sorted = trials.sortedBy { (who, f) -> if (found(who, f)?.state == WordState.UNKNOWN) 0 else 1 }.take(MOST_TRIALS)
        trials.clear()
        trials += sorted
        cases = trials.size
        t.clock(if (trials.isEmpty()) 5_000 else 9_000)
    }

    private fun trial() {
        ready.clear()
        verdict = null
        while (trials.isNotEmpty() && trials.first().first !in t.active) trials.removeFirst()
        if (trials.isEmpty()) return score()
        voted.clear()
        step = Step.DEFEND
        // Only a word that exists nowhere needs an excuse; about the others it is enough to vote.
        talked = trials.first().let { (who, f) -> found(who, f)?.state } != WordState.UNKNOWN
        t.clock(if (talked) VOTE else TALK)
    }

    /** The talking is over; whoever has not voted yet gets a moment. */
    private fun heard() {
        talked = true
        if (allVoted()) judge() else t.clock(VOTE)
    }

    private fun allVoted() = t.active.all { it == trials.first().first || it in voted }

    private fun judge() {
        val (who, field) = trials.first()
        val counts = valid(who, field)
        verdict = counts
        // The same word in somebody else's list gets the same verdict.
        answers.keys.filter { it != who && open(it, field) && really(it, field) == really(who, field) }.forEach { doubts["$it:$field"] = if (counts) mutableSetOf() else t.active.filter { other -> other != it }.toMutableSet() }
        t.say(if (counts) PartyMoment.GOOD else PartyMoment.BAD, t.name(who))
        t.clock(VERDICT)
    }

    private fun nextCase() {
        trials.removeFirst()
        trial()
    }

    /** Not certain: the letter is right, but the internet does not know the word or knows it as something else. */
    private fun open(id: String, field: Int): Boolean = fits(answers.getValue(id)[field], field) && found(id, field)?.state != WordState.SURE

    private fun valid(id: String, field: Int): Boolean {
        if (!fits(answers[id]?.getOrNull(field).orEmpty(), field)) return false
        if (!open(id, field)) return true
        val others = t.active.count { it != id }
        val against = doubts["$id:$field"].orEmpty().count { it in t.active }
        return against == 0 || against * 2 < others
    }

    /** The word as it is really written, so a slip does not make two answers of one. */
    private fun really(id: String, field: Int): String = plain(found(id, field)?.title?.takeIf { it.isNotEmpty() } ?: answers.getValue(id)[field])

    private fun score() {
        step = Step.SCORE
        page = 0
        ready.clear()
        val sums = LinkedHashMap<String, Int>()
        fields.indices.forEach { f ->
            val good = answers.keys.filter { valid(it, f) }
            val longest = good.maxOfOrNull { plain(answers.getValue(it)[f]).length }
            good.forEach { id ->
                val same = good.any { it != id && really(it, f) == really(id, f) }
                val points = (if (good.size == 1 && answers.size > 1) 20 else if (same) 5 else 10) + if (kind == Kind.LONG && plain(answers.getValue(id)[f]).length == longest) 10 else 0
                sums[id] = (sums[id] ?: 0) + points
                worth[id to f] = points * if (kind == Kind.LAST) 2 else 1
            }
        }
        used.forEach { (id, jokers) ->
            if (Joker.FREE in jokers && fields.indices.any { !valid(id, it) }) sums[id] = (sums[id] ?: 0) + 10
            if (Joker.DOUBLE in jokers) sums[id] = (sums[id] ?: 0) * 2
        }
        if (kind == Kind.LAST) sums.replaceAll { _, sum -> sum * 2 }
        // Stopping everybody is brave: it only pays when all of it was right.
        stopper?.takeIf { it in answers }?.let { id ->
            bonus = if (fields.indices.all { valid(id, it) }) BRAVE else -BRAVE
            sums[id] = ((sums[id] ?: 0) + bonus).coerceAtLeast(0)
        }
        sums.forEach { (id, sum) -> t.points[id] = (t.points[id] ?: 0) + sum }
        gained = sums
        val best = sums.maxByOrNull { it.value }?.takeIf { it.value > 0 }
        if (best != null) t.say(PartyMoment.GOOD, t.name(best.key)) else t.say(PartyMoment.NOBODY)
        t.clock(PAGE)
    }

    /** One category after the other, then the best answer of the round, then how it stands. */
    private fun turnPage() {
        ready.clear()
        if (step == Step.SCORE && ++page < fields.size) return t.clock(PAGE)
        if (step == Step.SCORE && t.option("crown") == 1 && t.active.size > 2) {
            candidates = fields.indices.flatMap { f -> answers.keys.filter { valid(it, f) && worth[it to f].let { w -> w != null && w >= 10 } }.distinctBy { really(it, f) }.map { it to f } }.shuffled(t.random).take(6)
            if (candidates.size > 1) {
                step = Step.CROWN
                return t.clock(CROWN)
            }
        }
        if (step == Step.CROWN && crowns.isNotEmpty()) {
            val counts = crowns.values.groupingBy { it }.eachCount()
            crowned = counts.filter { it.value == counts.values.max() }.keys.map(candidates::get)
            crowned.forEach { (id, _) ->
                t.points[id] = (t.points[id] ?: 0) + LOVED
                gained = gained + (id to (gained[id] ?: 0) + LOVED)
            }
        }
        step = Step.TOTAL
        t.clock(14_000)
    }

    private fun next() {
        if (round >= t.option("rounds")) winByPoints { "$it kennt sich überall aus." } else round()
    }

    private fun everyone(): Boolean = t.active.all { it in ready }

    override fun act(id: String, what: String, value: String): Boolean {
        when {
            step == Step.WRITE && what == "words" -> {
                val lines = value.split('\n')
                typed[id] = lines.count { it.isNotBlank() }.coerceAtMost(fields.size)
                answers[id] = fields.indices.map { tidy(lines.getOrElse(it) { "" }, 28) }
                ready += id
                when {
                    everyone() -> check()
                    // Whoever has everything stops the others soon.
                    !stopped && fields.indices.all { fits(answers.getValue(id)[it], it) } -> {
                        stopped = true
                        stopper = id
                        val rest = t.option("stop") * 1000L
                        if (rest == 0L) check() else if (t.left() > rest) t.clock(rest)
                    }
                }
            }
            step == Step.WRITE && what == "typed" -> typed[id] = value.toIntOrNull()?.coerceIn(0, fields.size) ?: return false
            step == Step.CROWN && what == "crown" -> {
                val choice = value.toIntOrNull()?.takeIf { it in candidates.indices && candidates[it].first != id } ?: return false
                crowns[id] = choice
                if (t.active.all { it in crowns }) turnPage()
            }
            step == Step.WRITE && what == "joker" -> {
                val joker = Joker.entries.firstOrNull { it.name == value } ?: return false
                if (left[id]?.remove(joker) != true) return false
                used.getOrPut(id) { mutableSetOf() } += joker
                if (joker == Joker.TIME) t.clock(t.left() + 20_000)
            }
            step == Step.DEFEND && what == "said" -> {
                if (id != trials.first().first || talked || verdict != null) return false
                heard()
            }
            step == Step.DEFEND && what == "vote" -> {
                val (who, field) = trials.first()
                if (verdict != null || id == who || value != "0" && value != "1") return false
                val against = doubts.getOrPut("$who:$field") { mutableSetOf() }
                if (value == "0") against += id else against -= id
                voted += id
                if (talked && allVoted()) judge()
            }
            step == Step.CHECK && what == "ready" && !asking -> {
                ready += id
                if (everyone()) trial()
            }
            step == Step.SCORE && what == "ready" -> {
                ready += id
                if (everyone()) turnPage()
            }
            step == Step.TOTAL && what == "ready" -> {
                ready += id
                if (everyone()) next()
            }
            else -> return false
        }
        return true
    }

    override fun timeUp() = when (step) {
        Step.SPIN -> write()
        Step.WRITE -> check()
        Step.SCORE, Step.CROWN -> turnPage()
        Step.TOTAL -> next()
        Step.DEFEND -> if (verdict != null) nextCase() else if (talked) judge() else heard()
        // The internet took too long: people decide.
        Step.CHECK -> if (asking) looked() else trial()
    }

    override fun gone(id: String) {
        when {
            step == Step.DEFEND -> if (verdict != null) Unit else if (trials.first().first == id) nextCase() else if (talked && allVoted()) judge()
            step == Step.SPIN -> Unit
            step == Step.CROWN -> if (t.active.all { it in crowns }) turnPage()
            everyone() && !asking -> timeUp()
        }
    }

    private fun letter() = chars.toList().joinToString(" / ")
    private fun shown(topic: TownTopic) = if (kind == Kind.BACK) "${topic.name} … $chars" else "${letter()} · ${topic.name}"
    private fun head() = Block.Title(if (over != null) "Das war’s" else "Runde $round von ${t.option("rounds")}")
    private fun special() = if (kind == Kind.NORMAL) null else Block.Line("${kind.title}: ${kind.text}", Tone.GOLD)

    /** Every category with everybody's word: ✓ is certain, ❓ is in doubt, ✕ does not count. */
    private fun sheet(solved: Boolean): List<Block> = fields.indices.flatMap { f ->
        listOf(Block.Line(shown(fields[f]), Tone.GOLD), Block.People(t.players.filter { it in answers }.map { id ->
            val text = answers.getValue(id)[f]
            val good = if (solved) valid(id, f) else fits(text, f)
            val sign = if (text.isEmpty()) "" else if (!good) " ✕" else if (!solved && fields[f].fits.isNotEmpty() && open(id, f)) " ❓" else " ✓"
            Person(t.name(id), text.ifEmpty { "–" } + sign + (worth[id to f]?.takeIf { solved }?.let { "  +$it" } ?: ""), on = solved && (worth[id to f] ?: 0) >= 20, out = !good)
        }))
    }

    /** One category, the best answers first. */
    private fun opened(f: Int): List<Block> = listOf(
        Block.Line("Kategorie ${f + 1} von ${fields.size}", Tone.SOFT), Block.Title(shown(fields[f])),
        Block.People(answers.keys.sortedByDescending { worth[it to f] ?: 0 }.map { id ->
            val text = answers.getValue(id)[f]
            val points = worth[id to f]
            val note = if (text.isEmpty()) "–" else if (points == null) "$text  ✕" else "$text  +$points" + (if (points >= 20) "  ⭐ nur du!" else "")
            Person(t.name(id), note, on = (points ?: 0) >= 20, out = points == null)
        }),
    )

    private fun total(): List<Block> = listOfNotNull(
        Block.Title("Runde $round: das kam dabei heraus"),
        stopper?.takeIf { it in answers }?.let { Block.Line(if (bonus > 0) "🛑 ${t.name(it)} hat gestoppt, und alles stimmt: +$BRAVE" else "🛑 ${t.name(it)} hat gestoppt, aber nicht alles stimmt: −$BRAVE", if (bonus > 0) Tone.GOLD else Tone.RED) },
        if (crowned.isEmpty()) null else Block.Line("👑 Lieblingsantwort: " + crowned.joinToString("  und  ") { (id, f) -> "„${answers.getValue(id)[f]}“ von ${t.name(id)}" } + "  +$LOVED", Tone.GOLD),
        Block.People(answers.keys.sortedByDescending { gained[it] ?: 0 }.mapIndexed { i, id ->
            Person(t.name(id), "+${gained[id] ?: 0}" + used[id].orEmpty().joinToString("") { " " + it.label.substringBefore(' ') }, on = i == 0 && (gained[id] ?: 0) > 0)
        }),
    )

    /** Why this word is on trial, in one sentence. */
    private fun charge(who: String, field: Int): String {
        val what = found(who, field)
        val topic = fields[field].name
        return when (what?.state) {
            WordState.UNKNOWN -> "Alucard hat das nirgends gefunden."
            WordState.CLOSE -> "Alucard kennt nur „${what.title}“. Ist das gemeint?"
            WordState.FOUND -> if (what.what.isEmpty() || "Begriffskl" in what.what) "Das gibt es. Passt es zu „$topic“?" else "Alucard sagt, das ist: ${what.what.take(60)}. Passt das zu „$topic“?"
            else -> "Alucard konnte es nicht nachschlagen. Passt es zu „$topic“?"
        }
    }

    private fun trialHead(who: String, field: Int) = listOf(
        Block.Line("Fall ${cases - trials.size + 1} von $cases", Tone.SOFT),
        Block.Title("${t.name(who)} schreibt bei „${shown(fields[field])}“:"), Block.Big("„${answers.getValue(who)[field]}“"),
    )

    override fun stage(): List<Block> = when (step) {
        Step.SPIN -> listOfNotNull(head(), special(), Block.Roll(if (kind == Kind.BACK) "…$chars" else letter(), round), Block.Tiles("", fields.map { Tile("", it.name, "", -1) }), Block.Line("Finger an die Tasten!", Tone.GOLD))
        Step.WRITE -> listOfNotNull(
            head(), special(), Block.Big(if (kind == Kind.BACK) "…$chars" else letter()),
            Block.Tiles("", fields.map { Tile("", it.name, "", -1) }),
            Block.Line(if (stopped) "🛑 STOPP! ${t.name(stopper)} ist fertig. Schnell!" else "Schreibt am Handy.", if (stopped) Tone.RED else Tone.PLAIN),
            Block.People(t.active.map { Person(t.name(it), (typed[it] ?: 0).let { n -> "●".repeat(n) + "○".repeat((fields.size - n).coerceAtLeast(0)) } + if (it in ready) "  ✓" else "", it in ready) }),
        )
        Step.DEFEND -> trials.first().let { (who, field) ->
            trialHead(who, field) + (verdict?.let { listOf(Block.Title(if (it) "✅ Zählt!" else "❌ Zählt nicht!")) } ?: listOf(
                Block.Line(charge(who, field), Tone.GOLD),
                Block.Line(if (talked) "Stimmt am Handy ab: Zählt das?" else "${t.name(who)}, rechtfertige dich! 10 Sekunden, laut und deutlich.", Tone.PLAIN),
                Block.People(t.active.filter { it != who }.map { Person(t.name(it), if (it in voted) "hat abgestimmt" else "überlegt …", it in voted) }),
            ))
        }
        Step.CHECK -> listOf(head(), Block.Line(if (asking) "🧛 Alucard schlägt eure Wörter nach …" else if (trials.isEmpty()) "Alucard ist mit allem einverstanden." else "✓ ist bestätigt. Über ❓ stimmt ihr gleich ab, eines nach dem anderen.", if (asking) Tone.PLAIN else Tone.GOLD)) + sheet(false)
        Step.SCORE -> opened(page)
        Step.CROWN -> listOf(Block.Title("👑 Welche Antwort ist die beste?"), Block.Line("Stimmt am Handy ab. Sie bringt $LOVED Punkte.", Tone.GOLD), Block.Tiles("", candidates.map { (id, f) -> Tile("", answers.getValue(id)[f], fields[f].name, -1) }))
        Step.TOTAL -> total()
    }

    /** The own answers on the phone. */
    private fun mine(id: String, solved: Boolean): List<Block> = if (id !in answers) emptyList() else listOf(Block.People(fields.indices.map { f ->
        val text = answers.getValue(id)[f]
        val good = if (solved) valid(id, f) else fits(text, f)
        Person(fields[f].name, text.ifEmpty { "–" } + if (text.isEmpty()) "" else if (!good) " ✕" else if (solved) "  +${worth[id to f] ?: 0}" else if (fields[f].fits.isNotEmpty() && open(id, f)) " ❓" else " ✓", out = !good)
    }))

    override fun hand(id: String): List<Block> = when (step) {
        Step.SPIN -> listOfNotNull(Block.Big(if (kind == Kind.BACK) "…$chars" else letter()), special(), Block.Line("Gleich geht es los!", Tone.GOLD), Block.People(fields.map { Person(it.name, "") }))
        Step.WRITE -> {
            val jokers = left[id].orEmpty()
            val mine = used[id].orEmpty()
            listOfNotNull(
                Block.Big(if (kind == Kind.BACK) "…$chars" else letter()), special(),
                if (id in ready) Block.Line("Abgegeben. Du kannst noch etwas ändern.", Tone.GOLD) else if (stopped) Block.Line("🛑 STOPP! Schnell, gib ab, was du hast!", Tone.RED) else null,
                Block.Form("words", fields.map { it.name }, if (id in ready) "Noch einmal abgeben" else "STOPP! 🛑", 28, round),
                if (jokers.isEmpty()) null else Block.Line("Deine Joker, jeder geht einmal pro Spiel:"),
                if (jokers.isEmpty()) null else Block.Choices("joker", jokers.sorted().map { Choice(it.name, it.label) }, jokers.size),
                if (mine.isEmpty()) null else Block.Line("Eingesetzt: " + mine.joinToString(" ") { it.label }, Tone.GOLD),
            )
        }
        Step.DEFEND -> trials.first().let { (who, field) ->
            val against = id in doubts["$who:$field"].orEmpty()
            trialHead(who, field) + when {
                verdict != null -> listOf(Block.Title(if (verdict == true) "✅ Zählt!" else "❌ Zählt nicht!"))
                id == who -> listOf(
                    Block.Line(charge(who, field), Tone.GOLD), Block.Line(if (talked) "Das ist dein Wort. Die anderen entscheiden." else "Das ist dein Wort. Überzeug die anderen, laut!"),
                ) + if (talked) emptyList() else listOf(Block.Choices("said", listOf(Choice("1", "Mehr sage ich dazu nicht"))))
                else -> listOf(
                    Block.Line(charge(who, field), Tone.GOLD),
                    Block.Choices("vote", listOf(Choice("1", "👍 Zählt", on = id in voted && !against, color = 2), Choice("0", "👎 Zählt nicht", on = id in voted && against, color = 3)), 2),
                    Block.Line(if (id in voted) "Danke! Du kannst es dir noch anders überlegen." else "Niemand erfährt, wie du entscheidest."),
                )
            }
        }
        Step.CHECK -> if (asking) listOf(Block.Big("🧛"), Block.Title("Alucard schlägt nach …")) else listOf(
            Block.Title(if (cases == 0) "Alles bestätigt!" else if (cases == 1) "1 Wort ist strittig" else "$cases Wörter sind strittig"),
            Block.Line(if (cases == 0) "Es gibt nichts abzustimmen." else "Gleich stimmt ihr darüber ab, eines nach dem anderen."),
        ) + mine(id, false) + if (id in ready) Block.Line("Warte auf die anderen …") else Block.Choices("ready", listOf(Choice("1", "Weiter", on = true)))
        Step.SCORE -> opened(page) + if (id in ready) Block.Line("Warte auf die anderen …") else Block.Choices("ready", listOf(Choice("1", if (page + 1 < fields.size) "Nächste Kategorie" else "Weiter", on = true)))
        Step.CROWN -> listOf(Block.Title("👑 Welche Antwort ist die beste?"), Block.Line("Deine eigene geht natürlich nicht.")) +
            Block.Choices("crown", candidates.mapIndexed { i, (who, f) -> Choice("$i", "${answers.getValue(who)[f]}  (${fields[f].name})", on = crowns[id] == i, enabled = who != id) })
        Step.TOTAL -> listOf(Block.Title("+${gained[id] ?: 0} Punkte")) + total().drop(1) + mine(id, true) +
            if (id in ready) Block.Line("Warte auf die anderen …", Tone.PLAIN) else Block.Choices("ready", listOf(Choice("1", "Weiter", on = true)))
    }

    companion object {
        /** The letter rolls. */
        const val SPIN = 3_600L
        /** So long a category stays open. */
        const val PAGE = 8_000L
        const val CROWN = 20_000L
        const val LOVED = 15
        const val BRAVE = 10
        const val LOOK_UP = 12_000L
        const val TALK = 10_000L
        const val VOTE = 15_000L
        const val VERDICT = 3_500L
        const val MOST_TRIALS = 6
        const val CLASSIC = 0
        const val OWN = 2
        /** Without the ones that lead nowhere. */
        const val LETTERS = "ABDEFGHIKLMNOPRSTUVWZ"
        /** Letters words end with often enough. */
        const val ENDINGS = "AEHLNRST"

        fun fits(text: String, letters: String, last: Boolean = false, person: Boolean = false): Boolean {
            val words = (if (person) text.split(' ', '-') else listOf(text)).map(::plain).filter { it.isNotEmpty() }
            return plain(text).length >= 2 && words.any { word -> (if (last) word.last() else word.first()).uppercaseChar() in letters }
        }

        /** The first ones are the classic game, in this order. The place in the list is what is kept as chosen. */
        val real = listOf(
            TownTopic("Stadt", "stadt|gemeinde|metropole|^ort in|kommune"),
            TownTopic("Land", "^staat|mitgliedstaat|inselstaat|binnenstaat|republik|königreich|bundesland"),
            TownTopic("Fluss oder See", "fluss|strom in|gewässer|see in |bach in|stausee|meer"),
            TownTopic("Tier", "tier|vogel|fisch|hunderasse|säuger|insekt|reptil|schlange|käfer|affe|katzen|hunde|zoolog"),
            TownTopic("Vorname", "vorname"),
            TownTopic("Beruf", "beruf|tätigkeit|ausbildung|handwerk"),
            TownTopic("Schauspieler", "schauspieler|darsteller", true),
            TownTopic("Film oder Serie", "film|serie|sitcom|anime"),
            TownTopic("Film- oder Comicfigur", "fiktive|figur|superheld"),
            TownTopic("Musiker oder Band", "musiker|sänger|band$|band |rapper|komponist|musikgruppe|boygroup|^dj", true),
            TownTopic("Sportler", "sportler|spieler|fahrer|läufer|boxer|schwimmer|springer|athlet|olympia", true),
            TownTopic("Berühmte Persönlichkeit", "^mann$|^frau$|^geboren|^gestorben", true),
            TownTopic("Fußballverein", "fußballverein|fußballclub|fußballklub|sportverein"),
            TownTopic("Videospiel", "computerspiel|videospiel"),
            TownTopic("Buch oder Autor", "roman|literarisches|schriftsteller|autor|buch", true),
            TownTopic("Hauptstadt", "hauptstadt"),
            TownTopic("Berg", "^berg|gebirge|vulkan|gipfel|berg in"),
            TownTopic("Insel", "insel"),
            TownTopic("Sprache", "sprache"),
            TownTopic("Musikinstrument", "instrument"),
            TownTopic("Essen", "speise|gericht|lebensmittel|gemüse|obst|frucht|gebäck|brot|wurst|käse|nahrungs"),
            TownTopic("Getränk", "getränk|cocktail|bier|wein|spirituose|kaffee|tee$|saft"),
            TownTopic("Süßigkeit", "süßware|schokolade|konfekt|bonbon|dessert|süßspeise|gebäck|kuchen"),
            TownTopic("Pflanze", "pflanze|blume|baum|strauch|kraut|gewächs"),
            TownTopic("Sport oder Hobby", "sport|spiel|freizeit|hobby|handarbeit|tanz"),
            TownTopic("Kleidung", "kleidung|schuh|kopfbedeckung|mode|accessoire"),
            TownTopic("Möbel oder Gerät", "möbel|gerät|werkzeug|maschine|haushalt"),
            TownTopic("Auto oder Fahrzeug", "automobil|fahrzeug|pkw|motorrad|schiff|flugzeug"),
            TownTopic("Marke oder Firma", "unternehmen|marke|hersteller|konzern"),
            TownTopic("Körperteil", "körper|anatomie|organ|knochen|muskel|gliedmaße"),
        )

        /** Only the others can tell whether an answer is any good. */
        val funny = listOf(
            "Das findet man in Alucards Sarg", "Ausrede fürs Zuspätkommen", "Schlechtes Geschenk", "Das hasst jeder Vampir", "Darüber streiten Paare",
            "Das vergisst man im Urlaub", "Das riecht komisch", "Schlechter Name für ein Haustier", "Das macht man nur, wenn keiner schaut", "Das gehört nicht in die Mikrowelle",
        ).map { TownTopic(it) }

        val kind = PartyKind(
            "town", GameLogo.TOWN, "📝", 2, 12, false,
            "Ein Buchstabe, ein paar Kategorien, und alle schreiben gleichzeitig. Alucard schlägt alles nach, und nur über das Strittige stimmt ihr ab. Ab 2 Leuten.",
            listOf(
                "Zu jeder Kategorie ein Wort mit dem gezeigten Buchstaben. Alle schreiben gleichzeitig.",
                "Hast du alles ausgefüllt, drück auf STOPP! Dann läuft den anderen die Zeit davon. Stimmt alles, bekommst du 10 Punkte extra, sonst verlierst du 10.",
                "Danach schlägt Alucard alle Wörter nach. Was passt, zählt sofort.",
                "Was strittig ist, kommt einzeln auf den Bildschirm, und die anderen stimmen am Handy ab. Ist die Hälfte dagegen, zählt es nicht. Kennt Alucard ein Wort gar nicht, darfst du dich vorher 10 Sekunden lang rechtfertigen.",
                "Als Einziger etwas gefunden 20 Punkte, eigene Antwort 10, gleiche Antwort 5. Danach wählt ihr die Lieblingsantwort der Runde: 15 Punkte.",
                "Jeder hat drei Joker, jeden einmal pro Spiel: ⭐ deine Punkte der Runde zählen doppelt, ⏳ 20 Sekunden mehr für alle, 🚪 ein leeres oder ungültiges Feld bringt trotzdem 10 Punkte.",
            ),
            listOf(
                PartyOption("mode", "Kategorien", listOf(CLASSIC to "Klassisch: Stadt, Land, Fluss", 1 to "Zufällig gemischt", OWN to "Selbst wählen"), CLASSIC),
                PartyOption("own", "Welche dürfen vorkommen?", real.mapIndexed { i, topic -> i to topic.name }, 7, multi = true, onlyWhen = "mode" to OWN),
                PartyOption("odd", "Und welche schrägen?", funny.mapIndexed { i, topic -> i to topic.name }, 0, multi = true, onlyWhen = "mode" to OWN),
                PartyOption("fields", "Wie viele", listOf(3 to "3", 4 to "4", 5 to "5", 6 to "6"), 3),
                PartyOption("rounds", "Runden", listOf(3 to "3", 5 to "5", 8 to "8", 12 to "12"), 5),
                PartyOption("seconds", "Zeit zum Schreiben", listOf(45 to "45 s", 60 to "1 Minute", 90 to "1½ Minuten", 150 to "2½ Minuten"), 60),
                PartyOption("stop", "Nach dem Stopp bleiben", listOf(0 to "0 s: sofort Schluss", 5 to "5 s", 15 to "15 s"), 5),
                PartyOption("crown", "Lieblingsantwort wählen", listOf(1 to "Ja", 0 to "Nein"), 1),
                PartyOption("special", "Besondere Runden", listOf(1 to "Ja", 0 to "Nein"), 1),
                PartyOption("jokers", "Joker", listOf(1 to "Ja", 0 to "Nein"), 1),
                PartyOption("online", "Bei Wikipedia nachschlagen", listOf(1 to "Ja", 0 to "Nein"), 1),
            ),
            ::PartyTown,
        )
    }
}
