package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class QuizPhase { LOBBY, READY, QUESTION, REVEAL, BOMB, FINALE, END }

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
    /** Play for so many minutes instead of a number of questions; 0: by questions. */
    val minutes: Int = 0,
    /** Every fifth question is a number to guess. */
    val estimates: Boolean = false,
    /** The bomb is thrown around every few questions, not only by surprise. */
    val bomb: Boolean = false,
    /** After the last question everybody goes into Alucard's castle. */
    val finale: Boolean = false,
    /** Special rounds come by chance, without anyone choosing them. */
    val surprises: Boolean = false,
    /** Alucard plays along; null: whenever somebody is alone. */
    val bot: Boolean? = false,
)

/** What can happen in the middle of an ordinary game. */
internal enum class QuizSpecial(val text: String) {
    DOUBLE("✨ Sonderrunde: doppelte Punkte!"),
    FAST("⚡ Blitzfrage: nur halb so viel Zeit!"),
    /** A number to guess says itself what it is, and the bomb is a game of its own before the question. */
    ESTIMATE(""),
    BOMB(""),
}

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
    /** The number this player guessed. */
    val guess: Long? = null,
    /** What the bomb took away. */
    val lost: Int = 0,
    /** The points before the finale; only they count for the board. */
    val before: Int? = null,
    /** Gone, and the others play on without waiting. */
    val out: Boolean = false,
    /** Played by the app itself. */
    val bot: Boolean = false,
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
    val special: QuizSpecial? = null,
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
    /** This question asks for a number; there is nothing to choose from. */
    val estimate: QuizEstimate? = null,
    /** When the playing time is over; the question after that is the last. */
    val playUntil: Long = 0L,
    /** Played to its end and not stopped before. */
    val complete: Boolean = false,
    val hot: HotBomb? = null,
    val castle: Castle? = null,
) {
    /** How long this question may take. */
    val millis: Long get() = settings.seconds * 1000L / if (special == QuizSpecial.FAST) 2 else 1
    /** How often the points of this question count. */
    val times: Int get() = if (double || special == QuizSpecial.DOUBLE) 2 else 1

    /** Time left to play, when it goes by time. */
    fun playLeft(now: Long): Long = (playUntil - (pausedAt ?: now)).coerceAtLeast(0)

    /** Several people, and every single one was wrong. */
    val nobodyKnew: Boolean get() = rightChoice != null && players.count { !it.out } > 1 && players.none { !it.out && it.choice == rightChoice }
    /** How long the answer stays; longer when everyone has something to read. */
    val revealMs: Long get() = if (nobodyKnew && remarks.isNotEmpty()) QuizGame.REVEAL_LONG_MS else QuizGame.REVEAL_MS

    val paused: Boolean get() = pausedAt != null
    val playing: Boolean get() = phase == QuizPhase.READY || phase == QuizPhase.QUESTION || phase == QuizPhase.REVEAL || phase == QuizPhase.BOMB || phase == QuizPhase.FINALE
    /** There is a finale to come: it takes company. */
    val finaleAhead: Boolean get() = settings.finale && players.count { !it.out } > 1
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
    private val estimates: List<QuizEstimate> = QuizEstimates.all,
    /** How long an answer given in time may still be on its way when the clock has run out. */
    private val grace: Long = 0,
    private val onChange: (QuizView) -> Unit = {},
) {
    var view = QuizView()
        private set
    private var deck: List<QuizQuestion> = emptyList()
    private val used = LinkedHashSet(seen)

    private var chosenLeader: String? = null

    private fun set(wanted: QuizView) {
        val next = if (wanted.phase == QuizPhase.LOBBY) wanted.withBot() else wanted
        // The leader's phone is gone: the next one takes over until it is back.
        val people = next.players.filter { !it.bot }
        val leader = people.firstOrNull { it.id == chosenLeader && !it.away } ?: people.firstOrNull { !it.away } ?: people.firstOrNull()
        view = next.copy(leader = leader?.id)
        if (next.players.none { it.id == chosenLeader }) chosenLeader = leader?.id
        onChange(view)
    }

    /** Alucard takes his place or leaves it, as the settings say. */
    private fun QuizView.withBot(): QuizView {
        val people = players.filter { !it.bot }
        val wanted = people.isNotEmpty() && (settings.bot ?: (people.size == 1))
        if (wanted == players.any { it.bot }) return this
        if (!wanted) return copy(players = people)
        val team = if (people.count { it.team == 0 } <= people.count { it.team == 1 }) 0 else 1
        return copy(players = people + BOT.copy(team = team))
    }

    private var botAt = 0L

    /** He thinks for a while and knows a lot, but not everything. */
    private fun botMove() {
        val bot = view.players.firstOrNull { it.bot && it.choice == null && !it.out } ?: return
        // Nobody waits for him.
        if (view.players.all { it.bot || it.choice != null || it.out }) botAt = minOf(botAt, now() + 600)
        if (now() < botAt || now() > view.endsAt) return
        val number = view.estimate
        if (number != null) {
            val off = (random.nextDouble() + random.nextDouble() - 1) * 0.6
            // A year is guessed in years, everything else in parts of the number.
            val guess = if (number.unit.isEmpty()) number.number + (off * 60).toLong() else (number.number * (1 + off)).toLong()
            guess(bot.id, view.round, guess.coerceIn(0, MAX_GUESS))
        } else {
            val right = view.choices.indexOf(deck[view.round].right)
            val knows = random.nextDouble() < when (deck[view.round].level) { 1 -> 0.8; 2 -> 0.6; else -> 0.42 }
            answer(bot.id, view.round, if (knows) right else (right + 1 + random.nextInt(3)) % 4)
        }
    }

    @Synchronized
    fun lead(id: String) {
        if (view.players.none { it.id == id && !it.bot }) return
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
        botAt += now() - since
        set(view.copy(pausedAt = null, goesOnAt = null, endsAt = view.endsAt + (now() - since), playUntil = view.playUntil + (now() - since), hot = view.hot?.let { it.copy(lockedUntil = it.lockedUntil + (now() - since)) }))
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
            val others = view.players.filter { it.id != id }
            val free = avatar in AVATARS && others.none { it.avatar == avatar }
            set(view.copy(players = view.players.map { p -> if (p.id == id) p.copy(name = unique(others), avatar = if (free) avatar else p.avatar) else p }))
            seen(id)
            return id
        }
        val left = view.players.firstOrNull { it.name.equals(clean, ignoreCase = true) && gone(it.id) && !it.bot }
        if (left != null) {
            lastSeen -= left.id
            if (chosenLeader == left.id) chosenLeader = id
            set(view.copy(players = view.players.map { if (it.id == left.id) it.copy(id = id, away = false, out = false) else it }))
            seen(id, key)
            return id
        }
        if (view.players.count { !it.bot } >= MAX_PLAYERS) return null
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
        // Alucard does not play on alone.
        if (view.players.none { !it.bot && !it.out }) return finish()
        if (!view.paused && view.phase == QuizPhase.QUESTION && everyoneAnswered()) reveal()
    }

    private fun gone(id: String): Boolean = lastSeen[id]?.let { now() - it > AWAY_MS } == true

    /** Taken out by the host: that phone does not come back by itself. */
    @Synchronized
    fun wasRemoved(id: String): Boolean = id in removed

    @Synchronized
    fun remove(id: String) {
        if (id == BOT.id) return change(view.settings.copy(bot = false))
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
        view = view.withBot()
        val wanted = view.settings
        val inCategory = questions.filter { wanted.categories.isEmpty() || it.category in wanted.categories }
        val exact = inCategory.filter { wanted.level == 0 || it.level == wanted.level }
        // By time nobody knows how many it will be: enough for the fastest.
        val count = if (wanted.minutes > 0) minOf(wanted.minutes * PER_MINUTE, inCategory.size) else wanted.rounds
        // Too few of that level in the chosen categories: the nearest ones fill up.
        val fitting = if (exact.size >= count) exact else inCategory
        // Questions already asked come back only when there are no others left.
        if (fitting.count { mark(it) !in used } < count) used.removeAll(fitting.map(::mark).toSet())
        val open = fitting.filter { mark(it) !in used }.shuffled(random)
            .sortedBy { if (wanted.level == 0) 0 else kotlin.math.abs(it.level - wanted.level) }
        deck = varied(open, count).shuffled(random)
        specials = if (wanted.surprises) surprises(deck.size) else emptyMap()
        val fresh = if (wanted.estimates || wanted.surprises) freshEstimates().iterator() else emptyList<QuizEstimate>().iterator()
        guesses = deck.indices.filter { wanted.estimates && (it + 1) % ESTIMATE_EVERY == 0 || specials[it] == QuizSpecial.ESTIMATE }
            .mapNotNull { index -> if (fresh.hasNext()) index to fresh.next() else null }.toMap()
        set(view.copy(players = view.players.map { it.copy(score = 0, lastPoints = 0, right = 0, streak = 0, choice = null, guess = null, lost = 0, away = gone(it.id), out = gone(it.id), before = null) }, playUntil = now() + wanted.minutes * 60_000L, complete = false, hot = null, castle = null))
        ask(0)
    }

    /** The numbers to guess, by their place in the round. */
    private var guesses: Map<Int, QuizEstimate> = emptyMap()
    private var specials: Map<Int, QuizSpecial> = emptyMap()

    /** Every few questions one of a kind; each kind comes once before one comes again. The first and the last stay as they are. */
    private fun surprises(count: Int): Map<Int, QuizSpecial> = buildMap {
        var bag = emptyList<QuizSpecial>()
        var index = 1 + random.nextInt(2)
        while (index < count - 1) {
            if (bag.isEmpty()) bag = QuizSpecial.entries.shuffled(random)
            put(index, bag.first())
            bag = bag.drop(1)
            index += 2 + random.nextInt(3)
        }
    }

    private fun freshEstimates(): List<QuizEstimate> {
        fun mark(e: QuizEstimate) = Integer.toHexString(e.text.hashCode())
        if (estimates.count { mark(it) !in used } < ESTIMATES_WANTED) used.removeAll(estimates.map(::mark).toSet())
        return estimates.filter { mark(it) !in used }.shuffled(random)
    }

    /** By time: the time is up, so this one is the last. */
    private fun isLast(index: Int): Boolean =
        index == deck.lastIndex && deck.size > 1 || view.settings.minutes > 0 && index > 0 && now() >= view.playUntil

    private fun ask(index: Int) {
        val last = isLast(index)
        val number = if (last) null else guesses[index]
        val q = deck[index]
        used += if (number != null) Integer.toHexString(number.text.hashCode()) else mark(q)
        onSeen(used.toList())
        val choices = if (number != null) emptyList() else (q.wrong + q.right).shuffled(random)
        val special = if (last || number != null) null else specials[index]?.takeIf { it != QuizSpecial.BOMB }
        set(
            view.copy(
                phase = QuizPhase.READY, double = last, special = special, round = index, question = number?.text ?: q.text, category = if (number != null) ESTIMATE_TITLE else q.category,
                choices = choices, estimate = number, rightChoice = null, remarks = emptyMap(), hot = null,
                endsAt = now() + READY_MS, players = view.players.map { it.copy(choice = null, guess = null, lastPoints = 0, lost = 0) },
            ),
        )
    }

    /* ---- the bomb: whoever has it solves a quick task and throws it to somebody else, until it blows up */

    private fun bombBefore(index: Int): Boolean =
        view.players.count { !it.out } > 1 && !isLast(index) && (specials[index] == QuizSpecial.BOMB || view.settings.bomb && index % BOMB_EVERY == 0)

    private fun light() {
        val who = view.players.filter { !it.out }
        set(
            view.copy(
                phase = QuizPhase.BOMB, special = null, estimate = null, rightChoice = null, remarks = emptyMap(), endsAt = now() + HOT_INTRO_MS,
                hot = HotBomb(holder = who[random.nextInt(who.size)].id, task = HotTasks.next(random)),
                players = view.players.map { it.copy(choice = null, guess = null, lastPoints = 0, lost = 0) },
            ),
        )
    }

    private fun hotStep() {
        val hot = view.hot ?: return
        when (hot.stage) {
            // Nobody is told how long the fuse is.
            HotStage.INTRO -> {
                botAt = now() + 1_500 + random.nextLong(1_500)
                set(view.copy(endsAt = now() + FUSE_MS + random.nextLong(FUSE_MS) + 1_000L * view.players.count { !it.out }, hot = hot.copy(stage = HotStage.RUN)))
            }
            HotStage.RUN -> {
                val lost = minOf(BOMB, view.players.first { it.id == hot.holder }.score)
                set(
                    view.copy(
                        endsAt = now() + BOOM_MS, hot = hot.copy(stage = HotStage.BOOM, lost = lost),
                        players = view.players.map {
                            if (it.id == hot.holder) it.copy(score = it.score - lost, lastPoints = -lost, lost = lost)
                            else if (it.out) it else it.copy(score = it.score + SURVIVED, lastPoints = SURVIVED)
                        },
                    ),
                )
            }
            HotStage.BOOM -> ask(view.round + 1)
        }
    }

    /** The holder's tap: an answer to the task, or the one who gets the bomb. */
    @Synchronized
    fun hot(id: String, turn: Int, choice: Int): Boolean {
        val hot = view.hot ?: return false
        if (view.paused || view.phase != QuizPhase.BOMB || hot.stage != HotStage.RUN || hot.holder != id || hot.turn != turn || now() < hot.lockedUntil || now() >= view.endsAt) return false
        if (!hot.solved) {
            if (choice !in hot.task.choices.indices) return false
            val right = choice == hot.task.right
            set(view.copy(hot = hot.copy(turn = turn + 1, solved = right, task = if (right) hot.task else HotTasks.next(random), lockedUntil = if (right) 0 else now() + LOCKED_MS)))
            return true
        }
        return throwTo(hot.targets(view.players).getOrNull(choice)?.id ?: return false)
    }

    private fun throwTo(id: String): Boolean {
        val hot = view.hot ?: return false
        botAt = now() + 1_200 + random.nextLong(2_200)
        set(view.copy(hot = hot.copy(holder = id, from = hot.holder, task = HotTasks.next(random), solved = false, turn = hot.turn + 1, lockedUntil = 0, passes = hot.passes + 1)))
        return true
    }

    private fun hotTick() {
        val hot = view.hot ?: return
        val holder = view.players.firstOrNull { it.id == hot.holder }
        val others = view.players.filter { !it.out && it.id != hot.holder }
        if (hot.stage == HotStage.BOOM) return
        // Somebody left, and there is nobody to throw it to: on with the questions.
        if (others.isEmpty()) return ask(view.round + 1)
        if (holder == null || holder.out) throwTo(others[random.nextInt(others.size)].id)
        else if (holder.bot && hot.stage == HotStage.RUN && now() >= botAt) {
            if (hot.solved) hot(holder.id, hot.turn, random.nextInt(hot.targets(view.players).size))
            else {
                botAt = now() + 500 + random.nextLong(700)
                hot(holder.id, hot.turn, hot.task.right)
            }
        }
    }

    /* ---- the finale: Alucard's castle */

    private fun enterCastle() {
        val people = view.players.filter { !it.out }
        val top = view.players.maxOf { it.score }
        set(
            view.copy(
                phase = QuizPhase.FINALE, double = false, special = null, estimate = null, rightChoice = null, remarks = emptyMap(), endsAt = now() + CASTLE_INTRO_MS,
                // Big enough that everybody can still win.
                castle = Castle(unit = (top / 12 / 50 * 50).coerceAtLeast(100), inside = people.map { it.id }.toSet()),
                players = view.players.map { it.copy(choice = null, guess = null, lastPoints = 0, lost = 0, before = it.score) },
            ),
        )
    }

    /** true: deeper into the castle; false: out with the loot. */
    @Synchronized
    fun castle(id: String, room: Int, deeper: Boolean): Boolean {
        val castle = view.castle ?: return false
        if (view.paused || view.phase != QuizPhase.FINALE || castle.stage != CastleStage.CHOOSE || castle.room != room || id !in castle.inside || id in castle.choice) return false
        set(view.copy(castle = castle.copy(choice = castle.choice + (id to deeper))))
        if (everyoneChose()) castleStep()
        return true
    }

    private fun everyoneChose(): Boolean = view.castle?.let { c -> view.players.all { it.id !in c.inside || it.out || it.id in c.choice } } == true

    private fun castleTick() {
        val castle = view.castle ?: return
        if (castle.stage != CastleStage.CHOOSE) return
        val bot = view.players.firstOrNull { it.bot && it.id in castle.inside && it.id !in castle.choice }
        // He knows his way around, but he is greedy.
        if (bot != null && now() >= botAt) castle(bot.id, castle.room, random.nextInt(100) > 12 * castle.room)
        else if (everyoneChose()) castleStep()
    }

    private fun castleStep() {
        val castle = view.castle ?: return
        when (castle.stage) {
            CastleStage.INTRO -> openRoom()
            CastleStage.SHOW -> if (castle.inside.isEmpty() || castle.room >= Castle.ROOMS) castleOver() else {
                botAt = now() + 1_500 + random.nextLong(3_000)
                set(view.copy(endsAt = now() + CHOOSE_MS, castle = castle.copy(stage = CastleStage.CHOOSE, choice = emptyMap(), left = emptySet())))
            }
            CastleStage.CHOOSE -> {
                // Whoever says nothing would rather be safe.
                val leaving = castle.inside.filter { castle.choice[it] != true }.toSet()
                bank(leaving)
                if (view.castle?.inside.isNullOrEmpty()) castleOver() else openRoom()
            }
            CastleStage.DONE -> set(view.copy(phase = QuizPhase.END, complete = true, castle = null))
        }
    }

    /** The loot of those who got out is theirs. */
    private fun bank(who: Set<String>) {
        val castle = view.castle ?: return
        view = view.copy(
            players = view.players.map { if (it.id in who) it.copy(score = it.score + (castle.loot[it.id] ?: 0)) else it },
            castle = castle.copy(inside = castle.inside - who, loot = castle.loot - who, left = who),
        )
    }

    private fun openRoom() {
        val before = view.castle ?: return
        val room = before.room + 1
        val inside = before.inside
        val names = view.players.associate { it.id to it.name }
        val worst = view.players.filter { it.id in inside }.minByOrNull { it.score }
        val best = view.players.filter { !it.out }.maxByOrNull { it.score }
        val find = when {
            random.nextInt(100) < Castle.DANGER[room] -> CastleFind.ALUCARD
            room >= Castle.ROOMS -> CastleFind.CHAMBER
            room >= MIRROR_FROM && worst != null && best != null && best.score > worst.score && random.nextInt(100) < 22 -> CastleFind.MIRROR
            room >= 3 && random.nextInt(100) < 18 -> CastleFind.MOON
            else -> CastleFind.TREASURE
        }
        val castle = before.copy(stage = CastleStage.SHOW, room = room, found = before.found + find, choice = emptyMap())
        val worth = castle.worth(room)
        val next = when (find) {
            CastleFind.TREASURE, CastleFind.CHAMBER -> view.copy(
                castle = castle.copy(
                    loot = inside.associateWith { (castle.loot[it] ?: 0) + worth },
                    text = if (find == CastleFind.CHAMBER) "Die Schatzkammer! Jeder hier drin bekommt $worth Punkte dazu." else "Gold! Jeder hier drin steckt $worth Punkte ein.",
                ),
            )
            CastleFind.MOON -> view.copy(castle = castle.copy(loot = castle.loot.mapValues { it.value * 2 }, text = "Der Mond scheint herein: Die ganze Beute verdoppelt sich!"))
            CastleFind.MIRROR -> view.copy(
                castle = castle.copy(text = "Der Zauberspiegel stellt alles auf den Kopf: ${names[worst!!.id]} und ${names[best!!.id]} tauschen ihre Punkte!"),
                players = view.players.map { if (it.id == worst.id) it.copy(score = best.score) else if (it.id == best.id) it.copy(score = worst.score) else it },
            )
            CastleFind.ALUCARD -> view.copy(
                castle = castle.copy(inside = emptySet(), loot = emptyMap(), text = "Alucard ist wach! Die Beute ist weg, und jeder hier drin verliert noch ein Fünftel seiner Punkte."),
                players = view.players.map { if (it.id in inside) it.copy(score = it.score - it.score / 5) else it },
            )
        }
        set(next.copy(endsAt = now() + SHOW_MS))
    }

    private fun castleOver() {
        view.castle?.let { bank(it.inside) }
        val castle = view.castle ?: return
        val gain = view.players.associate { it.id to it.score - (it.before ?: it.score) }
        set(view.copy(endsAt = now() + DONE_MS, players = view.players.map { it.copy(lastPoints = gain.getValue(it.id)) }, castle = castle.copy(stage = CastleStage.DONE, gain = gain)))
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
    private fun open() {
        val time = view.millis
        botAt = now() + 2_500 + random.nextLong(time / 2)
        set(view.copy(phase = QuizPhase.QUESTION, endsAt = now() + time))
    }

    /** How much time a player had left. [took]: what the own phone measured, so a slow Wi-Fi costs nobody points; null when it was too late. */
    private fun timeLeft(took: Long?): Long? {
        val time = view.millis
        val passed = now() - (view.endsAt - time)
        val used = took?.coerceIn((passed - MAX_DELAY).coerceAtLeast(0), passed) ?: passed
        return (time - used).takeIf { it >= 0 }
    }

    /** Everything is on the phones, there is no big screen. */
    var handheld = false

    /** The game in a few sentences, for the phones while everyone waits. */
    val rules: List<String> get() = listOf(
        if (handheld) "Frage und Antworten stehen auf jedem Handy. Tipp die richtige an." else "Die Frage steht auf dem großen Bildschirm, am Handy tippst du die Antwort an.",
        "Du hast ${view.settings.seconds} Sekunden. Je schneller du richtig liegst, desto mehr Punkte.",
        "Mehrere Richtige in Folge bringen Bonus, die letzte Frage zählt doppelt.",
    ) + listOfNotNull(
        "Gespielt wird ${view.settings.minutes} Minuten. Die besten zehn kommen auf die Bestenliste.".takeIf { QuizBoard.counts(view.settings) },
        "Bei Schätzfragen tippst du eine Zahl ein. Wer am nächsten dran ist, bekommt am meisten.".takeIf { view.settings.estimates || view.settings.surprises },
        "💣 Kommt die Bombe: schnell die kleine Aufgabe lösen und sie jemandem zuwerfen. Bei wem sie hochgeht, der verliert $BOMB Punkte.".takeIf { view.settings.bomb || view.settings.surprises },
        "Zwischendurch kommen Sonderrunden: doppelte Punkte, Blitzfragen und mehr. Wann, weiß keiner.".takeIf { view.settings.surprises },
        "🏰 Zum Schluss geht es in Alucards Schloss. Dort kann noch jeder gewinnen, und jeder alles verlieren.".takeIf { view.settings.finale },
        "Im Team zählt der Schnitt aller Punkte.".takeIf { view.settings.teams },
    )

    val castleRules: List<String> get() = listOf(
        "Ihr geht alle zusammen hinein. In jedem Raum liegt mehr Gold als im letzten.",
        "Nach jedem Raum entscheidest du geheim: raus mit der Beute oder tiefer hinein.",
        "Wacht Alucard auf, ist die Beute weg, und ein Fünftel der Punkte dazu. Je tiefer, desto eher.",
        "Und irgendwo hängt ein Spiegel, der alles auf den Kopf stellt …",
    )

    /** What comes after this question. */
    @get:Synchronized
    val upNext: String get() {
        val next = deck.getOrNull(view.round + 1).takeIf { !overAfterThis } ?: return if (view.finaleAhead) "Gleich beginnt das Finale: Alucards Schloss! 🏰" else "Gleich kommt die Siegerehrung."
        return if (isLast(view.round + 1)) "Als Nächstes: die letzte Frage. Sie zählt doppelt!"
        else "Als Nächstes: ${if (view.settings.bomb && bombBefore(view.round + 1)) "die Bombe! 💣" else if (view.round + 1 in guesses) ESTIMATE_TITLE else if (specials[view.round + 1] != null) "eine Sonderrunde 👀" else next.category}"
    }

    private val overAfterThis: Boolean get() = view.double || view.round + 1 >= deck.size

    /** 0 when it goes by time: nobody knows how many it will be. */
    val rounds: Int get() = if (view.settings.minutes > 0) 0 else if (deck.isEmpty()) view.settings.rounds else deck.size

    /** The first answer counts. */
    @Synchronized
    fun answer(id: String, round: Int, choice: Int, took: Long? = null): Boolean {
        val v = view
        if (v.paused || v.phase != QuizPhase.QUESTION || v.round != round || choice !in v.choices.indices) return false
        val time = timeLeft(took) ?: return false
        val player = v.players.firstOrNull { it.id == id } ?: return false
        if (player.choice != null) return false
        val correct = v.choices[choice] == deck[v.round].right
        val left = time / v.millis.toDouble()
        val streak = if (correct) player.streak + 1 else 0
        // From the second right answer in a row on there is something on top.
        val bonus = ((streak - 1).coerceIn(0, 3)) * 100
        val points = if (correct) (500 + (500 * left).toInt() + bonus) * v.times else 0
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

    /** A guess counts like an answer; how good it was shows when everyone's is in. */
    @Synchronized
    fun guess(id: String, round: Int, number: Long, took: Long? = null): Boolean {
        val v = view
        if (v.estimate == null || v.paused || v.phase != QuizPhase.QUESTION || v.round != round || number !in 0..MAX_GUESS || timeLeft(took) == null) return false
        val player = v.players.firstOrNull { it.id == id } ?: return false
        if (player.guess != null) return false
        set(v.copy(players = v.players.map { if (it.id == id) it.copy(guess = number, choice = GUESSED) else it }))
        if (everyoneAnswered()) reveal()
        return true
    }

    /** The closest one was "right"; the others get less the further down they are. */
    private fun QuizView.withGuesses(number: Long): QuizView {
        fun off(p: QuizPlayer) = p.guess?.let { kotlin.math.abs(it - number) }
        val order = players.mapNotNull(::off).distinct().sorted()
        return copy(
            rightChoice = CLOSEST,
            players = players.map { p ->
                val far = off(p) ?: return@map p.copy(streak = 0)
                val place = order.indexOf(far)
                val points = GUESS_POINTS.getOrElse(place) { GUESS_POINTS.last() } + if (far == 0L) EXACT else 0
                val won = place == 0
                p.copy(
                    choice = if (won) CLOSEST else GUESSED, lastPoints = points, score = p.score + points,
                    right = p.right + if (won) 1 else 0, streak = if (won) p.streak + 1 else p.streak,
                )
            },
        )
    }

    private val writer = QuizMaster()

    private fun reveal() {
        val number = view.estimate
        val counted = if (number != null) view.withGuesses(number.number) else view.copy(
            // Who did not answer loses the streak.
            players = view.players.map { if (it.choice == null) it.copy(streak = 0) else it },
            rightChoice = view.choices.indexOf(deck[view.round].right),
        )
        val over = counted.copy(phase = QuizPhase.REVEAL)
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
        if (view.phase == QuizPhase.QUESTION) {
            botMove()
            if (view.phase != QuizPhase.QUESTION || now() < view.endsAt + grace) return
        }
        if (view.phase == QuizPhase.BOMB) hotTick()
        if (view.phase == QuizPhase.FINALE) castleTick()
        if (now() < view.endsAt) return
        when (view.phase) {
            QuizPhase.READY -> open()
            QuizPhase.QUESTION -> reveal()
            QuizPhase.BOMB -> hotStep()
            QuizPhase.FINALE -> castleStep()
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
            QuizPhase.REVEAL -> when {
                overAfterThis -> if (view.finaleAhead) enterCastle() else set(view.copy(phase = QuizPhase.END, complete = true))
                bombBefore(view.round + 1) -> light()
                else -> ask(view.round + 1)
            }
            QuizPhase.BOMB -> hotStep()
            QuizPhase.FINALE -> castleStep()
            else -> Unit
        }
    }

    /** Ends the round early; the points so far decide. */
    @Synchronized
    fun finish() {
        if (!view.playing) return
        pausedByHand = false
        set(view.copy(phase = QuizPhase.END, pausedAt = null, pausedBy = null, goesOnAt = null, hot = null, castle = null))
    }

    /** Back to the lobby with the same people. */
    @Synchronized
    fun lobby() {
        pausedByHand = false
        set(QuizView(settings = view.settings, players = view.players.map { it.copy(score = 0, lastPoints = 0, right = 0, streak = 0, choice = null, guess = null, lost = 0, out = false, before = null) }))
    }

    companion object {
        val BOT = QuizPlayer("alucard", "Alucard", 0, avatar = "🧛", bot = true)
        /** More than this no phone is given back for its way through the network. */
        private const val MAX_DELAY = 1_500L
        const val MAX_PLAYERS = 16
        const val MAX_NAME = 14
        const val REVEAL_MS = 7_000L
        const val REVEAL_LONG_MS = 11_000L
        const val READY_MS = 3_200L
        val AVATARS = QuizFaces.all
        const val ESTIMATE_TITLE = "Schätzfrage"
        const val BOMB = 1_000
        const val SURVIVED = 300
        private const val BOMB_EVERY = 3
        const val HOT_INTRO_MS = 6_000L
        /** The fuse burns between one and two of these, and a bit longer with more people. */
        private const val FUSE_MS = 14_000L
        const val LOCKED_MS = 1_200L
        const val BOOM_MS = 6_500L
        const val CASTLE_INTRO_MS = 14_000L
        const val SHOW_MS = 5_500L
        const val CHOOSE_MS = 12_000L
        const val DONE_MS = 9_000L
        private const val MIRROR_FROM = 3
        /** More questions than anyone gets through in a minute. */
        private const val PER_MINUTE = 6
        private const val ESTIMATE_EVERY = 5
        private const val ESTIMATES_WANTED = 8
        const val MAX_GUESS = 999_999_999L
        private val GUESS_POINTS = listOf(1_000, 700, 500, 350, 200, 100)
        private const val EXACT = 300
        /** In place of a chosen answer: the closest guess, and all others. */
        private const val CLOSEST = 0
        private const val GUESSED = 1
        const val AWAY_MS = 4_000L
        const val COUNTDOWN_MS = 3_000L
        private val Key = Regex("[a-z0-9]{16,40}")
        private const val ID_CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
    }
}
