package com.nuvio.tv.ui.screens.curio

import com.nuvio.tv.core.curio.contract.CurioBuildState
import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPick
import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.curio.contract.CurioSettingsSource
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.core.curio.contract.CurioView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The five ways to narrow the page. Films and Series filter the General shelf; the others switch shelf set. */
enum class CurioTypeChoice { All, Films, Series, Documentary, Anime }

/** The notice shown after a title is hidden, so it can be brought back. */
data class CurioUndoNotice(val key: String, val title: String)

/** What the Curio page shows, worked out from the saved picks and what is chosen. */
data class CurioPageState(
    val view: CurioView = CurioView.General,
    val mood: CurioMoodId = CurioMoodId.ForYou,
    val kind: CurioTitleKind? = null,
    val phase: Phase = Phase.Loading,
    /** The shelf for the current choice, in the engine's order, narrowed to [kind]. */
    val picks: List<CurioPick> = emptyList(),
    /** E.g. "Popular picks while Curio learns your taste", shown while the engine cold-starts. */
    val subtitle: String? = null,
    val coldStart: Boolean = false,
    /** A rebuild is running behind picks that are already shown. */
    val building: Boolean = false,
    /** The last rebuild failed. The picks that were shown stay on screen. */
    val refreshFailed: Boolean = false,
    val undo: CurioUndoNotice? = null,
) {
    /** Loading is the first load with nothing saved. Failed is a failed first load, with nothing to show. */
    enum class Phase { Loading, Ready, Empty, Failed }

    val typeChoice: CurioTypeChoice
        get() = when {
            view == CurioView.Documentary -> CurioTypeChoice.Documentary
            view == CurioView.Anime -> CurioTypeChoice.Anime
            kind == CurioTitleKind.Movie -> CurioTypeChoice.Films
            kind == CurioTitleKind.Series -> CurioTypeChoice.Series
            else -> CurioTypeChoice.All
        }

    /** Moods apply only to the General shelf. */
    val moodsShown: Boolean get() = view == CurioView.General
}

/**
 * The logic of the Curio page, apart from the screen: which shelf is shown, the load, building and failure
 * states, rating with undo, and what has been reported as shown.
 *
 * It reads everything from [CurioPicksSource]. Switching view, mood or type only picks another shelf out of
 * the picks already saved, so it is instant and never shows a spinner.
 */
class CurioPageModel(
    private val source: CurioPicksSource,
    private val settings: CurioSettingsSource,
    private val scope: CoroutineScope,
    private val undoWindowMs: Long = UNDO_WINDOW_MS,
) {
    private data class Selection(val view: CurioView, val mood: CurioMoodId, val kind: CurioTitleKind?)

    private val selection = MutableStateFlow(Selection(CurioView.General, CurioMoodId.ForYou, null))
    private val undo = MutableStateFlow<CurioUndoNotice?>(null)
    private var undoJob: Job? = null
    private var moodChosen = false
    private val shownThisVisit = HashSet<String>()
    /** What a title was rated before it was hidden, so undoing the hide puts that back rather than clearing it. */
    private val ratedBeforeHide = HashMap<String, CurioRating>()

    val state: StateFlow<CurioPageState> = combine(
        source.picks, source.buildState, selection, undo,
    ) { picks, build, sel, notice ->
        val shelf = picks?.shelves?.firstOrNull { it.view == sel.view && (sel.view != CurioView.General || it.mood == sel.mood) }
        val all = shelf?.picks.orEmpty()
        val list = if (sel.view == CurioView.General && sel.kind != null) all.filter { it.kind == sel.kind } else all
        CurioPageState(
            view = sel.view,
            mood = sel.mood,
            kind = sel.kind,
            phase = when {
                picks == null && build == CurioBuildState.Failed -> CurioPageState.Phase.Failed
                picks == null -> CurioPageState.Phase.Loading
                list.isEmpty() -> CurioPageState.Phase.Empty
                else -> CurioPageState.Phase.Ready
            },
            picks = list,
            subtitle = shelf?.subtitle?.takeIf { picks?.coldStart == true },
            coldStart = picks?.coldStart == true,
            building = picks != null && build == CurioBuildState.Building,
            refreshFailed = picks != null && build == CurioBuildState.Failed,
            undo = notice,
        )
    }.stateIn(scope, SharingStarted.Eagerly, CurioPageState())

    init {
        // The mood saved last time is the one the page opens on, unless one was already chosen.
        scope.launch {
            val saved = settings.lastMood.first()
            if (!moodChosen) selection.value = selection.value.copy(mood = saved)
        }
    }

    /** A fresh visit to the page: every pick on screen may be reported as shown again. */
    fun startVisit() { shownThisVisit.clear() }

    fun setType(choice: CurioTypeChoice) {
        selection.value = when (choice) {
            CurioTypeChoice.All -> selection.value.copy(view = CurioView.General, kind = null)
            CurioTypeChoice.Films -> selection.value.copy(view = CurioView.General, kind = CurioTitleKind.Movie)
            CurioTypeChoice.Series -> selection.value.copy(view = CurioView.General, kind = CurioTitleKind.Series)
            CurioTypeChoice.Documentary -> selection.value.copy(view = CurioView.Documentary, kind = null)
            CurioTypeChoice.Anime -> selection.value.copy(view = CurioView.Anime, kind = null)
        }
    }

    fun setMood(mood: CurioMoodId) {
        if (selection.value.mood == mood) return
        moodChosen = true
        selection.value = selection.value.copy(mood = mood)
        scope.launch { settings.setLastMood(mood) }
    }

    /** Rates a title. Not for me hides it and offers an undo for a short while. */
    fun rate(pick: CurioPick, rating: CurioRating) {
        scope.launch {
            if (rating == CurioRating.NotForMe) {
                val before = runCatching { source.ratingOf(pick.key).first() }.getOrNull()
                if (before == CurioRating.Loved || before == CurioRating.Liked) ratedBeforeHide[pick.key] = before
            }
            source.rate(pick.key, rating)
        }
        if (rating == CurioRating.NotForMe) {
            undoJob?.cancel()
            undo.value = CurioUndoNotice(pick.key, pick.title)
            undoJob = scope.launch {
                delay(undoWindowMs)
                undo.value = null
            }
        }
    }

    /** Brings back the title that was just hidden. */
    fun undoHide() {
        val notice = undo.value ?: return
        undoJob?.cancel()
        undo.value = null
        scope.launch { source.rate(notice.key, ratedBeforeHide.remove(notice.key) ?: CurioRating.Cleared) }
    }

    fun dismissUndo() {
        undoJob?.cancel()
        undo.value = null
    }

    fun ratingOf(key: String): Flow<CurioRating?> = source.ratingOf(key)

    /** A pick has stayed on screen for a second. Reported once per visit. */
    fun reportShown(key: String) {
        if (shownThisVisit.add(key)) source.reportShown(listOf(key))
    }

    fun reportOpened(key: String) = source.reportOpened(key)

    fun retry() = source.requestRebuild()

    companion object {
        const val UNDO_WINDOW_MS = 6_000L
    }
}
