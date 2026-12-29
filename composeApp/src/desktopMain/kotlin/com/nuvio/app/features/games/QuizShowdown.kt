package com.nuvio.app.features.games

import kotlin.random.Random

/** There is always a finale; which one, nobody knows before. The castle has its own rules in [QuizGame]. */
internal enum class FinaleKind(val title: String, val icon: String) {
    CASTLE("Alucards Schloss", "🏰"), HIDE("Versteck dich!", "🕯️"), BATS("Fledermausjagd", "🦇"), BET("Alles oder nichts", "🎰"),
    /** These come in the middle of the game. */
    HIGHER("Größer oder kleiner?", "📏"), BOXES("Alucards Kisten", "🎁"), LAST("Letzter steht!", "🪦");

    companion object {
        val finales = listOf(CASTLE, HIDE, BATS, BET)
    }
}

/** What can be in a box. */
internal enum class BoxFind(val text: String, val points: Int) {
    JACKPOT("👑 Volltreffer", 1_500), GOLD("💰 Gold", 800), COINS("🪙 Kleingeld", 300), SOCK("🧦 Eine alte Socke", 0), BAD("💀 Pech gehabt", -600), SWAP("🌀 Verkehrte Welt", 0)
}

internal enum class ShowStage { INTRO, BET, PLAY, SHOW, DONE }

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
    /** BATS: what flies past, and when. */
    val sign: String = "",
    val prey: Boolean = false,
    val goAt: Long = 0,
    /** What this step brought or cost. */
    val marks: Map<String, Int> = emptyMap(),
    /** BOXES: only there once they are open. */
    val inside: List<BoxFind> = emptyList(),
    val gain: Map<String, Int> = emptyMap(),
    val text: String = "",
    /** Whoever led into the finale has a little head start. */
    val edge: String = "",
    /** BATS: the one whose first mistake is forgiven. */
    val shield: String? = null,
) {
    fun alive(id: String): Boolean = kind != FinaleKind.HIDE && kind != FinaleKind.HIGHER && kind != FinaleKind.LAST || (lives[id] ?: 0) > 0

    val rules: List<String> get() = (when (kind) {
        FinaleKind.HIDE -> listOf(
            "Jeder hat drei Kerzen. In jeder Runde versteckst du dich geheim in einem Raum.",
            "Alucard sieht in einem nach. Wer dort ist, verliert eine Kerze.",
            "Wer keine mehr hat, wird zum Geist und schickt Alucard ab jetzt durchs Haus.",
        )
        FinaleKind.BATS -> listOf(
            "Fliegt eine Fledermaus vorbei, tipp so schnell du kannst!",
            "Alles andere lässt du in Ruhe, das kostet Punkte.",
            "Zu früh getippt kostet auch. Die drei Schnellsten bekommen am meisten.",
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
        FinaleKind.BOXES -> listOf(
            "Reines Glück: Such dir eine Kiste aus. Drin sind Gold, eine alte Socke oder richtiges Pech.",
            "Und in einer steckt die verkehrte Welt: Du tauschst deine Punkte mit jemandem.",
        )
        else -> listOf(
            "Drei Fragen. Du siehst erst nur, worum es geht, und setzt einen Teil deiner Punkte.",
            "Richtig: Du bekommst deinen Einsatz dazu. Falsch: Er ist weg.",
            "Wer wenig hat, darf trotzdem ordentlich setzen.",
        )
    }) + listOf(edge).filter { it.isNotEmpty() }
}

/** The rules of those finales, without any clock of their own: every call returns what everyone sees next. */
internal class ShowdownRules(private val random: Random, private val draw: () -> QuizQuestion?) {
    private var scale = QuizScales.all[0]
    private var chain: List<Pair<String, Double>> = emptyList()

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
        return v.copy(
            phase = if (final) QuizPhase.FINALE else QuizPhase.SIDE, finale = if (final) kind else null, endsAt = now + if (final) INTRO_MS else SIDE_INTRO_MS,
            showdown = Showdown(
                kind, unit = (top / 12 / 50 * 50).coerceAtLeast(100),
                lives = when (kind) { FinaleKind.HIDE -> people(v).associate { it.id to if (it.id == leader?.id) CANDLES + 1 else CANDLES }; FinaleKind.HIGHER, FinaleKind.LAST -> people(v).associate { it.id to 1 }; else -> emptyMap() },
                shield = leader?.id.takeIf { kind == FinaleKind.BATS },
                edge = if (leader == null) "" else when (kind) {
                    FinaleKind.HIDE -> "Vorsprung für ${leader.name}: eine Kerze mehr. Sicher ist Platz 1 damit nicht!"
                    FinaleKind.BATS -> "Vorsprung für ${leader.name}: Der erste Fehler wird verziehen."
                    else -> "Vorsprung für ${leader.name}: Wer viel hat, kann viel setzen. Und viel verlieren."
                },
            ),
        )
    }

    /** A tap; null when it does not count. */
    fun pick(v: QuizView, id: String, step: Int, value: Int, now: Long): QuizView? {
        val s = v.showdown ?: return null
        if (s.step != step || id in s.picks || v.players.none { it.id == id && !it.out } || s.kind == FinaleKind.HIGHER && !s.alive(id)) return null
        val fine = when (s.stage) {
            ShowStage.BET -> value in SHARES.indices
            ShowStage.PLAY -> if (s.kind == FinaleKind.BATS) value in -1..WINDOW_MS.toInt() && (value == -1 || now >= s.goAt - SLACK_MS) else value in s.options.indices
            else -> false
        }
        return if (fine) v.copy(showdown = s.copy(picks = s.picks + (id to value))) else null
    }

    fun complete(v: QuizView): Boolean {
        val s = v.showdown ?: return false
        return (s.stage == ShowStage.BET || s.stage == ShowStage.PLAY) && people(v).all { it.id in s.picks || s.kind == FinaleKind.HIGHER && !s.alive(it.id) }
    }

    /** What Alucard as a player does; [at]: when it is his turn. */
    fun bot(v: QuizView, id: String, now: Long): QuizView? {
        val s = v.showdown ?: return null
        val value = when {
            s.stage == ShowStage.BET -> random.nextInt(SHARES.size)
            s.stage != ShowStage.PLAY -> return null
            s.kind == FinaleKind.BATS -> {
                if (now < s.goAt + 350 || !s.prey && random.nextInt(100) > 1) return null
                (now - s.goAt).toInt() + random.nextInt(250)
            }
            s.kind == FinaleKind.HIGHER -> if (random.nextInt(100) < 72) s.right else 1 - s.right
            s.kind == FinaleKind.BET || s.kind == FinaleKind.LAST -> if (random.nextInt(100) < 60) s.right else random.nextInt(4)
            else -> random.nextInt(s.options.size)
        }
        return pick(v, id, s.step, value, now)
    }

    fun step(v: QuizView, now: Long): QuizView {
        val s = v.showdown ?: return v
        return when (s.stage) {
            ShowStage.INTRO -> next(v, s, now)
            ShowStage.BET -> {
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
        FinaleKind.BATS -> s.step >= BAT_STEPS
        // Alone it goes on until the first mistake.
        FinaleKind.HIGHER -> people(v).count { s.alive(it.id) } <= (if (v.players.size > 1) 1 else 0) || s.step >= HIGHER_STEPS
        FinaleKind.BOXES -> true
        FinaleKind.LAST -> people(v).count { s.alive(it.id) } <= (if (v.players.size > 1) 1 else 0) || s.step >= LAST_STEPS
        else -> s.step >= BET_STEPS
    }

    private fun next(v: QuizView, before: Showdown, now: Long): QuizView {
        val s = before.copy(step = before.step + 1, picks = emptyMap(), bets = emptyMap(), marks = emptyMap(), found = -1, text = "")
        val clean = v.players.map { it.copy(lastPoints = 0) }
        return when (s.kind) {
            FinaleKind.HIDE -> {
                val rooms = ROOMS.take(if (people(v).count { s.alive(it.id) } <= 2) 3 else 4)
                v.copy(players = clean, endsAt = now + HIDE_MS, showdown = s.copy(stage = ShowStage.PLAY, options = rooms))
            }
            FinaleKind.BATS -> {
                val prey = s.step == 1 || random.nextInt(100) < 65
                val goAt = now + 1_800 + random.nextLong(3_600)
                v.copy(players = clean, endsAt = goAt + WINDOW_MS, showdown = s.copy(stage = ShowStage.PLAY, options = emptyList(), goAt = goAt, prey = prey, sign = if (prey) "🦇" else DECOYS.random(random)))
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
            FinaleKind.BOXES -> v.copy(players = clean, endsAt = now + HIDE_MS, showdown = s.copy(stage = ShowStage.PLAY, options = (1..6).map { "Kiste $it" }))
            FinaleKind.LAST -> {
                val q = draw() ?: return v.copy(showdown = null)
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
            FinaleKind.BATS -> {
                val tapped = s.picks.filterValues { it >= 0 }
                val order = tapped.entries.sortedBy { it.value }.map { it.key }
                marks = here.associate { p ->
                    val tap = s.picks[p.id]
                    p.id to when {
                        tap == -1 || tap != null && !s.prey -> -2 * s.unit
                        tap == null -> if (s.prey) 0 else s.unit
                        else -> s.unit * (3 - order.indexOf(p.id)).coerceAtLeast(1)
                    }
                }
                val forgiven = s.shield?.takeIf { (marks[it] ?: 0) < 0 }
                if (forgiven != null) {
                    marks = marks + (forgiven to 0)
                    after = after.copy(shield = null)
                }
                after = after.copy(text = if (forgiven != null) "${name[forgiven]} hat danebengegriffen, das war der Freischuss." else if (!s.prey) "Das war keine Fledermaus!" else order.firstOrNull()?.let { "${name[it]} war am schnellsten: ${tapped.getValue(it)} ms" } ?: "Entwischt!")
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
        return v.copy(players = players, endsAt = now + if (s.kind == FinaleKind.BATS) BAT_SHOW_MS else SHOW_MS, showdown = after.copy(marks = players.associate { it.id to it.lastPoints }))
    }

    /** What is inside is only decided now, so nobody can have known. */
    private fun open(v: QuizView, s: Showdown, now: Long): QuizView {
        val inside = BoxFind.entries.shuffled(random)
        // Whoever says nothing gets one anyway: it is luck all the same.
        val picks = people(v).associate { it.id to (s.picks[it.id] ?: random.nextInt(inside.size)) }
        var players = v.players.map { p -> picks[p.id]?.let { p.copy(score = (p.score + inside[it].points).coerceAtLeast(0)) } ?: p }
        var text = "Alle Kisten sind offen!"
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
        const val CANDLES = 3
        const val HIDE_STEPS = 12
        const val BAT_STEPS = 8
        const val BET_STEPS = 3
        /** Parts of the own points, in percent. */
        val SHARES = listOf(10, 25, 50, 100)
        val ROOMS = listOf("Keller", "Dachboden", "Küche", "Bibliothek")
        private val DECOYS = listOf("🐦", "🦋", "🍂", "👻", "🧄")
        const val HIGHER_STEPS = 7
        const val LAST_STEPS = 6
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
        const val BOX_SHOW_MS = 8_000L
        const val INTRO_MS = 12_000L
        const val HIDE_MS = 14_000L
        const val BET_MS = 14_000L
        const val ANSWER_MS = 20_000L
        const val WINDOW_MS = 2_000L
        /** Clocks on the phones may be a little ahead. */
        const val SLACK_MS = 400L
        const val SHOW_MS = 5_500L
        const val BAT_SHOW_MS = 3_200L
        const val DONE_MS = 9_000L
    }
}
