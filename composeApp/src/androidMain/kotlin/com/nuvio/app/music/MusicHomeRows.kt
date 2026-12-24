package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.music.engine.data.model.HomeShelf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nuvio.composeapp.generated.resources.*
import org.json.JSONArray
import org.jetbrains.compose.resources.StringResource

/** The personal rows the mobile Music Home can show above the service feed. */
enum class MusicHomeRow(val labelRes: StringResource, val id: String) {
    RECENTS(Res.string.music_home_row_recents, "recents"),
    PLAYLISTS(Res.string.music_home_your_playlists, "playlists"),
    GEMINI_TRACKS(Res.string.music_home_gemini_picks, "gemini_tracks"),
    GEMINI_ALBUMS(Res.string.music_home_albums_for_you, "gemini_albums"),
    QUICK_PICKS(Res.string.music_home_quick_picks, "quick_picks"),
    DAILY_MIXES(Res.string.music_home_daily_mixes, "daily_mixes"),
    MUSIC_VIDEOS(Res.string.music_ui_music_video, "music_videos"),
    ON_REPEAT(Res.string.music_home_on_repeat, "on_repeat"),
    BECAUSE(Res.string.music_home_because_you_listened, "because"),
    FORGOTTEN(Res.string.music_home_forgotten_favorites, "forgotten"),

    // Added with the new Home. Existing profiles get these appended after their own order.
    HERO(Res.string.music_homex_row_hero, "hero"),
    MOST_PLAYED(Res.string.music_homex_row_most_played, "most_played"),
    HISTORY(Res.string.music_homex_row_history, "history"),
    MORE_LIKE(Res.string.music_homex_row_more_like, "more_like"),
    LIVE_SHOWS(Res.string.music_homex_row_live_shows, "live_shows"),
    NEW_FROM_ARTISTS(Res.string.music_homex_row_new_artists, "new_from_artists"),
    ARTIST_LIST(Res.string.music_homex_row_artist_list, "artist_list"),

    // One list of songs picked for the listener: the account's own feed first, then the personal shelves.
    RECOMMENDED(Res.string.music_homex_row_recommended, "recommended"),

    // Genre shelves: the genres the listener's artists are filed under, and one they do not play yet.
    GENRES(Res.string.music_genres_row_title, "genres");

    /**
     * Rows that start switched off. Home starts lean: the banner, Recently played, Recommended, Most played, Daily
     * mixes, New from your artists, Genres and Fans also like. The rest is one switch away in Customize Home.
     */
    val defaultHidden: Boolean get() = this in slimHidden

    companion object {
        private val slimHidden: Set<MusicHomeRow> by lazy {
            setOf(PLAYLISTS, MUSIC_VIDEOS, ON_REPEAT, BECAUSE, FORGOTTEN, MORE_LIKE, LIVE_SHOWS, HISTORY)
        }

        fun fromId(id: String): MusicHomeRow? = entries.firstOrNull { it.id == id }

        /** The rows Home had before the new design, in the order it showed them. */
        val legacy: List<MusicHomeRow> = listOf(
            RECENTS, PLAYLISTS, GEMINI_TRACKS, GEMINI_ALBUMS, QUICK_PICKS,
            DAILY_MIXES, MUSIC_VIDEOS, ON_REPEAT, BECAUSE, FORGOTTEN
        )

        /** The order a new profile (or Reset to default) starts with. Every row appears once. */
        val defaultOrder: List<MusicHomeRow> = listOf(
            HERO, RECENTS, NEW_FROM_ARTISTS, RECOMMENDED, QUICK_PICKS, MOST_PLAYED, DAILY_MIXES, GEMINI_TRACKS, GEMINI_ALBUMS,
            MORE_LIKE, ON_REPEAT, LIVE_SHOWS, BECAUSE, GENRES, FORGOTTEN,
            PLAYLISTS, MUSIC_VIDEOS, ARTIST_LIST, HISTORY
        )
    }
}

/** The kinds of slide the banner at the top of Home can rotate through. */
enum class MusicHomeHeroKind(val id: String) {
    BECAUSE("because"),
    ON_REPEAT("on_repeat"),
    JUMP_BACK_IN("jump_back_in"),
    NEW_FROM_ARTIST("new_from_artist"),
    YOUR_MIX("your_mix");

    companion object {
        fun fromId(id: String): MusicHomeHeroKind? = entries.firstOrNull { it.id == id }
    }
}

/** What loading a profile's saved Home layout comes to once rows added later are folded in. */
internal data class MusicHomeRowMigration(
    val order: List<MusicHomeRow>,
    val hidden: Set<MusicHomeRow>,
    /** Every row this build knows, to be saved so the next build can tell which rows are new. */
    val known: Set<MusicHomeRow>,
)

/** The featured banner is always first; a saved order that put it elsewhere is corrected here. */
internal fun pinMusicHomeHeroFirst(order: List<String>): List<String> {
    val hero = MusicHomeRow.HERO.id
    return if (hero in order) listOf(hero) + order.filter { it != hero } else order
}

/**
 * Folds the rows added with the new Home into what a profile saved.
 *  - A saved order is kept as it is; rows it does not mention are appended in declaration order.
 *  - With no saved order the new default order is used.
 *  - A row that is new to the profile starts shown, unless it is [MusicHomeRow.defaultHidden].
 *    Which rows a profile has seen is [savedKnown]; where that was never saved, a profile with any saved
 *    layout is taken to have seen the ten original rows, and a profile with none has seen nothing.
 */
internal fun migrateMusicHomeRows(
    savedOrder: List<String>,
    savedHidden: Collection<String>,
    savedKnown: Collection<String>?,
    hasStoredLayout: Boolean,
): MusicHomeRowMigration {
    val parsedOrder = savedOrder.mapNotNull(MusicHomeRow::fromId).distinct()
    val parsedHidden = savedHidden.mapNotNull(MusicHomeRow::fromId).toSet()
    val known: Set<MusicHomeRow> = when {
        savedKnown != null -> savedKnown.mapNotNull(MusicHomeRow::fromId).toSet()
        hasStoredLayout -> MusicHomeRow.legacy.toSet()
        else -> emptySet()
    }
    val base = if (parsedOrder.isEmpty()) {
        MusicHomeRow.defaultOrder
    } else {
        val merged = (parsedOrder + MusicHomeRow.entries).distinct()
        if (MusicHomeRow.RECOMMENDED !in parsedOrder && MusicHomeRow.RECOMMENDED !in known) {
            // a row new to this profile goes up under Recently played instead of at the very bottom
            val without = merged - MusicHomeRow.RECOMMENDED
            val after = without.indexOf(MusicHomeRow.RECENTS).takeIf { it >= 0 }
                ?: without.indexOf(MusicHomeRow.HERO)
            without.toMutableList().apply { add((after + 1).coerceIn(0, size), MusicHomeRow.RECOMMENDED) }
        } else {
            merged
        }
    }
    val ordered = pinMusicHomeHeroFirst(base.map { it.id }).mapNotNull(MusicHomeRow::fromId)
    val newRows = MusicHomeRow.entries.filter { it !in known }
    val hidden = parsedHidden + newRows.filter { it.defaultHidden }
    return MusicHomeRowMigration(ordered, hidden, MusicHomeRow.entries.toSet())
}

/**
 * Puts New from your artists and then Recommended for you right under Recently played (or under the banner when
 * Recently played is not in the list), leaving every other row where it was. Ids the list does not hold are skipped.
 */
internal fun placeNewReleasesAndRecommendedUnderRecents(order: List<String>): List<String> {
    val moved = listOf(MusicHomeRow.NEW_FROM_ARTISTS.id, MusicHomeRow.RECOMMENDED.id).filter { it in order }
    val rest = order.filter { it !in moved }
    val anchor = rest.indexOf(MusicHomeRow.RECENTS.id).takeIf { it >= 0 } ?: rest.indexOf(MusicHomeRow.HERO.id)
    val at = (anchor + 1).coerceIn(0, rest.size)
    return rest.take(at) + moved + rest.drop(at)
}

/** A service-provided Home shelf, shown by its localized title in Home-row settings. */
data class MusicServiceHomeRow(
    val id: String,
    val title: String,
    val containsUserPlaylists: Boolean = false,
)

sealed interface MusicHomeSettingsRow {
    val id: String

    data class Personal(val row: MusicHomeRow) : MusicHomeSettingsRow {
        override val id: String get() = row.id
    }

    data class Service(val shelf: MusicServiceHomeRow) : MusicHomeSettingsRow {
        override val id: String get() = shelf.id
    }
}

/** Stable per-title key shared by feed rendering and row preferences. */
internal fun serviceHomeRowId(shelf: HomeShelf): String =
    "service:${shelf.title.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')}"

internal fun moveMusicHomeRowId(
    fullOrder: List<String>,
    displayedIds: List<String>,
    rowId: String,
    delta: Int,
): List<String> {
    val index = displayedIds.indexOf(rowId)
    if (index < 0 || displayedIds.isEmpty()) return fullOrder
    val target = (index + delta).coerceIn(0, displayedIds.lastIndex)
    if (target == index) return fullOrder

    val reorderedIds = displayedIds.toMutableList().apply {
        removeAt(index)
        add(target, rowId)
    }
    val knownIds = displayedIds.toSet()
    val nextVisibleIds = reorderedIds.iterator()
    val result = fullOrder.map { id -> if (id in knownIds) nextVisibleIds.next() else id }.toMutableList()
    while (nextVisibleIds.hasNext()) result += nextVisibleIds.next()
    return result
}

data class MusicHomeRowConfig(
    val order: List<MusicHomeRow> = MusicHomeRow.defaultOrder,
    val hidden: Set<MusicHomeRow> = emptySet(),
    val serviceShelves: List<MusicServiceHomeRow> = emptyList(),
    val serviceShelfOrder: List<String> = emptyList(),
    val hiddenServiceShelves: Set<String> = emptySet(),
    /** Keep the listener's own playlists at the top, whatever the stored order says. */
    val pinLibrary: Boolean = false,
    /** One user-controlled order shared by personal rows and service shelves. */
    val rowOrder: List<String> = emptyList(),
    /** Slide kinds the featured banner at the top of Home leaves out. */
    val heroKindsOff: Set<MusicHomeHeroKind> = emptySet(),
) {
    fun visibleRows(): List<MusicHomeRow> {
        val visible = order.filterNot { it in hidden }
        if (!pinLibrary) return visible
        val library = MusicHomeRow.PLAYLISTS
        if (library !in visible) return visible
        return listOf(library) + visible.filterNot { it == library }
    }

    fun orderedServiceShelves(): List<MusicServiceHomeRow> {
        val byId = serviceShelves.associateBy { it.id }
        return serviceShelfOrder.mapNotNull(byId::get)
    }

    fun orderedSettingsRows(): List<MusicHomeSettingsRow> {
        val rows = buildList {
            MusicHomeRow.entries.forEach { add(MusicHomeSettingsRow.Personal(it)) }
            serviceShelves.forEach { add(MusicHomeSettingsRow.Service(it)) }
        }.associateBy { it.id }
        return normalizedRowOrder().mapNotNull(rows::get)
    }

    fun visibleSettingsRows(): List<MusicHomeSettingsRow> = orderedSettingsRows().filter { row ->
        when (row) {
            is MusicHomeSettingsRow.Personal -> row.row !in hidden
            is MusicHomeSettingsRow.Service -> row.shelf.id !in hiddenServiceShelves
        }
    }

    internal fun normalizedRowOrder(): List<String> = pinMusicHomeHeroFirst(
        (rowOrder + order.map { it.id } + serviceShelfOrder + serviceShelves.map { it.id }).distinct()
    )

    fun visibleServiceShelves(): List<MusicServiceHomeRow> =
        orderedServiceShelves().filterNot { it.id in hiddenServiceShelves }

    fun pinnedServiceShelves(): List<MusicServiceHomeRow> =
        if (pinLibrary) visibleServiceShelves().filter(MusicServiceHomeRow::containsUserPlaylists)
        else emptyList()

    fun unpinnedServiceShelves(): List<MusicServiceHomeRow> {
        val pinnedIds = pinnedServiceShelves().mapTo(HashSet(), MusicServiceHomeRow::id)
        return visibleServiceShelves().filterNot { it.id in pinnedIds }
    }
}

/**
 * Row order, visibility and the playlist pin, kept per profile. The rows themselves already come
 * from the active profile's history, playlists and Gemini cache; this only decides which ones are
 * shown and where.
 */
internal object MusicHomeRows {
    private const val PREFS_NAME = "nuvio_music_home_rows"
    private const val ORDER = "order"
    private const val HIDDEN = "hidden"
    private const val PIN_LIBRARY = "pin_library"
    private const val SERVICE_ORDER = "service_order"
    private const val SERVICE_HIDDEN = "service_hidden"
    private const val ROW_ORDER = "row_order"
    private const val KNOWN = "known_rows"
    private const val HERO_KINDS_OFF = "hero_kinds_off"
    private const val SLIM_V1 = "slim_v1"
    private const val NEW_UNDER_RECENTS_V1 = "new_under_recents_v1"
    private const val SERVICE_SEEN = "service_seen"
    /** How many of YouTube's own feed shelves show before the listener chooses more. */
    private const val SERVICE_SHELVES_SHOWN = 3

    private var prefs: SharedPreferences? = null
    private var profileId: Int = -1
    private var loadedProfileId: Int? = null

    private val _config = MutableStateFlow(MusicHomeRowConfig())
    val config: StateFlow<MusicHomeRowConfig> = _config.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        useProfile(ProfileRepository.activeProfileId)
    }

    @Synchronized
    fun useProfile(id: Int) {
        if (id == loadedProfileId) {
            profileId = id
            return
        }
        profileId = id
        val store = prefs ?: return
        val key = { name: String -> "$id.$name" }
        val hasStoredLayout = listOf(ORDER, HIDDEN, ROW_ORDER, SERVICE_ORDER, SERVICE_HIDDEN, PIN_LIBRARY)
            .any { store.contains(key(it)) }
        val savedKnown = if (store.contains(key(KNOWN))) {
            readStringList(store.getString(key(KNOWN), null))
        } else {
            null
        }
        val migration = migrateMusicHomeRows(
            savedOrder = store.getString(key(ORDER), "").orEmpty().split(','),
            savedHidden = store.getStringSet(key(HIDDEN), emptySet()).orEmpty(),
            savedKnown = savedKnown,
            hasStoredLayout = hasStoredLayout,
        )
        val order = migration.order
        // Home was slimmed down once: a profile that has not had that applied gets the lean set switched off.
        // It can switch any of them back on in Customize Home, and that choice is kept.
        val slimApplied = store.getBoolean(key(SLIM_V1), false)
        val hidden = if (slimApplied) migration.hidden
        else migration.hidden + MusicHomeRow.entries.filter { it.defaultHidden }
        if (!slimApplied) {
            write { profileId ->
                putBoolean("$profileId.$SLIM_V1", true)
                putStringSet("$profileId.$HIDDEN", hidden.mapTo(HashSet()) { it.id })
            }
        }
        val allRowIds = migration.known.map { it.id }
        if (savedKnown == null || savedKnown.toSet() != allRowIds.toSet()) {
            // Remember that this profile has now seen every row, so rows added later can be told apart.
            write { profileId ->
                putString("$profileId.$KNOWN", JSONArray(allRowIds).toString())
                putStringSet("$profileId.$HIDDEN", hidden.mapTo(HashSet()) { it.id })
            }
        }
        val heroKindsOff = readStringList(store.getString(key(HERO_KINDS_OFF), null))
            .mapNotNull(MusicHomeHeroKind::fromId)
            .toSet()
        val serviceShelves = _config.value.serviceShelves
        val availableServiceIds = serviceShelves.map(MusicServiceHomeRow::id)
        val availableServiceIdSet = availableServiceIds.toSet()
        val savedServiceOrder = readStringList(store.getString(key(SERVICE_ORDER), null))
        val serviceShelfOrder = if (availableServiceIds.isEmpty()) {
            savedServiceOrder
        } else {
            (savedServiceOrder.filter { it in availableServiceIdSet } + availableServiceIds).distinct()
        }
        val savedRowOrder = readStringList(store.getString(key(ROW_ORDER), null))
        val rowOrder = if (savedRowOrder.isNotEmpty()) {
            (savedRowOrder + order.map { it.id } + serviceShelfOrder + availableServiceIds).distinct()
        } else {
            val services = serviceShelfOrder.ifEmpty { availableServiceIds }
            (services.take(1) + order.map { it.id } + services.drop(1)).distinct()
        }
        val hiddenServiceShelves = readStringList(store.getString(key(SERVICE_HIDDEN), null)).toSet()
        // New from your artists and Recommended for you sit right under Recently played; a layout saved before that
        // is moved once, and what the listener arranges afterwards is kept.
        val placed = store.getBoolean(key(NEW_UNDER_RECENTS_V1), false)
        val placedOrder = if (placed) order else {
            placeNewReleasesAndRecommendedUnderRecents(order.map { it.id }).mapNotNull(MusicHomeRow::fromId)
        }
        val placedRowOrder = if (placed) rowOrder else placeNewReleasesAndRecommendedUnderRecents(rowOrder)
        if (!placed) {
            write { profileId ->
                putBoolean("$profileId.$NEW_UNDER_RECENTS_V1", true)
                putString("$profileId.$ORDER", placedOrder.joinToString(",") { it.id })
                putString("$profileId.$ROW_ORDER", JSONArray(placedRowOrder).toString())
            }
        }
        _config.value = MusicHomeRowConfig(
            order = placedOrder,
            hidden = hidden,
            serviceShelves = serviceShelves,
            serviceShelfOrder = serviceShelfOrder,
            hiddenServiceShelves = hiddenServiceShelves,
            pinLibrary = store.getBoolean(key(PIN_LIBRARY), false),
            rowOrder = placedRowOrder,
            heroKindsOff = heroKindsOff,
        )
        loadedProfileId = id
    }

    /** Refresh available service shelves without disturbing the listener's saved order/visibility. */
    @Synchronized
    fun syncServiceShelves(shelves: List<HomeShelf>) {
        val rows = shelves.asSequence()
            .filter { it.items.isNotEmpty() }
            .map { shelf ->
                MusicServiceHomeRow(
                    id = serviceHomeRowId(shelf),
                    title = shelf.title,
                    containsUserPlaylists = shelf.items.any {
                        it.browseId?.startsWith("account:playlist:") == true
                    },
                )
            }
            .distinctBy { it.id }
            .toList()
        val current = _config.value
        val ids = rows.map { it.id }
        val rowOrder = (current.normalizedRowOrder() + ids).distinct()
        val serviceOrder = rowOrder.filter { it.startsWith("service:") }
        // YouTube's feed brings a dozen shelves. The first few show; each shelf seen for the first time beyond
        // them starts hidden, and Customize Home can switch any of them on (a choice made there is kept).
        val store = prefs
        val seenKey = "$profileId.$SERVICE_SEEN"
        val seen = if (store != null && profileId > 0) readStringList(store.getString(seenKey, null)).toSet() else emptySet()
        val firstTime = ids.withIndex().filter { (_, id) -> id !in seen }
        // New releases is one the listener asked to keep, so it always shows
        val titleById = rows.associate { it.id to it.title }
        val newlyHidden = firstTime
            .filter { (index, id) -> index >= SERVICE_SHELVES_SHOWN && !isNewReleasesShelf(titleById[id].orEmpty()) }
            .map { it.value }
        val hiddenShelves = current.hiddenServiceShelves + newlyHidden
        _config.value = current.copy(
            serviceShelves = rows,
            serviceShelfOrder = serviceOrder,
            rowOrder = rowOrder,
            hiddenServiceShelves = hiddenShelves,
        )
        if (firstTime.isNotEmpty() && store != null && profileId > 0) {
            write { id ->
                putString("$id.$SERVICE_SEEN", JSONArray((seen + ids).toList()).toString())
                putString("$id.$SERVICE_HIDDEN", JSONArray(hiddenShelves.toList()).toString())
            }
        }
        if (serviceOrder != current.serviceShelfOrder || rowOrder != current.rowOrder) {
            write { id ->
                putString("$id.$SERVICE_ORDER", JSONArray(serviceOrder).toString())
                putString("$id.$ROW_ORDER", JSONArray(rowOrder).toString())
            }
        }
    }

    fun moveSettingsRow(rowId: String, delta: Int): MusicHomeRowConfig {
        val current = _config.value
        val displayedIds = current.orderedSettingsRows().map { it.id }
        // The featured banner stays first: it cannot move, and nothing moves above it.
        val heroId = MusicHomeRow.HERO.id
        if (rowId == heroId) return current
        if (delta < 0 && displayedIds.firstOrNull() == heroId && displayedIds.indexOf(rowId) <= 1) return current
        val fullOrder = current.normalizedRowOrder()
        val rowOrder = moveMusicHomeRowId(fullOrder, displayedIds, rowId, delta)
        if (rowOrder == fullOrder) return current
        val personalOrder = rowOrder.mapNotNull(MusicHomeRow::fromId).distinct()
        val serviceOrder = rowOrder.filter { it.startsWith("service:") }
        val next = current.copy(order = personalOrder, serviceShelfOrder = serviceOrder, rowOrder = rowOrder)
        _config.value = next
        write { id ->
            putString("$id.$ORDER", personalOrder.joinToString(",") { it.id })
            putString("$id.$SERVICE_ORDER", JSONArray(serviceOrder).toString())
            putString("$id.$ROW_ORDER", JSONArray(rowOrder).toString())
        }
        return next
    }

    fun move(row: MusicHomeRow, delta: Int): MusicHomeRowConfig {
        return moveSettingsRow(row.id, delta)
    }

    fun toggleHidden(row: MusicHomeRow): MusicHomeRowConfig {
        val current = _config.value
        val hidden = if (row in current.hidden) current.hidden - row else current.hidden + row
        val next = current.copy(hidden = hidden)
        _config.value = next
        write { id -> putStringSet("$id.$HIDDEN", hidden.mapTo(HashSet()) { it.id }) }
        return next
    }

    fun moveServiceShelf(rowId: String, delta: Int): MusicHomeRowConfig {
        return moveSettingsRow(rowId, delta)
    }

    fun toggleHiddenServiceShelf(rowId: String): MusicHomeRowConfig {
        val current = _config.value
        val hidden = if (rowId in current.hiddenServiceShelves) {
            current.hiddenServiceShelves - rowId
        } else {
            current.hiddenServiceShelves + rowId
        }
        val next = current.copy(hiddenServiceShelves = hidden)
        _config.value = next
        write { id -> putString("$id.$SERVICE_HIDDEN", JSONArray(hidden.sorted()).toString()) }
        return next
    }

    fun setPinLibrary(enabled: Boolean): MusicHomeRowConfig {
        val next = _config.value.copy(pinLibrary = enabled)
        _config.value = next
        write { id -> putBoolean("$id.$PIN_LIBRARY", enabled) }
        return next
    }

    /** Switches one slide kind of the featured banner on or off. */
    fun toggleHeroKind(kind: MusicHomeHeroKind): MusicHomeRowConfig {
        val current = _config.value
        val off = if (kind in current.heroKindsOff) current.heroKindsOff - kind else current.heroKindsOff + kind
        val next = current.copy(heroKindsOff = off)
        _config.value = next
        write { id -> putString("$id.$HERO_KINDS_OFF", JSONArray(off.map { it.id }.sorted()).toString()) }
        return next
    }

    fun reset(): MusicHomeRowConfig {
        val current = _config.value
        val serviceOrder = current.serviceShelves.map { it.id }
        val hiddenByDefault = MusicHomeRow.entries.filter { it.defaultHidden }.toSet()
        val next = MusicHomeRowConfig(
            hidden = hiddenByDefault,
            serviceShelves = current.serviceShelves,
            serviceShelfOrder = serviceOrder,
            rowOrder = serviceOrder.take(1) + MusicHomeRow.defaultOrder.map { it.id } + serviceOrder.drop(1),
        )
        _config.value = next
        write { id ->
            remove("$id.$ORDER")
            remove("$id.$HERO_KINDS_OFF")
            putStringSet("$id.$HIDDEN", hiddenByDefault.mapTo(HashSet()) { it.id })
            remove("$id.$PIN_LIBRARY")
            remove("$id.$SERVICE_ORDER")
            remove("$id.$SERVICE_HIDDEN")
            putString("$id.$ROW_ORDER", JSONArray(next.rowOrder).toString())
        }
        return next
    }

    /** YouTube's New releases shelf, which Home always shows. */
    internal fun isNewReleasesShelf(title: String): Boolean = title.contains("new release", ignoreCase = true)

    private fun readStringList(value: String?): List<String> = runCatching {
        val array = JSONArray(value ?: "[]")
        List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private inline fun write(block: SharedPreferences.Editor.(Int) -> Unit) {
        val store = prefs ?: return
        if (profileId <= 0) return
        val editor = store.edit()
        editor.block(profileId)
        editor.apply()
    }
}
