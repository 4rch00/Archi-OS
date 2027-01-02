package com.nuvio.app.features.servers

import com.nuvio.app.features.servers.emby.EmbyProvider
import com.nuvio.app.features.servers.jellyfin.JellyfinProvider
import com.nuvio.app.features.servers.plex.PlexProvider
import com.nuvio.app.features.servers.silo.SiloProvider
import com.nuvio.app.features.tracking.TrackingExternalIds

enum class ServerCapability {
    SEARCH,
    EXTERNAL_ID_LOOKUP,
    USER_STATE_READ,
    USER_STATE_WRITE,
    TRANSCODING,
}

/** [secret] never leaves the device; only [code] is shown. */
class ServerSignInTicket(val code: String, val secret: String, val address: String, val device: String)

interface ServerProvider {
    val id: String
    val displayName: String
    val capabilities: Set<ServerCapability>
    val minimumVersion: String

    suspend fun signIn(address: String, username: String, password: String): ServerSignIn = unsupported()

    /** True when a device that is signed in can let another one in with a short code. */
    val signsInByCode: Boolean
        get() = false

    /** A code to be confirmed on another device, null when the server does not allow that. */
    suspend fun signInCode(address: String): ServerSignInTicket? = null

    /** Null while nobody has confirmed the code yet. */
    suspend fun signInWithCode(ticket: ServerSignInTicket): ServerSignIn? = null

    suspend fun approveCode(session: ServerSession, code: String): Boolean = unsupported()

    suspend fun libraries(session: ServerSession): List<ServerLibrary>

    suspend fun libraryPage(
        session: ServerSession,
        library: ServerLibrary,
        start: Int,
        limit: Int,
    ): ServerPage<ServerTitle>

    suspend fun details(session: ServerSession, itemId: String): ServerItemDetails

    suspend fun candidates(session: ServerSession, itemId: String): List<ServerCandidate>

    suspend fun preparePlayback(session: ServerSession, request: ServerPlaybackRequest): ServerPlaybackSession

    suspend fun report(session: ServerSession, playback: ServerPlaybackSession, event: ServerPlaybackEvent) = Unit

    /**
     * The account's place stays untouched: several people may share it, and each profile keeps its own.
     * Only a conversion on the server is kept going and ended. Servers without a way for that get the normal [report].
     */
    suspend fun keepOpen(session: ServerSession, playback: ServerPlaybackSession, event: ServerPlaybackEvent) = report(session, playback, event)

    /** Whether the server still knows this sign-in, asked after it refused something. */
    suspend fun knows(session: ServerSession): Boolean = false

    suspend fun signOut(session: ServerSession) = Unit

    /** True when [session]'s token runs out soon and is better renewed before the next request. */
    fun renewalDue(session: ServerSession): Boolean = false

    /**
     * A renewed token for [session], ahead of time when [failure] is null, or null when renewing would not help.
     * Throws [ServerFailure.AUTH_REQUIRED] once the server has ended the sign-in.
     */
    suspend fun renewToken(session: ServerSession, failure: ServerException?): String? = null

    /** The copy of [token] uploaded to the Nuvio account. */
    fun tokenForAccount(token: String): String = token

    /** True when the device's [local] token should stay although the account holds [fromAccount]. */
    fun keepsLocalToken(local: String, fromAccount: String): Boolean = false

    /** False when a renewal from [previous] to [renewed] doesn't need uploading to the account. */
    fun renewalChangesAccount(previous: String, renewed: String): Boolean = true

    suspend fun collectionPage(
        session: ServerSession,
        collectionId: String,
        start: Int,
        limit: Int,
    ): ServerPage<ServerTitle> = unsupported()

    suspend fun search(
        session: ServerSession,
        kind: ServerMediaKind,
        libraries: List<ServerLibrary>,
        query: String,
        limit: Int,
    ): List<ServerTitle> = unsupported()

    suspend fun resumeItems(session: ServerSession, limit: Int): List<ServerTitle> = unsupported()

    suspend fun setPlayed(session: ServerSession, itemId: String, played: Boolean): Unit = unsupported()

    suspend fun externalIdIndex(
        session: ServerSession,
        library: ServerLibrary,
        start: Int,
        limit: Int,
    ): ServerPage<ServerIndexEntry> = unsupported()

    suspend fun lookupTitle(
        session: ServerSession,
        library: ServerLibrary,
        query: ServerTitleQuery,
    ): List<ServerIndexEntry>? = null

    suspend fun findEpisode(
        session: ServerSession,
        seriesItemId: String,
        season: Int,
        episode: Int,
    ): ServerEpisode? = unsupported()
}

data class ServerIndexEntry(
    val itemId: String,
    val ids: TrackingExternalIds,
    val year: Int? = null,
    val name: String? = null
)

data class ServerTitleQuery(
    val ids: TrackingExternalIds,
    val name: String?,
    val year: Int?,
    val originalName: String? = null,
    /** What it is called in other languages. */
    val names: List<String> = emptyList(),
)

data class ServerEpisode(
    val itemId: String,
    val premiereDate: String?,
)

fun ServerProvider.supports(capability: ServerCapability): Boolean = capability in capabilities

private fun unsupported(): Nothing = throw ServerException(ServerFailure.UNSUPPORTED)

internal object ServerProviders {
    internal val registered: MutableList<ServerProvider> = mutableListOf(JellyfinProvider(), EmbyProvider(), PlexProvider(), SiloProvider())

    fun forId(id: String?): ServerProvider? = registered.firstOrNull { it.id == id }
}

internal fun verifiedTitleMatches(entries: List<ServerIndexEntry>, query: ServerTitleQuery): List<String> {
    val byItem = entries.associateBy { it.itemId }
    val byIds = LibraryIndex(entries).lookup(query.ids).filter { itemId ->
        val entry = byItem.getValue(itemId)
        (entry.ids.imdb != null && query.ids.imdb != null) ||
            query.year == null || entry.year == null || kotlin.math.abs(query.year - entry.year) <= 1
    }
    if (byIds.isNotEmpty()) return byIds
    // Badly kept or fresh entries have no ids, or only ones nobody can compare: then the same name in the same year is the film.
    val names = (listOfNotNull(query.name, query.originalName) + query.names).map { it.bare() }.filter { it.isNotEmpty() }
    return entries.filter { !it.ids.conflictsWith(query.ids) && it.year != null && query.year != null && kotlin.math.abs(it.year - query.year) <= 1 && it.name?.bare() in names }.map { it.itemId }
}
