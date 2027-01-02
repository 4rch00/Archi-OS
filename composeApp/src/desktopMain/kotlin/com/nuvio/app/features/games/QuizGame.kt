package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class QuizPhase { LOBBY, EXPLAIN, READY, QUESTION, REVEAL, STEAL, SPRINT, SIDE, BOMB, BUZZ, FINALE, END }

internal data class QuizSettings(
    val rounds: Int = 10,
    val seconds: Int = 20,
    val teams: Boolean = false,
    /** How many teams play against each other, two to four. */
    val teamCount: Int = 2,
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
    /** Halfway through comes a round with the bomb, also without the other surprises. */
    val bomb: Boolean = false,
    /** Again and again a round with the buzzer on the phone. */
    val buzzer: Boolean = false,
    /** Everybody gets two jokers by lot. */
    val jokers: Boolean = false,
    /** A finale after the last question; only tests go without. */
    val finale: Boolean = true,
    /** Every third question is one to match, sort or pick, without a clock. */
    val forms: Boolean = false,
    /** Special rounds come by chance, without anyone choosing them. */
    val surprises: Boolean = false,
    /** How much Alucard knows: 0 little, 1 some, 2 a lot. */
    val botSkill: Int = 0,
    /** Alucard plays along; null: whenever somebody is alone. */
    val bot: Boolean? = false,
)

/** What can happen in the middle of an ordinary game. */
internal enum class QuizSpecial(val text: String) {
    DOUBLE("✨ Sonderrunde: doppelte Punkte!"),
    FAST("⚡ Blitzfrage: nur halb so viel Zeit!"),
    /** Whoever is right first takes points away from somebody. */
    STEAL("🦊 Punkteklau: Der schnellste Richtige bestiehlt jemanden!"),
    /** Whoever is wrong pays; nobody has to answer. */
    RISK("🎲 Zocken oder kneifen: Richtig bringt 1.000, falsch kostet 500!"),
    FIRST("🥇 Nur der Schnellste: 1.200 für den ersten Richtigen, der Rest geht leer aus!"),
    /** The question appears letter by letter. */
    FOG("🌫️ Nebelfrage: Die Frage taucht nur langsam auf. Wer traut sich früh?"),
    /** No knowledge at all: what do the others think? */
    POLL("👥 Wer von euch? Punkte gibt es, wenn du mit der Mehrheit stimmst."),
    /** Somebody does something silly, the others say how it was. */
    STAGE("🎭 Bühne frei: Einer macht sich zum Affen, alle bewerten!"),
    /** The answer that the fewest take. */
    MINORITY("🦄 Gegen den Strom: Punkte gibt es für das, was die wenigsten wählen!"),
    /** The lower half earns twice as much. */
    COMEBACK("🚀 Aufholjagd: Für die hintere Hälfte zählt diese Frage doppelt!"),
    /** A quarter of what somebody has, one way or the other. */
    ALLIN("🎰 Alles oder nichts: Richtig gibt ein Viertel deiner Punkte dazu, falsch kostet es!"),
    /** Puzzles and nonsense in place of knowledge. */
    RIDDLE("🤪 Rätselspaß: Hier hilft kein Wissen, nur Hirnschmalz!"),
    /** One of the wrong answers costs points. */
    TRAP("🪤 Die Falle: Eine der falschen Antworten kostet dich 400 Punkte!"),
    /** Whoever is right shares what is in it; if nobody is, it waits and grows. */
    POT("💰 Der Topf: Die Richtigen teilen ihn sich. Weiß es keiner, wächst er weiter!"),
    /** Faster than the one in front. */
    BOUNTY("🎯 Kopfgeld: Wer den Ersten schlägt, kassiert 400 extra!"),
    /** These say themselves what they are; the race and the bomb are games of their own before the question. */
    ESTIMATE(""),
    SPRINT(""),
    HIGHER(""),
    BOXES(""),
    LAST(""),
    CUP(""),
    MAP(""),
    BOMB("");

    /** For whoever sees it for the first time tonight. */
    val explained: List<String> get() = when (this) {
        DOUBLE -> listOf("Eine ganz normale Frage, aber es gibt doppelt so viele Punkte.")
        FAST -> listOf("Eine normale Frage, aber du hast nur halb so viel Zeit. Nicht lange überlegen!")
        STEAL -> listOf("Erst kommt eine normale Frage.", "Wer am schnellsten richtig antwortet, sucht sich danach jemanden aus und klaut ihm Punkte.")
        RISK -> listOf("Antwortest du richtig, bekommst du 1.000 Punkte. Liegst du falsch, verlierst du 500.", "Du bist nicht sicher? Tipp auf „Lieber kneifen“, dann passiert nichts.")
        FIRST -> listOf("Nur der erste Richtige bekommt Punkte, dafür gleich 1.200.", "Wer später richtig antwortet, geht leer aus.")
        FOG -> listOf("Die Frage taucht Buchstabe für Buchstabe auf.", "Du darfst jederzeit antworten. Je früher du richtig liegst, desto mehr Punkte.")
        POLL -> listOf("Hier gibt es keine richtige Antwort. Es geht um euch.", "Tipp an, wen die meisten nehmen werden. Punkte bekommt, wer mit der Mehrheit stimmt.")
        STAGE -> listOf("Auf dem Bildschirm steht, wer jetzt was machen muss. Traut euch!", "Danach sagt jeder am Handy, wie es war. Punkte bekommt, wer mit der Mehrheit stimmt, und der Künstler für seinen Mut.")
        MINORITY -> listOf("Hier gibt es kein Richtig oder Falsch.", "Tipp an, was wohl die wenigsten nehmen. Nur die seltenste Antwort bringt Punkte.")
        COMEBACK -> listOf("Eine normale Frage, aber wer in der hinteren Hälfte liegt, bekommt doppelte Punkte.", "Wer vorne ist, muss sich warm anziehen.")
        ALLIN -> listOf("Richtig: Du bekommst ein Viertel deiner Punkte dazu, mindestens 500.", "Falsch: Du verlierst ein Viertel deiner Punkte. Unsicher? Dann tipp auf „Lieber kneifen“.")
        RIDDLE -> listOf("Buchstabensalat, Emojis, Filme schlecht erklärt und andere Gemeinheiten.", "Wer schnell um die Ecke denkt, bekommt mehr Punkte.")
        TRAP -> listOf("Eine Antwort ist richtig, zwei sind einfach falsch.", "Und eine ist die Falle: Wer sie erwischt, verliert 400 Punkte.")
        POT -> listOf("Im Topf liegen Punkte. Alle, die richtig antworten, teilen ihn sich.", "Weiß es keiner, bleibt er stehen und wird bei der nächsten Frage größer.")
        BOUNTY -> listOf("Auf den Ersten ist ein Kopfgeld ausgesetzt.", "Antwortest du richtig und schneller als er, bekommst du 400 Punkte extra.")
        else -> emptyList()
    }
}

internal data class QuizPlayer(
    val id: String,
    val name: String,
    /** From 0 on; only counts when playing in teams. */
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
    /** How long the answer took. */
    val took: Long = 0,
    /** What was matched, sorted or picked. */
    val solved: List<Int>? = null,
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
    /** Still in hand. */
    val jokers: List<QuizJoker> = emptyList(),
)

/** A game nobody has played tonight: what it is about, and who has said that it is clear. */
/** [pause]: nothing to explain, only something to laugh about before it goes on. [brief]: known already, so only its name, big, and a countdown. */
internal data class QuizExplain(val title: String, val lines: List<String>, val ready: Set<String> = emptySet(), val pause: Boolean = false, val brief: Boolean = false)

/** The fastest one chooses a victim; afterwards everybody sees who it was. */
internal data class Theft(val thief: String, val victim: String? = null, val taken: Int = 0)

/** What everyone sees at one moment. */
internal data class QuizView(
    val phase: QuizPhase = QuizPhase.LOBBY,
    val settings: QuizSettings = QuizSettings(),
    val players: List<QuizPlayer> = emptyList(),
    val round: Int = 0,
    val question: String = "",
    /** Who wants to go on without waiting, and at which point that was. */
    val skips: Set<String> = emptySet(),
    val skipFor: String = "",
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
    /** What the host says to single people about this answer, by player. */
    val remarks: Map<String, String> = emptyMap(),
    /** This question asks for a number; there is nothing to choose from. */
    val estimate: QuizEstimate? = null,
    /** When the playing time is over; the question after that is the last. */
    val playUntil: Long = 0L,
    /** Played to its end and not stopped before. */
    val complete: Boolean = false,
    val hot: HotBomb? = null,
    val buzz: Buzz? = null,
    /** Who has played what on this question. */
    val played: Map<String, PlayedJoker> = emptyMap(),
    /** Chance has a hand in this question. */
    val fate: Fate? = null,
    val explain: QuizExplain? = null,
    val castle: Castle? = null,
    /** This question is one to match, sort or pick. */
    val task: QuizTask? = null,
    val theft: Theft? = null,
    val finale: FinaleKind? = null,
    val showdown: Showdown? = null,
    val sprint: Sprint? = null,
    /** The wrong answer that costs points; nobody may see it before the end. */
    val trap: Int? = null,
    /** What the big screen plays; the phones never hear of it. */
    val clip: SongClip? = null,
    /** What waits for whoever knows it. */
    val pot: Int = 0,
    /** Who has a price on the head. */
    val hunted: String? = null,
    /** Everybody's numbers so far. */
    val stats: Map<String, QuizRecord> = emptyMap(),
    /** Which question of this game it is, and how many it has: "2 of 4"; null outside of one. */
    val part: Pair<Int, Int>? = null,
) {
    private fun nameOf(id: String?) = players.firstOrNull { it.id == id }?.name.orEmpty()

    /** What is special about this question, with the names of whom it is about. */
    val specialText: String get() = when (special) {
        QuizSpecial.POT -> "💰 Im Topf liegen $pot Punkte: Die Richtigen teilen ihn sich. Weiß es keiner, wächst er weiter!"
        QuizSpecial.BOUNTY -> "🎯 Kopfgeld auf ${nameOf(hunted)}: Wer richtig und schneller ist, kassiert ${QuizGame.BOUNTY} extra!"
        else -> special?.text.orEmpty()
    }

    /** The teams somebody plays in, the best one first. */
    val teamRanking: List<Int> get() = (0 until settings.teamCount).filter { t -> players.any { it.team == t } }.sortedByDescending(::teamScore)

    /** No clock is running: nobody has finished yet. */
    val relaxed: Boolean get() = task != null && phase == QuizPhase.QUESTION && players.none { !it.bot && it.solved != null }
    val look: QuizLook get() = when (phase) {
        QuizPhase.LOBBY, QuizPhase.EXPLAIN, QuizPhase.END -> QuizLook.SHOW
        QuizPhase.BUZZ -> QuizLook.BUZZ
        QuizPhase.BOMB -> QuizLook.BOMB
        QuizPhase.SPRINT -> QuizLook.RACE
        QuizPhase.STEAL -> QuizLook.THIEF
        QuizPhase.FINALE -> QuizLook.FINALE
        QuizPhase.SIDE -> if (showdown?.kind == FinaleKind.BOXES) QuizLook.BOXES else if (showdown?.kind == FinaleKind.LAST) QuizLook.LAST else if (showdown?.kind == FinaleKind.CUP) QuizLook.DUEL else QuizLook.SCALE
        else -> if (task != null) QuizLook.TASK else if (estimate != null) QuizLook.NUMBER else when (special) {
            QuizSpecial.RIDDLE -> QuizLook.RIDDLE
            QuizSpecial.STAGE, QuizSpecial.POLL, QuizSpecial.MINORITY -> QuizLook.STAGE
            QuizSpecial.ALLIN, QuizSpecial.RISK, QuizSpecial.TRAP -> QuizLook.RISK
            QuizSpecial.FOG -> QuizLook.FOG
            QuizSpecial.BOUNTY, QuizSpecial.FIRST -> QuizLook.DUEL
            else -> QuizLook.SHOW
        }
    }

    /** How fast the music runs: the less time there is, the faster. */
    fun tempo(now: Long): Double {
        val whole = when {
            paused -> 0L
            phase == QuizPhase.QUESTION && !relaxed -> millis
            phase == QuizPhase.SPRINT && sprint?.stage == SprintStage.RUN -> QuizGame.SPRINT_MS
            phase == QuizPhase.BUZZ && buzz?.stage == BuzzStage.OPEN -> QuizGame.BUZZ_OPEN_MS
            showdown?.stage == ShowStage.PLAY || showdown?.stage == ShowStage.BET -> ShowdownRules.ANSWER_MS
            // How long the fuse is stays a secret; it only gets faster with every throw.
            hot?.stage == HotStage.RUN -> return 1.0 + (hot.passes * 0.03).coerceAtMost(0.4)
            else -> 0L
        }
        if (whole == 0L) return 1.0
        val gone = 1.0 - left(now).toDouble() / whole
        return 1.0 + 0.38 * gone.coerceIn(0.0, 1.0).let { it * it }
    }

    /** Nobody knows better here: the people themselves make the answer. */
    val voting: Boolean get() = special == QuizSpecial.POLL || special == QuizSpecial.STAGE || special == QuizSpecial.MINORITY
    val mayPass: Boolean get() = special == QuizSpecial.RISK || special == QuizSpecial.ALLIN
    /** How long this question may take. */
    val millis: Long get() = if (task != null) QuizGame.LATE_MS else if (special == QuizSpecial.STAGE) QuizGame.STAGE_MS else (if (clip != null && !clip.picture) settings.seconds.coerceAtLeast(QuizGame.SONG_SECONDS) else settings.seconds) * 1000L / if (special == QuizSpecial.FAST) 2 else 1
    /** How often the points of this question count. */
    val times: Int get() = if (double || special == QuizSpecial.DOUBLE) 2 else 1

    /** Time left to play, when it goes by time. */
    fun playLeft(now: Long): Long = (playUntil - (pausedAt ?: now)).coerceAtLeast(0)

    /** Several people, and every single one was wrong. */
    val nobodyKnew: Boolean get() = task == null && special != QuizSpecial.POLL && rightChoice != null && players.count { !it.out } > 1 && players.none { !it.out && it.choice == rightChoice }
    /** How long the answer stays; longer when everyone has something to read. */
    val revealMs: Long get() = (if (task != null) QuizGame.REVEAL_LONG_MS else QuizGame.REVEAL_MS).coerceAtLeast(if (remarks.isEmpty()) 0 else 3_500 + remarks.values.sumOf(::spoken))

    /** How long one of his lines stands on the big screen. */
    fun spoken(line: String): Long = 2_200L + line.length * 55L

    /** Jokers are for ordinary questions with four answers. */
    val takesJokers: Boolean get() = task == null && estimate == null && choices.size in 3..4 && (special == null || special == QuizSpecial.DOUBLE || special == QuizSpecial.FAST)

    /** For the big screen: who did what to whom. */
    val jokerNews: String? get() = played.entries.lastOrNull()?.let { (id, p) ->
        val name = players.firstOrNull { it.id == id }?.name ?: return null
        val target = players.firstOrNull { it.id == p.target }?.name
        "${p.joker.icon} $name spielt ${p.joker.title}" + if (target != null) ": $target!" else "!"
    }

    val paused: Boolean get() = pausedAt != null
    /** Whose OK is still missing before a new game starts. */
    private val step: String get() = "$phase$round.$endsAt"
    /** Everybody whose word counts when it comes to going on. */
    private val voters: List<QuizPlayer> get() = players.filter { !it.out && !it.bot && !it.away }
    val skipsNow: Set<String> get() = if (skipFor == step) skips else emptySet()
    /** More than half. */
    val skipsNeeded: Int get() = voters.size / 2 + 1
    fun withSkip(id: String): QuizView? = if (voters.any { it.id == id }) copy(skips = skipsNow + id, skipFor = step) else null
    val skipped: Boolean get() = voters.count { it.id in skipsNow } >= skipsNeeded
    /** One alone decides alone; otherwise the big screen only has the word of whoever plays at it. */
    fun screenDecides(self: QuizPlayer?): Boolean = voters.size < 2 || self != null
    val unclear: List<QuizPlayer> get() = explain?.let { e -> players.filter { !e.brief && !it.out && !it.bot && !it.away && it.id !in e.ready } }.orEmpty()
    val playing: Boolean get() = phase == QuizPhase.EXPLAIN || phase == QuizPhase.READY || phase == QuizPhase.QUESTION || phase == QuizPhase.REVEAL || phase == QuizPhase.STEAL || phase == QuizPhase.SPRINT || phase == QuizPhase.SIDE || phase == QuizPhase.BOMB || phase == QuizPhase.BUZZ || phase == QuizPhase.FINALE
    /** There is a finale to come: it takes company. */
    val finaleAhead: Boolean get() = settings.finale && players.count { !it.out } > 1
    /** Who the others are waiting for. */
    val missing: List<QuizPlayer> get() = players.filter { it.away && !it.out }

    /** Seconds until the game goes on; null while it still waits. */
    fun countdown(now: Long): Int? = goesOnAt?.let { ((it - now).coerceAtLeast(0) + 999).toInt() / 1000 }

    /** As it was before this question brought points. */
    fun withoutNewPoints(): QuizView = copy(players = players.map { it.copy(score = it.score - it.lastPoints) })

    /** Whom the thief can choose. */
    val victims: List<QuizPlayer> get() = players.firstOrNull { it.id == theft?.thief }.let { thief ->
        // Nobody robs the own team.
        players.filter { !it.out && it.id != theft?.thief && it.score > 0 && !(settings.teams && it.team == thief?.team) }
    }

    fun left(now: Long): Long = (endsAt - (pausedAt ?: now)).coerceAtLeast(0)

    /** The one in front, when it is one alone. */
    val leading: QuizPlayer? get() = players.filter { !it.out }.sortedByDescending { it.score }.let { r -> r.firstOrNull()?.takeIf { r.size > 1 && it.score > r[1].score } }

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
    questions: List<QuizQuestion> = QuizQuestions.all,
    /** Questions this device has already asked, also on other evenings, oldest first. */
    seen: List<String> = emptyList(),
    private val onSeen: (List<String>) -> Unit = {},
    /** Asked for at every start, because more can have arrived in the meantime. */
    private val pool: () -> List<QuizQuestion> = { questions },
    private val estimates: List<QuizEstimate> = QuizEstimates.all,
    /** How long an answer given in time may still be on its way when the clock has run out. */
    private val grace: Long = 0,
    /** Every new kind of game is explained first and starts when everybody has understood it; only tests go without. */
    private val explains: Boolean = false,
    /** The host is in the middle of a sentence: what comes next waits for him, but not for ever. */
    private val talking: () -> Boolean = { false },
    /** Whether a song or picture is here already: nothing is ever asked that still has to come over the network. */
    private val ready: (SongClip) -> Boolean = { true },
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
        return copy(players = people + BOT.copy(team = smallestTeam(people)))
    }

    private fun QuizView.smallestTeam(people: List<QuizPlayer>): Int = (0 until settings.teamCount).minByOrNull { t -> people.count { it.team == t } } ?: 0

    /** Everybody gets a team, all of them as big as they can be. */
    private fun QuizView.dealt(order: List<QuizPlayer>): QuizView {
        val teams = order.mapIndexed { i, p -> p.id to i % settings.teamCount }.toMap()
        return copy(players = players.map { it.copy(team = teams.getValue(it.id)) })
    }

    @Synchronized
    fun mixTeams() {
        if (view.phase == QuizPhase.LOBBY) set(view.dealt(view.players.shuffled(random)))
    }

    private var botAt = 0L

    /** He thinks for a while and knows a lot, but not everything. */
    private fun botMove() {
        val bot = view.players.firstOrNull { it.bot && it.choice == null && !it.out } ?: return
        // Nobody waits for him.
        if (view.players.all { it.bot || it.choice != null || it.out }) botAt = minOf(botAt, now() + 600)
        if (now() < botAt || now() > view.endsAt) return
        val number = view.estimate
        val task = view.task
        if (task != null) {
            val right = random.nextInt(100) < 45
            val answer = if (right) task.solution else if (task.form == QuizForm.SORT) task.solution.toMutableList().apply { add(random.nextInt(size), removeAt(random.nextInt(size))) } else task.items.indices.shuffled(random).take(task.need)
            solve(bot.id, view.round, answer)
        } else if (number != null) {
            val off = (random.nextDouble() + random.nextDouble() - 1) * 0.6
            // A year is guessed in years, everything else in parts of the number.
            val guess = if (number.unit.isEmpty()) number.number + (off * 60).toLong() else (number.number * (1 + off)).toLong()
            guess(bot.id, view.round, guess.coerceIn(0, MAX_GUESS))
        } else if (view.special == QuizSpecial.POLL) {
            answer(bot.id, view.round, random.nextInt(view.choices.size))
        } else {
            val right = rightNow
            val knows = random.nextDouble() < when (deck[view.round].level) { 1 -> 0.8; 2 -> 0.6; else -> 0.42 } * when (view.settings.botSkill) { 0 -> 0.4; 1 -> 0.7; else -> 1.0 }
            answer(bot.id, view.round, if (knows) right else (right + 1 + random.nextInt(3)) % view.choices.size)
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
        set(view.copy(pausedAt = null, goesOnAt = null, endsAt = view.endsAt + (now() - since), playUntil = view.playUntil + (now() - since), hot = view.hot?.let { it.copy(lockedUntil = it.lockedUntil + (now() - since)) }, buzz = view.buzz?.let { it.copy(openedAt = it.openedAt + (now() - since)) }))
        if (view.phase == QuizPhase.QUESTION && everyoneAnswered()) reveal()
    }

    private fun waitedEnough(): Boolean {
        val here = view.players.count { !it.bot && !it.away }
        return here >= PATIENT_UNTIL && now() - (view.pausedAt ?: return false) >= PATIENCE_MS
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
        val team = view.smallestTeam(view.players)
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
        if (!view.playing) return
        // Nobody left to play with, or the last one everybody waited for.
        if (view.players.none { !it.bot && !it.out }) return finish()
        if (!view.paused && view.phase == QuizPhase.QUESTION && everyoneAnswered()) reveal()
    }

    @Synchronized
    fun changeTeam(id: String) = set(view.copy(players = view.players.map { if (it.id == id) it.copy(team = (it.team + 1) % view.settings.teamCount) else it }))

    @Synchronized
    fun change(settings: QuizSettings) {
        if (view.phase != QuizPhase.LOBBY) return
        val before = view.settings
        val next = view.copy(settings = settings)
        set(if (settings.teams && (!before.teams || before.teamCount != settings.teamCount)) next.dealt(next.players) else next)
    }

    @Synchronized
    fun start() {
        if (view.players.isEmpty() || (view.phase != QuizPhase.LOBBY && view.phase != QuizPhase.END)) return
        view = view.withBot()
        val wanted = view.settings
        val questions = pool()
        val inCategory = questions.filter { if (wanted.categories.isEmpty()) it.category != QuizSongs.TITLE && it.category != QuizSongs.FILMS else it.category in wanted.categories }
        val exact = inCategory.filter { wanted.level == 0 || it.level == wanted.level }
        // By time nobody knows how many it will be: enough for the fastest.
        val count = if (wanted.minutes > 0) minOf(wanted.minutes * PER_MINUTE, inCategory.size) else wanted.rounds
        // Too few of that level in the chosen categories: the nearest ones fill up.
        val fitting = if (exact.size >= count) exact else inCategory
        // Questions already asked come back only when there are no others left.
        if (fitting.count { mark(it) !in used } < count) used.removeAll(fitting.map(::mark).toSet())
        val open = fitting.filter { mark(it) !in used }.shuffled(random)
            .sortedBy { if (wanted.level == 0) 0 else kotlin.math.abs(it.level - wanted.level) }
        if (wanted.rounds == 0 && wanted.minutes == 0 && view.players.size > 1) {
            deck = emptyList()
            spare = open.filter { it.clip == null }.ifEmpty { questions.filter { it.clip == null } }.toMutableList()
            set(fresh().copy(players = fresh().players.map { it.copy(score = ONLY_FINALE) }))
            explained.clear()
            playing = ""
            return enterFinale()
        }
        deck = varied(open, if (count > 0) count else 5)
        // An evening of films: every third question is one that everybody can know, not only whoever owns the films.
        if (wanted.categories == setOf(QuizSongs.FILMS)) {
            val known = questions.filter { it.clip == null && it.category in QuizSongs.related.getValue(QuizSongs.FILMS) && (wanted.level == 0 || it.level == wanted.level) }.let { all -> all.filter { mark(it) !in used }.ifEmpty { all } }.shuffled(random).iterator()
            deck = QuizSongs.mixed(deck).mapIndexed { i, q -> if (i % 3 == 2 && known.hasNext()) known.next() else q }
        }
        // The household's own songs and films are games of their own; what is here already comes first.
        fun own(kind: String) = questions.filter { it.category == kind }.let { all -> all.filter { mark(it) !in used }.ifEmpty { all } }.shuffled(random).sortedBy { it.clip?.let(ready) == false }.toMutableList()
        bad.clear()
        songs = if (wanted.categories.isEmpty() || QuizSongs.TITLE in wanted.categories) own(QuizSongs.TITLE) else mutableListOf()
        films = if (wanted.categories.isEmpty()) QuizSongs.mixed(own(QuizSongs.FILMS)).toMutableList() else mutableListOf()
        // Without a clip, or somebody would be asked about a song nobody hears.
        spare = (open - deck.toSet()).filter { it.clip == null }.ifEmpty {
            val near = wanted.categories.flatMap { QuizSongs.related[it].orEmpty() }
            questions.filter { it.clip == null && it.category in near }.ifEmpty { questions.filter { it.clip == null } }
        }.toMutableList()
        plan(deck.size, wanted)
        val numbers = if (wanted.estimates || wanted.surprises) freshEstimates().iterator() else emptyList<QuizEstimate>().iterator()
        guesses = deck.indices.filter { specials[it] == QuizSpecial.ESTIMATE }
            .mapNotNull { index -> if (numbers.hasNext()) index to numbers.next() else null }.toMap()
        set(fresh())
        explained.clear()
        // Everybody knows how an ordinary question works.
        explained += ORDINARY
        playing = ""
        buzzes.clear()
        bombed = false
        breathed = -1
        sitOut.clear()
        if (!wanted.jokers) return ask(0)
        first(
            "JOKER", "🃏 Joker und Nervensägen",
            listOf("Jeder bekommt zwei Joker und eine Nervensäge, ausgelost. Welche, steht auf deinem Handy.", "Du kannst sie bei normalen Fragen antippen, bevor du antwortest. Jeder gilt einmal.", "😈 Mit der Nervensäge ärgerst du jemanden, solange er noch überlegt. Drei Richtige in Folge bringen dir eine neue.") +
                QuizJoker.helpers.map { "${it.icon} ${it.title}: ${it.text}" },
        ) { ask(0) }
    }

    /** Everyone at the start, with nothing left of the last round. */
    private fun fresh() = QuizView(
        phase = view.phase, settings = view.settings, leader = view.leader, playUntil = now() + view.settings.minutes * 60_000L,
        players = view.players.map { it.cleared().copy(score = 0, right = 0, streak = 0, away = gone(it.id), out = gone(it.id), before = null, jokers = if (view.settings.jokers && !it.bot && view.players.size > 1) QuizJoker.helpers.shuffled(random).take(2) + QuizJoker.pranks.random(random) else emptyList()) },
    )

    /** Ready for the next thing to do. */
    private fun QuizPlayer.cleared() = copy(choice = null, guess = null, solved = null, took = 0, lastPoints = 0, lost = 0)

    /** The numbers to guess, by their place in the round. */
    private var guesses: Map<Int, QuizEstimate> = emptyMap()
    /** The right one of what there is to choose from now. */
    private var rightNow = -1
    private var specials: Map<Int, QuizSpecial> = emptyMap()
    private var forms: Map<Int, QuizForm> = emptyMap()
    /** Questions for the finale. */
    private var spare: MutableList<QuizQuestion> = mutableListOf()
    private var songs: MutableList<QuizQuestion> = mutableListOf()
    private var films: MutableList<QuizQuestion> = mutableListOf()
    /** Songs and pictures the server did not deliver. */
    private val bad = HashSet<SongClip>()
    private val wheel = QuizWheel(random)

    private fun here(q: QuizQuestion): Boolean = q.clip.let { it == null || it !in bad && ready(it) }

    /** What is asked now and what is right, so that something worth knowing about it can be looked up in time. */
    @get:Synchronized
    val learn: Pair<String, String>? get() = view.choices.getOrNull(rightNow)?.takeIf { view.task == null && view.estimate == null && !view.voting }?.let { view.question to it }

    /** The songs and pictures of the next questions, to be fetched before they are needed. */
    @Synchronized
    fun ahead(): List<SongClip> = (deck.drop(view.round + if (view.phase == QuizPhase.READY || view.phase == QuizPhase.EXPLAIN) 0 else 1).take(7).mapNotNull { it.clip }.filter { it !in bad }.take(4) + songs.mapNotNull { it.clip }.filter { it !in bad }.take(3)).distinct()

    /** One of the questions nobody has planned; the themes take turns. */
    private fun another(wanted: (QuizQuestion) -> Boolean = { true }): QuizQuestion? {
        val open = spare.filter { it.wrong.size == 3 && it.clip == null && wanted(it) }.groupBy(QuizWheel::of)
        return if (open.isEmpty()) null else open.getValue(wheel.next(open.keys)).random(random).also { spare -= it }
    }

    /** What is asked instead of a song or picture that is not here yet: another one that is, or an ordinary question. */
    private fun standIn(index: Int) {
        val q = deck[index]
        if (here(q)) return
        val next = deck.toMutableList()
        val later = (index + 1..deck.lastIndex).firstOrNull { deck[it].category == q.category && deck[it].clip != null && here(deck[it]) }
        val more = if (q.category == QuizSongs.TITLE) songs else films
        if (later != null) {
            next[index] = deck[later]
            next[later] = q
        } else {
            next[index] = more.firstOrNull { it.clip != null && here(it) }?.also { more -= it } ?: another() ?: q.copy(clip = null)
        }
        deck = next
    }

    /** The song or picture does not come: something else takes its place, and nobody waits. */
    @Synchronized
    fun broken(clip: SongClip) {
        bad += clip
        songs.removeAll { it.clip == clip }
        films.removeAll { it.clip == clip }
        if (view.phase == QuizPhase.BUZZ && view.buzz?.question?.clip == clip) startBuzz(view.buzz?.step ?: 1)
        else if (view.clip == clip && (view.phase == QuizPhase.READY || view.phase == QuizPhase.QUESTION)) ask(view.round)
    }

    /**
     * What happens when: every kind comes once before one comes again, so no evening has the same
     * thing twice in a row, and between two special rounds there is mostly an ordinary question.
     * The first and the last question stay as they are.
     */
    private fun plan(count: Int, wanted: QuizSettings) {
        val rounds = HashMap<Int, QuizSpecial>()
        val tasks = HashMap<Int, QuizForm>()
        val kinds = HashMap<Int, Int>()
        val blocks = HashMap<Int, Pair<Int, Int>>()
        val cards = deck.toMutableList()
        val people = view.players.size
        fun kinds(): List<Any> = buildList {
            if (wanted.forms) addAll(QuizForm.entries)
            if (songs.isNotEmpty() && wanted.categories.isEmpty()) add(QuizSongs.TITLE)
            if (films.isNotEmpty()) add(QuizSongs.FILMS)
            if (wanted.estimates) add(QuizSpecial.ESTIMATE)
            if (wanted.surprises) {
                // These two change the least about the game: one of them is enough.
                add(if (random.nextBoolean()) QuizSpecial.DOUBLE else QuizSpecial.FAST)
                addAll(listOfNotNull(QuizSpecial.RISK, QuizSpecial.FOG, QuizSpecial.ESTIMATE, QuizSpecial.SPRINT, QuizSpecial.HIGHER, QuizSpecial.BOXES, QuizSpecial.MAP.takeIf { QuizMap.ready }))
                addAll(listOf(QuizSpecial.TRAP, QuizSpecial.RIDDLE, QuizSpecial.ALLIN))
                if (people > 1) addAll(listOf(QuizSpecial.STEAL, QuizSpecial.FIRST, QuizSpecial.POT, QuizSpecial.CUP))
                if (people > 2) addAll(listOf(QuizSpecial.STAGE, QuizSpecial.MINORITY, QuizSpecial.COMEBACK, QuizSpecial.LAST, QuizSpecial.POLL, QuizSpecial.BOUNTY))
            }
        }.distinct().shuffled(random)
        var bag = kinds()
        var before: Any? = null
        val long = count >= LONG_FROM
        var riddles = emptyList<Int>()
        var index = if (wanted.surprises) 1 + random.nextInt(2) else 2
        while (index < count - 1 && bag.isNotEmpty()) {
            // Not the same as the last one, where one bag ends and the next begins, and not two tasks in a row if it can be helped.
            val next = bag.firstOrNull { it != before && !(it is QuizForm && before is QuizForm && wanted.surprises) } ?: bag.first()
            bag = bag - next
            if (bag.isEmpty()) bag = kinds()
            before = next
            // A game that is announced lasts for several questions.
            val most = when (next) {
                in ALONE -> 1
                QuizSpecial.RIDDLE, QuizSongs.TITLE -> 5
                is QuizForm, QuizSongs.FILMS -> 5
                else -> 3
            }
            val row = minOf(most, if (long) 5 else 3, count - 1 - index)
            if (next == QuizSpecial.RIDDLE && riddles.isEmpty()) riddles = QuizRiddles.kinds.indices.shuffled(random)
            for (n in 0 until row) {
                val at = index + n
                when (next) {
                    is QuizForm -> tasks[at] = next
                    is QuizSpecial -> rounds[at] = next
                    QuizSongs.TITLE -> songs.removeFirstOrNull()?.let { cards[at] = it }
                    QuizSongs.FILMS -> films.removeFirstOrNull()?.let { cards[at] = it }
                }
                if (next == QuizSpecial.RIDDLE) kinds[at] = riddles.first()
                if (row > 1) blocks[at] = n + 1 to row
            }
            if (next == QuizSpecial.RIDDLE) riddles = riddles.drop(1)
            index += row + if (long) 2 + random.nextInt(2) else 1 + random.nextInt(2)
        }
        deck = cards
        specials = rounds
        forms = tasks
        riddleKinds = kinds
        parts = blocks
    }

    private var riddleKinds: Map<Int, Int> = emptyMap()
    /** The games that last for several questions: which one of how many it is. */
    private var parts: Map<Int, Pair<Int, Int>> = emptyMap()

    /** In the middle of a game nothing else comes between. */
    private fun inside(index: Int): Boolean = (parts[index]?.first ?: 1) > 1

    private fun freshEstimates(): List<QuizEstimate> {
        fun mark(e: QuizEstimate) = Integer.toHexString(e.text.hashCode())
        if (estimates.count { mark(it) !in used } < ESTIMATES_WANTED) used.removeAll(estimates.map(::mark).toSet())
        return estimates.filter { mark(it) !in used }.shuffled(random)
    }

    /** By time: the time is up, so this one is the last. */
    private fun isLast(index: Int): Boolean =
        index == deck.lastIndex && deck.size > 1 || view.settings.minutes > 0 && index > 0 && now() >= view.playUntil

    /** Who has already had to perform. */
    private val onStage = HashSet<String>()

    /* ---- a new game is explained first, and it waits until everybody has said OK */

    private val explained = HashSet<String>()
    private var goAhead: (() -> Unit)? = null
    /** Just explained: its own introduction can be short. */
    private var isClear = false

    /** What is being played now. */
    private var playing = ""

    /**
     * No game starts all of a sudden: a new one is explained until everybody has understood it, a known one
     * is announced, big and with a countdown. [kind]: variants of one game that only need explaining once.
     */
    private fun first(key: String, title: String, lines: List<String>, kind: String = key, go: () -> Unit) {
        if (!explains) return go()
        val fresh = explained.add(kind)
        if (!fresh && playing == key) return go()
        playing = key
        goAhead = go
        set(
            view.copy(
                phase = QuizPhase.EXPLAIN, explain = if (fresh) QuizExplain(title, lines) else QuizExplain(title, lines.take(1), brief = true), special = null, estimate = null, task = null, theft = null, sprint = null, rightChoice = null, remarks = emptyMap(),
                hot = null, buzz = null, hunted = null, trap = null, showdown = null, castle = null, part = null, endsAt = now() + if (fresh) EXPLAIN_MS else ANNOUNCE_MS, players = view.players.map { it.cleared() },
            ),
        )
    }

    /** Between two questions: who was brave, who was slow, and something silly to do. */
    private fun breather(go: () -> Unit) {
        val people = view.players.filter { !it.out && !it.bot }
        if (!explains || people.size < 2 || view.round - breathed < BREAK_EVERY || inside(view.round + 1)) return go()
        breathed = view.round
        goAhead = go
        val (title, lines) = QuizBreaks.next(view, people, random)
        set(view.copy(
            phase = QuizPhase.EXPLAIN, explain = QuizExplain(title, lines, pause = true), special = null, estimate = null, task = null, theft = null, rightChoice = null, remarks = emptyMap(), hunted = null, trap = null,
            endsAt = now() + BREAK_MS, players = view.players.map { it.cleared() },
        ))
    }

    private var breathed = -1

    /** "I have understood it." The last one starts the game. */
    @Synchronized
    fun okay(id: String): Boolean {
        val explain = view.explain ?: return false
        if (view.paused || view.phase != QuizPhase.EXPLAIN || explain.brief || view.players.none { it.id == id && !it.out && !it.bot }) return false
        set(view.copy(explain = explain.copy(ready = explain.ready + id)))
        if (view.unclear.isEmpty()) clear()
        return true
    }

    private fun clear() {
        val go = goAhead ?: return
        goAhead = null
        view = view.copy(explain = null)
        isClear = true
        go()
        isClear = false
    }

    private fun intro(time: Long): Long = now() + if (isClear) SHORT_INTRO_MS else time

    /** They threw somebody out and were wrong themselves: the next ordinary question goes without them. */
    private val sitOut = HashSet<String>()

    /** [target]: the name of the one it is aimed at. */
    @Synchronized
    fun joker(id: String, round: Int, joker: QuizJoker, target: String?): Boolean {
        val v = view
        val player = v.players.firstOrNull { it.id == id && !it.out } ?: return false
        if (v.paused || v.phase != QuizPhase.QUESTION || v.round != round || !v.takesJokers || player.choice != null || joker !in player.jokers || id in v.played || now() >= v.endsAt) return false
        val victim = v.players.firstOrNull { it.name == target && it.id != id && !it.out }
        // Whoever has answered already cannot be thrown out any more.
        if (joker.needsTarget && (victim == null || (joker == QuizJoker.KICK || joker.prank) && (victim.choice != null || victim.bot))) return false
        val hidden = if (joker == QuizJoker.HALF) v.choices.indices.filter { it != rightNow }.shuffled(random).take(v.choices.size - 2).toSet() else emptySet()
        set(
            v.copy(
                played = v.played + (id to PlayedJoker(joker, victim?.id.takeIf { joker.needsTarget }, hidden)),
                players = v.players.map { if (it.id == id) it.copy(jokers = it.jokers - joker) else if (joker == QuizJoker.KICK && it.id == victim?.id) it.copy(choice = SAT_OUT) else it },
            ),
        )
        return true
    }

    /** Half of what the victim has just won changes hands. */
    private fun QuizView.withThieves(): QuizView = played.entries.fold(this) { now, (thief, p) ->
        val victim = now.players.firstOrNull { it.id == p.target && it.choice == now.rightChoice }
        if (p.joker != QuizJoker.THIEF || victim == null || victim.lastPoints <= 1) now
        else (victim.lastPoints / 2).let { half ->
            now.copy(players = now.players.map { if (it.id == thief) it.copy(score = it.score + half, lastPoints = it.lastPoints + half) else if (it.id == victim.id) it.copy(score = it.score - half, lastPoints = it.lastPoints - half) else it })
        }
    }

    private var lastFate: FateKind? = null

    /** The themes for everything that is no song and no film of the own collection. */
    private fun themes(): Set<String> = view.settings.categories.flatMapTo(HashSet()) { QuizSongs.related[it] ?: setOf(it) }

    private fun ask(index: Int) {
        val last = isLast(index)
        val number = if (last) null else guesses[index]
        standIn(index)
        val riddle = riddleKinds[index].takeIf { !last && number == null }
        val q = riddle?.let { QuizRiddles.next(it, used, random) } ?: deck[index]
        val task = if (last || number != null) null else forms[index]?.let { QuizTasks.next(it, themes(), used, random) }
        if (task == null) used += if (number != null) Integer.toHexString(number.text.hashCode()) else mark(q)
        onSeen(used.toList())
        val planned = if (last || number != null || task != null) null else specials[index]?.takeIf { it != QuizSpecial.BOMB && it != QuizSpecial.SPRINT && it != QuizSpecial.HIGHER && it != QuizSpecial.BOXES && it != QuizSpecial.LAST && it != QuizSpecial.CUP && it != QuizSpecial.MAP && (it != QuizSpecial.POLL && it != QuizSpecial.STAGE && it != QuizSpecial.MINORITY || view.players.count { p -> !p.out } > 2) }
        val hunted = if (planned == QuizSpecial.BOUNTY) view.leading?.id else null
        val special = when {
            planned == QuizSpecial.BOUNTY && hunted == null -> null
            planned == null && view.pot > 0 && !last && number == null && task == null -> QuizSpecial.POT
            else -> planned
        }
        val star = if (special == QuizSpecial.STAGE) view.players.filter { !it.out && !it.bot }.let { all -> all.filter { it.id !in onStage }.ifEmpty { onStage.clear(); all } }.randomOrNull(random)?.also { onStage += it.id } else null
        val minority = if (special == QuizSpecial.MINORITY) QuizMinority.next(random) else null
        val poll = if (special == QuizSpecial.POLL) QuizPolls.next(used, random) else if (star != null) QuizStage.next(used, random).replace("{a}", star.name) else minority?.first
        rightNow = if (number != null || task != null || poll != null) -1 else -2
        val choices = when {
            number != null || task != null -> emptyList()
            star != null -> QuizStage.verdicts
            minority != null -> minority.second.shuffled(random)
            poll != null -> view.players.filter { !it.out }.shuffled(random).take(4).map { it.avatar + " " + it.name }
            else -> (q.wrong + q.right).shuffled(random)
        }
        if (rightNow == -2) rightNow = choices.indexOf(q.right)
        val trap = if (special == QuizSpecial.TRAP) choices.indices.filter { it != rightNow }.random(random) else null
        fun pot() = if (special == QuizSpecial.POT) view.pot + POT_EACH * view.players.count { !it.out } else view.pot
        val ordinary = number == null && task == null && choices.size in 3..4 && poll == null && (special == null || special == QuizSpecial.DOUBLE || special == QuizSpecial.FAST)
        // Every second ordinary question somebody is set against somebody, or simply has bad luck.
        val fate = if (ordinary && !last && index > 0 && view.settings.surprises && view.players.count { !it.out } > 1 && random.nextInt(100) < 50) Fate.next(view, random, lastFate) else null
        if (fate != null) lastFate = fate.kind
        fun show() = set(
            view.copy(
                played = emptyMap(), fate = fate, phase = QuizPhase.READY, double = last, special = special, round = index, question = task?.text ?: number?.text ?: poll ?: q.text,
                category = task?.category ?: if (number != null) ESTIMATE_TITLE else if (star != null) "Bühne frei" else if (minority != null) "Gegen den Strom" else if (poll != null) POLL_TITLE else q.category, task = task, theft = null, sprint = null, showdown = null,
                choices = choices, estimate = number, rightChoice = null, remarks = emptyMap(), hot = null, buzz = null, trap = trap, clip = q.clip.takeIf { q.text == (task?.text ?: number?.text ?: poll ?: q.text) }, pot = pot(), hunted = star?.id ?: hunted, part = if (last) null else parts[index],
                endsAt = now() + READY_MS,
                players = view.players.map { if (ordinary && sitOut.remove(it.id)) it.cleared().copy(choice = SAT_OUT) else it.cleared() },
            ),
        )
        when {
            last -> show()
            q.category == QuizSongs.FILMS && task == null && number == null && poll == null && special == null ->
                first("FILM", QuizSongs.FILMS, listOf("Filme und Serien aus eurer eigenen Sammlung: Wer erkennt sie?", "Mal ein Bild, mal eine Rolle, ein Ort, ein Jahr oder die Geschichte. Je früher du es weißt, desto mehr Punkte."), go = ::show)
            q.clip != null && task == null && number == null && poll == null && special == null ->
                first("SONG", QuizSongs.TITLE, listOf("Hör gut hin: Jetzt läuft ein großer Hit, von Sinatra bis heute.", "Je schneller du es erkennst, desto mehr Punkte."), go = ::show)
            riddle != null -> QuizRiddles.kinds[riddle].let { first("RIDDLE$riddle", it.title, listOf(it.how, "Hier hilft kein Wissen, nur Hirnschmalz. Wer schnell ist, bekommt mehr Punkte."), kind = "RIDDLE", go = ::show) }
            task != null -> first(task.form.name, "🧩 " + task.form.title, listOf(task.form.how, "Es läuft keine Uhr. Erst wenn der Erste fertig ist, haben die anderen noch ${LATE_MS / 1000} Sekunden.", "Auch halb richtig bringt Punkte."), go = ::show)
            number != null -> first("ESTIMATE", "🔢 $ESTIMATE_TITLE", listOf("Die Antwort ist eine Zahl. Tipp deine Schätzung ein.", "Du musst nicht genau treffen: Wer am nächsten dran ist, bekommt am meisten."), go = ::show)
            special != null -> first(special.name, special.text.substringBefore(": ").trimEnd('!', '?', '.'), special.explained, go = ::show)
            else -> first(ORDINARY, "❓ Quizfragen", listOf("Vier Antworten, eine stimmt. Je schneller, desto mehr Punkte."), go = ::show)
        }
    }

    /* ---- the race: true or false, everybody at the own speed */

    private fun startSprint() = set(
        view.copy(
            phase = QuizPhase.SPRINT, special = null, estimate = null, task = null, theft = null, rightChoice = null, remarks = emptyMap(), hunted = null, trap = null, endsAt = intro(SPRINT_INTRO_MS),
            sprint = Sprint(QuizClaims.next(SPRINT_CLAIMS, (view.settings.categories - QuizSongs.TITLE - QuizSongs.FILMS), random)), players = view.players.map { it.cleared() },
        ),
    )

    /** [turn]: which claim it was for, so a tap that arrives twice counts once. */
    @Synchronized
    fun sprint(id: String, turn: Int, value: Boolean): Boolean {
        val race = view.sprint ?: return false
        if (view.paused || view.phase != QuizPhase.SPRINT || race.stage != SprintStage.RUN || now() > view.endsAt + grace || view.players.none { it.id == id && !it.out }) return false
        val done = race.done[id].orEmpty()
        val claim = race.claims.getOrNull(done.size)
        if (claim == null || turn != done.size) return false
        set(view.copy(sprint = race.copy(done = race.done + (id to done + (claim.holds == value)))))
        return true
    }

    private fun sprintTick() {
        val race = view.sprint ?: return
        val bot = view.players.firstOrNull { it.bot && !it.out } ?: return
        if (race.stage != SprintStage.RUN || now() < botAt) return
        val turn = race.done[bot.id].orEmpty().size
        botAt = now() + 1_500 + random.nextLong(1_800)
        race.claims.getOrNull(turn)?.let { sprint(bot.id, turn, if (random.nextInt(100) < 72) it.holds else !it.holds) }
    }

    private fun sprintStep() {
        val race = view.sprint ?: return
        when (race.stage) {
            SprintStage.INTRO -> {
                botAt = now() + 2_000
                set(view.copy(endsAt = now() + SPRINT_MS, sprint = race.copy(stage = SprintStage.RUN)))
            }
            SprintStage.RUN -> {
                val best = view.players.filter { !it.out }.maxOfOrNull { race.points(it.id) } ?: 0
                set(
                    view.copy(
                        endsAt = now() + SPRINT_SHOW_MS, sprint = race.copy(stage = SprintStage.SHOW),
                        players = view.players.map { p ->
                            val points = if (p.out) 0 else race.points(p.id).let { if (it > 0 && it == best && view.players.size > 1) it + SPRINT_BEST else it }
                            p.copy(score = p.score + points, lastPoints = points)
                        },
                    ),
                )
            }
            SprintStage.SHOW -> ask(view.round + 1)
        }
    }

    /* ---- the buzzer: the first one answers alone */

    private fun buzzBefore(index: Int): Boolean =
        view.settings.buzzer && index >= 2 + buzzes.size * BUZZ_EVERY && !inside(index) && view.players.count { !it.out } > 1 && !isLast(index)

    /** The buzzer rounds there have been, by the question they came after. */
    private val buzzes = HashSet<Int>()
    /** How often everybody has had the word in this round. */
    private val spoke = HashMap<String, Int>()

    /** Whoever had the word more often than the others waits for a moment, so they get their turn too. */
    private fun waits(): Map<String, Long> {
        val people = view.players.filter { !it.out }
        if (people.size < 3) return emptyMap()
        val least = people.minOf { spoke[it.id] ?: 0 }
        return people.associate { it.id to ((spoke[it.id] ?: 0) - least) * BUZZ_WAIT_MS }.filterValues { it > 0 }.mapValues { it.value.coerceAtMost(BUZZ_WAIT_MS * 3) }
    }

    /** [benched]: were wrong at the last question and have to watch this one. */
    private fun startBuzz(step: Int, benched: Set<String> = emptySet()) {
        if (step == 1) {
            buzzes += view.round
            spoke.clear()
        }
        // With own songs every second one is a song: hear it, press, answer.
        val song = if (step % 2 == 1) songs.firstOrNull { here(it) }?.also { songs -= it } else null
        val q = song ?: another { it.level >= 2 } ?: another() ?: return ask(view.round + 1)
        used += mark(q)
        onSeen(used.toList())
        // Time to read, or to hear the first notes, before anybody may press.
        val read = if (song != null) BUZZ_LISTEN_MS else (1_500L + q.text.length * 45L).coerceAtMost(5_500L)
        botAt = now() + read + 3_500 + random.nextLong(6_000)
        set(
            view.copy(
                part = null, phase = QuizPhase.BUZZ, special = null, estimate = null, task = null, theft = null, sprint = null, rightChoice = null, remarks = emptyMap(), hot = null, hunted = null, trap = null, showdown = null,
                endsAt = now() + read, buzz = Buzz(q, (q.wrong + q.right).shuffled(random), step, BuzzStage.READ, waits = waits(), locked = benched.takeIf { it.size < view.players.count { p -> !p.out } }.orEmpty()), players = view.players.map { it.cleared() },
            ),
        )
    }

    /** The buzzer itself. */
    @Synchronized
    fun buzz(id: String, step: Int): Boolean {
        val buzz = view.buzz ?: return false
        if (view.paused || view.phase != QuizPhase.BUZZ || buzz.step != step || id in buzz.locked || view.players.none { it.id == id && !it.out }) return false
        if (buzz.stage == BuzzStage.READ) return tooEarly(buzz, id)
        if (buzz.stage != BuzzStage.OPEN || now() < buzz.openedAt + (buzz.waits[id] ?: 0)) return false
        spoke.merge(id, 1, Int::plus)
        botAt = now() + 1_800 + random.nextLong(1_500)
        set(view.copy(endsAt = now() + BUZZ_ANSWER_MS, buzz = buzz.copy(stage = BuzzStage.ANSWER, holder = id, turn = buzz.turn + 1)))
        return true
    }

    /** Pressing before the light is green: out for this question, and it costs something. */
    private fun tooEarly(buzz: Buzz, id: String): Boolean {
        val locked = buzz.locked + id
        val open = view.players.any { !it.out && it.id !in locked }
        set(
            view.copy(
                endsAt = if (open) view.endsAt else now() + BUZZ_SHOW_MS,
                buzz = buzz.copy(locked = locked, early = buzz.early + id, stage = if (open) BuzzStage.READ else BuzzStage.SHOW, turn = if (open) buzz.turn else buzz.turn + 1),
                players = view.players.map { if (it.id == id) minOf(BUZZ_EARLY, it.score).let { lost -> it.copy(score = it.score - lost, lastPoints = it.lastPoints - lost) } else it },
            ),
        )
        return true
    }

    /** The answer of the one who was first. */
    @Synchronized
    fun buzzed(id: String, turn: Int, choice: Int): Boolean {
        val buzz = view.buzz ?: return false
        if (view.paused || view.phase != QuizPhase.BUZZ || buzz.stage != BuzzStage.ANSWER || buzz.holder != id || buzz.turn != turn || choice !in buzz.answers.indices || now() > view.endsAt + grace) return false
        judge(buzz, choice)
        return true
    }

    private fun judge(buzz: Buzz, choice: Int) {
        // Taken out of the game in this very moment: the next tick opens the question again.
        val holder = view.players.firstOrNull { it.id == buzz.holder } ?: return set(view.copy(endsAt = now() + BUZZ_AGAIN_MS, buzz = buzz.copy(stage = BuzzStage.OPEN, openedAt = now(), waits = emptyMap(), holder = null, turn = buzz.turn + 1)))
        val right = choice == buzz.right
        val points = if (right) BUZZ_WON else -minOf(BUZZ_LOST, holder.score)
        val locked = if (right) buzz.locked else buzz.locked + holder.id
        val open = !right && view.players.any { !it.out && it.id !in locked }
        botAt = now() + 2_500 + random.nextLong(4_000)
        set(
            view.copy(
                endsAt = now() + if (open) BUZZ_AGAIN_MS else BUZZ_SHOW_MS,
                buzz = buzz.copy(wrong = if (right) buzz.wrong else buzz.wrong + holder.id, openedAt = now(), waits = emptyMap(), stage = if (open) BuzzStage.OPEN else BuzzStage.SHOW, locked = locked, picked = choice, gained = points, turn = buzz.turn + 1),
                players = view.players.map { if (it.id == holder.id) it.copy(score = it.score + points, lastPoints = it.lastPoints + points, right = it.right + if (right) 1 else 0) else it },
            ),
        )
    }

    private fun buzzStep() {
        val buzz = view.buzz ?: return
        when (buzz.stage) {
            BuzzStage.READ -> set(view.copy(endsAt = now() + BUZZ_OPEN_MS, buzz = buzz.copy(stage = BuzzStage.OPEN, openedAt = now(), turn = buzz.turn + 1)))
            // Nobody knows it, or nobody dares.
            BuzzStage.OPEN -> set(view.copy(endsAt = now() + BUZZ_SHOW_MS, buzz = buzz.copy(stage = BuzzStage.SHOW, holder = null, gained = 0, turn = buzz.turn + 1)))
            BuzzStage.ANSWER -> judge(buzz, -1)
            BuzzStage.SHOW -> if (buzz.step >= BUZZ_QUESTIONS || view.players.count { !it.out } < 2) ask(view.round + 1) else startBuzz(buzz.step + 1, buzz.wrong)
        }
    }

    private fun buzzTick() {
        val buzz = view.buzz ?: return
        // Whoever had the word is gone: it is open again.
        if (buzz.stage == BuzzStage.ANSWER && view.players.none { it.id == buzz.holder && !it.out }) return set(view.copy(endsAt = now() + BUZZ_AGAIN_MS, buzz = buzz.copy(stage = BuzzStage.OPEN, openedAt = now(), waits = emptyMap(), holder = null, turn = buzz.turn + 1)))
        val bot = view.players.firstOrNull { it.bot && !it.out } ?: return
        if (now() < botAt) return
        if (buzz.stage == BuzzStage.OPEN && bot.id !in buzz.locked && now() >= buzz.openedAt + (buzz.waits[bot.id] ?: 0)) buzz(bot.id, buzz.step)
        else if (buzz.stage == BuzzStage.ANSWER && buzz.holder == bot.id) buzzed(bot.id, buzz.turn, if (random.nextInt(100) < 65) buzz.right else random.nextInt(4))
    }

    /* ---- the bomb: whoever has it solves a quick task and throws it to somebody else, until it blows up */

    private fun bombBefore(index: Int): Boolean =
        !bombed && !inside(index) && (view.settings.bomb || view.settings.surprises) && view.players.count { !it.out } > 1 && !isLast(index) &&
            if (view.settings.minutes > 0) now() >= view.playUntil - view.settings.minutes * 30_000L else index >= (deck.size + 1) / 2

    /** The bomb has its one round, halfway through. */
    private var bombed = false

    private fun light() {
        bombed = true
        moods = random.nextInt(HotMood.entries.size)
        val who = view.players.filter { !it.out }
        set(
            view.copy(
                phase = QuizPhase.BOMB, special = null, estimate = null, task = null, theft = null, sprint = null, rightChoice = null, remarks = emptyMap(), hunted = null, trap = null, endsAt = intro(HOT_INTRO_MS),
                hot = HotBomb(mood = HotMood.entries[moods], holder = who[random.nextInt(who.size)].id, task = HotTasks.next(random)),
                players = view.players.map { it.cleared() },
            ),
        )
    }

    private fun hotStep() {
        val hot = view.hot ?: return
        when (hot.stage) {
            // Nobody is told how long the fuse is.
            HotStage.INTRO -> {
                botAt = now() + 1_500 + random.nextLong(1_500)
                set(view.copy(endsAt = now() + fuse(hot.mood), hot = hot.copy(stage = HotStage.RUN)))
            }
            HotStage.RUN -> {
                val lost = minOf(BOMB * hot.mood.cost, view.players.firstOrNull { it.id == hot.holder }?.score ?: 0)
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
            HotStage.BOOM -> {
                val others = view.players.filter { !it.out }
                if (hot.lap >= HOT_LAPS || others.size < 2) return ask(view.round + 1)
                // The next one goes on at once, and not with the one who was just hit.
                val next = others.filter { it.id != hot.holder }.random(random)
                botAt = now() + 1_500 + random.nextLong(1_500)
                val mood = HotMood.entries[(moods + hot.lap) % HotMood.entries.size]
                set(
                    view.copy(
                        endsAt = now() + fuse(mood), hot = HotBomb(HotStage.RUN, mood = mood, holder = next.id, task = HotTasks.next(random), turn = hot.turn + 1, passes = hot.passes + 1, lap = hot.lap + 1),
                        players = view.players.map { it.cleared() },
                    ),
                )
            }
        }
    }

    private var lastFuse = 0L
    /** With which kind of bomb it began. */
    private var moods = 0

    /** From hardly any time to very long, everything equally likely, and never about as long as the one before. */
    private fun fuse(mood: HotMood): Long {
        if (mood == HotMood.NERVOUS) return 5_000 + random.nextLong(9_000)
        var next: Long
        do next = FUSE_MS + random.nextLong(FUSE_SPAN_MS) while (kotlin.math.abs(next - lastFuse) < 2_500)
        lastFuse = next
        return next
    }

    /** The holder's tap: an answer to the task. */
    @Synchronized
    fun hot(id: String, turn: Int, choice: Int): Boolean {
        val hot = view.hot ?: return false
        if (view.paused || view.phase != QuizPhase.BOMB || hot.stage != HotStage.RUN || hot.holder != id || hot.turn != turn || now() < hot.lockedUntil || now() >= view.endsAt) return false
        val targets = hot.targets(view.players)
        if (choice !in hot.task.choices.indices) return false
        // Solved: it flies off by itself, and nobody knows to whom.
        if (choice == hot.task.right) return throwTo(targets.randomOrNull(random)?.id ?: return false)
        set(view.copy(hot = hot.copy(turn = turn + 1, task = HotTasks.next(random), lockedUntil = now() + LOCKED_MS)))
        return true
    }

    private fun throwTo(id: String): Boolean {
        val hot = view.hot ?: return false
        botAt = now() + 1_200 + random.nextLong(2_200)
        set(
            view.copy(
                hot = hot.copy(holder = id, from = hot.holder, task = HotTasks.next(random), turn = hot.turn + 1, lockedUntil = 0, passes = hot.passes + 1),
                players = if (hot.mood != HotMood.GOLD) view.players else view.players.map { if (it.id == hot.holder) it.copy(score = it.score + HotMood.TIP) else it },
            ),
        )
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
            botAt = now() + 500 + random.nextLong(700)
            hot(holder.id, hot.turn, hot.task.right)
        }
    }

    /* ---- the finale: always a different one than last time */

    /** For the tests; otherwise chance decides. */
    internal var nextFinale: FinaleKind? = null
    private var lastFinale: FinaleKind? = null
    private var finales: List<FinaleKind> = emptyList()
    private val showdowns = ShowdownRules(random) {
        another()?.also { q ->
            used += mark(q)
            onSeen(used.toList())
        }
    }

    private fun side(kind: FinaleKind) = first(kind.name, "${kind.icon} ${kind.title}", Showdown(kind, unit = 0).rules) { startSide(kind) }

    private fun startSide(kind: FinaleKind) {
        view = view.copy(special = null, estimate = null, task = null, theft = null, sprint = null, rightChoice = null, remarks = emptyMap(), hot = null, hunted = null, trap = null, players = view.players.map { it.cleared() })
        set(showdowns.start(view, kind, now()).let { if (isClear) it.copy(endsAt = now() + SHORT_INTRO_MS) else it })
    }

    private fun enterFinale() {
        // Out of a bag: everyone comes once before one comes again, also over several games.
        if (finales.isEmpty()) finales = FinaleKind.drawn.shuffled(random).let { if (it.first() == lastFinale) it.drop(1) + it.first() else it }
        val kind = nextFinale ?: finales.first().also { finales = finales.drop(1) }
        lastFinale = kind
        view = view.copy(
            double = false, special = null, estimate = null, task = null, theft = null, sprint = null, rightChoice = null, remarks = emptyMap(), hot = null, hunted = null, trap = null, finale = kind,
            players = view.players.map { it.cleared().copy(before = it.score) },
        )
        val castle = kind == FinaleKind.CASTLE
        val lines = if (castle) castleRules else Showdown(kind, unit = 0).rules
        first("FINALE${kind.name}", "🏁 Das Finale: ${kind.title}", lines) { if (castle) enterCastle() else startFinale(kind) }
    }

    private fun startFinale(kind: FinaleKind) = set(showdowns.start(view, kind, now()).let { if (isClear) it.copy(endsAt = now() + SHORT_INTRO_MS) else it })

    /** A tap in one of the finales; which one it was for tells [step]. */
    @Synchronized
    fun show(id: String, step: Int, value: Int): Boolean {
        if (view.paused || view.phase != QuizPhase.FINALE && view.phase != QuizPhase.SIDE) return false
        set(showdowns.pick(view, id, step, value, now()) ?: return false)
        if (showdowns.complete(view)) finaleStep()
        return true
    }

    private fun finaleTick() {
        val show = view.showdown ?: return castleTick()
        val bot = view.players.firstOrNull { it.bot && !it.out && it.id !in show.picks && (show.kind != FinaleKind.HIGHER || show.alive(it.id)) }
        if (bot != null && now() >= botAt) showdowns.bot(view, bot.id, now())?.let(::set)
        if (showdowns.complete(view)) finaleStep()
    }

    private fun finaleStep() {
        if (view.castle != null) return castleStep()
        botAt = now() + 1_500 + random.nextLong(4_000)
        val next = showdowns.step(view, now())
        if (next.showdown == null && next.phase == QuizPhase.SIDE) ask(view.round + 1) else set(next)
    }

    private fun enterCastle() {
        val people = view.players.filter { !it.out }
        val top = view.players.maxOf { it.score }
        set(
            view.copy(
                phase = QuizPhase.FINALE, endsAt = intro(CASTLE_INTRO_MS),
                // Big enough that everybody can still win.
                castle = Castle(unit = (top / 12 / 50 * 50).coerceAtLeast(100), inside = people.map { it.id }.toSet(), shield = view.leading?.id),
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
                castle = castle.copy(
                    inside = emptySet(), loot = emptyMap(),
                    text = "Alucard ist wach! Die Beute ist weg, und jeder hier drin verliert noch ein Fünftel seiner Punkte." +
                        castle.shield?.takeIf { it in inside }?.let { " Nur ${names[it]} kommt mit dem Schrecken davon." }.orEmpty(),
                ),
                players = view.players.map { if (it.id in inside && it.id != castle.shield) it.copy(score = it.score - it.score / 5) else it },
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
        }.sortedBy { it.first }.map { it.second }.let { wheel.deal(it, count, QuizWheel::of) }
    }

    /** Short, so that many fit into the app's memory. */
    private fun mark(q: QuizQuestion) = Integer.toHexString((q.text + q.clip?.id.orEmpty()).hashCode())

    /** The announcement is over: the answers appear and the clock runs. */
    private fun open() {
        val time = view.millis
        botAt = now() + (if (view.task != null) 9_000 else 2_500) + random.nextLong(time / 2)
        // Time to think: the clock starts only when somebody has finished.
        set(view.copy(phase = QuizPhase.QUESTION, endsAt = now() + if (view.task != null) THINK_MS else time))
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
    val rules: List<String> get() = if (view.settings.rounds == 0 && view.settings.minutes == 0) listOf("Heute gibt es nur das Finale. Welches, entscheidet der Zufall.", "Alle starten mit $ONLY_FINALE Punkten.") else listOf(
        if (handheld) "Frage und Antworten stehen auf jedem Handy. Tipp die richtige an." else "Die Frage steht auf dem großen Bildschirm, am Handy tippst du die Antwort an.",
        "Du hast ${view.settings.seconds} Sekunden. Je schneller du richtig liegst, desto mehr Punkte.",
        "Mehrere Richtige in Folge bringen Bonus, die letzte Frage zählt doppelt.",
    ) + listOfNotNull(
        "Gespielt wird ${view.settings.minutes} Minuten. Die besten zehn kommen auf die Bestenliste.".takeIf { QuizBoard.counts(view.settings) },
        "Bei Schätzfragen tippst du eine Zahl ein. Wer am nächsten dran ist, bekommt am meisten.".takeIf { view.settings.estimates || view.settings.surprises },
        "💣 Zur Halbzeit kommt die Bombenrunde. Jedes neue Spiel wird vorher erklärt und startet erst, wenn alle „Verstanden“ tippen.".takeIf { view.settings.bomb || view.settings.surprises },
        "Zwischendurch kommen Sonderrunden: Punkteklau, Wahr-oder-falsch-Rennen, Nebelfragen und mehr. Wann, weiß keiner.".takeIf { view.settings.surprises },
        "🧩 Beim Zuordnen, Sortieren und Heraussuchen läuft keine Uhr. Erst wenn der Erste fertig ist, haben die anderen noch ${LATE_MS / 1000} Sekunden.".takeIf { view.settings.forms },
        "🏁 Nach der letzten Frage kommt immer ein Finale, jedes Mal ein anderes, und alle sind dabei. Wer führt, hat einen kleinen Vorsprung. Verloren hat noch keiner.".takeIf { view.players.size > 1 },
        "Im Team zählt der Schnitt aller Punkte.".takeIf { view.settings.teams },
    )

    val castleRules: List<String> get() = listOf(
        "Ihr geht alle zusammen hinein. In jedem Raum liegt mehr Gold als im letzten.",
        "Nach jedem Raum entscheidest du geheim: raus mit der Beute oder tiefer hinein.",
        "Wacht Alucard auf, ist die Beute weg, und ein Fünftel der Punkte dazu. Je tiefer, desto eher.",
        "Und irgendwo hängt ein Spiegel, der alles auf den Kopf stellt …",
    ) + listOfNotNull(view.castle?.shield?.let { id -> view.players.firstOrNull { it.id == id } }?.let { "Vorsprung für ${it.name}: Wacht Alucard auf, bleiben die eigenen Punkte." })

    /** What comes after this question. */
    @get:Synchronized
    val upNext: String get() {
        val next = deck.getOrNull(view.round + 1).takeIf { !overAfterThis } ?: return if (view.finaleAhead) "Gleich beginnt das Finale! Welches? Das weiß nicht einmal der Showmaster. 🏁" else "Gleich kommt die Siegerehrung."
        return if (isLast(view.round + 1)) "Als Nächstes: die letzte Frage. Sie zählt doppelt!"
        else "Als Nächstes: ${if (bombBefore(view.round + 1)) "die Bombenrunde! 💣" else if (buzzBefore(view.round + 1)) "Finger an den Buzzer! 🔴" else if (view.round + 1 in guesses) ESTIMATE_TITLE else if (view.round + 1 in forms) "etwas zum ${forms.getValue(view.round + 1).verb} 🧩" else if (specials[view.round + 1] != null) "eine Sonderrunde 👀" else next.category}"
    }

    private val overAfterThis: Boolean get() = view.double || view.round + 1 >= deck.size

    /** 0 when it goes by time: nobody knows how many it will be. */
    val rounds: Int get() = if (view.settings.minutes > 0) 0 else if (deck.isEmpty()) view.settings.rounds else deck.size

    /** The first answer counts. */
    @Synchronized
    fun answer(id: String, round: Int, choice: Int, took: Long? = null): Boolean {
        val v = view
        if (v.paused || v.phase != QuizPhase.QUESTION || v.round != round || choice !in v.choices.indices && !(choice == PASS && v.mayPass)) return false
        val time = timeLeft(took) ?: return false
        val player = v.players.firstOrNull { it.id == id } ?: return false
        if (player.choice != null) return false
        // What the majority thinks shows only at the end, and so does who was first.
        if (v.voting || choice == PASS) {
            set(v.copy(players = v.players.map { if (it.id == id) it.copy(choice = choice, took = v.millis - time) else it }))
            if (everyoneAnswered()) reveal()
            return true
        }
        val correct = choice == rightNow
        val played = v.played[id]
        if (played != null && choice in played.hidden) return false
        if (played?.joker == QuizJoker.CHANCE && !correct && played.hidden.isEmpty()) {
            set(v.copy(played = v.played + (id to played.copy(hidden = setOf(choice)))))
            return true
        }
        if (played?.joker == QuizJoker.KICK && !correct) sitOut += id
        val left = time / v.millis.toDouble()
        val streak = if (correct) player.streak + 1 else 0
        // From the second right answer in a row on there is something on top.
        val bonus = ((streak - 1).coerceIn(0, 3)) * 50
        val points = when {
            v.special == QuizSpecial.FIRST -> 0
            v.special == QuizSpecial.ALLIN -> (player.score / 4).coerceAtMost(1_500).let { if (correct) it.coerceAtLeast(500) else -it }
            v.trap == choice -> -minOf(TRAPPED, player.score)
            v.special == QuizSpecial.RISK -> if (correct) 1_000 else -minOf(RISKED, player.score)
            correct -> (600 + (400 * left).toInt() + bonus) * (if (v.special == QuizSpecial.COMEBACK && v.ranking.indexOfFirst { it.id == id } >= (v.players.size + 1) / 2) 2 else v.times) * if (played?.joker == QuizJoker.DOUBLE) 2 else 1
            else -> 0
        }
        set(
            v.copy(
                players = v.players.map {
                    if (it.id != id) it else it.copy(choice = choice, took = v.millis - time, streak = streak, lastPoints = points, score = it.score + points, right = it.right + if (correct) 1 else 0, jokers = if (v.settings.jokers && streak > 0 && streak % 3 == 0 && !it.bot && v.players.size > 1 && it.jokers.none { j -> j.prank }) it.jokers + QuizJoker.pranks.random(random) else it.jokers)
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

    /** An answer to a question without four choices to tap; what it is worth shows when everyone's is in. */
    @Synchronized
    fun solve(id: String, round: Int, answer: List<Int>): Boolean {
        val v = view
        val task = v.task ?: return false
        if (v.paused || v.phase != QuizPhase.QUESTION || v.round != round || !task.valid(answer) || now() > v.endsAt + grace) return false
        val player = v.players.firstOrNull { it.id == id } ?: return false
        if (player.solved != null) return false
        val first = v.relaxed && !player.bot
        set(v.copy(endsAt = if (first) minOf(v.endsAt, now() + LATE_MS) else v.endsAt, players = v.players.map { if (it.id == id) it.copy(solved = answer, choice = GUESSED) else it }))
        if (everyoneAnswered()) reveal()
        return true
    }

    private fun QuizView.withTasks(task: QuizTask): QuizView = copy(
        rightChoice = CLOSEST,
        players = players.map { p ->
            val share = p.solved?.let(task::share) ?: return@map p.copy(streak = 0)
            val perfect = share >= 1.0
            val points = (share * TASK_POINTS).toInt() / 10 * 10 + if (perfect) PERFECT else 0
            p.copy(choice = if (perfect) CLOSEST else GUESSED, lastPoints = points, score = p.score + points, right = p.right + if (perfect) 1 else 0, streak = if (perfect) p.streak + 1 else 0)
        },
    )

    /* ---- stealing: the fastest right answer */

    /** false: there is nobody to steal, or nothing to take. */
    private fun startTheft(): Boolean {
        val thief = view.players.filter { !it.out && it.choice != null && it.choice == view.rightChoice }.minByOrNull { it.took } ?: return false
        val next = view.copy(phase = QuizPhase.STEAL, theft = Theft(thief.id), remarks = emptyMap(), endsAt = now() + STEAL_MS, players = view.players.map { it.copy(lastPoints = 0) })
        if (next.victims.isEmpty()) return false
        botAt = now() + 1_500 + random.nextLong(2_000)
        set(next)
        return true
    }

    /** [victim]: the place among those there are to choose from. */
    @Synchronized
    fun steal(id: String, round: Int, victim: Int): Boolean {
        val theft = view.theft ?: return false
        if (view.paused || view.phase != QuizPhase.STEAL || theft.victim != null || theft.thief != id || view.round != round) return false
        take(view.victims.getOrNull(victim) ?: return false)
        return true
    }

    private fun take(victim: QuizPlayer) {
        val theft = view.theft ?: return
        val taken = minOf(STOLEN, victim.score)
        set(
            view.copy(
                theft = theft.copy(victim = victim.id, taken = taken), endsAt = now() + STOLEN_MS,
                players = view.players.map { if (it.id == theft.thief) it.copy(score = it.score + taken, lastPoints = taken) else if (it.id == victim.id) it.copy(score = it.score - taken, lastPoints = -taken) else it },
            ),
        )
    }

    /** Whoever cannot decide takes it from the richest. */
    private fun theftStep() {
        val richest = view.victims.maxByOrNull { it.score }
        if (view.theft?.victim == null && richest != null) take(richest) else onward()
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

    /** Whoever voted like most of the others gets points; a vote alone is worth nothing. */
    private fun QuizView.withVotes(): QuizView {
        val votes = players.mapNotNull { it.choice }.groupingBy { it }.eachCount()
        val most = (if (special == QuizSpecial.MINORITY) votes.values.minOrNull() else votes.values.maxOrNull()) ?: 0
        val top = if (special == QuizSpecial.MINORITY) votes.filterValues { it == most }.keys else if (most > 1) votes.filterValues { it == most }.keys else emptySet()
        return copy(
            rightChoice = votes.entries.firstOrNull { it.value == most }?.key ?: 0,
            players = players.map { p -> p.plus((if (p.choice in top) VOTED else 0) + if (special == QuizSpecial.STAGE && p.id == hunted) BRAVE else 0) },
        )
    }

    private fun QuizView.withFirst(): QuizView {
        val first = if (special == QuizSpecial.FIRST) players.filter { it.choice == rightChoice && !it.out }.minByOrNull { it.took } else null
        return if (first == null) this else copy(players = players.map { if (it.id == first.id) it.copy(lastPoints = FIRST_POINTS, score = it.score + FIRST_POINTS) else it })
    }

    private fun QuizPlayer.plus(points: Int) = if (points == 0) this else copy(lastPoints = lastPoints + points, score = score + points)

    private fun QuizView.withPot(): QuizView {
        if (pot == 0 || special != QuizSpecial.POT && !double) return this
        val knew = players.filter { it.choice == rightChoice && !it.out }
        if (knew.isEmpty()) return this
        val share = pot / knew.size / 10 * 10
        return copy(players = players.map { p -> if (knew.any { it.id == p.id }) p.plus(share) else p })
    }

    private fun QuizView.withBounty(): QuizView {
        val prey = players.firstOrNull { it.id == hunted } ?: return this
        val knew = prey.choice == rightChoice
        val hunters = players.filter { it.id != prey.id && it.choice == rightChoice && !it.out && (!knew || it.took < prey.took) }
        // Whoever nobody beats keeps the money.
        val paid = if (hunters.isEmpty() && knew) listOf(prey) else hunters
        return copy(players = players.map { p -> if (paid.any { it.id == p.id }) p.plus(BOUNTY) else p })
    }

    private val writer = QuizMaster()

    private fun reveal() {
        val number = view.estimate
        val task = view.task
        val counted = if (view.voting) view.withVotes() else if (task != null) view.withTasks(task) else if (number != null) view.withGuesses(number.number) else view.copy(
            // Who did not answer loses the streak.
            players = view.players.map { if (it.choice == null) it.copy(streak = 0) else it },
            rightChoice = rightNow,
        ).withFirst().withPot().withBounty().withThieves().let { it.fate?.settle(it) ?: it }
        val over = counted.copy(phase = QuizPhase.REVEAL).let { it.copy(stats = QuizRecord.after(it)) }
        val told = over.copy(remarks = over.settings.tone?.let { writer.remarks(over, it, handheld) }.orEmpty())
        set(told.copy(endsAt = now() + told.revealMs))
    }

    private fun potIsPaid() = view.special == QuizSpecial.POT && view.players.any { it.choice == view.rightChoice && !it.out }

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
                // A bigger round does not wait for one phone for ever; it is back in as soon as it returns.
                goesOn == null && view.missing.isNotEmpty() && waitedEnough() -> resume()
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
        if (view.phase == QuizPhase.BUZZ) buzzTick()
        // Whoever has left is not waited for.
        if (view.phase == QuizPhase.EXPLAIN && view.explain?.brief == false && view.unclear.isEmpty()) return clear()
        if (view.phase == QuizPhase.BOMB) hotTick()
        if (view.phase == QuizPhase.SPRINT) sprintTick()
        if (view.phase == QuizPhase.FINALE || view.phase == QuizPhase.SIDE) finaleTick()
        if (view.phase == QuizPhase.STEAL && view.theft?.victim == null && now() >= botAt && view.players.any { it.bot && it.id == view.theft?.thief }) theftStep()
        if (now() < view.endsAt) return
        if (now() < view.endsAt + TALK_MS && view.phase != QuizPhase.QUESTION && view.hot?.stage != HotStage.RUN && talking()) return
        when (view.phase) {
            QuizPhase.EXPLAIN -> clear()
            QuizPhase.READY -> open()
            QuizPhase.QUESTION -> reveal()
            QuizPhase.BUZZ -> buzzStep()
            QuizPhase.BOMB -> hotStep()
            QuizPhase.STEAL -> theftStep()
            QuizPhase.SPRINT -> sprintStep()
            QuizPhase.FINALE, QuizPhase.SIDE -> finaleStep()
            QuizPhase.REVEAL -> next()
            else -> Unit
        }
    }

    /** Somebody wants to go on. It goes on as soon as more than half want that. */
    @Synchronized
    fun skip(id: String): Boolean {
        if (view.paused || view.phase == QuizPhase.LOBBY || view.phase == QuizPhase.END) return false
        val voted = view.withSkip(id) ?: return false
        if (voted.skipped) next() else if (voted != view) set(voted)
        return true
    }

    /** The button on the big screen. */
    fun screenNext(self: String?) {
        if (view.paused || view.players.count { !it.out && !it.bot && !it.away } < 2) next() else self?.let(::skip)
    }

    /** Skips the wait. */
    @Synchronized
    fun next() {
        if (view.paused) return resume()
        when (view.phase) {
            QuizPhase.EXPLAIN -> clear()
            QuizPhase.READY -> open()
            QuizPhase.QUESTION -> reveal()
            QuizPhase.REVEAL -> if (view.special != QuizSpecial.STEAL || !startTheft()) onward()
            QuizPhase.BUZZ -> buzzStep()
            QuizPhase.BOMB -> hotStep()
            QuizPhase.STEAL -> theftStep()
            QuizPhase.SPRINT -> sprintStep()
            QuizPhase.FINALE, QuizPhase.SIDE -> finaleStep()
            else -> Unit
        }
    }

    /** From one question to the next, or to the end. */
    private fun onward() {
        // What was paid out is gone; the rest waits for the next question.
        if (potIsPaid()) view = view.copy(pot = 0)
        if (overAfterThis) goOnward() else breather(::goOnward)
    }

    private fun goOnward(): Unit = when {
        overAfterThis -> if (view.finaleAhead) enterFinale() else set(view.copy(phase = QuizPhase.END, complete = true, task = null, theft = null))
        bombBefore(view.round + 1) -> first(
            "BOMB", "💣 Die Bombenrunde",
            listOf(
                "Einer hat die Bombe, und keiner weiß, wann sie hochgeht. $HOT_LAPS Bomben hintereinander!",
                "Hast du sie, lös am Handy schnell die Aufgabe. Falsch heißt: neue Aufgabe und kurz warten.",
                "Richtig heißt: Sie fliegt sofort weiter, zufällig zu irgendwem. Vielleicht kommt sie gleich wieder!",
                "Bei wem sie hochgeht, der verliert $BOMB Punkte. Alle anderen bekommen $SURVIVED. Und nicht jede Bombe ist gleich …",
            ),
        ) { light() }
        buzzBefore(view.round + 1) -> first(
            "BUZZ", "🔴 Die Buzzer-Runde",
            listOf(
                "$BUZZ_QUESTIONS Fragen. Am Handy hast du einen großen Buzzer. Wer zuerst drückt, darf antworten, und zwar ganz allein.",
                "Danach hast du ${BUZZ_ANSWER_MS / 1000} Sekunden für die richtige Antwort. Sie bringt $BUZZ_WON Punkte.",
                "Falsch oder zu langsam kostet $BUZZ_LOST Punkte, und bei der nächsten Buzzer-Frage schaust du auch noch zu. Raten lohnt sich also nicht!",
                "Erst lesen, dann drücken: Wer vor dem grünen Licht drückt, ist gesperrt und verliert $BUZZ_EARLY. Wer schon oft dran war, muss kurz warten.",
            ),
        ) { startBuzz(1) }
        specials[view.round + 1] == QuizSpecial.SPRINT && !isLast(view.round + 1) -> first(
            "SPRINT", "🏃 Wahr oder falsch?",
            listOf("Du bekommst eine Behauptung nach der anderen und tippst: stimmt oder falsch.", "Alle spielen gleichzeitig, jeder in seinem Tempo, ${SPRINT_MS / 1000} Sekunden lang.", "Richtig bringt ${Sprint.EACH} Punkte, falsch kostet ${Sprint.EACH}. Blind tippen bringt also nichts."),
        ) { startSprint() }
        specials[view.round + 1] == QuizSpecial.HIGHER && !isLast(view.round + 1) -> side(FinaleKind.HIGHER)
        specials[view.round + 1] == QuizSpecial.BOXES && !isLast(view.round + 1) -> side(FinaleKind.BOXES)
        specials[view.round + 1] == QuizSpecial.MAP && !isLast(view.round + 1) -> side(FinaleKind.MAP)
        specials[view.round + 1] == QuizSpecial.CUP && !isLast(view.round + 1) && view.players.count { !it.out } > 1 -> side(FinaleKind.CUP)
        specials[view.round + 1] == QuizSpecial.LAST && !isLast(view.round + 1) && view.players.count { !it.out } > 1 -> side(FinaleKind.LAST)
        else -> ask(view.round + 1)
    }

    /** Ends the round early; the points so far decide. */
    @Synchronized
    fun finish() {
        if (!view.playing) return
        pausedByHand = false
        set(view.copy(phase = QuizPhase.END, pausedAt = null, pausedBy = null, goesOnAt = null, hot = null, buzz = null, explain = null, castle = null, task = null, theft = null, showdown = null, sprint = null))
    }

    /** Back to the lobby with the same people. */
    @Synchronized
    fun lobby() {
        pausedByHand = false
        set(QuizView(settings = view.settings, players = view.players.map { it.cleared().copy(score = 0, right = 0, streak = 0, out = false, before = null) }))
    }

    companion object {
        val BOT = QuizPlayer("alucard", "Alucard", 0, avatar = "🧛", bot = true)
        /** More than this no phone is given back for its way through the network. */
        private const val MAX_DELAY = 1_500L
        const val MAX_PLAYERS = 16
        /** With so many phones still there the others go on without a missing one, after so long. */
        const val PATIENT_UNTIL = 3
        const val PATIENCE_MS = 10_000L
        const val MAX_NAME = 14
        const val TALK_MS = 9_000L
        const val REVEAL_MS = 13_000L
        const val REVEAL_LONG_MS = 18_000L
        const val READY_MS = 4_000L
        /** The name of the next game, big, then three, two, one. */
        const val ANNOUNCE_MS = 6_000L
        private const val ORDINARY = "QUESTIONS"
        val AVATARS = QuizFaces.all
        const val ESTIMATE_TITLE = "Schätzfrage"
        /** Everyone's points when only the finale is played. */
        const val ONLY_FINALE = 3_000
        /** At the longest; the others get this much once the first one has finished. */
        const val THINK_MS = 180_000L
        const val LATE_MS = 40_000L
        private const val TASK_POINTS = 1_000
        private const val PERFECT = 250
        const val POLL_TITLE = "Wer von euch?"
        /** Not answering, where a wrong answer costs something. */
        const val PASS = 9
        const val BOUNTY = 400
        const val TRAPPED = 400
        const val POT_EACH = 200
        const val RISKED = 500
        const val VOTED = 400
        const val STAGE_MS = 60_000L
        const val BRAVE = 400
        const val FIRST_POINTS = 1_200
        /** More than anybody gets through. */
        private const val SPRINT_CLAIMS = 90
        const val SPRINT_INTRO_MS = 6_000L
        const val SPRINT_MS = 45_000L
        const val SPRINT_SHOW_MS = 10_000L
        const val SPRINT_BEST = 200
        const val STOLEN = 500
        const val STEAL_MS = 12_000L
        const val STOLEN_MS = 7_500L
        const val BOMB = 500
        const val SURVIVED = 100
        /** Not allowed to answer this one. */
        const val SAT_OUT = 8
        /** Shorter games keep to one of a kind. */
        private const val LONG_FROM = 15
        /** Games with several rounds of their own. */
        private val ALONE = setOf(QuizSpecial.SPRINT, QuizSpecial.HIGHER, QuizSpecial.BOXES, QuizSpecial.LAST, QuizSpecial.CUP, QuizSpecial.MAP)
        private const val BREAK_EVERY = 4
        const val BREAK_MS = 25_000L
        private const val BUZZ_EVERY = 8
        const val BUZZ_EARLY = 200
        private const val BUZZ_LISTEN_MS = 2_500L
        /** A song needs a moment until somebody knows it, whatever time the other questions have. */
        const val SONG_SECONDS = 20
        /** For every time somebody had the word more often than the others. */
        private const val BUZZ_WAIT_MS = 1_500L
        const val BUZZ_QUESTIONS = 7
        const val BUZZ_WON = 700
        const val BUZZ_LOST = 400
        const val BUZZ_OPEN_MS = 20_000L
        const val BUZZ_AGAIN_MS = 12_000L
        const val BUZZ_ANSWER_MS = 6_000L
        const val BUZZ_SHOW_MS = 7_000L
        /** So many bombs go off in their round. */
        const val HOT_LAPS = 4
        /** Nobody has to wait for ever for an OK. */
        const val EXPLAIN_MS = 90_000L
        const val SHORT_INTRO_MS = 2_500L
        const val HOT_INTRO_MS = 6_000L
        private const val FUSE_MS = 8_000L
        private const val FUSE_SPAN_MS = 37_000L
        const val LOCKED_MS = 1_200L
        const val BOOM_MS = 8_500L
        const val CASTLE_INTRO_MS = 14_000L
        const val SHOW_MS = 5_500L
        const val CHOOSE_MS = 12_000L
        const val DONE_MS = 9_000L
        private const val MIRROR_FROM = 3
        /** More questions than anyone gets through in a minute. */
        private const val PER_MINUTE = 6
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
