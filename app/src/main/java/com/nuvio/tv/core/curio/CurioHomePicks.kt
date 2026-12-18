package com.nuvio.tv.core.curio

import com.nuvio.tv.core.curio.contract.CurioMoodId
import com.nuvio.tv.core.curio.contract.CurioPicks
import com.nuvio.tv.core.curio.contract.CurioPicksSource
import com.nuvio.tv.core.curio.contract.CurioTitleKind
import com.nuvio.tv.core.curio.contract.CurioView
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.ui.screens.curio.toMetaPreview
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val CURIO_HOME_ADDON_ID = "curio"
private const val CURIO_HOME_PICK_LIMIT = 15

/**
 * The kinds of Curio Home row. Movies and Series have a row for every mood; Documentaries and Anime
 * have one row each, since their moods are too hard to match.
 */
enum class CurioHomeType(val storageKey: String) {
    Movie("movie"),
    Series("series"),
    Documentary("documentary"),
    Anime("anime");

    /** Whether this kind has a row for each mood. */
    val hasMoods: Boolean get() = this == Movie || this == Series
}

/**
 * The Home key of the row for a kind and a mood. Its catalog id is the same key. A kind without moods
 * has one row, which is for For you.
 */
fun curioRowHomeKey(section: CurioHomeType, mood: CurioMood): String =
    if (section.hasMoods) "curio_home_${section.storageKey}_${mood.storageKey}"
    else "curio_home_${section.storageKey}"

/**
 * Whether a Curio row is named without a type suffix. Documentaries and anime are named by their kind
 * alone ("Curio - Anime"), since their rows mix films and series.
 */
fun isCurioTypelessRow(row: CatalogRow): Boolean =
    row.addonId == "curio" && (
        row.catalogId == curioRowHomeKey(CurioHomeType.Documentary, CurioMood.ForYou) ||
            row.catalogId == curioRowHomeKey(CurioHomeType.Anime, CurioMood.ForYou)
        )

/** Every Curio row key, in the order Curio settings lists them. */
internal fun curioAllRowKeys(): List<String> = CurioHomeType.entries.flatMap { section ->
    if (section.hasMoods) CurioMood.entries.map { mood -> curioRowHomeKey(section, mood) }
    else listOf(curioRowHomeKey(section, CurioMood.ForYou))
}

private val curioRowPairs: Map<String, Pair<CurioHomeType, CurioMood>> =
    CurioHomeType.entries
        .flatMap { section ->
            if (section.hasMoods) CurioMood.entries.map { mood -> curioRowHomeKey(section, mood) to (section to mood) }
            else listOf(curioRowHomeKey(section, CurioMood.ForYou) to (section to CurioMood.ForYou))
        }
        .toMap()

/** Whether a Home order key is one of Curio's rows. */
fun isCurioHomeKey(key: String): Boolean = key.startsWith("curio_home_")

/** The name a mood is given in Curio settings and on its Home row. */
internal fun CurioMood.homeRowTitle(): String = when (this) {
    CurioMood.ForYou -> "For you"
    CurioMood.FeelGood -> "Feel-good"
    CurioMood.Cozy -> "Cozy"
    CurioMood.Funny -> "Funny"
    CurioMood.Romantic -> "Romantic"
    CurioMood.Moving -> "Moving"
    CurioMood.Scary -> "Scary"
    CurioMood.Thriller -> "Thriller"
    CurioMood.Gritty -> "Gritty"
    CurioMood.MindBending -> "Mind-bending"
    CurioMood.Strange -> "Strange"
    CurioMood.HiddenGems -> "Hidden gems"
    CurioMood.Family -> "Family"
    CurioMood.International -> "International"
    CurioMood.Quick -> "Quick"
}

/** The name of a kind in Curio settings. */
internal fun CurioHomeType.homeRowTitle(): String = when (this) {
    CurioHomeType.Movie -> "Movies"
    CurioHomeType.Series -> "Series"
    CurioHomeType.Documentary -> "Documentaries"
    CurioHomeType.Anime -> "Anime"
}

/**
 * The name of a Curio Home row as Home and Reorder Home Catalogs show it, or null for a key that
 * isn't a Curio row. Movie rows are named for their mood alone; the others name their kind too.
 */
internal fun curioHomeRowName(key: String): String? {
    val (section, mood) = curioRowPairs[key] ?: return null
    return when (section) {
        CurioHomeType.Movie -> "Curio - ${mood.homeRowTitle()}"
        CurioHomeType.Series -> "Curio - ${mood.homeRowTitle()}"
        CurioHomeType.Documentary, CurioHomeType.Anime -> "Curio - ${section.homeRowTitle()}"
    }
}

/**
 * The Curio rows Home shows: one for each kind and mood the profile has switched on in Curio settings.
 *
 * Each row is that mood's shelf from the saved picks, the same ones the Curio page shows, so Home and the
 * page always agree and nothing is ranked here. A row is rebuilt whenever the saved picks change, which
 * includes a title hidden on the page. Reorder Home Catalogs places the rows.
 */
@Singleton
class CurioHomePicks @Inject constructor(
    private val store: CurioStore,
    private val picks: CurioPicksSource,
    private val profileManager: ProfileManager,
) {
    /** The Home keys of the rows switched on in Curio settings, in the order they are listed there. */
    val homeRowKeys: StateFlow<List<String>> = store.homeRowKeys

    /**
     * Everything the profile marked Not for me, as Curio keys. Home leaves these out of every row, so a
     * title hidden once is gone from Home as well as from Curio.
     */
    val hidden: kotlinx.coroutines.flow.Flow<Set<String>> =
        store.reactions.map { it.hidden }.distinctUntilChanged()

    fun hiddenNow(): Set<String> = store.reactions.value.hidden

    private val _rows = MutableStateFlow<List<CatalogRow>>(emptyList())

    /** The Curio rows for Home, in the order of [homeRowKeys]; empty while nothing is saved yet. */
    val rows: StateFlow<List<CatalogRow>> = _rows.asStateFlow()

    private var job: Job? = null

    /** Starts reading once; later calls do nothing while it runs. */
    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            combine(profileManager.activeProfileId, picks.picks, store.homeRowKeys) { _, saved, keys -> saved to keys }
                .collectLatest { (saved, keys) -> _rows.value = buildRows(saved, keys) }
        }
    }

    private fun buildRows(saved: CurioPicks?, keys: List<String>): List<CatalogRow> {
        if (saved == null || keys.isEmpty()) return emptyList()
        return keys.mapNotNull { key ->
            val (section, mood) = curioRowPairs[key] ?: return@mapNotNull null
            val shelf = when (section) {
                CurioHomeType.Movie, CurioHomeType.Series ->
                    saved.shelves.firstOrNull { it.view == CurioView.General && it.mood == mood.toId() }
                CurioHomeType.Documentary -> saved.shelves.firstOrNull { it.view == CurioView.Documentary }
                CurioHomeType.Anime -> saved.shelves.firstOrNull { it.view == CurioView.Anime }
            } ?: return@mapNotNull null
            val wanted = when (section) {
                CurioHomeType.Movie -> CurioTitleKind.Movie
                CurioHomeType.Series -> CurioTitleKind.Series
                else -> null
            }
            val items = shelf.picks
                .filter { wanted == null || it.kind == wanted }
                .take(CURIO_HOME_PICK_LIMIT)
                .map { it.toMetaPreview() }
            if (items.isEmpty()) return@mapNotNull null
            CatalogRow(
                addonId = CURIO_HOME_ADDON_ID,
                addonName = "Curio",
                addonBaseUrl = "",
                catalogId = key,
                catalogName = curioHomeRowName(key) ?: return@mapNotNull null,
                type = if (section == CurioHomeType.Series) ContentType.SERIES else ContentType.MOVIE,
                items = items,
                hasMore = false,
            )
        }
    }

    private fun CurioMood.toId(): CurioMoodId = CurioMoodId.entries.firstOrNull { it.name == name } ?: CurioMoodId.ForYou
}

/** The Home key of a Curio row: its catalog id is that key. */
internal fun CatalogRow.curioHomeKey(): String = catalogId
