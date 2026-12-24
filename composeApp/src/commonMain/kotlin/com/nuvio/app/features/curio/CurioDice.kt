package com.nuvio.app.features.curio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random

// Roll the dice, ported from the TV app (core/curio/engine/CurioDice.kt and ui/screens/curio/CurioDiceModel.kt).
// One random pick that still fits the profile's taste, for when nobody can decide. The pool is the ranked titles the
// Curio shelves are built from, so a roll makes no network calls.

internal enum class CurioDiceLength { Under90, From90To120, Over120 }

internal enum class CurioDiceEra { Seventies, Eighties, Nineties, TwoThousands, TwentyTens, Recent }

/** The five questions, in the order they are asked, then the summary. */
internal enum class DiceStep { Type, Mood, Length, Genre, Era, Ready }

/** Where the dice is: choosing filters, spinning the reel, showing the pick, or showing that nothing matches. */
internal enum class DicePhase { Filters, Spinning, Reveal, NoMatch }

internal data class CurioDiceFilter(
    val kind: CurioKind? = null,
    val anime: Boolean = false,
    val mood: CurioMood? = null,
    val length: CurioDiceLength? = null,
    /** A normalised genre name, as the engine keeps it. */
    val genre: String? = null,
    val era: CurioDiceEra? = null,
)

/** One title the dice can roll, with every mood that ranks it and its best place in any of them (0 is best). */
internal data class CurioDiceEntry(
    val pick: CurioPick,
    val moods: Set<CurioMood>,
    val rank: Int,
    val anime: Boolean,
)

/** The one answer to drop to get more matches, and how many that would give. */
internal data class CurioDiceLoosen(val step: DiceStep, val matchesIfLoosened: Int)

internal data class CurioDiceResult(
    val pick: CurioPick?,
    val backups: List<CurioPick>,
    val matchCount: Int,
    val loosen: CurioDiceLoosen?,
)

internal class CurioDice(
    entries: List<CurioDiceEntry>,
    private val nowYear: Int,
    private val random: Random = Random.Default,
) {
    /** "Never a bad roll": a poster, no documentary, and nothing rated below the floor. */
    private val safe: List<CurioDiceEntry> = entries.filter { entry ->
        val item = entry.pick.item
        !item.poster.isNullOrBlank() &&
            item.genres.none { normalize(it) == "documentary" } &&
            (curioRatingOf(item)?.let { it >= MIN_ROLL_RATING } ?: true)
    }

    val size: Int get() = safe.size

    /** Genre answers: the ones most titles carry, commonest first. */
    fun genres(): List<String> {
        val counts = HashMap<String, Int>()
        safe.filterNot { it.anime }.forEach { entry ->
            entry.pick.item.genres.map(::normalize).filter { it.isNotBlank() }.distinct().forEach { genre ->
                counts[genre] = (counts[genre] ?: 0) + 1
            }
        }
        return counts.entries
            .filter { it.value >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_GENRES)
            .map { it.key }
    }

    fun matches(filter: CurioDiceFilter): List<CurioDiceEntry> = safe.filter { fits(it, filter) }

    fun count(filter: CurioDiceFilter): Int = matches(filter).size

    /** The best few titles that match, for the covers beside the count. */
    fun sample(filter: CurioDiceFilter, limit: Int): List<CurioPick> =
        matches(filter).sortedBy { it.rank }.take(limit).map { it.pick }

    fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        val all = matches(filter)
        val open = all.filter { keyOf(it) !in exclude }
        val count = all.size
        val loosen = if (count < FEW_MATCHES) loosenSuggestion(filter, count) else null
        if (open.isEmpty()) return CurioDiceResult(pick = null, backups = emptyList(), matchCount = count, loosen = loosen)

        // Drawn from the best matches, weighted by place: a surprise, but never from the bottom of the list.
        val top = open.sortedBy { it.rank }.take(TOP).toMutableList()
        val chosen = ArrayList<CurioDiceEntry>()
        repeat(1 + BACKUPS) {
            if (top.isEmpty()) return@repeat
            val next = draw(top)
            top.remove(next)
            chosen += next
        }
        return CurioDiceResult(
            pick = chosen.first().pick,
            backups = chosen.drop(1).map { it.pick },
            matchCount = count,
            loosen = loosen,
        )
    }

    private fun draw(from: List<CurioDiceEntry>): CurioDiceEntry {
        val weights = from.indices.map { (from.size - it).toDouble().pow(1.5) }
        var r = random.nextDouble() * weights.sum()
        for (i in from.indices) {
            r -= weights[i]
            if (r <= 0.0) return from[i]
        }
        return from.last()
    }

    private fun fits(entry: CurioDiceEntry, f: CurioDiceFilter): Boolean {
        val item = entry.pick.item
        // Anime is its own type: only anime when chosen, and never in the others.
        if (f.anime != entry.anime) return false
        if (!f.anime) {
            f.kind?.let { kind -> if (curioKindOf(item.type) != kind) return false }
        }
        f.genre?.let { genre -> if (item.genres.none { normalize(it) == genre }) return false }
        f.era?.let { era ->
            val year = yearOf(item) ?: return false
            if (year !in eraRange(era)) return false
        }
        f.length?.let { length ->
            val minutes = runtimeMinutes(item.runtime) ?: return false
            val ok = when (length) {
                CurioDiceLength.Under90 -> minutes < 90
                CurioDiceLength.From90To120 -> minutes in 90..120
                CurioDiceLength.Over120 -> minutes > 120
            }
            if (!ok) return false
        }
        f.mood?.let { mood -> if (mood !in entry.moods) return false }
        return true
    }

    private fun eraRange(era: CurioDiceEra): IntRange = when (era) {
        CurioDiceEra.Seventies -> 1970..1979
        CurioDiceEra.Eighties -> 1980..1989
        CurioDiceEra.Nineties -> 1990..1999
        CurioDiceEra.TwoThousands -> 2000..2009
        CurioDiceEra.TwentyTens -> 2010..2019
        CurioDiceEra.Recent -> (nowYear - 4)..nowYear
    }

    /** The one answer that, dropped, gives the most matches, or null when dropping any gives no more. */
    private fun loosenSuggestion(filter: CurioDiceFilter, current: Int): CurioDiceLoosen? {
        val options = buildList {
            if (filter.genre != null) add(DiceStep.Genre to filter.copy(genre = null))
            if (filter.era != null) add(DiceStep.Era to filter.copy(era = null))
            if (filter.length != null) add(DiceStep.Length to filter.copy(length = null))
            if (filter.mood != null) add(DiceStep.Mood to filter.copy(mood = null))
            if (filter.anime) add(DiceStep.Type to filter.copy(anime = false, kind = null))
            else if (filter.kind != null) add(DiceStep.Type to filter.copy(kind = null))
        }
        val best = options.map { (step, f) -> step to count(f) }.maxByOrNull { it.second } ?: return null
        return if (best.second > max(current, 0)) CurioDiceLoosen(best.first, best.second) else null
    }

    companion object {
        private const val MIN_ROLL_RATING = 6.0
        private const val MAX_GENRES = 16
        private const val TOP = 150
        private const val BACKUPS = 4
        const val FEW_MATCHES = 5

        fun keyOf(entry: CurioDiceEntry): String = curioKeyOf(entry.pick.item) ?: entry.pick.item.id

        fun yearOf(item: MetaPreview): Int? {
            val text = item.releaseInfo?.takeIf { it.isNotBlank() } ?: item.rawReleaseDate
            return text?.let { Regex("(\\d{4})").find(it)?.value?.toIntOrNull() }
        }
    }
}

/**
 * The dice, apart from the screen: the answers, the roll, the reel and the history, kept for the visit so closing the
 * dice and opening it again picks up where it was. Every roll comes back with up to four backups; a reroll uses those
 * first, so it is instant, and nothing comes up twice.
 */
@Stable
internal class CurioDiceModel(private val scope: CoroutineScope) {
    var dice by mutableStateOf<CurioDice?>(null)
        private set
    var phase by mutableStateOf(DicePhase.Filters)
        private set
    /** How many of the questions are on the sheet: the first at the start, one more as each is answered. */
    var unlocked by mutableIntStateOf(1)
        private set
    var filter by mutableStateOf(CurioDiceFilter())
        private set
    var genres by mutableStateOf<List<String>>(emptyList())
        private set
    var matches by mutableIntStateOf(0)
        private set
    var preview by mutableStateOf<List<CurioPick>>(emptyList())
        private set
    var current by mutableStateOf<CurioPick?>(null)
        private set
    var history by mutableStateOf<List<CurioPick>>(emptyList())
        private set
    var rerolls by mutableIntStateOf(0)
        private set
    var reel by mutableStateOf<List<CurioPick>>(emptyList())
        private set
    var landing by mutableStateOf<CurioPick?>(null)
        private set
    var loosen by mutableStateOf<CurioDiceLoosen?>(null)
        private set
    var rollId by mutableIntStateOf(0)
        private set

    private val rolled = LinkedHashSet<String>()
    private val backups = ArrayDeque<CurioPick>()
    private var job: Job? = null

    val questions: List<DiceStep> = listOf(DiceStep.Type, DiceStep.Mood, DiceStep.Length, DiceStep.Genre, DiceStep.Era)
    val canRoll: Boolean get() = matches > 0
    val fewMatches: Boolean get() = matches in 1 until CurioDice.FEW_MATCHES
    val showHistory: Boolean get() = rerolls >= 3 && history.isNotEmpty()

    /** A genre asked for before the pool was built; it is applied once the pool arrives. */
    private var pendingGenre: String? = null

    /** Hands the model the pool once it is built. */
    fun load(pool: CurioDice) {
        dice = pool
        genres = pool.genres()
        val pending = pendingGenre
        if (pending != null) {
            pendingGenre = null
            applyFilter(CurioDiceFilter(genre = resolveGenre(pending)))
        } else {
            refresh()
        }
    }

    /** Opens the questions with only [genre] answered, as "Roll one like this" on Watch stats asks. */
    fun openWithGenre(genre: String) {
        job?.cancel()
        backups.clear()
        current = null
        history = emptyList()
        rerolls = 0
        landing = null
        phase = DicePhase.Filters
        unlocked = questions.size
        if (dice != null) {
            applyFilter(CurioDiceFilter(genre = resolveGenre(genre)))
        } else {
            pendingGenre = genre
            applyFilter(CurioDiceFilter())
        }
    }

    /** The pool's own spelling of a genre, since the stats page and the pool normalise it a little differently. */
    private fun resolveGenre(genre: String): String =
        genres.firstOrNull { normalizeGenre(it) == normalizeGenre(genre) } ?: normalize(genre)

    /** Opens on the questions, or on the last pick when there is one. */
    fun open() {
        phase = if (current != null) DicePhase.Reveal else DicePhase.Filters
        refresh()
    }

    /** Back closes the pick and the reel, returning to the questions. Returns true when it did something other than close. */
    fun back(): Boolean = when (phase) {
        DicePhase.Reveal, DicePhase.NoMatch -> {
            job?.cancel()
            phase = DicePhase.Filters
            refresh()
            true
        }
        DicePhase.Spinning -> {
            job?.cancel()
            phase = if (current != null) DicePhase.Reveal else DicePhase.Filters
            landing = null
            true
        }
        DicePhase.Filters -> false
    }

    fun countFor(candidate: CurioDiceFilter): Int = dice?.count(candidate) ?: 0

    /** An answer to [from]: keeps it and brings the next question onto the sheet. */
    fun answer(next: CurioDiceFilter, from: DiceStep) {
        applyFilter(next)
        unlocked = maxOf(unlocked, (from.ordinal + 2).coerceAtMost(questions.size))
    }

    /** Clears every answer and goes back to the first question. */
    fun reset() {
        applyFilter(CurioDiceFilter())
        unlocked = 1
    }

    /** Drops the answer the engine suggested, to get more matches. */
    fun loosen() {
        val suggestion = loosen ?: return
        val f = filter
        applyFilter(
            when (suggestion.step) {
                DiceStep.Genre -> f.copy(genre = null)
                DiceStep.Era -> f.copy(era = null)
                DiceStep.Length -> f.copy(length = null)
                DiceStep.Mood -> f.copy(mood = null)
                else -> f.copy(kind = null, anime = false)
            },
        )
        phase = DicePhase.Filters
        unlocked = questions.size
    }

    /** The first roll, and every roll after it. */
    fun roll() {
        val pool = dice ?: return
        if (phase == DicePhase.Spinning) return
        job?.cancel()
        unlocked = questions.size
        val before = current
        val snapshot = filter
        job = scope.launch {
            val next = backups.removeFirstOrNull()?.let { backup ->
                CurioDiceResult(backup, emptyList(), matches, loosen)
            } ?: pool.roll(snapshot, rolled.toSet())
            if (next.pick != null && next.backups.isNotEmpty()) {
                backups.addAll(next.backups.filter { (curioKeyOf(it.item) ?: it.item.id) !in rolled })
            }
            val pick = next.pick
            if (pick == null) {
                phase = DicePhase.NoMatch
                matches = next.matchCount
                loosen = next.loosen
                return@launch
            }
            // The pick is known before the reel spins, so the reel can land on it.
            reel = reelFor(pool, snapshot, before)
            landing = pick
            rollId += 1
            phase = DicePhase.Spinning
            delay(SPIN_MS)
            rolled += curioKeyOf(pick.item) ?: pick.item.id
            if (before != null) {
                history = (history + before).takeLast(MAX_HISTORY)
                rerolls += 1
            }
            current = pick
            landing = null
            matches = next.matchCount
            loosen = next.loosen
            phase = DicePhase.Reveal
        }
    }

    /** Skips the rest of the reel. */
    fun skipReel() {
        if (phase != DicePhase.Spinning) return
        job?.cancel()
        val pick = landing ?: return
        val before = current
        rolled += curioKeyOf(pick.item) ?: pick.item.id
        if (before != null) {
            history = (history + before).takeLast(MAX_HISTORY)
            rerolls += 1
        }
        current = pick
        landing = null
        phase = DicePhase.Reveal
    }

    /** Not for me: the caller hides the title for good, and the dice rolls again. */
    fun notForMe() {
        val pick = current ?: return
        val key = curioKeyOf(pick.item) ?: pick.item.id
        backups.removeAll { (curioKeyOf(it.item) ?: it.item.id) == key }
        history = history.filter { it.item.id != pick.item.id }
        current = null
        matches = (matches - 1).coerceAtLeast(0)
        roll()
    }

    /** Goes back to an earlier roll from the "Rolled before" strip. */
    fun goTo(pick: CurioPick) {
        val shown = current ?: return
        if (pick.item.id == shown.item.id) return
        history = (history.filter { it.item.id != pick.item.id } + shown).takeLast(MAX_HISTORY)
        current = pick
        phase = DicePhase.Reveal
    }

    private fun applyFilter(next: CurioDiceFilter) {
        // Backups were drawn for the old answers, so they no longer apply.
        backups.clear()
        filter = next
        loosen = null
        refresh()
    }

    private fun refresh() {
        val pool = dice ?: return
        matches = pool.count(filter)
        preview = pool.sample(filter, PREVIEW_SIZE)
        if (matches == 0) {
            val result = pool.roll(filter, emptySet())
            loosen = result.loosen
        }
    }

    private fun reelFor(pool: CurioDice, f: CurioDiceFilter, shown: CurioPick?): List<CurioPick> {
        val wide = pool.sample(f, REEL_POOL).shuffled()
        return (backups.toList() + history + listOfNotNull(shown) + wide)
            .filter { !it.item.poster.isNullOrBlank() }
            .distinctBy { it.item.id }
            .take(REEL_SIZE)
    }

    private companion object {
        /** How long the reel runs before the pick shows. */
        const val SPIN_MS = 2_900L
        const val PREVIEW_SIZE = 6
        const val MAX_HISTORY = 12
        const val REEL_SIZE = 17
        const val REEL_POOL = 60
    }
}
