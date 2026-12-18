package com.nuvio.tv.core.curio

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.gson.Gson
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What this profile has told Curio: reactions, the chosen mood, and what it has already asked
 * about, stored per profile so two people on one TV keep separate opinions.
 *
 * A [StateFlow] rather than a one-shot read, because the shelf on Home and the Curio page must
 * always agree: hiding a title on the page has to remove it from the row immediately.
 */
@Singleton
class CurioStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    private fun flowFor(profileId: Int): Flow<CurioState> =
        store(profileId).data.map { prefs ->
            prefs[key]?.let { raw ->
                runCatching { gson.fromJson(raw, CurioState::class.java) }.getOrNull()
            } ?: CurioState()
        }

    /**
     * Follows the active profile, so switching profiles switches reactions and mood with it. Pinning
     * this to the profile that was active at launch would show one person's opinions to the next.
     */
    val state: StateFlow<CurioState> = profileManager.activeProfileId
        .flatMapLatest { flowFor(it) }
        .stateIn(scope, SharingStarted.Eagerly, CurioState())

    /** The reactions in the form the engine wants. */
    val reactions: StateFlow<CurioReactions> = state
        .map { it.reactions() }
        .stateIn(scope, SharingStarted.Eagerly, CurioReactions())

    /** The mood as an enum, falling back to For you when nothing valid is stored. */
    val mood: StateFlow<CurioMood> = state
        .map { CurioMood.fromStorageKey(it.mood) }
        .stateIn(scope, SharingStarted.Eagerly, CurioMood.ForYou)

    /** Every Curio row switched on, as Home keys, in the order Curio settings lists them. */
    val homeRowKeys: StateFlow<List<String>> = state
        .map { it.homeRowKeys() }
        .stateIn(scope, SharingStarted.Eagerly, CurioState().homeRowKeys())

    /** Whether Curio plays trailers on its page. Null in storage means on. */
    val trailersOn: StateFlow<Boolean> = state
        .map { it.trailers ?: true }
        .stateIn(scope, SharingStarted.Eagerly, true)

    /** Whether Curio's trailers play muted. Null in storage means with sound. */
    val trailersMuted: StateFlow<Boolean> = state
        .map { it.trailersMuted ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setTrailersOn(on: Boolean) = update { it.copy(trailers = on) }

    suspend fun setTrailersMuted(muted: Boolean) = update { it.copy(trailersMuted = muted) }

    /** Switches one Curio row on or off: [section] is the kind of row and [mood] the mood it is for. */
    suspend fun setHomeRow(section: CurioHomeType, mood: CurioMood, shown: Boolean) = update { current ->
        val key = curioRowHomeKey(section, mood)
        val chosen = current.homeRowKeys().toMutableSet()
        if (shown) chosen.add(key) else chosen.remove(key)
        current.copy(homeRows = chosen.toList())
    }

    suspend fun setMood(mood: CurioMood) = update { it.copy(mood = mood.storageKey) }

    /** Whether the "How was it?" card shows at the end of playback. Null in storage means on. */
    val askAfterWatching: StateFlow<Boolean> = state
        .map { it.askAfterWatching ?: true }
        .stateIn(scope, SharingStarted.Eagerly, true)

    /** Whether ratings are imported from Trakt. Off until the user turns it on. */
    val traktImport: StateFlow<Boolean> = state
        .map { it.traktImport ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether ratings are sent to Trakt. Off until the user turns it on. */
    val traktExport: StateFlow<Boolean> = state
        .map { it.traktExport ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Whether ratings are also sent to the other trackers that are connected (Simkl, AniList, MDBList, WeTrakr). Off until the user turns it on. */
    val trackersExport: StateFlow<Boolean> = state
        .map { it.trackersExport ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun setTrackersExport(on: Boolean) = update { it.copy(trackersExport = on) }

    suspend fun setAskAfterWatching(on: Boolean) = update { it.copy(askAfterWatching = on) }

    suspend fun setTraktImport(on: Boolean) = update { it.copy(traktImport = on) }

    suspend fun setTraktExport(on: Boolean) = update { it.copy(traktExport = on) }

    /**
     * Records [reaction] for [key] at [at]. The time matters: taste fades with age, and a rating changed on
     * Trakt and here keeps whichever is newer.
     */
    suspend fun react(
        key: String,
        reaction: CurioReaction,
        promptKey: String? = null,
        at: Long = System.currentTimeMillis(),
    ) =
        update { state ->
            val changed = state.reactions().withReaction(key, reaction)
            state.copy(
                loved = changed.loved.toList(),
                liked = changed.liked.toList(),
                dismissed = changed.hidden.toList(),
                ratedAt = (state.ratedAt.orEmpty().let { if (reaction == CurioReaction.Cleared) it - key else it + (key to at) }),
                // Answering a rating prompt counts as being asked, so it is never asked again.
                prompted = if (promptKey != null) (state.prompted + promptKey).distinct() else state.prompted,
                ratingsEpoch = state.ratingsEpoch ?: at,
            )
        }

    /** Titles waiting to be sent to Trakt. A rating of null means "remove the rating". */
    suspend fun enqueueTrakt(key: String, rating: String?) = update { state ->
        val rest = state.traktQueue.orEmpty().filter { it.key != key }
        state.copy(traktQueue = rest + TraktQueueItem(key = key, rating = rating))
    }

    suspend fun dropTrakt(keys: Collection<String>) = update { state ->
        state.copy(traktQueue = state.traktQueue.orEmpty().filter { it.key !in keys })
    }

    suspend fun bumpTraktAttempts(keys: Collection<String>) = update { state ->
        state.copy(traktQueue = state.traktQueue.orEmpty().map { if (it.key in keys) it.copy(attempts = it.attempts + 1) else it })
    }

    suspend fun markPrompted(promptKey: String) = update { state ->
        if (promptKey in state.prompted) state
        else state.copy(prompted = (state.prompted + promptKey).distinct())
    }

    /**
     * Whether the end-of-playback prompt is due.
     *
     * Never for something already answered: a title that was loved, liked, hidden or asked about
     * is not asked about again, which is what keeps the prompt from nagging.
     */
    fun isPromptDue(state: CurioState, promptKey: String, reactionKey: String = promptKey): Boolean =
        state.isPromptDue(promptKey, reactionKey)

    private suspend fun update(transform: (CurioState) -> CurioState) {
        val profileId = profileManager.activeProfileId.value
        store(profileId).edit { prefs ->
            val current = prefs[key]?.let { raw ->
                runCatching { gson.fromJson(raw, CurioState::class.java) }.getOrNull()
            } ?: CurioState()
            prefs[key] = gson.toJson(transform(current))
        }
    }

    /** Kept as plain lists so an older build reading the file does not break on a new field. */
    data class CurioState(
        val loved: List<String> = emptyList(),
        val liked: List<String> = emptyList(),
        val dismissed: List<String> = emptyList(),
        val prompted: List<String> = emptyList(),
        val mood: String? = null,
        /**
         * The Curio rows shown on Home, by key (see [curioRowHomeKey]). Null means nothing has been chosen
         * yet: Movies for you only.
         */
        val homeRows: List<String>? = null,
        /** Whether trailers play on the Curio page. Null means on. */
        val trailers: Boolean? = null,
        /** Whether Curio's trailers play muted. Null means with sound. */
        val trailersMuted: Boolean? = null,
        /** When each title was rated, by reaction key, in milliseconds. Older ratings have no entry. */
        val ratedAt: Map<String, Long>? = null,
        /** Whether the end-of-playback "How was it?" card shows. Null means on. */
        val askAfterWatching: Boolean? = null,
        /** Whether ratings are imported from Trakt. Null means off. */
        val traktImport: Boolean? = null,
        /** Whether ratings are sent to Trakt. Null means off. */
        val traktExport: Boolean? = null,
        /** Ratings not yet sent to Trakt. */
        val traktQueue: List<TraktQueueItem>? = null,
        /** Whether ratings are sent to the other connected trackers. Null means off. */
        val trackersExport: Boolean? = null,
        /**
         * When Curio first stored a rating time. Ratings from before have none, so they count as given 30
         * days before this: they still count, but they do not outweigh what was watched recently.
         */
        val ratingsEpoch: Long? = null,
    ) {
        /** Every rating as the engine reads it: Love it, Like it, and Not for me, each with a time. */
        fun rawRatings(nowMs: Long): List<com.nuvio.tv.core.curio.engine.RawRating> {
            val fallback = (ratingsEpoch ?: nowMs) - 30L * 86_400_000L
            val times = ratedAt.orEmpty()
            fun at(key: String) = times[key] ?: fallback
            return loved.map { com.nuvio.tv.core.curio.engine.RawRating(it, com.nuvio.tv.core.curio.contract.CurioRating.Loved, at(it)) } +
                liked.map { com.nuvio.tv.core.curio.engine.RawRating(it, com.nuvio.tv.core.curio.contract.CurioRating.Liked, at(it)) } +
                dismissed.map { com.nuvio.tv.core.curio.engine.RawRating(it, com.nuvio.tv.core.curio.contract.CurioRating.NotForMe, at(it)) }
        }

        /** The Home keys of every switched-on row, in the order Curio settings lists them. */
        fun homeRowKeys(): List<String> {
            val chosen = homeRows?.toSet() ?: setOf(curioRowHomeKey(CurioHomeType.Movie, CurioMood.ForYou))
            return curioAllRowKeys().filter { it in chosen }
        }

        fun reactions(): CurioReactions = CurioReactions(
            loved = loved.toSet(),
            liked = liked.toSet(),
            hidden = dismissed.toSet(),
        )

        /**
         * Whether the end-of-playback prompt is due for [promptKey].
         *
         * [reactionKey] is the whole show for a season prompt, because rating season three says
         * something about the show: once answered, no later season asks again.
         */
        fun isPromptDue(promptKey: String, reactionKey: String = promptKey): Boolean =
            promptKey !in prompted &&
                reactionKey !in loved &&
                reactionKey !in liked &&
                reactionKey !in dismissed
    }

    /** One rating waiting to be sent. [rating] is "Loved", "Liked", "NotForMe", or null to remove it. */
    data class TraktQueueItem(val key: String, val rating: String? = null, val attempts: Int = 0)

    private companion object {
        const val FEATURE = "curio"
        val key = stringPreferencesKey("state")
    }
}
