package com.nuvio.tv.ui.screens.curio

import com.nuvio.tv.core.curio.contract.CurioDiceFilter
import com.nuvio.tv.core.curio.contract.CurioDiceLoosen
import com.nuvio.tv.core.curio.contract.CurioDiceResult
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioRating
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Where the dice sheet is: choosing filters, spinning, showing the pick, or showing that nothing matches. */
enum class DicePhase { Filters, Spinning, Reveal, NoMatch }

/**
 * The questions the dice asks one card at a time, then the summary card (Ready) that holds the answers and the
 * Roll button. Genre and Era are asked only when "More filters" is chosen.
 */
enum class DiceStep { Type, Mood, Length, Genre, Era, Ready }

data class DiceState(
    val open: Boolean = false,
    val phase: DicePhase = DicePhase.Filters,
    val filter: CurioDiceFilter = CurioDiceFilter(),
    val genres: List<String> = emptyList(),
    /** How many titles the filters match right now. */
    val matches: Int = 0,
    /** The title on show. Null until the first roll lands. */
    val current: CurioPick? = null,
    /** Earlier rolls this session, oldest first, not counting [current]. */
    val history: List<CurioPick> = emptyList(),
    /** How many times the dice was rolled again this session. */
    val rerolls: Int = 0,
    /** Posters for the reel to spin through, loaded ahead of time. */
    val reel: List<CurioPick> = emptyList(),
    /** Set when nothing matches, or only a few do: the one filter to drop to get more. */
    val loosen: CurioDiceLoosen? = null,
    /** Counts every roll, so the screen can tell a new roll from the same one drawn again. */
    val rollId: Int = 0,
    /** The title the reel is about to land on, set while it spins. */
    val landing: CurioPick? = null,
    /** The question on screen while the phase is Filters. */
    val step: DiceStep = DiceStep.Type,
    /** Whether Genre and Era are asked too. */
    val more: Boolean = false,
    /** Set once the questions have been answered or a roll was made, so the sheet reopens on its summary. */
    val answered: Boolean = false,
    /** True while one answer is being changed from the summary, so answering it goes straight back there. */
    val editing: Boolean = false,
    /** A few titles that match the answers so far, for the covers beside them. */
    val preview: List<CurioPick> = emptyList(),
) {
    /** The questions in the order they are asked. */
    val questions: List<DiceStep>
        get() = listOf(DiceStep.Type, DiceStep.Mood, DiceStep.Length) + if (more) listOf(DiceStep.Genre, DiceStep.Era) else emptyList()

    /** The "Rolled before" strip appears after three rerolls. */
    val showHistory: Boolean get() = rerolls >= 3 && history.isNotEmpty()
    val canRoll: Boolean get() = matches > 0
    val fewMatches: Boolean get() = matches in 1..4
}

/**
 * The dice, apart from the screen.
 *
 * Roll the dice picks one title that fits the viewer's taste at random. The filters and everything rolled
 * are kept for the session, so closing the sheet and opening it again picks up where it was.
 *
 * Every roll comes back with up to four backups. A reroll uses those first and only asks the source again
 * when they are gone, so it is instant, and nothing comes up twice in a session.
 */
class CurioDiceModel(
    private val source: CurioPicksSource,
    private val scope: CoroutineScope,
    /** How long the reel spins before the pick shows. Zero skips it, for reduced motion. */
    private val spinMs: Long = SPIN_MS,
) {
    private val _state = MutableStateFlow(DiceState())
    val state: StateFlow<DiceState> = _state.asStateFlow()

    private val rolled = LinkedHashSet<String>()
    private val backups = ArrayDeque<CurioPick>()
    private var job: Job? = null
    private var reduceMotion = false

    /** Opens the sheet on its filters, or on the last pick when there is one. */
    fun open(reducedMotion: Boolean = false) {
        reduceMotion = reducedMotion
        val s = _state.value
        _state.value = s.copy(
            open = true,
            phase = if (s.current != null) DicePhase.Reveal else DicePhase.Filters,
            // A first visit starts at the first question; after that it opens on the summary of the last answers.
            step = if (s.answered) DiceStep.Ready else DiceStep.Type,
            editing = false,
            genres = source.diceGenres(),
            matches = source.diceMatches(s.filter),
            preview = source.diceSample(s.filter, PREVIEW_SIZE),
        )
        if (s.current == null) refreshMatches()
    }

    /**
     * Opens the sheet on its summary with only [genre] chosen, as "Roll one like this" on Watch stats asks. A genre the
     * dice does not know leaves the answers as they were.
     */
    fun openWithGenre(genre: String, reducedMotion: Boolean = false) {
        val known = source.diceGenres().firstOrNull { it.equals(genre, ignoreCase = true) }
        if (known != null) {
            backups.clear()
            _state.value = _state.value.copy(
                filter = CurioDiceFilter(genre = known, kind = null),
                more = true,
                answered = true,
                current = null,
                history = emptyList(),
                rerolls = 0,
                loosen = null,
            )
        }
        open(reducedMotion)
    }

    /** Closes the sheet. The filters and the rolls stay for the session. */
    fun close() {
        job?.cancel()
        val s = _state.value
        _state.value = s.copy(open = false, phase = if (s.current != null && s.phase == DicePhase.Spinning) DicePhase.Reveal else s.phase)
    }

    /** Back closes the reveal, then the sheet. Returns true when it did something. */
    fun back(): Boolean {
        val s = _state.value
        if (!s.open) return false
        when (s.phase) {
            DicePhase.Reveal, DicePhase.NoMatch -> {
                job?.cancel()
                _state.value = s.copy(phase = DicePhase.Filters, step = DiceStep.Ready, answered = true, editing = false, matches = source.diceMatches(s.filter))
            }
            DicePhase.Spinning -> {
                job?.cancel()
                _state.value = s.copy(phase = if (s.current != null) DicePhase.Reveal else DicePhase.Filters)
            }
            DicePhase.Filters -> {
                // Back steps to the question before; the first question and the summary close the sheet.
                val index = s.questions.indexOf(s.step)
                if (s.step == DiceStep.Ready || index <= 0 || s.editing) {
                    if (s.editing) _state.value = s.copy(step = DiceStep.Ready, editing = false) else close()
                } else {
                    _state.value = s.copy(step = s.questions[index - 1])
                }
            }
        }
        return true
    }

    fun setFilter(filter: CurioDiceFilter) {
        // Backups were drawn for the old filters, so they no longer apply.
        backups.clear()
        _state.value = _state.value.copy(
            filter = filter,
            matches = source.diceMatches(filter),
            preview = source.diceSample(filter, PREVIEW_SIZE),
            loosen = null,
        )
        refreshMatches()
    }

    /** An answer to the question on screen: keeps it, and moves to the next question, or back to the summary. */
    fun answer(filter: CurioDiceFilter) {
        setFilter(filter)
        val s = _state.value
        val next = if (s.editing) DiceStep.Ready else s.questions.getOrNull(s.questions.indexOf(s.step) + 1) ?: DiceStep.Ready
        _state.value = s.copy(step = next, editing = false, answered = s.answered || next == DiceStep.Ready)
    }

    /** Opens one question again from the summary. */
    fun goToStep(step: DiceStep) {
        _state.value = _state.value.copy(step = step, editing = true)
    }

    /** Adds Genre and Era to the questions and asks Genre next. */
    fun moreFilters() {
        _state.value = _state.value.copy(more = true, step = DiceStep.Genre, editing = false)
    }

    /** How many titles would match if the answer to a question were [filter]. For the counts beside each option. */
    fun countFor(filter: CurioDiceFilter): Int = source.diceMatches(filter)

    /** Drops the filter the engine suggested, to get more matches. */
    fun loosen() {
        val suggestion = _state.value.loosen ?: return
        val f = _state.value.filter
        setFilter(
            when (suggestion.field) {
                "genre" -> f.copy(genre = null)
                "era" -> f.copy(era = null)
                "length" -> f.copy(length = null)
                "mood" -> f.copy(mood = null)
                else -> f.copy(kind = null, anime = false)
            },
        )
    }

    /** The first roll, and every roll after it. */
    fun roll() {
        val before = _state.value
        if (before.phase == DicePhase.Spinning) return
        job?.cancel()
        _state.value = _state.value.copy(answered = true)
        job = scope.launch {
            val next = backups.removeFirstOrNull()?.let { backup ->
                CurioDiceResult(backup, emptyList(), before.matches, before.loosen)
            } ?: source.roll(before.filter, rolled.toSet())
            // The backups from a fresh roll join the queue; one used from the queue leaves the rest as they were.
            if (next.pick != null && next.backups.isNotEmpty()) backups.addAll(next.backups.filter { it.key !in rolled })

            val pick = next.pick
            if (pick == null) {
                _state.value = _state.value.copy(phase = DicePhase.NoMatch, step = DiceStep.Ready, matches = next.matchCount, loosen = next.loosen)
                return@launch
            }
            // The pick is known before the reel spins, so the reel can land on it.
            _state.value = _state.value.copy(
                phase = DicePhase.Spinning,
                rollId = _state.value.rollId + 1,
                reel = reelFor(before),
                landing = pick,
            )
            delay(if (reduceMotion) FADE_MS else spinMs)
            rolled += pick.key
            val s = _state.value
            _state.value = s.copy(
                phase = DicePhase.Reveal,
                landing = null,
                current = pick,
                history = if (before.current != null) (s.history + before.current).takeLast(MAX_HISTORY) else s.history,
                rerolls = if (before.current != null) s.rerolls + 1 else s.rerolls,
                matches = next.matchCount,
                loosen = next.loosen,
                reel = (backups.toList() + s.history).take(REEL_SIZE),
            )
        }
    }

    /** Not for me: the title is hidden for good, and the dice rolls again. */
    fun notForMe() {
        val pick = _state.value.current ?: return
        scope.launch { source.rate(pick.key, CurioRating.NotForMe) }
        // Hidden titles never come back, so the backups lose it too, and the count drops by one.
        backups.removeAll { it.key == pick.key }
        _state.value = _state.value.copy(
            history = _state.value.history.filter { it.key != pick.key },
            current = null,
            matches = (_state.value.matches - 1).coerceAtLeast(0),
        )
        roll()
    }

    /** Goes back to an earlier roll from the "Rolled before" strip. */
    fun goTo(pick: CurioPick) {
        val s = _state.value
        val current = s.current ?: return
        if (pick.key == current.key) return
        _state.value = s.copy(
            current = pick,
            history = (s.history.filter { it.key != pick.key } + current).takeLast(MAX_HISTORY),
            phase = DicePhase.Reveal,
        )
    }

    fun reportOpened(pick: CurioPick) = source.reportOpened(pick.key)

    /** Keys rolled so far this session. */
    fun rolledKeys(): Set<String> = rolled.toSet()

    private fun refreshMatches() {
        val f = _state.value.filter
        val count = source.diceMatches(f)
        _state.value = _state.value.copy(matches = count)
        if (count == 0) {
            // Nothing matches: ask for the filter to drop, since a roll with no match returns it.
            scope.launch {
                val result = source.roll(f, emptySet())
                if (_state.value.filter == f) _state.value = _state.value.copy(loosen = result.loosen)
            }
        }
    }

    private fun reelFor(s: DiceState): List<CurioPick> {
        // A wide sample of everything that matches, so a roll with hundreds of matches spins past a long run of
        // different covers rather than the same few over and over.
        val wide = source.diceSample(s.filter, REEL_POOL).shuffled()
        return (backups.toList() + s.history + listOfNotNull(s.current) + wide)
            .filter { !it.poster.isNullOrBlank() }
            .distinctBy { it.key }
            .take(REEL_SIZE)
    }

    companion object {
        /** The whole roll: the reel slows for [REEL_MS], then holds on the pick for a moment before the reveal. */
        const val SPIN_MS = 7_900L
        const val REEL_MS = 6_500L

        /** The same for a device with little memory: a shorter reel, so it holds its frame rate. */
        const val SPIN_LOW_RAM_MS = 4_300L
        const val REEL_LOW_RAM_MS = 3_500L
        private const val PREVIEW_SIZE = 6
        const val FADE_MS = 250L
        private const val MAX_HISTORY = 12
        /** Covers the reel can pass in one roll: enough that none repeats in the longest spin. */
        private const val REEL_SIZE = 36
        private const val REEL_POOL = 90
    }
}
