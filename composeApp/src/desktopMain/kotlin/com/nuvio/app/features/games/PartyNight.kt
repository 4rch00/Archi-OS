package com.nuvio.app.features.games

/** "Vollmond über Archidorf": secret roles, vampires at night, a village by day. */
internal class PartyNight(table: PartyTable) : PartyRules(table) {
    enum class Role(val title: String, val sign: String, val text: String) {
        VAMPIRE("Vampir", "🧛", "Beiß nachts gemeinsam mit den anderen Vampiren jemanden. Tagsüber tust du ganz harmlos."),
        SEER("Hellseherin", "🔮", "Jede Nacht siehst du, ob jemand ein Vampir ist."),
        DOCTOR("Knoblauchbauer", "🧄", "Jede Nacht schützt du jemanden vor den Vampiren, aber nie zweimal hintereinander denselben."),
        HUNTER("Jägerin", "🏹", "Wenn du stirbst, nimmst du jemanden mit."),
        FOOL("Dorfnarr", "🤡", "Du gewinnst allein, wenn dich das Dorf hinauswirft."),
        VILLAGER("Dorfbewohner", "🧑‍🌾", "Finde heraus, wer ein Vampir ist, und stimm klug ab."),
    }

    private enum class Step { ROLES, NIGHT, MORNING, TALK, VOTE, RESULT, HUNT }

    private val roles = LinkedHashMap<String, Role>()
    private val dead = LinkedHashSet<String>()
    private val picks = LinkedHashMap<String, String>()
    private val seen = HashMap<String, MutableList<String>>()
    private val ready = HashSet<String>()
    private var step = Step.ROLES
    private var night = 0
    private var guarded = ""
    private var hunter = ""
    private var back = Step.MORNING
    private var news = ""

    private val living get() = t.active.filter { it !in dead }
    private fun role(id: String) = roles.getValue(id)
    private fun vampires() = living.filter { role(it) == Role.VAMPIRE }

    override fun begin() {
        val n = t.players.size
        val deck = ArrayList<Role>()
        repeat(when { n < 7 -> 1; n < 11 -> 2; else -> 3 }) { deck += Role.VAMPIRE }
        deck += Role.SEER
        if (n >= 5) deck += Role.DOCTOR
        if (n >= 6 && t.option("extra") == 1) deck += Role.HUNTER
        if (n >= 7 && t.option("extra") == 1) deck += Role.FOOL
        while (deck.size < n) deck += Role.VILLAGER
        deck.shuffle(t.random)
        t.players.forEachIndexed { i, id -> roles[id] = deck[i] }
        t.clock(30_000)
    }

    private fun night() {
        night++
        step = Step.NIGHT
        picks.clear()
        ready.clear()
        t.say(PartyMoment.NIGHT)
        t.clock(t.option("night") * 1000L)
    }

    private fun morning() {
        val bites = picks.filterKeys { it in vampires() }.values.filter { it in living }
        val victim = bites.groupingBy { it }.eachCount().let { counts -> counts.filterValues { it == counts.values.max() }.keys.randomOrNull(t.random) }
        val doctor = living.firstOrNull { role(it) == Role.DOCTOR }
        val safe = doctor?.let { picks[it] }.orEmpty()
        guarded = safe
        step = Step.MORNING
        ready.clear()
        if (victim == null || victim == safe) {
            news = if (victim == null) "Eine ruhige Nacht. Alle leben noch." else "Heute Nacht roch es nach Knoblauch. Alle leben noch!"
            t.clock(12_000)
        } else {
            news = "${t.name(victim)} wurde gebissen und war ${role(victim).sign} ${role(victim).title}."
            t.clock(12_000)
            die(victim, Step.MORNING)
        }
    }

    private fun die(id: String, then: Step) {
        dead += id
        t.say(PartyMoment.DEATH, t.name(id))
        if (decided()) return
        if (role(id) == Role.HUNTER && living.isNotEmpty() && id in t.active) {
            step = Step.HUNT
            hunter = id
            back = then
            t.clock(20_000)
        }
    }

    private fun decided(): Boolean {
        val bad = vampires()
        val good = living - bad.toSet()
        when {
            bad.isEmpty() -> t.active.filter { role(it) != Role.VAMPIRE && role(it) != Role.FOOL }.let { finish(it, "Das Dorf hat alle Vampire vertrieben!") }
            bad.size >= good.size -> finish(t.active.filter { role(it) == Role.VAMPIRE }, "Die Vampire übernehmen Archidorf!")
            else -> return false
        }
        return true
    }

    private fun finish(winners: List<String>, ending: String) {
        winners.forEach { t.points[it] = 1 }
        win(winners, "$news $ending".trim())
    }

    private fun talk() {
        step = Step.TALK
        ready.clear()
        t.clock(t.option("talk") * 1000L)
    }

    private fun vote() {
        step = Step.VOTE
        picks.clear()
        ready.clear()
        t.clock(40_000)
    }

    private fun result() {
        val counts = picks.filterKeys { it in living }.values.filter { it in living }.groupingBy { it }.eachCount()
        val most = counts.values.maxOrNull() ?: 0
        val out = counts.filterValues { it == most }.keys.singleOrNull()
        step = Step.RESULT
        ready.clear()
        t.clock(15_000)
        if (out == null) {
            news = "Das Dorf kann sich nicht einigen. Niemand muss gehen."
            return
        }
        news = "${t.name(out)} muss gehen und war ${role(out).sign} ${role(out).title}."
        if (role(out) == Role.FOOL) {
            dead += out
            return finish(listOf(out), "Der Dorfnarr lacht zuletzt!")
        }
        die(out, Step.RESULT)
    }

    /** Whoever has something to do at night. The others press as well, so nobody gives anything away. */
    private fun awake(id: String) = role(id) == Role.VAMPIRE || role(id) == Role.SEER || role(id) == Role.DOCTOR

    private fun targets(id: String): List<String> = when (role(id)) {
        Role.VAMPIRE -> living.filter { role(it) != Role.VAMPIRE }
        Role.DOCTOR -> living.filter { it != guarded }
        else -> living.filter { it != id }
    }

    override fun act(id: String, what: String, value: String): Boolean {
        when {
            step == Step.HUNT -> {
                if (id != hunter || what != "pick" || value !in living) return false
                shoot(value)
            }
            id in dead -> return false
            step == Step.NIGHT && what == "pick" && id !in ready && value in targets(id) -> {
                if (!awake(id)) return false
                picks[id] = value
                if (role(id) == Role.SEER) seen.getOrPut(id) { mutableListOf() } += "${t.name(value)}: ${if (role(value) == Role.VAMPIRE) "Vampir! 🧛" else "kein Vampir"}"
                // Vampires may still change their mind until all of them agree.
                if (role(id) != Role.VAMPIRE) ready += id
                else if (vampires().all { picks[it] == value }) ready += vampires()
                if (living.all { it in ready }) morning()
            }
            step == Step.NIGHT && what == "ready" && !awake(id) -> {
                ready += id
                if (living.all { it in ready }) morning()
            }
            step == Step.VOTE && what == "pick" && (value == NOBODY || value in living && value != id) -> {
                picks[id] = value
                if (living.all { it in picks }) result()
            }
            what == "ready" && step in listOf(Step.ROLES, Step.MORNING, Step.TALK, Step.RESULT) -> {
                ready += id
                if (living.all { it in ready }) timeUp()
            }
            else -> return false
        }
        return true
    }

    private fun shoot(value: String?) {
        step = back
        ready.clear()
        t.clock(12_000)
        if (value == null) return
        news = "${t.name(hunter)} nimmt ${t.name(value)} mit: ${role(value).sign} ${role(value).title}."
        die(value, back)
    }

    override fun timeUp() {
        when (step) {
            Step.ROLES -> night()
            Step.NIGHT -> morning()
            Step.MORNING -> talk()
            Step.TALK -> vote()
            Step.VOTE -> result()
            Step.RESULT -> night()
            Step.HUNT -> shoot(null)
        }
    }

    override fun gone(id: String) {
        if (id !in roles || id in dead && !(step == Step.HUNT && hunter == id)) return
        news = "${t.name(id)} hat das Dorf verlassen."
        dead += id
        if (decided()) return
        when (step) {
            Step.HUNT -> if (hunter == id) shoot(null)
            Step.NIGHT -> if (living.all { it in ready }) morning()
            Step.VOTE -> if (living.all { it in picks }) result()
            else -> if (living.all { it in ready }) timeUp()
        }
    }

    private fun village() = Block.People(t.players.filter { it in roles }.map { id ->
        Person(t.name(id), if (id in dead || over != null) "${role(id).sign} ${role(id).title}" else if (step == Step.VOTE && id in picks) "hat gewählt" else "lebt", out = id in dead)
    })

    override fun stage(): List<Block> = when (step) {
        Step.ROLES -> listOf(Block.Big("🌕"), Block.Title("Willkommen in Archidorf"), Block.Line("Schaut heimlich am Handy nach, wer ihr seid.", Tone.PLAIN), Block.Line("Dabei sind: " + roles.values.groupingBy { it }.eachCount().toSortedMap().entries.joinToString(", ") { "${it.value}× ${it.key.sign} ${it.key.title}" }))
        Step.NIGHT -> listOf(Block.Big("🌙"), Block.Title("Nacht $night"), Block.Line("Alle tippen am Handy, damit niemand auffällt.", Tone.PLAIN), village())
        Step.MORNING -> listOf(Block.Big("🌅"), Block.Title(news), village())
        Step.HUNT -> listOf(Block.Big("🏹"), Block.Title(news), Block.Line("${t.name(hunter)} darf noch jemanden mitnehmen.", Tone.GOLD), village())
        Step.TALK -> listOf(Block.Big("🗣️"), Block.Title("Wer ist ein Vampir?"), Block.Line("Redet, verdächtigt, lügt. Danach wird abgestimmt.", Tone.PLAIN), village())
        Step.VOTE -> listOf(Block.Big("⚖️"), Block.Title("Wer muss gehen?"), Block.Line("Stimmt am Handy ab.", Tone.PLAIN), village())
        Step.RESULT -> listOf(Block.Big("⚖️"), Block.Title(news), Block.People(picks.map { (who, whom) -> Person(t.name(who), "→ ${if (whom == NOBODY) "niemand" else t.name(whom)}") }), village())
    }

    private fun secret(id: String): Block.Secret {
        val mates = roles.filter { it.value == Role.VAMPIRE && it.key != id }.keys.joinToString(", ") { t.name(it) }
        return Block.Secret("Deine Rolle", "${role(id).sign} ${role(id).title}\n${role(id).text}" +
            (if (role(id) == Role.VAMPIRE && mates.isNotEmpty()) "\nMit dir: $mates" else "") + seen[id].orEmpty().joinToString("") { "\n$it" })
    }

    private fun wait(id: String, label: String) = if (id in ready) Block.Line("Warte auf die anderen …", Tone.PLAIN) else Block.Choices("ready", listOf(Choice("1", label, on = true)))
    private fun people(ids: List<String>, chosen: String?) = Block.Choices("pick", ids.map { Choice(it, t.name(it), on = it == chosen) }, 2)

    override fun hand(id: String): List<Block> {
        if (id !in roles) return listOf(Block.Line("Du schaust zu."))
        if (step == Step.HUNT) return if (id == hunter) listOf(Block.Title("Wen nimmst du mit?"), people(living, null)) else listOf(Block.Title(news), Block.Line("${t.name(hunter)} zielt …"))
        if (id in dead) return listOf(Block.Big("👻"), Block.Title("Du bist ein Geist"), Block.Line("Geister schauen zu und verraten nichts."), village())
        return when (step) {
            Step.ROLES -> listOf(Block.Title("Wer bist du?"), secret(id), wait(id, "Gemerkt"))
            Step.NIGHT -> when {
                // Everybody sees a list of the same size and shape: nobody can tell from the side.
                id in ready -> listOf(Block.Big("🌙"), Block.Line("Warte, bis alle fertig sind.", Tone.PLAIN), secret(id))
                awake(id) -> listOf(Block.Title(when (role(id)) { Role.VAMPIRE -> "Wen beißt ihr?"; Role.SEER -> "Wen siehst du dir an?"; else -> "Wen schützt du?" }), people(targets(id), picks[id])) +
                    vampires().filter { role(id) == Role.VAMPIRE && it != id && it in picks }.map { Block.Line("${t.name(it)} will ${t.name(picks[it])}. Ihr müsst euch einig sein.", Tone.GOLD) } + secret(id)
                else -> listOf(Block.Title("Wen verdächtigst du?"), Block.Line("Nur zur Tarnung, es bleibt unter uns."), Block.Choices("ready", living.filter { it != id }.map { Choice(it, t.name(it)) }, 2), secret(id))
            }
            Step.MORNING, Step.RESULT -> listOf(Block.Title(news), secret(id), wait(id, "Weiter"))
            Step.TALK -> listOf(Block.Title("Wer ist ein Vampir?"), secret(id), wait(id, "Bereit zum Abstimmen"))
            else -> listOf(Block.Title("Wer muss gehen?"), people(living.filter { it != id }, picks[id]), Block.Choices("pick", listOf(Choice(NOBODY, "Niemand", on = picks[id] == NOBODY))))
        }
    }

    companion object {
        const val NOBODY = "-"
        val kind = PartyKind(
            "night", GameLogo.NIGHT, "🌕", 4, 16, false,
            "Geheime Rollen am Handy: Nachts beißen die Vampire, tagsüber sucht das Dorf nach ihnen. Ab 4 Leuten, ab 6 richtig spannend.",
            listOf(
                "Am Handy siehst du deine geheime Rolle. Zeig sie niemandem.",
                "Nachts wählen die Vampire ein Opfer. Die Hellseherin und der Knoblauchbauer helfen dem Dorf.",
                "Nachts tippen alle etwas an, damit niemand auffällt.",
                "Tagsüber redet ihr und stimmt ab, wer gehen muss.",
                "Das Dorf gewinnt, wenn alle Vampire weg sind. Die Vampire gewinnen, wenn sie gleich viele sind wie der Rest.",
                "Jägerin (ab 6 Leuten) und Dorfnarr (ab 7) sorgen für Überraschungen.",
            ),
            listOf(
                PartyOption("talk", "Zeit zum Reden", listOf(60 to "1 Minute", 120 to "2 Minuten", 240 to "4 Minuten"), 120),
                PartyOption("night", "Zeit in der Nacht", listOf(30 to "30 s", 45 to "45 s", 60 to "60 s"), 45),
                PartyOption("extra", "Jägerin und Dorfnarr", listOf(1 to "Ja", 0 to "Nein"), 1),
            ),
            ::PartyNight,
        )
    }
}
