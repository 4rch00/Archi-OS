package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class QuizPhase { LOBBY, READY, QUESTION, REVEAL, END }

internal data class QuizSettings(
    val rounds: Int = 10,
    val seconds: Int = 20,
    val teams: Boolean = false,
    /** Empty: all of them. */
    val categories: Set<String> = emptySet(),
    /** 0 mixed, 1 easy, 2 medium, 3 hard. */
    val level: Int = 0,
    /** How the show's host talks; null: there is none. */
    val tone: QuizTone? = QuizTone.CHEEKY,
)

internal data class QuizPlayer(
    val id: String,
    val name: String,
    /** 0 or 1; only counts when playing in teams. */
    val team: Int,
    val score: Int = 0,
    val lastPoints: Int = 0,
    val choice: Int? = null,
    val right: Int = 0,
    /** Right answers in a row. */
    val streak: Int = 0,
    val avatar: String = "",
    /** The phone has not been heard of for a while; the place stays. */
    val away: Boolean = false,
    /** Gone, and the others play on without waiting. */
    val out: Boolean = false,
)

/** What everyone sees at one moment. */
internal data class QuizView(
    val phase: QuizPhase = QuizPhase.LOBBY,
    val settings: QuizSettings = QuizSettings(),
    val players: List<QuizPlayer> = emptyList(),
    val round: Int = 0,
    val question: String = "",
    val category: String = "",
    val choices: List<String> = emptyList(),
    /** Only known once the question is over. */
    val rightChoice: Int? = null,
    val endsAt: Long = 0L,
    /** The last question counts twice. */
    val double: Boolean = false,
    /** Whose phone sets the game up: whoever came first, or was given it. */
    val leader: String? = null,
    /** Since when everything stands still. */
    val pausedAt: Long? = null,
    /** Who stopped it by hand, when it was a phone. */
    val pausedBy: String? = null,
    /** Everyone is back: a short countdown, so nobody is caught out. */
    val goesOnAt: Long? = null,
    /** What the host writes to single phones about this answer, by player. */
    val remarks: Map<String, String> = emptyMap(),
) {
    /** Several people, and every single one was wrong. */
    val nobodyKnew: Boolean get() = rightChoice != null && players.count { !it.out } > 1 && players.none { !it.out && it.choice == rightChoice }
    /** How long the answer stays; longer when everyone has something to read. */
    val revealMs: Long get() = if (nobodyKnew && remarks.isNotEmpty()) QuizGame.REVEAL_LONG_MS else QuizGame.REVEAL_MS

    val paused: Boolean get() = pausedAt != null
    val playing: Boolean get() = phase == QuizPhase.READY || phase == QuizPhase.QUESTION || phase == QuizPhase.REVEAL
    /** Who the others are waiting for. */
    val missing: List<QuizPlayer> get() = players.filter { it.away && !it.out }

    /** Seconds until the game goes on; null while it still waits. */
    fun countdown(now: Long): Int? = goesOnAt?.let { ((it - now).coerceAtLeast(0) + 999).toInt() / 1000 }

    /** As it was before this question brought points. */
    fun withoutNewPoints(): QuizView = copy(players = players.map { it.copy(score = it.score - it.lastPoints) })

    fun left(now: Long): Long = (endsAt - (pausedAt ?: now)).coerceAtLeast(0)

    val ranking: List<QuizPlayer> get() = players.sortedByDescending { it.score }

    fun teamScore(team: Int): Int {
        val own = players.filter { it.team == team }
        // The average, so a team with more people has no advantage.
        return if (own.isEmpty()) 0 else own.sumOf { it.score } / own.size
    }
}

/** The rules, without any screen or network. Every call may come from another thread. */
internal class QuizGame(
    private val now: () -> Long = System::currentTimeMillis,
    private val random: Random = Random.Default,
    private val questions: List<QuizQuestion> = QuizQuestions.all,
    /** Questions this device has already asked, also on other evenings, oldest first. */
    seen: List<String> = emptyList(),
    private val onSeen: (List<String>) -> Unit = {},
    private val onChange: (QuizView) -> Unit = {},
) {
    var view = QuizView()
        private set
    private var deck: List<QuizQuestion> = emptyList()
    private val used = LinkedHashSet(seen)

    private var chosenLeader: String? = null

    private fun set(next: QuizView) {
        // The leader's phone is gone: the next one takes over until it is back.
        val leader = next.players.firstOrNull { it.id == chosenLeader && !it.away } ?: next.players.firstOrNull { !it.away } ?: next.players.firstOrNull()
        view = next.copy(leader = leader?.id)
        if (next.players.none { it.id == chosenLeader }) chosenLeader = leader?.id
        onChange(view)
    }

    @Synchronized
    fun lead(id: String) {
        if (view.players.none { it.id == id }) return
        chosenLeader = id
        set(view)
    }

    private var pausedByHand = false

    /** [by]: the player whose phone asked for it. */
    @Synchronized
    fun pause(by: String? = null) {
        if (!view.playing) return
        pausedByHand = true
        set(view.copy(pausedAt = view.pausedAt ?: now(), pausedBy = by, goesOnAt = null))
    }

    /** Goes on in a moment, without whoever is still missing. Asked for a second time: at once. */
    @Synchronized
    fun resume() {
        if (!view.paused) return
        pausedByHand = false
        val counting = view.goesOnAt != null
        set(view.copy(pausedBy = null, goesOnAt = now() + COUNTDOWN_MS, players = view.players.map { it.copy(out = it.away) }))
        if (counting) goOn()
    }

    /** From where it stood: everyone has exactly the time that was left. */
    private fun goOn() {
        val since = view.pausedAt ?: return
        set(view.copy(pausedAt = null, goesOnAt = null, endsAt = view.endsAt + (now() - since)))
        if (view.phase == QuizPhase.QUESTION && everyoneAnswered()) reveal()
    }

    private fun everyoneAnswered() = view.players.any { it.choice != null } && view.players.all { it.choice != null || it.out }

    /**
     * The player's id, or null when the name is empty or the room is full. [key] is the phone's own
     * lasting id: the same phone always gets its own place back. A phone that forgot its id gets the
     * place back by the name, once that place's phone is gone.
     */
    @Synchronized
    fun join(name: String, key: String = "", avatar: String = ""): String? {
        val clean = name.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)
        if (clean.isEmpty()) return null
        val id = key.takeIf { Key.matches(it) } ?: (1..20).map { ID_CHARS[java.security.SecureRandom().nextInt(ID_CHARS.length)] }.joinToString("")
        removed -= id
        fun unique(others: List<QuizPlayer>): String {
            var unique = clean
            var n = 2
            while (others.any { it.name.equals(unique, ignoreCase = true) }) unique = "${clean.take(MAX_NAME - 2)} ${n++}"
            return unique
        }
        if (view.players.any { it.id == id }) {
            set(view.copy(players = view.players.map { p -> if (p.id == id) p.copy(name = unique(view.players.filter { it.id != id })) else p }))
            seen(id)
            return id
        }
        val left = view.players.firstOrNull { it.name.equals(clean, ignoreCase = true) && gone(it.id) }
        if (left != null) {
            lastSeen -= left.id
            if (chosenLeader == left.id) chosenLeader = id
            set(view.copy(players = view.players.map { if (it.id == left.id) it.copy(id = id, away = false, out = false) else it }))
            seen(id, key)
            return id
        }
        if (view.players.size >= MAX_PLAYERS) return null
        val team = if (view.players.count { it.team == 0 } <= view.players.count { it.team == 1 }) 0 else 1
        val free = AVATARS.filter { a -> view.players.none { it.avatar == a } }
        set(view.copy(players = view.players + QuizPlayer(id, unique(view.players), team, avatar = avatar.takeIf { it in free } ?: free.firstOrNull() ?: AVATARS[0])))
        seen(id, key)
        return id
    }

    /** When each phone last asked; whoever plays on the host's own screen is never in here. */
    private val lastSeen = HashMap<String, Long>()
    private val removed = HashSet<String>()

    @Synchronized
    fun seen(id: String, key: String = id) {
        if (key.isNotEmpty()) lastSeen[id] = now()
    }

    /** The phone was put away or its page closed: no need to wait until it has been silent for a while. */
    @Synchronized
    fun away(id: String) {
        if (id in lastSeen) lastSeen[id] = now() - AWAY_MS - 1
        tick()
    }

    /** Someone stops for good; the others play on, the points stay in the ranking. */
    @Synchronized
    fun leave(id: String) {
        if (view.players.none { it.id == id }) return
        if (!view.playing) return remove(id).also { removed -= id }
        lastSeen[id] = now() - AWAY_MS - 1
        set(view.copy(players = view.players.map { if (it.id == id) it.copy(away = true, out = true) else it }))
        if (!view.paused && view.phase == QuizPhase.QUESTION && everyoneAnswered()) reveal()
    }

    private fun gone(id: String): Boolean = lastSeen[id]?.let { now() - it > AWAY_MS } == true

    /** Taken out by the host: that phone does not come back by itself. */
    @Synchronized
    fun wasRemoved(id: String): Boolean = id in removed

    @Synchronized
    fun remove(id: String) {
        removed += id
        lastSeen -= id
        set(view.copy(players = view.players.filterNot { it.id == id }))
    }

    @Synchronized
    fun changeTeam(id: String) = set(view.copy(players = view.players.map { if (it.id == id) it.copy(team = 1 - it.team) else it }))

    @Synchronized
    fun change(settings: QuizSettings) {
        if (view.phase == QuizPhase.LOBBY) set(view.copy(settings = settings))
    }

    @Synchronized
    fun start() {
        if (view.players.isEmpty() || (view.phase != QuizPhase.LOBBY && view.phase != QuizPhase.END)) return
        val wanted = view.settings
        val inCategory = questions.filter { wanted.categories.isEmpty() || it.category in wanted.categories }
        val exact = inCategory.filter { wanted.level == 0 || it.level == wanted.level }
        // Too few of that level in the chosen categories: the nearest ones fill up.
        val fitting = if (exact.size >= wanted.rounds) exact else inCategory
        // Questions already asked come back only when there are no others left.
        if (fitting.count { mark(it) !in used } < wanted.rounds) used.removeAll(fitting.map(::mark).toSet())
        val open = fitting.filter { mark(it) !in used }.shuffled(random)
            .sortedBy { if (wanted.level == 0) 0 else kotlin.math.abs(it.level - wanted.level) }
        deck = varied(open, wanted.rounds).shuffled(random)
        set(view.copy(players = view.players.map { it.copy(score = 0, lastPoints = 0, right = 0, streak = 0, choice = null, away = gone(it.id), out = gone(it.id)) }))
        ask(0)
    }

    private fun ask(index: Int) {
        val q = deck[index]
        used += mark(q)
        onSeen(used.toList())
        val choices = (q.wrong + q.right).shuffled(random)
        set(
            view.copy(
                phase = QuizPhase.READY, double = deck.size > 1 && index == deck.lastIndex, round = index, question = q.text, category = q.category, choices = choices, rightChoice = null, remarks = emptyMap(),
                endsAt = now() + READY_MS, players = view.players.map { it.copy(choice = null, lastPoints = 0) },
            ),
        )
    }

    /** Takes questions of different kinds first, and a second one of a kind only when nothing else is left. */
    private fun varied(open: List<QuizQuestion>, count: Int): List<QuizQuestion> {
        val times = HashMap<String, Int>()
        return open.map { q ->
            val family = q.family.ifEmpty { return@map 0 to q }
            val turn = times.merge(q.category + family, 1, Int::plus)!! - 1
            turn to q
        }.sortedBy { it.first }.map { it.second }.take(count)
    }

    /** Short, so that many fit into the app's memory. */
    private fun mark(q: QuizQuestion) = Integer.toHexString(q.text.hashCode())

    /** The announcement is over: the answers appear and the clock runs. */
    private fun open() = set(view.copy(phase = QuizPhase.QUESTION, endsAt = now() + view.settings.seconds * 1000L))

    /** The game in a few sentences, for the phones while everyone waits. */
    val rules: List<String> get() = listOf(
        "Die Frage steht auf dem großen Bildschirm, am Handy tippst du die Antwort an.",
        "Du hast ${view.settings.seconds} Sekunden. Je schneller du richtig liegst, desto mehr Punkte.",
        "Mehrere Richtige in Folge bringen Bonus, die letzte Frage zählt doppelt.",
    ) + if (view.settings.teams) listOf("Im Team zählt der Schnitt aller Punkte.") else emptyList()

    /** What comes after this question. */
    @get:Synchronized
    val upNext: String get() {
        val next = deck.getOrNull(view.round + 1) ?: return "Gleich kommt die Siegerehrung."
        return if (view.round + 1 == deck.lastIndex) "Als Nächstes: die letzte Frage. Sie zählt doppelt!" else "Als Nächstes: ${next.category}"
    }

    val rounds: Int get() = if (deck.isEmpty()) view.settings.rounds else deck.size

    /** The first answer counts. */
    @Synchronized
    fun answer(id: String, round: Int, choice: Int): Boolean {
        val v = view
        if (v.paused || v.phase != QuizPhase.QUESTION || v.round != round || choice !in v.choices.indices || now() > v.endsAt) return false
        val player = v.players.firstOrNull { it.id == id } ?: return false
        if (player.choice != null) return false
        val correct = v.choices[choice] == deck[v.round].right
        val left = (v.endsAt - now()).coerceAtLeast(0) / (v.settings.seconds * 1000.0)
        val streak = if (correct) player.streak + 1 else 0
        // From the second right answer in a row on there is something on top.
        val bonus = ((streak - 1).coerceIn(0, 3)) * 100
        val points = if (correct) (500 + (500 * left).toInt() + bonus) * (if (v.double) 2 else 1) else 0
        set(
            v.copy(
                players = v.players.map {
                    if (it.id != id) it else it.copy(choice = choice, streak = streak, lastPoints = points, score = it.score + points, right = it.right + if (correct) 1 else 0)
                },
            ),
        )
        if (everyoneAnswered()) reveal()
        return true
    }

    private val writer = QuizMaster()

    private fun reveal() {
        val over = view.copy(
            // Who did not answer loses the streak.
            players = view.players.map { if (it.choice == null) it.copy(streak = 0) else it },
            phase = QuizPhase.REVEAL, rightChoice = view.choices.indexOf(deck[view.round].right),
        )
        val told = over.copy(remarks = over.settings.tone?.let { writer.remarks(over, it) }.orEmpty())
        set(told.copy(endsAt = now() + told.revealMs))
    }

    /** Called a few times a second. */
    @Synchronized
    fun tick() {
        if (view.players.any { it.away != gone(it.id) }) {
            set(view.copy(players = view.players.map { val gone = gone(it.id); it.copy(away = gone, out = it.out && gone) }))
        }
        // Fair for everyone: when a phone drops out, the game stands still until it is back.
        if (view.playing && !view.paused && view.missing.isNotEmpty()) set(view.copy(pausedAt = now()))
        if (view.paused) {
            val goesOn = view.goesOnAt
            when {
                pausedByHand -> Unit
                view.missing.isNotEmpty() -> if (goesOn != null) set(view.copy(goesOnAt = null))
                goesOn == null -> set(view.copy(goesOnAt = now() + COUNTDOWN_MS))
                now() >= goesOn -> goOn()
            }
            return
        }
        if (now() < view.endsAt) return
        when (view.phase) {
            QuizPhase.READY -> open()
            QuizPhase.QUESTION -> reveal()
            QuizPhase.REVEAL -> next()
            else -> Unit
        }
    }

    /** Skips the wait. */
    @Synchronized
    fun next() {
        if (view.paused) return resume()
        when (view.phase) {
            QuizPhase.READY -> open()
            QuizPhase.QUESTION -> reveal()
            QuizPhase.REVEAL -> if (view.round + 1 < deck.size) ask(view.round + 1) else set(view.copy(phase = QuizPhase.END))
            else -> Unit
        }
    }

    /** Ends the round early; the points so far decide. */
    @Synchronized
    fun finish() {
        if (!view.playing) return
        pausedByHand = false
        set(view.copy(phase = QuizPhase.END, pausedAt = null, pausedBy = null, goesOnAt = null))
    }

    /** Back to the lobby with the same people. */
    @Synchronized
    fun lobby() {
        pausedByHand = false
        set(QuizView(settings = view.settings, players = view.players.map { it.copy(score = 0, lastPoints = 0, right = 0, streak = 0, choice = null, out = false) }))
    }

    companion object {
        const val MAX_PLAYERS = 16
        const val MAX_NAME = 14
        const val REVEAL_MS = 7_000L
        const val REVEAL_LONG_MS = 11_000L
        const val READY_MS = 3_200L
        val AVATARS = listOf("🧛", "🦊", "🐼", "🦁", "🐸", "🐙", "🦄", "🐵", "🐯", "🐧", "🦉", "🐲", "🐨", "🐷", "🐰", "🐺", "🐻")
        const val AWAY_MS = 4_000L
        const val COUNTDOWN_MS = 3_000L
        private val Key = Regex("[a-z0-9]{16,40}")
        private const val ID_CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
    }
}
