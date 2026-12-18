package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.curio.CurioStore
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.TrackingProviderRegistry
import com.nuvio.tv.core.tracking.TrackingRatingProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * Sends Curio's ratings to the other trackers the profile has connected: Simkl, AniList, MDBList and WeTrakr.
 *
 * Trakt is not here. It has its own two-way sync with a queue ([CurioTraktSync]). These trackers take a
 * rating only, using the app's own tracking providers, so a title's rating is set where the user already keeps
 * their lists. A rating is the only thing Curio sends: watched marks and library adds already go through the
 * app's tracking, and Curio's mood and hide state are Curio's own.
 *
 * It is off until the user turns on "Send ratings to other trackers", and it sends what is rated from now on, not
 * what was rated before. A send that fails is tried once more shortly after; it is not queued across restarts.
 */
@Singleton
class CurioTrackerRatings @Inject constructor(
    private val store: CurioStore,
    private val ratingProviders: Set<@JvmSuppressWildcards TrackingRatingProvider>,
    private val registry: TrackingProviderRegistry,
    private val profiles: ProfileManager,
) {
    /** The connected trackers other than Trakt that take a rating, in a steady order. */
    fun targets(): List<TrackingRatingProvider> = ratingProviders
        .filter { it.providerId != TrackingProviderId.TRAKT && registry.isAuthenticated(it.providerId) }
        .sortedBy { it.providerId.ordinal }

    /** The display names of [targets], following sign-in and sign-out. Empty when none is connected. */
    val connectedNames: Flow<List<String>> = run {
        val rateable = registry.providers().filter { provider ->
            provider.descriptor.id != TrackingProviderId.TRAKT && ratingProviders.any { it.providerId == provider.descriptor.id }
        }
        if (rateable.isEmpty()) flowOf(emptyList())
        else combine(rateable.map { it.isAuthenticated }) { signedIn ->
            rateable.filterIndexed { index, _ -> signedIn[index] }.map { it.descriptor.displayName }
        }
    }.distinctUntilChanged()

    /** Sends [rating] for [key] to every target that can take it. A cleared rating removes it. */
    suspend fun send(key: String, rating: CurioRating) {
        if (!store.trackersExport.value) return
        val media = curioMediaReference(key) ?: return
        val stars = if (rating == CurioRating.Cleared) null else TraktRatingMap.toTrakt(rating)
        val profileId = profiles.activeProfileId.value
        for (provider in targets()) {
            if (!provider.supports(media)) continue
            if (!trySend(provider, profileId, media, stars)) {
                delay(RETRY_DELAY_MS)
                trySend(provider, profileId, media, stars)
            }
        }
    }

    private suspend fun trySend(provider: TrackingRatingProvider, profileId: Int, media: TrackingMediaReference, stars: Int?): Boolean =
        try {
            provider.rate(profileId, media, stars).isComplete
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }

    private companion object {
        const val RETRY_DELAY_MS = 20_000L
    }
}

/**
 * The tracking reference for a Curio key such as "movie:tt0133093" or "series:tmdb:1396", or null when the
 * key has no id a tracker could use. Curio keys carry no title, so the id alone identifies it.
 */
internal fun curioMediaReference(key: String): TrackingMediaReference? {
    val kind = when (TitleKeys.kindOf(key) ?: return null) {
        TitleKind.Movie -> TrackingMediaKind.MOVIE
        TitleKind.Series -> TrackingMediaKind.SHOW
    }
    val id = TitleKeys.idOf(key)
    val ids = when {
        TitleKeys.isImdb(id) -> TrackingExternalIds(imdb = id)
        id.startsWith("tmdb:") -> TrackingExternalIds(tmdb = id.removePrefix("tmdb:").toLongOrNull() ?: return null)
        else -> return null
    }
    return TrackingMediaReference(kind = kind, ids = ids)
}
