package com.nuvio.app.features.games

import kotlin.random.Random

/*
 * One table for many small games. A game only brings its rules and says in a few blocks what is on the
 * big screen and what on each phone; seats, pauses, clocks and points are the same for all of them.
 */

/** Something to be seen or done. The phones and the big screen both know how to draw every kind. */
internal sealed interface Block {
    data class Title(val text: String) : Block
    data class Line(val text: String, val tone: Tone = Tone.SOFT) : Block
    data class Big(val text: String) : Block
    /** A letter that is drawn: it rolls for a moment before it stands. [key]: which draw it is. */
    data class Roll(val text: String, val key: Int) : Block
    /** Buttons. [columns] 0: as many as fit side by side. */
    data class Choices(val act: String, val options: List<Choice>, val columns: Int = 1) : Block
    /** One word or sentence to write. */
    data class Ask(val act: String, val hint: String, val button: String, val max: Int = 40, val round: Int = 0) : Block
    /** Several at once; sent together, one line each. */
    data class Form(val act: String, val fields: List<String>, val button: String, val max: Int = 28, val round: Int = 0) : Block
    data class Tiles(val act: String, val tiles: List<Tile>, val title: String = "") : Block
    data class Dice(val act: String, val dice: List<Die>) : Block
    /** [strokes]: what is there; null: this phone draws. */
    data class Drawing(val round: Int, val strokes: List<String>?) : Block
    data class People(val rows: List<Person>) : Block
    /** Nobody else may see it: shown only while a finger is on it. */
    data class Secret(val title: String, val text: String) : Block
}

internal enum class Tone { SOFT, PLAIN, GOLD, RED }
internal data class Choice(val value: String, val label: String, val on: Boolean = false, val enabled: Boolean = true, val color: Int = -1)
/** [color]: 0 to 3 like everywhere, 4 the special one, -1 empty. */
internal data class Tile(val value: String, val label: String, val small: String = "", val color: Int = 0, val enabled: Boolean = false, val on: Boolean = false)
internal data class Die(val value: Int, val held: Boolean = false, val enabled: Boolean = false)
internal data class Person(val name: String, val text: String, val on: Boolean = false, val out: Boolean = false)

/** [multi]: several at once, one bit for each place in the list. [onlyWhen]: shown only while another option has this value. */
internal class PartyOption(
    val key: String,
    val title: String,
    val choices: List<Pair<Int, String>>,
    val standard: Int,
    val multi: Boolean = false,
    val onlyWhen: Pair<String, Int>? = null,
) {
    fun allows(value: Int): Boolean = if (multi) value in 0 until (1 shl choices.size) else choices.any { it.first == value }
}

/** What there is to know about a game before it starts. */
internal class PartyKind(
    val key: String,
    val logo: GameLogo,
    val icon: String,
    val min: Int,
    val max: Int,
    /** Alucard can take a place. */
    val bot: Boolean,
    val text: String,
    val rules: List<String>,
    val options: List<PartyOption>,
    val make: (PartyTable) -> PartyRules,
) {
    val title: String get() = logo.title
}

internal enum class PartyPhase { LOBBY, PLAY, END }

internal data class PartyView(
    val phase: PartyPhase = PartyPhase.LOBBY,
    val options: Map<String, Int> = emptyMap(),
    val withBot: Boolean = true,
    val talk: Boolean = true,
    val seats: List<Seat> = emptyList(),
    val leader: String? = null,
    val points: Map<String, Int> = emptyMap(),
    val stage: List<Block> = emptyList(),
    val endsAt: Long = 0L,
    val total: Long = 0L,
    val pausedAt: Long? = null,
    val pausedBy: String? = null,
    val goesOnAt: Long? = null,
    val said: String? = null,
    val winners: Set<String> = emptySet(),
    /** Played to its end, not stopped before. */
    val complete: Boolean = false,
    /** How it ended, in a sentence. */
    val ending: String = "",
    val moves: Int = 0,
) {
    val paused: Boolean get() = pausedAt != null
    val missing: List<Seat> get() = seats.filter { it.away && !it.out }
    val timed: Boolean get() = endsAt > 0L
    fun left(now: Long): Long = if (endsAt == 0L) 0L else (endsAt - (pausedAt ?: now)).coerceAtLeast(0)
    fun countdown(now: Long): Int? = goesOnAt?.let { ((it - now).coerceAtLeast(0) + 999).toInt() / 1000 }
    fun name(id: String?): String = seats.firstOrNull { it.id == id }?.name.orEmpty()
    val ranking: List<Seat> get() = seats.filter { it.id in points }.sortedByDescending { points[it.id] ?: 0 }
}

/** What a game's rules may ask for. */
internal interface PartyTable {
    val random: Random
    /** Everyone who plays, in the order they sit. Whoever is out stays in it. */
    val players: List<String>
    /** Those who are still there. */
    val active: List<String>
    val points: MutableMap<String, Int>
    fun now(): Long
    fun name(id: String?): String
    fun option(key: String): Int
    fun isBot(id: String): Boolean
    /** From now on, so many milliseconds; 0: no clock. */
    fun clock(ms: Long)
    /** What is left on the clock. */
    fun left(): Long
    /** Looks words up beside the game; [done] comes in any case, with nothing when there is no internet. */
    fun lookUp(words: List<WordAsk>, done: (Map<WordAsk, WordFound>) -> Unit)
    /** Lets Alucard think for a moment. */
    fun botIn(ms: Long)
    fun say(moment: PartyMoment, about: String = "")
    fun after(id: String): String = players.let { all ->
        val start = all.indexOf(id)
        (1..all.size).map { all[(start + it) % all.size] }.firstOrNull { it in active } ?: id
    }
}

internal abstract class PartyRules(protected val t: PartyTable) {
    /** Set when the game is decided. */
    var over: PartyEnd? = null
        protected set

    abstract fun begin()
    abstract fun stage(): List<Block>
    /** Only for this one phone. */
    abstract fun hand(id: String): List<Block>
    abstract fun act(id: String, what: String, value: String): Boolean
    open fun timeUp() {}
    /** Somebody does not play on. */
    open fun gone(id: String) {}
    open fun botMove() {}

    protected fun win(winners: Collection<String>, ending: String) {
        over = PartyEnd(winners.toSet(), ending)
    }

    /** Whoever has most wins; several can. */
    protected fun winByPoints(ending: (String) -> String) {
        val best = t.points.values.maxOrNull() ?: 0
        val winners = t.points.filter { it.value == best && best > 0 }.keys
        win(winners, when (winners.size) {
            0 -> "Diesmal gewinnt niemand."
            1 -> ending(t.name(winners.single()))
            else -> winners.joinToString(" und ") { t.name(it) } + " teilen sich den Sieg."
        })
    }
}

internal class PartyEnd(val winners: Set<String>, val ending: String)

/** The table itself, without any screen or network; every call may come from another thread. */
internal class PartyGame(
    val kind: PartyKind,
    private val now: () -> Long = System::currentTimeMillis,
    private val seed: Random = Random.Default,
    private val words: (List<WordAsk>) -> Map<WordAsk, WordFound> = { emptyMap() },
    private val onChange: (PartyView) -> Unit = {},
) {
    private val seats = GameSeats(now, kind.max)
    private val talk = PartyTalk(seed)
    private var rules: PartyRules? = null
    private var playing: List<String> = emptyList()
    /** Also of those who have left in the meantime. */
    private var names: Map<String, String> = emptyMap()
    private var scores: MutableMap<String, Int> = linkedMapOf()
    private var endsAt = 0L
    private var total = 0L
    private var botAt = 0L
    private var said: String? = null
    private var pausedByHand = false

    var view = PartyView(options = kind.options.associate { it.key to it.standard }, withBot = kind.bot)
        private set

    private val table = object : PartyTable {
        override val random get() = seed
        override val players get() = playing
        override val active get() = playing.filter { seats[it]?.out == false }
        override val points get() = scores
        override fun now() = this@PartyGame.now()
        override fun name(id: String?) = seats[id]?.name ?: names[id].orEmpty()
        override fun option(key: String) = view.options[key] ?: kind.options.first { it.key == key }.standard
        override fun isBot(id: String) = seats[id]?.bot == true
        override fun clock(ms: Long) {
            endsAt = if (ms <= 0) 0L else now() + ms
            total = ms.coerceAtLeast(0)
        }
        override fun left() = if (endsAt == 0L) 0L else (endsAt - now()).coerceAtLeast(0)
        override fun lookUp(words: List<WordAsk>, done: (Map<WordAsk, WordFound>) -> Unit) {
            val asked = rules
            kotlin.concurrent.thread(isDaemon = true, name = "word-check") {
                val found = runCatching { this@PartyGame.words(words) }.getOrDefault(emptyMap())
                synchronized(this@PartyGame) {
                    if (rules === asked && view.phase == PartyPhase.PLAY) {
                        done(found)
                        played()
                    }
                }
            }
        }
        override fun botIn(ms: Long) {
            botAt = now() + ms
        }
        override fun say(moment: PartyMoment, about: String) {
            if (view.talk) said = talk.line(moment, about)
        }
    }

    init {
        seats.seat(CardGame.BOT.takeIf { kind.bot })
        show { it }
    }

    private fun show(change: (PartyView) -> PartyView) {
        view = change(view).copy(
            seats = seats.all, leader = seats.leader, points = scores.toMap(), endsAt = endsAt, total = total, said = said,
            stage = rules?.takeIf { view.phase != PartyPhase.LOBBY }?.stage().orEmpty(),
        )
        onChange(view)
    }

    /** After everything that may have changed the game. */
    private fun played() {
        val end = rules?.over
        if (end != null && view.phase == PartyPhase.PLAY) {
            endsAt = 0L
            botAt = 0L
            if (view.talk) said = talk.line(if (end.winners.isEmpty()) PartyMoment.NOBODY else PartyMoment.WINNER, end.winners.joinToString(" und ") { table.name(it) })
            show { it.copy(phase = PartyPhase.END, winners = end.winners, complete = true, ending = end.ending, moves = it.moves + 1, pausedAt = null, pausedBy = null, goesOnAt = null) }
        } else {
            show { it.copy(moves = it.moves + 1) }
        }
    }

    /* ------------------------------------------------------------ people */

    @Synchronized
    fun join(name: String, key: String = "", avatar: String = ""): String? {
        val known = seats[key] != null
        val id = seats.join(name, key, avatar) ?: return null
        // Who comes in the middle watches until the next game.
        if (!known && view.phase == PartyPhase.PLAY) seats.change(id) { it.copy(out = true) }
        show { it }
        return id
    }

    @Synchronized
    fun seen(id: String) = seats.seen(id)

    @Synchronized
    fun away(id: String) {
        seats.silence(id)
        tick()
    }

    @Synchronized
    fun wasRemoved(id: String): Boolean = seats.wasRemoved(id)

    @Synchronized
    fun lead(id: String) {
        seats.lead(id)
        show { it }
    }

    @Synchronized
    fun remove(id: String) = goodbye(id, byLeader = true)

    @Synchronized
    fun leave(id: String) = goodbye(id, byLeader = false)

    private fun goodbye(id: String, byLeader: Boolean) {
        val seat = seats[id] ?: return
        if (view.phase == PartyPhase.PLAY && id in playing) {
            // The rules still know the name while they go on without.
            seats.change(id) { it.copy(out = true) }
            if (!seat.out) without(id)
            playing = playing - id
        }
        seats.remove(id, byLeader)
        if (view.phase == PartyPhase.PLAY && rules?.over == null && !enough()) return finish()
        if (view.phase == PartyPhase.PLAY) played() else show { it }
    }

    private fun enough(): Boolean = table.active.size >= minOf(kind.min, 2).coerceAtMost(playing.size.coerceAtLeast(1)) && table.active.any { !table.isBot(it) }

    private fun without(id: String) {
        if (rules?.over == null && enough()) rules?.gone(id)
    }

    @Synchronized
    fun option(key: String, value: Int) {
        val option = kind.options.firstOrNull { it.key == key } ?: return
        if (view.phase == PartyPhase.LOBBY && option.allows(value)) show { it.copy(options = it.options + (key to value)) }
    }

    @Synchronized
    fun talk(on: Boolean) = show { it.copy(talk = on) }

    @Synchronized
    fun bot(on: Boolean) {
        if (view.phase != PartyPhase.LOBBY || !kind.bot) return
        seats.seat(CardGame.BOT.takeIf { on })
        show { it.copy(withBot = on) }
    }

    /** So many are still needed before it can start. */
    @get:Synchronized
    val needed: Int get() = if (seats.all.none { !it.bot && !it.away }) maxOf(1, kind.min - seats.all.count { it.bot }) else (kind.min - seats.all.count { !it.away }).coerceAtLeast(0)

    /* ------------------------------------------------------------ the game */

    @Synchronized
    fun start() {
        if (view.phase == PartyPhase.PLAY || needed > 0) return
        seats.all.forEach { seat -> seats.change(seat.id) { it.copy(out = it.away) } }
        playing = seats.all.filter { !it.out }.map { it.id }
        names = seats.all.associate { it.id to it.name }
        scores = playing.associateWithTo(linkedMapOf()) { 0 }
        endsAt = 0L
        botAt = 0L
        said = null
        pausedByHand = false
        val fresh = kind.make(table)
        rules = fresh
        view = view.copy(phase = PartyPhase.PLAY, winners = emptySet(), ending = "")
        fresh.begin()
        if (said == null) table.say(PartyMoment.START)
        played()
    }

    @Synchronized
    fun act(id: String, what: String, value: String): Boolean {
        if (view.phase != PartyPhase.PLAY || view.paused || id !in table.active || table.isBot(id)) return false
        if (rules?.act(id, what, value.take(MAX_VALUE)) != true) return false
        played()
        return true
    }

    @Synchronized
    fun hand(id: String): List<Block> = if (view.phase == PartyPhase.PLAY && id in table.active) rules?.hand(id).orEmpty() else emptyList()

    /* ------------------------------------------------------------ stopping and going on */

    @Synchronized
    fun pause(by: String? = null) {
        if (view.phase != PartyPhase.PLAY) return
        pausedByHand = true
        show { it.copy(pausedAt = it.pausedAt ?: now(), pausedBy = by, goesOnAt = null) }
    }

    @Synchronized
    fun resume() {
        if (!view.paused) return
        pausedByHand = false
        val lost = seats.missing.map { it.id }.filter { it in playing }
        seats.missing.forEach { gone -> seats.change(gone.id) { it.copy(out = true) } }
        if (!enough()) return finish()
        lost.forEach(::without)
        if (rules?.over != null) return played()
        val counting = view.goesOnAt != null
        show { it.copy(pausedBy = null, goesOnAt = now() + QuizGame.COUNTDOWN_MS) }
        if (counting) goOn()
    }

    private fun goOn() {
        val stood = now() - (view.pausedAt ?: return)
        if (endsAt > 0) endsAt += stood
        if (botAt > 0) botAt += stood
        show { it.copy(pausedAt = null, goesOnAt = null) }
    }

    /** Ends it here, with the points as they are. */
    @Synchronized
    fun finish() {
        if (view.phase != PartyPhase.PLAY) return
        pausedByHand = false
        endsAt = 0L
        botAt = 0L
        said = null
        val best = scores.values.maxOrNull() ?: 0
        val winners = scores.filter { it.value == best && best > 0 }.keys
        show { it.copy(phase = PartyPhase.END, winners = winners, complete = false, ending = "Vorzeitig beendet.", pausedAt = null, pausedBy = null, goesOnAt = null, moves = it.moves + 1) }
    }

    @Synchronized
    fun lobby() {
        pausedByHand = false
        rules = null
        playing = emptyList()
        scores = linkedMapOf()
        endsAt = 0L
        botAt = 0L
        said = null
        seats.all.forEach { seat -> seats.change(seat.id) { it.copy(out = false) } }
        show { PartyView(options = it.options, withBot = it.withBot, talk = it.talk) }
    }

    /** Called a few times a second. */
    @Synchronized
    fun tick() {
        if (seats.refresh()) {
            show { it }
        }
        // Back again after the others had played on, also when it came back during the countdown.
        if (rules is Returning && !view.paused) {
            val back = seats.all.filter { it.out && !it.away && it.id in playing }
            back.forEach { seat -> seats.change(seat.id) { it.copy(out = false) } }
            if (back.isNotEmpty()) show { it }
        }
        if (view.phase != PartyPhase.PLAY) return
        if (!view.paused && seats.missing.isNotEmpty()) show { it.copy(pausedAt = now()) }
        if (view.paused) {
            val goesOn = view.goesOnAt
            when {
                pausedByHand -> Unit
                // Only where a place can be taken up again; elsewhere leaving means losing.
                goesOn == null && rules is Returning && seats.missing.isNotEmpty() && seats.waitedEnough(view.pausedAt) -> resume()
                seats.missing.isNotEmpty() -> if (goesOn != null) show { it.copy(goesOnAt = null) }
                goesOn == null -> show { it.copy(goesOnAt = now() + QuizGame.COUNTDOWN_MS) }
                now() >= goesOn -> goOn()
            }
            return
        }
        if (botAt in 1..now()) {
            botAt = 0L
            rules?.botMove()
            played()
        }
        if (view.phase == PartyPhase.PLAY && endsAt in 1..now()) {
            endsAt = 0L
            rules?.timeUp()
            played()
        }
    }

    /** Games whose players may come back into a running game. */
    interface Returning

    private companion object {
        const val MAX_VALUE = 6_000
    }
}

/** Same letters, whatever the case, accents, spaces and signs. */
internal fun plain(text: String): String = java.text.Normalizer.normalize(text.lowercase().replace("ß", "ss").replace("ä", "ae").replace("ö", "oe").replace("ü", "ue"), java.text.Normalizer.Form.NFD).filter { it.isLetterOrDigit() }

/** Close enough: one slip in a short word, two in a long one. */
internal fun alike(a: String, b: String): Boolean {
    val x = plain(a)
    val y = plain(b)
    if (x == y) return x.isNotEmpty()
    val allowed = when (maxOf(x.length, y.length)) { in 0..4 -> 0; in 5..9 -> 1; else -> 2 }
    if (kotlin.math.abs(x.length - y.length) > allowed) return false
    var before = IntArray(0)
    var row = IntArray(y.length + 1) { it }
    for (i in 1..x.length) {
        val next = IntArray(y.length + 1)
        next[0] = i
        for (j in 1..y.length) {
            next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            // Two letters the wrong way round are one slip.
            if (i > 1 && j > 1 && x[i - 1] == y[j - 2] && x[i - 2] == y[j - 1]) next[j] = minOf(next[j], before[j - 2] + 1)
        }
        before = row
        row = next
    }
    return row[y.length] <= allowed
}

/** A text somebody typed, tidied up. */
internal fun tidy(text: String, max: Int = 40): String = text.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(max)
