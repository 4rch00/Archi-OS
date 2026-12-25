package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import com.nuvio.tv.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The rows Music can show above the YouTube feed. */
enum class MusicHomeRow(@StringRes val labelRes: Int, val id: String) {
    PINNED(R.string.music_home_pinned, "pinned"),
    MOODS(R.string.music_home_moods, "moods"),
    QUICK_PICKS(R.string.music_home_quick_picks, "quick"),
    DAILY_MIXES(R.string.music_home_daily_mixes, "mixes"),
    NEW_FROM_ARTISTS(R.string.music_home_new_releases, "new_from_artists"),
    JUMP_BACK(R.string.music_home_jump_back, "jump_back"),
    MOST_PLAYED(R.string.music_home_most_played, "most_played"),
    ON_REPEAT(R.string.music_home_on_repeat, "on_repeat"),
    BECAUSE(R.string.music_home_because, "because"),
    MORE_LIKE(R.string.music_home_more_like, "more_like"),
    GENRES(R.string.music_home_genres, "genres"),
    MUSIC_VIDEOS(R.string.music_home_videos, "music_videos"),
    LIVE_SHOWS(R.string.music_home_live_shows, "live_shows"),
    FORGOTTEN(R.string.music_home_forgotten, "forgotten"),
    HISTORY(R.string.music_home_history, "history"),
    GEMINI_TRACKS(R.string.music_gemini_picks_title, "gemini_tracks"),
    GEMINI_ALBUMS(R.string.music_gemini_albums_title, "gemini_albums"),
    PLAYLISTS(R.string.music_home_your_playlists, "playlists"),
    ACCOUNT_PLAYLISTS(R.string.music_home_from_account, "account_playlists"),
    CHARTS(R.string.music_explore_charts, "charts");

    companion object {
        fun fromId(id: String): MusicHomeRow? = entries.firstOrNull { it.id == id }
    }
}

data class MusicHomeRowConfig(
    val order: List<MusicHomeRow> = MusicHomeRow.entries.toList(),
    val hidden: Set<MusicHomeRow> = emptySet(),
    /** Keep the listener's own playlists at the top, whatever the stored order says. */
    val pinLibrary: Boolean = false,
) {
    /** In display order, with hidden rows left out and a pinned library lifted to the top. */
    fun visibleRows(): List<MusicHomeRow> {
        val visible = order.filterNot { it in hidden }
        if (!pinLibrary) return visible
        val library = MusicHomeRow.PLAYLISTS
        if (library !in visible) return visible
        return listOf(library) + visible.filterNot { it == library }
    }

    fun position(row: MusicHomeRow): Int = order.indexOf(row)
}

/**
 * Row order, visibility and the library pin, kept per profile. The rows themselves already come
 * from the active profile's history and playlists; this only decides which ones are shown and
 * where.
 */
object MusicHomeRows {
    private const val PREFS_NAME = "nuvio_music_home_rows"
    private const val ORDER = "order"
    private const val HIDDEN = "hidden"
    private const val PIN_LIBRARY = "pin_library"

    private var prefs: SharedPreferences? = null
    private var profileId: Int = -1

    private val _config = MutableStateFlow(MusicHomeRowConfig())
    val config: StateFlow<MusicHomeRowConfig> = _config.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun useProfile(id: Int) {
        if (id == profileId) return
        profileId = id
        val store = prefs ?: return
        val key = { name: String -> "$id.$name" }
        val savedOrder = store.getString(key(ORDER), "").orEmpty()
            .split(',')
            .mapNotNull(MusicHomeRow::fromId)
        // A row added after the order was saved starts at the top for moods, else after its usual neighbor.
        val order = withNewRows(
            (listOf(MusicHomeRow.PINNED, MusicHomeRow.MOODS).filter { it !in savedOrder } + savedOrder).distinct()
        )
        val hidden = store.getStringSet(key(HIDDEN), emptySet()).orEmpty()
            .mapNotNull(MusicHomeRow::fromId)
            .toSet()
        _config.value = MusicHomeRowConfig(
            order = order,
            hidden = hidden,
            pinLibrary = store.getBoolean(key(PIN_LIBRARY), false),
        )
    }

    /** [saved] with every row it does not know yet, each one after the row it follows in the default order. */
    internal fun withNewRows(saved: List<MusicHomeRow>): List<MusicHomeRow> {
        val order = saved.toMutableList()
        MusicHomeRow.entries.forEachIndexed { index, row ->
            if (row in order) return@forEachIndexed
            val before = MusicHomeRow.entries.take(index).lastOrNull { it in order }
            order.add(before?.let { order.indexOf(it) + 1 } ?: order.size, row)
        }
        return order
    }

    fun move(row: MusicHomeRow, delta: Int): MusicHomeRowConfig {
        val current = _config.value
        val index = current.order.indexOf(row)
        val target = (index + delta).coerceIn(0, current.order.lastIndex)
        if (index < 0 || target == index) return current
        val order = current.order.toMutableList()
        order.removeAt(index)
        order.add(target, row)
        val next = current.copy(order = order)
        _config.value = next
        write { id -> putString("$id.$ORDER", order.joinToString(",") { it.id }) }
        return next
    }

    fun toggleHidden(row: MusicHomeRow): MusicHomeRowConfig {
        val current = _config.value
        val hidden = if (row in current.hidden) current.hidden - row else current.hidden + row
        val next = current.copy(hidden = hidden)
        _config.value = next
        write { id -> putStringSet("$id.$HIDDEN", hidden.mapTo(HashSet()) { it.id }) }
        return next
    }

    fun setPinLibrary(enabled: Boolean): MusicHomeRowConfig {
        val next = _config.value.copy(pinLibrary = enabled)
        _config.value = next
        write { id -> putBoolean("$id.$PIN_LIBRARY", enabled) }
        return next
    }

    fun reset(): MusicHomeRowConfig {
        val next = MusicHomeRowConfig()
        _config.value = next
        write { id ->
            remove("$id.$ORDER")
            remove("$id.$HIDDEN")
            remove("$id.$PIN_LIBRARY")
        }
        return next
    }

    private inline fun write(block: SharedPreferences.Editor.(Int) -> Unit) {
        val store = prefs ?: return
        if (profileId <= 0) return
        val editor = store.edit()
        editor.block(profileId)
        editor.apply()
    }
}
