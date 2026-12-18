package com.nuvio.tv.core.curio.contract

import kotlinx.coroutines.flow.Flow

/*
 * The data contract between Curio's interface and its recommendation engine.
 *
 * The interface reads everything through [CurioPicksSource] and [CurioSettingsSource] and never ranks
 * anything itself. The engine implements them. These types are pure Kotlin with no Android imports.
 *
 * Lines marked "REQUESTED BY UI" were added by the interface agent beyond the agreed contract. The engine
 * agent should keep them, or answer them in the handoff.
 */

/** Which shelf set the page shows. Moods only apply to General. */
enum class CurioView { General, Documentary, Anime }

/** Moods in display order. ForYou is always first. */
enum class CurioMoodId { ForYou, FeelGood, Cozy, Funny, Romantic, Moving, Scary, Thriller, Gritty, MindBending, Strange, HiddenGems, Family, International, Quick }

enum class CurioTitleKind { Movie, Series }

/** Why a title is on the shelf, in the order the "Why this?" view shows them. */
data class CurioScorePart(val label: String, val value: Float)   // value 0..1 for the bar; negative parts are shown as reductions

data class CurioPick(
    val key: String,                 // canonical id, e.g. "movie:tt1375666"; use this for ratings/hide
    val metaId: String,              // id to open the details page with
    val metaType: String,            // "movie" | "series"
    val kind: CurioTitleKind,
    val title: String,
    val year: Int?,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val overview: String?,
    val runtimeMinutes: Int?,
    val genres: List<String>,        // display names, max 3
    val rating: Float?,              // 0..10 (TMDB)
    val certification: String?,      // e.g. "PG-13"
    val reason: String,              // one line, always present: "Because you loved Arrival", "From Denis Villeneuve", "Hidden gem · 7.9"
    val reasonTitleKey: String?,     // key of the title the reason refers to, if any (to show its poster in the reason chip)
    val isDiscovery: Boolean,        // part of the "Something different" slot
    val scoreParts: List<CurioScorePart>,
    val trailerHint: String?,        // YouTube id if known, else null (the page looks it up)
    // REQUESTED BY UI: the small poster for [reasonTitleKey]. That title is usually something the viewer
    // watched, which is not on any shelf, so the page has no other way to get its picture.
    val reasonPoster: String? = null,
)

data class CurioShelf(
    val view: CurioView,
    val mood: CurioMoodId?,          // null for Documentary/Anime
    val picks: List<CurioPick>,      // already ordered; films and series mixed
    val subtitle: String?,           // e.g. "Popular picks while Curio learns your taste" when cold-starting
)

data class CurioPicks(
    val profileId: Int,
    val builtAtMs: Long,
    val coldStart: Boolean,
    val shelves: List<CurioShelf>,   // every view and mood, so switching is instant
)

data class CurioTasteBar(val label: String, val share: Float)    // share 0..1
data class CurioTasteSummary(
    val genres: List<CurioTasteBar>,
    val decades: List<CurioTasteBar>,
    val languages: List<CurioTasteBar>,
    val people: List<Pair<String, String?>>,   // name, photo url
    val lately: String?,                       // "Lately: slow-burn sci-fi"
)

data class CurioHealth(                       // "How Curio is doing", last 30 days
    val shown: Int, val opened: Int, val played: Int, val finished: Int, val rated: Int, val hidden: Int,
)

enum class CurioRating { Loved, Liked, NotForMe, Cleared }

enum class CurioBuildState { Idle, Building, Failed }

/** Roll the dice. Every field null means "Any". */
enum class CurioDiceEra { Seventies, Eighties, Nineties, TwoThousands, TwentyTens, Recent }
enum class CurioDiceLength { Under90, From90To120, Over120 }
data class CurioDiceFilter(
    val genre: String? = null,
    val era: CurioDiceEra? = null,
    val length: CurioDiceLength? = null,
    val kind: CurioTitleKind? = CurioTitleKind.Movie,
    val mood: CurioMoodId? = null,
    /** Anime only, films and series alike. When set, [kind] is ignored. */
    val anime: Boolean = false,
)
/** Which filter to drop to get more matches ("genre", "era", "length", "kind" or "mood"), and how many that would give. */
data class CurioDiceLoosen(val field: String, val matchesIfLoosened: Int)
data class CurioDiceResult(
    val pick: CurioPick?,            // null when nothing matches
    val backups: List<CurioPick>,    // up to 4 more, for instant rerolls
    val matchCount: Int,
    val loosen: CurioDiceLoosen?,
)

interface CurioPicksSource {
    /** Saved picks for the active profile; emits immediately if any are saved, then on every rebuild. */
    val picks: Flow<CurioPicks?>
    val buildState: Flow<CurioBuildState>
    val taste: Flow<CurioTasteSummary?>
    val health: Flow<CurioHealth?>
    /** The rating currently saved for a title, or null. */
    fun ratingOf(key: String): Flow<CurioRating?>
    /** Rate, hide (NotForMe) or clear. The shelves update within ~100 ms through [picks]. */
    suspend fun rate(key: String, rating: CurioRating)
    /** Records that a pick was shown on screen (call once per pick per visit, after 1 s in view). */
    fun reportShown(keys: List<String>)
    /** Records that a pick was opened. */
    fun reportOpened(key: String)
    /** Asks for a fresh build (pull-to-refresh style). No-op while one runs. */
    fun requestRebuild()

    /** Roll the dice: one taste-weighted random pick plus backups. [exclude] = keys already rolled this session. No network. */
    suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult
    /** How many titles match [filter] right now, for the live "N matches" line. Cheap; call on every filter change. */
    fun diceMatches(filter: CurioDiceFilter): Int
    /** Genre choices for the dice, the profile's favourites first. */
    fun diceGenres(): List<String>
    /** A few of the titles that match [filter], best first, for the covers beside the answers. Cheap; no network. */
    fun diceSample(filter: CurioDiceFilter, limit: Int): List<CurioPick> = emptyList()
    /**
     * The name and poster of each title in [keys] (reaction keys), for the Loved, Liked and Not for me cards on the Watch
     * stats page. Only titles Curio already knows are returned, in the order given; no network.
     */
    fun ratedTitles(keys: List<String>): List<CurioRatedTitle> = emptyList()
}

/** One title the profile has rated: its reaction key, name and poster (a full image address, or null). */
data class CurioRatedTitle(val key: String, val name: String, val poster: String?)

/** The switches the interface shows for Curio's new behavior. Each is a saved setting for the active profile. */
interface CurioSettingsSource {
    /** "Ask how it was after watching": the end-of-playback rating card. */
    val askAfterWatching: Flow<Boolean>
    /** "Import ratings from Trakt". Only shown when [traktConnected]. */
    val traktImport: Flow<Boolean>
    /** "Send ratings to Trakt". Only shown when [traktConnected]. */
    val traktExport: Flow<Boolean>
    val traktConnected: Flow<Boolean>
    /** "Send ratings to other trackers". Only shown when [otherTrackers] is not empty. */
    val trackersExport: Flow<Boolean>
    /** Names of the connected trackers other than Trakt that can take a rating, such as "Simkl". */
    val otherTrackers: Flow<List<String>>
    suspend fun setTrackersExport(on: Boolean)
    suspend fun setAskAfterWatching(on: Boolean)
    suspend fun setTraktImport(on: Boolean)
    suspend fun setTraktExport(on: Boolean)

    // REQUESTED BY UI: the mood the page opens on, kept per profile between visits. Until now it lived in
    // CurioStore, which the interface does not edit. Emit [CurioMoodId.ForYou] when nothing is saved.
    val lastMood: Flow<CurioMoodId>
    suspend fun setLastMood(mood: CurioMoodId)
}
