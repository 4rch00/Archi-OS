package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class CardColor { GOLD, BLUE, GREEN, RED }

/** [points]: what it costs whoever still holds it at the end; null: its own number. */
internal enum class CardKind(val points: Int?) {
    NUMBER(null),
    /** The next one waits. */
    SKIP(20),
    /** The other way round. */
    TURN(20),
    /** The next one takes two. */
    TWO(20),
    /** Any colour. */
    WISH(50),
    /** The card the game is named after: any colour, and the next one takes four. */
    ARCHI(50),
    /** Alucard bites: everyone else takes one. */
    BITE(50),
}

internal data class PlayCard(val id: Int, val kind: CardKind, val color: CardColor? = null, val number: Int = 0) {
    val points: Int get() = kind.points ?: number
    val asksForColor: Boolean get() = kind == CardKind.WISH || kind == CardKind.ARCHI
}

internal enum class CardPhase { LOBBY, PLAY, ROUND, END }

internal data class CardSettings(
    /** Rounds to win. */
    val wins: Int = 2,
    val seconds: Int = 30,
    /** A two may be answered with a two, the Archi card with an Archi card. */
    val stack: Boolean = true,
    /** A seven swaps hands with somebody, a one passes all hands on. */
    val swap: Boolean = false,
    /** Exactly the same card may be thrown in at any time. */
    val jump: Boolean = false,
    /** Whoever has nothing that fits goes on drawing until something does. */
    val pull: Boolean = false,
    val bot: Boolean = true,
    val talk: Boolean = true,
)

/** What everyone may see. Nobody's cards are in here, only how many there are. */
internal data class CardView(
    val phase: CardPhase = CardPhase.LOBBY,
    val settings: CardSettings = CardSettings(),
    val seats: List<Seat> = emptyList(),
    val leader: String? = null,
    val counts: Map<String, Int> = emptyMap(),
    val wins: Map<String, Int> = emptyMap(),
    /** Who has said that only one card is left. */
    val called: Set<String> = emptySet(),
    val top: PlayCard? = null,
    val color: CardColor = CardColor.GOLD,
    val clockwise: Boolean = true,
    val turn: String? = null,
    /** So many cards wait for whoever is next. */
    val pending: Int = 0,
    val endsAt: Long = 0L,
    val pausedAt: Long? = null,
    val pausedBy: String? = null,
    val goesOnAt: Long? = null,
    val round: Int = 0,
    /** What just happened, in a few words. */
    val news: String = "",
    val said: String? = null,
    val winner: String? = null,
    /** Who was left with the most cards. */
    val loser: String? = null,
    /** Counts every move, so the screen notices two alike in a row. */
    val moves: Int = 0,
) {
    val paused: Boolean get() = pausedAt != null
    val missing: List<Seat> get() = seats.filter { it.away && !it.out }
    fun left(now: Long): Long = (endsAt - (pausedAt ?: now)).coerceAtLeast(0)
    fun countdown(now: Long): Int? = goesOnAt?.let { ((it - now).coerceAtLeast(0) + 999).toInt() / 1000 }
    fun name(id: String?): String = seats.firstOrNull { it.id == id }?.name.orEmpty()
    val ranking: List<Seat> get() = seats.sortedWith(compareByDescending<Seat> { wins[it.id] ?: 0 }.thenBy { counts[it.id] ?: 99 })
}

/**
 * "Die Arch-i-Karte": the old game of Mau-Mau with a deck of its own. The rules only, without any
 * screen or network; every call may come from another thread.
 */
internal class CardGame(
    private val now: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
    private val onChange: (CardView) -> Unit = {},
) {
    private val seats = GameSeats(now, MAX_PLAYERS)
    private val talk = CardTalk(random)
    private val hands = LinkedHashMap<String, MutableList<PlayCard>>()
    private val deck = ArrayList<PlayCard>()
    private val pile = ArrayList<PlayCard>()
    /** The card just taken, when it fits: only this one may still be played. */
    private var drawn: Int? = null
    /** Since when somebody has one card without having said so. */
    private val silentSince = HashMap<String, Long>()
    private val early = HashSet<String>()
    private var botAt = 0L
    private var pausedByHand = false

    var view = CardView()
        private set

    init {
        seats.seat(BOT)
        show { it }
    }

    private fun show(change: (CardView) -> CardView) {
        view = change(view).copy(
            seats = seats.all, leader = seats.leader,
            counts = hands.mapValues { it.value.size },
        )
        onChange(view)
    }

    /* ------------------------------------------------------------ people */

    @Synchronized
    fun join(name: String, key: String = "", avatar: String = ""): String? {
        val known = seats[key] != null
        val id = seats.join(name, key, avatar) ?: return null
        // Who comes in the middle of a round watches until the next one.
        if (!known && view.phase != CardPhase.LOBBY) seats.change(id) { it.copy(out = true) }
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
        if (seats[id] == null) return
        val next = if (view.turn == id) after(id) else null
        hands.remove(id)
        seats.remove(id, byLeader)
        if (view.phase != CardPhase.PLAY) return show { it }
        if (playing().size < 2) return finish()
        if (next != null) begin(next) else show { it }
    }

    @Synchronized
    fun change(settings: CardSettings) {
        if (view.phase != CardPhase.LOBBY) return
        seats.seat(BOT.takeIf { settings.bot })
        show { it.copy(settings = settings) }
    }

    /** Only the cards of this one player. */
    @Synchronized
    fun hand(id: String): List<PlayCard> = hands[id].orEmpty().sortedWith(compareBy<PlayCard> { it.color?.ordinal ?: 9 }.thenBy { it.kind.ordinal }.thenBy { it.number })

    @Synchronized
    fun fits(id: String, card: PlayCard): Boolean = mayAct(id) && (drawn == null || drawn == card.id) && fits(card) || throwsIn(id, card)

    /** The very same card as on the table, out of turn. */
    private fun throwsIn(id: String, card: PlayCard): Boolean = view.settings.jump && view.phase == CardPhase.PLAY && !view.paused && view.turn != id && view.pending == 0 && drawn == null &&
        card.color != null && view.top.let { it != null && it.color == card.color && it.kind == card.kind && it.number == card.number } && hands[id]?.any { it.id == card.id } == true && seats[id]?.out == false

    /** This card makes its player choose somebody to swap hands with. */
    fun swaps(card: PlayCard): Boolean = view.settings.swap && card.kind == CardKind.NUMBER && card.number == 7

    @Synchronized
    fun hasDrawn(id: String): Boolean = view.turn == id && drawn != null

    /** Still has to say that this is the last card. */
    @Synchronized
    fun shouldCall(id: String): Boolean {
        val count = hands[id]?.size ?: 0
        return view.phase == CardPhase.PLAY && (count == 1 && id !in view.called || count == 2 && view.turn == id && id !in early)
    }

    /** Has one card, did not say so, and can be caught now. */
    @Synchronized
    fun catchable(by: String): List<String> =
        if (view.paused || view.phase != CardPhase.PLAY) emptyList() else silentSince.filter { it.key != by && now() - it.value >= CATCH_AFTER_MS }.keys.toList()

    /* ------------------------------------------------------------ the round */

    private fun playing(): List<Seat> = seats.all.filter { !it.out && it.id in hands }

    private fun after(id: String, steps: Int = 1): String {
        val order = seats.all
        val start = order.indexOfFirst { it.id == id }
        val active = playing().map { it.id }.toSet()
        var at = start
        var left = steps
        repeat(order.size * steps + 1) {
            at = Math.floorMod(at + if (view.clockwise) 1 else -1, order.size)
            if (order[at].id in active && --left == 0) return order[at].id
        }
        return id
    }

    @Synchronized
    fun start() {
        if (view.phase != CardPhase.LOBBY && view.phase != CardPhase.END) return
        if (seats.all.count { !it.away } < 2) return
        view = view.copy(wins = emptyMap(), round = 0, winner = null, loser = null)
        deal()
    }

    private fun deal() {
        seats.all.forEach { seat -> seats.change(seat.id) { it.copy(out = it.away) } }
        hands.clear()
        silentSince.clear()
        early.clear()
        pile.clear()
        deck.clear()
        deck += fullDeck().shuffled(random)
        seats.all.filter { !it.out }.forEach { seat -> hands[seat.id] = MutableList(HAND) { deck.removeAt(deck.lastIndex) } }
        // The first card on the table is always a plain number.
        val first = deck.removeAt(deck.indexOfLast { it.kind == CardKind.NUMBER })
        pile += first
        val people = playing()
        val starter = people.firstOrNull { it.id == view.loser } ?: people[random.nextInt(people.size)]
        view = view.copy(
            phase = CardPhase.PLAY, round = view.round + 1, top = first, color = first.color ?: CardColor.GOLD, clockwise = true, pending = 0,
            called = emptySet(), winner = null, loser = null, pausedAt = null, pausedBy = null, goesOnAt = null,
        )
        begin(starter.id, "${starter.name} fängt an.", talk.line(CardMoment.START, starter.name))
    }

    private fun begin(id: String, news: String = view.news, said: String? = view.said) {
        drawn = null
        botAt = now() + 1_300 + random.nextLong(1_200)
        show { it.copy(turn = id, endsAt = now() + it.settings.seconds * 1000L, news = news, said = said.takeIf { _ -> it.settings.talk }, moves = it.moves + 1) }
    }

    private fun mayAct(id: String): Boolean = view.phase == CardPhase.PLAY && !view.paused && view.turn == id && id in hands

    private fun fits(card: PlayCard): Boolean {
        val top = view.top ?: return true
        if (view.pending > 0) return view.settings.stack && card.kind == top.kind
        return card.color == null || card.color == view.color ||
            (card.kind == top.kind && (card.kind != CardKind.NUMBER || card.number == top.number))
    }

    @Synchronized
    fun play(id: String, cardId: Int, wish: CardColor? = null, target: String? = null): Boolean {
        val thrown = hands[id]?.firstOrNull { it.id == cardId }?.let { throwsIn(id, it) } == true
        if (thrown) view = view.copy(turn = id)
        if (!mayAct(id)) return false
        val hand = hands.getValue(id)
        val card = hand.firstOrNull { it.id == cardId } ?: return false
        if (drawn != null && drawn != card.id || !fits(card)) return false
        if (card.asksForColor && wish == null && hand.size > 1) return false
        hand.remove(card)
        pile += card
        val name = view.name(id)
        val clockwise = if (card.kind == CardKind.TURN) !view.clockwise else view.clockwise
        val pending = view.pending + when (card.kind) {
            CardKind.TWO -> 2
            CardKind.ARCHI -> 4
            else -> 0
        }
        view = view.copy(top = card, color = card.color ?: wish ?: view.color, clockwise = clockwise, pending = pending)
        if (hand.isEmpty()) {
            roundWon(id)
            return true
        }
        if (card.kind == CardKind.BITE) playing().filter { it.id != id }.forEach { take(it.id, 1) }
        // Hands change owners: whoever had one card may suddenly have ten.
        var moved: String? = null
        if (swaps(card)) {
            val other = playing().firstOrNull { it.id == target && it.id != id } ?: playing().filter { it.id != id }.minBy { hands.getValue(it.id).size }
            val mine = hands.getValue(id)
            hands[id] = hands.getValue(other.id)
            hands[other.id] = mine
            moved = "$name tauscht alle Karten mit ${other.name}."
        } else if (view.settings.swap && card.kind == CardKind.NUMBER && card.number == 1) {
            val order = playing().map { it.id }.let { if (clockwise) it else it.reversed() }
            val old = order.associateWith { hands.getValue(it) }
            order.forEachIndexed { i, who -> hands[order[(i + 1) % order.size]] = old.getValue(who) }
            moved = "Alle geben ihre Karten weiter!"
        }
        if (moved != null) {
            silentSince.clear()
            early.clear()
            view = view.copy(called = emptySet())
            playing().filter { hands.getValue(it.id).size == 1 }.forEach { silentSince[it.id] = now() }
        }
        silentSince -= id
        if (hands.getValue(id).size == 1) {
            if (early.remove(id)) view = view.copy(called = view.called + id) else silentSince[id] = now()
        }
        early -= id
        val two = playing().size == 2
        val next = after(id, if (card.kind == CardKind.SKIP || card.kind == CardKind.TURN && two) 2 else 1)
        val victim = view.name(if (card.kind == CardKind.SKIP) after(id) else next)
        val (news, moment) = when (card.kind) {
            CardKind.NUMBER -> (moved ?: if (thrown) "$name wirft dieselbe Karte hinein!" else "$name legt eine ${card.number}.") to null
            CardKind.SKIP -> "$victim muss aussetzen." to CardMoment.SKIP
            CardKind.TURN -> "$name dreht die Runde um." to CardMoment.TURN
            CardKind.TWO -> "$victim soll $pending ziehen." to CardMoment.TWO
            CardKind.WISH -> "$name wünscht sich ${colorName(view.color)}." to CardMoment.WISH
            CardKind.ARCHI -> "Die Arch-i-Karte! $victim soll $pending ziehen." to CardMoment.ARCHI
            CardKind.BITE -> "Alucard beißt zu: Alle außer $name ziehen eine." to CardMoment.BITE
        }
        begin(next, news, moment?.let { talk.line(it, name, victim, pending) } ?: view.said)
        return true
    }

    /** Takes what is waiting, or one card. A single one that fits may be played at once. */
    @Synchronized
    fun draw(id: String): Boolean {
        if (!mayAct(id) || drawn != null) return false
        val name = view.name(id)
        early -= id
        if (view.pending > 0) {
            val count = view.pending
            take(id, count)
            view = view.copy(pending = 0)
            begin(after(id), "$name zieht $count Karten.", if (count >= 4) talk.line(CardMoment.MANY, name, number = count) else view.said)
            return true
        }
        var card = take(id, 1).firstOrNull()
        var more = 0
        while (view.settings.pull && card != null && !fits(card) && ++more < MOST_PULLED) card = take(id, 1).firstOrNull()
        if (card == null || !fits(card)) {
            begin(after(id), if (more > 0) "$name zieht ${more + 1} Karten." else "$name zieht eine Karte.")
            return true
        }
        drawn = card.id
        botAt = now() + 900
        show { it.copy(news = if (more > 0) "$name zieht ${more + 1} Karten." else "$name zieht eine Karte.", moves = it.moves + 1) }
        return true
    }

    /** Keeps the card just taken. */
    @Synchronized
    fun pass(id: String): Boolean {
        if (!mayAct(id) || drawn == null) return false
        begin(after(id))
        return true
    }

    /** "Archi!": only one card left. */
    @Synchronized
    fun call(id: String): Boolean {
        if (view.paused || !shouldCall(id)) return false
        if (hands[id]?.size == 2) early += id else {
            silentSince -= id
            view = view.copy(called = view.called + id)
        }
        val name = view.name(id)
        show { it.copy(news = "$name ruft: Archi!", said = talk.line(CardMoment.CALL, name).takeIf { _ -> it.settings.talk }, moves = it.moves + 1) }
        return true
    }

    /** Somebody forgot to say it. */
    @Synchronized
    fun catchOut(by: String): Boolean {
        if (by !in hands) return false
        val who = catchable(by).firstOrNull() ?: return false
        take(who, 2)
        val name = view.name(who)
        show {
            it.copy(
                news = "${it.name(by)} hat $name erwischt: zwei Karten.",
                said = talk.line(CardMoment.CAUGHT, name, it.name(by)).takeIf { _ -> it.settings.talk }, moves = it.moves + 1,
            )
        }
        return true
    }

    private fun take(id: String, count: Int): List<PlayCard> {
        val hand = hands[id] ?: return emptyList()
        val taken = ArrayList<PlayCard>()
        repeat(count) {
            if (deck.isEmpty()) {
                // The pile becomes the new deck; its uppermost card stays.
                val top = pile.removeAt(pile.lastIndex)
                deck += pile.shuffled(random)
                pile.clear()
                pile += top
            }
            if (deck.isEmpty()) return@repeat
            taken += deck.removeAt(deck.lastIndex)
        }
        hand += taken
        if (hand.size > 1) {
            silentSince -= id
            view = view.copy(called = view.called - id)
        }
        return taken
    }

    private fun roundWon(id: String) {
        val wins = view.wins + (id to (view.wins[id] ?: 0) + 1)
        val loser = playing().filter { it.id != id }.maxByOrNull { seat -> hands.getValue(seat.id).sumOf { it.points } }?.id
        val over = wins.getValue(id) >= view.settings.wins
        val name = view.name(id)
        silentSince.clear()
        show {
            it.copy(
                phase = if (over) CardPhase.END else CardPhase.ROUND, wins = wins, winner = id, loser = loser, turn = null, pending = 0,
                endsAt = now() + ROUND_MS, news = "$name hat keine Karten mehr.", moves = it.moves + 1,
                said = talk.line(if (over) CardMoment.WINNER else CardMoment.ROUND, name, it.name(loser)).takeIf { _ -> it.settings.talk },
            )
        }
    }

    /* ------------------------------------------------------------ stopping and going on */

    @Synchronized
    fun pause(by: String? = null) {
        if (view.phase != CardPhase.PLAY) return
        pausedByHand = true
        show { it.copy(pausedAt = it.pausedAt ?: now(), pausedBy = by, goesOnAt = null) }
    }

    /** Goes on in a moment, without whoever is still missing. */
    @Synchronized
    fun resume() {
        if (!view.paused) return
        pausedByHand = false
        seats.missing.forEach { gone -> seats.change(gone.id) { it.copy(out = true) } }
        if (playing().size < 2) return finish()
        val counting = view.goesOnAt != null
        show { it.copy(pausedBy = null, goesOnAt = now() + QuizGame.COUNTDOWN_MS) }
        if (counting) goOn()
    }

    private fun goOn() {
        val stood = now() - (view.pausedAt ?: return)
        silentSince.keys.toList().forEach { silentSince[it] = silentSince.getValue(it) + stood }
        show { it.copy(pausedAt = null, goesOnAt = null, endsAt = it.endsAt + stood) }
        // Whoever's turn it was plays no more.
        val turn = view.turn ?: return
        if (seats[turn]?.out != false) begin(after(turn))
    }

    @Synchronized
    fun next() {
        when {
            view.paused -> resume()
            view.phase == CardPhase.ROUND -> if (seats.all.count { !it.away } >= 2) deal() else finish()
        }
    }

    @Synchronized
    fun finish() {
        if (view.phase != CardPhase.PLAY && view.phase != CardPhase.ROUND) return
        pausedByHand = false
        val best = view.ranking.firstOrNull { (view.wins[it.id] ?: 0) > 0 }?.id
        show { it.copy(phase = CardPhase.END, winner = best, loser = null, turn = null, pausedAt = null, pausedBy = null, goesOnAt = null, said = null, news = "") }
    }

    @Synchronized
    fun lobby() {
        pausedByHand = false
        hands.clear()
        seats.all.forEach { seat -> seats.change(seat.id) { it.copy(out = false) } }
        show { CardView(settings = it.settings) }
    }

    /** Called a few times a second. */
    @Synchronized
    fun tick() {
        if (seats.refresh()) {
            // Back again after the others had played on: takes up the cards where they were left.
            seats.all.filter { it.out && !it.away && it.id in hands }.forEach { back -> seats.change(back.id) { it.copy(out = false) } }
            show { it }
        }
        if (view.phase == CardPhase.PLAY && !view.paused && seats.missing.isNotEmpty()) show { it.copy(pausedAt = now()) }
        if (view.paused) {
            val goesOn = view.goesOnAt
            when {
                pausedByHand -> Unit
                // A bigger round does not wait for one phone for ever; its cards stay where they are.
                goesOn == null && seats.missing.isNotEmpty() && seats.waitedEnough(view.pausedAt) -> resume()
                seats.missing.isNotEmpty() -> if (goesOn != null) show { it.copy(goesOnAt = null) }
                goesOn == null -> show { it.copy(goesOnAt = now() + QuizGame.COUNTDOWN_MS) }
                now() >= goesOn -> goOn()
            }
            return
        }
        if (view.phase == CardPhase.ROUND && now() >= view.endsAt) return next()
        if (view.phase != CardPhase.PLAY) return
        if (BOT.id in hands && silentSince.any { it.key != BOT.id && now() - it.value > BOT_CATCHES_MS }) catchOut(BOT.id)
        val turn = view.turn ?: return
        if (seats[turn]?.bot == true) {
            if (now() >= botAt) botMove()
        } else if (now() >= view.endsAt) {
            // Too slow: takes a card, and it is the next one's turn.
            if (drawn == null) draw(turn)
            if (view.turn == turn && drawn != null) pass(turn)
        }
    }

    private fun botMove() {
        val hand = hands.getValue(BOT.id)
        val open = hand.filter { (drawn == null || drawn == it.id) && fits(it) }
        if (open.isEmpty()) {
            draw(BOT.id)
            return
        }
        val often = hand.filter { it.color != null }.groupingBy { it.color!! }.eachCount()
        val nextIsClose = (hands[after(BOT.id)]?.size ?: 9) <= 2
        val card = open.maxBy {
            val nasty = it.kind == CardKind.TWO || it.kind == CardKind.ARCHI || it.kind == CardKind.SKIP
            (if (nasty && nextIsClose) 100 else 0) + (if (it.color == null) -50 else often[it.color] ?: 0) + if (it.kind == CardKind.NUMBER) 0 else 1
        }
        // Now and then he forgets it, too.
        if (hand.size == 2 && random.nextInt(5) > 0) call(BOT.id)
        play(BOT.id, card.id, often.maxByOrNull { it.value }?.key ?: CardColor.entries[random.nextInt(4)])
    }

    /** The game in a few sentences, for the phones while everyone waits. */
    val rules: List<String> get() = listOf(
        "Leg eine Karte mit gleicher Farbe, gleicher Zahl oder gleichem Zeichen. Passt keine, zieh eine.",
        "Wer zuerst alle Karten los ist, gewinnt die Runde. Gespielt wird bis ${view.settings.wins} ${if (view.settings.wins == 1) "Sieg" else "Siege"}.",
        "Vor deiner vorletzten Karte tippst du auf „Archi!“. Vergisst du es, können dich die anderen erwischen: zwei Karten.",
        "Die Arch-i-Karte: Du wünschst dir eine Farbe, und der Nächste zieht vier.",
        "Alucard 🧛 beißt alle außer dir: Jeder zieht eine.",
    ) + listOfNotNull("Auf „Zieh zwei“ darfst du „Zieh zwei“ legen, auf die Arch-i-Karte eine Arch-i-Karte. Dann trifft es den Nächsten, und zwar mit allem.".takeIf { view.settings.stack },
        "Die 7 tauscht alle deine Karten mit jemandem, den du aussuchst. Bei einer 1 geben alle ihre Karten weiter.".takeIf { view.settings.swap },
        "Hast du genau dieselbe Karte, die gerade liegt, darfst du sie jederzeit hineinwerfen. Dann geht es bei dir weiter.".takeIf { view.settings.jump },
        "Passt nichts, ziehst du so lange, bis etwas passt.".takeIf { view.settings.pull },
    )

    companion object {
        const val MAX_PLAYERS = 8
        const val HAND = 7
        private const val MOST_PULLED = 8
        const val ROUND_MS = 9_000L
        const val CATCH_AFTER_MS = 1_800L
        const val BOT_CATCHES_MS = 6_000L
        val BOT = Seat("alucard", "Alucard", "🧛", bot = true)

        fun colorName(color: CardColor): String = when (color) {
            CardColor.GOLD -> "Gold"
            CardColor.BLUE -> "Blau"
            CardColor.GREEN -> "Grün"
            CardColor.RED -> "Rot"
        }

        /** 106 cards, put together for this game. */
        fun fullDeck(): List<PlayCard> {
            val cards = ArrayList<PlayCard>()
            fun add(kind: CardKind, color: CardColor?, times: Int, number: Int = 0) = repeat(times) { cards += PlayCard(cards.size, kind, color, number) }
            CardColor.entries.forEach { color ->
                for (n in 1..9) add(CardKind.NUMBER, color, 2, n)
                add(CardKind.SKIP, color, 2)
                add(CardKind.TURN, color, 2)
                add(CardKind.TWO, color, 2)
            }
            add(CardKind.WISH, null, 4)
            add(CardKind.ARCHI, null, 4)
            add(CardKind.BITE, null, 2)
            return cards
        }
    }
}
