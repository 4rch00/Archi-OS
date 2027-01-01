package com.nuvio.app.features.games

import kotlin.random.Random

/** There is always a finale; which one, nobody knows before. The castle has its own rules in [QuizGame]. */
internal enum class FinaleKind(val title: String, val icon: String) {
    CASTLE("Alucards Schloss", "🏰"), HIDE("Versteck dich!", "🕯️"), CROWN("Die Kronjagd", "👑"), BET("Alles oder nichts", "🎰"),
    TOWER("Der Turmlauf", "🗼"), CHASE("Die Aufholjagd", "🏃"), CHAIN("Die Glückssträhne", "🔥"), HEIST("Der große Raub", "🦹"), FLASH("Das Blitzfinale", "⚡"),
    /** These come in the middle of the game. */
    HIGHER("Größer oder kleiner?", "📏"), BOXES("Alucards Kisten", "🎁"), LAST("Letzter steht!", "🪦"),
    CUP("Das Turnier", "🏆"), MAP("Wo liegt das?", "📍");

    companion object {
        /** One question after the other, everybody at the same time; only what an answer brings is different. */
        val races = listOf(TOWER, CHASE, CHAIN, HEIST, FLASH)
        val finales = listOf(CASTLE, HIDE, CROWN, BET) + races
        /** Those that need no explaining twice; the castle and the hiding are too hard to follow without having seen them. */
        val drawn = listOf(BET, CROWN) + races
    }
}

/** What can be in a box. */
internal enum class BoxFind(val text: String, val points: Int) {
    JACKPOT("👑 Volltreffer", 1_500), GOLD("💰 Gold", 800), COINS("🪙 Kleingeld", 300), SOCK("🧦 Eine alte Socke", 0), BAD("💀 Pech gehabt", -600), SWAP("🌀 Verkehrte Welt", 0)
}

internal enum class ShowStage { INTRO, BET, PLAY, SHOW, DONE }

/**
 * A little tournament for everybody: two semi-finals, then the final. Whoever is not playing right now
 * guesses along for a few points and bets on the winner.
 */
internal data class Cup(
    /** Who plays in which semi-final; with up to three people there is only the final. */
    val groups: List<List<String>>,
    /** 0 and 1: the semi-finals, 2: the final. */
    val leg: Int = 0,
    /** Within the leg, from 1 on. */
    val question: Int = 0,
    val wins: Map<String, Int> = emptyMap(),
    /** How long the answers took; with equal wins the quicker one is ahead. */
    val time: Map<String, Long> = emptyMap(),
    val finalists: List<String> = emptyList(),
    /** Whom the others bet on, by the place in [finalists]. */
    val tips: Map<String, Int> = emptyMap(),
    val winner: String? = null,
) {
    val playing: List<String> get() = if (leg == 2) finalists else groups.getOrElse(leg) { emptyList() }
    val title: String get() = if (leg == 2) "Finale" else "Halbfinale ${leg + 1}"
    val questions: Int get() = if (leg == 2) ShowdownRules.CUP_FINAL else ShowdownRules.CUP_SEMI
    fun best(of: List<String>): List<String> = of.sortedWith(compareByDescending<String> { wins[it] ?: 0 }.thenBy { time[it] ?: 0L })
}

/** The finales in which everybody taps something several times. */
internal data class Showdown(
    val kind: FinaleKind,
    val stage: ShowStage = ShowStage.INTRO,
    /** From 1 on. */
    val step: Int = 0,
    val unit: Int,
    /** What there is to choose from. */
    val options: List<String> = emptyList(),
    val picks: Map<String, Int> = emptyMap(),
    /** BET: what everybody risks. */
    val bets: Map<String, Int> = emptyMap(),
    val category: String = "",
    val question: String = "",
    val answers: List<String> = emptyList(),
    val right: Int = -1,
    /** HIDE: the candles that still burn. */
    val lives: Map<String, Int> = emptyMap(),
    /** HIDE: where Alucard looked. */
    val found: Int = -1,
    /** What this step brought or cost. */
    val marks: Map<String, Int> = emptyMap(),
    /** BOXES: only there once they are open. */
    val inside: List<BoxFind> = emptyList(),
    val gain: Map<String, Int> = emptyMap(),
    val text: String = "",
    /** Whoever led into the finale has a little head start. */
    val edge: String = "",
    /** CROWN: who wears it. BOXES: who may choose. */
    val holder: String? = null,
    /** Since when there is something to tap, and how long everybody took. */
    val since: Long = 0,
    val took: Map<String, Long> = emptyMap(),
    val cup: Cup? = null,
    /** MAP: which one, what is looked for, and who was how many kilometres away. */
    val map: QuizMap? = null,
    val spot: MapSpot? = null,
    val away: Map<String, Int> = emptyMap(),
) {
    fun alive(id: String): Boolean = kind != FinaleKind.HIDE && kind != FinaleKind.HIGHER && kind != FinaleKind.LAST || (lives[id] ?: 0) > 0

    val rules: List<String> get() = (when (kind) {
        FinaleKind.HIDE -> listOf(
            "Jeder hat drei Kerzen. In jeder Runde versteckst du dich geheim in einem Raum.",
            "Alucard sieht in einem nach. Wer dort ist, verliert eine Kerze.",
            "Wer keine mehr hat, wird zum Geist und schickt Alucard ab jetzt durchs Haus.",
        )
        FinaleKind.CROWN -> listOf(
            "${ShowdownRules.CROWN_STEPS} Fragen. Alle antworten gleichzeitig, und jede Frage ist mehr wert als die davor.",
            "Wer als Erster richtig antwortet, holt sich die Krone. Mit ihr zählt jede richtige Antwort doppelt.",
            "Falsch kostet Punkte. Wer am Schluss die Krone trägt, bekommt noch einen dicken Bonus!",
        )
        FinaleKind.HIGHER -> listOf(
            "Links steht etwas mit seinem Wert, rechts etwas anderes ohne. Ist es mehr oder weniger? Tipp am Handy.",
            "Wer falsch liegt, ist raus. Die Werte liegen oft knapp beisammen!",
            "Mit jedem Schritt gibt es mehr Punkte, und für den Letzten noch ${ShowdownRules.LAST_ONE} dazu.",
        )
        FinaleKind.LAST -> listOf(
            "Frage um Frage. Wer falsch liegt oder zu langsam ist, fliegt raus!",
            "Der Letzte räumt ${ShowdownRules.SURVIVED} Punkte ab.",
            "Schon draußen? Rate weiter mit: Jede richtige Antwort bringt dir ${ShowdownRules.GHOST} Punkte.",
        )
        FinaleKind.CUP -> listOf(
            "Alle sind dabei! Zuerst zwei Halbfinale mit je ${ShowdownRules.CUP_SEMI} Fragen, ausgelost. Der Beste aus jedem kommt weiter.",
            "Dann das Finale mit ${ShowdownRules.CUP_FINAL} Fragen. Bei Gleichstand zählt, wer schneller war. Der Sieg bringt ${ShowdownRules.CUP_WON} Punkte!",
            "Gerade nicht dran? Rate mit: Jede richtige Antwort bringt ${ShowdownRules.GUEST} Punkte, und vor dem Finale tippst du auf den Sieger.",
        )
        FinaleKind.MAP -> listOf(
            "${ShowdownRules.MAP_STEPS} Orte. Auf deinem Handy ist eine Landkarte: Tipp dorthin, wo der Ort liegt, und bestätige.",
            "Mit zwei Fingern vergrößerst du die Karte, mit einem verschiebst du sie.",
            "Je näher, desto mehr Punkte. Wer am nächsten dran ist, bekommt ${ShowdownRules.NEAREST} extra!",
        )
        FinaleKind.BOXES -> listOf(
            "${ShowdownRules.BOX_STEPS} Fragen. Nur wer als Erster richtig antwortet, darf eine Kiste öffnen.",
            "Drin sind Gold, Kleingeld, eine alte Socke oder richtiges Pech.",
            "Und in einer steckt die verkehrte Welt: Du tauschst deine Punkte mit jemandem.",
        )
        FinaleKind.TOWER -> listOf(
            "Jede richtige Antwort bringt dich einen Stock höher, der Schnellste nimmt gleich zwei.",
            "Falsch? Dann rutschst du einen Stock hinunter.",
            "Wer zuerst im ${ShowdownRules.FLOORS}. Stock ist, gewinnt den Turm und einen dicken Bonus!",
        )
        FinaleKind.CHASE -> listOf(
            "${ShowdownRules.RACE_STEPS} Fragen. Je weiter hinten du liegst, desto mehr bringt dir eine richtige Antwort.",
            "Ganz vorne zählt sie einfach, ganz hinten vierfach.",
            "Falsch kostet nichts. Hier kann noch jeder gewinnen!",
        )
        FinaleKind.CHAIN -> listOf(
            "${ShowdownRules.RACE_STEPS} Fragen. Mit jeder richtigen Antwort hintereinander wird die nächste mehr wert.",
            "Fünf am Stück sind schon fünfmal so viel!",
            "Ein Fehler, und die Strähne ist gerissen. Dann geht es wieder von vorne los.",
        )
        FinaleKind.HEIST -> listOf(
            "${ShowdownRules.RACE_STEPS} Fragen. Wer als Erster richtig antwortet, raubt den Führenden aus!",
            "Führst du selbst, nimmst du es dem Zweiten ab.",
            "Alle anderen mit der richtigen Antwort bekommen ein kleines Trinkgeld.",
        )
        FinaleKind.FLASH -> listOf(
            "${ShowdownRules.RACE_STEPS} Fragen, und nur das Tempo zählt.",
            "Der Schnellste mit der richtigen Antwort bekommt das Fünffache, der Zweite das Dreifache, alle anderen einfach.",
            "Aber Vorsicht: Blind drauflos drücken kostet Punkte!",
        )
        else -> listOf(
            "${ShowdownRules.BET_STEPS} Fragen. Du siehst erst nur, worum es geht, und setzt einen Teil deiner Punkte.",
            "Richtig: Du bekommst deinen Einsatz dazu. Falsch: Er ist weg.",
            "Wer wenig hat, darf trotzdem ordentlich setzen.",
        )
    }) + listOf(edge).filter { it.isNotEmpty() }
}

/** The rules of those finales, without any clock of their own: every call returns what everyone sees next. */
internal class ShowdownRules(private val random: Random, private val draw: () -> QuizQuestion?) {
    private var scale = QuizScales.all[0]
    private var chain: List<Pair<String, Double>> = emptyList()
    private var spots: List<MapSpot> = emptyList()
    /** The maps take turns. */
    private var maps: List<QuizMap> = emptyList()

    /** Always one that is close to the last one, so it is worth thinking about. */
    private fun closely(items: List<Pair<String, Double>>): List<Pair<String, Double>> {
        val open = items.sortedBy { it.second }.toMutableList()
        var at = random.nextInt(open.size)
        val chosen = mutableListOf(open.removeAt(at))
        while (chosen.size <= HIGHER_STEPS && open.isNotEmpty()) {
            val near = open.indices.sortedBy { minOf(kotlin.math.abs(it - at), kotlin.math.abs(it + 1 - at)) }.filter { open[it].second != chosen.last().second }.take(3)
            at = near.ifEmpty { open.indices.toList() }.random(random)
            chosen += open.removeAt(at)
        }
        return chosen
    }

    private fun people(v: QuizView) = v.players.filter { !it.out }

    fun start(v: QuizView, kind: FinaleKind, now: Long): QuizView {
        val top = v.players.maxOf { it.score }
        val final = kind in FinaleKind.finales
        val leader = if (final) v.leading else null
        scale = QuizScales.all.random(random)
        chain = closely(scale.items)
        if (kind == FinaleKind.MAP) {
            if (maps.isEmpty()) maps = QuizMap.entries.shuffled(random)
            spots = maps.first().spots.filter { v.settings.level == 0 || it.level <= v.settings.level }.shuffled(random).let { all -> all.filter { it.name !in seen }.ifEmpty { seen.clear(); all } }.take(MAP_STEPS)
            seen += spots.map { it.name }
        }
        val ids = people(v).map { it.id }.shuffled(random)
        return v.copy(
            phase = if (final) QuizPhase.FINALE else QuizPhase.SIDE, finale = if (final) kind else null, endsAt = now + if (final) INTRO_MS else SIDE_INTRO_MS,
            showdown = Showdown(
                kind, unit = (top / 12 / 50 * 50).coerceAtLeast(100),
                lives = when (kind) { FinaleKind.HIDE -> people(v).associate { it.id to if (it.id == leader?.id) CANDLES + 1 else CANDLES }; FinaleKind.HIGHER, FinaleKind.LAST -> people(v).associate { it.id to 1 }; FinaleKind.TOWER, FinaleKind.CHAIN -> people(v).associate { it.id to if (it.id == leader?.id) 1 else 0 }; else -> emptyMap() },
                cup = if (kind != FinaleKind.CUP) null else if (ids.size < 4) Cup(listOf(ids), leg = 2, finalists = ids) else Cup(listOf(ids.take((ids.size + 1) / 2), ids.drop((ids.size + 1) / 2))),
                map = if (kind == FinaleKind.MAP) maps.first().also { maps = maps.drop(1) } else null,
                holder = leader?.id.takeIf { kind == FinaleKind.CROWN },
                edge = if (leader == null) "" else when (kind) {
                    FinaleKind.HIDE -> "Vorsprung für ${leader.name}: eine Kerze mehr. Sicher ist Platz 1 damit nicht!"
                    FinaleKind.CROWN -> "Vorsprung für ${leader.name}: Du trägst die Krone zuerst. Lass sie dir nicht wegnehmen!"
                    FinaleKind.TOWER -> "Vorsprung für ${leader.name}: Du startest schon im 1. Stock."
                    FinaleKind.CHAIN -> "Vorsprung für ${leader.name}: Deine Strähne beginnt schon mit eins."
                    FinaleKind.CHASE, FinaleKind.HEIST, FinaleKind.FLASH -> ""
                    else -> "Vorsprung für ${leader.name}: Wer viel hat, kann viel setzen. Und viel verlieren."
                },
            ),
        )
    }

    private val seen = HashSet<String>()

    /** A tap; null when it does not count. */
    fun pick(v: QuizView, id: String, step: Int, value: Int, now: Long): QuizView? {
        val s = v.showdown ?: return null
        if (s.step != step || id in s.picks || v.players.none { it.id == id && !it.out } || s.kind == FinaleKind.HIGHER && !s.alive(id)) return null
        val fine = when (s.stage) {
            ShowStage.BET -> value in s.options.indices && id !in s.cup?.finalists.orEmpty()
            ShowStage.PLAY -> if (s.kind == FinaleKind.MAP) value in 0..QuizMap.MOST else value in s.options.indices && (s.kind != FinaleKind.BOXES || id == s.holder)
            else -> false
        }
        return if (fine) v.copy(showdown = s.copy(picks = s.picks + (id to value), took = s.took + (id to (now - s.since).coerceAtLeast(1)))) else null
    }

    fun complete(v: QuizView): Boolean {
        val s = v.showdown ?: return false
        // The first right answer opens a box; the others need not go on thinking.
        if (s.kind == FinaleKind.BOXES) return if (s.stage == ShowStage.BET) s.right in s.picks.values || people(v).all { it.id in s.picks } else s.stage == ShowStage.PLAY && (s.holder in s.picks || people(v).none { it.id == s.holder })
        return (s.stage == ShowStage.BET || s.stage == ShowStage.PLAY) && people(v).all { it.id in s.picks || s.stage == ShowStage.BET && it.id in s.cup?.finalists.orEmpty() || s.kind == FinaleKind.HIGHER && !s.alive(it.id) }
    }

    /** What Alucard as a player does; [at]: when it is his turn. */
    fun bot(v: QuizView, id: String, now: Long): QuizView? {
        val s = v.showdown ?: return null
        val value = when {
            s.stage == ShowStage.BET && s.kind == FinaleKind.BOXES -> if (random.nextInt(100) < 45) s.right else random.nextInt(4)
            s.stage == ShowStage.BET -> random.nextInt(s.options.size)
            s.stage != ShowStage.PLAY -> return null
            s.kind == FinaleKind.HIGHER -> if (random.nextInt(100) < 72) s.right else 1 - s.right
            s.kind == FinaleKind.MAP -> s.map!!.place(s.spot!!).let { (x, y) -> QuizMap.pin((x + (random.nextDouble() - 0.5) * 0.2).coerceIn(0.0, 0.999), (y + (random.nextDouble() - 0.5) * 0.2).coerceIn(0.0, 0.999)) }
            s.kind == FinaleKind.CUP || s.kind == FinaleKind.BET || s.kind == FinaleKind.LAST || s.kind == FinaleKind.CROWN || s.kind in FinaleKind.races -> if (random.nextInt(100) < 60) s.right else random.nextInt(4)
            else -> random.nextInt(s.options.size)
        }
        return pick(v, id, s.step, value, now)
    }

    fun step(v: QuizView, now: Long): QuizView = moved(v, now).let { next ->
        val s = next.showdown
        if (s == null || s.stage != ShowStage.PLAY && s.stage != ShowStage.BET) next else next.copy(showdown = s.copy(since = now, took = emptyMap()))
    }

    private fun moved(v: QuizView, now: Long): QuizView {
        val s = v.showdown ?: return v
        return when (s.stage) {
            ShowStage.INTRO -> next(v, s, now)
            ShowStage.BET -> if (s.kind == FinaleKind.BOXES) {
                // The taps are kept in the order they came in.
                val first = s.picks.entries.firstOrNull { it.value == s.right }?.key
                if (first == null) v.copy(endsAt = now + SHOW_MS, showdown = s.copy(stage = ShowStage.SHOW, holder = null, text = "Keiner wusste es. Richtig ist: ${s.answers[s.right]}"))
                else v.copy(endsAt = now + BOX_MS, showdown = s.copy(stage = ShowStage.PLAY, holder = first, picks = emptyMap(), options = (1..6).map { "Kiste $it" }, text = "${v.players.first { it.id == first }.name} wusste es zuerst: ${s.answers[s.right]}"))
            } else if (s.cup != null) {
                next(v, s.copy(cup = s.cup.copy(tips = s.picks)), now)
            } else {
                val bets = people(v).associate { p ->
                    // Nobody is out of the running only because there is little left to bet.
                    p.id to maxOf(p.score, s.unit * 5) * SHARES[s.picks[p.id] ?: 0] / 100 / 10 * 10
                }
                v.copy(endsAt = now + ANSWER_MS, showdown = s.copy(stage = ShowStage.PLAY, bets = bets, options = s.answers, picks = emptyMap()))
            }
            ShowStage.PLAY -> judge(v, s, now)
            ShowStage.SHOW -> if (s.kind !in FinaleKind.finales && over(v, s)) v.copy(showdown = null) else if (over(v, s)) done(v, s, now) else next(v, s, now)
            ShowStage.DONE -> v.copy(phase = QuizPhase.END, complete = true, showdown = null)
        }
    }

    private fun over(v: QuizView, s: Showdown): Boolean = when (s.kind) {
        FinaleKind.HIDE -> people(v).count { s.alive(it.id) } <= 1 || s.step >= HIDE_STEPS
        FinaleKind.CROWN -> s.step >= CROWN_STEPS
        FinaleKind.TOWER -> s.lives.values.any { it >= FLOORS } || s.step >= TOWER_STEPS
        FinaleKind.CHASE, FinaleKind.CHAIN, FinaleKind.HEIST, FinaleKind.FLASH -> s.step >= RACE_STEPS
        // Alone it goes on until the first mistake.
        FinaleKind.HIGHER -> people(v).count { s.alive(it.id) } <= (if (v.players.size > 1) 1 else 0) || s.step >= HIGHER_STEPS || s.step + 1 >= chain.size
        FinaleKind.BOXES -> s.step >= BOX_STEPS
        FinaleKind.CUP -> s.cup?.winner != null || people(v).size < 2
        FinaleKind.MAP -> s.step >= spots.size
        FinaleKind.LAST -> people(v).count { s.alive(it.id) } <= (if (v.players.size > 1) 1 else 0) || s.step >= LAST_STEPS
        else -> s.step >= BET_STEPS
    }

    private fun next(v: QuizView, before: Showdown, now: Long): QuizView {
        val s = before.copy(step = before.step + 1, picks = emptyMap(), bets = emptyMap(), marks = emptyMap(), inside = emptyList(), found = -1, text = "")
        val clean = v.players.map { it.copy(lastPoints = 0) }
        return when (s.kind) {
            FinaleKind.HIDE -> {
                val rooms = ROOMS.take(if (people(v).count { s.alive(it.id) } <= 2) 3 else 4)
                v.copy(players = clean, endsAt = now + HIDE_MS, showdown = s.copy(stage = ShowStage.PLAY, options = rooms))
            }
            FinaleKind.HIGHER -> {
                val (known, next) = chain[s.step - 1] to chain[s.step]
                v.copy(
                    players = clean, endsAt = now + HIGHER_MS,
                    showdown = s.copy(
                        stage = ShowStage.PLAY, category = scale.text, options = listOf("⬆️ " + scale.more, "⬇️ " + scale.less), right = if (next.second > known.second) 0 else 1,
                        answers = listOf(known.first, scale.written(known.second), next.first), question = "${next.first}: ${scale.more} oder ${scale.less} als ${known.first} (${scale.written(known.second)})?",
                    ),
                )
            }
            FinaleKind.BOXES -> {
                val q = draw() ?: return v.copy(showdown = null)
                val answers = (q.wrong + q.right).shuffled(random)
                v.copy(players = clean, endsAt = now + ANSWER_MS, showdown = s.copy(stage = ShowStage.BET, holder = null, category = q.category, question = q.text, answers = answers, options = answers, right = answers.indexOf(q.right)))
            }
            FinaleKind.MAP -> {
                val spot = spots.getOrNull(s.step - 1) ?: return v.copy(showdown = null)
                v.copy(players = clean, endsAt = now + MAP_MS, showdown = s.copy(stage = ShowStage.PLAY, category = s.map?.title.orEmpty(), question = "Wo liegt ${spot.name}?", options = emptyList(), spot = spot, away = emptyMap()))
            }
            FinaleKind.CUP -> {
                val here = people(v).map { it.id }
                var cup = s.cup ?: return v.copy(showdown = null)
                // From one semi-final to the other, and into the final.
                if (cup.leg < 2 && (cup.question >= CUP_SEMI || cup.playing.none { it in here })) {
                    cup = if (cup.leg == 0) cup.copy(leg = 1, question = 0) else {
                        val through = cup.groups.mapNotNull { g -> cup.best(g.filter { it in here }).firstOrNull() }
                        val two = (through + cup.best(here)).distinct().take(2)
                        cup.copy(leg = 2, question = 0, finalists = two, wins = emptyMap(), time = emptyMap())
                    }
                    if (cup.leg == 2 && here.size > cup.finalists.size) return v.copy(
                        players = clean, endsAt = now + CUP_BET_MS,
                        showdown = s.copy(stage = ShowStage.BET, cup = cup, question = "", category = "", options = cup.finalists.map { id -> v.players.first { it.id == id }.let { it.avatar + " " + it.name } }),
                    )
                }
                val q = draw() ?: return v.copy(showdown = null)
                val answers = (q.wrong + q.right).shuffled(random)
                v.copy(players = clean, endsAt = now + LAST_MS, showdown = s.copy(stage = ShowStage.PLAY, cup = cup.copy(question = cup.question + 1), category = q.category, question = q.text, answers = answers, options = answers, right = answers.indexOf(q.right)))
            }
            FinaleKind.LAST, FinaleKind.CROWN, in FinaleKind.races -> {
                val q = draw() ?: return if (s.kind in FinaleKind.finales) done(v, before, now) else v.copy(showdown = null)
                val answers = (q.wrong + q.right).shuffled(random)
                v.copy(players = clean, endsAt = now + LAST_MS, showdown = s.copy(stage = ShowStage.PLAY, category = q.category, question = q.text, answers = answers, options = answers, right = answers.indexOf(q.right)))
            }
            else -> {
                val q = draw() ?: return done(v, before, now)
                val answers = (q.wrong + q.right).shuffled(random)
                v.copy(
                    players = clean, endsAt = now + BET_MS,
                    showdown = s.copy(stage = ShowStage.BET, category = q.category, question = q.text, answers = answers, right = answers.indexOf(q.right), options = SHARES.map { if (it == 100) "Alles!" else "$it %" }),
                )
            }
        }
    }

    private fun judge(v: QuizView, s: Showdown, now: Long): QuizView {
        val here = people(v)
        val name = v.players.associate { it.id to it.name }
        var after = s.copy(stage = ShowStage.SHOW)
        var marks: Map<String, Int>
        when (s.kind) {
            FinaleKind.HIDE -> {
                val alive = here.filter { s.alive(it.id) }
                // Whoever says nothing hides somewhere.
                val where = alive.associate { it.id to (s.picks[it.id] ?: random.nextInt(s.options.size)) }
                val ghosts = here.filter { !s.alive(it.id) }.mapNotNull { s.picks[it.id] }
                // The ghosts lead him; without them he follows his nose, most of the time.
                val found = if (ghosts.isNotEmpty()) ghosts.random(random) else if (where.isNotEmpty() && random.nextInt(100) < 60) where.values.random(random) else random.nextInt(s.options.size)
                val caught = where.filterValues { it == found }.keys
                val lives = s.lives.mapValues { (id, n) -> if (id in caught) n - 1 else n }
                val left = alive.filter { lives.getValue(it.id) > 0 }
                marks = alive.associate { it.id to if (it.id in caught) 0 else s.unit + if (left.size == 1 && left[0].id == it.id) s.unit * 6 else 0 }
                after = after.copy(
                    picks = s.picks + where, found = found, lives = lives,
                    text = when {
                        caught.isEmpty() -> "${s.options[found]}: niemand da. Glück gehabt!"
                        left.size == 1 && alive.size > 1 -> "${name[left[0].id]} ist als Letzter übrig und holt den Schatz!"
                        else -> "${s.options[found]}: ${caught.joinToString(" und ") { name[it].orEmpty() }} erwischt!"
                    },
                )
            }
            FinaleKind.CROWN -> {
                val first = s.picks.entries.firstOrNull { it.value == s.right }?.key
                val crown = first ?: s.holder
                val worth = s.unit * (1 + s.step / 3)
                val last = s.step >= CROWN_STEPS
                marks = here.associate { p ->
                    val pick = s.picks[p.id]
                    p.id to when {
                        pick == s.right -> worth * if (p.id == s.holder) 2 else 1
                        pick == null -> 0
                        else -> -worth
                    } + if (last && p.id == crown) s.unit * 6 else 0
                }
                after = after.copy(
                    holder = crown,
                    text = "Richtig ist: ${s.answers.getOrElse(s.right) { "" }}. " + when {
                        last && crown != null -> "${name[crown]} behält die Krone und kassiert den Bonus!"
                        first == null -> "Keiner wusste es."
                        first == s.holder -> "${name[first]} verteidigt die Krone!"
                        else -> "${name[first]} schnappt sich die Krone!"
                    },
                )
            }
            in FinaleKind.races -> {
                val quick = s.picks.entries.filter { it.value == s.right }.map { it.key }
                val best = here.sortedByDescending { it.score }
                val right = "Richtig ist: ${s.answers.getOrElse(s.right) { "" }}. "
                when (s.kind) {
                    FinaleKind.TOWER -> {
                        val lives = here.associate { p ->
                            val now = s.lives[p.id] ?: 0
                            p.id to (now + when { p.id == quick.firstOrNull() && quick.size > 1 -> 2; p.id in quick -> 1; p.id in s.picks -> -1; else -> 0 }).coerceIn(0, FLOORS)
                        }
                        // Two may arrive with the same question: the quicker one was there first.
                        val top = quick.firstOrNull { lives[it] == FLOORS } ?: if (s.step >= TOWER_STEPS) lives.maxByOrNull { it.value }?.key else null
                        marks = here.associate { p -> p.id to (if (p.id in quick) s.unit else 0) + if (p.id == top) s.unit * 10 else 0 }
                        after = after.copy(lives = lives, text = right + if (top != null) "${name[top]} gewinnt den Turm!" else if (quick.isEmpty()) "Keiner kommt höher." else "${name[quick[0]]} war am schnellsten!")
                    }
                    FinaleKind.CHASE -> {
                        val size = (best.size - 1).coerceAtLeast(1)
                        marks = best.withIndex().associate { (place, p) -> p.id to if (p.id in quick) s.unit * (1 + place * 3 / size) else 0 }
                        after = after.copy(text = right + if (quick.isEmpty()) "Keiner wusste es." else marks.maxBy { it.value }.let { "${name[it.key]} holt am meisten auf!" })
                    }
                    FinaleKind.CHAIN -> {
                        val lives = here.associate { p -> p.id to if (p.id in quick) (s.lives[p.id] ?: 0) + 1 else 0 }
                        marks = lives.mapValues { it.value.coerceAtMost(6) * s.unit }
                        val long = lives.maxByOrNull { it.value }?.takeIf { it.value > 1 }
                        after = after.copy(lives = lives, text = right + if (long != null) "${name[long.key]} hat schon ${long.value} am Stück!" else if (quick.isEmpty()) "Alle Strähnen gerissen!" else "Eine neue Strähne beginnt.")
                    }
                    FinaleKind.HEIST -> {
                        val thief = quick.firstOrNull()
                        val victim = best.firstOrNull { it.id != thief && (!v.settings.teams || it.team != here.firstOrNull { t -> t.id == thief }?.team) }?.takeIf { thief != null }
                        val loot = victim?.let { minOf(it.score, maxOf(s.unit * 2, it.score / 8 / 10 * 10)) } ?: 0
                        marks = here.associate { p -> p.id to when { p.id == thief -> s.unit + loot; p.id == victim?.id -> -loot + if (p.id in quick) s.unit else 0; p.id in quick -> s.unit; else -> 0 } }
                        after = after.copy(text = right + if (victim == null) (if (thief == null) "Keiner wusste es, die Beute bleibt liegen." else "${name[thief]} greift ins Leere.") else "${name[thief]} raubt ${victim.name} $loot Punkte!")
                    }
                    else -> {
                        marks = here.associate { p ->
                            p.id to s.unit * when { p.id !in s.picks -> 0; p.id !in quick -> -1; else -> when (quick.indexOf(p.id)) { 0 -> 5; 1 -> 3; else -> 1 } }
                        }
                        after = after.copy(text = right + if (quick.isEmpty()) "Keiner wusste es." else "Blitzschnell: ${name[quick[0]]}!")
                    }
                }
            }
            FinaleKind.HIGHER -> {
                val alive = here.filter { s.alive(it.id) }
                val lives = s.lives.mapValues { (id, n) -> if (s.picks[id] == s.right) n else 0 }
                val left = alive.filter { lives.getValue(it.id) > 0 }
                val out = alive - left.toSet()
                val last = left.size == 1 && alive.size > 1
                marks = alive.associate { it.id to if (it in left) HIGHER_STEP * s.step + if (last) LAST_ONE else 0 else 0 }
                after = after.copy(
                    lives = lives,
                    text = "${s.answers[2]}: ${scale.written(chain[s.step].second)}. " + when {
                        last -> "${left[0].name} bleibt als Letzter übrig!"
                        left.isEmpty() -> "Alle raus!"
                        out.isEmpty() -> "Alle noch dabei!"
                        else -> "Raus: ${out.joinToString(", ") { it.name }}"
                    },
                )
            }
            FinaleKind.BOXES -> return open(v, s, now)
            FinaleKind.MAP -> {
                val map = s.map ?: return v.copy(showdown = null)
                val spot = s.spot ?: return v.copy(showdown = null)
                val away = s.picks.mapValues { map.kilometres(it.value, spot) }
                val near = away.minByOrNull { it.value }
                marks = here.associate { p ->
                    val km = away[p.id]
                    p.id to if (km == null) 0 else (1_000 * (1 - km.toDouble() / map.far)).toInt().coerceAtLeast(0) / 10 * 10 + if (km == near?.value && here.size > 1) NEAREST else 0
                }
                after = after.copy(away = away, text = if (near == null) "${spot.name} liegt hier." else "${name[near.key]} ist am nächsten dran: ${if (near.value < 15) "Volltreffer!" else "nur ${near.value} km daneben"}")
            }
            FinaleKind.CUP -> {
                val cup = s.cup ?: return v.copy(showdown = null)
                val knew = cup.playing.filter { s.picks[it] == s.right }
                var now = cup.copy(
                    wins = cup.wins + knew.associateWith { (cup.wins[it] ?: 0) + 1 },
                    time = cup.time + cup.playing.associateWith { (cup.time[it] ?: 0L) + if (it in knew) s.took[it] ?: LAST_MS else LAST_MS },
                )
                val order = now.best(now.playing.filter { id -> here.any { it.id == id } })
                val top = order.firstOrNull()
                val clear = top != null && order.drop(1).none { (now.wins[it] ?: 0) == (now.wins[top] ?: 0) }
                // A draw goes on for two more at the most, then the clock decides.
                if (now.leg == 2 && (order.size < 2 || now.question >= CUP_FINAL && (clear || now.question >= CUP_FINAL + 2))) now = now.copy(winner = top)
                marks = here.associate { p ->
                    val own = p.id in now.playing
                    p.id to (if (s.picks[p.id] != s.right) 0 else if (!own) GUEST else if (now.leg == 2) CUP_RIGHT_FINAL else CUP_RIGHT) +
                        (if (now.winner == null) 0 else if (p.id == now.winner) CUP_WON else if (p.id in now.finalists) CUP_SECOND else if (now.finalists.getOrNull(now.tips[p.id] ?: -1) == now.winner) CUP_TIP else 0)
                }
                after = after.copy(
                    cup = now,
                    text = "Richtig ist: ${s.answers.getOrElse(s.right) { "" }}. " + when {
                        now.winner != null -> "${name[now.winner]} gewinnt das Turnier!"
                        now.leg < 2 && now.question >= CUP_SEMI -> "${name[top]} steht im Finale!"
                        now.leg == 2 && now.question >= CUP_FINAL -> "Gleichstand! Es geht in die Verlängerung."
                        knew.isEmpty() -> "Keiner der Spieler wusste es."
                        else -> "Punkt für ${knew.joinToString(" und ") { name[it].orEmpty() }}!"
                    },
                )
            }
            FinaleKind.LAST -> {
                val alive = here.filter { s.alive(it.id) }
                val knew = alive.filter { s.picks[it.id] == s.right }
                // When nobody knows it, nobody goes; alone it is over with the first mistake.
                val left = knew.ifEmpty { if (v.players.size > 1) alive else emptyList() }
                val out = alive - left.toSet()
                val last = left.size == 1 && alive.size > 1
                marks = here.associate { p -> p.id to if (p !in alive) (if (s.picks[p.id] == s.right) GHOST else 0) else if (p !in knew) 0 else LAST_STEP * s.step + if (last) SURVIVED else 0 }
                after = after.copy(
                    lives = s.lives.mapValues { (id, _) -> if (left.any { it.id == id }) 1 else 0 },
                    text = "Richtig ist: ${s.answers.getOrElse(s.right) { "" }}. " + when {
                        last -> "${left[0].name} steht als Letzter!"
                        knew.isEmpty() && left.isNotEmpty() -> "Keiner wusste es, also bleiben alle drin."
                        out.isEmpty() -> "Alle noch dabei!"
                        else -> "Raus: ${out.joinToString(", ") { it.name }}"
                    },
                )
            }
            else -> {
                marks = here.associate { p -> p.id to (s.bets[p.id] ?: 0) * if (s.picks[p.id] == s.right) 1 else -1 }
                after = after.copy(text = "Richtig ist: ${s.answers.getOrElse(s.right) { "" }}")
            }
        }
        val players = v.players.map { p ->
            val score = (p.score + (marks[p.id] ?: 0)).coerceAtLeast(0)
            p.copy(score = score, lastPoints = score - p.score)
        }
        return v.copy(players = players, endsAt = now + SHOW_MS, showdown = after.copy(marks = players.associate { it.id to it.lastPoints }))
    }

    /** What is inside is only decided now, so nobody can have known. */
    private fun open(v: QuizView, s: Showdown, now: Long): QuizView {
        val inside = BoxFind.entries.shuffled(random)
        // Whoever says nothing gets one anyway: it is luck all the same.
        val chooser = people(v).firstOrNull { it.id == s.holder }
        val picks = if (chooser == null) emptyMap() else mapOf(chooser.id to (s.picks[chooser.id] ?: random.nextInt(inside.size)))
        var players = v.players.map { p -> picks[p.id]?.let { p.copy(score = (p.score + inside[it].points).coerceAtLeast(0)) } ?: p }
        var text = chooser?.let { "${it.name}: ${inside[picks.getValue(it.id)].text}" } ?: "Alle Kisten sind offen!"
        val swapper = players.filter { p -> picks[p.id]?.let { inside[it] } == BoxFind.SWAP }.randomOrNull(random)
        val other = players.filter { !it.out && it.id != swapper?.id }.randomOrNull(random)
        if (swapper != null && other != null) {
            players = players.map { if (it.id == swapper.id) it.copy(score = other.score) else if (it.id == other.id) it.copy(score = swapper.score) else it }
            text = "Verkehrte Welt: ${swapper.name} und ${other.name} tauschen ihre Punkte!"
        }
        val before = v.players.associate { it.id to it.score }
        players = players.map { it.copy(lastPoints = it.score - before.getValue(it.id)) }
        return v.copy(players = players, endsAt = now + BOX_SHOW_MS, showdown = s.copy(stage = ShowStage.SHOW, picks = picks, inside = inside, text = text, marks = players.associate { it.id to it.lastPoints }))
    }

    private fun done(v: QuizView, s: Showdown, now: Long): QuizView {
        val gain = v.players.associate { it.id to it.score - (it.before ?: it.score) }
        return v.copy(endsAt = now + DONE_MS, players = v.players.map { it.copy(lastPoints = gain.getValue(it.id)) }, showdown = s.copy(stage = ShowStage.DONE, gain = gain, marks = emptyMap(), text = ""))
    }

    companion object {
        const val CUP_SEMI = 2
        const val CUP_FINAL = 3
        const val CUP_RIGHT = 200
        const val CUP_RIGHT_FINAL = 300
        const val CUP_WON = 1_500
        const val CUP_SECOND = 600
        const val CUP_TIP = 400
        const val CUP_BET_MS = 12_000L
        /** For a right answer while the others play. */
        const val GUEST = 100
        const val MAP_STEPS = 5
        const val MAP_MS = 35_000L
        const val NEAREST = 300
        const val CANDLES = 3
        const val HIDE_STEPS = 12
        const val CROWN_STEPS = 10
        const val RACE_STEPS = 8
        const val FLOORS = 7
        const val TOWER_STEPS = 12
        /** How many questions there are; 0: it ends when somebody is there. */
        fun steps(kind: FinaleKind): Int = when (kind) { FinaleKind.CROWN -> CROWN_STEPS; FinaleKind.BOXES -> BOX_STEPS; FinaleKind.MAP -> MAP_STEPS; FinaleKind.TOWER -> TOWER_STEPS; in FinaleKind.races -> RACE_STEPS; else -> BET_STEPS }
        const val BOX_STEPS = 5
        const val BOX_MS = 12_000L
        const val BET_STEPS = 5
        /** Parts of the own points, in percent. */
        val SHARES = listOf(10, 25, 50, 100)
        val ROOMS = listOf("Keller", "Dachboden", "Küche", "Bibliothek")
        const val HIGHER_STEPS = 10
        const val LAST_STEPS = 10
        const val LAST_STEP = 100
        const val SURVIVED = 1_000
        /** For those who are out and still guess along. */
        const val GHOST = 100
        const val LAST_MS = 14_000L
        /** This much more with every step. */
        const val HIGHER_STEP = 150
        const val LAST_ONE = 500
        const val HIGHER_MS = 14_000L
        const val SIDE_INTRO_MS = 8_000L
        const val BOX_SHOW_MS = 7_000L
        const val INTRO_MS = 12_000L
        const val HIDE_MS = 14_000L
        const val BET_MS = 14_000L
        const val ANSWER_MS = 20_000L
        const val SHOW_MS = 6_500L
        const val DONE_MS = 9_000L
    }
}
