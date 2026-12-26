package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class QuizPhase { LOBBY, QUESTION, REVEAL, END }

internal data class QuizSettings(
    val rounds: Int = 10,
    val seconds: Int = 20,
    val teams: Boolean = false,
    /** Empty: all of them. */
    val categories: Set<String> = emptySet(),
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
) {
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
    private val onChange: (QuizView) -> Unit = {},
) {
    var view = QuizView()
        private set
    private var deck: List<QuizQuestion> = emptyList()
    private val used = HashSet<String>()

    private fun set(next: QuizView) {
        view = next
        onChange(next)
    }

    /** The new player's id, or null when the name is empty or the room is full. */
    @Synchronized
    fun join(name: String): String? {
        val clean = name.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)
        if (clean.isEmpty() || view.players.size >= MAX_PLAYERS) return null
        var unique = clean
        var n = 2
        while (view.players.any { it.name.equals(unique, ignoreCase = true) }) unique = "${clean.take(MAX_NAME - 2)} ${n++}"
        val id = (1..20).map { ID_CHARS[java.security.SecureRandom().nextInt(ID_CHARS.length)] }.joinToString("")
        val team = if (view.players.count { it.team == 0 } <= view.players.count { it.team == 1 }) 0 else 1
        set(view.copy(players = view.players + QuizPlayer(id, unique, team)))
        return id
    }

    @Synchronized
    fun remove(id: String) = set(view.copy(players = view.players.filterNot { it.id == id }))

    @Synchronized
    fun changeTeam(id: String) = set(view.copy(players = view.players.map { if (it.id == id) it.copy(team = 1 - it.team) else it }))

    @Synchronized
    fun change(settings: QuizSettings) {
        if (view.phase == QuizPhase.LOBBY) set(view.copy(settings = settings))
    }

    @Synchronized
    fun start() {
        if (view.players.isEmpty() || view.phase == QuizPhase.QUESTION || view.phase == QuizPhase.REVEAL) return
        val fitting = questions.filter { view.settings.categories.isEmpty() || it.category in view.settings.categories }
        // Questions already seen this evening come back only when there are no others left.
        if (fitting.count { it.text !in used } < view.settings.rounds) used.removeAll(fitting.map { it.text }.toSet())
        deck = fitting.filter { it.text !in used }.shuffled(random).take(view.settings.rounds)
        set(view.copy(players = view.players.map { it.copy(score = 0, lastPoints = 0, right = 0, choice = null) }))
        ask(0)
    }

    private fun ask(index: Int) {
        val q = deck[index]
        used += q.text
        val choices = (q.wrong + q.right).shuffled(random)
        set(
            view.copy(
                phase = QuizPhase.QUESTION, round = index, question = q.text, category = q.category, choices = choices, rightChoice = null,
                endsAt = now() + view.settings.seconds * 1000L, players = view.players.map { it.copy(choice = null, lastPoints = 0) },
            ),
        )
    }

    val rounds: Int get() = if (deck.isEmpty()) view.settings.rounds else deck.size

    /** The first answer counts. */
    @Synchronized
    fun answer(id: String, round: Int, choice: Int): Boolean {
        val v = view
        if (v.phase != QuizPhase.QUESTION || v.round != round || choice !in v.choices.indices || now() > v.endsAt) return false
        val player = v.players.firstOrNull { it.id == id } ?: return false
        if (player.choice != null) return false
        val correct = v.choices[choice] == deck[v.round].right
        val left = (v.endsAt - now()).coerceAtLeast(0) / (v.settings.seconds * 1000.0)
        val points = if (correct) 500 + (500 * left).toInt() else 0
        set(
            v.copy(
                players = v.players.map {
                    if (it.id != id) it else it.copy(choice = choice, lastPoints = points, score = it.score + points, right = it.right + if (correct) 1 else 0)
                },
            ),
        )
        if (view.players.all { it.choice != null }) reveal()
        return true
    }

    private fun reveal() = set(
        view.copy(phase = QuizPhase.REVEAL, rightChoice = view.choices.indexOf(deck[view.round].right), endsAt = now() + REVEAL_MS),
    )

    /** Called a few times a second. */
    @Synchronized
    fun tick() {
        if (now() < view.endsAt) return
        if (view.phase == QuizPhase.QUESTION) reveal() else if (view.phase == QuizPhase.REVEAL) next()
    }

    /** Skips the wait. */
    @Synchronized
    fun next() {
        when (view.phase) {
            QuizPhase.QUESTION -> reveal()
            QuizPhase.REVEAL -> if (view.round + 1 < deck.size) ask(view.round + 1) else set(view.copy(phase = QuizPhase.END))
            else -> Unit
        }
    }

    /** Back to the lobby with the same people. */
    @Synchronized
    fun lobby() = set(QuizView(settings = view.settings, players = view.players.map { it.copy(score = 0, lastPoints = 0, right = 0, choice = null) }))

    companion object {
        const val MAX_PLAYERS = 16
        const val MAX_NAME = 14
        const val REVEAL_MS = 9_000L
        private const val ID_CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
    }
}
